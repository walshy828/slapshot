package com.slapshot.app.stats

import com.slapshot.app.data.NetSize
import com.slapshot.app.data.ShotRecord
import com.slapshot.app.data.call
import com.slapshot.app.shoot.ShotCall

/** Plain-language patterns in a player's tracked shots: what is working and what to work on. */
object ShootingInsights {
    /** Fewer tracked shots than this is too little to call anything a pattern. */
    const val MIN_SHOTS = 8

    data class Summary(val tracked: Int, val goals: Int, val scoringPct: Int?, val avgMph: Double?, val tips: List<String>)

    fun summarize(shots: List<ShotRecord>, net: NetSize = NetSize.REGULATION): Summary {
        val tracked = shots.filter { it.call != ShotCall.UNKNOWN }
        val goals = tracked.filter { it.call == ShotCall.GOAL }
        val misses = tracked.filter { it.call == ShotCall.MISS }
        val speeds = shots.mapNotNull { it.mph }
        val pct = if (tracked.isEmpty()) null else Math.round(goals.size * 100.0 / tracked.size).toInt()
        val tips = mutableListOf<String>()
        if (tracked.size >= MIN_SHOTS) {
            // Where the misses go.
            if (misses.size >= 3) {
                val high = misses.count { it.miss?.contains("HIGH") == true }
                val left = misses.count { it.miss?.contains("LEFT") == true }
                val right = misses.count { it.miss?.contains("RIGHT") == true }
                when {
                    high * 2 >= misses.size ->
                        tips += "Most misses ($high of ${misses.size}) go over the net. Finish with the blade lower and roll the wrists over; the follow-through height sets the shot height."
                    left * 2 >= misses.size ->
                        tips += "Most misses ($left of ${misses.size}) go wide left. Check where the blade points at the finish and pick a spot inside the left post."
                    right * 2 >= misses.size ->
                        tips += "Most misses ($right of ${misses.size}) go wide right. Check where the blade points at the finish and pick a spot inside the right post."
                }
            }
            // Which side the goals favour (thirds of the opening).
            val placed = goals.filter { it.netXIn != null }
            if (placed.size >= 5) {
                val left = placed.count { it.netXIn!! < net.widthIn / 3 }
                val right = placed.count { it.netXIn!! >= net.widthIn * 2 / 3 }
                if (left * 10 >= placed.size * 6) tips += "You score mostly on the left side ($left of ${placed.size} goals). Spend a set aiming only at the right side."
                if (right * 10 >= placed.size * 6) tips += "You score mostly on the right side ($right of ${placed.size} goals). Spend a set aiming only at the left side."
                val top = placed.count { (it.netYIn ?: net.heightIn) < net.heightIn / 3 }
                if (top == 0) tips += "None of your goals were in the top third of the net. Work on lifting the puck: open the blade and finish high."
            }
            // Power against accuracy.
            val goalMph = goals.mapNotNull { it.mph }
            val missMph = misses.mapNotNull { it.mph }
            if (goalMph.size >= 3 && missMph.size >= 3 && missMph.average() - goalMph.average() >= 4.0) {
                tips += "Your misses average %.0f mph against %.0f mph for goals: you lose accuracy when you shoot harder. Build speed up gradually while holding your target."
                    .format(missMph.average(), goalMph.average())
            }
            if (tips.isEmpty() && pct != null && pct >= 70) tips += "Accuracy is strong. Move back a few feet or pick smaller targets (corners) to keep improving."
        }
        return Summary(tracked.size, goals.size, pct, speeds.takeIf { it.isNotEmpty() }?.average(), tips)
    }
}
