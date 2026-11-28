"""Runs MediaPipe Pose Landmarker over a clip, with the same model and sampling rate as the Android app."""
from __future__ import annotations

import math
import os
from typing import Callable

import cv2

from .pose import P3, PoseFrame

#: Same model file the app bundles; the Docker image downloads it at build time.
MODEL_PATH = os.environ.get("SLAPSHOT_POSE_MODEL", "/models/pose_landmarker_full.task")
TARGET_FPS = 20.0


def available() -> bool:
    try:
        import mediapipe  # noqa: F401
    except ImportError:
        return False
    return os.path.exists(MODEL_PATH)


def track(path: str, on_progress: Callable[[int], None] = lambda pct: None) -> tuple[list[PoseFrame], float]:
    """Pose frames at about 20 fps plus the displayed frame's width/height ratio."""
    from mediapipe.tasks.python.core.base_options import BaseOptions
    from mediapipe.tasks.python.vision import pose_landmarker as pl
    from mediapipe.tasks.python.vision.core.image import Image, ImageFormat
    from mediapipe.tasks.python.vision.core.vision_task_running_mode import VisionTaskRunningMode

    if not os.path.exists(MODEL_PATH):
        raise ValueError(f"Pose model not found at {MODEL_PATH}.")
    cap = cv2.VideoCapture(path)
    if not cap.isOpened():
        raise ValueError("Could not open the video.")
    options = pl.PoseLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=MODEL_PATH),
        running_mode=VisionTaskRunningMode.VIDEO,
        num_poses=1,
    )
    frames: list[PoseFrame] = []
    aspect = 9 / 16
    try:
        fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
        total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)
        stride = max(1, math.floor(fps / TARGET_FPS + 0.5))  # Kotlin roundToInt
        with pl.PoseLandmarker.create_from_options(options) as landmarker:
            index, last_t, last_pct = 0, -1, -1
            while True:
                if index % stride:
                    if not cap.grab():
                        break
                    index += 1
                    continue
                ok, bgr = cap.read()
                if not ok:
                    break
                t = int(index * 1000.0 / fps)
                index += 1
                if t <= last_t:
                    continue
                last_t = t
                h, w = bgr.shape[:2]
                aspect = w / h  # OpenCV applies the rotation tag, so this is the upright frame
                rgb = cv2.cvtColor(bgr, cv2.COLOR_BGR2RGB)
                result = landmarker.detect_for_video(Image(image_format=ImageFormat.SRGB, data=rgb), t)
                img = result.pose_landmarks[0] if result.pose_landmarks else None
                world = result.pose_world_landmarks[0] if result.pose_world_landmarks else None
                if img is None or world is None:
                    frames.append(PoseFrame(t, [], []))
                else:
                    def p3(lm) -> P3:
                        return P3(lm.x, lm.y, lm.z, 1.0 if lm.visibility is None else lm.visibility)

                    frames.append(PoseFrame(t, [p3(l) for l in img], [p3(l) for l in world]))
                if total:
                    pct = min(100, index * 100 // total)
                    if pct != last_pct:
                        on_progress(pct)
                        last_pct = pct
    finally:
        cap.release()
    return frames, aspect
