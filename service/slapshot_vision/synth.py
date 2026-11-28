"""Renders a behind-the-shooter test clip with known shots, so the tracker can be checked against ground truth."""
from __future__ import annotations

import math
from dataclasses import dataclass

import cv2
import numpy as np

from . import geometry as geo


@dataclass
class SynthShot:
    t_release: float  # seconds into the clip
    release_xz: tuple[float, float]  # metres: X along the goal line, Z out from it
    target_x_in: float  # where it crosses the goal plane, inches from the left post
    target_up_in: float  # inches above the ice (ignored when sliding)
    speed_mph: float
    on_ice: bool = False

    def path(self):
        """(model, q, flight seconds) in the net frame with tau = 0 at release."""
        x0, z0 = self.release_xz
        tx, ty = self.target_x_in * geo.IN, self.target_up_in * geo.IN
        speed = self.speed_mph / geo.MPS_TO_MPH
        if self.on_ice:
            d = math.hypot(tx - x0, z0)
            T = d / speed
            return "ice", np.array([x0, z0, (tx - x0) / T, -z0 / T]), T
        y0 = geo.PUCK_HALF_THICK
        T = math.hypot(tx - x0, z0) / speed
        for _ in range(20):  # solve for the flight time that gives the requested launch speed
            v = np.array([(tx - x0) / T, (ty - y0) / T + 0.5 * geo.G * T, -z0 / T])
            T *= np.linalg.norm(v) / speed
        return "air", np.array([x0, y0, z0, *v]), T


def make_camera(width=1280, height=720, fov_long_deg=66.0, position=(1.6, 1.3, 9.5), look_at=(geo.NET_W / 2, 0.7, 0.0)) -> geo.Camera:
    K = geo.intrinsics(width, height, fov_long_deg)
    pos = np.array(position, dtype=np.float64)
    fwd = np.array(look_at, dtype=np.float64) - pos
    fwd /= np.linalg.norm(fwd)
    right = np.cross(fwd, np.array([0.0, 1.0, 0.0]))
    right /= np.linalg.norm(right)
    down = np.cross(fwd, right)
    R = np.stack([right, down, fwd])
    return geo.Camera(K, R, -R @ pos, width, height)


def _line3d(img, cam, a, b, color, thick_m):
    p = cam.project(np.array([a, b]))
    z = cam.depth(np.array([a, b])).mean()
    t = max(1, int(round(cam.K[0, 0] * thick_m / z)))
    cv2.line(img, tuple(p[0].round().astype(int)), tuple(p[1].round().astype(int)), color, t, cv2.LINE_AA)


def render(
    out_path: str,
    cam: geo.Camera,
    shots: list[SynthShot],
    fps: float = 120.0,
    duration: float | None = None,
    exposure: float = 1 / 1000,
    seed: int = 1,
    shooter: bool = True,
    net: geo.Net = geo.REGULATION,
    backdrop: tuple[int, int, int] = (150, 140, 130),
    floor: tuple[int, int, int] = (235, 232, 228),
    puck: tuple[int, int, int] = (20, 20, 20),
    flicker: float = 0.0,
) -> None:
    """`backdrop` and `floor` are BGR colours above and below the horizon (rink boards and ice by default; a
    basement is a dark tarp over tiles). `flicker` is the depth of the moving light bands that mains-powered lights
    cause at high frame rates, as a fraction of brightness."""
    rng = np.random.default_rng(seed)
    w, h = cam.width, cam.height
    duration = duration or (max(s.t_release for s in shots) + 1.2)

    # Static scene: boards above, ice below, with fixed texture.
    base = np.zeros((h, w, 3), np.uint8)
    horizon = int(cam.project(np.array([[net.W / 2, 0.0, -3.0]]))[0, 1])
    base[:horizon] = backdrop
    base[horizon:] = floor
    base = np.clip(base.astype(np.int16) + rng.integers(-6, 7, (h, w, 1)), 0, 255).astype(np.uint8)
    red = (40, 40, 205)
    post = net.post_in * geo.IN
    c = net.centerline_3d
    for a, b in ((c[3], c[0]), (c[0], c[1]), (c[1], c[2])):
        _line3d(base, cam, a, b, red, post)
    # Base frame running back from the posts, as on a real net.
    back = np.array([0.0, 0.0, -0.9])
    for a in (c[3], c[2]):
        _line3d(base, cam, a, a + back, red, post)
    _line3d(base, cam, c[3] + back, c[2] + back, red, post)
    # A few pucks already lying around.
    for x, z in ((0.4, -0.5), (2.6, 1.0), (-0.8, 2.0)):
        p = cam.project(np.array([[x, 0.01, z]]))[0]
        d = cam.puck_px(np.array([[x, 0.01, z]]))[0]
        cv2.ellipse(base, tuple(p.round().astype(int)), (max(1, int(d / 2)), max(1, int(d / 5))), 0, 0, 360, (25, 25, 25), -1, cv2.LINE_AA)

    paths = [s.path() for s in shots]
    writer = cv2.VideoWriter(out_path, cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
    if not writer.isOpened():
        raise RuntimeError("Could not open the video writer.")
    n = int(round(duration * fps))
    for i in range(n):
        t = i / fps
        img = base.copy()

        if shooter:
            # A player standing left of the puck line, swaying, with a stick that swings through each shot.
            sx, sz = shots[0].release_xz[0] - 0.7, shots[0].release_xz[1] + 0.2
            sway = 0.03 * math.sin(2 * math.pi * 0.7 * t)
            feet = np.array([sx + sway, 0.0, sz])
            head = feet + np.array([0.0, 1.7, 0.0])
            _line3d(img, cam, feet, head, (70, 40, 30), 0.45)
            swing = 0.0
            for s in shots:
                dt = t - s.t_release
                if -0.25 < dt < 0.35:
                    swing = math.sin(math.pi * (dt + 0.25) / 0.6)
            hands = feet + np.array([0.25, 1.0, 0.0])
            blade = np.array([sx + 0.7, 0.05 + 0.6 * swing * (swing > 0.5), sz - 0.2 - 0.9 * swing])
            _line3d(img, cam, hands, blade, (30, 30, 30), 0.03)

        for s, (model, q, T) in zip(shots, paths):
            dt = t - s.t_release
            # After the goal plane the puck carries on until the netting or the boards stop it.
            stop = T + (0.6 if model == "air" else 0.8) / max(1e-6, abs(geo.velocity(model, q, T)[2]))
            call = geo.classify(s.target_x_in, 0.5 if s.on_ice else s.target_up_in, net)
            if call["outcome"] == "MISS":
                stop = T + 2.5 / abs(geo.velocity(model, q, T)[2])
            elif call["outcome"] != "GOAL":
                stop = T
            if dt < 0:
                taus = [0.0, 0.0]  # waiting on the ice
            elif dt <= stop:
                taus = [max(0.0, dt - exposure), dt]
            else:
                continue
            pts = geo.positions(model, q, np.linspace(taus[0], taus[1], 4))
            uv = cam.project(pts)
            d = float(cam.puck_px(pts[-1:])[0])
            ax = (max(1, int(round(d / 2))), max(1, int(round(d / 4))))
            for p in uv:
                cv2.ellipse(img, tuple(p.round().astype(int)), ax, 0, 0, 360, puck, -1, cv2.LINE_AA)

        out = img.astype(np.float32) + rng.normal(0, 2.0, (h, w, 1))
        if flicker:
            # Rolling-shutter bands from 120 Hz lighting, drifting a little each frame.
            rows = np.arange(h, dtype=np.float32)[:, None, None]
            out *= 1.0 + flicker * np.sin(2 * np.pi * (rows / (h / 1.5) + 0.37 * i))
        writer.write(np.clip(out, 0, 255).astype(np.uint8))
    writer.release()


def default_shots() -> list[SynthShot]:
    rel = (1.4, 6.5)
    return [
        SynthShot(0.6, rel, 60.0, 38.0, 62.0),  # top right, in
        SynthShot(1.9, rel, 14.0, 0.0, 48.0, on_ice=True),  # along the ice, low left, in
        SynthShot(3.2, rel, 92.0, 30.0, 70.0),  # wide right
        SynthShot(4.5, rel, 36.0, 49.0, 55.0),  # off the crossbar
        SynthShot(5.8, rel, 8.0, 40.0, 78.0),  # top left, in
    ]
