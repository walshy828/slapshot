"""The web app's API: sign-in, players, settings and shooting sessions saved on the server."""
import json
import os
import shutil
import subprocess

import pytest

from slapshot_vision import auth, jobs, pose, synth

PLAYER = {"name": "Sam", "birthYear": 2014, "position": "FORWARD", "shoots": "LEFT", "heightCm": 150,
          "weightKg": 42, "level": "PEEWEE", "yearsPlaying": 4, "goal": "Quicker release"}


@pytest.fixture
def web(tmp_path, monkeypatch):
    """Signed-out client against a password-protected server, with jobs running as soon as they're queued."""
    import fakeredis
    from fastapi.testclient import TestClient
    from rq import Queue

    from slapshot_vision.api import app

    monkeypatch.setenv("SLAPSHOT_DATA_DIR", str(tmp_path / "data"))
    monkeypatch.setattr(jobs, "DATA_DIR", str(tmp_path / "data"))
    monkeypatch.setattr(jobs, "_queue", Queue(jobs.QUEUE_NAME, connection=fakeredis.FakeRedis(), is_async=False))
    monkeypatch.setenv("SLAPSHOT_PASSWORD", "pucks-in-the-basement")
    monkeypatch.setenv("SLAPSHOT_API_KEY", "app-key")
    monkeypatch.setattr(auth, "_failures", {})
    return TestClient(app)


def sign_in(client):
    assert client.post("/api/login", json={"password": "pucks-in-the-basement"}).status_code == 200


def test_everything_needs_sign_in(web):
    assert web.get("/api/me").json()["signedIn"] is False
    for path in ("/api/players", "/api/settings", "/api/players/1/shooting", "/api/shooting/1", "/api/media/x.png"):
        assert web.get(path).status_code == 401, path
    assert web.post("/jobs/shooting", files={"video": ("c.mp4", b"\0")}).status_code == 401
    assert web.get("/health").status_code == 200


def test_sign_in_cookie_and_api_key_both_work(web):
    assert web.post("/api/login", json={"password": "wrong"}).status_code == 401
    sign_in(web)
    assert web.get("/api/me").json()["signedIn"] is True
    assert web.get("/api/players").status_code == 200
    # The Android app keeps using its key.
    web.cookies.clear()
    assert web.get("/api/players", headers={"X-API-Key": "app-key"}).status_code == 200
    assert web.get("/api/players", headers={"X-API-Key": "nope"}).status_code == 401
    # Signing out ends the session.
    sign_in(web)
    web.post("/api/logout")
    assert web.get("/api/players").status_code == 401


def test_forged_or_expired_cookies_are_refused(web, monkeypatch):
    token = auth.make_session()
    payload, sig = token.rsplit(".", 1)
    assert not auth.valid_session(payload + "." + sig[:-2] + "AA")
    assert auth.valid_session(token)
    # Changing the password signs every browser out.
    monkeypatch.setenv("SLAPSHOT_PASSWORD", "new-password")
    assert not auth.valid_session(token)


def test_repeated_wrong_passwords_are_slowed(web):
    for _ in range(auth.MAX_FAILURES):
        assert web.post("/api/login", json={"password": "guess"}).status_code == 401
    r = web.post("/api/login", json={"password": "pucks-in-the-basement"})
    assert r.status_code == 429


def test_players_can_be_added_changed_and_removed(web):
    sign_in(web)
    p = web.post("/api/players", json=PLAYER).json()
    assert p["id"] and p["name"] == "Sam" and p["shoots"] == "LEFT"
    p2 = web.put(f"/api/players/{p['id']}", json={**PLAYER, "name": "Sam W", "shoots": "right"}).json()
    assert p2["name"] == "Sam W" and p2["shoots"] == "RIGHT"
    assert [x["name"] for x in web.get("/api/players").json()] == ["Sam W"]
    web.put(f"/api/players/{p['id']}", json={**PLAYER, "name": "Sam W", "shoots": "RIGHT"})
    # Entered as 5 ft 2 in and 100 lb: kept to a tenth so it converts back to the same numbers.
    p3 = web.put(f"/api/players/{p['id']}", json={**PLAYER, "heightCm": 62 * 2.54, "weightKg": 100 * 0.45359237}).json()
    assert (p3["heightCm"], p3["weightKg"]) == (157.5, 45.4)
    assert round(p3["heightCm"] / 2.54) == 62 and round(p3["weightKg"] / 0.45359237) == 100
    assert web.post("/api/players", json={**PLAYER, "level": "NHL"}).status_code == 422
    assert web.post("/api/players", json={**PLAYER, "name": "  "}).status_code == 422
    assert web.delete(f"/api/players/{p['id']}").status_code == 204
    assert web.get("/api/players").json() == []
    assert any(lv["key"] == "PEEWEE" for lv in web.get("/api/levels").json())


def test_settings_default_to_home_use_and_are_checked(web):
    sign_in(web)
    s = web.get("/api/settings").json()
    assert s["surface"] == "SYNTHETIC" and s["netWidthIn"] == 72.0 and s["units"] == "IMPERIAL"
    assert web.put("/api/settings", json={**s, "units": "METRIC"}).json()["units"] == "METRIC"
    assert web.put("/api/settings", json={**s, "units": "CUBITS"}).status_code == 422
    s2 = web.put("/api/settings", json={**s, "netWidthIn": 54, "netHeightIn": 44, "postIn": 1.5}).json()
    assert (s2["netWidthIn"], s2["netHeightIn"]) == (54, 44)
    assert web.put("/api/settings", json={**s, "netWidthIn": 300}).status_code == 422
    assert web.put("/api/settings", json={**s, "surface": "MOON"}).status_code == 422


@pytest.mark.skipif(shutil.which("ffmpeg") is None, reason="needs ffmpeg")
def test_shooting_session_is_analysed_and_kept(web, tmp_path):
    from test_jobs import HOME_CALLS, HOME_NET, HOME_SHOTS, Clip, _write_wav, home_camera
    from test_vision import heard_ms

    cam = home_camera()
    video, wav, clip = str(tmp_path / "v.mp4"), str(tmp_path / "a.wav"), str(tmp_path / "IMG_0001.MOV")
    synth.render(video, cam, HOME_SHOTS, net=HOME_NET)
    sound = Clip(7.2)
    for shot, hit in zip(HOME_SHOTS, heard_ms(cam, HOME_SHOTS)):
        sound.click(shot.t_release * 1000 + 20, 0.8)
        (sound.ping if shot.target_up_in >= 44 else sound.click)(hit, 0.45)
    _write_wav(wav, sound.s)
    subprocess.run(["ffmpeg", "-v", "error", "-i", video, "-i", wav, "-c:v", "copy", "-c:a", "aac", "-shortest", clip], check=True)

    sign_in(web)
    s = web.get("/api/settings").json()
    web.put("/api/settings", json={**s, "netWidthIn": 54, "netHeightIn": 44, "postIn": 1.5, "distanceFt": 15})
    player = web.post("/api/players", json=PLAYER).json()
    with open(clip, "rb") as f:
        r = web.post("/api/shooting", data={"playerId": str(player["id"]), "fovLongDeg": "66", "shotType": "wrist", "target": "ANY"},
                     files={"video": ("IMG_0001.MOV", f, "video/quicktime")})
    assert r.status_code == 202, r.text
    sid = r.json()["id"]

    got = web.get(f"/api/shooting/{sid}").json()
    assert got["status"] == "done", got
    assert [x["call"] for x in got["result"]["shots"]] == HOME_CALLS
    assert (got["shots"], got["goals"], got["posts"], got["misses"]) == (5, 3, 1, 1)
    assert got["setup"]["net"] == {"width_in": 54.0, "height_in": 44.0, "post_in": 1.5}
    assert "annotated_png_b64" not in got["result"]
    assert (got["setup"]["shotType"], got["setup"]["target"]) == ("WRIST", "ANY")
    acc = got["accuracy"]
    assert acc["target"] == "ANY" and acc["judged"] == 5 and acc["hits"] == 3  # every goal is a hit when anywhere counts
    progress = web.get(f"/api/players/{player['id']}/progress").json()["shooting"]
    assert progress["sessions"][0]["hitPct"] == 60 and progress["targetAccuracy"]["judged"] == 5
    img = web.get(f"/api/media/{got['image']}")
    assert img.status_code == 200 and img.content[:4] == b"\x89PNG"

    listed = web.get(f"/api/players/{player['id']}/shooting").json()
    assert [x["id"] for x in listed] == [sid] and "result" not in listed[0]
    assert os.listdir(jobs.jobs_dir()) == []  # the upload was deleted after analysis

    # Removing the player removes their sessions and pictures.
    web.delete(f"/api/players/{player['id']}")
    assert web.get(f"/api/shooting/{sid}").status_code == 404
    assert web.get(f"/api/media/{got['image']}").status_code == 404


def test_a_failed_analysis_is_recorded(web, monkeypatch):
    sign_in(web)
    player = web.post("/api/players", json=PLAYER).json()
    r = web.post("/api/shooting", data={"playerId": str(player["id"])}, files={"video": ("c.mp4", b"not a video")})
    got = web.get(f"/api/shooting/{r.json()['id']}").json()
    assert got["status"] == "failed" and got["error"]


def test_a_session_whose_job_vanished_is_marked_failed(web):
    from slapshot_vision import db

    sign_in(web)
    player = web.post("/api/players", json=PLAYER).json()
    s = db.create_shooting(player["id"], {})
    db.set_shooting_job(s["id"], "no-such-job")
    got = web.get(f"/api/shooting/{s['id']}").json()
    assert got["status"] == "failed" and "stopped" in got["error"]


def test_unknown_player_or_bad_corners_are_refused(web):
    sign_in(web)
    assert web.post("/api/shooting", data={"playerId": "99"}, files={"video": ("c.mp4", b"\0")}).status_code == 404
    p = web.post("/api/players", json=PLAYER).json()
    r = web.post("/api/shooting", data={"playerId": str(p["id"]), "corners": "1,2"}, files={"video": ("c.mp4", b"\0")})
    assert r.status_code == 422
    for bad in ({"target": "GLOVE"}, {"shotType": "BACKHAND"}):
        r = web.post("/api/shooting", data={"playerId": str(p["id"]), **bad}, files={"video": ("c.mp4", b"\0")})
        assert r.status_code == 422, bad


# --- technique checks and progress --------------------------------------------------------------------------

def _fake_pose(monkeypatch):
    from slapshot_vision import posetrack
    from test_jobs import synthetic_clip

    monkeypatch.setattr(posetrack, "available", lambda: True)
    monkeypatch.setattr(posetrack, "track", lambda path, on_progress: (synthetic_clip(), 1.0))


def test_technique_check_without_ai_is_saved(web, monkeypatch):
    _fake_pose(monkeypatch)
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    sign_in(web)
    player = web.post("/api/players", json={**PLAYER, "shoots": "RIGHT"}).json()
    # No Gemini key: the review falls back to body angles on its own.
    r = web.post("/api/technique", data={"playerId": str(player["id"]), "shotType": "wrist"}, files={"video": ("c.mov", b"\0" * 10)})
    assert r.status_code == 202, r.text
    t = web.get(f"/api/technique/{r.json()['id']}").json()
    assert t["status"] == "done" and t["mode"] == "local" and t["shotType"] == "WRIST" and t["surface"] == "SYNTHETIC"
    assert t["overall"] is not None and set(t["categories"]) == set(pose.CATEGORY_METRICS)
    assert [s["releaseMs"] for s in t["result"]["pose"]["shots"]] == [1000, 3000]
    listed = web.get(f"/api/players/{player['id']}/technique").json()
    assert [x["id"] for x in listed] == [t["id"]] and "result" not in listed[0]
    assert web.post("/api/technique", data={"playerId": str(player["id"]), "mode": "ai"}, files={"video": ("c.mov", b"\0")}).status_code == 422
    assert web.delete(f"/api/technique/{t['id']}").status_code == 204
    assert web.get(f"/api/technique/{t['id']}").status_code == 404


def test_technique_check_with_ai_uses_the_surface(web, monkeypatch):
    from slapshot_vision import coach
    from test_jobs import ANSWER, fake_gemini

    _fake_pose(monkeypatch)
    monkeypatch.setenv("GEMINI_API_KEY", "key")
    seen: list = []
    real = coach.Gemini.__init__
    monkeypatch.setattr(coach.Gemini, "__init__", lambda self, *a, **k: real(self, *a, **{**k, "client": fake_gemini(ANSWER, seen), "poll_s": 0}))
    prompts: list = []
    real_prompt = coach.prompt
    monkeypatch.setattr(coach, "prompt", lambda *a, **k: prompts.append(real_prompt(*a, **k)) or prompts[-1])
    sign_in(web)
    s = web.get("/api/settings").json()
    web.put("/api/settings", json={**s, "surface": "HARD_FLOOR"})
    player = web.post("/api/players", json={**PLAYER, "shoots": "RIGHT"}).json()
    r = web.post("/api/technique", data={"playerId": str(player["id"]), "shotType": "SNAP"}, files={"video": ("c.mov", b"\0" * 10)})
    t = web.get(f"/api/technique/{r.json()['id']}").json()
    assert t["status"] == "done" and t["mode"] == "ai" and t["overall"] == pytest.approx(7.5)
    assert t["result"]["analysis"]["summary"] == "Nice shots."
    assert "concrete, wood or garage floor" in prompts[0]


def _done_shooting(player_id, shots, net=(54.0, 44.0)):
    from slapshot_vision import db

    s = db.create_shooting(player_id, {"net": {"width_in": net[0], "height_in": net[1], "post_in": 1.5}})
    full = [{"number": i + 1, "call": c, "miss": m, "netXIn": x, "netYIn": y, "mph": v} for i, (c, m, x, y, v) in enumerate(shots)]
    db.complete_shooting(s["id"], {"shots": full, "vision": {"camera": {}}, "audio": {"notes": []}})
    return s["id"]


def test_progress_shows_trends_and_patterns(web):
    sign_in(web)
    player = web.post("/api/players", json=PLAYER).json()
    goal_left = ("GOAL", None, 6.0, 30.0, 40.0)
    miss_high = ("MISS", "HIGH", 20.0, -5.0, 52.0)
    # Three sessions: accuracy climbs from 25% to 75%, and most misses sail high.
    _done_shooting(player["id"], [goal_left, miss_high, miss_high, miss_high])
    _done_shooting(player["id"], [goal_left, goal_left, miss_high, miss_high])
    _done_shooting(player["id"], [goal_left, goal_left, goal_left, miss_high])
    p = web.get(f"/api/players/{player['id']}/progress").json()
    sh = p["shooting"]
    assert [x["scoredPct"] for x in sh["sessions"]] == [25.0, 50.0, 75.0]
    assert sh["accuracyTrend"] == "IMPROVING"
    assert sh["summary"]["tracked"] == 12 and sh["summary"]["scoringPct"] == 50
    tips = " ".join(sh["summary"]["tips"])
    assert "go over the net" in tips and "left side" in tips and "top third" in tips
    assert len(sh["recentShots"]) == 12 and sh["net"]["width_in"] == 54.0
    assert p["technique"] == {"sessions": [], "trends": {"WRIST": "NOT_ENOUGH_DATA", "SNAP": "NOT_ENOUGH_DATA", "SLAP": "NOT_ENOUGH_DATA"}}


def test_reference_has_every_category_and_metric(web):
    sign_in(web)
    ref = web.get("/api/reference").json()
    assert len(ref["categories"]) == 7 and all(c["checkpoints"]["SLAP"] for c in ref["categories"])
    assert all(c["watch"]["WRIST"].startswith("https://www.youtube.com/") for c in ref["categories"])
    assert {m["key"] for m in ref["metrics"]} >= {"back_knee_load", "weight_shift"}
    assert "ice" not in " ".join(" ".join(c["checkpoints"]["SLAP"]) for c in ref["categories"])


@pytest.mark.skipif(shutil.which("ffmpeg") is None, reason="needs ffmpeg")
def test_technique_replay_is_kept_and_streams(web, monkeypatch, tmp_path):
    _fake_pose(monkeypatch)
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    clip = str(tmp_path / "IMG_0002.MOV")
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc=size=1920x1080:rate=30:duration=2",
                    "-c:v", "libx264", clip], check=True)
    sign_in(web)
    player = web.post("/api/players", json={**PLAYER, "shoots": "RIGHT"}).json()
    with open(clip, "rb") as f:
        r = web.post("/api/technique", data={"playerId": str(player["id"])}, files={"video": ("IMG_0002.MOV", f)})
    t = web.get(f"/api/technique/{r.json()['id']}").json()
    assert t["video"] == f"technique_{t['id']}.mp4"
    track = t["result"]["track"]
    assert len(track["frames"]) == 81 and len(track["frames"][0]["xy"]) == 66 and len(track["shots"]) == 2
    # Browsers stream video with byte ranges; Safari won't play it otherwise.
    part = web.get(f"/api/media/{t['video']}", headers={"Range": "bytes=0-99"})
    assert part.status_code == 206 and len(part.content) == 100
    probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=codec_name,height",
                            "-of", "csv=p=0", os.path.join(os.environ["SLAPSHOT_DATA_DIR"], "media", t["video"])],
                           capture_output=True, text=True).stdout.strip()
    assert probe == "h264,720"  # small enough to stream, playable in every browser
    web.delete(f"/api/technique/{t['id']}")
    assert web.get(f"/api/media/{t['video']}").status_code == 404


def test_media_can_live_in_its_own_folder(web, monkeypatch, tmp_path):
    from slapshot_vision import db

    sign_in(web)
    old = os.path.join(os.environ["SLAPSHOT_DATA_DIR"], "media")
    os.makedirs(old, exist_ok=True)
    with open(os.path.join(old, "shooting_1.png"), "wb") as f:
        f.write(b"\x89PNG old")
    chosen = tmp_path / "nas"
    monkeypatch.setenv("SLAPSHOT_MEDIA_DIR", str(chosen))
    assert db.media_dir() == str(chosen) and chosen.is_dir()
    (chosen / "technique_2.mp4").write_bytes(b"video")
    # New files come from the chosen folder; files kept before it was set are still found.
    assert web.get("/api/media/technique_2.mp4").content == b"video"
    assert web.get("/api/media/shooting_1.png").content == b"\x89PNG old"
    assert web.get("/api/media/../secret.key").status_code == 404
