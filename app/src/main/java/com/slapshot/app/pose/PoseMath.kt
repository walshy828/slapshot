package com.slapshot.app.pose

import com.slapshot.app.ai.ClipWindow
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.ShotType
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One landmark. Image landmarks are 0-1 of the frame; world landmarks are metres around the hips (y points down). */
data class P3(val x: Float, val y: Float, val z: Float = 0f, val visibility: Float = 1f)

/** Pose for one video frame: 33 MediaPipe landmarks in image and world space. */
data class PoseFrame(val tMs: Long, val image: List<P3>, val world: List<P3>)

/** MediaPipe Pose landmark indices used here. */
object Lm {
    const val NOSE = 0
    const val L_SHOULDER = 11
    const val R_SHOULDER = 12
    const val L_ELBOW = 13
    const val R_ELBOW = 14
    const val L_WRIST = 15
    const val R_WRIST = 16
    const val L_HIP = 23
    const val R_HIP = 24
    const val L_KNEE = 25
    const val R_KNEE = 26
    const val L_ANKLE = 27
    const val R_ANKLE = 28
    const val L_FOOT = 31
    const val R_FOOT = 32

    /** Bones drawn in the skeleton overlay. */
    val BONES = listOf(
        L_SHOULDER to R_SHOULDER, L_SHOULDER to L_ELBOW, L_ELBOW to L_WRIST, R_SHOULDER to R_ELBOW, R_ELBOW to R_WRIST,
        L_SHOULDER to L_HIP, R_SHOULDER to R_HIP, L_HIP to R_HIP,
        L_HIP to L_KNEE, L_KNEE to L_ANKLE, L_ANKLE to L_FOOT, R_HIP to R_KNEE, R_KNEE to R_ANKLE, R_ANKLE to R_FOOT,
    )
}

/**
 * Which side does what for this shooter. A left shot carries the stick on the left, so the left hand is the
 * bottom hand and the right leg is the front (target-side) leg.
 */
data class Sides(val frontHip: Int, val frontKnee: Int, val frontAnkle: Int, val backHip: Int, val backKnee: Int, val backAnkle: Int, val bottomWrist: Int) {
    companion object {
        fun of(shoots: Handedness) = if (shoots == Handedness.LEFT) {
            Sides(Lm.R_HIP, Lm.R_KNEE, Lm.R_ANKLE, Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE, Lm.L_WRIST)
        } else {
            Sides(Lm.L_HIP, Lm.L_KNEE, Lm.L_ANKLE, Lm.R_HIP, Lm.R_KNEE, Lm.R_ANKLE, Lm.R_WRIST)
        }
    }
}

object PoseMath {
    private fun sub(a: P3, b: P3) = floatArrayOf(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun len(v: FloatArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
    fun dist(a: P3, b: P3) = len(sub(a, b))
    fun mid(a: P3, b: P3) = P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2, min(a.visibility, b.visibility))

    /** Angle at [b] formed by a-b-c, in degrees (180 = straight). */
    fun angle(a: P3, b: P3, c: P3): Double {
        val u = sub(a, b)
        val v = sub(c, b)
        val d = len(u) * len(v)
        if (d == 0f) return Double.NaN
        val cos = ((u[0] * v[0] + u[1] * v[1] + u[2] * v[2]) / d).toDouble().coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cos))
    }

    /** Knee bend in degrees: 0 = straight leg, larger = deeper bend. */
    fun kneeFlex(w: List<P3>, hip: Int, knee: Int, ankle: Int) = 180.0 - angle(w[hip], w[knee], w[ankle])

    /** Forward lean of the trunk (hip centre to shoulder centre) away from vertical, in degrees. */
    fun trunkLean(w: List<P3>): Double {
        val hips = mid(w[Lm.L_HIP], w[Lm.R_HIP])
        val sh = mid(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
        return angle(P3(hips.x, hips.y - 1f, hips.z), hips, sh)
    }

    /** Ankle-to-ankle distance as a multiple of shoulder width. */
    fun stanceRatio(w: List<P3>): Double {
        val shoulders = dist(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
        return if (shoulders == 0f) Double.NaN else (dist(w[Lm.L_ANKLE], w[Lm.R_ANKLE]) / shoulders).toDouble()
    }

    /** Where the hips sit between the feet: 0 = over the back foot, 1 = over the front foot. */
    fun weightPosition(w: List<P3>, s: Sides): Double {
        val back = w[s.backAnkle]
        val axis = sub(w[s.frontAnkle], back)
        val l2 = axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2]
        if (l2 == 0f) return Double.NaN
        val h = sub(mid(w[Lm.L_HIP], w[Lm.R_HIP]), back)
        return ((h[0] * axis[0] + h[1] * axis[1] + h[2] * axis[2]) / l2).toDouble()
    }

    /** Heading of the shoulder line in the ground plane, in degrees. Relies on estimated depth, so approximate. */
    fun shoulderYaw(w: List<P3>): Double {
        val l = w[Lm.L_SHOULDER]
        val r = w[Lm.R_SHOULDER]
        return Math.toDegrees(atan2((r.z - l.z).toDouble(), (r.x - l.x).toDouble()))
    }

    /** Smallest absolute difference between two headings. */
    fun yawDelta(a: Double, b: Double): Double {
        var d = (a - b) % 360.0
        if (d > 180) d -= 360.0
        if (d < -180) d += 360.0
        return abs(d)
    }

    /** Bottom hand above (+) or below (−) the shoulder centre, in torso lengths. World y points down. */
    fun followThroughHeight(w: List<P3>, s: Sides): Double {
        val sh = mid(w[Lm.L_SHOULDER], w[Lm.R_SHOULDER])
        val torso = dist(sh, mid(w[Lm.L_HIP], w[Lm.R_HIP]))
        return if (torso == 0f) Double.NaN else ((sh.y - w[s.bottomWrist].y) / torso).toDouble()
    }

    fun median(values: List<Double>): Double? {
        val v = values.filter { it.isFinite() }.sorted()
        if (v.isEmpty()) return null
        return if (v.size % 2 == 1) v[v.size / 2] else (v[v.size / 2 - 1] + v[v.size / 2]) / 2
    }
}

/** A body-angle metric shown in the report and sent to the AI. */
data class PoseMetric(val key: String, val label: String, val unit: String, val explain: String)

enum class RangeStatus { LOW, IN_RANGE, HIGH }

/**
 * Starting target ranges. These are coaching rules of thumb, not published standards: the player's own best
 * shots are the better reference over time.
 */
object PoseTargets {
    val metrics = listOf(
        PoseMetric("back_knee_load", "Back knee bend (load)", "°", "How much the back knee bends while loading onto the back leg."),
        PoseMetric("front_knee_release", "Front knee bend (release)", "°", "How much the front knee bends as the puck leaves the stick."),
        PoseMetric("trunk_lean", "Forward lean (release)", "°", "Chest-over-knees lean of the upper body from vertical."),
        PoseMetric("stance_width", "Stance width", "× shoulders", "Distance between the ankles compared with shoulder width."),
        PoseMetric("weight_shift", "Weight transfer", "of stance", "How far the hips travel from back foot toward front foot through the shot."),
        PoseMetric("shoulder_turn", "Shoulder turn (approx.)", "°", "How far the shoulders rotate from load to finish. Uses estimated depth, so treat it as rough."),
        PoseMetric("release_time", "Release time", "s", "Time from the deepest load on the back leg to the puck leaving the stick. Quicker gives the goalie less time to set."),
        PoseMetric("finish_balance", "Finish balance (sway)", "× torso", "How far the hips keep drifting after the finish. A held, balanced finish barely moves."),
        PoseMetric("follow_through_height", "Follow-through height", "× torso", "Bottom hand at the finish, above (+) or below (−) the shoulders. Sets the height of the shot."),
    )

    /** Metrics where less is always better: the range's low end is the ideal and only HIGH counts as a miss. */
    val oneSided = setOf("release_time", "finish_balance")

    fun metric(key: String) = metrics.firstOrNull { it.key == key }

    fun range(key: String, type: ShotType): ClosedFloatingPointRange<Double>? = when (key) {
        "release_time" -> 0.0..when (type) {
            ShotType.WRIST -> 0.6
            ShotType.SNAP -> 0.35
            ShotType.SLAP -> 0.8
        }
        "finish_balance" -> 0.0..0.3
        "follow_through_height" -> -1.0..when (type) {
            ShotType.WRIST -> 0.6
            ShotType.SNAP -> 0.4
            ShotType.SLAP -> 0.8
        }
        "back_knee_load" -> if (type == ShotType.SNAP) 25.0..60.0 else 35.0..70.0
        "front_knee_release" -> if (type == ShotType.SNAP) 35.0..70.0 else 40.0..75.0
        "trunk_lean" -> if (type == ShotType.SLAP) 25.0..50.0 else 20.0..45.0
        "stance_width" -> 1.2..2.2
        "weight_shift" -> when (type) {
            ShotType.WRIST -> 0.35..1.2
            ShotType.SNAP -> 0.2..1.0
            ShotType.SLAP -> 0.4..1.3
        }
        "shoulder_turn" -> if (type == ShotType.SNAP) 20.0..80.0 else 30.0..100.0
        else -> null
    }

    fun status(key: String, type: ShotType, value: Double): RangeStatus? {
        val r = range(key, type) ?: return null
        return when {
            value > r.endInclusive -> RangeStatus.HIGH
            value < r.start && key !in oneSided -> RangeStatus.LOW
            else -> RangeStatus.IN_RANGE
        }
    }

    fun format(key: String, value: Double): String = when (key) {
        "stance_width" -> "%.1f×".format(value)
        "weight_shift" -> "${(value * 100).roundToInt()}%"
        "release_time" -> "%.2f s".format(value)
        "finish_balance" -> "%.2f×".format(value)
        "follow_through_height" -> "%+.1f×".format(value)
        else -> "${value.roundToInt()}°"
    }

    fun formatRange(key: String, type: ShotType): String {
        val r = range(key, type) ?: return ""
        return if (key in oneSided) "≤${format(key, r.endInclusive)}" else "${format(key, r.start)}–${format(key, r.endInclusive)}"
    }
}

@Serializable
data class ShotPose(val releaseMs: Long, val loadMs: Long, val finishMs: Long, val metrics: Map<String, Double>)

/** Per-session result of pose tracking, stored as JSON on the session. */
@Serializable
data class PoseSummary(
    val framesAnalyzed: Int,
    val framesWithPlayer: Int,
    val shots: List<ShotPose>,
    /** Median of each metric across detected shots. */
    val metrics: Map<String, Double>,
)

object PoseAnalyzer {
    private const val MIN_VISIBILITY = 0.5f
    private const val MIN_PEAK_GAP_MS = 1_500L
    private const val LOAD_WINDOW_MS = 1_000L
    private const val FINISH_WINDOW_MS = 600L

    /** How long after the finish the hips are watched for drift. */
    private const val HOLD_WINDOW_MS = 400L

    /** Torso lengths per second below which hand movement is not treated as a shot. */
    private const val MIN_RELEASE_SPEED = 3.0

    private fun usable(f: PoseFrame, s: Sides): Boolean {
        val keys = listOf(Lm.L_SHOULDER, Lm.R_SHOULDER, Lm.L_HIP, Lm.R_HIP, s.frontKnee, s.backKnee, s.frontAnkle, s.backAnkle, s.bottomWrist)
        return f.image.size >= 33 && f.world.size >= 33 && keys.all { f.image[it].visibility >= MIN_VISIBILITY }
    }

    /** Bottom-hand speed for each frame, in torso lengths per second, lightly smoothed. Unusable frames get 0. */
    fun handSpeeds(frames: List<PoseFrame>, s: Sides, aspect: Float): DoubleArray {
        val raw = DoubleArray(frames.size)
        for (i in 1 until frames.size) {
            val a = frames[i - 1]
            val b = frames[i]
            if (!usable(a, s) || !usable(b, s)) continue
            val dt = (b.tMs - a.tMs) / 1000.0
            if (dt <= 0) continue
            // Image x and y are scaled separately; multiply x by width/height so distances are in one unit.
            fun px(p: P3) = P3(p.x * aspect, p.y)
            val torso = PoseMath.dist(
                px(PoseMath.mid(b.image[Lm.L_SHOULDER], b.image[Lm.R_SHOULDER])),
                px(PoseMath.mid(b.image[Lm.L_HIP], b.image[Lm.R_HIP])),
            )
            if (torso <= 0f) continue
            raw[i] = PoseMath.dist(px(a.image[s.bottomWrist]), px(b.image[s.bottomWrist])) / torso / dt
        }
        // 1-2-1 smoothing keeps the peak on the fastest frame instead of flattening it across neighbours.
        return DoubleArray(raw.size) { i ->
            var sum = raw[i] * 2
            var weight = 2.0
            if (i > 0) { sum += raw[i - 1]; weight += 1 }
            if (i < raw.size - 1) { sum += raw[i + 1]; weight += 1 }
            sum / weight
        }
    }

    /** Frame indices of likely releases: the fastest bottom-hand moments, at least 1.5 s apart. */
    fun findReleases(frames: List<PoseFrame>, speeds: DoubleArray): List<Int> {
        val top = speeds.maxOrNull() ?: return emptyList()
        val threshold = max(MIN_RELEASE_SPEED, top * 0.45)
        val candidates = speeds.indices.filter { i ->
            speeds[i] >= threshold &&
                (i == 0 || speeds[i] >= speeds[i - 1]) &&
                (i == speeds.size - 1 || speeds[i] >= speeds[i + 1])
        }.sortedByDescending { speeds[it] }
        val picked = mutableListOf<Int>()
        for (c in candidates) {
            if (picked.none { abs(frames[it].tMs - frames[c].tMs) < MIN_PEAK_GAP_MS }) picked += c
        }
        return picked.sortedBy { frames[it].tMs }
    }

    fun analyze(frames: List<PoseFrame>, shoots: Handedness, aspect: Float): PoseSummary {
        val s = Sides.of(shoots)
        val withPlayer = frames.count { usable(it, s) }
        val speeds = handSpeeds(frames, s, aspect)
        val shots = findReleases(frames, speeds).mapNotNull { shotAt(frames, it, s, aspect) }
        val keys = shots.flatMap { it.metrics.keys }.toSet()
        val medians = keys.mapNotNull { k -> PoseMath.median(shots.mapNotNull { it.metrics[k] })?.let { k to it } }.toMap()
        return PoseSummary(frames.size, withPlayer, shots, medians)
    }

    /**
     * Furthest the hip centre drifts in the image during the [HOLD_WINDOW_MS] after the finish, in torso lengths.
     * World landmarks are centred on the hips, so this has to use image positions. NaN when too few frames follow.
     */
    fun finishSway(frames: List<PoseFrame>, finish: Int, s: Sides, aspect: Float): Double {
        fun px(p: P3) = P3(p.x * aspect, p.y)
        val f0 = frames[finish]
        val start = px(PoseMath.mid(f0.image[Lm.L_HIP], f0.image[Lm.R_HIP]))
        val torso = PoseMath.dist(px(PoseMath.mid(f0.image[Lm.L_SHOULDER], f0.image[Lm.R_SHOULDER])), start)
        val later = frames.filter { it.tMs > f0.tMs && it.tMs <= f0.tMs + HOLD_WINDOW_MS && usable(it, s) }
        if (torso <= 0f || later.size < 2) return Double.NaN
        return later.maxOf { PoseMath.dist(px(PoseMath.mid(it.image[Lm.L_HIP], it.image[Lm.R_HIP])), start).toDouble() } / torso
    }

    private fun shotAt(frames: List<PoseFrame>, release: Int, s: Sides, aspect: Float): ShotPose? {
        val r = frames[release]
        if (!usable(r, s)) return null
        fun window(from: Long, to: Long) = frames.indices.filter { frames[it].tMs in from..to && usable(frames[it], s) }
        fun wp(i: Int) = PoseMath.weightPosition(frames[i].world, s)

        val before = window(r.tMs - LOAD_WINDOW_MS, r.tMs)
        val after = window(r.tMs, r.tMs + FINISH_WINDOW_MS)
        val load = before.filter { wp(it).isFinite() }.minByOrNull { wp(it) } ?: before.firstOrNull() ?: release
        val finish = after.filter { wp(it).isFinite() }.maxByOrNull { wp(it) } ?: after.lastOrNull() ?: release

        val lw = frames[load].world
        val rw = r.world
        val fw = frames[finish].world
        val m = mapOf(
            "back_knee_load" to PoseMath.kneeFlex(lw, s.backHip, s.backKnee, s.backAnkle),
            "front_knee_release" to PoseMath.kneeFlex(rw, s.frontHip, s.frontKnee, s.frontAnkle),
            "trunk_lean" to PoseMath.trunkLean(rw),
            "stance_width" to PoseMath.stanceRatio(rw),
            "weight_shift" to wp(finish) - wp(load),
            "shoulder_turn" to PoseMath.yawDelta(PoseMath.shoulderYaw(fw), PoseMath.shoulderYaw(lw)),
            // No load frame before the release leaves nothing to time.
            "release_time" to if (load != release) (r.tMs - frames[load].tMs) / 1000.0 else Double.NaN,
            "finish_balance" to finishSway(frames, finish, s, aspect),
            "follow_through_height" to PoseMath.followThroughHeight(fw, s),
        ).filterValues { it.isFinite() }
        return ShotPose(r.tMs, frames[load].tMs, frames[finish].tMs, m)
    }

    /**
     * Time ranges around each detected shot (1.2 s before release to 0.8 s after), merged where they overlap and
     * clamped to the recording. Empty when no shots were found, meaning "send the whole clip".
     */
    fun shotWindows(summary: PoseSummary, durationMs: Long): List<ClipWindow> {
        val merged = mutableListOf<ClipWindow>()
        for (shot in summary.shots.sortedBy { it.releaseMs }) {
            val w = ClipWindow(max(0L, shot.releaseMs - 1_200), min(durationMs, shot.releaseMs + 800))
            val last = merged.lastOrNull()
            if (last != null && w.startMs <= last.endMs) merged[merged.size - 1] = ClipWindow(last.startMs, max(last.endMs, w.endMs))
            else if (w.endMs > w.startMs) merged += w
        }
        return merged
    }

    /** Text block added to the AI prompt so its scores lean on measured angles. */
    fun promptContext(summary: PoseSummary, type: ShotType): String? {
        if (summary.shots.isEmpty() || summary.metrics.isEmpty()) return null
        val lines = PoseTargets.metrics.mapNotNull { m ->
            val v = summary.metrics[m.key] ?: return@mapNotNull null
            "- ${m.label}: ${PoseTargets.format(m.key, v)} (typical ${PoseTargets.formatRange(m.key, type)}). ${m.explain}"
        } + listOfNotNull(
            LocalScorer.consistency(summary, type)?.let {
                "- Shot-to-shot consistency: ${"%.1f".format(it)}/10 (how alike the body measurements are from rep to rep; elite shooters repeat closely)."
            },
        )
        return "On-device pose tracking found ${summary.shots.size} shot(s). Median measurements across those shots:\n" +
            lines.joinToString("\n")
    }
}
