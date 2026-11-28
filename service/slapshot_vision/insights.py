"""Patterns and trends for the web app's progress view, and the coaching reference shown with reports.

Ports of the Android app's ShootingInsights.kt, Trend.kt and ReferenceCatalog.kt; keep them in step.
"""
from __future__ import annotations

from urllib.parse import quote_plus

from . import coach, pose

#: Fewer tracked shots than this is too little to call anything a pattern.
MIN_SHOTS = 8


def trend(values: list[float], threshold: float = 0.3) -> str:
    """IMPROVING, FLAT, DECLINING or NOT_ENOUGH_DATA: the later half's average against the earlier half's."""
    if len(values) < 3:
        return "NOT_ENOUGH_DATA"
    half = len(values) // 2
    delta = sum(values[-half:]) / half - sum(values[:half]) / half
    return "IMPROVING" if delta > threshold else "DECLINING" if delta < -threshold else "FLAT"


def shooting_summary(shots: list[dict], net_width_in: float = 72.0, net_height_in: float = 48.0) -> dict:
    """Plain-language patterns in a player's shots: what is working and what to work on."""
    tracked = [s for s in shots if s.get("call") != "UNKNOWN"]
    goals = [s for s in tracked if s.get("call") == "GOAL"]
    misses = [s for s in tracked if s.get("call") == "MISS"]
    speeds = [s["mph"] for s in shots if s.get("mph") is not None]
    pct = round(len(goals) * 100 / len(tracked)) if tracked else None
    tips: list[str] = []
    if len(tracked) >= MIN_SHOTS:
        if len(misses) >= 3:
            high = sum("HIGH" in (s.get("miss") or "") for s in misses)
            left = sum("LEFT" in (s.get("miss") or "") for s in misses)
            right = sum("RIGHT" in (s.get("miss") or "") for s in misses)
            n = len(misses)
            if high * 2 >= n:
                tips.append(f"Most misses ({high} of {n}) go over the net. Finish with the blade lower and roll the wrists over; "
                            "the follow-through height sets the shot height.")
            elif left * 2 >= n:
                tips.append(f"Most misses ({left} of {n}) go wide left. Check where the blade points at the finish and pick a spot "
                            "inside the left post.")
            elif right * 2 >= n:
                tips.append(f"Most misses ({right} of {n}) go wide right. Check where the blade points at the finish and pick a spot "
                            "inside the right post.")
        placed = [s for s in goals if s.get("netXIn") is not None]
        if len(placed) >= 5:
            n = len(placed)
            left = sum(s["netXIn"] < net_width_in / 3 for s in placed)
            right = sum(s["netXIn"] >= net_width_in * 2 / 3 for s in placed)
            if left * 10 >= n * 6:
                tips.append(f"You score mostly on the left side ({left} of {n} goals). Spend a set aiming only at the right side.")
            if right * 10 >= n * 6:
                tips.append(f"You score mostly on the right side ({right} of {n} goals). Spend a set aiming only at the left side.")
            top = sum((s.get("netYIn") if s.get("netYIn") is not None else net_height_in) < net_height_in / 3 for s in placed)
            if top == 0:
                tips.append("None of your goals were in the top third of the net. Work on lifting the puck: open the blade and finish high.")
        goal_mph = [s["mph"] for s in goals if s.get("mph") is not None]
        miss_mph = [s["mph"] for s in misses if s.get("mph") is not None]
        if len(goal_mph) >= 3 and len(miss_mph) >= 3:
            gm, mm = sum(goal_mph) / len(goal_mph), sum(miss_mph) / len(miss_mph)
            if mm - gm >= 4.0:
                tips.append(f"Your misses average {mm:.0f} mph against {gm:.0f} mph for goals: you lose accuracy when you shoot harder. "
                            "Build speed up gradually while holding your target.")
        if not tips and pct is not None and pct >= 70:
            tips.append("Accuracy is strong. Move back a few feet or pick smaller targets (corners) to keep improving.")
    return {
        "tracked": len(tracked), "goals": len(goals), "scoringPct": pct,
        "avgMph": sum(speeds) / len(speeds) if speeds else None, "tips": tips, "minShots": MIN_SHOTS,
    }


# --- coaching reference -------------------------------------------------------------------------------------

_SEARCH = {
    "stance_balance": "stance and balance", "weight_transfer": "weight transfer",
    "puck_position": "puck position and hand placement", "stick_loading": "stick loading and flex",
    "rotation": "hip and trunk rotation", "release": "release", "follow_through": "follow through",
}

_SHARED = {
    "stance_balance": ["Feet a little wider than your shoulders", "Knees bent with your chest over your knees",
                       "Head up, eyes on the target", "Weight centered, not tipping forward or back"],
    "rotation": ["Hips start the turn, shoulders follow", "Chest turns toward the target", "Keep rotating after the puck is gone"],
    "follow_through": ["Blade points at the target when you finish", "Finish higher for a high shot, lower for a low shot",
                       "Head and eyes stay on the target"],
}

_BY_TYPE = {
    "weight_transfer": {
        pose.WRIST: ["Load onto the back leg as the blade draws back", "Drive onto the front leg as the puck starts to move",
                     "Smooth rhythm: no early or late shift"],
        pose.SNAP: ["Shift onto the leg nearest the blade", "Push into the front foot as you release", "Keep the whole motion short and smooth"],
        pose.SLAP: ["Weight on the back leg during the backswing", "Shift into the front foot at contact",
                    "Finish with your weight fully on the front leg"],
    },
    "puck_position": {
        pose.WRIST: ["Start the puck about mid-stance, then drag it toward the front foot", "Hands about a forearm apart",
                     "Puck cupped on the blade, not pushed away"],
        pose.SNAP: ["Puck close to your body, between your feet", "Hands out in front, about a forearm apart",
                    "Puck stays controlled until the quick release"],
        pose.SLAP: ["Puck lined up off your front foot", "Hands about a forearm apart, bottom hand low on the shaft",
                    "Eyes on the puck through the wind-up"],
    },
    "stick_loading": {
        pose.WRIST: ["Blade drawn back with the puck cupped", "Shaft bows as you press down and forward",
                     "The bend releases as the puck leaves the blade"],
        pose.SNAP: ["Quick press down into the stick", "Partial bend: no big wind-up", "Shaft springs forward at release"],
        pose.SLAP: ["Backswing, then strike the surface just behind the puck", "Shaft flexes as the blade hits the surface",
                    "Bottom hand pushes while the top hand pulls"],
    },
    "release": {
        pose.WRIST: ["Puck rolls heel to toe on the blade", "Wrists snap to finish the roll", "No extra motion before the release"],
        pose.SNAP: ["Quick, compact release", "Top hand pulls back while the bottom hand pushes",
                    "Puck leaves right after the blade makes contact"],
        pose.SLAP: ["Blade meets the puck near the front foot", "Clean, solid contact", "Sweep through the puck with no hitch"],
    },
}


def reference() -> dict:
    """Rubric categories, body-angle targets and what good looks like, for the web app to show with reports."""
    categories = []
    for key, label, criteria in coach.CATEGORIES:
        categories.append({
            "key": key, "label": label, "criteria": criteria,
            "checkpoints": {t: _SHARED.get(key) or _BY_TYPE.get(key, {}).get(t, []) for t in pose.SHOT_TYPES},
            "watch": {
                t: "https://www.youtube.com/results?search_query="
                + quote_plus(f"hockey {t.lower()} shot {_SEARCH.get(key, label)} technique")
                for t in pose.SHOT_TYPES
            },
        })
    metrics = [
        {"key": m.key, "label": m.label, "unit": m.unit, "explain": m.explain,
         "ranges": {t: list(pose.target_range(m.key, t)) for t in pose.SHOT_TYPES}}
        for m in pose.METRICS
    ]
    return {"categories": categories, "metrics": metrics, "weights": coach.WEIGHTS, "rubricVersion": coach.RUBRIC_VERSION}
