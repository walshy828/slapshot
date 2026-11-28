package com.slapshot.app.pose

import com.slapshot.app.ai.CategoryResult
import com.slapshot.app.ai.RecommendationResult
import com.slapshot.app.ai.ShotAnalysis
import com.slapshot.app.ai.ShotResult
import com.slapshot.app.data.ShotType
import kotlin.math.abs

/**
 * Scores technique from measured body angles alone, with no AI. Only the categories pose tracking can see are
 * scored; release, stick loading, puck position and follow-through need the stick and puck and are left out.
 */
object LocalScorer {
    const val MODEL_NAME = "on-device pose v1"

    /** Rubric category → metrics that feed it. */
    val categoryMetrics = mapOf(
        "stance_balance" to listOf("stance_width", "front_knee_release", "trunk_lean"),
        "weight_transfer" to listOf("weight_shift", "back_knee_load"),
        "rotation" to listOf("shoulder_turn"),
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

    private fun metricScore(key: String, value: Double, type: ShotType): Double? =
        PoseTargets.range(key, type)?.let { metricScore(value, it.start, it.endInclusive) }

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

        val categories = categoryMetrics.mapNotNull { (cat, keys) ->
            val parts = keys.mapNotNull { k -> m[k]?.let { v -> metricScore(k, v, type)?.let { k to (v to it) } } }
            if (parts.isEmpty()) return@mapNotNull null
            val note = parts.joinToString("; ") { (k, vs) ->
                "${PoseTargets.metric(k)?.label}: ${PoseTargets.format(k, vs.first)} (target ${PoseTargets.formatRange(k, type)})"
            }
            CategoryResult(cat, parts.map { it.second.second }.average(), note)
        }

        val scored = PoseTargets.metrics.mapNotNull { pm ->
            val v = m[pm.key] ?: return@mapNotNull null
            val st = PoseTargets.status(pm.key, type, v) ?: return@mapNotNull null
            Triple(pm, v, st)
        }
        val strengths = scored.filter { it.third == RangeStatus.IN_RANGE }.take(3)
            .map { "${it.first.label} is in the target range (${PoseTargets.format(it.first.key, it.second)})" }
        val misses = scored.filter { it.third != RangeStatus.IN_RANGE }
            .sortedBy { metricScore(it.first.key, it.second, type) ?: 10.0 }
        val weaknesses = misses.take(3).map { (pm, v, st) ->
            "${pm.label} is ${if (st == RangeStatus.LOW) "below" else "above"} target: ${PoseTargets.format(pm.key, v)} vs ${PoseTargets.formatRange(pm.key, type)}"
        }

        val recs = misses.take(3).mapIndexed { i, (pm, _, st) ->
            val tip = LocalDrills.tip(pm.key, st)
            RecommendationResult(i + 1, tip.cue, tip.drill, categoryMetrics.entries.firstOrNull { pm.key in it.value }?.key ?: "")
        }.ifEmpty {
            listOf(RecommendationResult(1, LocalDrills.maintain.cue, LocalDrills.maintain.drill, "weight_transfer"))
        }

        val shots = summary.shots.mapIndexed { i, s ->
            val vals = s.metrics.mapNotNull { (k, v) -> metricScore(k, v, type) }
            ShotResult(i + 1, if (vals.isEmpty()) 0.0 else vals.average())
        }
        val inRange = scored.count { it.third == RangeStatus.IN_RANGE }
        return ShotAnalysis(
            videoUsable = true,
            shotsDetected = summary.shots.size,
            summary = "On-device review of ${summary.shots.size} shot(s): $inRange of ${scored.size} body measurements are in the target range. " +
                "Release, stick and puck aren't scored in this mode; switch to AI review in Settings for those.",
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

    fun tip(key: String, status: RangeStatus): Tip = when (key to (status == RangeStatus.LOW)) {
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
