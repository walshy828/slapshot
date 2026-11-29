package com.slapshot.app

import com.slapshot.app.data.NetSize
import com.slapshot.app.data.ShotRecord
import com.slapshot.app.stats.Target
import com.slapshot.app.stats.TargetAccuracy
import com.slapshot.app.stats.TargetAccuracy.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as the service's tests/test_accuracy.py, so the two stay in step. */
class TargetAccuracyTest {
    private val net = NetSize.REGULATION // zones are 24 × 16 in

    private fun shot(call: String, x: Double? = null, y: Double? = null) = ShotRecord(
        sessionId = 1, playerId = 1, createdAt = 0, number = 1, releaseMs = null, impactMs = null, outcome = call, zone = null,
        miss = null, netXIn = x, netYIn = y, netSigmaIn = null, mph = null, mphSource = null, elevationDeg = null, azimuthDeg = null,
        releaseDistanceFt = null, confidence = null, closeCall = false, heardRing = false, path = null, impactPoint = null,
    )

    @Test fun zonesFollowTheShootersView() {
        assertEquals(TargetAccuracy.Box(0.0, 0.0, 24.0, 16.0), TargetAccuracy.box(Target.TOP_LEFT, net))
        assertEquals(TargetAccuracy.Box(48.0, 32.0, 72.0, 48.0), TargetAccuracy.box(Target.BOTTOM_RIGHT, net))
        assertEquals(TargetAccuracy.Box(0.0, 0.0, 72.0, 48.0), TargetAccuracy.box(Target.ANY, net))
        val five = TargetAccuracy.box(Target.FIVE_HOLE, net)
        assertEquals(36.0, five.centerX, 1e-9); assertEquals(40.0, five.centerY, 1e-9)
        assertEquals(Target.TOP_LEFT, Target.of("TOP_LEFT")); assertNull(Target.of("GLOVE"))
    }

    @Test fun outcomesAgainstACorner() {
        val t = Target.TOP_LEFT
        assertEquals(Outcome.HIT, TargetAccuracy.outcome(shot("GOAL", 10.0, 8.0), t, net))
        assertEquals(Outcome.HIT, TargetAccuracy.outcome(shot("GOAL", 25.0, 8.0), t, net)) // within a puck radius
        assertEquals(Outcome.NET, TargetAccuracy.outcome(shot("GOAL", 40.0, 30.0), t, net))
        assertEquals(Outcome.IRON, TargetAccuracy.outcome(shot("POST"), t, net))
        assertEquals(Outcome.MISS, TargetAccuracy.outcome(shot("MISS", -5.0, 4.0), t, net))
        assertNull(TargetAccuracy.outcome(shot("GOAL"), t, net))
        assertEquals(Outcome.HIT, TargetAccuracy.outcome(shot("GOAL"), Target.ANY, net))
        assertNull(TargetAccuracy.outcome(shot("UNKNOWN"), t, net))
    }

    @Test fun sessionScoresWeightHarderTargets() {
        val shots = listOf(shot("GOAL", 10.0, 8.0), shot("GOAL", 12.0, 6.0), shot("GOAL", 40.0, 30.0), shot("MISS", -5.0, 4.0), shot("UNKNOWN"))
        val a = TargetAccuracy.session(shots, Target.TOP_LEFT, net)
        assertEquals(4, a.judged); assertEquals(2, a.hits); assertEquals(50, a.hitPct)
        assertEquals((1 + 1 + 0.4 + 0) / 4 * 100, a.score!!, 0.05)
        assertEquals(minOf(100.0, a.score!! * 1.3), a.weightedScore!!, 0.1)
    }

    @Test fun biasIsToldApartFromSpread() {
        val aimedOff = listOf(0 to 0, 1 to -1, -1 to 1, 1 to 1).map { (dx, dy) -> shot("GOAL", 22.0 + dx, 32.0 + dy) }
        val a = TargetAccuracy.session(aimedOff, Target.BOTTOM_LEFT, net)
        val bs = a.biasSpread!!
        assertEquals(10.25, bs.rightIn, 0.06); assertEquals(7.75, bs.upIn, 0.06) // shown to 0.1 in
        assertTrue(bs.spreadIn < 2)
        assertEquals(1, a.tips.size)
        assertTrue(a.tips[0], a.tips[0].contains("high and right") && a.tips[0].contains("aim"))

        val scattered = listOf(15 to 0, -15 to 0, 0 to 8, 0 to -15).map { (dx, dy) -> shot("GOAL", 12.0 + dx, 40.0 + dy) }
        val b = TargetAccuracy.session(scattered, Target.BOTTOM_LEFT, net)
        assertTrue(b.biasSpread!!.biasIn < 6 && b.biasSpread!!.spreadIn >= 10)
        assertEquals(1, b.tips.size); assertTrue(b.tips[0].contains("scatter"))

        assertNull(TargetAccuracy.biasAndSpread(listOf(1.0 to 1.0, 2.0 to 2.0)))
    }

    @Test fun aimAdviceFollowsTheDirectionThatIsOff() {
        val levelButRight = TargetAccuracy.BiasSpread(5, rightIn = 15.0, upIn = -0.8, biasIn = 15.0, spreadIn = 4.0, avgErrorIn = 15.0)
        val tip = TargetAccuracy.tips(levelButRight).single()
        assertTrue(tip, tip.contains("right of the target") && !tip.contains("higher") && tip.contains("blade points at the target"))
        val high = TargetAccuracy.tips(levelButRight.copy(rightIn = 0.0, upIn = 9.0, biasIn = 9.0)).single()
        assertTrue(high, high.contains("high of the target") && high.contains("finish lower"))
    }

    @Test fun sessionsPoolOffsetsFromTheirOwnTargets() {
        val left = Triple(Target.TOP_LEFT, net, List(2) { shot("GOAL", 12.0, 8.0) })
        val right = Triple(Target.TOP_RIGHT, net, listOf(shot("GOAL", 60.0, 8.0), shot("MISS", 80.0, 8.0)))
        val o = TargetAccuracy.pooled(listOf(left, right))
        assertEquals(4, o.judged); assertEquals(3, o.hits); assertEquals(75, o.hitPct)
        assertEquals(4, o.biasSpread!!.placed); assertEquals(5.0, o.biasSpread!!.rightIn, 1e-9)
    }
}
