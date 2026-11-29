"""The web app's API: sign-in, players, settings and shooting sessions that are kept on the server."""
from __future__ import annotations

import os

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, Response, UploadFile
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from . import accuracy, auth, coach, db, geometry, insights, jobs, pipeline, pose, posetrack

router = APIRouter(prefix="/api")
signed_in = [Depends(auth.require)]

POSITIONS = ("FORWARD", "DEFENSE", "GOALIE")


# --- sign-in ------------------------------------------------------------------------------------------------

class Login(BaseModel):
    password: str = Field(max_length=500)


@router.get("/me")
def me(request: Request) -> dict:
    """Whether this browser is signed in, and what the server can do. Needs no sign-in."""
    return {
        "signedIn": auth.allowed(request),
        "passwordRequired": auth.protected(),
        "version": pipeline.VERSION,
        "pose": posetrack.available(),
        "ai": coach.Gemini().configured,
    }


@router.post("/login")
def login(body: Login, request: Request, response: Response) -> dict:
    if not auth.check_password(request, body.password):
        raise HTTPException(401, "That password isn't right.")
    response.set_cookie(
        auth.COOKIE, auth.make_session(), max_age=auth.SESSION_DAYS * 86400, httponly=True, samesite="lax",
        secure=request.url.scheme == "https",
    )
    return {"signedIn": True}


@router.post("/logout")
def logout(response: Response) -> dict:
    response.delete_cookie(auth.COOKIE)
    return {"signedIn": False}


# --- players ------------------------------------------------------------------------------------------------

class PlayerIn(BaseModel):
    name: str = Field(min_length=1, max_length=60)
    birthYear: int = Field(ge=1950, le=2100)
    position: str
    shoots: str
    heightCm: float = Field(ge=80, le=230)
    weightKg: float = Field(ge=15, le=200)
    level: str
    yearsPlaying: int = Field(0, ge=0, le=60)
    stickFlex: int | None = Field(None, ge=10, le=130)
    goal: str = Field("", max_length=300)

    def checked(self) -> dict:
        data = self.model_dump()
        data["name"] = data["name"].strip()
        # Stored to a tenth, so a height or weight entered in feet, inches or pounds reads back as entered.
        data["heightCm"] = round(data["heightCm"], 1)
        data["weightKg"] = round(data["weightKg"], 1)
        for key, allowed in (("position", POSITIONS), ("shoots", ("LEFT", "RIGHT")), ("level", tuple(coach.LEVEL_LABELS))):
            data[key] = str(data[key]).upper()
            if data[key] not in allowed:
                raise HTTPException(422, f"{key} must be one of {', '.join(allowed)}.")
        if not data["name"]:
            raise HTTPException(422, "Give the player a name.")
        return data


@router.get("/levels", dependencies=signed_in)
def levels() -> list[dict]:
    return [{"key": k, "label": v} for k, v in coach.LEVEL_LABELS.items()]


@router.get("/players", dependencies=signed_in)
def players() -> list[dict]:
    return db.list_players()


@router.post("/players", dependencies=signed_in, status_code=201)
def create_player(body: PlayerIn) -> dict:
    return db.save_player(body.checked())


def _player(player_id: int) -> dict:
    p = db.get_player(player_id)
    if p is None:
        raise HTTPException(404, "No such player.")
    return p


@router.get("/players/{player_id}", dependencies=signed_in)
def get_player(player_id: int) -> dict:
    return _player(player_id)


@router.put("/players/{player_id}", dependencies=signed_in)
def update_player(player_id: int, body: PlayerIn) -> dict:
    _player(player_id)
    return db.save_player(body.checked(), player_id)


@router.delete("/players/{player_id}", dependencies=signed_in, status_code=204)
def delete_player(player_id: int) -> None:
    _player(player_id)
    db.delete_player(player_id)


# --- settings -----------------------------------------------------------------------------------------------

class SettingsIn(BaseModel):
    netWidthIn: float
    netHeightIn: float
    postIn: float
    surface: str
    distanceFt: float = Field(ge=4, le=80)
    cameraBehindFt: float = Field(ge=0, le=40)
    units: str = "IMPERIAL"


@router.get("/settings", dependencies=signed_in)
def get_settings() -> dict:
    return db.get_settings()


@router.put("/settings", dependencies=signed_in)
def put_settings(body: SettingsIn) -> dict:
    try:
        geometry.Net.parse(body.netWidthIn, body.netHeightIn, body.postIn)
    except ValueError as e:
        raise HTTPException(422, str(e))
    if body.surface not in coach.SURFACES:
        raise HTTPException(422, "surface must be SYNTHETIC, HARD_FLOOR or ICE.")
    if body.units not in ("IMPERIAL", "METRIC"):
        raise HTTPException(422, "units must be IMPERIAL or METRIC.")
    return db.save_settings(body.model_dump())


# --- shooting sessions --------------------------------------------------------------------------------------

@router.post("/shooting", dependencies=signed_in, status_code=202)
def start_shooting(
    video: UploadFile = File(...),
    playerId: int = Form(...),
    corners: str | None = Form(None),
    fovLongDeg: float | None = Form(None),
    captureFps: float | None = Form(None),
    shotType: str | None = Form(None),
    target: str | None = Form(None),
) -> dict:
    """
    Uploads a behind-the-shooter clip for the player and starts analysing it with the saved setup. shotType and target
    (see accuracy.TARGETS) say what the set was for, so shots can be scored against where the player was aiming.
    """
    _player(playerId)
    if corners is not None and pipeline.parse_corners(corners) is None:
        raise HTTPException(422, "corners must be 8 comma-separated numbers between 0 and 1.")
    try:
        shot_type, aim = accuracy.parse_shot_type(shotType), accuracy.parse_target(target)
    except ValueError as e:
        raise HTTPException(422, str(e)) from None
    s = db.get_settings()
    net = geometry.Net.parse(s["netWidthIn"], s["netHeightIn"], s["postIn"])
    setup = {
        "distanceFt": s["distanceFt"], "cameraBehindFt": s["cameraBehindFt"], "surface": s["surface"],
        "net": net.to_json(), "corners": corners, "fovLongDeg": fovLongDeg, "captureFps": captureFps,
        "fileName": os.path.basename(video.filename or "clip"),
        "shotType": shot_type, "target": aim,
    }
    session = db.create_shooting(playerId, setup)
    opts = {
        "distance_ft": s["distanceFt"], "camera_behind_ft": s["cameraBehindFt"], "corners": corners,
        "fov_long_deg": fovLongDeg, "capture_fps": captureFps, "track_puck": True, "annotate": True,
        "net": net.to_json(), "session_id": session["id"],
    }
    suffix = (os.path.splitext(video.filename or "")[1] or ".mp4").lower()
    try:
        job_id = jobs.enqueue("shooting", jobs.run_shooting, video.file, suffix, opts, meta={"session_id": session["id"]})
    except Exception:
        db.fail_shooting(session["id"], "Couldn't queue the analysis. Is the worker running?")
        raise
    db.set_shooting_job(session["id"], job_id)
    return db.get_shooting(session["id"])


@router.get("/players/{player_id}/shooting", dependencies=signed_in)
def list_shooting(player_id: int) -> list[dict]:
    _player(player_id)
    return [_with_accuracy(_settle(s)) for s in db.list_shooting(player_id)]


def _with_accuracy(s: dict) -> dict:
    """Adds target accuracy to a finished session that had a target. Worked out on read, so it follows the latest rules."""
    if s.get("status") == "done" and s.get("result"):
        s["accuracy"] = accuracy.session_accuracy(s["result"].get("shots") or [], s.get("setup") or {})
    return s


def _settle(s: dict, kind: str = "shooting") -> dict:
    """A session still marked processing whose job has gone (worker killed, or results expired) is marked failed."""
    if s["status"] != "processing" or not s.get("jobId"):
        return s
    from rq.exceptions import NoSuchJobError
    from rq.job import Job

    try:
        status = str(Job.fetch(s["jobId"], connection=jobs.queue().connection).get_status(refresh=True).value)
    except NoSuchJobError:
        status = "gone"
    if status in ("failed", "stopped", "canceled", "gone"):
        get, fail = (db.get_shooting, db.fail_shooting) if kind == "shooting" else (db.get_technique, db.fail_technique)
        fresh = get(s["id"], full=False)
        if fresh and fresh["status"] == "processing":  # the worker didn't get to record why
            fail(s["id"], "The analysis stopped before it finished. Try uploading the clip again.")
        return get(s["id"], full="result" in s) or s
    return s


@router.get("/shooting/{session_id}", dependencies=signed_in)
def get_shooting(session_id: int) -> dict:
    s = db.get_shooting(session_id)
    if s is None:
        raise HTTPException(404, "No such session.")
    return _with_accuracy(_settle(s))


@router.delete("/shooting/{session_id}", dependencies=signed_in, status_code=204)
def delete_shooting(session_id: int) -> None:
    if db.get_shooting(session_id, full=False) is None:
        raise HTTPException(404, "No such session.")
    db.delete_shooting(session_id)


@router.get("/media/{name}", dependencies=signed_in)
def media(name: str) -> FileResponse:
    path = db.media_path(name)
    if path is None:
        raise HTTPException(404, "Not found.")
    return FileResponse(path, headers={"Cache-Control": "private, max-age=86400"})


# --- technique checks ---------------------------------------------------------------------------------------

@router.post("/technique", dependencies=signed_in, status_code=202)
def start_technique(
    video: UploadFile = File(...),
    playerId: int = Form(...),
    shotType: str = Form("WRIST"),
    mode: str | None = Form(None, description="ai or local. Defaults to ai when the server has a Gemini key."),
) -> dict:
    """Uploads a side-view clip and starts a technique review: body tracking, then AI or pose-only scoring."""
    player = _player(playerId)
    shot_type = shotType.upper()
    if shot_type not in pose.SHOT_TYPES:
        raise HTTPException(422, "shotType must be WRIST, SNAP or SLAP.")
    ai_ready = coach.Gemini().configured
    mode = mode or ("ai" if ai_ready else "local")
    if mode not in ("ai", "local"):
        raise HTTPException(422, "mode must be ai or local.")
    if mode == "ai" and not ai_ready:
        raise HTTPException(422, "AI review isn't set up on this server (no GEMINI_API_KEY). Use the body-angles review instead.")
    if mode == "local" and not posetrack.available():
        raise HTTPException(422, "Body tracking isn't installed on this server.")
    surface = db.get_settings()["surface"]
    session = db.create_technique(playerId, shot_type, mode, surface)
    opts = {
        "player": {k: v for k, v in player.items() if k != "id"}, "shot_type": shot_type, "mode": mode,
        "ai_fps": 4, "ai_clip": "shots", "surface": surface, "session_id": session["id"],
    }
    suffix = (os.path.splitext(video.filename or "")[1] or ".mp4").lower()
    try:
        job_id = jobs.enqueue("technique", jobs.run_technique, video.file, suffix, opts, meta={"session_id": session["id"]})
    except Exception:
        db.fail_technique(session["id"], "Couldn't queue the analysis. Is the worker running?")
        raise
    db.set_technique_job(session["id"], job_id)
    return db.get_technique(session["id"])


@router.get("/players/{player_id}/technique", dependencies=signed_in)
def list_technique(player_id: int) -> list[dict]:
    _player(player_id)
    return [_settle(s, "technique") for s in db.list_technique(player_id)]


@router.get("/technique/{session_id}", dependencies=signed_in)
def get_technique(session_id: int) -> dict:
    s = db.get_technique(session_id)
    if s is None:
        raise HTTPException(404, "No such technique check.")
    return _settle(s, "technique")


@router.delete("/technique/{session_id}", dependencies=signed_in, status_code=204)
def delete_technique(session_id: int) -> None:
    if db.get_technique(session_id, full=False) is None:
        raise HTTPException(404, "No such technique check.")
    db.delete_technique(session_id)


# --- progress -----------------------------------------------------------------------------------------------

@router.get("/reference", dependencies=signed_in)
def reference() -> dict:
    return insights.reference()


@router.get("/players/{player_id}/progress", dependencies=signed_in)
def progress(player_id: int) -> dict:
    """Per-session trends for both kinds of session, plus shooting patterns across the player's recent shots."""
    _player(player_id)
    done = db.shooting_results(player_id)
    points = []
    all_shots: list[dict] = []
    for s in done:
        shots = (s.get("result") or {}).get("shots") or []
        all_shots += shots
        points.append({
            "id": s["id"], "createdAt": s["createdAt"], "shots": s["shots"], "goals": s["goals"], "posts": s["posts"],
            "misses": s["misses"], "avgMph": s["avgMph"], "maxMph": s["maxMph"],
            "scoredPct": round(s["goals"] * 100 / s["shots"], 1) if s["goals"] is not None and s["shots"] else None,
            "target": (s.get("setup") or {}).get("target"), "shotType": (s.get("setup") or {}).get("shotType"),
            "targetScore": (acc := accuracy.session_accuracy(shots, s.get("setup") or {})) and acc["weightedScore"],
            "hitPct": acc and acc["hitPct"],
        })
    net = (done[-1]["setup"].get("net") if done else None) or {"width_in": 72.0, "height_in": 48.0}
    scored = [p["scoredPct"] for p in points if p["scoredPct"] is not None]
    speed = [p["avgMph"] for p in points if p["avgMph"] is not None]
    targeted = [p["targetScore"] for p in points if p["targetScore"] is not None]
    technique = [t for t in reversed(db.list_technique(player_id)) if t["status"] == "done" and t["overall"] is not None]
    by_type = {}
    for t in pose.SHOT_TYPES:
        scores = [x["overall"] for x in technique if x["shotType"] == t]
        by_type[t] = insights.trend(scores)
    return {
        "shooting": {
            "sessions": points,
            "accuracyTrend": insights.trend(scored, threshold=5.0),
            "speedTrend": insights.trend(speed, threshold=1.5),
            "targetTrend": insights.trend(targeted, threshold=5.0),
            # Accuracy against the picked target, pooled over the last 10 targeted sessions.
            "targetAccuracy": accuracy.overall([s for s in done if (s.get("setup") or {}).get("target")][-10:]),
            "summary": insights.shooting_summary(all_shots, net["width_in"], net["height_in"]),
            # The latest 150 shots, drawn on the net of the latest session; most players shoot at one net.
            "recentShots": all_shots[-150:],
            "net": net,
        },
        "technique": {"sessions": technique, "trends": by_type},
    }
