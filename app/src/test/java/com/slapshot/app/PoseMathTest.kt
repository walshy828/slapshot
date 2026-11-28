package com.slapshot.app

import com.slapshot.app.ai.AiVideoOptions
import com.slapshot.app.ai.ClipWindow
import com.slapshot.app.ai.GeminiProvider
import com.slapshot.app.ai.Rubric
import com.slapshot.app.pose.LocalDrills
import com.slapshot.app.pose.LocalScorer
import com.slapshot.app.pose.PoseSummary
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.PlayLevel
import com.slapshot.app.data.Player
import com.slapshot.app.data.Position
import com.slapshot.app.data.ShotType
import com.slapshot.app.pose.Lm
import com.slapshot.app.pose.P3
import com.slapshot.app.pose.PoseAnalyzer
import com.slapshot.app.pose.PoseFrame
import com.slapshot.app.pose.PoseMath
import com.slapshot.app.pose.PoseTargets
import com.slapshot.app.pose.RangeStatus
import com.slapshot.app.pose.SavedTrack
import com.slapshot.app.pose.ShotPose
import com.slapshot.app.pose.Sides
import com.slapshot.app.pose.TrackFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseMathTest {
    @Test fun anglesAndKneeFlex() {
        assertEquals(90.0, PoseMath.angle(P3(1f, 0f), P3(0f, 0f), P3(0f, 1f)), 1e-6)
        assertEquals(180.0, PoseMath.angle(P3(-1f, 0f), P3(0f, 0f), P3(1f, 0f)), 1e-6)
        assertTrue(PoseMath.angle(P3(0f, 0f), P3(0f, 0f), P3(1f, 0f)).isNaN())

        val w = MutableList(33) { P3(0f, 0f) }
        w[Lm.L_HIP] = P3(0f, 0f); w[Lm.L_KNEE] = P3(0f, 0.5f); w[Lm.L_ANKLE] = P3(0f, 1f)
        assertEquals(0.0, PoseMath.kneeFlex(w, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE), 1e-6)
        w[Lm.L_ANKLE] = P3(0.5f, 0.5f)
        assertEquals(90.0, PoseMath.kneeFlex(w, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE), 1e-6)
    }

    @Test fun trunkLeanIsMeasuredFromVertical() {
        val w = MutableList(33) { P3(0f, 0f) }
        w[Lm.L_HIP] = P3(-0.1f, 0f); w[Lm.R_HIP] = P3(0.1f, 0f)
        w[Lm.L_SHOULDER] = P3(-0.2f, -0.5f); w[Lm.R_SHOULDER] = P3(0.2f, -0.5f) // y points down, so up is negative
        assertEquals(0.0, PoseMath.trunkLean(w), 1e-6)
        w[Lm.L_SHOULDER] = P3(-0.2f, -0.5f, 0.5f); w[Lm.R_SHOULDER] = P3(0.2f, -0.5f, 0.5f)
        assertEquals(45.0, PoseMath.trunkLean(w), 1e-4)
    }

    @Test fun yawWrapsAndMedianIgnoresNaN() {
        assertEquals(20.0, PoseMath.yawDelta(170.0, -170.0), 1e-9)
        assertEquals(30.0, PoseMath.yawDelta(10.0, 40.0), 1e-9)
        assertEquals(2.0, PoseMath.median(listOf(3.0, 1.0, Double.NaN, 2.0))!!, 0.0)
        assertEquals(2.5, PoseMath.median(listOf(1.0, 4.0, 2.0, 3.0))!!, 0.0)
        assertNull(PoseMath.median(listOf(Double.NaN)))
    }

    @Test fun sidesFollowHandedness() {
        assertEquals(Lm.R_KNEE, Sides.of(Handedness.LEFT).frontKnee)
        assertEquals(Lm.L_WRIST, Sides.of(Handedness.LEFT).bottomWrist)
        assertEquals(Lm.L_KNEE, Sides.of(Handedness.RIGHT).frontKnee)
        assertEquals(Lm.R_WRIST, Sides.of(Handedness.RIGHT).bottomWrist)
    }

    @Test fun targetsCoverEveryMetricAndShotType() {
        PoseTargets.metrics.forEach { m ->
            ShotType.entries.forEach { t -> assertTrue("${m.key}/$t", PoseTargets.range(m.key, t) != null) }
        }
        assertEquals(RangeStatus.LOW, PoseTargets.status("back_knee_load", ShotType.WRIST, 10.0))
        assertEquals(RangeStatus.IN_RANGE, PoseTargets.status("back_knee_load", ShotType.WRIST, 50.0))
        assertEquals(RangeStatus.HIGH, PoseTargets.status("stance_width", ShotType.SLAP, 3.0))
        assertEquals("75%", PoseTargets.format("weight_shift", 0.75))
        assertEquals("1.5×", PoseTargets.format("stance_width", 1.5))
    }

    /**
     * Synthetic right-handed shooter: two quick bottom-hand movements at 1.0 s and 3.0 s, with the hips loaded
     * on the back (right) foot just before each and over the front (left) foot just after.
     */
    private fun syntheticClip(): List<PoseFrame> {
        val releases = listOf(1_000L, 3_000L)
        return (0..80).map { i ->
            val t = i * 50L
            val passed = releases.count { t >= it }
            val wristX = 0.5f + 0.3f * (passed % 2)
            val hipX = when {
                releases.any { t in (it - 500) until it } -> 0.3f
                releases.any { t in it..(it + 500) } -> -0.3f
                else -> 0f
            }
            val img = MutableList(33) { P3(0.5f, 0.5f) }
            img[Lm.L_SHOULDER] = P3(0.45f, 0.3f); img[Lm.R_SHOULDER] = P3(0.55f, 0.3f)
            img[Lm.L_HIP] = P3(0.45f, 0.5f); img[Lm.R_HIP] = P3(0.55f, 0.5f)
            img[Lm.R_WRIST] = P3(wristX, 0.5f)

            val w = MutableList(33) { P3(0f, 0f) }
            w[Lm.L_SHOULDER] = P3(hipX - 0.2f, -0.5f); w[Lm.R_SHOULDER] = P3(hipX + 0.2f, -0.5f)
            w[Lm.L_HIP] = P3(hipX - 0.1f, 0f); w[Lm.R_HIP] = P3(hipX + 0.1f, 0f)
            w[Lm.L_ANKLE] = P3(-0.4f, 0.9f); w[Lm.R_ANKLE] = P3(0.4f, 0.9f)
            w[Lm.L_KNEE] = P3((hipX - 0.5f) / 2, 0.4f); w[Lm.R_KNEE] = P3((hipX + 0.5f) / 2, 0.4f)
            PoseFrame(t, img, w)
        }
    }

    @Test fun analyzerFindsShotsAndWeightTransfer() {
        val summary = PoseAnalyzer.analyze(syntheticClip(), Handedness.RIGHT, aspect = 1f)
        assertEquals(81, summary.framesWithPlayer)
        assertEquals(listOf(1_000L, 3_000L), summary.shots.map { it.releaseMs })
        assertEquals(0.75, summary.metrics.getValue("weight_shift"), 1e-4)
        assertEquals(2.0, summary.metrics.getValue("stance_width"), 1e-4)
        PoseTargets.metrics.forEach { assertTrue(it.key, summary.metrics.getValue(it.key).isFinite()) }
    }

    @Test fun stillPlayerHasNoShots() {
        val still = syntheticClip().map { f -> f.copy(image = f.image.toMutableList().also { it[Lm.R_WRIST] = P3(0.5f, 0.5f) }) }
        val summary = PoseAnalyzer.analyze(still, Handedness.RIGHT, aspect = 1f)
        assertTrue(summary.shots.isEmpty())
        assertNull(PoseAnalyzer.promptContext(summary, ShotType.WRIST))
    }

    @Test fun framesWithoutPlayerAreSkipped() {
        val empty = (0..10).map { PoseFrame(it * 50L, emptyList(), emptyList()) }
        val summary = PoseAnalyzer.analyze(empty, Handedness.LEFT, aspect = 0.56f)
        assertEquals(0, summary.framesWithPlayer)
        assertTrue(summary.shots.isEmpty())
    }

    @Test fun promptIncludesMeasuredAngles() {
        val summary = PoseAnalyzer.analyze(syntheticClip(), Handedness.RIGHT, aspect = 1f)
        val ctx = PoseAnalyzer.promptContext(summary, ShotType.WRIST)!!
        assertTrue(ctx.contains("Weight transfer: 75%"))
        val player = Player(
            id = 1, name = "Sam", birthYear = 2012, position = Position.FORWARD, shoots = Handedness.RIGHT,
            heightCm = 150, weightKg = 40, level = PlayLevel.PEEWEE,
        )
        assertTrue(Rubric.prompt(player, ShotType.WRIST, ctx).contains("MEASURED BODY ANGLES"))
        assertTrue(!Rubric.prompt(player, ShotType.WRIST).contains("MEASURED BODY ANGLES"))
    }

    @Test fun shotWindowsMergeAndClamp() {
        fun shot(r: Long) = ShotPose(r, r - 300, r + 300, emptyMap())
        val s = PoseSummary(10, 10, listOf(shot(500), shot(2_000), shot(6_000)), emptyMap())
        assertEquals(
            listOf(ClipWindow(0, 2_800), ClipWindow(4_800, 6_500)),
            PoseAnalyzer.shotWindows(s, durationMs = 6_500),
        )
        assertTrue(PoseAnalyzer.shotWindows(PoseSummary(10, 10, emptyList(), emptyMap()), 5_000).isEmpty())
    }

    @Test fun geminiPartsUseOffsetsOnlyWhenClipped() {
        val full = GeminiProvider.videoParts("uri", "video/mp4", AiVideoOptions(fps = 4))
        assertEquals(1, full.size)
        assertTrue(!full[0].toString().contains("start_offset") && full[0].toString().contains("\"fps\":4"))
        val clipped = GeminiProvider.videoParts("uri", "video/mp4", AiVideoOptions(2, listOf(ClipWindow(800, 2_800), ClipWindow(4_050, 6_000))))
        assertEquals(2, clipped.size)
        assertTrue(clipped[0].toString().contains("\"start_offset\":\"0.800s\"") && clipped[0].toString().contains("\"end_offset\":\"2.800s\""))
        assertTrue(clipped[1].toString().contains("\"start_offset\":\"4.050s\""))
    }

    @Test fun localMetricScoreShape() {
        assertEquals(10.0, LocalScorer.metricScore(50.0, 40.0, 60.0), 1e-9)
        assertEquals(8.0, LocalScorer.metricScore(40.0, 40.0, 60.0), 1e-9)
        assertEquals(4.0, LocalScorer.metricScore(30.0, 40.0, 60.0), 1e-9)
        assertEquals(1.0, LocalScorer.metricScore(-100.0, 40.0, 60.0), 1e-9)
    }

    @Test fun localScorerScoresOnlyPoseCategories() {
        val summary = PoseAnalyzer.analyze(syntheticClip(), Handedness.RIGHT, aspect = 1f)
        val a = LocalScorer.score(summary, ShotType.WRIST)
        assertTrue(a.videoUsable)
        assertEquals(2, a.shotsDetected)
        assertEquals(LocalScorer.categoryMetrics.keys, a.categories.map { it.key }.toSet())
        a.categories.forEach { assertTrue(it.score in 1.0..10.0) }
        assertTrue(a.recommendations.isNotEmpty() && a.recommendations.size <= 3)
        val known = Rubric.categories.map { it.key }.toSet()
        a.recommendations.forEach { assertTrue(it.categoryKey in known) }
        // Synthetic clip has straight legs, so knee bend should be flagged.
        assertTrue(a.weaknesses.any { it.contains("knee", ignoreCase = true) })
    }

    @Test fun releaseTimeFinishAndFollowThroughAreMeasured() {
        val summary = PoseAnalyzer.analyze(syntheticClip(), Handedness.RIGHT, aspect = 1f)
        // Load is the first back-weighted frame, 0.5 s before each release; the image hips never move after the finish.
        assertEquals(0.5, summary.metrics.getValue("release_time"), 1e-9)
        assertEquals(0.0, summary.metrics.getValue("finish_balance"), 1e-9)
        assertEquals(-1.0, summary.metrics.getValue("follow_through_height"), 1e-4)
        assertEquals("≤0.35 s", PoseTargets.formatRange("release_time", ShotType.SNAP))
    }

    @Test fun driftingAfterTheFinishIsCaught() {
        val drifted = syntheticClip().map { f ->
            val shift = if (f.tMs in 1_050L..1_400L) 0.1f else 0f
            f.copy(image = f.image.toMutableList().also {
                it[Lm.L_HIP] = P3(0.45f + shift, 0.5f); it[Lm.R_HIP] = P3(0.55f + shift, 0.5f)
            })
        }
        val summary = PoseAnalyzer.analyze(drifted, Handedness.RIGHT, aspect = 1f)
        assertEquals(0.5, summary.shots[0].metrics.getValue("finish_balance"), 1e-5)
        assertEquals(0.0, summary.shots[1].metrics.getValue("finish_balance"), 1e-9)
    }

    @Test fun oneSidedMetricsRewardLess() {
        assertEquals(10.0, LocalScorer.oneSidedScore(0.0, 0.0, 0.6), 1e-9)
        assertEquals(8.0, LocalScorer.oneSidedScore(0.6, 0.0, 0.6), 1e-9)
        assertEquals(1.0, LocalScorer.oneSidedScore(1.2, 0.0, 0.6), 1e-9)
        assertEquals(RangeStatus.IN_RANGE, PoseTargets.status("release_time", ShotType.WRIST, -0.1))
        assertEquals(RangeStatus.HIGH, PoseTargets.status("release_time", ShotType.SNAP, 0.5))
        assertEquals(RangeStatus.LOW, PoseTargets.status("follow_through_height", ShotType.WRIST, -1.5))
    }

    @Test fun consistencyNeedsThreeShotsAndDropsWithSpread() {
        fun shots(vararg v: Double) = PoseSummary(0, 0, v.mapIndexed { i, x -> ShotPose(i * 2_000L, 0, 0, mapOf("back_knee_load" to x)) }, emptyMap())
        assertNull(LocalScorer.consistency(shots(50.0, 50.0), ShotType.WRIST))
        assertEquals(10.0, LocalScorer.consistency(shots(50.0, 50.0, 50.0), ShotType.WRIST)!!, 1e-9)
        assertTrue(LocalScorer.consistency(shots(20.0, 50.0, 80.0), ShotType.WRIST)!! < 5.0)
    }

    @Test fun eachShotUsesTheSessionWeights() {
        val summary = PoseAnalyzer.analyze(syntheticClip(), Handedness.RIGHT, aspect = 1f)
        val a = LocalScorer.score(summary, ShotType.SLAP)
        summary.shots.zip(a.shots).forEach { (s, r) ->
            assertEquals(Rubric.overall(ShotType.SLAP, LocalScorer.categoryScores(s.metrics, ShotType.SLAP)), r.score, 1e-9)
        }
    }

    @Test fun snapWeightGuidanceAgreesWithTheShotGuide() {
        val player = Player(
            id = 1, name = "Sam", birthYear = 2012, position = Position.FORWARD, shoots = Handedness.RIGHT,
            heightCm = 150, weightKg = 40, level = PlayLevel.PEEWEE,
        )
        val p = Rubric.prompt(player, ShotType.SNAP)
        assertTrue(!p.contains("leg nearest the blade") && p.contains("front foot"))
        assertEquals(5, Rubric.VERSION)
    }

    @Test fun localScorerRejectsClipWithoutShots() {
        val a = LocalScorer.score(PoseSummary(20, 0, emptyList(), emptyMap()), ShotType.SNAP)
        assertTrue(!a.videoUsable && a.videoIssue.contains("wasn't found"))
    }

    @Test fun localDrillsCoverEveryMetricAndDirection() {
        PoseTargets.metrics.forEach { m ->
            listOf(RangeStatus.LOW, RangeStatus.HIGH).forEach { st ->
                val t = LocalDrills.tip(m.key, st)
                assertTrue("${m.key}/$st", t.cue.isNotBlank() && t.drill.isNotBlank())
            }
        }
    }

    @Test fun promptDescribesClips() {
        val player = Player(
            id = 1, name = "Sam", birthYear = 2012, position = Position.FORWARD, shoots = Handedness.RIGHT,
            heightCm = 150, weightKg = 40, level = PlayLevel.PEEWEE,
        )
        assertTrue(Rubric.prompt(player, ShotType.WRIST, null, clipCount = 3).contains("3 short clip(s)"))
        assertTrue(Rubric.prompt(player, ShotType.WRIST).contains("expect about 3"))
    }

    @Test fun savedTrackLooksUpFrameAtPosition() {
        val track = SavedTrack(1f, listOf(ShotPose(100, 0, 200, emptyMap())), listOf(TrackFrame(0), TrackFrame(50), TrackFrame(100)))
        assertEquals(0L, track.frameAt(-5)!!.t)
        assertEquals(50L, track.frameAt(99)!!.t)
        assertEquals(100L, track.frameAt(5_000)!!.t)
        assertNull(SavedTrack(1f, emptyList(), emptyList()).frameAt(0))
    }
}
