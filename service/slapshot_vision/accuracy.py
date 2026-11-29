"""Accuracy against the target the player picked for a set: hits, aim bias and spread.

Net positions follow the shot records: netXIn is inches from the left post and netYIn inches down from the crossbar,
both from the shooter's view. Misses that were tracked carry a position too (outside the opening), so they count
toward bias and spread.
"""
from __future__ import annotations

import math

SHOT_TYPES = ("WRIST", "SNAP", "SLAP")

#: Target key → (label, column 0-2 from the left, row 0-2 from the top, difficulty). ANY is the whole opening.
#: Difficulty follows the finding that top corners are hit far less often than bottom ones (45% vs 67%).
TARGETS: dict[str, tuple[str, int | None, int | None, float]] = {
    "ANY": ("Anywhere in the net", None, None, 0.6),
    "TOP_LEFT": ("Top left", 0, 0, 1.3),
    "TOP_RIGHT": ("Top right", 2, 0, 1.3),
    "BOTTOM_LEFT": ("Bottom left", 0, 2, 1.0),
    "BOTTOM_RIGHT": ("Bottom right", 2, 2, 1.0),
    "FIVE_HOLE": ("Five hole (low centre)", 1, 2, 0.8),
}

#: Points for each outcome: in the target zone, in the net but outside it, off the iron, missed the net.
POINTS = {"HIT": 1.0, "NET": 0.4, "IRON": 0.2, "MISS": 0.0}
#: A puck centre this close outside the zone still counts as a hit: the puck's own radius.
TOLERANCE_IN = 1.5
#: Fewer placed shots than this is too few to call a bias or a spread.
MIN_PLACED = 3
#: Bias and spread below this many inches are good enough not to mention.
BIAS_TIP_IN = 6.0
SPREAD_TIP_IN = 10.0


def parse_target(value: str | None) -> str | None:
    """A target key, or None when not given. Raises ValueError for one that isn't known."""
    if value is None or value == "":
        return None
    v = value.upper()
    if v not in TARGETS:
        raise ValueError(f"target must be one of {', '.join(TARGETS)}.")
    return v


def parse_shot_type(value: str | None) -> str | None:
    if value is None or value == "":
        return None
    v = value.upper()
    if v not in SHOT_TYPES:
        raise ValueError(f"shotType must be one of {', '.join(SHOT_TYPES)}.")
    return v


def zone_box(target: str, width_in: float, height_in: float) -> tuple[float, float, float, float]:
    """(left, top, right, bottom) of the target zone in net inches; the whole opening for ANY."""
    _, col, row, _ = TARGETS[target]
    if col is None or row is None:
        return 0.0, 0.0, width_in, height_in
    cw, rh = width_in / 3, height_in / 3
    return col * cw, row * rh, (col + 1) * cw, (row + 1) * rh


def aim_point(target: str, width_in: float, height_in: float) -> tuple[float, float]:
    l, t, r, b = zone_box(target, width_in, height_in)
    return (l + r) / 2, (t + b) / 2


def outcome(shot: dict, target: str, width_in: float, height_in: float) -> str | None:
    """HIT, NET, IRON or MISS for one shot, or None when it can't be judged (unknown call, or a goal with no position)."""
    call = shot.get("call")
    if call == "MISS":
        return "MISS"
    if call in ("POST", "CROSSBAR"):
        return "IRON"
    if call != "GOAL":
        return None
    if target == "ANY":
        return "HIT"
    x, y = shot.get("netXIn"), shot.get("netYIn")
    if x is None or y is None:
        return None
    l, t, r, b = zone_box(target, width_in, height_in)
    inside = l - TOLERANCE_IN <= x <= r + TOLERANCE_IN and t - TOLERANCE_IN <= y <= b + TOLERANCE_IN
    return "HIT" if inside else "NET"


def offsets(shots: list[dict], target: str, width_in: float, height_in: float) -> list[tuple[float, float]]:
    """Each placed shot as (inches right of the aim point, inches above it)."""
    ax, ay = aim_point(target, width_in, height_in)
    return [(s["netXIn"] - ax, ay - s["netYIn"]) for s in shots
            if s.get("call") in ("GOAL", "POST", "CROSSBAR", "MISS") and s.get("netXIn") is not None and s.get("netYIn") is not None]


def bias_and_spread(points: list[tuple[float, float]]) -> dict | None:
    """
    Average offset from the aim point (bias: a fix to where you aim) and the typical distance of shots from their own
    average (spread: a fix to the motion). None with too few placed shots.
    """
    if len(points) < MIN_PLACED:
        return None
    n = len(points)
    bx = sum(p[0] for p in points) / n
    by = sum(p[1] for p in points) / n
    spread = math.sqrt(sum((p[0] - bx) ** 2 + (p[1] - by) ** 2 for p in points) / n)
    radial = sum(math.hypot(*p) for p in points) / n
    return {"placed": n, "biasRightIn": round(bx, 1), "biasUpIn": round(by, 1), "biasIn": round(math.hypot(bx, by), 1),
            "spreadIn": round(spread, 1), "avgErrorIn": round(radial, 1)}


def _direction(right: float, up: float) -> str:
    parts = []
    if abs(up) >= BIAS_TIP_IN / 2:
        parts.append("high" if up > 0 else "low")
    if abs(right) >= BIAS_TIP_IN / 2:
        parts.append("right" if right > 0 else "left")
    return " and ".join(parts) or "off"


def tips(bs: dict | None) -> list[str]:
    """Plain-language advice from bias and spread: aim problems and motion problems need different fixes."""
    if bs is None:
        return []
    out = []
    bias, spread = bs["biasIn"], bs["spreadIn"]
    if bias >= BIAS_TIP_IN and bias >= spread * 0.75:
        right, up = bs["biasRightIn"], bs["biasUpIn"]
        way = _direction(right, up)
        fixes = []
        # Only advise on a direction that is actually off, or a level group gets told to finish higher.
        if abs(up) >= BIAS_TIP_IN / 2:
            fixes.append("finish lower and roll the wrists over" if up > 0 else "open the blade and finish higher")
        if abs(right) >= BIAS_TIP_IN / 2:
            fixes.append("check the blade points at the target, not past it, when you finish")
        fix = " and ".join(fixes) or "check where the blade points at the finish"
        out.append(f"Your shots land about {bias:.0f} in {way} of the target on average. That's aim, not technique: "
                   f"{fix}, and pick a spot inside the target.")
    if spread >= SPREAD_TIP_IN:
        out.append(f"Shots scatter about {spread:.0f} in around their own centre. That's the motion changing from rep to rep: "
                   "slow down to a speed where you can repeat it, then build speed back up.")
    return out


def session_accuracy(shots: list[dict], setup: dict) -> dict | None:
    """Target accuracy for one session, or None when it had no target."""
    target = setup.get("target")
    if target not in TARGETS:
        return None
    net = setup.get("net") or {}
    w, h = float(net.get("width_in", 72.0)), float(net.get("height_in", 48.0))
    judged = [o for o in (outcome(s, target, w, h) for s in shots) if o is not None]
    hits = sum(o == "HIT" for o in judged)
    difficulty = TARGETS[target][3]
    raw = sum(POINTS[o] for o in judged) / len(judged) * 100 if judged else None
    bs = bias_and_spread(offsets(shots, target, w, h))
    return {
        "target": target, "label": TARGETS[target][0], "difficulty": difficulty,
        "judged": len(judged), "hits": hits,
        "hitPct": round(hits * 100 / len(judged)) if judged else None,
        "score": round(raw, 1) if raw is not None else None,
        "weightedScore": round(min(100.0, raw * difficulty), 1) if raw is not None else None,
        "box": list(zone_box(target, w, h)),
        "biasSpread": bs,
        "tips": tips(bs),
    }


def overall(sessions: list[dict]) -> dict:
    """
    Target accuracy pooled across sessions that had one. Offsets are measured from each shot's own aim point, so
    shots at different targets pool into one bias and spread.
    """
    judged = hits = 0
    points: list[tuple[float, float]] = []
    for s in sessions:
        setup = s.get("setup") or {}
        target = setup.get("target")
        if target not in TARGETS:
            continue
        net = setup.get("net") or {}
        w, h = float(net.get("width_in", 72.0)), float(net.get("height_in", 48.0))
        shots = (s.get("result") or {}).get("shots") or []
        out = [o for o in (outcome(x, target, w, h) for x in shots) if o is not None]
        judged += len(out)
        hits += sum(o == "HIT" for o in out)
        points += offsets(shots, target, w, h)
    bs = bias_and_spread(points)
    return {"judged": judged, "hits": hits, "hitPct": round(hits * 100 / judged) if judged else None,
            "biasSpread": bs, "tips": tips(bs)}
