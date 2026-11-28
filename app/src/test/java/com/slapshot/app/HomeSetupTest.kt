package com.slapshot.app

import com.slapshot.app.ai.Rubric
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.NetSize
import com.slapshot.app.data.PlayLevel
import com.slapshot.app.data.Player
import com.slapshot.app.data.Position
import com.slapshot.app.data.toRecord
import com.slapshot.app.data.ShotType
import com.slapshot.app.data.Surface
import com.slapshot.app.shoot.AudioAnalyzer
import com.slapshot.app.shoot.Onset
import com.slapshot.app.shoot.ShotCall
import com.slapshot.app.shoot.ShotEvent
import com.slapshot.app.shoot.ShotFusion
import com.slapshot.app.shoot.ShotGeometry
import com.slapshot.app.shoot.ShotOutcome
import com.slapshot.app.shoot.TrackedShot
import com.slapshot.app.shoot.VisionShot
import com.slapshot.app.stats.ShootingInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Off-ice, at-home use: stickhandling on hard floors, home net sizes and judging technique in shoes. */
class HomeSetupTest {
    private val geometry = ShotGeometry.feet(20.0, 8.0)

    private fun tap(t: Double, db: Double = -12.0) = Onset(t, db, 0.0, 0.0, false)

    @Test fun steadyEqualTapsAreStickhandling() {
        val taps = listOf(500.0, 810.0, 1_090.0, 1_400.0, 1_700.0, 2_020.0).map { tap(it, -12.0 + (it % 3)) }
        val release = tap(2_470.0, -2.0) // harder and off the beat
        val impact = tap(2_470.0 + 250, -8.0)
        val marked = AudioAnalyzer.markHandling(taps + release + impact)
        assertEquals(6, marked.count { it.isHandling })
        val shot = AudioAnalyzer.pairShots(marked, geometry).single()
        assertEquals(2_470.0, shot.releaseMs!!, 0.0)
        // Without the filter the taps pair up into shots of their own.
        assertTrue(AudioAnalyzer.pairShots(taps + release + impact, geometry).size > 1)
    }

    @Test fun stickhandlingIsFollowedThroughOtherSounds() {
        // The previous shot hits the net while the next puck is being handled: that impact lands between taps.
        val taps = listOf(750.0, 962.0, 1_191.0, 1_417.0).map { tap(it) }
        val marked = AudioAnalyzer.markHandling(taps + tap(853.0, -9.8) + tap(1_920.0, 0.0))
        assertEquals(listOf(750.0, 962.0, 1_191.0, 1_417.0), marked.filter { it.isHandling }.map { it.timeMs })
    }

    @Test fun aStrayTapBeforeAShotIsNotItsRelease() {
        val shot = AudioAnalyzer.pairShots(listOf(tap(74.0, -12.0), tap(619.0, -1.5), tap(855.0, -9.8)), geometry).single()
        assertEquals(619.0, shot.releaseMs!!, 0.0)
        assertEquals(855.0, shot.impactMs!!, 0.0)
        // A loud post after a quiet release is still that shot.
        val post = AudioAnalyzer.pairShots(listOf(tap(0.0, -14.0), Onset(300.0, -2.0, 200.0, 3_000.0, true)), geometry).single()
        assertEquals(0.0, post.releaseMs!!, 0.0)
        assertEquals(ShotOutcome.POST, post.outcome)
    }

    @Test fun releaseImpactAndRattleAreNotStickhandling() {
        val marked = AudioAnalyzer.markHandling(listOf(tap(0.0, -2.0), tap(250.0, -6.0), tap(500.0, -8.0)))
        assertFalse(marked.any { it.isHandling })
    }

    @Test fun shotsOnlyOneSenseNoticedAreLeftOut() {
        val heard = listOf(
            ShotEvent(1, 1_000.0, 1_400.0, ShotOutcome.HIT, mph = 50.0),
            ShotEvent(2, 5_000.0, null, ShotOutcome.NO_IMPACT), // a stray sound tracking never saw
            ShotEvent(3, null, 8_000.0, ShotOutcome.POST),       // posts are kept
        )
        val tracked = listOf(
            VisionShot(releaseMs = 1_010.0, impactMs = 1_420.0, outcome = "GOAL", framesSeen = 30),
            VisionShot(releaseMs = 3_000.0, impactMs = 3_090.0, outcome = "MISS", framesSeen = 8), // brief and silent
            VisionShot(releaseMs = 6_000.0, impactMs = 6_300.0, outcome = "GOAL", framesSeen = 30), // silent but clear
        )
        val merged = ShotFusion.combine(heard, tracked, trustTrackedSpeed = true, trackingWorked = true, fps = 120.0)
        assertEquals(listOf(1_010.0, 6_000.0, null), merged.shots.map { it.releaseMs })
        assertEquals(2, merged.dropped)
        // Sound only: everything heard is kept, as before.
        assertEquals(3, ShotFusion.merge(heard, emptyList(), true).size)
    }

    private val player = Player(
        name = "Sam", birthYear = 2014, position = Position.FORWARD, shoots = Handedness.LEFT,
        heightCm = 150, weightKg = 42, level = PlayLevel.PEEWEE,
    )

    @Test fun promptSaysWhereThePlayerShoots() {
        val home = Rubric.prompt(player, ShotType.WRIST)
        assertTrue(home.contains("off-ice at home on synthetic ice tiles") && home.contains("in shoes rather than skates"))
        assertTrue(home.contains("can be done at home, and categoryKey"))
        val ice = Rubric.prompt(player, ShotType.WRIST, surface = Surface.ICE)
        assertTrue(ice.contains("SETTING: filmed on real ice, in skates.") && ice.contains("at home or on the ice"))
        assertFalse(Rubric.prompt(player, ShotType.SLAP, surface = Surface.HARD_FLOOR).contains("the ice"))
    }

    @Test fun netSizesAreChecked() {
        assertTrue(NetSize.PRESETS.all { it.second.valid })
        assertFalse(NetSize(200.0, 48.0, 2.0).valid)
        assertEquals("54 × 44 in", NetSize(54.0, 44.0, 1.5).label)
    }

    @Test fun insightsUseThirdsOfTheActualNet() {
        // Ten goals all in the left third of a 54 in net; on a regulation net half of them would be "middle".
        val goals = (0 until 10).map { i ->
            TrackedShot(i + 1, releaseMs = i * 3_000.0, impactMs = null, call = ShotCall.GOAL, netXIn = 6.0 + i, netYIn = 30.0).toRecord(1, 1, 0)
        }
        val tips = ShootingInsights.summarize(goals, NetSize(54.0, 44.0, 1.5)).tips
        assertTrue(tips.toString(), tips.any { it.startsWith("You score mostly on the left side (10 of 10") })
    }
}
