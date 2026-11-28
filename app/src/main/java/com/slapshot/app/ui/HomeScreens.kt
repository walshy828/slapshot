@file:OptIn(ExperimentalMaterial3Api::class)

package com.slapshot.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.slapshot.app.R
import com.slapshot.app.data.Player
import com.slapshot.app.data.Prefs
import com.slapshot.app.data.Recommendation
import com.slapshot.app.data.Repository
import com.slapshot.app.data.Session
import com.slapshot.app.data.ShootingSession
import com.slapshot.app.data.ShotType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

enum class Tab(val label: String, @DrawableRes val icon: Int) {
    HOME("Rink", R.drawable.ic_rink),
    HISTORY("History", R.drawable.ic_history),
    PROGRESS("Progress", R.drawable.ic_progress),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/** Kind of session, as used in compare routes. */
enum class SessionKind { TECHNIQUE, SHOOTING }

/** Everything the tabs can ask the app to do. */
class ShellActions(
    val onSelectPlayer: (Player) -> Unit,
    val onAddPlayer: () -> Unit,
    val onEditPlayer: (Player) -> Unit,
    val onRecord: (ShotType) -> Unit,
    val onShootingSession: () -> Unit,
    val onOpenSession: (Long) -> Unit,
    val onOpenShooting: (Long) -> Unit,
    val onCompare: (SessionKind, Long, Long) -> Unit,
)

@Composable
fun MainShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    players: List<Player>,
    active: Player?,
    repo: Repository,
    prefs: Prefs,
    actions: ShellActions,
) {
    var rosterOpen by remember { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { onTab(t) },
                        icon = { AppIcon(t.icon, null) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                tab == Tab.SETTINGS -> SettingsScreen(prefs, onBack = null, insets = WindowInsets(0))
                active == null -> NoPlayer(actions.onAddPlayer)
                tab == Tab.HOME -> HomeTab(active, repo, prefs.trackingOn, onRoster = { rosterOpen = true }, onSeeAll = { onTab(Tab.HISTORY) }, actions = actions)
                tab == Tab.HISTORY -> HistoryTab(active, repo, onRoster = { rosterOpen = true }, actions = actions)
                tab == Tab.PROGRESS -> ProgressTab(active, repo, onRoster = { rosterOpen = true })
            }
        }
    }
    if (rosterOpen) {
        RosterSheet(
            players, active,
            onDismiss = { rosterOpen = false },
            onSelect = { rosterOpen = false; actions.onSelectPlayer(it) },
            onEdit = { rosterOpen = false; actions.onEditPlayer(it) },
            onAdd = { rosterOpen = false; actions.onAddPlayer() },
        )
    }
}

@Composable
private fun NoPlayer(onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().widthIn(max = MaxContentWidth).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Wordmark(sizeSp = 24, onDark = false)
        HeroPanel(Modifier.fillMaxWidth()) {
            EmptyState(
                R.drawable.ic_stick, "Build your roster",
                "Add a player to start checking technique, tracking shots and watching progress.",
                action = {
                    Button(onClick = onAdd, colors = ButtonDefaults.buttonColors(containerColor = RedLine, contentColor = Color.White)) {
                        AppIcon(R.drawable.ic_add, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Add your first player")
                    }
                },
            )
        }
    }
}

/** Header chip showing the active player; tapping it opens the roster. */
@Composable
fun PlayerSwitcher(player: Player, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            JerseyAvatar(player.name, player.id, size = 28.dp)
            Spacer(Modifier.width(6.dp))
            Text(player.name.substringBefore(' '), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            AppIcon(R.drawable.ic_chevron_down, null, size = 16.dp)
        }
    }
}

@Composable
private fun RosterSheet(
    players: List<Player>, active: Player?,
    onDismiss: () -> Unit, onSelect: (Player) -> Unit, onEdit: (Player) -> Unit, onAdd: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle("Roster")
            players.forEach { p ->
                val selected = p.id == active?.id
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable { onSelect(p) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    JerseyAvatar(p.name, p.id, size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        Hint(p.details())
                    }
                    if (selected) AppIcon(R.drawable.ic_check, "Active", tint = MaterialTheme.colorScheme.primary)
                    IconButton(onClick = { onEdit(p) }) { AppIcon(R.drawable.ic_edit, "Edit ${p.name}", size = 20.dp) }
                }
            }
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                AppIcon(R.drawable.ic_add, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Add player")
            }
        }
    }
}

internal fun Player.details() = "${level.label} · ${position.name.lowercase()} · shoots ${shoots.name.lowercase()}"

/** One row of an activity list: a technique check or a shooting session. */
internal sealed interface Activity {
    val at: Long
    val id: Long
    val kind: SessionKind

    data class Technique(val session: Session) : Activity {
        override val at get() = session.createdAt
        override val id get() = session.id
        override val kind get() = SessionKind.TECHNIQUE
    }

    data class Shooting(val session: ShootingSession) : Activity {
        override val at get() = session.createdAt
        override val id get() = session.id
        override val kind get() = SessionKind.SHOOTING
    }
}

internal fun ShootingSession.accuracy(): Double? = goals?.let { g -> if (shots > 0) g * 100.0 / shots else null }

@Composable
internal fun ActivityRow(a: Activity, onClick: () -> Unit, selected: Boolean? = null) {
    val border = if (selected == true) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    Card(
        onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, border = border,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            when (a) {
                is Activity.Technique -> ScoreRing((a.session.overallScore / 10).toFloat(), "%.1f".format(a.session.overallScore), scoreColor(a.session.overallScore), size = 52.dp, stroke = 5.dp)
                is Activity.Shooting -> {
                    val acc = a.session.accuracy()
                    if (acc != null) ScoreRing((acc / 100).toFloat(), "${acc.roundToInt()}%", GoalColor, size = 52.dp, stroke = 5.dp)
                    else Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        AppIcon(R.drawable.ic_net, null, tint = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                when (a) {
                    is Activity.Technique -> {
                        Eyebrow("Technique · ${a.session.shotType.title()}", color = MaterialTheme.colorScheme.primary)
                        Text(a.session.summary.ifBlank { "Technique check" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(shortDate(a.at) + if (a.session.shotsDetected > 0) " · ${a.session.shotsDetected} shots" else "")
                    }
                    is Activity.Shooting -> {
                        Eyebrow("Shooting session", color = MaterialTheme.colorScheme.secondary)
                        Text(a.session.headline(), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Hint(shortDate(a.at) + (a.session.goals?.let { " · $it goals" } ?: " · sound only"))
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            when (selected) {
                null -> AppIcon(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp)
                true -> Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_check, null, tint = MaterialTheme.colorScheme.onPrimary, size = 16.dp)
                }
                false -> Box(Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
            }
        }
    }
}

private fun shortDate(ms: Long): String = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.getDefault()).format(ms)

/** Technique and shooting sessions for a player, newest first. */
@Composable
internal fun rememberActivity(player: Player, repo: Repository): Triple<List<Session>, List<ShootingSession>, List<Activity>> {
    val sessions by repo.sessions(player.id).collectAsState(initial = emptyList())
    val shooting by repo.shootingSessions(player.id).collectAsState(initial = emptyList())
    val all = remember(sessions, shooting) {
        (sessions.map { Activity.Technique(it) } + shooting.map { Activity.Shooting(it) }).sortedByDescending { it.at }
    }
    return Triple(sessions, shooting, all)
}

@Composable
private fun HomeTab(player: Player, repo: Repository, trackingOn: Boolean, onRoster: () -> Unit, onSeeAll: () -> Unit, actions: ShellActions) {
    val (sessions, shooting, activity) = rememberActivity(player, repo)
    var shotType by rememberSaveable { mutableStateOf(ShotType.WRIST) }
    val latest = sessions.firstOrNull()
    var focus by remember(latest?.id) { mutableStateOf<Recommendation?>(null) }
    androidx.compose.runtime.LaunchedEffect(latest?.id) { focus = latest?.let { repo.recommendations(it.id).firstOrNull() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
    Column(
        Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandMark(size = 32.dp)
            Spacer(Modifier.width(8.dp))
            Wordmark(sizeSp = 22, onDark = false)
            Spacer(Modifier.weight(1f))
            PlayerSwitcher(player, onRoster)
        }

        // Hero: who's shooting and where they stand.
        HeroPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    JerseyAvatar(player.name, player.id, size = 64.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Eyebrow(greeting(), color = Color(0xFF9FB4CC))
                        Text(player.name, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(player.details(), color = Color(0xFFB7C8DB), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val acc = shooting.firstOrNull { it.accuracy() != null }?.accuracy()
                val top = shooting.mapNotNull { it.maxMph }.maxOrNull()
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x22FFFFFF)).padding(vertical = 12.dp)) {
                    HeroStat(latest?.let { "%.1f".format(it.overallScore) } ?: "–", "Last score", Modifier.weight(1f))
                    HeroStat(acc?.let { "${it.roundToInt()}%" } ?: "–", "Accuracy", Modifier.weight(1f))
                    HeroStat(top?.let { "${it.roundToInt()}" } ?: "–", "Top mph", Modifier.weight(1f))
                    HeroStat("${activity.size}", "Sessions", Modifier.weight(1f))
                }
                if (player.goal.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(R.drawable.ic_target, null, tint = IceBlue, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Goal: ${player.goal}", color = Color(0xFFCFE3F5), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                }
            }
        }

        SectionTitle("Hit the ice")
        ActionCard(
            R.drawable.ic_stick, "Technique check", "Film from the side. Get your form scored and the drills to fix it.",
            accent = MaterialTheme.colorScheme.primary,
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ShotType.entries.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = shotType == t, onClick = { shotType = t },
                        shape = SegmentedButtonDefaults.itemShape(i, ShotType.entries.size), colors = segmentColors(),
                    ) { Text(t.title()) }
                }
            }
            Button(onClick = { actions.onRecord(shotType) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                AppIcon(R.drawable.ic_video, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Record ${shotType.title().lowercase()} shots")
            }
        }
        ActionCard(
            R.drawable.ic_net, "Shooting session",
            if (trackingOn) "Film from behind. Every shot called goal, post or miss, with placement and speed."
            else "Film from behind. Counts shots, hears posts and times shot speed from sound.",
            accent = MaterialTheme.colorScheme.secondary,
        ) {
            Button(
                onClick = actions.onShootingSession, modifier = Modifier.fillMaxWidth().height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary),
            ) { AppIcon(R.drawable.ic_target, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Start a shooting session") }
        }

        val f = focus
        if (f != null && latest != null) {
            SectionCard(onClick = { actions.onOpenSession(latest.id) }, container = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(R.drawable.ic_target, null, tint = MaterialTheme.colorScheme.primary, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Eyebrow("Current focus", color = MaterialTheme.colorScheme.primary)
                }
                Text(f.text, style = MaterialTheme.typography.titleMedium)
                if (f.drill.isNotBlank()) Hint("Drill: ${f.drill}")
            }
        }

        SectionTitle("Latest") {
            if (activity.size > 3) TextButton(onClick = onSeeAll) { Text("See all ${activity.size}") }
        }
        if (activity.isEmpty()) {
            SectionCard {
                EmptyState(R.drawable.ic_history, "No sessions yet", "Record a technique check or a shooting session and it will show up here.")
            }
        } else {
            activity.take(3).forEach { a ->
                ActivityRow(a, onClick = { if (a is Activity.Technique) actions.onOpenSession(a.id) else actions.onOpenShooting(a.id) })
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Morning skate"
    in 12..16 -> "Afternoon session"
    else -> "Evening ice time"
}

@Composable
private fun HeroStat(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        Eyebrow(label, color = Color(0xFF9FB4CC))
    }
}

@Composable
private fun ActionCard(@DrawableRes icon: Int, title: String, body: String, accent: Color, content: @Composable () -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                AppIcon(icon, null, tint = accent)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Hint(body)
            }
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}

private enum class HistoryFilter(val label: String) { ALL("All"), TECHNIQUE("Technique"), SHOOTING("Shooting") }

@Composable
private fun HistoryTab(player: Player, repo: Repository, onRoster: () -> Unit, actions: ShellActions) {
    val (_, _, activity) = rememberActivity(player, repo)
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var type by rememberSaveable { mutableStateOf<ShotType?>(null) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var picked by remember { mutableStateOf<List<Activity>>(emptyList()) }

    val shown = activity.filter { a ->
        when (filter) {
            HistoryFilter.ALL -> true
            HistoryFilter.TECHNIQUE -> a is Activity.Technique
            HistoryFilter.SHOOTING -> a is Activity.Shooting
        } && (type == null || (a is Activity.Technique && a.session.shotType == type))
    }

    fun toggle(a: Activity) {
        picked = when {
            picked.any { it.kind == a.kind && it.id == a.id } -> picked.filterNot { it.kind == a.kind && it.id == a.id }
            picked.firstOrNull()?.kind != null && picked.first().kind != a.kind -> listOf(a)
            picked.size >= 2 -> listOf(picked.last(), a)
            else -> picked + a
        }
    }

    Screen(
        "History", subtitle = "${player.name} · ${activity.size} sessions", insets = WindowInsets(0),
        actions = {
            PlayerSwitcher(player, onRoster)
            Spacer(Modifier.width(8.dp))
        },
        bottomBar = {
            if (comparing) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${picked.size} of 2 picked", style = MaterialTheme.typography.titleMedium)
                            Hint("Pick two of the same kind")
                        }
                        TextButton(onClick = { comparing = false; picked = emptyList() }) { Text("Cancel") }
                        Button(
                            enabled = picked.size == 2,
                            onClick = {
                                val (a, b) = picked.sortedBy { it.at }
                                actions.onCompare(a.kind, a.id, b.id)
                            },
                        ) { Text("Compare") }
                    }
                }
            }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            HistoryFilter.entries.forEach { f -> FilterChip(filter == f, { filter = f; if (f == HistoryFilter.SHOOTING) type = null }, { Text(f.label) }) }
            if (filter != HistoryFilter.SHOOTING) {
                Box(Modifier.size(width = 1.dp, height = 24.dp).background(MaterialTheme.colorScheme.outlineVariant))
                ShotType.entries.forEach { t ->
                    FilterChip(type == t, { type = if (type == t) null else t }, { Text(t.title()) })
                }
            }
        }

        if (activity.size >= 2) {
            if (!comparing) {
                FilledTonalButton(onClick = { comparing = true; picked = emptyList() }, modifier = Modifier.fillMaxWidth()) {
                    AppIcon(R.drawable.ic_compare, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Compare two sessions")
                }
            } else {
                Hint("Tap two technique checks or two shooting sessions. The older one is \"before\".")
            }
        }

        if (shown.isEmpty()) {
            EmptyState(
                R.drawable.ic_history,
                if (activity.isEmpty()) "No sessions yet" else "Nothing matches",
                if (activity.isEmpty()) "Your technique checks and shooting sessions will line up here." else "Try a different filter.",
            )
        }
        shown.groupBy { monthKey(it.at) }.forEach { (month, items) ->
            Eyebrow("$month · ${items.size}", Modifier.padding(top = 8.dp))
            items.forEach { a ->
                ActivityRow(
                    a,
                    selected = if (comparing) picked.any { it.kind == a.kind && it.id == a.id } else null,
                    onClick = {
                        if (comparing) toggle(a)
                        else if (a is Activity.Technique) actions.onOpenSession(a.id) else actions.onOpenShooting(a.id)
                    },
                )
            }
        }
    }
}

private fun monthKey(ms: Long): String = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(ms)

@Composable
private fun ProgressTab(player: Player, repo: Repository, onRoster: () -> Unit) {
    Screen(
        "Progress", subtitle = player.name, insets = WindowInsets(0),
        actions = { PlayerSwitcher(player, onRoster); Spacer(Modifier.width(8.dp)) },
    ) {
        PersonalBests(player, repo)
        ProgressContent(player, repo)
    }
}

@Composable
private fun PersonalBests(player: Player, repo: Repository) {
    val (sessions, shooting, _) = rememberActivity(player, repo)
    val shots by repo.shotsForPlayer(player.id).collectAsState(initial = emptyList())
    val best = sessions.maxOfOrNull { it.overallScore }
    val acc = shooting.mapNotNull { s -> s.accuracy()?.takeIf { s.shots >= 5 } }.maxOrNull()
    val fastest = shooting.mapNotNull { it.maxMph }.maxOrNull()
    val logged = shooting.sumOf { it.shots }.coerceAtLeast(shots.size)
    SectionCard("Personal bests") {
        Row(Modifier.fillMaxWidth()) {
            BestTile(R.drawable.ic_trophy, best?.let { "%.1f".format(it) } ?: "–", "Best score", GoalColor, Modifier.weight(1f))
            BestTile(R.drawable.ic_target, acc?.let { "${it.roundToInt()}%" } ?: "–", "Accuracy", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            BestTile(R.drawable.ic_bolt, fastest?.let { "${it.roundToInt()}" } ?: "–", "Top mph", IronColor, Modifier.weight(1f))
            BestTile(R.drawable.ic_net, "$logged", "Shots", MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
        }
        if (acc == null && shooting.isNotEmpty()) Hint("Best accuracy counts tracked sessions with 5 or more shots.")
    }
}

@Composable
private fun BestTile(@DrawableRes icon: Int, value: String, label: String, color: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            AppIcon(icon, null, tint = color, size = 18.dp)
        }
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Eyebrow(label)
    }
}
