import numpy as np
import pytest

from slapshot_vision import geometry as geo
from slapshot_vision import pipeline, synth


def heard_ms(cam, shots):
    """When each shot's impact would be heard at the camera."""
    out = []
    for s in shots:
        model, q, T = s.path()
        p = geo.positions(model, q, np.array([T]))[0]
        out.append((s.t_release + T + np.linalg.norm(cam.position - p) / geo.SPEED_OF_SOUND) * 1000)
    return out


# --- geometry -----------------------------------------------------------------------------------------------

def test_camera_pose_recovered_from_net_corners():
    cam = synth.make_camera()
    corners = cam.project(geo.OPENING_3D)
    got = geo.solve_camera(corners, cam.K, cam.width, cam.height)
    assert got is not None
    assert np.allclose(got.position, cam.position, atol=0.02)


@pytest.mark.parametrize("on_ice", [False, True])
def test_linear_fit_recovers_exact_path(on_ice):
    cam = synth.make_camera()
    shot = synth.SynthShot(0.0, (1.4, 6.5), 50.0, 30.0, 60.0, on_ice=on_ice)
    model, q, T = shot.path()
    tau = np.linspace(0.02, T, 12)
    uv = cam.project(geo.positions(model, q, tau))
    got = geo.fit_linear(model, cam, tau, uv)
    assert np.allclose(got, q, atol=1e-5)
    d = geo.derive(model, got, tau[0])
    assert d.net_x_in == pytest.approx(50.0, abs=0.01)
    assert d.speed_mps * geo.MPS_TO_MPH == pytest.approx(60.0, abs=0.05)
    if not on_ice:
        assert d.net_up_in == pytest.approx(30.0, abs=0.01)
        assert d.release_tau == pytest.approx(0.0, abs=1e-3)  # backed up to where it left the ice


@pytest.mark.parametrize(
    "x, up, outcome, extra",
    [
        (36, 24, "GOAL", "middle-center"),
        (5, 44, "GOAL", "top-left"),
        (70, 2, "GOAL", "bottom-right"),
        (-1, 20, "POST", None),
        (73, 20, "POST", None),
        (36, 49, "CROSSBAR", None),
        (-10, 20, "MISS", "WIDE_LEFT"),
        (85, 20, "MISS", "WIDE_RIGHT"),
        (36, 60, "MISS", "HIGH"),
        (90, 70, "MISS", "HIGH_WIDE_RIGHT"),
    ],
)
def test_classify(x, up, outcome, extra):
    c = geo.classify(x, up)
    assert c["outcome"] == outcome
    if outcome == "GOAL":
        assert c["zone"] == extra
    if outcome == "MISS":
        assert c["miss"] == extra


def test_goal_post_boundary_is_continuous():
    # The puck centre 1.5 in inside the post just clears it; a hair closer touches iron.
    assert geo.classify(1.51, 20)["outcome"] == "GOAL"
    assert geo.classify(1.49, 20)["outcome"] == "POST"
    assert geo.classify(36, 46.49)["outcome"] == "GOAL"
    assert geo.classify(36, 46.51)["outcome"] == "CROSSBAR"


# --- end to end on a rendered clip ----------------------------------------------------------------------------

@pytest.fixture(scope="module")
def clip(tmp_path_factory):
    path = str(tmp_path_factory.mktemp("clip") / "synth.mp4")
    cam = synth.make_camera()
    shots = synth.default_shots()
    synth.render(path, cam, shots)
    return path, cam, shots


def test_net_is_found_automatically(clip):
    path, cam, _ = clip
    net = pipeline.locate_net(path)
    assert net["found"] and net["source"] == "detected"
    truth = cam.project(geo.OPENING_3D)
    assert np.abs(net["corners_px"] - truth).max() < 3.0  # pixels, on a 1280 x 720 frame


def test_shots_from_video_alone(clip):
    path, cam, shots = clip
    res, _ = pipeline.analyze(path)
    assert res["camera"]["distance_to_goal_line_ft"] == pytest.approx(cam.position[2] / geo.FT, abs=1.5)
    assert len(res["shots"]) == len(shots)
    for got, want in zip(res["shots"], shots):
        assert got["path_model"] == ("ice" if want.on_ice else "air")
        assert got["release_ms"] == pytest.approx(want.t_release * 1000, abs=40)
        assert got["net_x_in"] == pytest.approx(want.target_x_in, abs=3.0)
        assert got["speed_mph"] == pytest.approx(want.speed_mph, rel=0.10)
        up = 0.5 if want.on_ice else want.target_up_in
        assert geo.NET_H_IN - got["net_y_in"] == pytest.approx(up, abs=4.0)
        # Whenever the call differs from the truth, it must have been flagged as too close to call.
        truth = geo.classify(want.target_x_in, up)["outcome"]
        assert got["outcome"] == truth or got["close_call"]


def test_impact_sound_sharpens_placement_and_speed(clip):
    path, cam, shots = clip
    res, bg = pipeline.analyze(path, impacts_ms=heard_ms(cam, shots))
    assert [s["outcome"] for s in res["shots"]] == ["GOAL", "GOAL", "MISS", "CROSSBAR", "GOAL"]
    assert [s["zone"] for s in res["shots"]][:2] == ["top-right", "bottom-left"]
    assert res["shots"][2]["miss"] == "WIDE_RIGHT"
    for got, want in zip(res["shots"], shots):
        assert got["timed_by_sound"] and not got["close_call"]
        assert got["net_x_in"] == pytest.approx(want.target_x_in, abs=1.0)
        assert geo.NET_H_IN - got["net_y_in"] == pytest.approx(0.5 if want.on_ice else want.target_up_in, abs=1.0)
        assert got["speed_mph"] == pytest.approx(want.speed_mph, rel=0.03)
    assert res["summary"] == {"shots": 5, "goals": 3, "posts": 1, "misses": 1, "avg_mph": pytest.approx(62.1, abs=1), "max_mph": pytest.approx(78, abs=1.5)}
    assert pipeline.annotate(bg, res).shape == bg.shape


def test_provided_corners_are_used(clip):
    path, cam, _ = clip
    norm = cam.project(geo.OPENING_3D) / np.array([cam.width, cam.height])
    res, _ = pipeline.analyze(path, corners=",".join(f"{v:.4f}" for v in norm.ravel()), windows_ms=[(500, 1000)])
    assert res["net"]["source"] == "provided"
    assert len(res["shots"]) == 1 and res["shots"][0]["zone"] == "top-right"


def test_no_net_is_reported_not_guessed(tmp_path):
    import cv2

    path = str(tmp_path / "blank.mp4")
    w = cv2.VideoWriter(path, cv2.VideoWriter_fourcc(*"mp4v"), 30, (320, 240))
    for _ in range(20):
        w.write(np.full((240, 320, 3), 200, np.uint8))
    w.release()
    res, _ = pipeline.analyze(path)
    assert res["net"] == {"found": False} and res["shots"] == []


def test_api_net_from_still_and_analyze(clip):
    import cv2
    from fastapi.testclient import TestClient

    from slapshot_vision.api import app

    path, cam, _ = clip
    client = TestClient(app)
    cap = cv2.VideoCapture(path)
    ok, frame = cap.read()
    cap.release()
    jpg = cv2.imencode(".jpg", frame)[1].tobytes()
    net = client.post("/net/detect", files={"image": ("still.jpg", jpg, "image/jpeg")}).json()
    assert net["found"]
    got = np.array([float(v) for v in net["corners"].split(",")]).reshape(4, 2) * [cam.width, cam.height]
    assert np.abs(got - cam.project(geo.OPENING_3D)).max() < 4.0

    with open(path, "rb") as f:
        res = client.post("/analyze", files={"video": ("clip.mp4", f, "video/mp4")}, data={"corners": net["corners"], "impacts_ms": "[]"})
    assert res.status_code == 200 and len(res.json()["shots"]) == 5
