"""Server-side ports of the app's audio, pose, scoring and Gemini code, plus the background job API.

The audio, pose and scoring cases mirror the app's ShootingTest.kt, PoseMathTest.kt and LogicTest.kt, so the
two implementations are held to the same expectations.
"""
import json
import math
import os
import shutil
import subprocess
import wave

import httpx
import numpy as np
import pytest

from slapshot_vision import audio, coach, fusion, jobs, pose, posetrack, synth
from slapshot_vision.pose import P3, Lm, PoseFrame

SR = 48_000
GEOM = audio.ShotGeometry.feet(20.0, 8.0)
SOUND_EXTRA_MS = GEOM.distance_m / audio.SPEED_OF_SOUND * 1000
HAVE_FFMPEG = shutil.which("ffmpeg") is not None and shutil.which("ffprobe") is not None


def impact_at(release_ms: float, mph: float) -> float:
    return release_ms + GEOM.distance_m / (mph / audio.MPS_TO_MPH) * 1000 + SOUND_EXTRA_MS


class Clip:
    def __init__(self, seconds: float, seed: int = 7):
        self.rng = np.random.default_rng(seed)
        self.s = ((self.rng.random(int(seconds * SR)) * 2 - 1) * 0.001).astype(np.float32)

    def click(self, ms: float, amp: float, decay_ms: float = 4.0):
        """Broadband crack: a stick strike or the puck hitting the net/backstop."""
        start = int(ms * SR / 1000)
        n = min(SR // 20, len(self.s) - start)
        i = np.arange(n)
        self.s[start:start + n] += ((self.rng.random(n) * 2 - 1) * amp * np.exp(-i * 1000.0 / SR / decay_ms)).astype(np.float32)

    def ping(self, ms: float, amp: float, hz: float = 3_200.0):
        """Metallic post: a crack plus a ringing tone."""
        self.click(ms, amp)
        start = int(ms * SR / 1000)
        n = min(SR, len(self.s) - start)
        i = np.arange(n)
        self.s[start:start + n] += (amp * 0.6 * np.exp(-i / SR / 0.3) * np.sin(2 * np.pi * hz * i / SR)).astype(np.float32)


# --- audio --------------------------------------------------------------------------------------------------

def test_finds_shots_posts_and_speed():
    c = Clip(12)
    c.click(1_000, 0.8)                        # shot 1 release
    c.click(impact_at(1_000, 60), 0.4)         # ... hits the backstop at 60 mph
    c.click(impact_at(1_000, 60) + 300, 0.15)  # puck dropping: should be ignored
    c.click(4_000, 0.8)                        # shot 2 release
    c.ping(impact_at(4_000, 45), 0.4)          # ... rings the post at 45 mph
    c.click(7_000, 0.8)                        # shot 3: nothing heard after
    c.ping(10_000, 0.5)                        # shot 4: quiet release, only the post heard

    r = audio.analyze(c.s, SR, 0.0, GEOM)
    assert len(r.events) == 4, r.events
    a, b, d, e = r.events
    assert a.outcome == "HIT" and a.releaseMs == pytest.approx(1_000, abs=2) and a.mph == pytest.approx(60, abs=1.5)
    assert b.outcome == "POST" and b.mph == pytest.approx(45, abs=1.5)
    assert d.outcome == "NO_IMPACT" and d.mph is None
    assert e.outcome == "POST" and e.releaseMs is None and e.mph is None
    assert len(r.envelope) == 1_200


def test_start_offset_shifts_times():
    c = Clip(3)
    c.click(1_000, 0.8)
    (only,) = audio.analyze(c.s, SR, 250.0, GEOM).events
    assert only.releaseMs == pytest.approx(1_250, abs=2)


def test_quiet_sounds_are_ignored():
    c = Clip(4)
    c.click(1_000, 0.8)
    c.click(2_500, 0.02)  # stickhandling tap, ~32 dB quieter
    (only,) = audio.detect_onsets(c.s, SR, 0.0)
    assert not only.isRing


def test_silence_has_no_shots():
    assert audio.analyze(Clip(3).s, SR, 0.0, GEOM).events == []


def test_pairing_uses_speed_window_and_sound_delay():
    def on(t, ring=False):
        return audio.Onset(t, -6.0, 200.0 if ring else 0.0, 0.0, ring)

    flight = GEOM.distance_m / (100 / audio.MPS_TO_MPH) * 1000
    (only,) = audio.pair_shots([on(0.0), on(20.0), on(flight + SOUND_EXTRA_MS)], GEOM)
    assert only.mph == pytest.approx(100, abs=0.01)
    assert len(audio.pair_shots([on(0.0), on(3_000.0)], GEOM)) == 2


def _write_wav(path: str, samples: np.ndarray, rate: int = SR):
    with wave.open(path, "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(rate)
        pcm = (np.clip(samples, -1, 1) * 32767).astype("<i2")
        w.writeframes(np.repeat(pcm, 2).tobytes())


@pytest.mark.skipif(not HAVE_FFMPEG, reason="needs ffmpeg")
def test_decode_reads_stereo_aac_from_a_video(tmp_path):
    c = Clip(3)
    c.click(1_000, 0.8)
    wav, mp4 = str(tmp_path / "a.wav"), str(tmp_path / "a.mp4")
    _write_wav(wav, c.s)
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=c=gray:s=160x120:r=30:d=3", "-i", wav,
                    "-c:v", "libx264", "-c:a", "aac", "-shortest", mp4], check=True)
    d = audio.decode(mp4)
    assert d is not None and d.sample_rate == SR
    (only,) = audio.analyze(d.samples, d.sample_rate, d.start_offset_ms, GEOM).events
    assert only.releaseMs == pytest.approx(1_000, abs=30)  # AAC priming and the encoder delay shift it slightly


@pytest.mark.skipif(not HAVE_FFMPEG, reason="needs ffmpeg")
def test_decode_returns_none_without_audio(tmp_path):
    mp4 = str(tmp_path / "v.mp4")
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=c=gray:s=160x120:r=30:d=1", "-c:v", "libx264", mp4], check=True)
    assert audio.decode(mp4) is None


# --- pose ---------------------------------------------------------------------------------------------------

def test_angles_and_knee_flex():
    assert pose.angle(P3(1, 0), P3(0, 0), P3(0, 1)) == pytest.approx(90)
    assert pose.angle(P3(-1, 0), P3(0, 0), P3(1, 0)) == pytest.approx(180)
    assert math.isnan(pose.angle(P3(0, 0), P3(0, 0), P3(1, 0)))
    w = [P3(0, 0)] * 33
    w[Lm.L_HIP], w[Lm.L_KNEE], w[Lm.L_ANKLE] = P3(0, 0), P3(0, 0.5), P3(0, 1)
    assert pose.knee_flex(w, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE) == pytest.approx(0, abs=1e-6)
    w[Lm.L_ANKLE] = P3(0.5, 0.5)
    assert pose.knee_flex(w, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE) == pytest.approx(90)


def test_trunk_lean_and_yaw():
    w = [P3(0, 0)] * 33
    w[Lm.L_HIP], w[Lm.R_HIP] = P3(-0.1, 0), P3(0.1, 0)
    w[Lm.L_SHOULDER], w[Lm.R_SHOULDER] = P3(-0.2, -0.5), P3(0.2, -0.5)
    assert pose.trunk_lean(w) == pytest.approx(0, abs=1e-6)
    w[Lm.L_SHOULDER], w[Lm.R_SHOULDER] = P3(-0.2, -0.5, 0.5), P3(0.2, -0.5, 0.5)
    assert pose.trunk_lean(w) == pytest.approx(45, abs=1e-4)
    assert pose.yaw_delta(170, -170) == pytest.approx(20)
    assert pose.median([3.0, 1.0, math.nan, 2.0]) == 2.0 and pose.median([math.nan]) is None


def test_targets_cover_every_metric_and_shot_type():
    for m in pose.METRICS:
        for t in pose.SHOT_TYPES:
            assert pose.target_range(m.key, t) is not None
    assert pose.fmt("weight_shift", 0.75) == "75%" and pose.fmt("stance_width", 1.5) == "1.5×"
    assert pose.status("back_knee_load", pose.WRIST, 10) == "LOW"


def synthetic_clip() -> list[PoseFrame]:
    """Right-handed shooter with quick bottom-hand moves at 1.0 s and 3.0 s and weight going back then forward."""
    releases = [1_000, 3_000]
    frames = []
    for i in range(81):
        t = i * 50
        passed = sum(t >= r for r in releases)
        wrist_x = 0.5 + 0.3 * (passed % 2)
        if any(r - 500 <= t < r for r in releases):
            hip_x = 0.3
        elif any(r <= t <= r + 500 for r in releases):
            hip_x = -0.3
        else:
            hip_x = 0.0
        img = [P3(0.5, 0.5)] * 33
        img[Lm.L_SHOULDER], img[Lm.R_SHOULDER] = P3(0.45, 0.3), P3(0.55, 0.3)
        img[Lm.L_HIP], img[Lm.R_HIP] = P3(0.45, 0.5), P3(0.55, 0.5)
        img[Lm.R_WRIST] = P3(wrist_x, 0.5)
        w = [P3(0, 0)] * 33
        w[Lm.L_SHOULDER], w[Lm.R_SHOULDER] = P3(hip_x - 0.2, -0.5), P3(hip_x + 0.2, -0.5)
        w[Lm.L_HIP], w[Lm.R_HIP] = P3(hip_x - 0.1, 0), P3(hip_x + 0.1, 0)
        w[Lm.L_ANKLE], w[Lm.R_ANKLE] = P3(-0.4, 0.9), P3(0.4, 0.9)
        w[Lm.L_KNEE], w[Lm.R_KNEE] = P3((hip_x - 0.5) / 2, 0.4), P3((hip_x + 0.5) / 2, 0.4)
        frames.append(PoseFrame(t, img, w))
    return frames


def test_analyzer_finds_shots_and_weight_transfer():
    s = pose.analyze(synthetic_clip(), "RIGHT", aspect=1.0)
    assert s.framesWithPlayer == 81
    assert [sh.releaseMs for sh in s.shots] == [1_000, 3_000]
    assert s.metrics["weight_shift"] == pytest.approx(0.75, abs=1e-4)
    assert s.metrics["stance_width"] == pytest.approx(2.0, abs=1e-4)
    assert all(math.isfinite(s.metrics[m.key]) for m in pose.METRICS)
    assert pose.shot_windows(s, 4_000) == [(0, 3_800)]  # touching windows merge


def test_still_player_and_empty_frames_have_no_shots():
    still = [PoseFrame(f.t_ms, f.image[:Lm.R_WRIST] + [P3(0.5, 0.5)] + f.image[Lm.R_WRIST + 1:], f.world) for f in synthetic_clip()]
    s = pose.analyze(still, "RIGHT", 1.0)
    assert s.shots == [] and pose.prompt_context(s, pose.WRIST) is None
    empty = pose.analyze([PoseFrame(i * 50, [], []) for i in range(11)], "LEFT", 0.56)
    assert empty.framesWithPlayer == 0 and empty.shots == []


def test_shot_windows_merge_and_clamp():
    s = pose.PoseSummary(0, 0, [pose.ShotPose(500, 0, 0, {}), pose.ShotPose(1_500, 0, 0, {}), pose.ShotPose(5_000, 0, 0, {})], {})
    assert pose.shot_windows(s, 5_300) == [(0, 2_300), (3_800, 5_300)]


def test_local_scorer_scores_only_pose_categories():
    s = pose.analyze(synthetic_clip(), "RIGHT", 1.0)
    a = pose.local_score(s, pose.WRIST)
    assert a.videoUsable and a.shotsDetected == 2
    assert {c["key"] for c in a.categories} == set(pose.CATEGORY_METRICS)
    assert all(1 <= c["score"] <= 10 for c in a.categories)
    assert 1 <= len(a.recommendations) <= 3
    assert not pose.local_score(pose.PoseSummary(10, 0, [], {}), pose.WRIST).videoUsable
    assert pose.metric_score(50, 40, 60) == pytest.approx(10) and pose.metric_score(40, 40, 60) == pytest.approx(8)
    assert pose.metric_score(0, 40, 60) == 1.0


def test_release_time_finish_and_follow_through_are_measured():
    s = pose.analyze(synthetic_clip(), "RIGHT", 1.0)
    # Load is the first back-weighted frame, 0.5 s before each release; the image hips never move after the finish.
    assert s.metrics["release_time"] == pytest.approx(0.5)
    assert s.metrics["finish_balance"] == pytest.approx(0.0, abs=1e-9)
    assert s.metrics["follow_through_height"] == pytest.approx(-1.0, abs=1e-4)  # bottom hand at hip height
    assert pose.fmt("release_time", 0.5) == "0.50 s" and pose.fmt_range("release_time", pose.SNAP) == "≤0.35 s"
    assert pose.fmt("follow_through_height", 0.34) == "+0.3×" and pose.fmt("finish_balance", 0.123) == "0.12×"


def test_drifting_after_the_finish_is_caught():
    frames = synthetic_clip()
    drifted = []
    for f in frames:
        shift = 0.1 if 1_050 <= f.t_ms <= 1_400 else 0.0  # hips slide 0.1 of the frame, half a torso, after the first shot
        img = list(f.image)
        img[Lm.L_HIP], img[Lm.R_HIP] = P3(0.45 + shift, 0.5), P3(0.55 + shift, 0.5)
        drifted.append(PoseFrame(f.t_ms, img, f.world))
    s = pose.analyze(drifted, "RIGHT", 1.0)
    assert s.shots[0].metrics["finish_balance"] == pytest.approx(0.5, abs=1e-6)
    assert s.shots[1].metrics["finish_balance"] == pytest.approx(0.0, abs=1e-9)


def test_one_sided_metrics_reward_less():
    assert pose.one_sided_score(0.0, 0.0, 0.6) == 10 and pose.one_sided_score(0.6, 0.0, 0.6) == pytest.approx(8)
    assert pose.one_sided_score(1.2, 0.0, 0.6) == pytest.approx(1.0)
    assert pose.status("release_time", pose.WRIST, -0.1) == "IN_RANGE"
    assert pose.status("release_time", pose.SNAP, 0.5) == "HIGH"
    assert pose.status("follow_through_height", pose.WRIST, -1.5) == "LOW"
    for key in pose.ONE_SIDED:
        assert pose.tip(key, "LOW") == pose.tip(key, "HIGH")


def _shots(values: list[float]) -> pose.PoseSummary:
    shots = [pose.ShotPose(i * 2_000, 0, 0, {"back_knee_load": v}) for i, v in enumerate(values)]
    return pose.PoseSummary(0, 0, shots, {})


def test_consistency_needs_three_shots_and_drops_with_spread():
    assert pose.consistency(_shots([50, 50]), pose.WRIST) is None
    assert pose.consistency(_shots([50, 50, 50]), pose.WRIST) == 10
    wild = pose.consistency(_shots([20, 50, 80]), pose.WRIST)  # back-knee SD 30° on a 35° range
    assert wild is not None and wild < 5


def test_each_shot_uses_the_session_weights():
    s = pose.analyze(synthetic_clip(), "RIGHT", 1.0)
    a = pose.local_score(s, pose.SLAP)
    for sh, out in zip(s.shots, a.shots):
        assert out["score"] == pytest.approx(coach.overall(pose.SLAP, pose.category_scores(sh.metrics, pose.SLAP)))


def test_snap_weight_guidance_agrees_with_the_shot_guide():
    p = coach.prompt(coach.Player.from_json(PLAYER), pose.SNAP)
    assert "leg nearest the blade" not in p and "front foot" in p
    assert coach.RUBRIC_VERSION == 5


def test_saved_track_matches_app_format():
    frames = synthetic_clip()
    s = pose.analyze(frames, "RIGHT", 1.0)
    t = pose.saved_track(frames + [PoseFrame(9_999, [], [])], s, "RIGHT", 1.0)
    assert set(t) == {"aspect", "shots", "frames"}
    first = t["frames"][0]
    assert len(first["xy"]) == 66 and first["frontKnee"] >= 0
    assert t["frames"][-1] == {"t": 9_999, "xy": [], "frontKnee": -1, "backKnee": -1}
    assert set(t["shots"][0]) == {"releaseMs", "loadMs", "finishMs", "metrics"}


# --- rubric and Gemini --------------------------------------------------------------------------------------

PLAYER = {"name": "Sam", "birthYear": 2014, "position": "FORWARD", "shoots": "LEFT", "heightCm": 150,
          "weightKg": 42, "level": "PEEWEE", "yearsPlaying": 4, "goal": "Quicker release"}


def test_weights_sum_to_one_and_overall_renormalizes():
    for t in pose.SHOT_TYPES:
        assert sum(coach.WEIGHTS[t].values()) == pytest.approx(1.0)
    got = coach.overall(pose.WRIST, [{"key": "release", "score": 8}, {"key": "rotation", "score": 4}, {"key": "nope", "score": 1}])
    assert got == pytest.approx((8 * .20 + 4 * .14) / (.20 + .14))
    assert coach.overall(pose.WRIST, [{"key": "release", "score": 14}]) == 10


def test_prompt_mentions_player_categories_and_clips():
    p = coach.prompt(coach.Player.from_json(PLAYER), pose.SNAP, "- Stance width: 1.5×", clip_count=2)
    assert "Sam" in p and "Peewee / 12U" in p and "shoots left" in p and "SNAP SHOT" in p
    assert all(k in p for k, _, _ in coach.CATEGORIES)
    assert "MEASURED BODY ANGLES" in p and "2 short clip(s)" in p
    assert "categories" in coach.response_schema()["required"]


def test_prompt_says_where_the_player_shoots():
    player = coach.Player.from_json(PLAYER)
    home = coach.prompt(player, pose.WRIST)
    assert "off-ice at home on synthetic ice tiles" in home and "in shoes rather than skates" in home
    assert "can be done at home, and categoryKey" in home
    ice = coach.prompt(player, pose.WRIST, surface="ICE")
    assert "SETTING: filmed on real ice, in skates." in ice and "at home or on the ice" in ice
    assert "the ice" not in coach.prompt(player, pose.SLAP, surface="HARD_FLOOR")


def test_player_needs_handedness():
    with pytest.raises(ValueError):
        coach.Player.from_json({**PLAYER, "shoots": "BOTH"})
    with pytest.raises(ValueError):
        coach.Player.from_json({"name": "x"})


def test_video_parts_use_offsets_only_when_clipped():
    (whole,) = coach.video_parts("uri", "video/mp4", 4, [])
    assert "start_offset" not in whole["video_metadata"]
    a, _ = coach.video_parts("uri", "video/mp4", 4, [(1_200, 3_050), (5_000, 6_000)])
    assert a["video_metadata"] == {"fps": 4, "start_offset": "1.200s", "end_offset": "3.050s"}


def test_parse_tolerates_code_fence_and_rejects_empty():
    a = coach.parse('```json\n{"summary": "ok", "categories": [{"key": "release", "score": 7}]}\n```')
    assert a.summary == "ok" and a.categories[0]["score"] == 7
    with pytest.raises(coach.AnalysisError):
        coach.extract_text({"promptFeedback": {"blockReason": "SAFETY"}})
    with pytest.raises(coach.AnalysisError):
        coach.parse("not json")


def fake_gemini(answer: dict, seen: list):
    def handler(req: httpx.Request) -> httpx.Response:
        seen.append((req.method, req.url.path))
        if req.url.path == "/upload/v1beta/files" and req.headers.get("X-Goog-Upload-Command") == "start":
            return httpx.Response(200, headers={"x-goog-upload-url": "https://generativelanguage.googleapis.com/up/1"})
        if req.url.path == "/up/1":
            return httpx.Response(200, json={"file": {"name": "files/abc", "uri": "u", "state": "PROCESSING"}})
        if req.url.path == "/v1beta/files/abc" and req.method == "GET":
            return httpx.Response(200, json={"uri": "u", "state": "ACTIVE"})
        if req.url.path.endswith(":generateContent"):
            body = json.loads(req.content)
            assert body["generationConfig"]["responseSchema"]["type"] == "OBJECT"
            return httpx.Response(200, json={"candidates": [{"content": {"parts": [{"text": json.dumps(answer)}]}}]})
        if req.method == "DELETE":
            return httpx.Response(200, json={})
        return httpx.Response(404)

    return httpx.Client(transport=httpx.MockTransport(handler))


ANSWER = {"videoUsable": True, "summary": "Nice shots.", "shotsDetected": 2,
          "categories": [{"key": "release", "score": 7.5, "note": "Quick."}],
          "strengths": ["a"], "weaknesses": ["b"],
          "recommendations": [{"priority": 1, "text": "t", "drill": "d", "categoryKey": "release"}]}


def test_gemini_uploads_waits_generates_and_deletes(tmp_path):
    clip = tmp_path / "c.mp4"
    clip.write_bytes(b"\0" * 1000)
    seen: list = []
    g = coach.Gemini("key", "m", client=fake_gemini(ANSWER, seen), poll_s=0)
    a = g.analyze(str(clip), coach.Player.from_json(PLAYER), pose.WRIST, None, 4, [])
    assert a.summary == "Nice shots."
    assert seen[-1] == ("DELETE", "/v1beta/files/abc")


def test_gemini_errors_are_readable(tmp_path):
    clip = tmp_path / "c.mp4"
    clip.write_bytes(b"\0")
    client = httpx.Client(transport=httpx.MockTransport(lambda r: httpx.Response(429, json={"error": {"message": "slow down"}})))
    with pytest.raises(coach.AnalysisError, match=r"Upload start failed \(429\)\. slow down Rate limit"):
        coach.Gemini("key", client=client).analyze(str(clip), coach.Player.from_json(PLAYER), pose.WRIST, None, 4, [])
    with pytest.raises(coach.AnalysisError, match="GEMINI_API_KEY"):
        coach.Gemini("").analyze(str(clip), coach.Player.from_json(PLAYER), pose.WRIST, None, 4, [])


# --- fusion -------------------------------------------------------------------------------------------------

def test_fusion_pairs_by_time_and_keeps_heard_only_shots():
    heard = [audio.ShotEvent(1, 1_000, 1_400, "POST", 300, 50.0), audio.ShotEvent(2, 5_000, None, "NO_IMPACT")]
    tracked = [{"release_ms": 1_010, "impact_ms": 1_420, "outcome": "GOAL", "close_call": True, "speed_mph": 55.0,
                "path": [[0.1, 0.2], [0.3, 0.4]], "impact_point": [0.3, 0.4], "zone": "top-left"}]
    (a, b), dropped = fusion.merge(heard, tracked, trust_tracked_speed=False)
    assert a["number"] == 1 and a["call"] == "POST" and a["heardRing"] and not a["closeCall"]
    assert a["mph"] == 50.0 and a["mphSource"] == "sound"
    assert b["call"] == "UNKNOWN" and b["releaseMs"] == 5_000
    assert dropped == 0
    (c, _), _ = fusion.merge(heard, tracked, trust_tracked_speed=True)
    assert c["mph"] == 55.0 and c["mphSource"] == "tracking"


def test_fusion_drops_shots_only_one_sense_saw():
    heard = [audio.ShotEvent(1, 1_000, 1_400, "HIT", 300, 50.0),
             audio.ShotEvent(2, 5_000, None, "NO_IMPACT"),      # a stray sound tracking never saw
             audio.ShotEvent(3, None, 8_000, "POST")]           # a post is kept: tracking can lose a deflection
    tracked = [{"release_ms": 1_010, "impact_ms": 1_420, "outcome": "GOAL", "frames_seen": 30},
               {"release_ms": 3_000, "impact_ms": 3_090, "outcome": "MISS", "frames_seen": 8},   # brief and silent
               {"release_ms": 6_000, "impact_ms": 6_300, "outcome": "GOAL", "frames_seen": 30}]  # silent but clear
    shots, dropped = fusion.merge(heard, tracked, trust_tracked_speed=True, tracking_worked=True, fps=120)
    assert [(s["releaseMs"], s["call"]) for s in shots] == [(1_010, "GOAL"), (6_000, "GOAL"), (None, "POST")]
    assert dropped == 2
    # Sound only (no tracking): everything heard is kept.
    shots, dropped = fusion.merge(heard, [], trust_tracked_speed=True)
    assert len(shots) == 3 and dropped == 0


def test_stickhandling_taps_are_not_shots():
    rng = np.random.default_rng(3)
    c = Clip(6)
    t = 500.0
    for _ in range(8):  # stickhandling on tiles: steady, equally loud taps
        c.click(t, 0.25 * (1 + 0.15 * rng.standard_normal()))
        t += 300 + rng.normal(0, 25)
    c.click(t + 450, 0.8)
    c.click(impact_at(t + 450, 40), 0.4)
    r = audio.analyze(c.s, SR, 0.0, GEOM)
    assert sum(o.isHandling for o in r.onsets) == 8
    (shot,) = r.events
    assert shot.releaseMs == pytest.approx(t + 450, abs=2) and shot.mph == pytest.approx(40, abs=1.5)


def test_stickhandling_is_followed_through_other_sounds():
    # The previous shot hits the net while the next puck is being handled: that impact lands between taps.
    taps = [audio.Onset(t, -12.0, 0.0, 0.0, False) for t in (750.0, 962.0, 1191.0, 1417.0)]
    impact = audio.Onset(853.0, -9.8, 0.0, 0.0, False)
    release = audio.Onset(1_920.0, 0.0, 0.0, 0.0, False)
    marked = audio.mark_handling(taps + [impact, release])
    assert [o.timeMs for o in marked if o.isHandling] == [750.0, 962.0, 1191.0, 1417.0]


def test_taps_during_a_ringing_post_are_not_posts():
    c = Clip(4)
    c.ping(1_000, 0.5)          # crossbar rings for about half a second
    c.click(1_150, 0.25)        # stickhandling the next puck while it rings
    c.click(1_370, 0.25)
    rings = [o for o in audio.detect_onsets(c.s, SR, 0.0) if o.isRing]
    assert len(rings) == 1 and rings[0].timeMs == pytest.approx(1_000, abs=2)


def test_a_stray_tap_before_a_shot_is_not_its_release():
    def on(t, db, ring=False):
        return audio.Onset(t, db, 200.0 if ring else 0.0, 0.0, ring)

    (shot,) = audio.pair_shots([on(74, -12.0), on(619, -1.5), on(855, -9.8)], GEOM)
    assert (shot.releaseMs, shot.impactMs) == (619, 855)
    # A loud post after a quiet release is still that shot.
    (post,) = audio.pair_shots([on(0, -14.0), on(300, -2.0, ring=True)], GEOM)
    assert post.releaseMs == 0 and post.outcome == "POST"


def test_release_impact_and_rattle_are_not_handling():
    c = Clip(3)
    c.click(500, 0.8)
    c.click(impact_at(500, 40), 0.5)
    c.click(impact_at(500, 40) + 250, 0.4)  # puck dropping and rattling off the backstop
    r = audio.analyze(c.s, SR, 0.0, GEOM)
    assert not any(o.isHandling for o in r.onsets) and len(r.events) == 1


# --- home nets and basements --------------------------------------------------------------------------------

HOME_NET = synth.geo.Net(54.0, 44.0, 1.5)
HOME_SHOTS = [synth.SynthShot(0.6, (0.9, 4.6), 45.0, 34.0, 45.0), synth.SynthShot(1.9, (0.9, 4.6), 10.0, 0.0, 35.0, on_ice=True),
              synth.SynthShot(3.2, (0.9, 4.6), 70.0, 25.0, 50.0), synth.SynthShot(4.5, (0.9, 4.6), 27.0, 45.0, 40.0),
              synth.SynthShot(5.8, (0.9, 4.6), 8.0, 36.0, 55.0)]
HOME_CALLS = ["GOAL", "GOAL", "MISS", "CROSSBAR", "GOAL"]


def home_camera():
    return synth.make_camera(position=(1.0, 1.1, 6.5), look_at=(HOME_NET.W / 2, 0.6, 0.0))


def test_net_size_must_match_the_net(tmp_path):
    from slapshot_vision import pipeline
    from test_vision import heard_ms

    cam = home_camera()
    path = str(tmp_path / "home.mp4")
    synth.render(path, cam, HOME_SHOTS, net=HOME_NET)
    heard = heard_ms(cam, HOME_SHOTS)
    right, _ = pipeline.analyze(path, net=HOME_NET, impacts_ms=heard)
    wrong, _ = pipeline.analyze(path, impacts_ms=heard)
    assert right["net_size"] == {"width_in": 54.0, "height_in": 44.0, "post_in": 1.5}
    assert right["camera"]["distance_to_goal_line_ft"] == pytest.approx(6.5 / synth.geo.FT, abs=0.5)
    assert [s["outcome"] for s in right["shots"]] == HOME_CALLS
    for got, want in zip(right["shots"], HOME_SHOTS):
        assert got["net_x_in"] == pytest.approx(want.target_x_in, abs=1.5)
        assert got["speed_mph"] == pytest.approx(want.speed_mph, rel=0.05)
    # Assuming a regulation net puts the camera in the wrong place and the shots in the wrong spots.
    assert abs(wrong["camera"]["distance_to_goal_line_ft"] - right["camera"]["distance_to_goal_line_ft"]) > 1.5
    assert max(abs(s["net_x_in"] - w.target_x_in) for s, w in zip(wrong["shots"], HOME_SHOTS)) > 10


@pytest.mark.parametrize("scene", [
    dict(backdrop=(40, 40, 40), floor=(120, 120, 120), puck=(60, 128, 120)),  # green biscuit, same brightness as the tiles
    dict(backdrop=(60, 60, 60), floor=(140, 140, 140), flicker=0.12, shooter=False),  # LED/fluorescent banding
], ids=["green-biscuit-on-grey-tiles", "flickering-lights"])
def test_basement_scenes(tmp_path, scene):
    from slapshot_vision import pipeline
    from test_vision import heard_ms

    cam = home_camera()
    path = str(tmp_path / "b.mp4")
    synth.render(path, cam, HOME_SHOTS, net=HOME_NET, **scene)
    heard = heard_ms(cam, HOME_SHOTS)
    res, _ = pipeline.analyze(path, net=HOME_NET, impacts_ms=heard)
    # As in a real session: combined with what was heard, which also screens out the shooter's own movement.
    events = [audio.ShotEvent(i + 1, s.t_release * 1000 + 25, h, "HIT") for i, (s, h) in enumerate(zip(HOME_SHOTS, heard))]
    shots, _ = fusion.merge(events, res["shots"], trust_tracked_speed=True, tracking_worked=True, fps=res["video"]["fps"])
    assert [s["call"] for s in shots] == HOME_CALLS
    for got, want in zip(shots, HOME_SHOTS):
        assert got["netXIn"] == pytest.approx(want.target_x_in, abs=2.0)


def test_net_size_is_validated(api):
    r = api.post("/jobs/shooting", files={"video": ("c.mp4", b"\0")}, data={"net_width_in": "200"})
    assert r.status_code == 422 and "Net size" in r.json()["detail"]


# --- job API ------------------------------------------------------------------------------------------------

@pytest.fixture
def api(tmp_path, monkeypatch):
    """The API with an in-process queue: each job runs as soon as it is queued."""
    import fakeredis
    from fastapi.testclient import TestClient
    from rq import Queue

    from slapshot_vision.api import app

    monkeypatch.setattr(jobs, "DATA_DIR", str(tmp_path / "data"))
    monkeypatch.setenv("SLAPSHOT_DATA_DIR", str(tmp_path / "data"))
    monkeypatch.setattr(jobs, "_queue", Queue(jobs.QUEUE_NAME, connection=fakeredis.FakeRedis(), is_async=False))
    monkeypatch.delenv("SLAPSHOT_API_KEY", raising=False)
    monkeypatch.delenv("SLAPSHOT_PASSWORD", raising=False)
    return TestClient(app)


def test_technique_job_runs_pose_then_ai(api, tmp_path, monkeypatch):
    seen: list = []
    monkeypatch.setenv("GEMINI_API_KEY", "key")
    real = coach.Gemini.__init__
    monkeypatch.setattr(coach.Gemini, "__init__", lambda self, *a, **k: real(self, *a, **{**k, "client": fake_gemini(ANSWER, seen), "poll_s": 0}))
    monkeypatch.setattr(posetrack, "available", lambda: True)
    monkeypatch.setattr(posetrack, "track", lambda path, on_progress: (synthetic_clip(), 1.0))

    r = api.post("/jobs/technique", files={"video": ("c.mov", b"\0" * 100, "video/quicktime")},
                 data={"player": json.dumps({**PLAYER, "shoots": "RIGHT"}), "shot_type": "wrist"})
    assert r.status_code == 202, r.text
    job = api.get(f"/jobs/{r.json()['id']}").json()
    assert job["status"] == "done" and job["kind"] == "technique", job
    res = job["result"]
    assert res["analysis"]["summary"] == "Nice shots." and res["overallScore"] == pytest.approx(7.5)
    assert [s["releaseMs"] for s in res["pose"]["shots"]] == [1_000, 3_000]
    assert len(res["track"]["frames"]) == 81
    gen = next(p for m, p in seen if p.endswith(":generateContent"))
    assert gen and os.listdir(jobs.jobs_dir()) == []  # the upload was deleted


def test_technique_job_local_mode_needs_no_ai(api, monkeypatch):
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    monkeypatch.setattr(posetrack, "available", lambda: True)
    monkeypatch.setattr(posetrack, "track", lambda path, on_progress: (synthetic_clip(), 1.0))
    assert api.post("/jobs/technique", files={"video": ("c.mp4", b"\0")}, data={"player": json.dumps(PLAYER)}).status_code == 422
    r = api.post("/jobs/technique", files={"video": ("c.mp4", b"\0")},
                 data={"player": json.dumps({**PLAYER, "shoots": "RIGHT"}), "mode": "local"})
    res = api.get(f"/jobs/{r.json()['id']}").json()["result"]
    assert res["model"] == pose.LOCAL_MODEL_NAME and res["analysis"]["videoUsable"]


def test_failed_job_reports_a_readable_error(api, monkeypatch):
    monkeypatch.setattr(posetrack, "available", lambda: True)
    monkeypatch.setattr(posetrack, "track", lambda path, on_progress: (_ for _ in ()).throw(RuntimeError("bad video")))
    r = api.post("/jobs/technique", files={"video": ("c.mp4", b"\0")}, data={"player": json.dumps(PLAYER), "mode": "local"})
    job = api.get(f"/jobs/{r.json()['id']}").json()
    assert job["status"] == "failed" and "Body tracking failed" in job["error"]


def test_unknown_job_and_bad_input(api):
    assert api.get("/jobs/nope").status_code == 404
    assert api.post("/jobs/technique", files={"video": ("c.mp4", b"\0")}, data={"player": "{}", "mode": "local"}).status_code == 422
    assert api.post("/jobs/shooting", files={"video": ("c.mp4", b"\0")}, data={"corners": "1,2"}).status_code == 422


@pytest.mark.skipif(not HAVE_FFMPEG, reason="needs ffmpeg")
def test_shooting_job_combines_sound_and_tracking(api, tmp_path):
    from test_vision import heard_ms

    cam, shots = synth.make_camera(), synth.default_shots()
    video, wav, clip = str(tmp_path / "v.mp4"), str(tmp_path / "a.wav"), str(tmp_path / "clip.mp4")
    synth.render(video, cam, shots)
    sound = Clip(7.2)
    for s, hit in zip(shots, heard_ms(cam, shots)):
        sound.click(s.t_release * 1000 + 25, 0.8)  # release heard ~8 m away
        if s.target_x_in == 36.0:
            sound.ping(hit, 0.4)
        else:
            sound.click(hit, 0.4)
    _write_wav(wav, sound.s)
    subprocess.run(["ffmpeg", "-v", "error", "-i", video, "-i", wav, "-c:v", "copy", "-c:a", "aac", "-shortest", clip], check=True)

    with open(clip, "rb") as f:
        r = api.post("/jobs/shooting", files={"video": ("clip.mp4", f, "video/mp4")},
                     data={"distance_ft": "21", "fov_long_deg": "66", "annotate": "true"})
    job = api.get(f"/jobs/{r.json()['id']}").json()
    assert job["status"] == "done", job
    res = job["result"]
    assert len(res["vision"]["shots"]) == 5 and len(res["shots"]) == 5
    assert [s["call"] for s in res["shots"]] == ["GOAL", "GOAL", "MISS", "CROSSBAR", "GOAL"]
    assert all(s["mphSource"] == "tracking" for s in res["shots"])
    assert len(res["audio"]["events"]) == 5 and res["annotated_png_b64"]


def test_job_can_be_cancelled(api, monkeypatch):
    import fakeredis
    from rq import Queue

    monkeypatch.setattr(jobs, "_queue", Queue(jobs.QUEUE_NAME, connection=fakeredis.FakeRedis()))  # nothing runs it
    r = api.post("/jobs/shooting", files={"video": ("c.mp4", b"\0")})
    job_id = r.json()["id"]
    assert r.json()["status"] == "queued" and r.json()["progress"] == "Waiting for a worker…"
    assert api.delete(f"/jobs/{job_id}").status_code == 204
    assert api.get(f"/jobs/{job_id}").status_code == 404
    assert not os.path.exists(os.path.join(jobs.jobs_dir(), job_id))


def test_home_serves_the_web_app_or_the_api_page(api):
    r = api.get("/", follow_redirects=False)
    assert (r.status_code == 307 and r.headers["location"] == "/docs") or (r.status_code == 200 and "<html" in r.text.lower())


def test_health_reports_what_is_set_up(api, monkeypatch):
    monkeypatch.setenv("GEMINI_API_KEY", "k")
    h = api.get("/health").json()
    assert h["ok"] and h["ai"] is True and isinstance(h["pose"], bool)


@pytest.mark.skipif(not posetrack.available(), reason="needs mediapipe and the pose model")
def test_mediapipe_runs_on_a_clip(tmp_path):
    path = str(tmp_path / "v.mp4")
    synth.render(path, synth.make_camera(), synth.default_shots()[:1], fps=30, duration=1.0)
    frames, aspect = posetrack.track(path)
    assert len(frames) >= 15 and aspect == pytest.approx(1280 / 720)


def _have_hevc() -> bool:
    if not HAVE_FFMPEG:
        return False
    out = subprocess.run(["ffmpeg", "-hide_banner", "-encoders"], capture_output=True, text=True).stdout
    return "libx265" in out


@pytest.mark.skipif(not _have_hevc(), reason="needs ffmpeg with libx265")
def test_basement_session_saved_like_an_iphone_clip(tmp_path):
    """A home session end to end: HEVC .MOV with AAC sound, a green biscuit on grey tiles, flickering lights,
    stickhandling between every shot (some of it while the last shot is still hitting the net), and a crossbar
    that rings while the next puck is being handled."""
    from test_vision import heard_ms

    cam = home_camera()
    video, wav, mov = str(tmp_path / "v.mp4"), str(tmp_path / "a.wav"), str(tmp_path / "IMG_0001.MOV")
    # 240 fps, as iPhone slo-mo records. (At 120 fps with this much flicker the crossbar shot isn't tracked; it is
    # still heard, so it comes back as a post without a placement.)
    synth.render(video, cam, HOME_SHOTS, net=HOME_NET, fps=240.0, backdrop=(40, 40, 40), floor=(120, 120, 120),
                 puck=(60, 128, 120), flicker=0.08)
    sound, rng = Clip(7.2), np.random.default_rng(5)
    for shot, hit in zip(HOME_SHOTS, heard_ms(cam, HOME_SHOTS)):
        t = shot.t_release * 1000 - 1150
        for _ in range(4):
            if t > 30:
                sound.click(t, 0.22 * (1 + 0.1 * rng.standard_normal()))
            t += 220 + rng.normal(0, 15)
        sound.click(shot.t_release * 1000 + 20, 0.8)
        (sound.ping if shot.target_up_in >= 44 else sound.click)(hit, 0.45)
    _write_wav(wav, sound.s)
    # High quality, like the iPhone's slo-mo bitrate. Heavy compression smears colour, and this green puck is the same
    # brightness as the tiles, so colour is all that sets it apart (see "Filming requirements" in the README).
    subprocess.run(["ffmpeg", "-v", "error", "-i", video, "-i", wav, "-c:v", "libx265", "-tag:v", "hvc1", "-crf", "18",
                    "-x265-params", "log-level=error", "-c:a", "aac", "-shortest", mov], check=True)

    res = jobs._shooting(mov, {"distance_ft": 15, "fov_long_deg": 66, "net": HOME_NET.to_json()})
    assert [s["call"] for s in res["shots"]] == HOME_CALLS
    assert res["shots"][3]["heardRing"]
    for got, want in zip(res["shots"], HOME_SHOTS):
        assert got["netXIn"] == pytest.approx(want.target_x_in, abs=2.0)
        assert got["mph"] == pytest.approx(want.speed_mph, rel=0.2)
    assert sum(o["isHandling"] for o in res["audio"]["onsets"]) >= 12
    assert res["audio"]["netWidthIn"] == 54.0
