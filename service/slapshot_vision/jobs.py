"""Background analysis jobs: the API saves the upload and queues a job; a worker runs it and deletes the clip.

Two kinds, matching the app's two flows:
- technique: side-view clip → pose tracking → AI review (Gemini) or pose-only scoring.
- shooting: behind-view clip → shot timing from sound → puck tracking → heard and tracked shots combined.
"""
from __future__ import annotations

import base64
import logging
import os
import shutil
import subprocess
import time
import uuid
from typing import Callable

import cv2

from . import audio, coach, db, fusion, pipeline, pose, posetrack
from . import geometry as geo

DATA_DIR = os.environ.get("SLAPSHOT_DATA_DIR", "/data")
REDIS_URL = os.environ.get("REDIS_URL", "redis://localhost:6379/0")
QUEUE_NAME = "slapshot"
JOB_TIMEOUT_S = 30 * 60
KEEP_RESULTS_S = 24 * 3600

_queue = None
log = logging.getLogger("slapshot.jobs")


def queue():
    """The shared job queue (tests replace this with an in-process one)."""
    global _queue
    if _queue is None:
        from redis import Redis
        from rq import Queue

        _queue = Queue(QUEUE_NAME, connection=Redis.from_url(REDIS_URL))
    return _queue


def jobs_dir() -> str:
    return os.path.join(DATA_DIR, "jobs")


def new_job_dir() -> tuple[str, str]:
    job_id = uuid.uuid4().hex
    path = os.path.join(jobs_dir(), job_id)
    os.makedirs(path)
    return job_id, path


def enqueue(kind: str, func, upload, suffix: str, opts: dict, meta: dict | None = None) -> str:
    """Saves the upload where the workers can read it and queues the job. Returns the job id."""
    sweep()
    job_id, folder = new_job_dir()
    clip = os.path.join(folder, "clip" + suffix)
    with open(clip, "wb") as f:
        shutil.copyfileobj(upload, f, length=1024 * 1024)
    queue().enqueue(
        func, clip, opts,
        job_id=job_id,
        job_timeout=JOB_TIMEOUT_S,
        result_ttl=KEEP_RESULTS_S,
        failure_ttl=KEEP_RESULTS_S,
        meta={"kind": kind, "progress": "Waiting for a worker…", **(meta or {})},
    )
    return job_id


def sweep(max_age_s: float = KEEP_RESULTS_S) -> None:
    """Deletes upload folders left behind by a worker that died mid-job."""
    root = jobs_dir()
    if not os.path.isdir(root):
        return
    cutoff = time.time() - max_age_s
    for name in os.listdir(root):
        p = os.path.join(root, name)
        if os.path.isdir(p) and os.path.getmtime(p) < cutoff:
            shutil.rmtree(p, ignore_errors=True)


class JobError(Exception):
    """A failure with a message fit to show the player."""


def _progress(message: str) -> None:
    from rq import get_current_job

    job = get_current_job()
    if job is not None:
        job.meta["progress"] = message
        job.save_meta()
        if job.meta.get("session_id"):
            db.set_progress(job.meta["session_id"], message, job.meta.get("kind", "shooting"))


def _fail(message: str):
    from rq import get_current_job

    job = get_current_job()
    if job is not None:
        job.meta["error"] = message
        job.save_meta()
    raise JobError(message)


def _run(clip: str, body: Callable[[], dict]) -> dict:
    try:
        return body()
    except JobError:
        raise
    except (coach.AnalysisError, ValueError) as e:
        _fail(str(e))
    finally:
        shutil.rmtree(os.path.dirname(clip), ignore_errors=True)


# --- technique ----------------------------------------------------------------------------------------------

def run_technique(clip: str, opts: dict) -> dict:
    """
    opts: player (the app's Player JSON), shot_type, mode ("ai" or "local"), ai_fps, ai_clip ("shots" or "whole"),
    surface (SYNTHETIC, HARD_FLOOR or ICE; off-ice is the default).
    Pose tracking failing is not fatal for AI review, which then runs without measured angles.
    """
    session_id = opts.get("session_id")
    try:
        result = _run(clip, lambda: _with_replay(clip, session_id, _technique(clip, opts)))
    except JobError as e:
        if session_id:
            db.fail_technique(session_id, str(e))
        raise
    except Exception:
        if session_id:
            db.fail_technique(session_id, "Analysis failed unexpectedly. Try again.")
        raise
    if session_id:
        db.complete_technique(session_id, result)
    return result


def _with_replay(clip: str, session_id: int | None, result: dict) -> dict:
    """Keeps a copy of a web app technique clip, with the skeleton track, so it can be replayed with the overlay.

    The copy is H.264 at up to 720p without sound: iPhone HEVC doesn't play in most browsers, and it keeps the copy
    small. The track's coordinates are fractions of the upright frame, so they line up with it at any size.
    """
    if not session_id or not result.get("track"):
        return result
    _progress("Saving the replay…")
    name = f"technique_{session_id}.mp4"
    out = os.path.join(db.media_dir(), name)
    try:
        subprocess.run(
            ["ffmpeg", "-v", "error", "-y", "-i", clip, "-an", "-vf", "scale='trunc(min(1,720/min(iw,ih))*iw/2)*2':-2",
             "-c:v", "libx264", "-preset", "veryfast", "-crf", "26", "-pix_fmt", "yuv420p", "-movflags", "+faststart", out],
            check=True, capture_output=True, timeout=600,
        )
        result["video"] = name
    except (subprocess.SubprocessError, OSError) as e:
        log.warning("Couldn't save the replay: %s", e)
        result.setdefault("notes", []).append("The replay video couldn't be saved; the scores are unaffected.")
    return result


def _technique(clip: str, opts: dict) -> dict:
    player = coach.Player.from_json(opts["player"])
    shot_type = opts.get("shot_type", pose.WRIST).upper()
    if shot_type not in pose.SHOT_TYPES:
        raise ValueError("shot_type must be WRIST, SNAP or SLAP.")
    mode = opts.get("mode", "ai")
    surface = opts.get("surface", "SYNTHETIC")
    notes: list[str] = []

    frames, aspect = None, 1.0
    if posetrack.available():
        try:
            _progress("Tracking body angles… 0%")
            frames, aspect = posetrack.track(clip, lambda pct: _progress(f"Tracking body angles… {pct}%"))
        except Exception as e:  # noqa: BLE001 - same as the app: AI review still runs without angles
            log.exception("Pose tracking failed")
            notes.append(f"Body tracking failed: {e}")
    else:
        notes.append("Body tracking isn't installed on this server.")
    summary = pose.analyze(frames, player.shoots, aspect) if frames is not None else None
    if summary is not None and summary.framesWithPlayer == 0:
        summary = None

    if mode == "local":
        if frames is None:
            _fail(" ".join([*notes, "Scoring without AI needs body tracking, so it couldn't run. Try again or use AI review."]))
        analysis = pose.local_score(summary or pose.analyze([], player.shoots, 1.0), shot_type)
        model = pose.LOCAL_MODEL_NAME
    else:
        gemini = coach.Gemini()
        clips: list[tuple[int, int]] = []
        if opts.get("ai_clip", "shots") == "shots" and summary is not None and frames:
            clips = pose.shot_windows(summary, frames[-1].t_ms + 200)
        analysis = gemini.analyze(
            clip, player, shot_type,
            pose.prompt_context(summary, shot_type) if summary else None,
            int(opts.get("ai_fps", 4)), clips, _progress, surface,
        )
        model = gemini.model

    return {
        "kind": "technique",
        "shotType": shot_type,
        "model": model,
        "rubricVersion": coach.RUBRIC_VERSION,
        "overallScore": coach.overall(shot_type, analysis.categories),
        "analysis": analysis.to_json(),
        "pose": summary.to_json() if summary else None,
        "track": pose.saved_track(frames, summary, player.shoots, aspect) if frames and summary else None,
        "notes": notes,
    }


# --- shooting -----------------------------------------------------------------------------------------------

def run_shooting(clip: str, opts: dict) -> dict:
    """
    opts: distance_ft, camera_behind_ft, corners, fov_long_deg, focal_px, capture_fps, track_puck, annotate, net.
    Without fov_long_deg or focal_px the lens is unknown, so sound-timed speeds are preferred where there are any.
    With session_id (from the web app), the result is also saved to that session.
    """
    session_id = opts.get("session_id")
    try:
        result = _run(clip, lambda: _shooting(clip, opts))
    except JobError as e:
        if session_id:
            db.fail_shooting(session_id, str(e))
        raise
    except Exception:
        if session_id:
            db.fail_shooting(session_id, "Analysis failed unexpectedly. Try again.")
        raise
    if session_id:
        db.complete_shooting(session_id, result)
    return result


def _shooting(clip: str, opts: dict) -> dict:
    distance_ft = float(opts.get("distance_ft") or 20.0)
    camera_ft = float(opts.get("camera_behind_ft") or 8.0)
    lens_known = opts.get("fov_long_deg") is not None or opts.get("focal_px") is not None
    track_puck = opts.get("track_puck", True)

    _progress("Listening for shots…")
    decoded = audio.decode(clip)
    if decoded is None and not track_puck:
        _fail("This clip has no sound. Allow microphone access and record again.")
    heard = (
        audio.analyze(decoded.samples, decoded.sample_rate, decoded.start_offset_ms, audio.ShotGeometry.feet(distance_ft, camera_ft))
        if decoded is not None else audio.ShootingResult([], [], [])
    )

    notes: list[str] = []
    tracked = None
    annotated = None
    if track_puck:
        _progress("Tracking the puck… longer clips take a few minutes.")
        try:
            tracked, background = pipeline.analyze(
                clip,
                corners=opts.get("corners"),
                fov_long_deg=float(opts.get("fov_long_deg") or 66.0),
                focal_px=opts.get("focal_px"),
                capture_fps=opts.get("capture_fps"),
                impacts_ms=[e.impactMs for e in heard.events if e.impactMs is not None] or None,
                net=geo.Net(**opts["net"]) if opts.get("net") else geo.REGULATION,
            )
            notes += tracked["warnings"]
            if decoded is None:
                notes.append("No sound in this clip, so posts couldn't be heard.")
            if not lens_known:
                notes.append("The lens isn't known, so tracked speeds may be off by 10-15%.")
            if opts.get("annotate"):
                ok, png = cv2.imencode(".png", pipeline.annotate(background, tracked))
                if ok:
                    annotated = base64.b64encode(png.tobytes()).decode()
        except ValueError as e:
            notes.append(f"Puck tracking didn't run: {e} Showing what was heard instead.")

    worked = bool(tracked and tracked.get("camera"))
    shots, dropped = fusion.merge(
        heard.events, tracked["shots"] if tracked else [], trust_tracked_speed=lens_known,
        tracking_worked=worked, fps=(tracked or {}).get("video", {}).get("fps"),
    )
    if dropped:
        notes.append(f"Left out {dropped} sound(s) or movement(s) that looked like shots but weren't confirmed by "
                     "both the sound and the puck tracking.")
    if not shots:
        failed = next((n for n in notes if n.startswith("Puck tracking didn't run")), None)
        _fail(failed or (
            "No shots were found. Keep the whole net in view, use a tripod, and leave a couple of seconds between shots."
            if tracked is not None else
            "No shots were heard. Check the microphone isn't covered and the room is quiet, then try again."
        ))
    heard.notes = notes
    if opts.get("net"):
        heard.netWidthIn, heard.netHeightIn = opts["net"]["width_in"], opts["net"]["height_in"]
    heard.cameraToNetFt = (tracked.get("camera") or {}).get("distance_to_goal_line_ft") if tracked else None
    detector = "audio v1" + (f" + {tracked['version']}" if tracked else "")
    return {
        "kind": "shooting",
        "detector": detector,
        "audio": heard.to_json(),
        "vision": tracked,
        "shots": shots,
        "annotated_png_b64": annotated,
    }
