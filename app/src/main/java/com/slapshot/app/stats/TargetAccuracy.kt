package com.slapshot.app.stats

import com.slapshot.app.data.NetSize
import com.slapshot.app.data.ShotRecord
import com.slapshot.app.data.call
import com.slapshot.app.shoot.ShotCall
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Where the player was aiming for a set, named from the shooter's view. Zones are cells of the same 3 × 3 grid as the
 * net chart ([col] from the left, [row] from the top); [ANY] is the whole opening. Difficulty follows the finding that
 * top corners are hit far less often than bottom ones.
 */
enum class Target(val label: String, val col: Int?, val row: Int?, val difficulty: Double) {
    ANY("Anywhere", null, null, 0.6),
    TOP_LEFT("Top left", 0, 0, 1.3),
    TOP_RIGHT("Top right", 2, 0, 1.3),
    BOTTOM_LEFT("Bottom left", 0, 2, 1.0),
    BOTTOM_RIGHT("Bottom right", 2, 2, 1.0),
    FIVE_HOLE("Five hole", 1, 2, 0.8),
    ;

    companion object {
        fun of(name: String?): Target? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Accuracy against the picked target: hits, aim bias and spread. A port of the service's accuracy.py; keep the two in
 * step. Net positions are inches from the left post and down from the crossbar, as on [ShotRecord].
 */
object TargetAccuracy {
    enum class Outcome(val points: Double) { HIT(1.0), NET(0.4), IRON(0.2), MISS(0.0) }

    /** A puck centre this close outside the zone still counts as a hit: the puck's own radius. */
    const val TOLERANCE_IN = 1.5
    /** Fewer placed shots than this is too few to call a bias or a spread. */
    const val MIN_PLACED = 3
    const val BIAS_TIP_IN = 6.0
    const val SPREAD_TIP_IN = 10.0

    /** Zone in net inches: left, top (down from the crossbar), right, bottom. */
    data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }

    data class BiasSpread(val placed: Int, val rightIn: Double, val upIn: Double, val biasIn: Double, val spreadIn: Double, val avgErrorIn: Double)

    data class Result(
        val target: Target, val judged: Int, val hits: Int, val hitPct: Int?, val score: Double?, val weightedScore: Double?,
        val box: Box, val biasSpread: BiasSpread?, val tips: List<String>,
    )

    data class Pooled(val judged: Int, val hits: Int, val hitPct: Int?, val biasSpread: BiasSpread?, val tips: List<String>)

    fun box(target: Target, net: NetSize): Box {
        val col = target.col
        val row = target.row
        if (col == null || row == null) return Box(0.0, 0.0, net.widthIn, net.heightIn)
        val cw = net.widthIn / 3
        val rh = net.heightIn / 3
        return Box(col * cw, row * rh, (col + 1) * cw, (row + 1) * rh)
    }

    /** HIT, NET, IRON or MISS, or null when the shot can't be judged (unknown call, or a goal with no position). */
    fun outcome(shot: ShotRecord, target: Target, net: NetSize): Outcome? = when (shot.call) {
        ShotCall.MISS -> Outcome.MISS
        ShotCall.POST, ShotCall.CROSSBAR -> Outcome.IRON
        ShotCall.UNKNOWN -> null
        ShotCall.GOAL -> {
            val x = shot.netXIn
            val y = shot.netYIn
            when {
                target == Target.ANY -> Outcome.HIT
                x == null || y == null -> null
                else -> {
                    val b = box(target, net)
                    val inside = x in (b.left - TOLERANCE_IN)..(b.right + TOLERANCE_IN) && y in (b.top - TOLERANCE_IN)..(b.bottom + TOLERANCE_IN)
                    if (inside) Outcome.HIT else Outcome.NET
                }
            }
        }
    }

    /** Each placed shot as (inches right of the aim point, inches above it). */
    fun offsets(shots: List<ShotRecord>, target: Target, net: NetSize): List<Pair<Double, Double>> {
        val b = box(target, net)
        return shots.filter { it.call != ShotCall.UNKNOWN && it.netXIn != null && it.netYIn != null }
            .map { (it.netXIn!! - b.centerX) to (b.centerY - it.netYIn!!) }
    }

    private fun round1(v: Double) = (v * 10).roundToInt() / 10.0

    /** Average offset from the aim point (an aim fix) and scatter around that average (a motion fix). */
    fun biasAndSpread(points: List<Pair<Double, Double>>): BiasSpread? {
        if (points.size < MIN_PLACED) return null
        val bx = points.sumOf { it.first } / points.size
        val by = points.sumOf { it.second } / points.size
        val spread = sqrt(points.sumOf { (it.first - bx) * (it.first - bx) + (it.second - by) * (it.second - by) } / points.size)
        val radial = points.sumOf { hypot(it.first, it.second) } / points.size
        return BiasSpread(points.size, round1(bx), round1(by), round1(hypot(bx, by)), round1(spread), round1(radial))
    }

    fun tips(bs: BiasSpread?): List<String> {
        if (bs == null) return emptyList()
        val out = mutableListOf<String>()
        if (bs.biasIn >= BIAS_TIP_IN && bs.biasIn >= bs.spreadIn * 0.75) {
            val way = listOfNotNull(
                (if (bs.upIn > 0) "high" else "low").takeIf { abs(bs.upIn) >= BIAS_TIP_IN / 2 },
                (if (bs.rightIn > 0) "right" else "left").takeIf { abs(bs.rightIn) >= BIAS_TIP_IN / 2 },
            ).joinToString(" and ").ifEmpty { "off" }
            // Only advise on a direction that is actually off, or a level group gets told to finish higher.
            val fix = listOfNotNull(
                (if (bs.upIn > 0) "finish lower and roll the wrists over" else "open the blade and finish higher").takeIf { abs(bs.upIn) >= BIAS_TIP_IN / 2 },
                "check the blade points at the target, not past it, when you finish".takeIf { abs(bs.rightIn) >= BIAS_TIP_IN / 2 },
            ).joinToString(" and ").ifEmpty { "check where the blade points at the finish" }
            out += "Your shots land about ${bs.biasIn.roundToInt()} in $way of the target on average. That's aim, not technique: $fix, and pick a spot inside the target."
        }
        if (bs.spreadIn >= SPREAD_TIP_IN) {
            out += "Shots scatter about ${bs.spreadIn.roundToInt()} in around their own centre. That's the motion changing from rep to rep: " +
                "slow down to a speed where you can repeat it, then build speed back up."
        }
        return out
    }

    fun session(shots: List<ShotRecord>, target: Target, net: NetSize): Result {
        val judged = shots.mapNotNull { outcome(it, target, net) }
        val hits = judged.count { it == Outcome.HIT }
        val raw = if (judged.isEmpty()) null else judged.sumOf { it.points } / judged.size * 100
        val bs = biasAndSpread(offsets(shots, target, net))
        return Result(
            target, judged.size, hits,
            hitPct = if (judged.isEmpty()) null else (hits * 100.0 / judged.size).roundToInt(),
            score = raw?.let(::round1), weightedScore = raw?.let { round1(minOf(100.0, it * target.difficulty)) },
            box = box(target, net), biasSpread = bs, tips = tips(bs),
        )
    }

    /** Pooled across sessions. Offsets are from each shot's own aim point, so different targets pool into one bias and spread. */
    fun pooled(sessions: List<Triple<Target, NetSize, List<ShotRecord>>>): Pooled {
        var judged = 0
        var hits = 0
        val points = mutableListOf<Pair<Double, Double>>()
        for ((target, net, shots) in sessions) {
            val out = shots.mapNotNull { outcome(it, target, net) }
            judged += out.size
            hits += out.count { it == Outcome.HIT }
            points += offsets(shots, target, net)
        }
        val bs = biasAndSpread(points)
        return Pooled(judged, hits, if (judged == 0) null else (hits * 100.0 / judged).roundToInt(), bs, tips(bs))
    }
}
