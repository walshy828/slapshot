@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.slapshot.app.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import com.slapshot.app.data.NetSize
import com.slapshot.app.data.ShotType
import com.slapshot.app.stats.Target
import com.slapshot.app.stats.TargetAccuracy
import com.slapshot.app.data.ShotRecord
import com.slapshot.app.data.call
import com.slapshot.app.data.decodePts
import com.slapshot.app.data.toRecord
import com.slapshot.app.shoot.ShotCall
import com.slapshot.app.shoot.ShotFusion
import java.io.ByteArrayOutputStream
import com.slapshot.app.data.Prefs
import com.slapshot.app.data.Repository
import com.slapshot.app.data.ShootingSession
import com.slapshot.app.shoot.NetCorners
import com.slapshot.app.shoot.NetModel
import com.slapshot.app.shoot.Pt
import com.slapshot.app.shoot.ShootingResult
import com.slapshot.app.shoot.ShotEvent
import com.slapshot.app.shoot.ShotOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.hypot
import kotlin.math.roundToInt


fun callColor(c: ShotCall) = when (c) {
    ShotCall.GOAL -> GoalColor
    ShotCall.POST, ShotCall.CROSSBAR -> IronColor
    ShotCall.MISS -> MissColor
    ShotCall.UNKNOWN -> UnknownColor
}

/** "Goal · top right", "Miss · wide left", "Post". */
fun ShotRecord.describe(): String {
    val where = when (call) {
        ShotCall.GOAL -> zone
        ShotCall.MISS -> miss
        else -> null
    }?.lowercase()?.replace('-', ' ')?.replace('_', ' ')
    return call.label + (where?.let { " · $it" } ?: "")
}

private fun clock(ms: Double): String {
    val s = ms / 1000
    return "%d:%04.1f".format((s / 60).toInt(), s % 60)
}

@Composable
fun ShootingSetupScreen(prefs: Prefs, onRecord: () -> Unit, onSettings: () -> Unit, onBack: () -> Unit) {
    var distance by remember { mutableStateOf(prefs.shootDistanceFt.roundToInt().toString()) }
    var camera by remember { mutableStateOf(prefs.cameraBehindFt.roundToInt().toString()) }
    val d = distance.toDoubleOrNull()?.takeIf { it in 5.0..80.0 }
    val c = camera.toDoubleOrNull()?.takeIf { it in 0.0..40.0 }
    val tracking = prefs.trackingOn
    var shotType by remember { mutableStateOf(prefs.lastShotType) }
    var target by remember { mutableStateOf(prefs.lastTarget) }
    Screen("Shooting session", onBack) {
        SectionCard("What you'll get") {
            if (tracking) {
                Text("Every shot called as a goal, post or miss, where it crossed the goal line, and how fast it was.")
                Hint("The clip is sent to your shot tracking service at ${prefs.visionUrl} and nowhere else.")
            } else {
                Text("Shot count, posts and shot speed, worked out on this phone from the sound of each shot.")
                Hint("Goals, misses and placement need puck tracking, which runs on a small service on your own network.")
                TextButton(onClick = onSettings) { Text("Set up shot tracking") }
            }
        }
        SectionCard("What's this set for?") {
            Hint("Shot type")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(shotType == null, { shotType = null }, { Text("Mixed") })
                ShotType.entries.forEach { t -> FilterChip(shotType == t.name, { shotType = t.name }, { Text(t.title()) }) }
            }
            Hint("Target, from where you stand")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(target == null, { target = null }, { Text("No target") })
                Target.entries.forEach { t -> FilterChip(target == t.name, { target = t.name }, { Text(t.label) }) }
            }
            Hint(
                if (tracking) "Pick a target and every shot is scored on whether it went there, with corners counting for more. Aim at the same spot for the whole clip."
                else "Scoring against a target needs shot tracking, since it uses where each puck crossed the goal line.",
            )
        }
        SectionCard("Set up the camera") {
            listOf(
                "Tripod behind you, or beside you if the room is tight, a little to the side away from your stick, at chest height. The phone must not move.",
                "Whole net in frame and not hidden behind you. Red posts are found automatically; for other colours you'll drag the corners into place.",
                "Light the room well. A black puck can't be seen against a black tarp or backstop: hang something light behind the net, or use a green or orange training puck.",
                "Quiet room: no music or TV. Stickhandling between shots is fine. Leave about 2 seconds between shots.",
            ).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Hint("Net: ${prefs.netSize.label}, ${prefs.surface.label.lowercase()}.", modifier = Modifier.weight(1f))
                TextButton(onClick = onSettings) { Text("Change") }
            }
        }
        SectionCard("Distances") {
            OutlinedTextField(
                distance, { distance = it }, label = { Text("Release point to the goal line (ft)") },
                isError = d == null, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                camera, { camera = it }, label = { Text("Phone behind you (ft)") },
                isError = c == null, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Hint(
                if (tracking) "Used for sound-based speed when a puck can't be tracked. Tracked shots measure their own distance from the net's size."
                else "Speed accuracy depends on the first number, so mark the spot you shoot from.",
            )
        }
        Button(
            onClick = {
                prefs.shootDistanceFt = d!!
                prefs.cameraBehindFt = c!!
                prefs.lastShotType = shotType
                prefs.lastTarget = target
                onRecord()
            },
            enabled = d != null && c != null, modifier = Modifier.fillMaxWidth(),
        ) { Text("Continue to camera") }
    }
}

/** Display-oriented frame and aspect ratio of a clip. */
private class VideoStill(val bitmap: Bitmap?, val aspect: Float)

private fun loadStill(file: File, atMs: Long): VideoStill {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(file.absolutePath)
        fun meta(k: Int) = r.extractMetadata(k)?.toIntOrNull() ?: 0
        val rot = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val w = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val sideways = rot == 90 || rot == 270
        val aspect = if (w > 0 && h > 0) (if (sideways) h.toFloat() / w else w.toFloat() / h) else 16f / 9f
        var b = r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        if (b != null && rot != 0 && w != h && b.width == w && b.height == h) {
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
        }
        VideoStill(b, aspect)
    } catch (e: Exception) {
        VideoStill(null, 16f / 9f)
    } finally {
        r.release()
    }
}


private fun Bitmap.toJpeg(maxSide: Int = 1280): ByteArray {
    val scale = maxSide.toFloat() / maxOf(width, height)
    val b = if (scale < 1f) Bitmap.createScaledBitmap(this, (width * scale).roundToInt(), (height * scale).roundToInt(), true) else this
    return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

/** Net box with a 3 × 3 target grid, drawn over a box that matches the video's aspect ratio. */
private fun DrawScope.drawNet(corners: NetCorners, handles: Boolean = false) {
    fun o(p: Pt) = Offset((p.x * size.width).toFloat(), (p.y * size.height).toFloat())
    val path = Path().apply {
        corners.list.forEachIndexed { i, p -> if (i == 0) moveTo(o(p).x, o(p).y) else lineTo(o(p).x, o(p).y) }
        close()
    }
    drawPath(path, NetRed, style = Stroke(width = (if (handles) 3 else 2).dp.toPx()))
    NetModel(corners).gridLines().forEach { (a, b) -> drawLine(NetRed.copy(alpha = 0.45f), o(a), o(b), strokeWidth = 1.dp.toPx()) }
    if (handles) corners.list.forEach { drawCircle(Color.White, 11.dp.toPx(), o(it)); drawCircle(NetRed, 8.dp.toPx(), o(it)) }
}

private enum class NetSearch { OFF, LOOKING, FOUND, NOT_FOUND }

/**
 * Confirms where the net is. With shot tracking on, [propose] asks the service to find it from a still frame and the
 * player only nudges the result; otherwise the corners start where they were last time.
 */
@Composable
fun NetCalibrationScreen(
    video: File,
    initial: NetCorners,
    propose: (suspend (ByteArray) -> NetCorners?)?,
    onConfirm: (NetCorners) -> Unit,
    onRetake: () -> Unit,
) {
    val still by produceState<VideoStill?>(null, video) { value = withContext(Dispatchers.IO) { loadStill(video, 1_000) } }
    var corners by remember { mutableStateOf(initial) }
    var dragging by remember { mutableStateOf(-1) }
    var touched by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(if (propose == null) NetSearch.OFF else NetSearch.LOOKING) }

    LaunchedEffect(still) {
        val bitmap = still?.bitmap
        if (propose == null || still == null) return@LaunchedEffect
        if (bitmap == null) { search = NetSearch.NOT_FOUND; return@LaunchedEffect }
        val found = propose(withContext(Dispatchers.Default) { bitmap.toJpeg() })
        if (found != null && NetModel(found).valid) {
            if (!touched) corners = found
            search = NetSearch.FOUND
        } else {
            search = NetSearch.NOT_FOUND
        }
    }

    Screen("Confirm the net", onBack = onRetake) {
        when (search) {
            NetSearch.LOOKING -> Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Looking for the net…")
            }
            NetSearch.FOUND -> Text("Net found. Check the red box sits on the inside of the posts and crossbar, and nudge any corner that's off.")
            NetSearch.NOT_FOUND -> Text("Couldn't find the net automatically. Drag the four dots onto the inside corners of the opening.")
            NetSearch.OFF -> Text("Drag the four dots onto the inside corners of the net opening: both posts at the crossbar and at the floor.")
        }
        val s = still
        if (s == null) {
            Hint("Loading frame…")
        } else {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.heightIn(max = 520.dp).aspectRatio(s.aspect.coerceIn(0.3f, 3f))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val near = corners.list.withIndex().minByOrNull { (_, p) ->
                                        hypot(p.x * size.width - start.x, p.y * size.height - start.y)
                                    }!!
                                    val dist = hypot(near.value.x * size.width - start.x, near.value.y * size.height - start.y)
                                    dragging = if (dist < 60.dp.toPx()) near.index else -1
                                },
                                onDragEnd = { dragging = -1 },
                                onDrag = { change, amount ->
                                    if (dragging >= 0) {
                                        change.consume()
                                        touched = true
                                        val p = corners.list[dragging]
                                        corners = corners.with(
                                            dragging,
                                            Pt((p.x + amount.x / size.width).coerceIn(0.0, 1.0), (p.y + amount.y / size.height).coerceIn(0.0, 1.0)),
                                        )
                                    }
                                },
                            )
                        },
                ) {
                    s.bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
                    Canvas(Modifier.fillMaxSize()) { drawNet(corners, handles = true) }
                }
            }
            if (s.bitmap == null) Hint("Couldn't read a frame from the video; place the corners by eye or retake.", color = MaterialTheme.colorScheme.error)
        }
        val valid = NetModel(corners).valid
        if (!valid) Hint("Those corners don't form a usable box.", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onConfirm(corners) }, enabled = valid, modifier = Modifier.weight(1f)) { Text("Looks right, analyze") }
            OutlinedButton(onClick = onRetake) { Text("Retake") }
        }
    }
}

/**
 * The net face from the shooter's view with every placed shot on it. Misses land outside the frame; shots that were
 * only heard have no position and are left off.
 */
@Composable
fun NetChart(shots: List<ShotRecord>, modifier: Modifier = Modifier, net: NetSize = NetSize.REGULATION, target: TargetAccuracy.Box? = null) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ice = MaterialTheme.colorScheme.onSurfaceVariant
    val countColor = MaterialTheme.colorScheme.onSurfaceVariant
    val placed = shots.filter { it.netXIn != null && it.netYIn != null }
    // Room for misses: 30 in either side of a regulation net and 24 above it, scaled to this net.
    val w = net.widthIn; val h = net.heightIn
    val minX = -w * 5 / 12; val maxX = w * 17 / 12; val top = h * 1.5
    Canvas(modifier.fillMaxWidth().aspectRatio(((maxX - minX) / top).toFloat())) {
        fun x(inch: Double) = ((inch.coerceIn(minX + 2, maxX - 2) - minX) / (maxX - minX) * size.width).toFloat()
        fun y(up: Double) = (size.height - up.coerceIn(0.0, top - 2) / top * size.height * 0.94).toFloat() - size.height * 0.03f
        drawLine(ice, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), strokeWidth = 1.dp.toPx())
        for (f in listOf(1.0 / 3, 2.0 / 3)) {
            drawLine(grid, Offset(x(w * f), y(0.0)), Offset(x(w * f), y(h)), strokeWidth = 1.dp.toPx())
            drawLine(grid, Offset(x(0.0), y(h * f)), Offset(x(w), y(h * f)), strokeWidth = 1.dp.toPx())
        }
        // Goals per zone, faint, behind the dots.
        val paint = android.graphics.Paint().apply {
            textSize = 22.dp.toPx(); isAntiAlias = true; isFakeBoldText = true; textAlign = android.graphics.Paint.Align.CENTER
            color = android.graphics.Color.argb(70, (countColor.red * 255).toInt(), (countColor.green * 255).toInt(), (countColor.blue * 255).toInt())
        }
        for (col in 0..2) for (row in 0..2) {
            val n = placed.count { s ->
                s.call == ShotCall.GOAL && (s.netXIn!! / (w / 3)).toInt().coerceIn(0, 2) == col && (s.netYIn!! / (h / 3)).toInt().coerceIn(0, 2) == row
            }
            if (n > 0) drawContext.canvas.nativeCanvas.drawText("$n", x((col + 0.5) * w / 3), y(h - (row + 0.5) * h / 3) + paint.textSize / 3, paint)
        }
        val frame = Path().apply {
            moveTo(x(0.0), y(0.0)); lineTo(x(0.0), y(h)); lineTo(x(w), y(h)); lineTo(x(w), y(0.0))
        }
        // The target zone, unless it's the whole net.
        if (target != null && !(target.left <= 0 && target.top <= 0 && target.right >= w && target.bottom >= h)) {
            val tl = Offset(x(target.left), y(h - target.top))
            val zone = androidx.compose.ui.geometry.Size(x(target.right) - tl.x, y(h - target.bottom) - tl.y)
            drawRect(GoalColor.copy(alpha = 0.12f), tl, zone)
            drawRect(GoalColor, tl, zone, style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f))))
        }
        drawPath(frame, NetRed, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
        placed.forEach { s ->
            val at = Offset(x(s.netXIn!!), y(h - s.netYIn!!))
            val color = callColor(s.call)
            if (s.closeCall) {
                drawCircle(color, 6.dp.toPx(), at, style = Stroke(width = 2.dp.toPx()))
            } else {
                drawCircle(color, 6.dp.toPx(), at)
                drawCircle(Color.White.copy(alpha = 0.9f), 6.dp.toPx(), at, style = Stroke(width = 1.dp.toPx()))
            }
        }
    }
}

@Composable
fun NetChartLegend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("Goal" to GoalColor, "Post / bar" to IronColor, "Miss" to MissColor).forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(10.dp)) { drawCircle(color) }
                Spacer(Modifier.width(4.dp))
                Hint(label)
            }
        }
        Hint("○ close call")
    }
}

@Composable
fun ShootingResultScreen(id: Long, repo: Repository, onBack: () -> Unit, onDeleted: () -> Unit, onCompare: (Long, Long) -> Unit = { _, _ -> }) {
    class Loaded(val session: ShootingSession?, val result: ShootingResult?, val shots: List<ShotRecord>, val video: File?, val aspect: Float, val previous: ShootingSession? = null)
    val loaded by produceState<Loaded?>(null, id) {
        val s = repo.shootingSession(id)
        val r = s?.let { repo.shootingResult(it) }
        val video = s?.videoPath?.let { File(it) }?.takeIf { it.exists() }
        val aspect = video?.let { withContext(Dispatchers.IO) { loadStill(it, 0).aspect } } ?: 16f / 9f
        // Sessions saved before per-shot rows existed are rebuilt from what was heard.
        val shots = repo.shots(id).ifEmpty { ShotFusion.merge(r?.events.orEmpty(), emptyList(), false).map { it.toRecord(id, 0, 0) } }
        val previous = s?.let { cur ->
            repo.shootingSessions(cur.playerId).first().filter { it.createdAt < cur.createdAt }.maxByOrNull { it.createdAt }
        }
        value = Loaded(s, r, shots, video, aspect, previous)
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var showSound by remember { mutableStateOf(false) }
    LaunchedEffect(delete) { if (delete) { repo.deleteShootingSession(id); onDeleted() } }

    Screen(
        "Shooting results", onBack,
        actions = { TextButton(onClick = { if (confirmDelete) delete = true else confirmDelete = true }) { Text(if (confirmDelete) "Tap again to delete" else "Delete") } },
    ) {
        val l = loaded
        val s = l?.session
        val r = l?.result
        if (l == null || s == null || r == null) {
            Text(if (l == null) "Loading…" else "Session not found.")
            return@Screen
        }
        val tracked = s.goals != null
        val ctx = LocalContext.current
        val player = remember(l.video) {
            l.video?.let { v ->
                ExoPlayer.Builder(ctx).build().apply {
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(v)))
                    repeatMode = Player.REPEAT_MODE_OFF
                    prepare()
                }
            }
        }
        DisposableEffect(player) { onDispose { player?.release() } }
        fun seek(shot: ShotRecord) {
            val at = (shot.releaseMs ?: shot.impactMs ?: 0.0) - 500
            player?.seekTo(at.toLong().coerceAtLeast(0))
            player?.play()
        }

        Hint(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.createdAt)))
        SectionCard {
            if (tracked) {
                val onNet = (s.goals ?: 0) + s.posts
                val pct = if (s.shots > 0) (s.goals ?: 0) * 100.0 / s.shots else 0.0
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing((pct / 100).toFloat(), "${pct.roundToInt()}%", GoalColor, size = 96.dp, stroke = 8.dp, caption = "scored")
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Eyebrow("Shooting session", color = MaterialTheme.colorScheme.secondary)
                        Text(if (s.shots > 0) "${s.goals} of ${s.shots} in the net" else "No shots", style = MaterialTheme.typography.headlineSmall)
                        Hint("$onNet on or off the frame")
                    }
                }
                StatRow(
                    Triple("${s.goals}", "Goals", GoalColor),
                    Triple("${s.posts}", "Posts", IronColor),
                    Triple("${s.misses}", "Misses", MissColor),
                )
            } else {
                StatRow(
                    Triple("${s.shots}", "Shots", null),
                    Triple("${s.posts}", "Posts", IronColor),
                    Triple("${s.impacts}", "Impacts heard", null),
                )
            }
            StatRow(
                Triple(s.avgMph?.let { "${it.roundToInt()}" } ?: "–", "Avg mph", null),
                Triple(s.maxMph?.let { "${it.roundToInt()}" } ?: "–", "Top mph", null),
                Triple(r.cameraToNetFt?.let { "${it.roundToInt()} ft" } ?: "${s.distanceFt.roundToInt()} ft", if (r.cameraToNetFt != null) "Camera to net" else "Shot distance", null),
            )
        }
        l.previous?.let { p ->
            OutlinedButton(onClick = { onCompare(p.id, s.id) }, modifier = Modifier.fillMaxWidth()) {
                AppIcon(com.slapshot.app.R.drawable.ic_compare, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Compare with previous session")
            }
        }
        val acc = remember(s.id, l.shots) { repo.targetAccuracy(s, l.shots) }
        if (acc != null) TargetCard(acc, s.shotType)
        r.notes.forEach { Hint(it, color = MaterialTheme.colorScheme.tertiary) }
        if (!tracked) Hint("This session was timed from sound only. Turn on shot tracking in Settings to see goals, misses and where each shot went.")

        if (l.shots.any { it.netXIn != null }) {
            SectionCard("Where the shots went") {
                NetChart(l.shots, net = NetSize(r.netWidthIn, r.netHeightIn, NetSize.REGULATION.postIn), target = acc?.box)
                NetChartLegend()
                Hint("Seen from the shooter's side. Numbers count the goals in each third of the net.")
            }
        }

        val corners = NetCorners.decode(s.netCorners)
        if (player != null) {
            SectionCard("Replay") {
                NetVideo(player, l.aspect, corners, l.shots)
                Hint("Tap a shot below to jump to it. The line is the tracked path; the dot is where it crossed the goal line.")
            }
        }

        SectionCard("Shots") {
            l.shots.forEach { shot ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = player != null) { seek(shot) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Badge("${shot.number}", callColor(shot.call), sizeDp = 32)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(shot.describe(), fontWeight = FontWeight.SemiBold)
                        Hint(
                            listOfNotNull(
                                clock(shot.releaseMs ?: shot.impactMs ?: 0.0),
                                "close call".takeIf { shot.closeCall },
                                "rang off the iron".takeIf { shot.heardRing && shot.call == ShotCall.GOAL },
                                shot.releaseDistanceFt?.let { "from ${it.roundToInt()} ft" },
                            ).joinToString(" · "),
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(shot.mph?.let { "${it.roundToInt()} mph" } ?: "–", style = MaterialTheme.typography.titleMedium)
                        shot.mphSource?.let { Hint("by $it") }
                    }
                }
            }
            if (player == null) Hint("The video wasn't kept, so there's no replay. Turn on \"Keep videos\" in Settings.")
        }

        if (r.envelope.size >= 2) {
            TextButton(onClick = { showSound = !showSound }) { Text(if (showSound) "Hide sound timeline" else "Show sound timeline") }
            if (showSound) {
                AudioTimeline(r)
                Hint("Green = release, grey = impact, orange = post. Small ticks are other sounds that were heard.")
            }
        }
        Hint("Measured by ${s.detector}")
    }
}

/** How the set went against the target: on-target share, corner-weighted score, aim offset and scatter. */
@Composable
private fun TargetCard(acc: TargetAccuracy.Result, shotType: String?) {
    val type = ShotType.entries.firstOrNull { it.name == shotType }?.title()
    SectionCard("Target: ${acc.target.label}${type?.let { " · $it" } ?: ""}") {
        if (acc.judged == 0) {
            Hint("No shots could be placed against the target. Goals need shot tracking to know where they went in.")
            return@SectionCard
        }
        val bs = acc.biasSpread
        StatRow(
            Triple("${acc.hitPct}%", "On target · ${acc.hits} of ${acc.judged}", GoalColor),
            Triple("${(acc.weightedScore ?: 0.0).roundToInt()}", "Accuracy score", null),
        )
        if (bs != null) {
            StatRow(
                Triple("${bs.biasIn.roundToInt()}″", "Aim off by", null),
                Triple("${bs.spreadIn.roundToInt()}″", "Scatter", null),
            )
        }
        acc.tips.forEach { Text("• $it") }
        Hint(
            "In the target scores 1, in the net 0.4, off the iron 0.2, a miss 0; the average is scaled by how hard the target is (×${acc.target.difficulty})." +
                if (bs != null) " Aim off is how far the average shot lands from the target's centre; scatter is how spread out the shots are around their own average."
                else " Aim and scatter need at least ${TargetAccuracy.MIN_PLACED} placed shots.",
        )
    }
}

/** Replay with the net, each tracked path and a tag for the shot that just happened. */
@Composable
private fun NetVideo(player: ExoPlayer, aspect: Float, corners: NetCorners?, shots: List<ShotRecord>) {
    var positionMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) { while (true) withFrameNanos { positionMs = player.currentPosition } }
    val paths = remember(shots) { shots.associate { it.number to (decodePts(it.path) to decodePts(it.impactPoint).firstOrNull()) } }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.heightIn(max = 520.dp).aspectRatio(aspect.coerceIn(0.3f, 3f))) {
            AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                fun o(p: Pt) = Offset((p.x * size.width).toFloat(), (p.y * size.height).toFloat())
                corners?.let { drawNet(it) }
                // The shot in flight, or the one that just landed (shown for 2 s).
                val current = shots.lastOrNull { s ->
                    val from = s.releaseMs ?: s.impactMs ?: return@lastOrNull false
                    val until = (s.impactMs ?: from) + 2_000
                    positionMs >= from - 100 && positionMs < until
                }
                shots.forEach { s ->
                    val (pts, impact) = paths[s.number] ?: return@forEach
                    val color = callColor(s.call)
                    val isCurrent = s.number == current?.number
                    if (pts.size >= 2) {
                        val line = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(o(p).x, o(p).y) else lineTo(o(p).x, o(p).y) } }
                        drawPath(
                            line, color.copy(alpha = if (isCurrent) 1f else 0.35f),
                            style = Stroke(
                                width = (if (isCurrent) 3 else 1.5f).toFloat().dp.toPx(), cap = StrokeCap.Round,
                                pathEffect = if (isCurrent) null else PathEffect.dashPathEffect(floatArrayOf(10f, 10f)),
                            ),
                        )
                    }
                    impact?.let {
                        drawCircle(color.copy(alpha = if (isCurrent) 1f else 0.6f), (if (isCurrent) 7 else 4).dp.toPx(), o(it))
                        if (isCurrent) drawCircle(Color.White, 7.dp.toPx(), o(it), style = Stroke(width = 1.5.dp.toPx()))
                    }
                }
                if (current == null) return@Canvas
                val text = "#${current.number} ${current.describe()}" + (current.mph?.let { " · ${it.roundToInt()} mph" } ?: "")
                val paint = android.graphics.Paint().apply {
                    textSize = 18.dp.toPx()
                    isAntiAlias = true
                    isFakeBoldText = true
                    color = android.graphics.Color.WHITE
                    setShadowLayer(6f, 0f, 0f, android.graphics.Color.BLACK)
                }
                val anchor = corners?.tr ?: Pt(0.6, 0.1)
                drawContext.canvas.nativeCanvas.drawText(
                    text,
                    (anchor.x * size.width).toFloat().coerceAtMost(size.width - paint.measureText(text) - 8f).coerceAtLeast(8f),
                    ((anchor.y * size.height).toFloat() - 12.dp.toPx()).coerceAtLeast(24.dp.toPx()),
                    paint,
                )
            }
        }
    }
}

/** Loudness over time with detected sounds and shots marked. */
@Composable
private fun AudioTimeline(r: ShootingResult) {
    val line = MaterialTheme.colorScheme.primary
    val tick = MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val n = r.envelope.size
        if (n < 2) return@Canvas
        val totalMs = n * 10.0
        fun x(ms: Double) = (ms / totalMs * size.width).toFloat()
        val path = Path()
        r.envelope.forEachIndexed { i, v ->
            val px = i.toFloat() / (n - 1) * size.width
            val py = size.height - v / 100f * size.height
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        drawPath(path, line, style = Stroke(width = 1.dp.toPx()))
        r.onsets.forEach { o -> drawLine(tick, Offset(x(o.timeMs), size.height - 8.dp.toPx()), Offset(x(o.timeMs), size.height), strokeWidth = 1.dp.toPx()) }
        r.events.forEach { e ->
            e.releaseMs?.let { drawLine(GoalColor, Offset(x(it), 0f), Offset(x(it), size.height), strokeWidth = 2.dp.toPx()) }
            e.impactMs?.let { drawLine((if (e.outcome == ShotOutcome.POST) IronColor else UnknownColor), Offset(x(it), 0f), Offset(x(it), size.height), strokeWidth = 2.dp.toPx()) }
        }
    }
}
