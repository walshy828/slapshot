"""HTTP API. Everything runs on this machine; clips are deleted as soon as they are analysed."""
from __future__ import annotations

import base64
import json
import os
import shutil
import tempfile

import cv2
import numpy as np
from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile

from . import pipeline
from .net_detect import detect_net

app = FastAPI(title="SlapShot vision", version=pipeline.VERSION)


def check_key(x_api_key: str | None = Header(default=None)) -> None:
    """If SLAPSHOT_API_KEY is set, callers must send it as the X-API-Key header."""
    want = os.environ.get("SLAPSHOT_API_KEY")
    if want and x_api_key != want:
        raise HTTPException(401, "Wrong or missing API key.")


def _save(upload: UploadFile) -> str:
    suffix = os.path.splitext(upload.filename or "")[1] or ".mp4"
    with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
        shutil.copyfileobj(upload.file, tmp)
        return tmp.name


def _json_list(text: str | None, what: str):
    if not text:
        return None
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise HTTPException(422, f"{what} must be JSON.")


@app.get("/health")
def health() -> dict:
    return {"ok": True, "version": pipeline.VERSION}


@app.post("/net/detect", dependencies=[Depends(check_key)])
def net_detect(video: UploadFile | None = File(None), image: UploadFile | None = File(None)) -> dict:
    """Proposes the net corners for the app's confirm-or-nudge screen, from one still frame or a whole clip."""
    if image is not None:
        frame = cv2.imdecode(np.frombuffer(image.file.read(), np.uint8), cv2.IMREAD_COLOR)
        if frame is None:
            raise HTTPException(422, "Could not read that image.")
        det = detect_net(frame)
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
        return pipeline.net_json(pipeline.locate_net(path))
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
) -> dict:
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
