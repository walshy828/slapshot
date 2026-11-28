package com.slapshot.app

import com.slapshot.app.shoot.AudioAnalyzer
import com.slapshot.app.shoot.NetCorners
import com.slapshot.app.shoot.NetModel
import com.slapshot.app.shoot.Onset
import com.slapshot.app.shoot.Pt
import com.slapshot.app.shoot.ShotGeometry
import com.slapshot.app.shoot.ShotOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class ShootingTest {
    private val sr = 48_000
    private val geometry = ShotGeometry.feet(20.0, 8.0)
    private val soundExtraMs = geometry.distanceM / AudioAnalyzer.SPEED_OF_SOUND * 1000

    /** Arrival time of the impact sound for a puck released at [releaseMs] travelling at [mph]. */
    private fun impactAt(releaseMs: Double, mph: Double) =
        releaseMs + geometry.distanceM / (mph / AudioAnalyzer.MPS_TO_MPH) * 1000 + soundExtraMs

    private class Clip(seconds: Int, sr: Int, seed: Int = 7) {
        val rnd = Random(seed)
        val s = FloatArray(seconds * sr) { (rnd.nextFloat() * 2 - 1) * 0.001f }
        val rate = sr

        /** Broadband crack: a stick strike or the puck hitting the net/backstop. */
        fun click(ms: Double, amp: Float, decayMs: Double = 4.0) {
            val start = (ms * rate / 1000).toInt()
            for (i in 0 until rate / 20) {
                val idx = start + i
                if (idx >= s.size) break
                s[idx] += (rnd.nextFloat() * 2 - 1) * amp * exp(-i * 1000.0 / rate / decayMs).toFloat()
            }
        }

        /** Metallic post: a crack plus a ringing tone. */
        fun ping(ms: Double, amp: Float, hz: Double = 3_200.0) {
            click(ms, amp)
            val start = (ms * rate / 1000).toInt()
            for (i in 0 until rate) {
                val idx = start + i
                if (idx >= s.size) break
                s[idx] += (amp * 0.6 * exp(-i.toDouble() / rate / 0.3) * sin(2 * PI * hz * i / rate)).toFloat()
            }
        }
    }

    @Test fun findsShotsPostsAndSpeed() {
        val c = Clip(12, sr)
        c.click(1_000.0, 0.8f)                        // shot 1 release
        c.click(impactAt(1_000.0, 60.0), 0.4f)         // ... hits the backstop at 60 mph
        c.click(impactAt(1_000.0, 60.0) + 300, 0.15f)  // puck dropping: should be ignored
        c.click(4_000.0, 0.8f)                        // shot 2 release
        c.ping(impactAt(4_000.0, 45.0), 0.4f)          // ... rings the post at 45 mph
        c.click(7_000.0, 0.8f)                        // shot 3: nothing heard after
        c.ping(10_000.0, 0.5f)                        // shot 4: quiet wrist release, only the post heard

        val r = AudioAnalyzer.analyze(c.s, sr, 0.0, geometry)
        assertEquals(r.events.toString(), 4, r.events.size)
        val (a, b, d, e) = r.events

        assertEquals(ShotOutcome.HIT, a.outcome)
        assertEquals(1_000.0, a.releaseMs!!, 2.0)
        assertEquals(60.0, a.mph!!, 1.5)

        assertEquals(ShotOutcome.POST, b.outcome)
        assertEquals(45.0, b.mph!!, 1.5)

        assertEquals(ShotOutcome.NO_IMPACT, d.outcome)
        assertNull(d.mph)

        assertEquals(ShotOutcome.POST, e.outcome)
        assertNull(e.releaseMs)
        assertNull(e.mph)

        assertEquals(2, r.posts)
        assertEquals(3, r.impacts)
        assertEquals(1_200, r.envelope.size)
    }

    @Test fun tapsDuringARingingPostAreNotPosts() {
        val c = Clip(4, sr)
        c.ping(1_000.0, 0.5f)    // crossbar rings for about half a second
        c.click(1_150.0, 0.25f)  // stickhandling the next puck while it rings
        c.click(1_370.0, 0.25f)
        val rings = AudioAnalyzer.detectOnsets(c.s, sr, 0.0).filter { it.isRing }
        assertEquals(rings.toString(), 1, rings.size)
        assertEquals(1_000.0, rings.single().timeMs, 2.0)
    }

    @Test fun startOffsetShiftsTimes() {
        val c = Clip(3, sr)
        c.click(1_000.0, 0.8f)
        val r = AudioAnalyzer.analyze(c.s, sr, 250.0, geometry)
        assertEquals(1_250.0, r.events.single().releaseMs!!, 2.0)
    }

    @Test fun quietSoundsAreIgnored() {
        val c = Clip(4, sr)
        c.click(1_000.0, 0.8f)
        c.click(2_500.0, 0.02f) // stickhandling tap, ~32 dB quieter
        val onsets = AudioAnalyzer.detectOnsets(c.s, sr, 0.0)
        assertEquals(1, onsets.size)
        assertTrue(!onsets.single().isRing)
    }

    @Test fun silenceHasNoShots() {
        val r = AudioAnalyzer.analyze(Clip(3, sr).s, sr, 0.0, geometry)
        assertTrue(r.events.isEmpty())
    }

    @Test fun pairingUsesSpeedWindowAndSoundDelay() {
        fun on(t: Double, ring: Boolean = false) = Onset(t, -6.0, if (ring) 200.0 else 0.0, 0.0, ring)
        // 20 ft at 100 mph is 136 ms of flight; a sound 20 ms after release is mat noise of the same release.
        val flight = geometry.distanceM / (100 / AudioAnalyzer.MPS_TO_MPH) * 1000
        val events = AudioAnalyzer.pairShots(listOf(on(0.0), on(20.0), on(flight + soundExtraMs)), geometry)
        assertEquals(1, events.size)
        assertEquals(100.0, events.single().mph!!, 0.01)
        // Too slow (impact 3 s later) means two separate sounds, not one shot.
        assertEquals(2, AudioAnalyzer.pairShots(listOf(on(0.0), on(3_000.0)), geometry).size)
    }

    @Test fun fftMatchesKnownTone() {
        val n = 64
        val re = DoubleArray(n) { sin(2 * PI * 5 * it / n) }
        val im = DoubleArray(n)
        AudioAnalyzer.fft(re, im)
        val mags = (0 until n / 2).map { kotlin.math.hypot(re[it], im[it]) }
        assertEquals(5, mags.indices.maxByOrNull { mags[it] })
        assertEquals(n / 2.0, mags[5], 1e-6)
    }

    @Test fun netHomographyRoundTrips() {
        // A net seen at an angle: the far post looks shorter.
        val corners = NetCorners(Pt(0.30, 0.30), Pt(0.72, 0.34), Pt(0.70, 0.60), Pt(0.31, 0.66))
        val net = NetModel(corners)
        assertTrue(net.valid)
        corners.list.zip(listOf(Pt(0.0, 0.0), Pt(72.0, 0.0), Pt(72.0, 48.0), Pt(0.0, 48.0))).forEach { (img, inches) ->
            val got = net.netInches(img)!!
            assertEquals(inches.x, got.x, 1e-6)
            assertEquals(inches.y, got.y, 1e-6)
        }
        val centre = net.imagePoint(Pt(0.5, 0.5))!!
        val back = net.netInches(centre)!!
        assertEquals(36.0, back.x, 1e-6)
        assertEquals(24.0, back.y, 1e-6)
        assertEquals(4, net.gridLines().size)
    }

    @Test fun degenerateCornersAreRejected() {
        val p = Pt(0.5, 0.5)
        assertTrue(!NetModel(NetCorners(p, p, p, p)).valid)
    }

    @Test fun cornersEncodeAndDecode() {
        val c = NetCorners(Pt(0.1, 0.2), Pt(0.3, 0.4), Pt(0.5, 0.6), Pt(0.7, 0.8))
        assertEquals(c, NetCorners.decode(c.encode()))
        assertNull(NetCorners.decode("1,2,3"))
        assertNull(NetCorners.decode(null))
        assertNotNull(NetCorners.decode(NetCorners.DEFAULT.encode()))
        assertTrue(abs(NetCorners.DEFAULT.tl.x - 0.3) < 1e-9)
    }
}
