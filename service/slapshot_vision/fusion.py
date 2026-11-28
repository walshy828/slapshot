"""Combines what was heard with what was tracked. A port of ShotFusion in the app's Vision.kt; keep them in step."""
from __future__ import annotations

from .audio import ShotEvent

#: A heard shot and a tracked shot this close together in time are the same shot.
MATCH_MS = 300.0
#: A track seen for less than this, with no sound to back it up, is more likely a stick or a body than a puck.
SILENT_MIN_SEEN_S = 0.1
CALLS = ("GOAL", "POST", "CROSSBAR", "MISS", "UNKNOWN")


def _gap(a: ShotEvent, v: dict) -> float:
    gaps = []
    if a.impactMs is not None and v.get("impact_ms") is not None:
        gaps.append(abs(a.impactMs - v["impact_ms"]))
    if a.releaseMs is not None and v.get("release_ms") is not None:
        gaps.append(abs(a.releaseMs - v["release_ms"]))
    return min(gaps) if gaps else float("inf")


def merge(audio: list[ShotEvent], vision: list[dict], trust_tracked_speed: bool, tracking_worked: bool = False,
          fps: float | None = None) -> tuple[list[dict], int]:
    """
    Pairs each tracked puck with the sound of the same shot. Tracking decides where the puck went; the sound adds
    the ring of a post and a second speed measurement. trust_tracked_speed is False when the lens is unknown, where
    the sound-timed speed wins.

    Shots that were only heard are kept as UNKNOWN (or POST when they rang), unless tracking_worked (the net was
    found and the camera solved): then a heard shot tracking never saw is more likely a stray sound, and only posts
    are kept. When sound was heard at all, a track seen only briefly with no sound of its own is dropped too.
    Returns the shots and how many were left out.
    """
    used = [False] * len(audio)
    out: list[dict] = []
    dropped = 0
    for v in vision:
        vt = v.get("impact_ms") if v.get("impact_ms") is not None else v.get("release_ms")
        free = [i for i in range(len(audio)) if not used[i]]
        best = min(free, key=lambda i: _gap(audio[i], v)) if free else None
        a = None
        if best is not None and vt is not None and _gap(audio[best], v) <= MATCH_MS:
            used[best] = True
            a = audio[best]
        if a is None and audio and fps and v.get("frames_seen", 1_000) < SILENT_MIN_SEEN_S * fps:
            dropped += 1
            continue
        rang = a is not None and a.outcome == "POST"
        call = v.get("outcome") if v.get("outcome") in CALLS else "UNKNOWN"
        # Tracking couldn't separate "just in" from "off the iron", and the iron was heard.
        if call == "GOAL" and v.get("close_call") and rang:
            call = "POST"
        use_sound = a is not None and a.mph is not None and (not trust_tracked_speed or v.get("speed_mph") is None)
        path = [p for p in v.get("path") or [] if len(p) == 2]
        ip = v.get("impact_point") or []
        out.append({
            "releaseMs": v.get("release_ms") if v.get("release_ms") is not None else (a.releaseMs if a else None),
            "impactMs": v.get("impact_ms") if v.get("impact_ms") is not None else (a.impactMs if a else None),
            "call": call,
            "zone": v.get("zone") if call != "MISS" else None,
            "miss": v.get("miss"),
            "netXIn": v.get("net_x_in"), "netYIn": v.get("net_y_in"), "netSigmaIn": v.get("net_sigma_in"),
            "mph": a.mph if use_sound else v.get("speed_mph"),
            "mphSource": "sound" if use_sound else ("tracking" if v.get("speed_mph") is not None else None),
            "elevationDeg": v.get("elevation_deg"), "azimuthDeg": v.get("azimuth_deg"),
            "releaseDistanceFt": v.get("release_distance_ft"),
            "confidence": v.get("confidence"),
            "closeCall": bool(v.get("close_call")) and not (rang and call == "POST"),
            "heardRing": rang,
            "path": path,
            "impactPoint": ip if len(ip) == 2 else None,
        })
    for i, a in enumerate(audio):
        if used[i]:
            continue
        rang = a.outcome == "POST"
        if tracking_worked and not rang:
            dropped += 1
            continue
        out.append({
            "releaseMs": a.releaseMs, "impactMs": a.impactMs, "call": "POST" if rang else "UNKNOWN",
            "zone": None, "miss": None, "netXIn": None, "netYIn": None, "netSigmaIn": None,
            "mph": a.mph, "mphSource": "sound" if a.mph is not None else None,
            "elevationDeg": None, "azimuthDeg": None, "releaseDistanceFt": None, "confidence": None,
            "closeCall": False, "heardRing": rang, "path": [], "impactPoint": None,
        })

    def key(s: dict) -> float:
        return s["releaseMs"] if s["releaseMs"] is not None else (s["impactMs"] if s["impactMs"] is not None else 0.0)

    out.sort(key=key)
    return [{"number": i + 1, **s} for i, s in enumerate(out)], dropped
