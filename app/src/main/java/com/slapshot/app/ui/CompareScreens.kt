package com.slapshot.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.slapshot.app.ai.Rubric
import com.slapshot.app.data.CategoryScore
import com.slapshot.app.data.Repository
import com.slapshot.app.data.Session
import com.slapshot.app.data.ShootingSession
import com.slapshot.app.data.ShotRecord
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
private fun deltaColor(d: Double, threshold: Double, higherIsBetter: Boolean = true): Color {
    val good = if (higherIsBetter) d > threshold else d < -threshold
    val bad = if (higherIsBetter) d < -threshold else d > threshold
    return when {
        good -> GoalColor
        bad -> MissColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

private fun gap(a: Long, b: Long): String {
    val days = TimeUnit.MILLISECONDS.toDays(abs(b - a))
    return when (days) {
        0L -> "same day"
        1L -> "1 day apart"
        else -> "$days days apart"
    }
}

/** "Before" and "after" labels over two columns, with the gap between them in the middle. */
@Composable
private fun BeforeAfterHeader(beforeAt: Long, afterAt: Long, before: @Composable () -> Unit, after: @Composable () -> Unit, middle: @Composable () -> Unit) {
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Eyebrow("Before")
                before()
                Hint(formatDate(beforeAt))
            }
            Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                middle()
                Hint(gap(beforeAt, afterAt))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Eyebrow("After", color = MaterialTheme.colorScheme.primary)
                after()
                Hint(formatDate(afterAt))
            }
        }
    }
}

@Composable
private fun BigDelta(d: Double, format: String, threshold: Double, higherIsBetter: Boolean = true) {
    Text(format.format(d), style = MaterialTheme.typography.headlineLarge, color = deltaColor(d, threshold, higherIsBetter), textAlign = TextAlign.Center)
}

@Composable
fun TechniqueCompareScreen(aId: Long, bId: Long, repo: Repository, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    class Side(val session: Session, val scores: Map<String, CategoryScore>)
    val loaded by produceState<List<Side>?>(null, aId, bId) {
        value = listOf(aId, bId).mapNotNull { id ->
            repo.session(id)?.let { s -> Side(s, repo.scores(id).associateBy { it.category }) }
        }.sortedBy { it.session.createdAt }
    }

    Screen("Compare technique", onBack) {
        val sides = loaded
        if (sides == null) { Hint("Loading…"); return@Screen }
        if (sides.size < 2) { Text("One of these sessions is gone."); return@Screen }
        val (a, b) = sides
        val delta = b.session.overallScore - a.session.overallScore

        BeforeAfterHeader(
            a.session.createdAt, b.session.createdAt,
            before = { ScoreRing((a.session.overallScore / 10).toFloat(), "%.1f".format(a.session.overallScore), scoreColor(a.session.overallScore), size = 84.dp, stroke = 7.dp) },
            after = { ScoreRing((b.session.overallScore / 10).toFloat(), "%.1f".format(b.session.overallScore), scoreColor(b.session.overallScore), size = 84.dp, stroke = 7.dp) },
            middle = { BigDelta(delta, "%+.1f", 0.2) },
        )
        if (a.session.shotType != b.session.shotType) {
            Hint("Different shot types (${a.session.shotType.title()} vs ${b.session.shotType.title()}): the overall score weighs categories differently.", color = MaterialTheme.colorScheme.tertiary)
        }

        val rows = Rubric.categories.mapNotNull { c ->
            val x = a.scores[c.key]?.score
            val y = b.scores[c.key]?.score
            if (x == null && y == null) null else Triple(c, x, y)
        }
        val changes = rows.mapNotNull { (c, x, y) -> if (x != null && y != null) c.label to (y - x) else null }
        val gain = changes.maxByOrNull { it.second }?.takeIf { it.second > 0.2 }
        val drop = changes.minByOrNull { it.second }?.takeIf { it.second < -0.2 }
        if (gain != null || drop != null) {
            SectionCard("The story") {
                gain?.let { (label, d) -> Insight("Biggest gain", "$label %+.1f".format(d), GoalColor) }
                drop?.let { (label, d) -> Insight("Slipped", "$label %+.1f".format(d), MissColor) }
                val up = changes.count { it.second > 0.2 }
                Hint("$up of ${changes.size} categories improved.")
            }
        }

        SectionCard("Category by category") {
            rows.forEach { (c, x, y) -> CompareBar(c.label, x, y) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendSwatch(MaterialTheme.colorScheme.outline, "Before")
                LegendSwatch(MaterialTheme.colorScheme.primary, "After")
            }
            if (rows.any { it.second == null || it.third == null }) Hint("– means that category wasn't scored (on-device sessions score only stance, weight transfer and rotation).")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onOpen(a.session.id) }, modifier = Modifier.weight(1f)) { Text("Open before") }
            OutlinedButton(onClick = { onOpen(b.session.id) }, modifier = Modifier.weight(1f)) { Text("Open after") }
        }
    }
}

@Composable
private fun Insight(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(28.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(10.dp))
        Column {
            Eyebrow(label)
            Text(value, style = MaterialTheme.typography.titleMedium, color = color)
        }
    }
}

@Composable
private fun LegendSwatch(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(14.dp).height(6.dp).clip(RoundedCornerShape(50)).background(color))
        Spacer(Modifier.width(4.dp))
        Hint(label)
    }
}

/** Two bars per category, before over after, with the change on the right. */
@Composable
private fun CompareBar(label: String, before: Double?, after: Double?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("${before?.let { "%.1f".format(it) } ?: "–"} → ${after?.let { "%.1f".format(it) } ?: "–"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            if (before != null && after != null) {
                val d = after - before
                Pill("%+.1f".format(d), deltaColor(d, 0.2))
            }
        }
        Track(before, MaterialTheme.colorScheme.outline)
        Track(after, MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Track(score: Double?, color: Color) {
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (score != null) Box(Modifier.fillMaxHeight().fillMaxWidth((score / 10).toFloat().coerceIn(0f, 1f)).clip(RoundedCornerShape(50)).background(color))
    }
}

@Composable
fun ShootingCompareScreen(aId: Long, bId: Long, repo: Repository, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    class Side(val session: ShootingSession, val shots: List<ShotRecord>)
    val loaded by produceState<List<Side>?>(null, aId, bId) {
        value = listOf(aId, bId).mapNotNull { id -> repo.shootingSession(id)?.let { Side(it, repo.shots(id)) } }.sortedBy { it.session.createdAt }
    }

    Screen("Compare shooting", onBack) {
        val sides = loaded
        if (sides == null) { Hint("Loading…"); return@Screen }
        if (sides.size < 2) { Text("One of these sessions is gone."); return@Screen }
        val (a, b) = sides
        val accA = a.session.accuracy()
        val accB = b.session.accuracy()

        BeforeAfterHeader(
            a.session.createdAt, b.session.createdAt,
            before = { SideHeadline(a.session) },
            after = { SideHeadline(b.session) },
            middle = {
                when {
                    accA != null && accB != null -> BigDelta(accB - accA, "%+.0f%%", 3.0)
                    a.session.avgMph != null && b.session.avgMph != null -> BigDelta(b.session.avgMph - a.session.avgMph, "%+.0f", 1.5)
                    else -> Text("vs", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )

        SectionCard("Head to head") {
            MetricRow("Shots", a.session.shots.toDouble(), b.session.shots.toDouble(), "%.0f", neutral = true)
            if (accA != null || accB != null) MetricRow("Scored", accA, accB, "%.0f%%")
            if (a.session.goals != null || b.session.goals != null) MetricRow("Goals", a.session.goals?.toDouble(), b.session.goals?.toDouble(), "%.0f")
            MetricRow("Posts / bar", a.session.posts.toDouble(), b.session.posts.toDouble(), "%.0f", neutral = true)
            if (a.session.misses != null || b.session.misses != null) MetricRow("Misses", a.session.misses?.toDouble(), b.session.misses?.toDouble(), "%.0f", higherIsBetter = false)
            MetricRow("Avg speed", a.session.avgMph, b.session.avgMph, "%.0f mph")
            MetricRow("Top speed", a.session.maxMph, b.session.maxMph, "%.0f mph")
        }

        if (a.shots.any { it.netXIn != null } || b.shots.any { it.netXIn != null }) {
            SectionCard("Where the shots went") {
                Eyebrow("Before")
                NetChart(a.shots, net = repo.netSize(a.session))
                Eyebrow("After", color = MaterialTheme.colorScheme.primary)
                NetChart(b.shots, net = repo.netSize(b.session))
                NetChartLegend()
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onOpen(a.session.id) }, modifier = Modifier.weight(1f)) { Text("Open before") }
            OutlinedButton(onClick = { onOpen(b.session.id) }, modifier = Modifier.weight(1f)) { Text("Open after") }
        }
    }
}

@Composable
private fun SideHeadline(s: ShootingSession) {
    val acc = s.accuracy()
    if (acc != null) {
        ScoreRing((acc / 100).toFloat(), "${acc.roundToInt()}%", GoalColor, size = 84.dp, stroke = 7.dp)
    } else {
        Text("${s.shots}", style = MaterialTheme.typography.displaySmall)
        Eyebrow("shots")
    }
}

@Composable
private fun MetricRow(label: String, before: Double?, after: Double?, format: String, higherIsBetter: Boolean = true, neutral: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(before?.let { format.format(it) } ?: "–", Modifier.width(72.dp), textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(after?.let { format.format(it) } ?: "–", Modifier.width(72.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.titleMedium)
        Box(Modifier.width(64.dp), contentAlignment = Alignment.CenterEnd) {
            if (before != null && after != null) {
                val d = after - before
                val color = if (neutral) MaterialTheme.colorScheme.onSurfaceVariant else deltaColor(d, 0.5, higherIsBetter)
                Pill((if (d >= 0) "+" else "") + format.substringBefore(' ').substringBefore("%%").format(d).let { if (format.contains("%%")) "$it%" else it }, color)
            }
        }
    }
}
