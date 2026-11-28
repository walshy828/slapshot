"""The web app's API: sign-in, players, settings and shooting sessions that are kept on the server."""
from __future__ import annotations

import os

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, Response, UploadFile
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field

from . import auth, coach, db, geometry, jobs, pipeline, posetrack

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
) -> dict:
    """Uploads a behind-the-shooter clip for the player and starts analysing it with the saved setup."""
    _player(playerId)
    if corners is not None and pipeline.parse_corners(corners) is None:
        raise HTTPException(422, "corners must be 8 comma-separated numbers between 0 and 1.")
    s = db.get_settings()
    net = geometry.Net.parse(s["netWidthIn"], s["netHeightIn"], s["postIn"])
    setup = {
        "distanceFt": s["distanceFt"], "cameraBehindFt": s["cameraBehindFt"], "surface": s["surface"],
        "net": net.to_json(), "corners": corners, "fovLongDeg": fovLongDeg, "captureFps": captureFps,
        "fileName": os.path.basename(video.filename or "clip"),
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
    return [_settle(s) for s in db.list_shooting(player_id)]


def _settle(s: dict) -> dict:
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
        fresh = db.get_shooting(s["id"], full=False)
        if fresh and fresh["status"] == "processing":  # the worker didn't get to record why
            db.fail_shooting(s["id"], "The analysis stopped before it finished. Try uploading the clip again.")
        return db.get_shooting(s["id"], full="result" in s) or s
    return s


@router.get("/shooting/{session_id}", dependencies=signed_in)
def get_shooting(session_id: int) -> dict:
    s = db.get_shooting(session_id)
    if s is None:
        raise HTTPException(404, "No such session.")
    return _settle(s)


@router.delete("/shooting/{session_id}", dependencies=signed_in, status_code=204)
def delete_shooting(session_id: int) -> None:
    if db.get_shooting(session_id, full=False) is None:
        raise HTTPException(404, "No such session.")
    db.delete_shooting(session_id)


@router.get("/media/{name}", dependencies=signed_in)
def media(name: str) -> FileResponse:
    path = os.path.join(db.media_dir(), os.path.basename(name))
    if not os.path.isfile(path):
        raise HTTPException(404, "Not found.")
    return FileResponse(path, headers={"Cache-Control": "private, max-age=86400"})
