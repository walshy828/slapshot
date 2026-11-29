import pytest

from slapshot_vision import accuracy

W, H = 72.0, 48.0  # regulation net: zones are 24 × 16 in
NET = {"width_in": W, "height_in": H, "post_in": 2.375}


def shot(call: str, x: float | None = None, y: float | None = None) -> dict:
    return {"call": call, "netXIn": x, "netYIn": y}


def test_targets_parse_and_zones_follow_the_shooters_view():
    assert accuracy.parse_target("top_left") == "TOP_LEFT" and accuracy.parse_target(None) is None
    with pytest.raises(ValueError):
        accuracy.parse_target("GLOVE")
    assert accuracy.parse_shot_type("snap") == "SNAP"
    with pytest.raises(ValueError):
        accuracy.parse_shot_type("BACKHAND")
    assert accuracy.zone_box("TOP_LEFT", W, H) == (0, 0, 24, 16)
    assert accuracy.zone_box("BOTTOM_RIGHT", W, H) == (48, 32, 72, 48)
    assert accuracy.zone_box("ANY", W, H) == (0, 0, W, H)
    assert accuracy.aim_point("FIVE_HOLE", W, H) == (36, 40)


def test_outcomes_against_a_corner():
    t = "TOP_LEFT"
    assert accuracy.outcome(shot("GOAL", 10, 8), t, W, H) == "HIT"
    assert accuracy.outcome(shot("GOAL", 25, 8), t, W, H) == "HIT"  # within a puck radius of the zone
    assert accuracy.outcome(shot("GOAL", 40, 30), t, W, H) == "NET"
    assert accuracy.outcome(shot("POST"), t, W, H) == "IRON"
    assert accuracy.outcome(shot("MISS", -5, 4), t, W, H) == "MISS"
    assert accuracy.outcome(shot("GOAL"), t, W, H) is None  # a goal with no position can't be placed
    assert accuracy.outcome(shot("GOAL"), "ANY", W, H) == "HIT"
    assert accuracy.outcome(shot("UNKNOWN"), t, W, H) is None


def test_session_scores_weight_harder_targets():
    shots = [shot("GOAL", 10, 8), shot("GOAL", 12, 6), shot("GOAL", 40, 30), shot("MISS", -5, 4), shot("UNKNOWN")]
    a = accuracy.session_accuracy(shots, {"target": "TOP_LEFT", "net": NET})
    assert (a["judged"], a["hits"], a["hitPct"]) == (4, 2, 50)
    assert a["score"] == pytest.approx((1 + 1 + 0.4 + 0) / 4 * 100)
    assert a["weightedScore"] == pytest.approx(min(100, a["score"] * 1.3))
    assert accuracy.session_accuracy(shots, {"net": NET}) is None  # no target picked


def test_bias_is_told_apart_from_spread():
    # Tight group 10 in right of and 8 in above the bottom-left aim point (12, 40): an aim problem.
    aimed_off = [shot("GOAL", 22 + dx, 32 + dy) for dx, dy in ((0, 0), (1, -1), (-1, 1), (1, 1))]
    a = accuracy.session_accuracy(aimed_off, {"target": "BOTTOM_LEFT", "net": NET})
    bs = a["biasSpread"]
    assert bs["biasRightIn"] == pytest.approx(10.2, abs=0.1) and bs["biasUpIn"] == pytest.approx(7.8, abs=0.1)
    assert bs["spreadIn"] < 2
    assert len(a["tips"]) == 1 and "high and right" in a["tips"][0] and "aim" in a["tips"][0]

    # Centred on the aim point but scattered: a motion problem.
    scattered = [shot("GOAL", 12 + dx, 40 + dy) for dx, dy in ((15, 0), (-15, 0), (0, 8), (0, -15))]
    b = accuracy.session_accuracy(scattered, {"target": "BOTTOM_LEFT", "net": NET})
    assert b["biasSpread"]["biasIn"] < 6 and b["biasSpread"]["spreadIn"] >= 10
    assert len(b["tips"]) == 1 and "scatter" in b["tips"][0]

    assert accuracy.bias_and_spread([(1.0, 1.0), (2.0, 2.0)]) is None


def test_aim_advice_follows_the_direction_that_is_off():
    level_but_right = {"placed": 5, "biasRightIn": 15.0, "biasUpIn": -0.8, "biasIn": 15.0, "spreadIn": 4.0, "avgErrorIn": 15.0}
    (tip,) = accuracy.tips(level_but_right)
    assert "right of the target" in tip and "higher" not in tip and "blade points at the target" in tip
    (tip,) = accuracy.tips({**level_but_right, "biasRightIn": 0.0, "biasUpIn": 9.0, "biasIn": 9.0})
    assert "high of the target" in tip and "finish lower" in tip


def test_sessions_pool_offsets_from_their_own_targets():
    left = {"setup": {"target": "TOP_LEFT", "net": NET}, "result": {"shots": [shot("GOAL", 12, 8)] * 2}}
    right = {"setup": {"target": "TOP_RIGHT", "net": NET}, "result": {"shots": [shot("GOAL", 60, 8), shot("MISS", 80, 8)]}}
    untargeted = {"setup": {"net": NET}, "result": {"shots": [shot("GOAL", 36, 24)] * 5}}
    o = accuracy.overall([left, right, untargeted])
    assert (o["judged"], o["hits"], o["hitPct"]) == (4, 3, 75)
    assert o["biasSpread"]["placed"] == 4 and o["biasSpread"]["biasRightIn"] == pytest.approx(5.0)
