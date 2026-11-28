"""Body angles from pose landmarks, shot finding, and scoring without AI.

A port of the Android app's PoseMath.kt, LocalScorer.kt and SavedTrack.kt; keep them in step. Output field names
follow the app's Kotlin serializers (camelCase), so the app can decode them unchanged.
"""
from __future__ import annotations

import math
from dataclasses import asdict, dataclass, field
from typing import NamedTuple

WRIST, SNAP, SLAP = "WRIST", "SNAP", "SLAP"
SHOT_TYPES = (WRIST, SNAP, SLAP)


class P3(NamedTuple):
    """One landmark. Image landmarks are 0-1 of the frame; world landmarks are metres around the hips (y down)."""

    x: float
    y: float
    z: float = 0.0
    visibility: float = 1.0


@dataclass
class PoseFrame:
    """Pose for one video frame: 33 MediaPipe landmarks in image and world space (empty when nobody was found)."""

    t_ms: int
    image: list[P3]
    world: list[P3]


class Lm:
    NOSE = 0
    L_SHOULDER, R_SHOULDER = 11, 12
    L_ELBOW, R_ELBOW = 13, 14
    L_WRIST, R_WRIST = 15, 16
    L_HIP, R_HIP = 23, 24
    L_KNEE, R_KNEE = 25, 26
    L_ANKLE, R_ANKLE = 27, 28
    L_FOOT, R_FOOT = 31, 32


@dataclass(frozen=True)
class Sides:
    """
    Which side does what for this shooter. A left shot carries the stick on the left, so the left hand is the
    bottom hand and the right leg is the front (target-side) leg.
    """

    front_hip: int
    front_knee: int
    front_ankle: int
    back_hip: int
    back_knee: int
    back_ankle: int
    bottom_wrist: int

    @staticmethod
    def of(shoots: str) -> "Sides":
        if shoots.upper() == "LEFT":
            return Sides(Lm.R_HIP, Lm.R_KNEE, Lm.R_ANKLE, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE, Lm.L_WRIST)
        return Sides(Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE, Lm.R_HIP, Lm.R_KNEE, Lm.R_ANKLE, Lm.R_WRIST)


# --- geometry -----------------------------------------------------------------------------------------------

def _sub(a: P3, b: P3):
    return (a.x - b.x, a.y - b.y, a.z - b.z)


def _len(v) -> float:
    return math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])


def dist(a: P3, b: P3) -> float:
    return _len(_sub(a, b))


def mid(a: P3, b: P3) -> P3:
    return P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2, min(a.visibility, b.visibility))


def angle(a: P3, b: P3, c: P3) -> float:
    """Angle at b formed by a-b-c, in degrees (180 = straight)."""
    u, v = _sub(a, b), _sub(c, b)
    d = _len(u) * _len(v)
    if d == 0:
        return math.nan
    cos = max(-1.0, min(1.0, (u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) / d))
    return math.degrees(math.acos(cos))


def knee_flex(w: list[P3], hip: int, knee: int, ankle: int) -> float:
    """Knee bend in degrees: 0 = straight leg, larger = deeper bend."""
    return 180.0 - angle(w[hip], w[knee], w[ankle])


def trunk_lean(w: list[P3]) -> float:
    """Forward lean of the trunk (hip centre to shoulder centre) away from vertical, in degrees."""
    hips = mid(w[Lm.L_HIP], w[Lm.R_HIP])
    sh = mid(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
    return angle(P3(hips.x, hips.y - 1, hips.z), hips, sh)


def stance_ratio(w: list[P3]) -> float:
    """Ankle-to-ankle distance as a multiple of shoulder width."""
    shoulders = dist(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
    return math.nan if shoulders == 0 else dist(w[Lm.L_ANKLE], w[Lm.R_ANKLE]) / shoulders


def weight_position(w: list[P3], s: Sides) -> float:
    """Where the hips sit between the feet: 0 = over the back foot, 1 = over the front foot."""
    back = w[s.back_ankle]
    axis = _sub(w[s.front_ankle], back)
    l2 = axis[0] ** 2 + axis[1] ** 2 + axis[2] ** 2
    if l2 == 0:
        return math.nan
    h = _sub(mid(w[Lm.L_HIP], w[Lm.R_HIP]), back)
    return (h[0] * axis[0] + h[1] * axis[1] + h[2] * axis[2]) / l2


def shoulder_yaw(w: list[P3]) -> float:
    """Heading of the shoulder line in the ground plane, in degrees. Relies on estimated depth, so approximate."""
    l, r = w[Lm.L_SHOULDER], w[Lm.R_SHOULDER]
    return math.degrees(math.atan2(r.z - l.z, r.x - l.x))


def yaw_delta(a: float, b: float) -> float:
    """Smallest absolute difference between two headings."""
    d = math.fmod(a - b, 360.0)
    if d > 180:
        d -= 360
    if d < -180:
        d += 360
    return abs(d)


def median(values) -> float | None:
    v = sorted(x for x in values if math.isfinite(x))
    if not v:
        return None
    n = len(v)
    return v[n // 2] if n % 2 else (v[n // 2 - 1] + v[n // 2]) / 2


# --- targets ------------------------------------------------------------------------------------------------

@dataclass(frozen=True)
class PoseMetric:
    key: str
    label: str
    unit: str
    explain: str


METRICS = [
    PoseMetric("back_knee_load", "Back knee bend (load)", "°", "How much the back knee bends while loading onto the back leg."),
    PoseMetric("front_knee_release", "Front knee bend (release)", "°", "How much the front knee bends as the puck leaves the stick."),
    PoseMetric("trunk_lean", "Forward lean (release)", "°", "Chest-over-knees lean of the upper body from vertical."),
    PoseMetric("stance_width", "Stance width", "× shoulders", "Distance between the ankles compared with shoulder width."),
    PoseMetric("weight_shift", "Weight transfer", "of stance", "How far the hips travel from back foot toward front foot through the shot."),
    PoseMetric("shoulder_turn", "Shoulder turn (approx.)", "°", "How far the shoulders rotate from load to finish. Uses estimated depth, so treat it as rough."),
    PoseMetric("release_time", "Release time", "s", "Time from the deepest load on the back leg to the puck leaving the stick. Quicker gives the goalie less time to set."),
    PoseMetric("finish_balance", "Finish balance (sway)", "× torso", "How far the hips keep drifting after the finish. A held, balanced finish barely moves."),
    PoseMetric("follow_through_height", "Follow-through height", "× torso", "Bottom hand at the finish, above (+) or below (−) the shoulders. Sets the height of the shot."),
]
_METRIC = {m.key: m for m in METRICS}

#: Metrics where less is always better: the range's low end is the ideal and only HIGH counts as a miss.
ONE_SIDED = {"release_time", "finish_balance"}


def target_range(key: str, shot_type: str) -> tuple[float, float] | None:
    """Starting target ranges: coaching rules of thumb, not published standards."""
    if key == "release_time":
        return (0.0, {WRIST: 0.6, SNAP: 0.35, SLAP: 0.8}[shot_type])
    if key == "finish_balance":
        return (0.0, 0.3)
    if key == "follow_through_height":
        return (-1.0, {WRIST: 0.6, SNAP: 0.4, SLAP: 0.8}[shot_type])
    if key == "back_knee_load":
        return (25.0, 60.0) if shot_type == SNAP else (35.0, 70.0)
    if key == "front_knee_release":
        return (35.0, 70.0) if shot_type == SNAP else (40.0, 75.0)
    if key == "trunk_lean":
        return (25.0, 50.0) if shot_type == SLAP else (20.0, 45.0)
    if key == "stance_width":
        return (1.2, 2.2)
    if key == "weight_shift":
        return {WRIST: (0.35, 1.2), SNAP: (0.2, 1.0), SLAP: (0.4, 1.3)}[shot_type]
    if key == "shoulder_turn":
        return (20.0, 80.0) if shot_type == SNAP else (30.0, 100.0)
    return None


def status(key: str, shot_type: str, value: float) -> str | None:
    r = target_range(key, shot_type)
    if r is None:
        return None
    if value > r[1]:
        return "HIGH"
    return "LOW" if value < r[0] and key not in ONE_SIDED else "IN_RANGE"


def _round(x: float) -> int:
    return math.floor(x + 0.5)  # Kotlin roundToInt


def fmt(key: str, value: float) -> str:
    if key == "stance_width":
        return f"{value:.1f}×"
    if key == "weight_shift":
        return f"{_round(value * 100)}%"
    if key == "release_time":
        return f"{value:.2f} s"
    if key == "finish_balance":
        return f"{value:.2f}×"
    if key == "follow_through_height":
        return f"{value:+.1f}×"
    return f"{_round(value)}°"


def fmt_range(key: str, shot_type: str) -> str:
    r = target_range(key, shot_type)
    if r is None:
        return ""
    return f"≤{fmt(key, r[1])}" if key in ONE_SIDED else f"{fmt(key, r[0])}–{fmt(key, r[1])}"


# --- shots --------------------------------------------------------------------------------------------------

@dataclass
class ShotPose:
    releaseMs: int
    loadMs: int
    finishMs: int
    metrics: dict[str, float]


@dataclass
class PoseSummary:
    framesAnalyzed: int
    framesWithPlayer: int
    shots: list[ShotPose]
    #: Median of each metric across detected shots.
    metrics: dict[str, float]

    def to_json(self) -> dict:
        return asdict(self)


MIN_VISIBILITY = 0.5
MIN_PEAK_GAP_MS = 1_500
LOAD_WINDOW_MS = 1_000
FINISH_WINDOW_MS = 600
#: How long after the finish the hips are watched for drift.
HOLD_WINDOW_MS = 400
#: Fewer shots than this is too few to judge how alike they are.
MIN_CONSISTENCY_SHOTS = 3
#: Torso lengths per second below which hand movement is not treated as a shot.
MIN_RELEASE_SPEED = 3.0


def _usable(f: PoseFrame, s: Sides) -> bool:
    keys = (Lm.L_SHOULDER, Lm.R_SHOULDER, Lm.L_HIP, Lm.R_HIP, s.front_knee, s.back_knee, s.front_ankle, s.back_ankle, s.bottom_wrist)
    return len(f.image) >= 33 and len(f.world) >= 33 and all(f.image[k].visibility >= MIN_VISIBILITY for k in keys)


def hand_speeds(frames: list[PoseFrame], s: Sides, aspect: float) -> list[float]:
    """Bottom-hand speed for each frame, in torso lengths per second, lightly smoothed. Unusable frames get 0."""
    raw = [0.0] * len(frames)

    def px(p: P3) -> P3:
        # Image x and y are scaled separately; multiply x by width/height so distances are in one unit.
        return P3(p.x * aspect, p.y)

    for i in range(1, len(frames)):
        a, b = frames[i - 1], frames[i]
        if not _usable(a, s) or not _usable(b, s):
            continue
        dt = (b.t_ms - a.t_ms) / 1000.0
        if dt <= 0:
            continue
        torso = dist(px(mid(b.image[Lm.L_SHOULDER], b.image[Lm.R_SHOULDER])), px(mid(b.image[Lm.L_HIP], b.image[Lm.R_HIP])))
        if torso <= 0:
            continue
        raw[i] = dist(px(a.image[s.bottom_wrist]), px(b.image[s.bottom_wrist])) / torso / dt
    # 1-2-1 smoothing keeps the peak on the fastest frame instead of flattening it across neighbours.
    out = []
    for i in range(len(raw)):
        total, weight = raw[i] * 2, 2.0
        if i > 0:
            total += raw[i - 1]
            weight += 1
        if i < len(raw) - 1:
            total += raw[i + 1]
            weight += 1
        out.append(total / weight)
    return out


def find_releases(frames: list[PoseFrame], speeds: list[float]) -> list[int]:
    """Frame indices of likely releases: the fastest bottom-hand moments, at least 1.5 s apart."""
    if not speeds:
        return []
    threshold = max(MIN_RELEASE_SPEED, max(speeds) * 0.45)
    n = len(speeds)
    candidates = [
        i for i in range(n)
        if speeds[i] >= threshold and (i == 0 or speeds[i] >= speeds[i - 1]) and (i == n - 1 or speeds[i] >= speeds[i + 1])
    ]
    candidates.sort(key=lambda i: -speeds[i])  # stable, like Kotlin's sortedByDescending
    picked: list[int] = []
    for c in candidates:
        if all(abs(frames[p].t_ms - frames[c].t_ms) >= MIN_PEAK_GAP_MS for p in picked):
            picked.append(c)
    return sorted(picked, key=lambda i: frames[i].t_ms)


def analyze(frames: list[PoseFrame], shoots: str, aspect: float) -> PoseSummary:
    s = Sides.of(shoots)
    with_player = sum(1 for f in frames if _usable(f, s))
    speeds = hand_speeds(frames, s, aspect)
    shots = [sh for sh in (_shot_at(frames, i, s, aspect) for i in find_releases(frames, speeds)) if sh is not None]
    keys = []
    for sh in shots:
        keys += [k for k in sh.metrics if k not in keys]
    medians = {}
    for k in keys:
        m = median(sh.metrics[k] for sh in shots if k in sh.metrics)
        if m is not None:
            medians[k] = m
    return PoseSummary(len(frames), with_player, shots, medians)


def follow_through_height(w: list[P3], s: Sides) -> float:
    """Bottom hand above (+) or below (−) the shoulder centre, in torso lengths. World y points down."""
    sh = mid(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
    torso = dist(sh, mid(w[Lm.L_HIP], w[Lm.R_HIP]))
    return math.nan if torso == 0 else (sh.y - w[s.bottom_wrist].y) / torso


def finish_sway(frames: list[PoseFrame], finish: int, s: Sides, aspect: float) -> float:
    """
    Furthest the hip centre drifts in the image during the HOLD_WINDOW_MS after the finish, in torso lengths.
    World landmarks are centred on the hips, so this has to use image positions. NaN when too few frames follow.
    """
    def px(p: P3) -> P3:
        return P3(p.x * aspect, p.y)

    f0 = frames[finish]
    start = px(mid(f0.image[Lm.L_HIP], f0.image[Lm.R_HIP]))
    torso = dist(px(mid(f0.image[Lm.L_SHOULDER], f0.image[Lm.R_SHOULDER])), start)
    later = [f for f in frames if f0.t_ms < f.t_ms <= f0.t_ms + HOLD_WINDOW_MS and _usable(f, s)]
    if torso <= 0 or len(later) < 2:
        return math.nan
    return max(dist(px(mid(f.image[Lm.L_HIP], f.image[Lm.R_HIP])), start) for f in later) / torso


def _shot_at(frames: list[PoseFrame], release: int, s: Sides, aspect: float) -> ShotPose | None:
    r = frames[release]
    if not _usable(r, s):
        return None

    def window(lo: int, hi: int) -> list[int]:
        return [i for i, f in enumerate(frames) if lo <= f.t_ms <= hi and _usable(f, s)]

    def wp(i: int) -> float:
        return weight_position(frames[i].world, s)

    before = window(r.t_ms - LOAD_WINDOW_MS, r.t_ms)
    after = window(r.t_ms, r.t_ms + FINISH_WINDOW_MS)
    fin_before = [i for i in before if math.isfinite(wp(i))]
    fin_after = [i for i in after if math.isfinite(wp(i))]
    load = min(fin_before, key=wp) if fin_before else (before[0] if before else release)
    finish = max(fin_after, key=wp) if fin_after else (after[-1] if after else release)

    lw, rw, fw = frames[load].world, r.world, frames[finish].world
    m = {
        "back_knee_load": knee_flex(lw, s.back_hip, s.back_knee, s.back_ankle),
        "front_knee_release": knee_flex(rw, s.front_hip, s.front_knee, s.front_ankle),
        "trunk_lean": trunk_lean(rw),
        "stance_width": stance_ratio(rw),
        "weight_shift": wp(finish) - wp(load),
        "shoulder_turn": yaw_delta(shoulder_yaw(fw), shoulder_yaw(lw)),
        # No load frame before the release leaves nothing to time.
        "release_time": (r.t_ms - frames[load].t_ms) / 1000.0 if load != release else math.nan,
        "finish_balance": finish_sway(frames, finish, s, aspect),
        "follow_through_height": follow_through_height(fw, s),
    }
    return ShotPose(r.t_ms, frames[load].t_ms, frames[finish].t_ms, {k: v for k, v in m.items() if math.isfinite(v)})


def shot_windows(summary: PoseSummary, duration_ms: int) -> list[tuple[int, int]]:
    """
    Time ranges around each detected shot (1.2 s before release to 0.8 s after), merged where they overlap and
    clamped to the recording. Empty when no shots were found, meaning "send the whole clip".
    """
    merged: list[tuple[int, int]] = []
    for shot in sorted(summary.shots, key=lambda s: s.releaseMs):
        w = (max(0, shot.releaseMs - 1_200), min(duration_ms, shot.releaseMs + 800))
        if merged and w[0] <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(merged[-1][1], w[1]))
        elif w[1] > w[0]:
            merged.append(w)
    return merged


def prompt_context(summary: PoseSummary, shot_type: str) -> str | None:
    """Text block added to the AI prompt so its scores lean on measured angles."""
    if not summary.shots or not summary.metrics:
        return None
    lines = [
        f"- {m.label}: {fmt(m.key, summary.metrics[m.key])} (typical {fmt_range(m.key, shot_type)}). {m.explain}"
        for m in METRICS if m.key in summary.metrics
    ]
    c = consistency(summary, shot_type)
    if c is not None:
        lines.append(f"- Shot-to-shot consistency: {c:.1f}/10 (how alike the body measurements are from rep to rep; elite shooters repeat closely).")
    return (f"On-device pose tracking found {len(summary.shots)} shot(s). Median measurements across those shots:\n"
            + "\n".join(lines))


# --- skeleton track for the overlay -------------------------------------------------------------------------

def saved_track(frames: list[PoseFrame], summary: PoseSummary, shoots: str, aspect: float) -> dict:
    """The app's SavedTrack: image x/y × 1000 per landmark (-1 when hidden) plus both knee angles per frame."""
    s = Sides.of(shoots)

    def as_int(v: float) -> int:
        return _round(v) if math.isfinite(v) else -1

    out = []
    for f in frames:
        if len(f.image) < 33 or len(f.world) < 33:
            out.append({"t": f.t_ms, "xy": [], "frontKnee": -1, "backKnee": -1})
            continue
        xy: list[int] = []
        for p in f.image:
            xy += [-1, -1] if p.visibility < 0.5 else [_round(p.x * 1000), _round(p.y * 1000)]
        out.append({
            "t": f.t_ms,
            "xy": xy,
            "frontKnee": as_int(knee_flex(f.world, s.front_hip, s.front_knee, s.front_ankle)),
            "backKnee": as_int(knee_flex(f.world, s.back_hip, s.back_knee, s.back_ankle)),
        })
    return {"aspect": aspect, "shots": [asdict(sh) for sh in summary.shots], "frames": out}


# --- scoring without AI -------------------------------------------------------------------------------------

LOCAL_MODEL_NAME = "on-device pose v2"

#: Rubric category → metrics that feed it. Release is judged on timing alone and follow-through on hand height.
CATEGORY_METRICS = {
    "stance_balance": ["stance_width", "front_knee_release", "trunk_lean", "finish_balance"],
    "weight_transfer": ["weight_shift", "back_knee_load"],
    "rotation": ["shoulder_turn"],
    "release": ["release_time"],
    "follow_through": ["follow_through_height"],
}


def metric_score(value: float, low: float, high: float) -> float:
    """0-10: 8-10 inside the target range (10 at the middle), falling 8 points per range-width outside, min 1."""
    width = high - low
    if width <= 0:
        return 5.0
    centre = (low + high) / 2
    if low <= value <= high:
        return 10.0 - 2.0 * abs(value - centre) / (width / 2)
    d = low - value if value < low else value - high
    return max(1.0, 8.0 - 8.0 * d / width)


def one_sided_score(value: float, low: float, high: float) -> float:
    """0-10 where less is better: 10 at or below low, 8 at high, then the same fall-off as metric_score."""
    width = high - low
    if width <= 0:
        return 5.0
    if value <= low:
        return 10.0
    if value <= high:
        return 10.0 - 2.0 * (value - low) / width
    return max(1.0, 8.0 - 8.0 * (value - high) / width)


def _score(key: str, value: float, shot_type: str) -> float | None:
    r = target_range(key, shot_type)
    if r is None:
        return None
    return one_sided_score(value, *r) if key in ONE_SIDED else metric_score(value, *r)


def category_scores(metrics: dict[str, float], shot_type: str) -> list[dict]:
    """Each rubric category pose can see, scored as the mean of its metrics, with a note citing them."""
    out = []
    for cat, keys in CATEGORY_METRICS.items():
        parts = [(k, metrics[k], sc) for k in keys if k in metrics and (sc := _score(k, metrics[k], shot_type)) is not None]
        if not parts:
            continue
        note = "; ".join(f"{_METRIC[k].label}: {fmt(k, v)} (target {fmt_range(k, shot_type)})" for k, v, _ in parts)
        out.append({"key": cat, "score": sum(p[2] for p in parts) / len(parts), "note": note})
    return out


def consistency(summary: PoseSummary, shot_type: str) -> float | None:
    """
    0-10 for how alike the shots are: the mean spread (standard deviation) of each metric across shots, as a share of
    its target range. 10 at a spread of 0.1 range-widths or less, falling to 1 at 0.85. None with too few shots.
    """
    if len(summary.shots) < MIN_CONSISTENCY_SHOTS:
        return None
    spreads = []
    for m in METRICS:
        r = target_range(m.key, shot_type)
        vals = [sh.metrics[m.key] for sh in summary.shots if m.key in sh.metrics]
        if r is None or r[1] <= r[0] or len(vals) < MIN_CONSISTENCY_SHOTS:
            continue
        mean = sum(vals) / len(vals)
        sd = math.sqrt(sum((v - mean) ** 2 for v in vals) / (len(vals) - 1))
        spreads.append(sd / (r[1] - r[0]))
    if not spreads:
        return None
    return max(1.0, min(10.0, 10.0 - 12.0 * (sum(spreads) / len(spreads) - 0.1)))


@dataclass(frozen=True)
class Tip:
    cue: str
    drill: str


MAINTAIN = Tip(
    "Body angles are all in range. Keep the same base and work on getting the shot off faster.",
    "Quick-release reps: 3 sets of 10 shots, each released within one second of receiving the puck.",
)

_TIPS = {
    ("back_knee_load", True): Tip(
        "Sit lower on the back leg as you draw the puck back, so the legs can drive the shot.",
        "Loaded-leg holds: set up in shooting stance, sink onto the back leg and hold 3 s, then shoot. 3 sets of 8.",
    ),
    ("back_knee_load", False): Tip(
        "You're sinking too deep on the load; stay athletic so you can push off quickly.",
        "Mirror stance checks: 3 sets of 10 slow loads stopping at a comfortable quarter-squat depth.",
    ),
    ("front_knee_release", True): Tip(
        "Bend the front knee as you release so your weight drives through the puck instead of standing up.",
        "Lunge-and-shoot: step into a front-leg lunge on every release. 3 sets of 8 each side.",
    ),
    ("front_knee_release", False): Tip(
        "The front knee is collapsing; keep it bent but stable over the foot.",
        "Single-leg balance holds on the front leg, 3 × 20 s, then 10 shots focusing on a firm front knee.",
    ),
    ("trunk_lean", True): Tip(
        "Get your chest over your knees at release; standing upright costs power and lifts the puck.",
        "Chest-over-knees freeze: shoot and hold the finish for 2 s, checking your chest is over the front knee. 3 × 10.",
    ),
    ("trunk_lean", False): Tip(
        "You're bending too far at the waist; bend the knees more and keep the back flatter.",
        "Wall-sit holds 3 × 30 s, then 10 shots keeping the same knee bend with a tall chest.",
    ),
    ("stance_width", True): Tip(
        "Widen your stance a little beyond shoulder width for a stable base.",
        "Tape or chalk two marks a little wider than your shoulders and shoot 3 × 10 with feet on the marks.",
    ),
    ("stance_width", False): Tip(
        "Your feet are very wide, which slows the weight shift. Bring them in a little.",
        "Shoot 3 × 10 with feet on marks set just outside shoulder width.",
    ),
    ("weight_shift", True): Tip(
        "Move your weight from the back foot to the front foot through the shot instead of shooting flat-footed.",
        "Back-to-front rocking: rock weight back and forward 3 times, then shoot on the forward push. 3 × 10.",
    ),
    ("weight_shift", False): Tip(
        "You're lunging past the front foot; finish balanced over it.",
        "Shoot and freeze on the front leg for 2 s without stepping. 3 × 10.",
    ),
    ("shoulder_turn", True): Tip(
        "Turn the shoulders more: start sideways to the target and finish with your chest facing it.",
        "Medicine-ball or stick rotations 3 × 12 each side, then 10 shots focusing on finishing chest-to-target.",
    ),
    ("follow_through_height", True): Tip(
        "Your hands stop low after the puck leaves. Follow through toward the target so the blade finishes pointing where you aimed.",
        "Point-and-hold: shoot and freeze with the blade pointing at the target for 2 s. 3 × 10, picking a new target each set.",
    ),
    ("follow_through_height", False): Tip(
        "Your hands finish very high, which sends shots over the net. Finish around chest height unless you're aiming high.",
        "Target ladder: 5 pucks each at low glove, low blocker, high blocker, high glove, changing only how high you finish.",
    ),
}
_QUICK_RELEASE = Tip(
    "The puck takes a long time to leave the stick after you load. Shorten the draw and release as soon as the weight shifts.",
    "Catch-and-release: pass off a wall or rebounder and shoot within a 'one' count of the catch. 3 × 10.",
)
_HOLD_FINISH = Tip(
    "You keep drifting after the shot. Finish balanced over the front foot and hold it.",
    "Shoot-and-freeze: hold the finish on the front leg for 2 s without stepping or swaying. 3 × 10, then single-leg holds 3 × 20 s.",
)
for _st in (True, False):
    _TIPS[("release_time", _st)] = _QUICK_RELEASE
    _TIPS[("finish_balance", _st)] = _HOLD_FINISH
CONSISTENCY_TIP = Tip(
    "Your body position changes a lot from shot to shot. Use the same setup every rep so the good shots become the usual ones.",
    "Same-spot reps: tape marks for both feet and the puck, then 3 × 10 to one target from the exact same setup.",
)
_OVER_ROTATING = Tip(
    "You're over-rotating; finish with the chest facing the target, not past it.",
    "Shoot 3 × 10 and freeze the finish, checking the chest points at the target.",
)


def tip(key: str, st: str) -> Tip:
    return _TIPS.get((key, st == "LOW"), _OVER_ROTATING)


@dataclass
class ShotAnalysis:
    """The app's ShotAnalysis, from either the AI or the local scorer."""

    videoUsable: bool = True
    videoIssue: str = ""
    shotsDetected: int = 0
    summary: str = ""
    shots: list[dict] = field(default_factory=list)
    categories: list[dict] = field(default_factory=list)
    strengths: list[str] = field(default_factory=list)
    weaknesses: list[str] = field(default_factory=list)
    recommendations: list[dict] = field(default_factory=list)

    def to_json(self) -> dict:
        return asdict(self)


def local_score(summary: PoseSummary, shot_type: str) -> ShotAnalysis:
    """
    Scores technique from measured body angles alone. Only the categories pose tracking can see are scored: release
    on timing and follow-through on hand height. Stick loading and puck position need the stick and puck and are left out.
    """
    from .coach import overall  # coach imports this module, so import it late
    if not summary.shots or not summary.metrics:
        return ShotAnalysis(
            videoUsable=False,
            videoIssue=(
                "The player wasn't found in the video. Film from the side with the whole body in frame."
                if summary.framesWithPlayer == 0 else
                "No shots were detected. Film from the side with the whole body and stick in frame, and take clear, separate shots."
            ),
        )
    m = summary.metrics
    categories = category_scores(m, shot_type)

    scored = [(pm, m[pm.key], st) for pm in METRICS if pm.key in m and (st := status(pm.key, shot_type, m[pm.key])) is not None]
    strengths = [f"{pm.label} is in the target range ({fmt(pm.key, v)})" for pm, v, st in scored if st == "IN_RANGE"][:3]
    misses = sorted((x for x in scored if x[2] != "IN_RANGE"), key=lambda x: _score(x[0].key, x[1], shot_type) or 10.0)
    weaknesses = [
        f"{pm.label} is {'below' if st == 'LOW' else 'above'} target: {fmt(pm.key, v)} vs {fmt_range(pm.key, shot_type)}"
        for pm, v, st in misses[:3]
    ]
    recs = []
    for i, (pm, _, st) in enumerate(misses[:3]):
        t = tip(pm.key, st)
        cat = next((c for c, keys in CATEGORY_METRICS.items() if pm.key in keys), "")
        recs.append({"priority": i + 1, "text": t.cue, "drill": t.drill, "categoryKey": cat})

    c = consistency(summary, shot_type)
    if c is not None and c >= 7.5 and len(strengths) < 3:
        strengths.append(f"Shots look alike from rep to rep (consistency {c:.1f}/10)")
    if c is not None and c < 5.0:
        weaknesses = weaknesses[:2] + [f"Shots vary a lot from rep to rep (consistency {c:.1f}/10)"]
        if len(recs) < 3:
            recs.append({"priority": len(recs) + 1, "text": CONSISTENCY_TIP.cue, "drill": CONSISTENCY_TIP.drill,
                         "categoryKey": "stance_balance"})
    if not recs:
        recs = [{"priority": 1, "text": MAINTAIN.cue, "drill": MAINTAIN.drill, "categoryKey": "weight_transfer"}]

    # Each shot is scored the way the session is: per-category, then the shot type's category weights.
    shots = [{"index": i + 1, "score": overall(shot_type, category_scores(sh.metrics, shot_type)), "note": ""}
             for i, sh in enumerate(summary.shots)]
    in_range = sum(1 for x in scored if x[2] == "IN_RANGE")
    steady = f" Consistency across shots: {c:.1f}/10." if c is not None else ""
    return ShotAnalysis(
        videoUsable=True,
        shotsDetected=len(summary.shots),
        summary=(f"On-device review of {len(summary.shots)} shot(s): {in_range} of {len(scored)} body measurements are in the "
                 f"target range.{steady} Release is judged on timing and follow-through on hand height; stick loading and puck "
                 "position aren't scored in this mode, so switch to AI review in Settings for those."),
        shots=shots,
        categories=categories,
        strengths=strengths,
        weaknesses=weaknesses,
        recommendations=recs,
    )
