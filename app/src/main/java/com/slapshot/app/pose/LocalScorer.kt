package com.slapshot.app.pose

import com.slapshot.app.ai.CategoryResult
import com.slapshot.app.ai.RecommendationResult
import com.slapshot.app.ai.Rubric
import com.slapshot.app.ai.ShotAnalysis
import com.slapshot.app.ai.ShotResult
import com.slapshot.app.data.ShotType
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Scores technique from measured body angles alone, with no AI. Only the categories pose tracking can see are
 * scored: release on timing and follow-through on hand height. Stick loading and puck position need the stick and
 * puck and are left out.
 */
object LocalScorer {
    const val MODEL_NAME = "on-device pose v2"

    /** Fewer shots than this is too few to judge how alike they are. */
    const val MIN_CONSISTENCY_SHOTS = 3

    /** Rubric category → metrics that feed it. Release is judged on timing alone and follow-through on hand height. */
    val categoryMetrics = mapOf(
        "stance_balance" to listOf("stance_width", "front_knee_release", "trunk_lean", "finish_balance"),
        "weight_transfer" to listOf("weight_shift", "back_knee_load"),
        "rotation" to listOf("shoulder_turn"),
        "release" to listOf("release_time"),
        "follow_through" to listOf("follow_through_height"),
    )

    /**
     * 0-10 for one value: 8-10 inside the target range (10 at the middle), falling by 8 points per range-width
     * outside it, never below 1.
     */
    fun metricScore(value: Double, low: Double, high: Double): Double {
        val width = high - low
        if (width <= 0) return 5.0
        val mid = (low + high) / 2
        return if (value in low..high) {
            10.0 - 2.0 * abs(value - mid) / (width / 2)
        } else {
            val dist = if (value < low) low - value else value - high
            (8.0 - 8.0 * dist / width).coerceAtLeast(1.0)
        }
    }

    /** 0-10 where less is better: 10 at or below [low], 8 at [high], then the same fall-off as [metricScore]. */
    fun oneSidedScore(value: Double, low: Double, high: Double): Double {
        val width = high - low
        if (width <= 0) return 5.0
        return when {
            value <= low -> 10.0
            value <= high -> 10.0 - 2.0 * (value - low) / width
            else -> (8.0 - 8.0 * (value - high) / width).coerceAtLeast(1.0)
        }
    }

    private fun metricScore(key: String, value: Double, type: ShotType): Double? =
        PoseTargets.range(key, type)?.let {
            if (key in PoseTargets.oneSided) oneSidedScore(value, it.start, it.endInclusive) else metricScore(value, it.start, it.endInclusive)
        }

    /** Each rubric category pose can see, scored as the mean of its metrics, with a note citing them. */
    fun categoryScores(metrics: Map<String, Double>, type: ShotType): List<CategoryResult> = categoryMetrics.mapNotNull { (cat, keys) ->
        val parts = keys.mapNotNull { k -> metrics[k]?.let { v -> metricScore(k, v, type)?.let { k to (v to it) } } }
        if (parts.isEmpty()) return@mapNotNull null
        val note = parts.joinToString("; ") { (k, vs) ->
            "${PoseTargets.metric(k)?.label}: ${PoseTargets.format(k, vs.first)} (target ${PoseTargets.formatRange(k, type)})"
        }
        CategoryResult(cat, parts.map { it.second.second }.average(), note)
    }

    /**
     * 0-10 for how alike the shots are: the mean spread (standard deviation) of each metric across shots, as a share
     * of its target range. 10 at a spread of 0.1 range-widths or less, falling to 1 at 0.85. Null with too few shots.
     */
    fun consistency(summary: PoseSummary, type: ShotType): Double? {
        if (summary.shots.size < MIN_CONSISTENCY_SHOTS) return null
        val spreads = PoseTargets.metrics.mapNotNull { m ->
            val r = PoseTargets.range(m.key, type) ?: return@mapNotNull null
            val vals = summary.shots.mapNotNull { it.metrics[m.key] }
            if (r.endInclusive <= r.start || vals.size < MIN_CONSISTENCY_SHOTS) return@mapNotNull null
            val mean = vals.average()
            sqrt(vals.sumOf { (it - mean) * (it - mean) } / (vals.size - 1)) / (r.endInclusive - r.start)
        }
        if (spreads.isEmpty()) return null
        return (10.0 - 12.0 * (spreads.average() - 0.1)).coerceIn(1.0, 10.0)
    }

    fun score(summary: PoseSummary, type: ShotType): ShotAnalysis {
        if (summary.shots.isEmpty() || summary.metrics.isEmpty()) {
            return ShotAnalysis(
                videoUsable = false,
                videoIssue = if (summary.framesWithPlayer == 0) {
                    "The player wasn't found in the video. Film from the side with the whole body in frame."
                } else {
                    "No shots were detected. Film from the side with the whole body and stick in frame, and take clear, separate shots."
                },
            )
        }
        val m = summary.metrics

        val categories = categoryScores(m, type)

        val scored = PoseTargets.metrics.mapNotNull { pm ->
            val v = m[pm.key] ?: return@mapNotNull null
            val st = PoseTargets.status(pm.key, type, v) ?: return@mapNotNull null
            Triple(pm, v, st)
        }
        val strengths = scored.filter { it.third == RangeStatus.IN_RANGE }.take(3)
            .map { "${it.first.label} is in the target range (${PoseTargets.format(it.first.key, it.second)})" }.toMutableList()
        val misses = scored.filter { it.third != RangeStatus.IN_RANGE }
            .sortedBy { metricScore(it.first.key, it.second, type) ?: 10.0 }
        var weaknesses = misses.take(3).map { (pm, v, st) ->
            "${pm.label} is ${if (st == RangeStatus.LOW) "below" else "above"} target: ${PoseTargets.format(pm.key, v)} vs ${PoseTargets.formatRange(pm.key, type)}"
        }

        val recs = misses.take(3).mapIndexed { i, (pm, _, st) ->
            val tip = LocalDrills.tip(pm.key, st)
            RecommendationResult(i + 1, tip.cue, tip.drill, categoryMetrics.entries.firstOrNull { pm.key in it.value }?.key ?: "")
        }.toMutableList()

        val c = consistency(summary, type)
        if (c != null && c >= 7.5 && strengths.size < 3) strengths += "Shots look alike from rep to rep (consistency ${"%.1f".format(c)}/10)"
        if (c != null && c < 5.0) {
            weaknesses = weaknesses.take(2) + "Shots vary a lot from rep to rep (consistency ${"%.1f".format(c)}/10)"
            if (recs.size < 3) {
                recs += RecommendationResult(recs.size + 1, LocalDrills.consistency.cue, LocalDrills.consistency.drill, "stance_balance")
            }
        }
        if (recs.isEmpty()) recs += RecommendationResult(1, LocalDrills.maintain.cue, LocalDrills.maintain.drill, "weight_transfer")

        // Each shot is scored the way the session is: per-category, then the shot type's category weights.
        val shots = summary.shots.mapIndexed { i, s -> ShotResult(i + 1, Rubric.overall(type, categoryScores(s.metrics, type))) }
        val inRange = scored.count { it.third == RangeStatus.IN_RANGE }
        val steady = c?.let { " Consistency across shots: ${"%.1f".format(it)}/10." } ?: ""
        return ShotAnalysis(
            videoUsable = true,
            shotsDetected = summary.shots.size,
            summary = "On-device review of ${summary.shots.size} shot(s): $inRange of ${scored.size} body measurements are in the target range.$steady " +
                "Release is judged on timing and follow-through on hand height; stick loading and puck position aren't scored in this mode, " +
                "so switch to AI review in Settings for those.",
            shots = shots,
            categories = categories,
            strengths = strengths,
            weaknesses = weaknesses,
            recommendations = recs,
        )
    }
}

/** Canned cues and drills for out-of-range measurements. */
object LocalDrills {
    data class Tip(val cue: String, val drill: String)

    val maintain = Tip(
        "Body angles are all in range. Keep the same base and work on getting the shot off faster.",
        "Quick-release reps: 3 sets of 10 shots, each released within one second of receiving the puck.",
    )

    val consistency = Tip(
        "Your body position changes a lot from shot to shot. Use the same setup every rep so the good shots become the usual ones.",
        "Same-spot reps: tape marks for both feet and the puck, then 3 × 10 to one target from the exact same setup.",
    )

    fun tip(key: String, status: RangeStatus): Tip = when (key to (status == RangeStatus.LOW)) {
        "release_time" to true, "release_time" to false -> Tip(
            "The puck takes a long time to leave the stick after you load. Shorten the draw and release as soon as the weight shifts.",
            "Catch-and-release: pass off a wall or rebounder and shoot within a 'one' count of the catch. 3 × 10.",
        )
        "finish_balance" to true, "finish_balance" to false -> Tip(
            "You keep drifting after the shot. Finish balanced over the front foot and hold it.",
            "Shoot-and-freeze: hold the finish on the front leg for 2 s without stepping or swaying. 3 × 10, then single-leg holds 3 × 20 s.",
        )
        "follow_through_height" to true -> Tip(
            "Your hands stop low after the puck leaves. Follow through toward the target so the blade finishes pointing where you aimed.",
            "Point-and-hold: shoot and freeze with the blade pointing at the target for 2 s. 3 × 10, picking a new target each set.",
        )
        "follow_through_height" to false -> Tip(
            "Your hands finish very high, which sends shots over the net. Finish around chest height unless you're aiming high.",
            "Target ladder: 5 pucks each at low glove, low blocker, high blocker, high glove, changing only how high you finish.",
        )
        "back_knee_load" to true -> Tip(
            "Sit lower on the back leg as you draw the puck back, so the legs can drive the shot.",
            "Loaded-leg holds: set up in shooting stance, sink onto the back leg and hold 3 s, then shoot. 3 sets of 8.",
        )
        "back_knee_load" to false -> Tip(
            "You're sinking too deep on the load; stay athletic so you can push off quickly.",
            "Mirror stance checks: 3 sets of 10 slow loads stopping at a comfortable quarter-squat depth.",
        )
        "front_knee_release" to true -> Tip(
            "Bend the front knee as you release so your weight drives through the puck instead of standing up.",
            "Lunge-and-shoot: step into a front-leg lunge on every release. 3 sets of 8 each side.",
        )
        "front_knee_release" to false -> Tip(
            "The front knee is collapsing; keep it bent but stable over the foot.",
            "Single-leg balance holds on the front leg, 3 × 20 s, then 10 shots focusing on a firm front knee.",
        )
        "trunk_lean" to true -> Tip(
            "Get your chest over your knees at release; standing upright costs power and lifts the puck.",
            "Chest-over-knees freeze: shoot and hold the finish for 2 s, checking your chest is over the front knee. 3 × 10.",
        )
        "trunk_lean" to false -> Tip(
            "You're bending too far at the waist; bend the knees more and keep the back flatter.",
            "Wall-sit holds 3 × 30 s, then 10 shots keeping the same knee bend with a tall chest.",
        )
        "stance_width" to true -> Tip(
            "Widen your stance a little beyond shoulder width for a stable base.",
            "Tape or chalk two marks a little wider than your shoulders and shoot 3 × 10 with feet on the marks.",
        )
        "stance_width" to false -> Tip(
            "Your feet are very wide, which slows the weight shift. Bring them in a little.",
            "Shoot 3 × 10 with feet on marks set just outside shoulder width.",
        )
        "weight_shift" to true -> Tip(
            "Move your weight from the back foot to the front foot through the shot instead of shooting flat-footed.",
            "Back-to-front rocking: rock weight back and forward 3 times, then shoot on the forward push. 3 × 10.",
        )
        "weight_shift" to false -> Tip(
            "You're lunging past the front foot; finish balanced over it.",
            "Shoot and freeze on the front leg for 2 s without stepping. 3 × 10.",
        )
        "shoulder_turn" to true -> Tip(
            "Turn the shoulders more: start sideways to the target and finish with your chest facing it.",
            "Medicine-ball or stick rotations 3 × 12 each side, then 10 shots focusing on finishing chest-to-target.",
        )
        else -> Tip(
            "You're over-rotating; finish with the chest facing the target, not past it.",
            "Shoot 3 × 10 and freeze the finish, checking the chest points at the target.",
        )
    }
}
