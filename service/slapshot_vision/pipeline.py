"""Clip in, shots out: net, camera, puck paths, placement, outcome and speed."""
from __future__ import annotations

import math

import cv2
import numpy as np

from . import geometry as geo
from .net_detect import detect_net
from .puck import Track, find_candidates, find_tracks, sample_frames

VERSION = "vision-0.1"


def parse_corners(text: str | None) -> np.ndarray | None:
    """The app's NetCorners encoding: eight comma-separated normalized numbers, TL TR BR BL."""
    if not text:
        return None
    try:
        v = [float(x) for x in text.split(",")]
    except ValueError:
        return None
    return np.array(v, dtype=np.float64).reshape(4, 2) if len(v) == 8 else None


def _r(x: float, n: int = 1):
    return None if x is None or not math.isfinite(x) else round(float(x), n)


def locate_net(path: str, corners_norm: np.ndarray | None = None, net: geo.Net = geo.REGULATION) -> dict:
    """Net corners for a clip: the caller's if given, otherwise detected from the background."""
    frames, meta = sample_frames(path)
    background = np.median(np.stack(frames), axis=0).astype(np.uint8)
    w, h = meta["width"], meta["height"]
    if corners_norm is not None:
        corners = corners_norm * np.array([w, h])
        source, conf = "provided", 1.0
    else:
        det = detect_net(background, net)
        if det is None:
            return {"found": False, "meta": meta, "background": background}
        corners, source, conf = det.corners_px, "detected", det.confidence
    return {"found": True, "corners_px": corners, "source": source, "confidence": conf, "meta": meta, "background": background}


def net_json(net: dict) -> dict:
    if not net["found"]:
        return {"found": False}
    w, h = net["meta"]["width"], net["meta"]["height"]
    norm = net["corners_px"] / np.array([w, h])
    return {
        "found": True,
        "source": net["source"],
        "confidence": _r(net["confidence"], 2),
        "corners": ",".join(f"{v:.4f}" for v in norm.ravel()),  # same encoding as the app's NetCorners
    }


def _use_impact_sound(t: Track, cam: geo.Camera, heard_s: list[float], first_tau: float) -> bool:
    """Re-fits the path so it reaches the goal plane when the impact was heard. True if a sound matched."""
    d = geo.derive(t.model, t.q, first_tau)
    if d is None or not heard_s:
        return False
    cross = geo.positions(t.model, t.q, np.array([d.plane_tau]))[0]
    delay = float(np.linalg.norm(cam.position - cross)) / geo.SPEED_OF_SOUND  # sound travelling back to the phone
    at_plane = [h - delay - t.t_ref for h in heard_s]
    best = min(at_plane, key=lambda x: abs(x - d.plane_tau))
    off = abs(best - d.plane_tau)
    if off > 0.35:
        return False
    tau = t.frames / t.extras["fps"] - t.t_ref
    q, cov, rms = geo.refine(t.model, cam, t.q, tau, t.uv, plane_tau=best)
    # Further off, the sighting-only fit may have locked onto the wrong depth (slower, higher and further away
    # looks almost the same to one camera). Take the sound's timing only if the path still fits the sightings.
    if off > 0.12 and (rms > 1.2 * t.rms_px + 0.3 or not geo.plausible(t.model, cam, q, float(tau[0]), float(tau[-1]))):
        return False
    t.q, t.cov, t.rms_px = q, cov, rms
    return True


def _shot(index: int, t: Track, cam: geo.Camera, heard_s: list[float] | None = None) -> dict | None:
    first_tau = float(t.frames[0] / t.extras["fps"] - t.t_ref)
    last_tau = float(t.frames[-1] / t.extras["fps"] - t.t_ref)
    timed_by_sound = _use_impact_sound(t, cam, heard_s or [], first_tau)
    d = geo.derive(t.model, t.q, first_tau)
    if d is None:
        return None
    sig = geo.derived_sigmas(t.model, t.q, t.cov, first_tau)
    # A path whose speed or placement the sightings barely constrain is noise (a stick, a skate), not a shot.
    vague = [sig["speed_mps"] > 0.6 * d.speed_mps, max(sig["net_x_in"], sig["net_y_in"]) > 40.0]
    if any(vague) or not all(math.isfinite(v) for v in sig.values()):
        return None
    up = max(d.net_up_in, 0.0)
    call = geo.classify(d.net_x_in, up, cam.net)
    size = np.array([cam.width, cam.height])

    # Path to draw: from the release point to the goal plane.
    taus = np.linspace(d.release_tau, max(d.plane_tau, last_tau), 24)
    path = cam.project(geo.positions(t.model, t.q, taus)) / size
    impact = cam.project(geo.positions(t.model, t.q, np.array([d.plane_tau])))[0] / size

    seen_until = min(1.0, (last_tau - d.release_tau) / max(1e-6, d.plane_tau - d.release_tau))
    coverage = min(1.0, t.score / max(1, t.span_frames))
    spread = max(sig["net_x_in"], sig["net_y_in"])
    conf = coverage * min(1.0, 0.4 + 0.6 * seen_until)
    conf *= 1.0 / (1.0 + (spread / 4.0) ** 2) if math.isfinite(spread) else 0.3

    return {
        "index": index,
        "path_model": t.model,  # "air" = in flight, "ice" = sliding along the ice
        "release_ms": _r((t.t_ref + d.release_tau) * 1000, 0),
        "impact_ms": _r((t.t_ref + d.plane_tau) * 1000, 0),
        "outcome": call["outcome"],
        "zone": call["zone"],
        "miss": call["miss"],
        "margin_in": call["margin_in"],
        # True when the placement uncertainty is large enough that the call could flip (e.g. goal vs. crossbar).
        "close_call": bool(not math.isfinite(spread) or call["margin_in"] < 1.5 * spread),
        "timed_by_sound": timed_by_sound,
        # Same convention as the app's NetModel.netInches: from the left post, down from the crossbar.
        "net_x_in": _r(d.net_x_in),
        "net_y_in": _r(cam.net.height_in - up),
        "net_sigma_in": _r(spread),
        "speed_mph": _r(d.speed_mps * geo.MPS_TO_MPH),
        "speed_sigma_mph": _r(sig["speed_mps"] * geo.MPS_TO_MPH),
        "elevation_deg": _r(d.elevation_deg),
        "azimuth_deg": _r(d.azimuth_deg),
        "release_distance_ft": _r(d.release_xyz[2] / geo.FT),
        "release_lateral_ft": _r((d.release_xyz[0] - cam.net.W / 2) / geo.FT),
        "frames_seen": int(t.score),
        "fit_rms_px": _r(t.rms_px, 2),
        "confidence": _r(max(0.0, min(1.0, conf)), 2),
        "path": [[round(float(x), 4), round(float(y), 4)] for x, y in path],
        "impact_point": [round(float(impact[0]), 4), round(float(impact[1]), 4)],
        "seen": [[round(float(x), 4), round(float(y), 4)] for x, y in t.uv / size],
    }


def analyze(
    path: str,
    corners: str | None = None,
    fov_long_deg: float = 66.0,
    focal_px: float | None = None,
    capture_fps: float | None = None,
    windows_ms: list[tuple[float, float]] | None = None,
    impacts_ms: list[float] | None = None,
    net: geo.Net = geo.REGULATION,
) -> tuple[dict, np.ndarray]:
    """Full analysis. Returns the JSON-ready result and the background frame for drawing on.

    `capture_fps` overrides the file's frame rate for slow-motion files that were recorded fast but saved slow.
    `windows_ms` limits the puck search to those time ranges (for example around shots the app heard).
    `net` is the goal's size; a wrong size scales every distance and speed.
    `impacts_ms` are the times impact sounds were heard at the phone, on the video timeline. Each one that lines up
    with a tracked puck fixes when that puck reached the goal plane, which sharpens placement and speed.
    """
    goal = net
    net = locate_net(path, parse_corners(corners), goal)
    meta = net["meta"]
    fps = float(capture_fps or meta["fps"])
    result: dict = {
        "version": VERSION,
        "video": {"width": meta["width"], "height": meta["height"], "fps": _r(fps, 2), "frames": meta["frames"]},
        "net": net_json(net),
        "net_size": goal.to_json(),
        "camera": None,
        "shots": [],
        "warnings": [],
    }
    if fps < 100:
        result["warnings"].append(f"Recorded at {fps:.0f} fps; 120 fps or more gives far better puck tracking.")
    if not net["found"]:
        result["warnings"].append("No net found. Keep the whole red frame in view or send the corners.")
        return result, net["background"]

    w, h = meta["width"], meta["height"]
    cam = geo.solve_camera(net["corners_px"], geo.intrinsics(w, h, fov_long_deg, focal_px), w, h, goal)
    if cam is None:
        result["warnings"].append("Those net corners don't form a usable goal shape.")
        return result, net["background"]
    pos = cam.position
    result["camera"] = {
        "distance_to_goal_line_ft": _r(pos[2] / geo.FT),
        "height_ft": _r(pos[1] / geo.FT),
        "lateral_ft": _r((pos[0] - goal.W / 2) / geo.FT),
        "focal_px": _r(cam.K[0, 0], 0),
        "corner_fit_px": _r(cam.reproj_px, 2),
    }

    windows = [(a / 1000.0, b / 1000.0) for a, b in windows_ms] if windows_ms else None
    cands = find_candidates(path, cam, fps, windows)
    tracks = find_tracks(cands, cam)
    for t in tracks:
        t.extras["fps"] = fps
        shot = _shot(len(result["shots"]) + 1, t, cam, [m / 1000.0 for m in impacts_ms or []])
        if shot:
            result["shots"].append(shot)

    shots = result["shots"]
    result["summary"] = {
        "shots": len(shots),
        "goals": sum(s["outcome"] == "GOAL" for s in shots),
        "posts": sum(s["outcome"] in ("POST", "CROSSBAR") for s in shots),
        "misses": sum(s["outcome"] == "MISS" for s in shots),
        "avg_mph": _r(float(np.mean([s["speed_mph"] for s in shots])) if shots else float("nan")),
        "max_mph": _r(max((s["speed_mph"] for s in shots), default=float("nan"))),
    }
    return result, net["background"]


COLORS = {"GOAL": (80, 200, 60), "POST": (0, 190, 255), "CROSSBAR": (0, 190, 255), "MISS": (60, 60, 230)}


def annotate(background: np.ndarray, result: dict) -> np.ndarray:
    """Draws the net, target grid, each shot's path and where it crossed the goal line."""
    img = background.copy()
    h, w = img.shape[:2]
    size = np.array([w, h])
    scale = max(w, h) / 1280.0
    net = result.get("net") or {}
    if net.get("found"):
        c = parse_corners(net["corners"]) * size
        cv2.polylines(img, [c.round().astype(np.int32)], True, (255, 255, 0), max(1, int(2 * scale)))
        H, _ = cv2.findHomography(np.array([[0, 0], [1, 0], [1, 1], [0, 1]], dtype=np.float64), c)
        for f in (1 / 3, 2 / 3):
            for a, b in (((f, 0), (f, 1)), ((0, f), (1, f))):
                p = cv2.perspectiveTransform(np.array([[a, b]], dtype=np.float64).reshape(-1, 1, 2), H).reshape(2, 2)
                cv2.line(img, tuple(p[0].round().astype(int)), tuple(p[1].round().astype(int)), (255, 255, 0), 1)
    for s in result.get("shots", []):
        col = COLORS.get(s["outcome"], (255, 255, 255))
        pts = (np.array(s["path"]) * size).round().astype(np.int32)
        cv2.polylines(img, [pts], False, col, max(2, int(2 * scale)), cv2.LINE_AA)
        for p in np.array(s["seen"]) * size:
            cv2.circle(img, tuple(p.round().astype(int)), max(1, int(2 * scale)), (255, 255, 255), -1)
        ip = tuple((np.array(s["impact_point"]) * size).round().astype(int))
        cv2.circle(img, ip, int(7 * scale), col, -1, cv2.LINE_AA)
        cv2.circle(img, ip, int(7 * scale), (0, 0, 0), 1, cv2.LINE_AA)
        label = f"#{s['index']} {s['outcome']} {s['speed_mph']:.0f} mph"
        cv2.putText(img, label, (ip[0] + int(10 * scale), ip[1] - int(6 * scale)), cv2.FONT_HERSHEY_SIMPLEX, 0.5 * scale, (0, 0, 0), 3, cv2.LINE_AA)
        cv2.putText(img, label, (ip[0] + int(10 * scale), ip[1] - int(6 * scale)), cv2.FONT_HERSHEY_SIMPLEX, 0.5 * scale, col, 1, cv2.LINE_AA)
    return img
