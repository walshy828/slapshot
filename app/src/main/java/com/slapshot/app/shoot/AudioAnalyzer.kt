package com.slapshot.app.shoot

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A sudden sound: a stick strike, the puck hitting the net/backstop, or a post. Times are on the video timeline. */
@Serializable
data class Onset(
    val timeMs: Double,
    val peakDb: Double,
    /** How long a steady tone keeps ringing after the hit; posts ring, net and mat hits don't. */
    val ringMs: Double,
    val toneHz: Double,
    val isRing: Boolean,
    /** Part of a steady run of similar taps: stickhandling, which is loud on tiles and hard floors. */
    val isHandling: Boolean = false,
)

@Serializable
enum class ShotOutcome { POST, HIT, NO_IMPACT }

@Serializable
data class ShotEvent(
    val index: Int,
    /** Release sound on the video timeline, or null when only the impact was heard. */
    val releaseMs: Double?,
    val impactMs: Double?,
    val outcome: ShotOutcome,
    val flightMs: Double? = null,
    val mph: Double? = null,
)

/** What a clip's audio says, plus session-level notes; saved as JSON on the session. */
@Serializable
data class ShootingResult(
    val events: List<ShotEvent>,
    val onsets: List<Onset>,
    /** Loudness every 10 ms, 0-100, for the timeline view. */
    val envelope: List<Int>,
    /** Things the player should know about this session, e.g. why puck tracking didn't run. */
    val notes: List<String> = emptyList(),
    /** Camera to goal line, measured from the net's known size when the puck was tracked. */
    val cameraToNetFt: Double? = null,
    /** The net this session was shot at, for drawing it; sessions from before this was saved used regulation. */
    val netWidthIn: Double = 72.0,
    val netHeightIn: Double = 48.0,
) {
    val posts get() = events.count { it.outcome == ShotOutcome.POST }
    val impacts get() = events.count { it.impactMs != null }
    val speeds get() = events.mapNotNull { it.mph }
}

/** Geometry for timing: shooter-to-net distance and how far the phone sits behind the shooter. */
data class ShotGeometry(val distanceM: Double, val cameraBehindM: Double) {
    companion object {
        const val FT_TO_M = 0.3048
        fun feet(distanceFt: Double, cameraBehindFt: Double) = ShotGeometry(distanceFt * FT_TO_M, cameraBehindFt * FT_TO_M)
    }
}

data class AudioTuning(
    /** Ignore sounds this many dB quieter than the loudest one (stickhandling, footsteps). */
    val minRelativeDb: Double = -24.0,
    /** A tone has to stand this far above the rest of the 1-8 kHz band to count as ringing. */
    val toneRatio: Double = 6.0,
    /** Ringing longer than this is called a post. */
    val postRingMs: Double = 60.0,
    val minMph: Double = 10.0,
    val maxMph: Double = 120.0,
    /** After an impact, ignore the puck dropping or rattling for this long. */
    val settleMs: Double = 700.0,
    /**
     * Stickhandling: at least this many taps in a row, each gap within [handlingGapMs] and within [handlingGapRatio]
     * of the others, all within [handlingSpreadDb] of each other. A shot breaks the run by being louder or off the beat.
     */
    val handlingMinTaps: Int = 4,
    val handlingGapMs: ClosedFloatingPointRange<Double> = 80.0..500.0,
    val handlingGapRatio: Double = 1.6,
    val handlingSpreadDb: Double = 6.0,
    /**
     * A sound this much louder than the "release" before it, and not ringing, is the real release: the quieter sound
     * was a stray tap. Pucks into a net or tarp are softer than the stick striking the floor.
     */
    val louderReleaseDb: Double = 9.0,
)

object AudioAnalyzer {
    const val SPEED_OF_SOUND = 343.0
    const val MPS_TO_MPH = 2.236936
    private const val FRAME = 1024
    private const val HOP = 256
    private const val MIN_GAP_MS = 50.0

    fun analyze(
        samples: FloatArray,
        sampleRate: Int,
        startOffsetMs: Double,
        geometry: ShotGeometry,
        tuning: AudioTuning = AudioTuning(),
    ): ShootingResult {
        val onsets = markHandling(detectOnsets(samples, sampleRate, startOffsetMs, tuning), tuning)
        return ShootingResult(pairShots(onsets, geometry, tuning), onsets, envelope(samples, sampleRate, startOffsetMs))
    }

    /** Finds sudden sounds with spectral flux, then measures each one's loudness and ringing. */
    fun detectOnsets(samples: FloatArray, sampleRate: Int, startOffsetMs: Double, tuning: AudioTuning = AudioTuning()): List<Onset> {
        if (samples.size < FRAME * 2) return emptyList()
        val frames = (samples.size - FRAME) / HOP + 1
        val hopMs = HOP * 1000.0 / sampleRate
        val window = FloatArray(FRAME) { (0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
        val flux = DoubleArray(frames)
        var prev = DoubleArray(FRAME / 2)
        for (f in 0 until frames) {
            val mag = spectrum(samples, f * HOP, window)
            var sum = 0.0
            for (k in mag.indices) {
                val d = ln(1 + mag[k]) - ln(1 + prev[k])
                if (d > 0) sum += d
            }
            flux[f] = sum
            prev = mag
        }
        val maxFlux = flux.maxOrNull() ?: return emptyList()
        if (maxFlux <= 0) return emptyList()

        // Peak picking against a local median so steady background noise doesn't trigger.
        val w = max(1, (250 / hopMs).roundToInt())
        val peaks = mutableListOf<Int>()
        for (f in 1 until frames - 1) {
            if (flux[f] < 0.05 * maxFlux) continue
            if ((max(0, f - 2)..min(frames - 1, f + 2)).any { flux[it] > flux[f] }) continue
            val local = flux.copyOfRange(max(0, f - w), min(frames, f + w + 1)).sorted()
            if (flux[f] < local[local.size / 2] * 3 + 0.02 * maxFlux) continue
            val last = peaks.lastOrNull()
            if (last != null && (f - last) * hopMs < MIN_GAP_MS) {
                if (flux[f] > flux[last]) peaks[peaks.size - 1] = f
            } else {
                peaks += f
            }
        }

        val raw = peaks.map { f -> measure(samples, sampleRate, startOffsetMs, f * HOP, window, tuning) }
        val loudest = raw.maxOfOrNull { it.peakDb } ?: return emptyList()
        return raw.filter { it.peakDb >= loudest + tuning.minRelativeDb }
    }

    private fun measure(samples: FloatArray, sr: Int, offsetMs: Double, frameStart: Int, window: FloatArray, t: AudioTuning): Onset {
        // Find the peak just after the flux jump, then the first sample that gets near it: the true start of the hit.
        val searchEnd = min(samples.size, frameStart + FRAME + sr * 30 / 1000)
        var peak = 0f
        for (i in frameStart until searchEnd) peak = max(peak, abs(samples[i]))
        var start = frameStart
        for (i in max(0, frameStart - HOP) until searchEnd) {
            if (abs(samples[i]) >= 0.25f * peak) { start = i; break }
        }

        // Ringing: from 20 ms after the hit, count consecutive frames with one steady, dominant tone.
        val hopMs = HOP * 1000.0 / sr
        val binHz = sr.toDouble() / FRAME
        val lo = (1000 / binHz).toInt()
        val hi = min(FRAME / 2 - 1, (8000 / binHz).toInt())
        var ringFrames = 0
        var toneBin = -1
        var pos = start + sr * 20 / 1000
        val stop = min(samples.size - FRAME, start + sr * 600 / 1000)
        while (pos <= stop) {
            val mag = spectrum(samples, pos, window)
            var dom = lo
            var sum = 0.0
            for (k in lo..hi) {
                sum += mag[k]
                if (mag[k] > mag[dom]) dom = k
            }
            val mean = sum / (hi - lo + 1)
            val tonal = mean > 0 && mag[dom] / mean >= t.toneRatio && (toneBin < 0 || abs(dom - toneBin) <= 3)
            if (!tonal) break
            if (toneBin < 0) toneBin = dom
            ringFrames++
            pos += HOP
        }
        var ringMs = ringFrames * hopMs
        if (toneBin >= 0 && start - FRAME - HOP >= 0) {
            // The same tone already sounding just before: an earlier post still ringing, not this sound.
            val before = spectrum(samples, start - FRAME - HOP, window)
            var dom = lo
            var sum = 0.0
            for (k in lo..hi) {
                sum += before[k]
                if (before[k] > before[dom]) dom = k
            }
            val mean = sum / (hi - lo + 1)
            if (mean > 0 && before[dom] / mean >= t.toneRatio && abs(dom - toneBin) <= 3) {
                ringMs = 0.0
                toneBin = -1
            }
        }
        return Onset(
            timeMs = offsetMs + start * 1000.0 / sr,
            peakDb = if (peak > 0) 20 * log10(peak.toDouble()) else -120.0,
            ringMs = ringMs,
            toneHz = if (toneBin >= 0) toneBin * binHz else 0.0,
            isRing = ringMs >= t.postRingMs,
        )
    }

    /**
     * Flags runs of evenly spaced, equally loud taps as stickhandling so they aren't taken for shots. Each run follows
     * its own beat, so sounds off the beat in between (a previous shot hitting the net while the next puck is being
     * handled) neither join it nor break it.
     */
    fun markHandling(onsets: List<Onset>, t: AudioTuning = AudioTuning()): List<Onset> {
        val sorted = onsets.sortedBy { it.timeMs }
        val flag = BooleanArray(sorted.size)
        val tol = t.handlingGapRatio - 1.0 // how far off the beat a tap may land, as a fraction of the beat
        for (i in sorted.indices) {
            val a = sorted[i]
            if (a.isRing) continue
            for (j in i + 1 until sorted.size) {
                val b = sorted[j]
                var beat = b.timeMs - a.timeMs
                if (beat > t.handlingGapMs.endInclusive) break
                if (b.isRing || beat < t.handlingGapMs.start || abs(b.peakDb - a.peakDb) > t.handlingSpreadDb) continue
                val chain = mutableListOf(i, j)
                while (true) {
                    val last = sorted[chain.last()]
                    val lo = chain.minOf { sorted[it].peakDb }
                    val hi = chain.maxOf { sorted[it].peakDb }
                    val target = last.timeMs + beat
                    val next = sorted.indices.filter { k ->
                        val o = sorted[k]
                        !o.isRing && o.timeMs > last.timeMs && abs(o.timeMs - target) <= tol * beat &&
                            max(hi, o.peakDb) - min(lo, o.peakDb) <= t.handlingSpreadDb
                    }.minByOrNull { abs(sorted[it].timeMs - target) } ?: break
                    beat = 0.5 * beat + 0.5 * (sorted[next].timeMs - last.timeMs)
                    chain += next
                }
                if (chain.size >= t.handlingMinTaps) chain.forEach { flag[it] = true }
            }
        }
        return sorted.mapIndexed { i, o -> if (flag[i]) o.copy(isHandling = true) else o }
    }

    /**
     * Groups sounds into shots. Stickhandling taps are left out. A release is followed by an impact after a delay that fits a puck between
     * [AudioTuning.minMph] and [AudioTuning.maxMph] over the shooting distance. The impact sound travels the shooting
     * distance further back to the phone than the release sound, so that time is taken off the flight.
     */
    fun pairShots(onsets: List<Onset>, g: ShotGeometry, t: AudioTuning = AudioTuning()): List<ShotEvent> {
        val soundExtraMs = g.distanceM / SPEED_OF_SOUND * 1000
        val minGap = g.distanceM / (t.maxMph / MPS_TO_MPH) * 1000 + soundExtraMs
        val maxGap = g.distanceM / (t.minMph / MPS_TO_MPH) * 1000 + soundExtraMs
        val sorted = onsets.filter { !it.isHandling }.sortedBy { it.timeMs }
        val events = mutableListOf<ShotEvent>()
        var i = 0
        fun add(release: Double?, impact: Onset?) {
            val flight = if (release != null && impact != null) impact.timeMs - release - soundExtraMs else null
            events += ShotEvent(
                index = events.size + 1,
                releaseMs = release,
                impactMs = impact?.timeMs,
                outcome = when {
                    impact == null -> ShotOutcome.NO_IMPACT
                    impact.isRing -> ShotOutcome.POST
                    else -> ShotOutcome.HIT
                },
                flightMs = flight,
                mph = flight?.takeIf { it > 0 }?.let { g.distanceM / (it / 1000) * MPS_TO_MPH },
            )
        }
        while (i < sorted.size) {
            val first = sorted[i]
            if (first.isRing) {
                // A ringing post can't be a release: the release itself wasn't heard.
                add(null, first)
                i = skipUntil(sorted, i + 1, first.timeMs + t.settleMs)
                continue
            }
            var j = i + 1
            while (j < sorted.size && sorted[j].timeMs - first.timeMs < minGap) j++ // stick/mat noise of the same release
            val impact = sorted.getOrNull(j)?.takeIf { it.timeMs - first.timeMs <= maxGap }
            if (impact != null && !impact.isRing && impact.peakDb - first.peakDb >= t.louderReleaseDb) {
                i = j // the louder sound is the release; start the shot there
                continue
            }
            add(first.timeMs, impact)
            i = if (impact != null) skipUntil(sorted, j + 1, impact.timeMs + t.settleMs) else j
        }
        return events
    }

    private fun skipUntil(sorted: List<Onset>, from: Int, untilMs: Double): Int {
        var k = from
        while (k < sorted.size && sorted[k].timeMs < untilMs) k++
        return k
    }

    /** RMS loudness per 10 ms, scaled 0-100 over a 60 dB range below the loudest block. */
    fun envelope(samples: FloatArray, sampleRate: Int, startOffsetMs: Double): List<Int> {
        val block = max(1, sampleRate / 100)
        val lead = (startOffsetMs / 10).roundToInt().coerceAtLeast(0)
        val db = (0 until samples.size / block).map { b ->
            var s = 0.0
            for (i in b * block until (b + 1) * block) s += samples[i] * samples[i]
            val rms = sqrt(s / block)
            if (rms > 0) 20 * log10(rms) else -120.0
        }
        val top = db.maxOrNull() ?: return emptyList()
        return List(lead) { 0 } + db.map { (((it - top + 60) / 60) * 100).roundToInt().coerceIn(0, 100) }
    }

    /** Magnitude spectrum of one windowed frame (FRAME/2 bins). */
    private fun spectrum(samples: FloatArray, start: Int, window: FloatArray): DoubleArray {
        val re = DoubleArray(FRAME)
        val im = DoubleArray(FRAME)
        for (i in 0 until FRAME) {
            val idx = start + i
            re[i] = if (idx < samples.size) samples[idx] * window[i].toDouble() else 0.0
        }
        fft(re, im)
        return DoubleArray(FRAME / 2) { sqrt(re[it] * re[it] + im[it] * im[it]) }
    }

    /** In-place iterative radix-2 FFT; size must be a power of two. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
