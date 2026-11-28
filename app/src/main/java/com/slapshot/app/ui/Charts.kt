package com.slapshot.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Simple line chart from 0 to [max]; [values] are chronological. */
@Composable
fun LineChart(values: List<Double>, modifier: Modifier = Modifier, max: Double = 10.0) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(180.dp)) {
        for (g in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
            val y = size.height - (g * size.height).toFloat()
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        if (values.isEmpty()) return@Canvas
        val stepX = if (values.size > 1) size.width / (values.size - 1) else 0f
        fun point(i: Int) = Offset(
            if (values.size > 1) i * stepX else size.width / 2,
            size.height - (values[i].coerceIn(0.0, max) / max * size.height).toFloat(),
        )
        if (values.size > 1) {
            val path = Path().apply {
                moveTo(point(0).x, point(0).y)
                for (i in 1 until values.size) lineTo(point(i).x, point(i).y)
            }
            drawPath(path, line, style = Stroke(width = 5f))
        }
        for (i in values.indices) drawCircle(line, radius = 8f, center = point(i))
    }
}

@Composable
fun ScoreBar(label: String, score: Double, note: String = "") {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("%.1f".format(score), style = MaterialTheme.typography.titleSmall)
        }
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(50)
        val fill = when {
            score >= 7.5 -> GoalColor
            score >= 5.0 -> MaterialTheme.colorScheme.primary
            else -> IronColor
        }
        Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, shape)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((score / 10.0).toFloat().coerceIn(0f, 1f)).background(fill, shape))
        }
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
