package com.slapshot.app.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.ShotType
import com.slapshot.app.pose.Lm
import com.slapshot.app.pose.PoseSummary
import com.slapshot.app.pose.PoseTargets
import com.slapshot.app.pose.RangeStatus
import com.slapshot.app.pose.SavedTrack
import com.slapshot.app.pose.Sides
import java.io.File

private val SkeletonColor = Color(0xFF39FF88)
private val FrontLegColor = Color(0xFFFFC94D)
private val BackLegColor = Color(0xFF4DC3FF)

/** Measured angles against their target ranges. */
@Composable
fun BodyAnglesSection(summary: PoseSummary, type: ShotType) {
    Text("Body angles", style = MaterialTheme.typography.titleMedium)
    if (summary.shots.isEmpty()) {
        Text(
            "The player was tracked in ${summary.framesWithPlayer} of ${summary.framesAnalyzed} frames, but no shot release was found. " +
                "Film from the side with the whole body and stick in frame.",
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    Text(
        "Median of ${summary.shots.size} shot(s), measured on this phone. Target ranges are starting rules of thumb; " +
            "your own best shots are the better reference over time.",
        style = MaterialTheme.typography.bodySmall,
    )
    PoseTargets.metrics.forEach { m ->
        val v = summary.metrics[m.key] ?: return@forEach
        val range = PoseTargets.range(m.key, type) ?: return@forEach
        val status = PoseTargets.status(m.key, type, v)
        val statusText = when (status) {
            RangeStatus.LOW -> "below target"
            RangeStatus.HIGH -> "above target"
            else -> "in range"
        }
        val statusColor = if (status == RangeStatus.IN_RANGE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(m.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(PoseTargets.format(m.key, v), fontWeight = FontWeight.Bold)
            }
            RangeBar(v, range.start, range.endInclusive, statusColor)
            Text("$statusText · target ${PoseTargets.formatRange(m.key, type)} · ${m.explain}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Horizontal bar with the target band shaded and a marker at [value]. */
@Composable
private fun RangeBar(value: Double, low: Double, high: Double, marker: Color) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val band = MaterialTheme.colorScheme.primaryContainer
    // Show some room either side of the target band.
    val span = high - low
    val min = minOf(low - span * 0.6, value)
    val max = maxOf(high + span * 0.6, value)
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        fun x(v: Double) = ((v - min) / (max - min) * size.width).toFloat()
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        drawRoundRect(band, topLeft = Offset(x(low), 0f), size = Size(x(high) - x(low), size.height), cornerRadius = r)
        drawCircle(marker, radius = size.height / 2, center = Offset(x(value).coerceIn(size.height / 2, size.width - size.height / 2), size.height / 2))
    }
}

/** Video playback with the tracked skeleton and live knee angles drawn on top. */
@Composable
fun PoseVideoPlayer(video: File, track: SavedTrack, shoots: Handedness, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val player = remember(video) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(video)))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    var positionMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) withFrameNanos { positionMs = player.currentPosition }
    }
    var speed by remember { mutableFloatStateOf(1f) }
    var showSkeleton by remember { mutableStateOf(true) }
    val sides = remember(shoots) { Sides.of(shoots) }
    val frontLeg = remember(sides) { setOf(sides.frontHip, sides.frontKnee, sides.frontAnkle) }
    val backLeg = remember(sides) { setOf(sides.backHip, sides.backKnee, sides.backAnkle) }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Sized to the video's aspect ratio so 0-1 landmark coordinates line up with the picture.
        Box(Modifier.heightIn(max = 520.dp).aspectRatio(track.aspect.coerceIn(0.3f, 3f))) {
            AndroidView(
                { PlayerView(it).apply { this.player = player; setShutterBackgroundColor(android.graphics.Color.BLACK) } },
                Modifier.fillMaxSize(),
            )
            if (showSkeleton) {
                Canvas(Modifier.fillMaxSize()) {
                    val f = track.frameAt(positionMs) ?: return@Canvas
                    if (f.xy.size < 66) return@Canvas
                    // The box matches the video's aspect ratio, so 0-1 landmark coordinates map straight onto it.
                    fun pt(i: Int): Offset? {
                        val x = f.xy[i * 2]
                        val y = f.xy[i * 2 + 1]
                        return if (x < 0 || y < 0) null else Offset(x / 1000f * size.width, y / 1000f * size.height)
                    }
                    val stroke = 4.dp.toPx()
                    for ((a, b) in Lm.BONES) {
                        val pa = pt(a) ?: continue
                        val pb = pt(b) ?: continue
                        val color = when {
                            a in frontLeg && b in frontLeg -> FrontLegColor
                            a in backLeg && b in backLeg -> BackLegColor
                            else -> SkeletonColor
                        }
                        drawLine(color, pa, pb, strokeWidth = stroke)
                    }
                    for (i in 11..32) pt(i)?.let { drawCircle(Color.White, radius = stroke * 0.8f, center = it) }

                    val paint = android.graphics.Paint().apply {
                        textSize = 14.dp.toPx()
                        isAntiAlias = true
                        isFakeBoldText = true
                        setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK)
                    }
                    fun label(joint: Int, deg: Int, color: Color) {
                        if (deg < 0) return
                        val p = pt(joint) ?: return
                        paint.color = android.graphics.Color.argb(255, (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
                        drawContext.canvas.nativeCanvas.drawText("$deg°", p.x + stroke * 2, p.y, paint)
                    }
                    label(sides.frontKnee, f.frontKnee, FrontLegColor)
                    label(sides.backKnee, f.backKnee, BackLegColor)
                }
            }
        }
        }
        Text(
            "Yellow = front leg, blue = back leg. Numbers are knee bend (0° = straight).",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(showSkeleton, { showSkeleton = !showSkeleton }, { Text("Skeleton") })
            listOf(1f, 0.5f, 0.25f).forEach { s ->
                FilterChip(speed == s, {
                    speed = s
                    player.setPlaybackSpeed(s)
                }, { Text(if (s == 1f) "1×" else "${s}×") })
            }
            track.shots.forEachIndexed { i, shot ->
                FilterChip(false, {
                    player.seekTo(shot.loadMs)
                    player.play()
                }, { Text("Shot ${i + 1}") })
            }
        }
    }
}
