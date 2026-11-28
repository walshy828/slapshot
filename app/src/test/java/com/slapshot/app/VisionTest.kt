package com.slapshot.app

import com.slapshot.app.data.ShotRecord
import com.slapshot.app.data.decodePts
import com.slapshot.app.data.toRecord
import com.slapshot.app.shoot.ShotCall
import com.slapshot.app.shoot.ShotEvent
import com.slapshot.app.shoot.ShotFusion
import com.slapshot.app.shoot.ShotOutcome
import com.slapshot.app.shoot.VisionClient
import com.slapshot.app.shoot.VisionShot
import com.slapshot.app.stats.ShootingInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionTest {
    /** Shape of a real reply from the vision service, including fields this app version ignores and a null. */
    private val reply = """
        {"version":"vision-0.1","video":{"width":1280,"height":720,"fps":120.0,"frames":840},
         "net":{"found":true,"source":"provided","confidence":1.0,"corners":"0.4268,0.4261,0.5734,0.4266,0.5741,0.6030,0.4274,0.6002"},
         "camera":{"distance_to_goal_line_ft":30.6,"height_ft":4.6,"lateral_ft":4.8,"focal_px":986.0,"corner_fit_px":0.5},
         "shots":[{"index":1,"path_model":"air","release_ms":585.0,"impact_ms":835.0,"outcome":"GOAL","zone":"top-right","miss":null,
           "margin_in":8.3,"close_call":false,"timed_by_sound":true,"net_x_in":60.4,"net_y_in":9.8,"net_sigma_in":0.2,
           "speed_mph":61.3,"speed_sigma_mph":0.2,"elevation_deg":11.2,"azimuth_deg":-1.9,"release_distance_ft":21.3,
           "release_lateral_ft":1.6,"frames_seen":31,"fit_rms_px":0.18,"confidence":1.0,
           "path":[[0.5,0.98],[0.52,0.7],[0.548,0.46]],"impact_point":[0.548,0.46],"seen":[[0.5,0.9]]},
          {"index":2,"path_model":"air","release_ms":3192.0,"impact_ms":3398.0,"outcome":"MISS","zone":null,"miss":"WIDE_RIGHT",
           "margin_in":14.0,"close_call":false,"timed_by_sound":false,"net_x_in":91.8,"net_y_in":17.7,"net_sigma_in":null,
           "speed_mph":68.6,"path":[],"impact_point":[]}],
         "warnings":["Recorded at 60 fps; 120 fps or more gives far better puck tracking."],
         "summary":{"shots":2,"goals":1,"posts":0,"misses":1,"avg_mph":65.0,"max_mph":68.6}}
    """.trimIndent()

    private fun heard(release: Double?, impact: Double?, outcome: ShotOutcome, mph: Double? = null) =
        ShotEvent(index = 0, releaseMs = release, impactMs = impact, outcome = outcome, mph = mph)

    private fun seen(impact: Double, outcome: String, closeCall: Boolean = false, mph: Double? = 60.0, zone: String? = "top-left") =
        VisionShot(releaseMs = impact - 250, impactMs = impact, outcome = outcome, zone = zone, closeCall = closeCall, speedMph = mph, netXIn = 8.0, netYIn = 6.0)

    @Test fun parsesServiceReply() {
        val r = VisionClient.parseResult(reply)
        assertEquals("vision-0.1", r.version)
        assertEquals(30.6, r.camera!!.distanceToGoalLineFt!!, 1e-9)
        assertEquals(2, r.shots.size)
        assertEquals("GOAL", r.shots[0].outcome)
        assertEquals(60.4, r.shots[0].netXIn!!, 1e-9)
        assertEquals(3, r.shots[0].path.size)
        assertNull(r.shots[1].netSigmaIn)
        assertEquals("WIDE_RIGHT", r.shots[1].miss)
        assertEquals(1, r.warnings.size)
    }

    @Test fun normalizesServiceAddress() {
        assertEquals("http://192.168.1.20:8000", VisionClient.normalizeUrl(" 192.168.1.20:8000/ "))
        assertEquals("https://vision.example", VisionClient.normalizeUrl("https://vision.example/"))
    }

    @Test fun pairsTrackedShotsWithWhatWasHeard() {
        val r = VisionClient.parseResult(reply)
        val audio = listOf(
            heard(600.0, 870.0, ShotOutcome.HIT, mph = 58.0),
            heard(2000.0, 2300.0, ShotOutcome.HIT, mph = 44.0), // heard but the puck was never tracked
            heard(3200.0, 3430.0, ShotOutcome.HIT, mph = 70.0),
        )
        val shots = ShotFusion.merge(audio, r.shots, trustTrackedSpeed = true)
        assertEquals(listOf(1, 2, 3), shots.map { it.number })
        assertEquals(listOf(ShotCall.GOAL, ShotCall.UNKNOWN, ShotCall.MISS), shots.map { it.call })
        assertEquals(61.3, shots[0].mph!!, 1e-9)
        assertEquals("tracking", shots[0].mphSource)
        assertEquals("sound", shots[1].mphSource)
        assertNull(shots[2].zone)
        assertEquals("WIDE_RIGHT", shots[2].miss)
    }

    @Test fun soundSpeedPreferredWhenLensUnknown() {
        val shots = ShotFusion.merge(listOf(heard(0.0, 260.0, ShotOutcome.HIT, mph = 52.0)), listOf(seen(250.0, "GOAL")), trustTrackedSpeed = false)
        assertEquals(52.0, shots.single().mph!!, 1e-9)
        assertEquals("sound", shots.single().mphSource)
    }

    @Test fun ringSettlesACloseCall() {
        val rang = listOf(heard(null, 260.0, ShotOutcome.POST))
        val close = ShotFusion.merge(rang, listOf(seen(250.0, "GOAL", closeCall = true)), true).single()
        assertEquals(ShotCall.POST, close.call)
        assertFalse(close.closeCall)
        // A clear goal that also rang went in off the iron: still a goal.
        val clear = ShotFusion.merge(rang, listOf(seen(250.0, "GOAL")), true).single()
        assertEquals(ShotCall.GOAL, clear.call)
        assertTrue(clear.heardRing)
    }

    @Test fun soundOnlySessionsStillListShots() {
        val shots = ShotFusion.merge(listOf(heard(0.0, 250.0, ShotOutcome.HIT, 55.0), heard(null, 3000.0, ShotOutcome.POST)), emptyList(), false)
        assertEquals(listOf(ShotCall.UNKNOWN, ShotCall.POST), shots.map { it.call })
    }

    @Test fun shotRecordKeepsThePath() {
        val shot = ShotFusion.merge(emptyList(), VisionClient.parseResult(reply).shots, true).first()
        val rec = shot.toRecord(sessionId = 7, playerId = 3, createdAt = 99)
        assertEquals("GOAL", rec.outcome)
        assertEquals(3, decodePts(rec.path).size)
        assertEquals(0.548, decodePts(rec.impactPoint).single().x, 1e-4)
    }

    private fun rec(call: ShotCall, x: Double? = null, y: Double? = null, miss: String? = null, mph: Double? = null) = ShotRecord(
        sessionId = 1, playerId = 1, createdAt = 0, number = 0, releaseMs = null, impactMs = null, outcome = call.name, zone = null, miss = miss,
        netXIn = x, netYIn = y, netSigmaIn = null, mph = mph, mphSource = null, elevationDeg = null, azimuthDeg = null,
        releaseDistanceFt = null, confidence = null, closeCall = false, heardRing = false, path = null, impactPoint = null,
    )

    @Test fun insightsNeedEnoughShots() {
        val few = List(4) { rec(ShotCall.MISS, miss = "HIGH") }
        assertTrue(ShootingInsights.summarize(few).tips.isEmpty())
    }

    @Test fun insightsCallOutMissDirectionAndSide() {
        val shots = List(6) { rec(ShotCall.GOAL, x = 10.0, y = 30.0, mph = 50.0) } +
            List(4) { rec(ShotCall.MISS, miss = "HIGH", mph = 58.0) } + rec(ShotCall.MISS, miss = "WIDE_LEFT", mph = 57.0) +
            rec(ShotCall.UNKNOWN, mph = 40.0)
        val s = ShootingInsights.summarize(shots)
        assertEquals(11, s.tracked)
        assertEquals(55, s.scoringPct)
        assertTrue(s.tips.any { "over the net" in it })
        assertTrue(s.tips.any { "left side" in it })
        assertTrue(s.tips.any { "top third" in it })
        assertTrue(s.tips.any { "shoot harder" in it })
    }
}
