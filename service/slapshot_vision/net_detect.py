"""Finds the goal frame from its red posts and crossbar and returns the four inside corners of the opening."""
from __future__ import annotations

from dataclasses import dataclass

import cv2
import numpy as np

from .geometry import REGULATION, Net, opening_from_centerline


@dataclass
class NetDetection:
    corners_px: np.ndarray  # inside corners of the opening: TL, TR, BR, BL
    confidence: float  # 0-1: how much of the expected frame is actually red in the image


def red_mask(bgr: np.ndarray) -> np.ndarray:
    hsv = cv2.cvtColor(bgr, cv2.COLOR_BGR2HSV)
    lo = cv2.inRange(hsv, (0, 90, 60), (10, 255, 255))
    hi = cv2.inRange(hsv, (168, 90, 60), (180, 255, 255))
    return cv2.bitwise_or(lo, hi)


def _fit_line(pts: np.ndarray) -> tuple[np.ndarray, np.ndarray] | None:
    """Robust line through points: (point on line, unit direction)."""
    if len(pts) < 20:
        return None
    vx, vy, x0, y0 = cv2.fitLine(pts.astype(np.float32), cv2.DIST_HUBER, 0, 0.01, 0.01).ravel()
    return np.array([x0, y0], dtype=np.float64), np.array([vx, vy], dtype=np.float64)


def _dist(pts: np.ndarray, line) -> np.ndarray:
    p0, d = line
    rel = pts - p0
    return np.abs(rel[:, 0] * d[1] - rel[:, 1] * d[0])


def _refit(pts: np.ndarray, line, band: float):
    """Refits using only the points close to the first estimate, so base bars and clutter drop out."""
    for _ in range(2):
        if line is None:
            return None, pts[:0]
        near = pts[_dist(pts, line) <= band]
        line = _fit_line(near) or line
    return line, pts[_dist(pts, line) <= band]


def _intersect(a, b) -> np.ndarray | None:
    (p, d), (q, e) = a, b
    den = d[0] * e[1] - d[1] * e[0]
    if abs(den) < 1e-9:
        return None
    s = ((q[0] - p[0]) * e[1] - (q[1] - p[1]) * e[0]) / den
    return p + s * d


def _coverage(mask: np.ndarray, a: np.ndarray, b: np.ndarray, radius: int) -> float:
    """Fraction of sample points along a-b that have red nearby."""
    h, w = mask.shape
    hit = 0
    n = 40
    for s in np.linspace(0.03, 0.97, n):
        x, y = (a + s * (b - a)).round().astype(int)
        x0, x1, y0, y1 = max(0, x - radius), min(w, x + radius + 1), max(0, y - radius), min(h, y + radius + 1)
        if x1 > x0 and y1 > y0 and mask[y0:y1, x0:x1].any():
            hit += 1
    return hit / n


def _candidate(mask: np.ndarray, box: tuple[int, int, int, int], net: Net) -> NetDetection | None:
    x0, y0, bw, bh = box
    ys, xs = np.nonzero(mask[y0 : y0 + bh, x0 : x0 + bw])
    pts = np.stack([xs + x0, ys + y0], axis=1).astype(np.float64)
    if len(pts) < 100:
        return None
    band = max(3.0, 0.035 * bh)
    below_bar = pts[:, 1] > y0 + 0.18 * bh
    left = pts[(pts[:, 0] < x0 + 0.15 * bw) & below_bar]
    right = pts[(pts[:, 0] > x0 + 0.85 * bw) & below_bar]
    top = pts[(pts[:, 1] < y0 + 0.15 * bh) & (pts[:, 0] > x0 + 0.15 * bw) & (pts[:, 0] < x0 + 0.85 * bw)]

    l_line, l_pts = _refit(pts, _fit_line(left), band)
    r_line, r_pts = _refit(pts, _fit_line(right), band)
    t_line, _ = _refit(pts, _fit_line(top), band)
    if l_line is None or r_line is None or t_line is None or len(l_pts) < 20 or len(r_pts) < 20:
        return None
    # Posts should be closer to vertical than horizontal, the crossbar the reverse.
    if abs(l_line[1][1]) < 0.7 or abs(r_line[1][1]) < 0.7 or abs(t_line[1][0]) < 0.7:
        return None
    tl, tr = _intersect(l_line, t_line), _intersect(r_line, t_line)
    if tl is None or tr is None:
        return None

    def foot(line, near: np.ndarray) -> np.ndarray:
        # Lowest red point along the post = where it meets the ice.
        p0, d = line
        along = (near - p0) @ d * np.sign(d[1])
        return p0 + np.sign(d[1]) * d * np.percentile(along, 99)

    bl, br = foot(l_line, l_pts), foot(r_line, r_pts)
    center = np.array([tl, tr, br, bl])
    width = (np.linalg.norm(tr - tl) + np.linalg.norm(br - bl)) / 2
    height = (np.linalg.norm(bl - tl) + np.linalg.norm(br - tr)) / 2
    if height < 8 or width < 8:
        return None
    aspect = width / height
    if not (0.6 <= aspect <= 2.6):  # 1.5 head-on; narrower from an angle
        return None
    radius = int(max(2, band / 2))
    cover = min(_coverage(mask, tl, bl, radius), _coverage(mask, tr, br, radius), _coverage(mask, tl, tr, radius))
    shape = max(0.0, 1.0 - abs(aspect - net.width_in / net.height_in) / 1.5)
    return NetDetection(opening_from_centerline(center, net), float(cover * (0.6 + 0.4 * shape)))


def detect_net(bgr: np.ndarray, net: Net = REGULATION) -> NetDetection | None:
    """Best goal-frame candidate in a still frame, or None when nothing net-shaped and red is visible."""
    h, w = bgr.shape[:2]
    mask = red_mask(bgr)
    k = max(3, int(round(max(w, h) / 250)) | 1)
    closed = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_RECT, (k, k)))
    n, _, stats, _ = cv2.connectedComponentsWithStats(closed, 8)
    best: NetDetection | None = None
    for i in range(1, n):
        x, y, bw, bh, area = stats[i]
        if bh < 0.04 * h or bw < 0.04 * w or area < 0.0002 * w * h:
            continue
        if area / float(bw * bh) > 0.5:  # a goal frame is hollow; a solid red patch is something else
            continue
        cand = _candidate(mask, (int(x), int(y), int(bw), int(bh)), net)
        if cand and (best is None or cand.confidence > best.confidence):
            best = cand
    return best if best and best.confidence >= 0.35 else None
