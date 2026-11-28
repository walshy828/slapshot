"""Puck candidates from frame differencing, and robust trajectory search over them."""
from __future__ import annotations

from collections import deque
from dataclasses import dataclass, field

import cv2
import numpy as np

from . import geometry as geo

MAX_PER_FRAME = 60
#: A real shot is seen over at least this much of its path; a swaying body or a stick edge moves far less.
MIN_TRAVEL_M = 0.75


@dataclass
class Candidates:
    """Small moving blobs: parallel arrays, one row per blob."""

    frame: np.ndarray  # frame index
    uv: np.ndarray  # centroid, pixels
    fps: float
    n_frames: int

    def time(self, frame: np.ndarray | int) -> np.ndarray | float:
        return frame / self.fps


@dataclass
class Track:
    model: str
    q: np.ndarray
    cov: np.ndarray
    t_ref: float  # seconds on the video timeline where tau = 0
    frames: np.ndarray  # inlier frame indices
    uv: np.ndarray  # observed puck centre at each inlier frame
    rms_px: float
    span_frames: int = 0
    extras: dict = field(default_factory=dict)

    @property
    def score(self) -> int:
        return len(self.frames)


def sample_frames(path: str, count: int = 15) -> tuple[list[np.ndarray], dict]:
    """Evenly spaced frames for the background and net detection, plus basic video facts."""
    cap = cv2.VideoCapture(path)
    if not cap.isOpened():
        raise ValueError("Could not open the video.")
    total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
    fps = float(cap.get(cv2.CAP_PROP_FPS)) or 30.0
    step = max(1, total // count) if total > 0 else 10
    frames, i = [], 0
    while len(frames) < count:
        if not cap.grab():
            break
        if i % step == 0:
            ok, f = cap.retrieve()
            if ok:
                frames.append(f)
        i += 1
    cap.release()
    if not frames:
        raise ValueError("The video has no readable frames.")
    h, w = frames[0].shape[:2]
    return frames, {"width": w, "height": h, "fps": fps, "frames": total or i}


def find_candidates(path: str, cam: geo.Camera, fps: float, windows: list[tuple[float, float]] | None = None) -> Candidates:
    """Blobs that are puck-sized and present in this frame but not a moment before or after.

    Comparing each frame with one slightly earlier and one slightly later (rather than with a fixed background)
    ignores pucks already lying in the net, slow lighting changes and anything else that isn't moving right now.

    Frames are compared in colour, so a green or orange training puck shows up against a floor or tarp of the same
    brightness, and after removing broad shading, so the moving light bands that mains-powered lights cause at
    high frame rates aren't mistaken for motion.
    """
    cap = cv2.VideoCapture(path)
    if not cap.isOpened():
        raise ValueError("Could not open the video.")
    k = max(1, int(round(fps / 60.0)))
    cam_z = float(cam.position[2])
    f = cam.K[0, 0]
    d_far = f * geo.PUCK_D / (cam_z + 2.0)
    d_near = f * geo.PUCK_D / 1.5
    a_min = max(2.0, 0.08 * d_far * d_far)  # a flat puck seen from a low camera is a thin sliver
    a_max = 4.0 * d_near * d_near

    def wanted(idx: int) -> bool:
        if not windows:
            return True
        t = idx / fps
        return any(a - 0.1 <= t <= b + 0.1 for a, b in windows)

    # Shading is anything broader than a few pucks; the box filter's cost doesn't depend on its size.
    shade_k = int(max(31, 4 * d_near)) | 1

    def prep(frame: np.ndarray) -> np.ndarray:
        g = cv2.GaussianBlur(frame, (3, 3), 0)
        return cv2.subtract(g, cv2.blur(g, (shade_k, shade_k)), dtype=cv2.CV_16S)

    def strongest(d: np.ndarray) -> np.ndarray:
        b, g, r = cv2.split(d)
        return cv2.max(cv2.max(b, g), r)

    buf: deque[tuple[int, np.ndarray]] = deque(maxlen=2 * k + 1)
    out_f: list[int] = []
    out_uv: list[tuple[float, float]] = []
    idx = 0
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        buf.append((idx, prep(frame)))
        idx += 1
        if len(buf) < 2 * k + 1:
            continue
        mid_idx, mid = buf[k]
        if not wanted(mid_idx):
            continue
        # Largest change in any colour channel, against both neighbours.
        moving = cv2.min(strongest(cv2.absdiff(mid, buf[0][1])), strongest(cv2.absdiff(mid, buf[-1][1])))
        noise = float(np.median(moving[::8, ::8])) * 1.48 + 1.0
        thr = max(14.0, 5.0 * noise)
        mask = (moving > thr).astype(np.uint8)
        n, labels, stats, cents = cv2.connectedComponentsWithStats(mask, 8)
        if n <= 1 or n > 2000:  # nothing moving, or the whole frame moved (camera bumped)
            continue
        area = stats[1:, cv2.CC_STAT_AREA]
        bw = stats[1:, cv2.CC_STAT_WIDTH]
        bh = stats[1:, cv2.CC_STAT_HEIGHT]
        long_side = np.maximum(bw, bh)
        keep = (area >= a_min) & (area <= a_max) & (long_side <= 6 * d_near)
        ids = np.nonzero(keep)[0]
        if len(ids) > MAX_PER_FRAME:
            # Keep the strongest: mean difference inside each blob.
            strength = np.array([moving[labels == i + 1].mean() for i in ids])
            ids = ids[np.argsort(-strength)[:MAX_PER_FRAME]]
        for i in ids:
            out_f.append(mid_idx)
            out_uv.append((float(cents[i + 1][0]), float(cents[i + 1][1])))
    cap.release()
    return Candidates(np.array(out_f, dtype=np.int64), np.array(out_uv, dtype=np.float64).reshape(-1, 2), fps, idx)


def _inliers(model, cam, q, t_ref, cand_frames, cand_uv, fps, tol):
    """For each frame, the candidate nearest the predicted position if it is within `tol` pixels."""
    uniq = np.unique(cand_frames)
    pred = geo.reproject(model, cam, q, uniq / fps - t_ref)
    pos = np.searchsorted(uniq, cand_frames)
    err = np.linalg.norm(cand_uv - pred[pos], axis=1)
    ok = err <= tol
    if not ok.any():
        return np.array([], dtype=np.int64)
    idx = np.nonzero(ok)[0]
    # Best candidate per frame.
    order = idx[np.lexsort((err[idx], cand_frames[idx]))]
    first = np.concatenate([[True], np.diff(cand_frames[order]) != 0])
    return order[first]


def _longest_run(frames: np.ndarray, max_gap: int) -> slice:
    """Longest stretch of inlier frames with no gap longer than `max_gap` frames."""
    if len(frames) == 0:
        return slice(0, 0)
    breaks = np.nonzero(np.diff(frames) > max_gap)[0] + 1
    starts = np.concatenate([[0], breaks])
    ends = np.concatenate([breaks, [len(frames)]])
    i = int(np.argmax(ends - starts))
    return slice(int(starts[i]), int(ends[i]))


def _tracklets(uniq, by_frame, cuv, gap, tol, max_px):
    """Short chains of four sightings, `gap` frames apart, that move at a nearly steady rate across the image.

    Random triples almost never hit the puck three times when a swinging stick and a moving player fill each frame
    with other blobs; requiring four evenly stepping sightings throws nearly all of that clutter away up front.
    """
    out = []
    min_px = max(1.5, 0.5 * tol)
    for f in uniq:
        if not all((f + j * gap) in by_frame for j in (1, 2, 3)):
            continue
        ia, ib, ic, id_ = (by_frame[f + j * gap] for j in range(4))
        A, B, C, D = cuv[ia], cuv[ib], cuv[ic], cuv[id_]
        step = B[None, :, :] - A[:, None, :]
        dist = np.linalg.norm(step, axis=2)
        pa, pb = np.nonzero((dist >= min_px) & (dist <= max_px))
        if len(pa) == 0:
            continue
        reach = tol + 0.35 * dist[pa, pb]
        e2 = np.linalg.norm(C[None, :, :] - (B[pb] + step[pa, pb])[:, None, :], axis=2)
        pc = e2.argmin(axis=1)
        ok = e2[np.arange(len(pa)), pc] <= reach
        pa, pb, pc, reach = pa[ok], pb[ok], pc[ok], reach[ok]
        if len(pa) == 0:
            continue
        e3 = np.linalg.norm(D[None, :, :] - (2 * C[pc] - B[pb])[:, None, :], axis=2)
        pd = e3.argmin(axis=1)
        ok = e3[np.arange(len(pa)), pd] <= reach
        for a, b, c, d in zip(ia[pa[ok]], ib[pb[ok]], ic[pc[ok]], id_[pd[ok]]):
            out.append([int(a), int(b), int(c), int(d)])
    return out


def _grow(seed, cf, cuv, by_frame, tol, max_gap):
    """Follows a seed chain forward and backward frame by frame, as far as sightings keep lining up.

    Four sightings a few milliseconds apart cannot fix a 3D path (the solution collapses onto the camera), so the
    path is only solved once the chain spans a useful stretch of the flight.
    """
    chain = list(seed)
    for direction in (1, -1):
        a, b = (chain[-2], chain[-1]) if direction == 1 else (chain[1], chain[0])
        vel = (cuv[b] - cuv[a]) / (cf[b] - cf[a])  # pixels per frame, signed with the frame order
        last, f, missed = b, int(cf[b]), 0
        while missed <= max_gap:
            f += direction
            ids = by_frame.get(f)
            if ids is None:
                missed += 1
                continue
            pred = cuv[last] + vel * (f - cf[last])
            err = np.linalg.norm(cuv[ids] - pred, axis=1)
            j = int(err.argmin())
            if err[j] > tol + 0.35 * np.linalg.norm(vel * (f - cf[last])):
                missed += 1
                continue
            nxt = int(ids[j])
            vel = 0.5 * vel + 0.5 * (cuv[nxt] - cuv[last]) / (f - cf[last])
            last, missed = nxt, 0
            if direction == 1:
                chain.append(nxt)
            else:
                chain.insert(0, nxt)
    return chain


def _search_window(model, cam, cf, cuv, fps, tol, rng, iters, min_frames):
    uniq = np.unique(cf)
    need = geo.MIN_SAMPLES[model]
    if len(uniq) < max(min_frames, need):
        return None
    by_frame = {int(f): np.nonzero(cf == f)[0] for f in uniq}
    t_ref = float(uniq[0] / fps)
    max_gap = max(3, int(round(0.05 * fps)))
    best = None  # (score, inlier idx, q)

    seeds = _tracklets(uniq, by_frame, cuv, max(1, int(round(fps / 60.0))), tol, max_px=0.25 * max(cam.width, cam.height))
    if len(seeds) > iters:
        seeds = [seeds[i] for i in rng.choice(len(seeds), iters, replace=False)]
    used: set[int] = set()
    for seed in seeds:
        if all(i in used for i in seed):
            continue  # already part of a chain grown from an earlier seed
        sel = _grow(seed, cf, cuv, by_frame, tol, max_gap)
        used.update(sel)
        if len(sel) < max(min_frames, need + 1):
            continue
        tau = cf[sel] / fps - t_ref
        q = geo.fit_linear(model, cam, tau, cuv[sel])
        if q is None or not geo.plausible(model, cam, q, float(tau[0]), float(tau[-1])):
            continue
        # Count loosely first, then re-solve from what that gathered.
        inl = _inliers(model, cam, q, t_ref, cf, cuv, fps, 2 * tol)
        inl = inl[_longest_run(cf[inl], max_gap)]
        if len(inl) < need + 1 or (best is not None and len(inl) < 0.5 * best[0]):
            continue
        for _ in range(2):
            q2 = geo.fit_linear(model, cam, cf[inl] / fps - t_ref, cuv[inl])
            if q2 is None:
                break
            inl2 = _inliers(model, cam, q2, t_ref, cf, cuv, fps, tol)
            inl2 = inl2[_longest_run(cf[inl2], max_gap)]
            if len(inl2) < need + 1:
                break
            q, inl = q2, inl2
        else:
            if best is None or len(inl) > best[0]:
                best = (len(inl), inl, q)
                if len(inl) >= 0.9 * len(uniq):
                    break
    if best is None or best[0] < max(min_frames, need + 1):
        return None

    _, inl, q = best
    cov, rms = None, 0.0
    for step in range(3):
        tau = cf[inl] / fps - t_ref
        if step < 2:
            q_new = geo.fit_linear(model, cam, tau, cuv[inl])
            if q_new is None:
                break
            q = q_new
        else:
            q, cov, rms = geo.refine(model, cam, q, tau, cuv[inl])
        new = _inliers(model, cam, q, t_ref, cf, cuv, fps, tol)
        new = new[_longest_run(cf[new], max_gap)]
        if len(new) < max(min_frames, need + 1):
            return None
        inl = new
    tau = cf[inl] / fps - t_ref
    q, cov, rms = geo.refine(model, cam, q, tau, cuv[inl])
    if not geo.plausible(model, cam, q, float(tau[0]), float(tau[-1])):
        return None
    if np.linalg.norm(cuv[inl[-1]] - cuv[inl[0]]) < 3 * tol:
        return None
    ends = geo.positions(model, q, np.array([tau[0], tau[-1]]))
    if np.linalg.norm(ends[1] - ends[0]) < MIN_TRAVEL_M:
        return None
    frames = cf[inl]
    return Track(model, q, cov, t_ref, frames, cuv[inl], rms, span_frames=int(frames[-1] - frames[0] + 1))


def find_tracks(c: Candidates, cam: geo.Camera, seed: int = 0) -> list[Track]:
    """Every puck flight in the clip: slide a short window along the video and keep the best path in each."""
    if len(c.frame) == 0:
        return []
    rng = np.random.default_rng(seed)
    fps = c.fps
    tol = max(3.0, 0.003 * max(cam.width, cam.height))
    min_frames = 5 if fps < 60 else 6
    win = max(8, int(round(0.7 * fps)))
    step = max(2, int(round(0.2 * fps)))
    found: list[Track] = []
    start = int(c.frame.min())
    last = int(c.frame.max())
    while start <= last:
        sel = (c.frame >= start) & (c.frame < start + win)
        if sel.sum() >= min_frames:
            cf, cuv = c.frame[sel], c.uv[sel]
            per = {}
            for model in ("ice", "air"):
                per[model] = _search_window(model, cam, cf, cuv, fps, tol, rng, 600 if model == "ice" else 1500, min_frames)
            ice, air = per["ice"], per["air"]
            pick = None
            if ice and air:
                # The sliding model has fewer free parameters, so prefer it when it explains the sightings as well.
                pick = ice if ice.score >= 0.9 * air.score and ice.rms_px <= 1.3 * air.rms_px + 0.3 else air
            else:
                pick = ice or air
            if pick:
                found.append(pick)
        start += step

    found.sort(key=lambda t: (-t.score, t.rms_px))
    kept: list[Track] = []
    for t in found:
        a0, a1 = t.frames[0], t.frames[-1]
        pad = int(0.25 * fps)
        if all(a1 + pad < k.frames[0] or a0 - pad > k.frames[-1] for k in kept):
            kept.append(t)
    kept.sort(key=lambda t: t.frames[0])
    return kept
