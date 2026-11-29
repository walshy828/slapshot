package com.slapshot.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.slapshot.app.R
import kotlinx.coroutines.flow.first
import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.ai.Rubric
import com.slapshot.app.data.AiClip
import com.slapshot.app.data.NetSize
import com.slapshot.app.data.Surface
import com.slapshot.app.data.AnalysisMode
import com.slapshot.app.data.CategoryScore
import com.slapshot.app.data.Player
import com.slapshot.app.data.Prefs
import com.slapshot.app.data.Recommendation
import com.slapshot.app.data.Repository
import com.slapshot.app.data.Session
import com.slapshot.app.data.ShootingSession
import com.slapshot.app.data.ShotType
import com.slapshot.app.pose.PoseSummary
import com.slapshot.app.pose.SavedTrack
import com.slapshot.app.shoot.VisionClient
import com.slapshot.app.stats.ShootingInsights
import com.slapshot.app.stats.Target
import com.slapshot.app.stats.TargetAccuracy
import com.slapshot.app.stats.TrendDirection
import com.slapshot.app.stats.trendOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil
import kotlin.math.roundToInt

internal fun formatDate(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

/** Categories scoring below this get a visual guide even when no recommendation targets them. */
private const val WEAK_SCORE = 6.0

internal fun ShotType.title() = name.lowercase().replaceFirstChar { it.uppercase() }

/** "12 shots · 58% scored · 61 mph avg", or the sound-only equivalent. */
internal fun ShootingSession.headline(): String = listOfNotNull(
    "$shots shots",
    goals?.let { g -> if (shots > 0) "${(g * 100.0 / shots).roundToInt()}% scored" else null } ?: "$posts posts",
    avgMph?.let { "${it.roundToInt()} mph avg" },
).joinToString(" · ")

@Composable
fun AnalyzingScreen(
    state: AnalysisState,
    onDone: (Long) -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    LaunchedEffect(state) { if (state is AnalysisState.Done) onDone(state.sessionId) }
    Screen(if (state is AnalysisState.Failed) "Couldn't finish" else "Analyzing", scroll = false) {
        Column(
            Modifier.fillMaxSize().padding(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                is AnalysisState.Failed -> {
                    EmptyState(R.drawable.ic_close, "Off the post", state.message)
                    Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Discard clip") }
                }
                else -> {
                    PuckSpinner()
                    Text(
                        (state as? AnalysisState.Running)?.message ?: "Working…",
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                    Hint("Breaking down the tape. This usually takes under a minute.", Modifier.padding(horizontal = 24.dp))
                    OutlinedButton(onClick = onCancel) { Text("Cancel") }
                }
            }
        }
    }
}

/** A puck circling inside a faceoff ring while work runs. */
@Composable
private fun PuckSpinner() {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(
        0f, 360f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing)),
        label = "angle",
    )
    val ring = MaterialTheme.colorScheme.outlineVariant
    val ice = MaterialTheme.colorScheme.primary
    val puck = MaterialTheme.colorScheme.onSurface
    androidx.compose.foundation.Canvas(Modifier.size(140.dp)) {
        val r = size.minDimension / 2 - 12.dp.toPx()
        val c = center
        drawCircle(ring, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
        drawCircle(RedLine.copy(alpha = 0.8f), 6.dp.toPx(), c)
        drawArc(
            androidx.compose.ui.graphics.Brush.sweepGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, ice), c),
            angle - 100f, 100f, false,
            topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2, r * 2),
            style = androidx.compose.ui.graphics.drawscope.Stroke(5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round),
        )
        val rad = Math.toRadians(angle.toDouble())
        val p = androidx.compose.ui.geometry.Offset(c.x + (r * kotlin.math.cos(rad)).toFloat(), c.y + (r * kotlin.math.sin(rad)).toFloat())
        drawCircle(puck, 9.dp.toPx(), p)
        drawCircle(ice, 9.dp.toPx(), p, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
    }
}

@Composable
fun ReportScreen(sessionId: Long, repo: Repository, onBack: () -> Unit, onDeleted: () -> Unit, onCompare: (Long, Long) -> Unit = { _, _ -> }) {
    data class Loaded(
        val session: Session?,
        val scores: List<CategoryScore>,
        val recs: List<Recommendation>,
        val player: Player? = null,
        val pose: PoseSummary? = null,
        val track: SavedTrack? = null,
        val previous: Session? = null,
    )
    val loaded by produceState<Loaded?>(null, sessionId) {
        val s = repo.session(sessionId)
        value = Loaded(
            s, repo.scores(sessionId), repo.recommendations(sessionId),
            player = s?.let { repo.player(it.playerId) },
            pose = s?.let { repo.poseSummary(it) },
            track = s?.posePath?.let { path -> withContext(Dispatchers.IO) { File(path).takeIf { it.exists() }?.let(SavedTrack::read) } },
            previous = s?.let { cur ->
                repo.sessions(cur.playerId).first().filter { it.shotType == cur.shotType && it.createdAt < cur.createdAt }.maxByOrNull { it.createdAt }
            },
        )
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    LaunchedEffect(delete) { if (delete) { repo.deleteSession(sessionId); onDeleted() } }

    Screen(
        "Technique report", onBack,
        actions = { TextButton(onClick = { if (confirmDelete) delete = true else confirmDelete = true }) { Text(if (confirmDelete) "Tap again to delete" else "Delete") } },
    ) {
        val l = loaded
        val s = l?.session
        if (l == null || s == null) {
            Text(if (l == null) "Loading…" else "Report not found.")
            return@Screen
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScoreRing((s.overallScore / 10).toFloat(), "%.1f".format(s.overallScore), scoreColor(s.overallScore), size = 108.dp, stroke = 9.dp, caption = "/ 10")
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Eyebrow("${s.shotType.title()} shot", color = MaterialTheme.colorScheme.primary)
                    Text(scoreVerdict(s.overallScore), style = MaterialTheme.typography.headlineSmall)
                    Hint(formatDate(s.createdAt) + if (s.shotsDetected > 0) " · ${s.shotsDetected} shots" else "")
                    l.previous?.let { p ->
                        val d = s.overallScore - p.overallScore
                        Pill(
                            "%+.1f vs last %s".format(d, s.shotType.title().lowercase()),
                            if (d > 0.2) GoalColor else if (d < -0.2) MissColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(s.summary)
            l.previous?.let { p ->
                OutlinedButton(onClick = { onCompare(p.id, s.id) }, modifier = Modifier.fillMaxWidth()) {
                    AppIcon(R.drawable.ic_compare, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Compare with previous ${s.shotType.title().lowercase()} check")
                }
            }
        }

        if (l.recs.isNotEmpty()) {
            SectionCard("What to work on") {
                l.recs.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(verticalAlignment = Alignment.Top) {
                        Badge("${r.priority}", sizeDp = 28)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(r.text, fontWeight = FontWeight.SemiBold)
                            if (r.drill.isNotBlank()) Text("Drill: ${r.drill}", style = MaterialTheme.typography.bodyMedium)
                            if (r.categoryKey.isNotBlank()) ReferenceToggle(r.categoryKey, s.shotType, startOpen = r.priority == 1)
                        }
                    }
                }
            }
        }

        SectionCard("Scores") {
            val covered = l.recs.map { it.categoryKey }.toSet()
            l.scores.sortedBy { Rubric.categories.indexOfFirst { c -> c.key == it.category } }.forEach {
                ScoreBar(Rubric.label(it.category), it.score, it.note)
                if (it.score < WEAK_SCORE && it.category !in covered) ReferenceToggle(it.category, s.shotType)
            }
        }

        l.pose?.let { SectionCard { BodyAnglesSection(it, s.shotType) } }

        if (s.strengths.isNotBlank() || s.weaknesses.isNotBlank()) {
            SectionCard {
                if (s.strengths.isNotBlank()) {
                    Text("Doing well", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = GoalColor)
                    s.strengths.lines().forEach { Text("• $it") }
                }
                if (s.weaknesses.isNotBlank()) {
                    Text("Needs work", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = IronColor)
                    s.weaknesses.lines().forEach { Text("• $it") }
                }
            }
        }

        s.videoPath?.let { path -> File(path).takeIf { it.exists() } }?.let { video ->
            SectionCard("Replay") {
                val track = l.track
                val shoots = l.player?.shoots
                if (track != null && shoots != null) {
                    PoseVideoPlayer(video, track, shoots, Modifier.fillMaxWidth())
                } else {
                    VideoPlayer(video, Modifier.fillMaxWidth().height(240.dp))
                }
            }
        }
        Hint("Scored by ${s.model} · rubric v${s.rubricVersion}")
    }
}

private fun scoreVerdict(score: Double) = when {
    score >= 8.5 -> "Top shelf"
    score >= 7.5 -> "Game ready"
    score >= 6.0 -> "Solid base"
    score >= 4.5 -> "Getting there"
    else -> "Back to basics"
}

/** Technique and shooting trends for one player, switched with a segmented control. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ProgressContent(player: Player, repo: Repository) {
    var shootingTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Technique", "Shooting").forEachIndexed { i, label ->
            SegmentedButton(
                selected = shootingTab == (i == 1), onClick = { shootingTab = i == 1 },
                shape = SegmentedButtonDefaults.itemShape(i, 2), colors = segmentColors(),
            ) { Text(label) }
        }
    }
    if (shootingTab) ShootingProgress(player, repo) else TechniqueProgress(player, repo)
}

@Composable
private fun TrendHeader(trend: TrendDirection, detail: String) {
    val color = when (trend) {
        TrendDirection.IMPROVING -> GoalColor
        TrendDirection.DECLINING -> MissColor
        else -> MaterialTheme.colorScheme.onSurface
    }
    Text(trend.label, style = MaterialTheme.typography.headlineSmall, color = color)
    Hint(detail)
}

@Composable
private fun TechniqueProgress(player: Player, repo: Repository) {
    val sessions by repo.sessions(player.id).collectAsState(initial = emptyList())
    val allScores by repo.scoresForPlayer(player.id).collectAsState(initial = emptyList())
    var type by remember { mutableStateOf<ShotType?>(null) }
    var categoryKey by remember { mutableStateOf<String?>(null) } // null = overall

    val activeType = type ?: sessions.firstOrNull()?.shotType ?: ShotType.WRIST
    val chrono = sessions.filter { it.shotType == activeType }.sortedBy { it.createdAt }
    val byKey = remember(allScores) { allScores.groupBy { it.sessionId } }
    fun valueOf(s: Session, key: String?): Double? =
        if (key == null) s.overallScore else byKey[s.id]?.firstOrNull { it.category == key }?.score
    val series = chrono.mapNotNull { valueOf(it, categoryKey) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShotType.entries.forEach { FilterChip(activeType == it, { type = it }, { Text(it.title()) }) }
    }
    if (chrono.isEmpty()) {
        SectionCard {
            Text("No ${activeType.title().lowercase()} sessions yet", fontWeight = FontWeight.SemiBold)
            Hint("Record a technique check from the Rink tab.")
        }
        return
    }
    SectionCard {
        TrendHeader(trendOf(series), "${chrono.size} sessions · latest %.1f · best %.1f".format(series.lastOrNull() ?: 0.0, series.maxOrNull() ?: 0.0))
        LineChart(series)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(categoryKey == null, { categoryKey = null }, { Text("Overall") })
            Rubric.categories.forEach { c -> FilterChip(categoryKey == c.key, { categoryKey = c.key }, { Text(c.label) }) }
        }
        Hint("Scores compare only within the same shot type and scoring mode: on-device sessions score only stance, weight transfer and rotation.")
    }
    if (chrono.size >= 2) {
        SectionCard("Change since the first session") {
            Rubric.categories.forEach { c ->
                val first = valueOf(chrono.first(), c.key)
                val last = valueOf(chrono.last(), c.key)
                if (first != null && last != null) {
                    val delta = last - first
                    Row(Modifier.fillMaxWidth()) {
                        Text(c.label, Modifier.weight(1f))
                        Text(
                            "%+.1f".format(delta), fontWeight = FontWeight.SemiBold,
                            color = if (delta > 0.2) GoalColor else if (delta < -0.2) MissColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShootingProgress(player: Player, repo: Repository) {
    val sessions by repo.shootingSessions(player.id).collectAsState(initial = emptyList())
    val shots by repo.shotsForPlayer(player.id).collectAsState(initial = emptyList())
    val chrono = sessions.sortedBy { it.createdAt }
    val tracked = chrono.filter { it.goals != null && it.shots > 0 }

    if (chrono.isEmpty()) {
        SectionCard {
            Text("No shooting sessions yet", fontWeight = FontWeight.SemiBold)
            Hint("Start a shooting session from the Rink tab.")
        }
        return
    }
    // Charts and patterns use the net from the latest session; most players shoot at one net.
    val net = remember(chrono.lastOrNull()?.id) { repo.netSize(chrono.lastOrNull()) }
    val summary = remember(shots, net) { ShootingInsights.summarize(shots, net) }

    // Sessions with a target, scored against it; pooled numbers use the last 10 of them.
    val targeted = remember(chrono, shots) {
        val bySession = shots.groupBy { it.sessionId }
        chrono.mapNotNull { s ->
            val t = Target.of(s.target) ?: return@mapNotNull null
            Triple(t, repo.netSize(s), bySession[s.id].orEmpty())
        }
    }
    val targetScores = remember(targeted) {
        targeted.mapNotNull { (t, n, sh) -> TargetAccuracy.session(sh, t, n).weightedScore }
    }
    if (targetScores.isNotEmpty()) {
        val pooled = remember(targeted) { TargetAccuracy.pooled(targeted.takeLast(10)) }
        SectionCard("On target") {
            TrendHeader(
                trendOf(targetScores, threshold = 5.0),
                "${targetScores.size} targeted sessions · latest ${targetScores.last().roundToInt()} · best ${targetScores.max().roundToInt()}",
            )
            LineChart(targetScores, max = 100.0)
            Hint("Accuracy score per session that had a target, where corners count for more. The top of the chart is 100.")
            pooled.hitPct?.let { pct ->
                Hint(
                    "Last 10 targeted sessions: ${pooled.hits} of ${pooled.judged} shots on target ($pct%)" +
                        (pooled.biasSpread?.let { " · aim off by ${it.biasIn.roundToInt()}″ · scatter ${it.spreadIn.roundToInt()}″" } ?: "") + ".",
                )
            }
            pooled.tips.forEach { Text("• $it") }
        }
    }

    if (tracked.isNotEmpty()) {
        val pct = tracked.map { it.goals!! * 100.0 / it.shots }
        SectionCard("Accuracy") {
            TrendHeader(trendOf(pct, threshold = 5.0), "${tracked.size} tracked sessions · latest ${pct.last().roundToInt()}% · best ${pct.max().roundToInt()}% scored")
            LineChart(pct, max = 100.0)
            Hint("Share of shots that went in, per session. The top of the chart is 100%.")
        }
    } else {
        SectionCard("Accuracy") {
            Hint("Goals, misses and placement need shot tracking. Set it up in Settings, then record a session.")
        }
    }

    val speeds = chrono.mapNotNull { it.avgMph }
    if (speeds.isNotEmpty()) {
        val top = ceil((chrono.mapNotNull { it.maxMph }.maxOrNull() ?: speeds.max()) / 10.0) * 10.0
        SectionCard("Shot speed") {
            TrendHeader(trendOf(speeds, threshold = 1.5), "latest %.0f mph avg · fastest shot %.0f mph".format(speeds.last(), chrono.mapNotNull { it.maxMph }.maxOrNull() ?: speeds.max()))
            LineChart(speeds, max = top)
            Hint("Average speed per session. The top of the chart is ${top.roundToInt()} mph.")
        }
    }

    val recent = shots.takeLast(150)
    if (recent.any { it.netXIn != null }) {
        SectionCard("Where the shots go") {
            NetChart(recent, net = net)
            NetChartLegend()
            Hint("The latest ${recent.size} shots, seen from the shooter's side.")
        }
    }

    if (summary.tracked > 0) {
        SectionCard("What to work on") {
            if (summary.tips.isEmpty()) {
                Hint(
                    if (summary.tracked < ShootingInsights.MIN_SHOTS) "Patterns show up after about ${ShootingInsights.MIN_SHOTS} tracked shots; ${summary.tracked} so far."
                    else "No clear pattern in the misses yet. Keep shooting.",
                )
            } else {
                summary.tips.forEach { Text("• $it") }
            }
        }
    }
}

@Composable
fun SettingsScreen(prefs: Prefs, onBack: (() -> Unit)?, insets: androidx.compose.foundation.layout.WindowInsets = androidx.compose.material3.ScaffoldDefaults.contentWindowInsets) {
    var keep by remember { mutableStateOf(prefs.keepVideos) }
    var key by remember { mutableStateOf(prefs.apiKeyOverride) }
    var model by remember { mutableStateOf(prefs.model) }
    var mode by remember { mutableStateOf(prefs.analysisMode) }
    var clip by remember { mutableStateOf(prefs.aiClip) }
    var fps by remember { mutableStateOf(prefs.aiFps) }
    var visionUrl by remember { mutableStateOf(prefs.visionUrl) }
    var visionKey by remember { mutableStateOf(prefs.visionKey) }
    var visionStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Screen("Settings", onBack, insets = insets) {
        WhereYouShoot(prefs)

        SectionCard("Shot tracking") {
            Hint(
                "Goals, misses, placement and tracked speed for shooting sessions. Runs on the SlapShot vision service on your own " +
                    "computer or home server; clips go there and nowhere else. Leave the address blank for sound-only sessions.",
            )
            OutlinedTextField(
                visionUrl, { visionUrl = it; prefs.visionUrl = it; visionStatus = null },
                label = { Text("Service address") }, placeholder = { Text("192.168.1.20:8000") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            )
            OutlinedTextField(
                visionKey, { visionKey = it; prefs.visionKey = it; visionStatus = null },
                label = { Text("API key (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    enabled = visionUrl.isNotBlank() && !testing,
                    onClick = {
                        testing = true
                        scope.launch {
                            visionStatus = try {
                                true to "Connected (${VisionClient(visionUrl, visionKey).health()})"
                            } catch (e: AnalysisException) {
                                false to (e.message ?: "Couldn't connect.")
                            }
                            testing = false
                        }
                    },
                ) { Text(if (testing) "Testing…" else "Test connection") }
                Box(Modifier.weight(1f)) {
                    visionStatus?.let { (ok, text) -> Hint(text, color = if (ok) GoalColor else MaterialTheme.colorScheme.error) }
                }
            }
        }

        SectionCard("Technique review") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnalysisMode.entries.forEach { FilterChip(mode == it, { mode = it; prefs.analysisMode = it }, { Text(it.label) }) }
            }
            Hint(mode.detail)
            if (mode == AnalysisMode.AI) {
                Text("Video sent to AI", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiClip.entries.forEach { FilterChip(clip == it, { clip = it; prefs.aiClip = it }, { Text(it.label) }) }
                }
                Hint(clip.detail)
                Text("AI frame rate", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Prefs.AI_FPS_CHOICES.forEach { f -> FilterChip(fps == f, { fps = f; prefs.aiFps = f }, { Text("$f fps") }) }
                }
                val seconds = if (clip == AiClip.SHOTS) 6 else 30
                Hint(
                    "About ${seconds * fps} frames for a typical 3-shot, 30-second recording. Cost scales with frames. " +
                        "Body angles are measured on the phone at 20 fps either way, so 4 fps is usually enough for the AI.",
                )
                OutlinedTextField(model, { model = it; prefs.model = it }, label = { Text("Gemini model") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(
                    key, { key = it; prefs.apiKeyOverride = it },
                    label = { Text("Gemini API key (overrides build key)") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                )
                Hint("The key is stored unencrypted on this device. For personal sideloading only.")
            }
        }

        SectionCard("Videos") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep videos on this device")
                    Hint("Off: videos are deleted after analysis. Keep them to replay shots with the skeleton, net and puck paths drawn on.")
                }
                Switch(keep, { keep = it; prefs.keepVideos = it })
            }
        }
    }
}


/** Surface and net size: most sessions are off-ice at home, at a net that often isn't regulation size. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhereYouShoot(prefs: Prefs) {
    var surface by remember { mutableStateOf(prefs.surface) }
    var net by remember { mutableStateOf(prefs.netSize) }
    var width by remember { mutableStateOf(net.widthIn.inches()) }
    var height by remember { mutableStateOf(net.heightIn.inches()) }
    var post by remember { mutableStateOf(net.postIn.inches()) }
    fun typed() = NetSize(width.toDoubleOrNull() ?: -1.0, height.toDoubleOrNull() ?: -1.0, post.toDoubleOrNull() ?: -1.0)
    fun pick(n: NetSize) {
        net = n; prefs.netSize = n
        width = n.widthIn.inches(); height = n.heightIn.inches(); post = n.postIn.inches()
    }

    SectionCard("Where you shoot") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface.entries.forEach { FilterChip(surface == it, { surface = it; prefs.surface = it }, { Text(it.label) }) }
        }
        Hint(
            if (surface.offIce) "Technique reviews judge your stance and weight transfer as off-ice shooting in shoes, and suggest drills that fit at home."
            else "Technique reviews judge you as skating on ice.",
        )
        Text("Your net", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NetSize.PRESETS.forEach { (label, n) -> FilterChip(net == n, { pick(n) }, { Text(label) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable
            fun field(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
                value, { onChange(it); typed().takeIf { t -> t.valid }?.let { t -> net = t; prefs.netSize = t } },
                label = { Text(label) }, singleLine = true, modifier = Modifier.weight(1f),
                isError = !typed().valid, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            field(width, "Width (in)") { width = it }
            field(height, "Height (in)") { height = it }
            field(post, "Posts (in)") { post = it }
        }
        Hint(
            "Measure the inside of the opening, post to post and floor to crossbar. Shot tracking works out distance, speed and " +
                "placement from this size, so a wrong size throws them all off.",
        )
    }
}

private fun Double.inches() = if (this % 1.0 == 0.0) toInt().toString() else "%.3f".format(java.util.Locale.US, this).trimEnd('0').trimEnd('.')
