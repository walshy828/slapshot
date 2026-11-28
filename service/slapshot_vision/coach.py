"""AI technique review with Gemini, run on the server so the API key never ships in an app.

A port of the Android app's Rubric.kt and GeminiProvider.kt; bump RUBRIC_VERSION in both when the prompt changes.
"""
from __future__ import annotations

import datetime as dt
import json
import mimetypes
import os
import time
from dataclasses import dataclass
from typing import Callable

import httpx

from .pose import SLAP, SNAP, WRIST, ShotAnalysis

RUBRIC_VERSION = 5
DEFAULT_MODEL = "gemini-3.8-flash"
BASE = "https://generativelanguage.googleapis.com"


class AnalysisError(Exception):
    """A failure with a message fit to show the player."""


# --- player -------------------------------------------------------------------------------------------------

LEVEL_LABELS = {
    "MITE": "Mite / 8U", "SQUIRT": "Squirt / 10U", "PEEWEE": "Peewee / 12U", "BANTAM": "Bantam / 14U",
    "U16": "U16 / Midget", "U18": "U18", "HS_JV": "High school JV", "HS_VARSITY": "High school varsity",
}


@dataclass
class Player:
    """The app's Player, sent as JSON. Enum fields use the app's names (e.g. shoots LEFT, level PEEWEE)."""

    name: str
    birthYear: int
    position: str
    shoots: str
    heightCm: float
    weightKg: float
    level: str
    yearsPlaying: int = 0
    stickFlex: int | None = None
    stickLengthIn: int | None = None
    goal: str = ""

    @classmethod
    def from_json(cls, data: dict) -> "Player":
        known = {k: data[k] for k in cls.__dataclass_fields__ if k in data}
        try:
            p = cls(**known)
        except TypeError as e:
            raise ValueError(f"player is missing a field: {e}") from None
        p.shoots = p.shoots.upper()
        if p.shoots not in ("LEFT", "RIGHT"):
            raise ValueError("player.shoots must be LEFT or RIGHT.")
        return p


# --- rubric -------------------------------------------------------------------------------------------------

CATEGORIES = [
    ("stance_balance", "Stance & balance",
     "Athletic base a little wider than the shoulders, knees bent, head up, weight centered and stable through release."),
    ("weight_transfer", "Weight transfer",
     "Weight loads onto the back side then drives into the front side (wrist/slap), or a short, quick transfer onto the front foot (snap). Timing is smooth, not early or late."),
    ("puck_position", "Puck position & hands",
     "Puck placed well relative to the feet, hands spaced about a forearm apart, puck cupped and controlled before release."),
    ("stick_loading", "Stick loading & flex",
     "Shaft is bent by pressure into the surface/puck (slap: backswing and strike just behind the puck; snap: partial load; wrist: blade drawn back and shaft bowed)."),
    ("rotation", "Hip & trunk rotation",
     "Power chain from legs through hips and shoulders; trunk rotates toward the target and keeps rotating after release."),
    ("release", "Release & wrist snap",
     "Wrist: puck rolls heel to toe and wrists snap. Snap: quick, compact release. Slap: clean contact with the puck at the front foot. No wasted motion before release."),
    ("follow_through", "Follow-through & aim",
     "Blade and body finish pointing at the target; follow-through height matches the intended shot; head and eyes on the target."),
]

WEIGHTS = {
    WRIST: {"stance_balance": .12, "weight_transfer": .20, "puck_position": .12, "stick_loading": .10,
            "rotation": .14, "release": .20, "follow_through": .12},
    SNAP: {"stance_balance": .12, "weight_transfer": .20, "puck_position": .12, "stick_loading": .10,
           "rotation": .12, "release": .22, "follow_through": .12},
    SLAP: {"stance_balance": .10, "weight_transfer": .18, "puck_position": .08, "stick_loading": .22,
           "rotation": .18, "release": .10, "follow_through": .14},
}


def overall(shot_type: str, categories: list[dict]) -> float:
    """Weighted 0-10 average over the categories present, clamped to the valid range."""
    w = WEIGHTS[shot_type]
    total = weight = 0.0
    for c in categories:
        if c.get("key") in w:
            total += max(0.0, min(10.0, float(c.get("score", 0)))) * w[c["key"]]
            weight += w[c["key"]]
    return 0.0 if weight == 0 else total / weight


_GUIDANCE = {
    WRIST: "WRIST SHOT: lower hand slides down the shaft, blade drawn back behind the rear leg, weight moves rear to front, "
           "puck rolls heel to toe along the curve, wrists snap, follow-through direction sets height and aim. Power comes mainly from legs and trunk, not arms.",
    SNAP: "SNAP SHOT: fastest release. Short, quick weight transfer onto the front foot, hands out in front, top hand pulls back and "
          "bottom hand pushes, puck close to the body, minimal wind-up. Power comes from sudden blade-puck contact with partial stick loading.",
    SLAP: "SLAP SHOT: backswing, blade strikes the surface just behind the puck so the shaft flexes, weight shifts back to front, hips and "
          "torso rotate, puck is met near the front foot, full follow-through.",
}


#: Where the player shoots: the app's Surface enum. Most use is off-ice at home.
SURFACES = {
    "SYNTHETIC": "off-ice at home on synthetic ice tiles or a shooting pad, in shoes rather than skates",
    "HARD_FLOOR": "off-ice at home on a concrete, wood or garage floor, in shoes rather than skates",
    "ICE": "on real ice, in skates",
}


def setting_note(surface: str) -> str:
    """What the AI is told about where the player shoots, so off-ice technique is judged as off-ice technique."""
    if surface != "ICE":
        return (f"SETTING: filmed {SURFACES[surface]}. Judge stance, balance and weight transfer for off-ice shooting: a player in "
                "shoes plants and pushes off differently from one on skates, so don't mark them down for that. Drills must fit a "
                "small home space such as a basement or garage with a net and a shooting surface.")
    return f"SETTING: filmed {SURFACES[surface]}."


def prompt(player: Player, shot_type: str, pose_context: str | None = None, clip_count: int = 0,
           surface: str = "SYNTHETIC") -> str:
    age = dt.date.today().year - player.birthYear
    cats = "\n".join(f"- {k} ({label}): {criteria}" for k, label, criteria in CATEGORIES)
    measured = ""
    if pose_context:
        measured = (
            f"\nMEASURED BODY ANGLES (on-device pose estimate from one camera; approximate, especially rotation):\n{pose_context}\n"
            "Use these numbers to support your scores for stance_balance, weight_transfer, rotation, release (timing only) and follow_through (hand height only) and cite them in notes "
            "where relevant. If they clearly conflict with what the video shows, trust the video.\n"
        )
    flex = f", stick flex {player.stickFlex}" if player.stickFlex is not None else ""
    goal = f" Player goal: {player.goal}." if player.goal.strip() else ""
    step1 = (
        f"1. The video is sent as {clip_count} short clip(s), one around each shot detected on the phone. Treat each clip as one shot (a clip may show no shot if detection was wrong). Judge each shot and the player's typical technique across them."
        if clip_count > 0 else
        "1. Count the shots in the video (expect about 3). Judge each shot and the player's typical technique across them."
    )
    level = LEVEL_LABELS.get(player.level, player.level)
    return f"""You are an experienced youth and high-school hockey shooting coach reviewing a short video of one player.

PLAYER: {player.name}, age about {age}, {round(player.heightCm)} cm, {round(player.weightKg)} kg, plays {player.position.lower()} at {level}, {player.yearsPlaying} years playing, shoots {player.shoots.lower()}{flex}.{goal}
{setting_note(surface)}
SHOT TYPE BEING EVALUATED: {shot_type}
{_GUIDANCE[shot_type]}
{measured}
TASK:
{step1}
2. Score each category below from 0 to 10 (decimals allowed). 5 is average for the player's level and age; 8+ is excellent for that level. Judge against what is realistic for their age, size and level.
{cats}
3. Give each category a one-sentence note citing what you actually saw.
4. List 2-3 strengths and 2-3 weaknesses (plain language, specific).
5. Give exactly 3 prioritized recommendations (priority 1 = most important). Each has a short coaching cue, one concrete drill with reps/sets that can be done {"at home" if surface != "ICE" else "at home or on the ice"}, and categoryKey: the single category key above that the recommendation mainly addresses.
6. Write a 2-sentence summary addressed to the parent/coach.

RULES:
- Only comment on what is visible. If the player, stick or puck are not clearly visible, the video shows no shot, or it is the wrong shot type, set videoUsable to false and explain in videoIssue. Do not invent scores.
- You cannot measure shot speed or whether the puck hit a target; do not claim to. Judge technique only.
- Be encouraging but honest. Keep language suitable for a youth player and their parent.
- Respond with JSON only, matching the provided schema, using exactly the category keys listed."""


def response_schema() -> dict:
    """Gemini responseSchema for ShotAnalysis."""
    s, n, i, b = {"type": "STRING"}, {"type": "NUMBER"}, {"type": "INTEGER"}, {"type": "BOOLEAN"}

    def obj(props: dict, required: list[str]) -> dict:
        return {"type": "OBJECT", "properties": props, "required": required}

    def arr(items: dict) -> dict:
        return {"type": "ARRAY", "items": items}

    return obj(
        {
            "videoUsable": b,
            "videoIssue": s,
            "shotsDetected": i,
            "summary": s,
            "shots": arr(obj({"index": i, "score": n, "note": s}, ["index", "score"])),
            "categories": arr(obj({"key": s, "score": n, "note": s}, ["key", "score", "note"])),
            "strengths": arr(s),
            "weaknesses": arr(s),
            "recommendations": arr(obj({"priority": i, "text": s, "drill": s, "categoryKey": s},
                                       ["priority", "text", "drill", "categoryKey"])),
        },
        ["videoUsable", "summary", "categories", "strengths", "weaknesses", "recommendations"],
    )


def video_parts(file_uri: str, mime: str, fps: int, clips: list[tuple[int, int]]) -> list[dict]:
    """One video part for the whole file, or one per clip window, all pointing at the same uploaded file."""
    def seconds(ms: int) -> str:
        return f"{ms // 1000}.{ms % 1000:03d}s"

    def part(clip: tuple[int, int] | None) -> dict:
        meta: dict = {"fps": fps}
        if clip is not None:
            meta["start_offset"] = seconds(clip[0])
            meta["end_offset"] = seconds(clip[1])
        return {"file_data": {"mime_type": mime, "file_uri": file_uri}, "video_metadata": meta}

    return [part(c) for c in clips] if clips else [part(None)]


def extract_text(response: dict) -> str:
    """The model's JSON text from a generateContent response."""
    parts = (((response.get("candidates") or [{}])[0].get("content") or {}).get("parts")) or []
    text = "".join(p.get("text", "") for p in parts if isinstance(p, dict))
    if not text.strip():
        reason = (response.get("promptFeedback") or {}).get("blockReason")
        raise AnalysisError(f"Gemini declined to analyze this video ({reason})." if reason else "Gemini returned an empty response.")
    return text


def parse(text: str) -> ShotAnalysis:
    t = text.strip().removeprefix("```json").removesuffix("```").strip()
    try:
        data = json.loads(t)
        known = {k: data[k] for k in ShotAnalysis.__dataclass_fields__ if k in data}
        return ShotAnalysis(**known)
    except (json.JSONDecodeError, TypeError, AttributeError) as e:
        raise AnalysisError("Could not read the analysis result. Try again.") from e


# --- Gemini client ------------------------------------------------------------------------------------------

class Gemini:
    """Files API resumable upload, wait for ACTIVE, generateContent with a JSON schema, then delete the file."""

    def __init__(self, api_key: str | None = None, model: str | None = None, client: httpx.Client | None = None,
                 poll_s: float = 2.0):
        self.key = (api_key if api_key is not None else os.environ.get("GEMINI_API_KEY", "")).strip()
        self.model = model or os.environ.get("GEMINI_MODEL") or DEFAULT_MODEL
        self.client = client or httpx.Client(timeout=httpx.Timeout(180.0, connect=30.0))
        self.poll_s = poll_s

    @property
    def configured(self) -> bool:
        return bool(self.key)

    def analyze(self, video: str, player: Player, shot_type: str, pose_context: str | None, fps: int,
                clips: list[tuple[int, int]], on_progress: Callable[[str], None] = lambda m: None,
                surface: str = "SYNTHETIC") -> ShotAnalysis:
        if not self.key:
            raise AnalysisError("AI review isn't set up on this server: GEMINI_API_KEY is not set.")
        mime = mimetypes.guess_type(video)[0] or "video/mp4"
        on_progress("Uploading video…")
        name, uri, state = self._upload(video, mime)
        try:
            on_progress("Processing video…")
            uri = self._wait_active(name, uri, state)
            on_progress("Analyzing technique…")
            return parse(self._generate(uri, mime, fps, clips, prompt(player, shot_type, pose_context, len(clips), surface)))
        finally:
            try:
                self.client.delete(f"{BASE}/v1beta/{name}", headers=self._h())
            except httpx.HTTPError:
                pass

    def _h(self, **extra: str) -> dict:
        return {"x-goog-api-key": self.key, **extra}

    def _check(self, step: str, r: httpx.Response) -> None:
        if r.is_success:
            return
        try:
            detail = r.json().get("error", {}).get("message")
        except ValueError:
            detail = None
        hint = {400: " Check the server's Gemini API key and model name.", 403: " Check the server's Gemini API key and model name.",
                429: " Rate limit reached; try again shortly."}.get(r.status_code, "")
        raise AnalysisError(f"{step} failed ({r.status_code}).{' ' + detail if detail else ''}{hint}")

    def _upload(self, video: str, mime: str) -> tuple[str, str, str]:
        size = os.path.getsize(video)
        r = self.client.post(
            f"{BASE}/upload/v1beta/files",
            headers=self._h(**{
                "X-Goog-Upload-Protocol": "resumable", "X-Goog-Upload-Command": "start",
                "X-Goog-Upload-Header-Content-Length": str(size), "X-Goog-Upload-Header-Content-Type": mime,
            }),
            json={"file": {"display_name": "slapshot"}},
        )
        self._check("Upload start", r)
        url = r.headers.get("x-goog-upload-url")
        if not url:
            raise AnalysisError("Upload URL missing from Gemini response.")
        with open(video, "rb") as f:
            r = self.client.post(url, headers={"X-Goog-Upload-Offset": "0", "X-Goog-Upload-Command": "upload, finalize",
                                               "Content-Type": mime, "Content-Length": str(size)}, content=f)
        self._check("Upload", r)
        file = r.json().get("file") or {}
        if not file.get("name"):
            raise AnalysisError("Uploaded file has no name.")
        return file["name"], file.get("uri", ""), file.get("state", "ACTIVE")

    def _wait_active(self, name: str, uri: str, state: str) -> str:
        for _ in range(60):
            if state == "ACTIVE":
                return uri
            if state == "FAILED":
                raise AnalysisError("Gemini could not process the video. Try recording again.")
            time.sleep(self.poll_s)
            r = self.client.get(f"{BASE}/v1beta/{name}", headers=self._h())
            self._check("File status", r)
            o = r.json()
            uri, state = o.get("uri", uri), o.get("state", "ACTIVE")
        raise AnalysisError("Timed out waiting for Gemini to process the video.")

    def _generate(self, uri: str, mime: str, fps: int, clips: list[tuple[int, int]], text: str) -> str:
        payload = {
            "contents": [{"parts": [*video_parts(uri, mime, fps, clips), {"text": text}]}],
            "generationConfig": {"responseMimeType": "application/json", "responseSchema": response_schema(), "temperature": 0.3},
        }
        r = self.client.post(f"{BASE}/v1beta/models/{self.model}:generateContent", headers=self._h(), json=payload)
        self._check("Analysis", r)
        return extract_text(r.json())
