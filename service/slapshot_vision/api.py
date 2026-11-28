"""HTTP API. Everything runs on this machine; clips are deleted as soon as they are analysed."""
from __future__ import annotations

import base64
import json
import os
import shutil
import tempfile

import cv2
import numpy as np
from fastapi import Depends, FastAPI, File, Form, HTTPException, Request, Security, UploadFile
from fastapi.security import APIKeyHeader

from . import auth, coach, jobs, pipeline, posetrack, web
from . import geometry as geo
from .net_detect import detect_net

app = FastAPI(title="SlapShot vision", version=pipeline.VERSION)
app.include_router(web.router)


_KEY_HEADER = APIKeyHeader(name="X-API-Key", auto_error=False, description="The server's SLAPSHOT_API_KEY.")


def check_key(request: Request, _key: str | None = Security(_KEY_HEADER)) -> None:
    """The X-API-Key header, or the web app's sign-in cookie. Open when no key or password is configured."""
    auth.require(request)


def _suffix(upload: UploadFile) -> str:
    return (os.path.splitext(upload.filename or "")[1] or ".mp4").lower()


def _save(upload: UploadFile) -> str:
    with tempfile.NamedTemporaryFile(delete=False, suffix=_suffix(upload)) as tmp:
        shutil.copyfileobj(upload.file, tmp)
        return tmp.name


NET_WIDTH = Form(None, description="Net opening width in inches. Default 72 (regulation).")
NET_HEIGHT = Form(None, description="Net opening height in inches. Default 48 (regulation).")
POST = Form(None, description="Post and crossbar thickness in inches. Default 2.375 (regulation).")


def _net(width_in: float | None, height_in: float | None, post_in: float | None) -> geo.Net:
    try:
        return geo.Net.parse(width_in, height_in, post_in)
    except ValueError as e:
        raise HTTPException(422, str(e))


def _json_list(text: str | None, what: str):
    if not text:
        return None
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise HTTPException(422, f"{what} must be JSON.")


@app.get("/health")
def health() -> dict:
    return {
        "ok": True,
        "version": pipeline.VERSION,
        "pose": posetrack.available(),
        "ai": coach.Gemini().configured,
    }


@app.post("/net/detect", dependencies=[Depends(check_key)])
def net_detect(
    video: UploadFile | None = File(None),
    image: UploadFile | None = File(None),
    net_width_in: float | None = NET_WIDTH,
    net_height_in: float | None = NET_HEIGHT,
    post_in: float | None = POST,
) -> dict:
    """Proposes the net corners for the app's confirm-or-nudge screen, from one still frame or a whole clip."""
    net = _net(net_width_in, net_height_in, post_in)
    if image is not None:
        frame = cv2.imdecode(np.frombuffer(image.file.read(), np.uint8), cv2.IMREAD_COLOR)
        if frame is None:
            raise HTTPException(422, "Could not read that image.")
        det = detect_net(frame, net)
        if det is None:
            return {"found": False}
        h, w = frame.shape[:2]
        return pipeline.net_json(
            {"found": True, "corners_px": det.corners_px, "source": "detected", "confidence": det.confidence, "meta": {"width": w, "height": h}}
        )
    if video is None:
        raise HTTPException(422, "Send an image or a video.")
    path = _save(video)
    try:
        return pipeline.net_json(pipeline.locate_net(path, net=net))
    except ValueError as e:
        raise HTTPException(422, str(e))
    finally:
        os.unlink(path)


@app.post("/analyze", dependencies=[Depends(check_key)])
def analyze(
    video: UploadFile = File(...),
    corners: str | None = Form(None, description="Confirmed net corners: 8 normalized numbers, TL TR BR BL."),
    fov_long_deg: float = Form(66.0, description="Field of view along the long side of the frame."),
    focal_px: float | None = Form(None, description="Focal length in pixels, if the phone reports it."),
    capture_fps: float | None = Form(None, description="Real capture rate for slow-motion files."),
    windows_ms: str | None = Form(None, description="JSON [[start,end],...] to limit the puck search."),
    impacts_ms: str | None = Form(None, description="JSON [t,...]: when impact sounds were heard."),
    annotate: bool = Form(False, description="Also return a PNG with the paths drawn on it."),
    net_width_in: float | None = NET_WIDTH,
    net_height_in: float | None = NET_HEIGHT,
    post_in: float | None = POST,
) -> dict:
    net = _net(net_width_in, net_height_in, post_in)
    path = _save(video)
    try:
        result, background = pipeline.analyze(
            path,
            corners=corners,
            fov_long_deg=fov_long_deg,
            focal_px=focal_px,
            capture_fps=capture_fps,
            windows_ms=_json_list(windows_ms, "windows_ms"),
            impacts_ms=_json_list(impacts_ms, "impacts_ms"),
            net=net,
        )
        if annotate:
            ok, png = cv2.imencode(".png", pipeline.annotate(background, result))
            if ok:
                result["annotated_png_b64"] = base64.b64encode(png.tobytes()).decode()
        return result
    except ValueError as e:
        raise HTTPException(422, str(e))
    finally:
        os.unlink(path)


# --- background jobs ----------------------------------------------------------------------------------------
# Upload once, get a job id back straight away, then poll GET /jobs/{id}. Phones drop long requests when the
# screen locks or the app is backgrounded, so these replace /analyze for anything but quick tests.

_RQ_STATUS = {
    "queued": "queued", "deferred": "queued", "scheduled": "queued",
    "started": "running",
    "finished": "done",
    "failed": "failed", "stopped": "failed",
    "canceled": "canceled",
}


def _enqueue(kind: str, func, video: UploadFile, opts: dict) -> dict:
    return job_view(jobs.enqueue(kind, func, video.file, _suffix(video), opts))


def _fetch(job_id: str):
    from rq.exceptions import NoSuchJobError
    from rq.job import Job

    try:
        return Job.fetch(job_id, connection=jobs.queue().connection)
    except NoSuchJobError:
        raise HTTPException(404, "No such job; results are kept for 24 hours.")


def job_view(job_id: str) -> dict:
    job = _fetch(job_id)
    status = _RQ_STATUS.get(str(job.get_status(refresh=True).value), "queued")
    meta = job.get_meta(refresh=True)
    out = {
        "id": job.id,
        "kind": meta.get("kind"),
        "status": status,
        "progress": meta.get("progress"),
        "created_at": job.created_at.isoformat() if job.created_at else None,
        "ended_at": job.ended_at.isoformat() if job.ended_at else None,
    }
    if status == "done":
        out["result"] = job.return_value()
    if status == "failed":
        out["error"] = meta.get("error") or "Analysis failed unexpectedly. Try again."
    return out


def _player(text: str) -> dict:
    data = _json_list(text, "player")
    if not isinstance(data, dict):
        raise HTTPException(422, "player must be a JSON object.")
    try:
        coach.Player.from_json(data)
    except ValueError as e:
        raise HTTPException(422, str(e))
    return data


@app.post("/jobs/technique", status_code=202, dependencies=[Depends(check_key)])
def job_technique(
    video: UploadFile = File(...),
    player: str = Form(..., description="The app's Player as JSON: name, birthYear, position, shoots, heightCm, weightKg, level, ..."),
    shot_type: str = Form("WRIST", description="WRIST, SNAP or SLAP."),
    mode: str = Form("ai", description="ai (Gemini review) or local (body angles only, no AI)."),
    ai_fps: int = Form(4, description="Frames per second Gemini samples; cost scales with it."),
    ai_clip: str = Form("shots", description="shots (send only around detected shots) or whole."),
    surface: str = Form("SYNTHETIC", description="Where the player shoots: SYNTHETIC (tiles or a shooting pad), HARD_FLOOR or ICE."),
) -> dict:
    shot_type = shot_type.upper()
    if shot_type not in ("WRIST", "SNAP", "SLAP"):
        raise HTTPException(422, "shot_type must be WRIST, SNAP or SLAP.")
    if mode not in ("ai", "local"):
        raise HTTPException(422, "mode must be ai or local.")
    surface = surface.upper()
    if surface not in coach.SURFACES:
        raise HTTPException(422, "surface must be SYNTHETIC, HARD_FLOOR or ICE.")
    if ai_clip not in ("shots", "whole"):
        raise HTTPException(422, "ai_clip must be shots or whole.")
    if mode == "ai" and not coach.Gemini().configured:
        raise HTTPException(422, "AI review isn't set up on this server: GEMINI_API_KEY is not set. Use mode=local.")
    if mode == "local" and not posetrack.available():
        raise HTTPException(422, "Body tracking isn't installed on this server, so mode=local can't run.")
    opts = {"player": _player(player), "shot_type": shot_type, "mode": mode, "ai_fps": ai_fps, "ai_clip": ai_clip, "surface": surface}
    return _enqueue("technique", jobs.run_technique, video, opts)


@app.post("/jobs/shooting", status_code=202, dependencies=[Depends(check_key)])
def job_shooting(
    video: UploadFile = File(...),
    distance_ft: float = Form(20.0, description="Shooter to goal line."),
    camera_behind_ft: float = Form(8.0, description="Phone to shooter."),
    corners: str | None = Form(None, description="Confirmed net corners: 8 normalized numbers, TL TR BR BL."),
    fov_long_deg: float | None = Form(None, description="Field of view along the long side. Leave out if unknown."),
    focal_px: float | None = Form(None, description="Focal length in pixels, if the phone reports it."),
    capture_fps: float | None = Form(None, description="Real capture rate for slow-motion files."),
    track_puck: bool = Form(True, description="false for sound-only timing."),
    annotate: bool = Form(False, description="Also return a PNG with the paths drawn on it."),
    net_width_in: float | None = NET_WIDTH,
    net_height_in: float | None = NET_HEIGHT,
    post_in: float | None = POST,
) -> dict:
    net = _net(net_width_in, net_height_in, post_in)
    if corners is not None and pipeline.parse_corners(corners) is None:
        raise HTTPException(422, "corners must be 8 comma-separated numbers between 0 and 1.")
    opts = {
        "distance_ft": distance_ft, "camera_behind_ft": camera_behind_ft, "corners": corners,
        "fov_long_deg": fov_long_deg, "focal_px": focal_px, "capture_fps": capture_fps,
        "track_puck": track_puck, "annotate": annotate, "net": net.to_json(),
    }
    return _enqueue("shooting", jobs.run_shooting, video, opts)


@app.get("/jobs/{job_id}", dependencies=[Depends(check_key)])
def job_status(job_id: str) -> dict:
    return job_view(job_id)


@app.delete("/jobs/{job_id}", status_code=204, dependencies=[Depends(check_key)])
def job_cancel(job_id: str) -> None:
    job = _fetch(job_id)
    if job.get_status() in ("queued", "deferred", "scheduled"):
        job.cancel()
    elif job.get_status() == "started":
        from rq.command import send_stop_job_command

        send_stop_job_command(jobs.queue().connection, job.id)
    job.delete()
    shutil.rmtree(os.path.join(jobs.jobs_dir(), os.path.basename(job_id)), ignore_errors=True)


# --- the web app ----------------------------------------------------------------------------------------------
# Built into web/dist by the Dockerfile. Mounted last so every API route above takes precedence.

WEB_DIR = os.environ.get("SLAPSHOT_WEB_DIR", os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "web", "dist"))
if os.path.isdir(WEB_DIR):
    from fastapi.staticfiles import StaticFiles

    app.mount("/", StaticFiles(directory=WEB_DIR, html=True), name="web")
else:
    from fastapi.responses import RedirectResponse

    @app.get("/", include_in_schema=False)
    def home() -> RedirectResponse:
        """No web app built here: send people to the interactive API page."""
        return RedirectResponse("/docs")
