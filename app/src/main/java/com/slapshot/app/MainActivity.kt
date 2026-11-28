package com.slapshot.app

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.slapshot.app.data.ShotType
import com.slapshot.app.ui.AnalysisViewModel
import com.slapshot.app.ui.AnalyzingScreen
import com.slapshot.app.ui.CaptureScreen
import com.slapshot.app.ui.PlayerEditorScreen
import com.slapshot.app.ui.PlayerViewModel
import com.slapshot.app.ui.ReportScreen
import com.slapshot.app.ui.ReviewScreen
import com.slapshot.app.ui.NetCalibrationScreen
import com.slapshot.app.ui.ShootingResultScreen
import com.slapshot.app.ui.ShootingSetupScreen
import com.slapshot.app.ui.ShootingViewModel
import com.slapshot.app.ui.SlapShotTheme
import com.slapshot.app.shoot.NetCorners
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.slapshot.app.data.Player
import com.slapshot.app.ui.MainShell
import com.slapshot.app.ui.SessionKind
import com.slapshot.app.ui.ShellActions
import com.slapshot.app.ui.ShootingCompareScreen
import com.slapshot.app.ui.Tab
import com.slapshot.app.ui.TechniqueCompareScreen
import com.slapshot.app.ui.WelcomeFlow
import java.io.File

class MainActivity : ComponentActivity() {
    private val graph get() = (application as SlapShotApp).graph

    private val playerVm: PlayerViewModel by lazy {
        ViewModelProvider(this, viewModelFactory { initializer { PlayerViewModel(graph.db.playerDao()) } })[PlayerViewModel::class.java]
    }
    private val analysisVm: AnalysisViewModel by lazy {
        ViewModelProvider(
            this,
            viewModelFactory { initializer { AnalysisViewModel(graph, File(filesDir, "videos")) } },
        )[AnalysisViewModel::class.java]
    }

    private val shootingVm: ShootingViewModel by lazy {
        ViewModelProvider(
            this,
            viewModelFactory { initializer { ShootingViewModel(graph, File(filesDir, "videos")) } },
        )[ShootingViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { SlapShotTheme { App() } }
    }

    @Composable
    private fun App() {
        val nav = rememberNavController()
        var consented by remember { mutableStateOf(graph.prefs.consentAccepted) }
        if (!consented) {
            WelcomeFlow { graph.prefs.consentAccepted = true; consented = true }
            return
        }
        val loaded by playerVm.players.collectAsState()
        val players = loaded
        if (players == null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            return
        }
        var activeId by remember { mutableLongStateOf(graph.prefs.activePlayerId) }
        val active = players.firstOrNull { it.id == activeId } ?: players.firstOrNull()
        LaunchedEffect(active?.id) { active?.let { graph.prefs.activePlayerId = it.id; activeId = it.id } }
        activePlayer = active
        var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
        val cacheDir = File(cacheDir, "capture")
        val start = if (players.isEmpty()) "editor/0?first=true" else "main"

        NavHost(nav, startDestination = start) {
            composable("main") {
                MainShell(
                    tab = tab, onTab = { tab = it },
                    players = players, active = active, repo = graph.repo, prefs = graph.prefs,
                    actions = ShellActions(
                        onSelectPlayer = { activeId = it.id; graph.prefs.activePlayerId = it.id },
                        onAddPlayer = { nav.navigate("editor/0") },
                        onEditPlayer = { nav.navigate("editor/${it.id}") },
                        onRecord = { type ->
                            analysisVm.shotType = type
                            nav.navigate("capture")
                        },
                        onShootingSession = { nav.navigate("shootsetup") },
                        onOpenSession = { nav.navigate("report/$it") },
                        onOpenShooting = { nav.navigate("shootresult/$it") },
                        onCompare = { kind, a, b -> nav.navigate("compare/${kind.name}/$a/$b") },
                    ),
                )
            }
            composable("editor/{id}?first={first}") { entry ->
                val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                val first = entry.arguments?.getString("first") == "true"
                PlayerEditorScreen(
                    initial = players.firstOrNull { it.id == id },
                    firstPlayer = first || players.isEmpty(),
                    onSave = { p ->
                        playerVm.save(p) { newId -> activeId = newId; graph.prefs.activePlayerId = newId }
                        tab = Tab.HOME
                    },
                    onDelete = playerVm::delete,
                    onBack = {
                        if (nav.previousBackStackEntry == null) nav.navigate("main") { popUpTo(0) } else nav.popBackStack()
                    },
                )
            }
            composable("capture") {
                CaptureScreen(
                    shotType = analysisVm.shotType,
                    outputDir = cacheDir,
                    onRecorded = { file ->
                        analysisVm.pendingVideo = file
                        nav.navigate("review") { popUpTo("capture") { inclusive = true } }
                    },
                    onBack = { nav.popBackStack() },
                )
            }
            composable("review") {
                val file = analysisVm.pendingVideo
                if (file == null) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    ReviewScreen(
                        file,
                        onAnalyze = { startAnalysis(nav) },
                        onRetake = { analysisVm.discardVideo(); nav.navigate("capture") { popUpTo("review") { inclusive = true } } },
                    )
                }
            }
            composable("analyzing") {
                val state by analysisVm.state.collectAsState()
                AnalyzingScreen(
                    state,
                    onDone = { id ->
                        analysisVm.reset()
                        nav.navigate("report/$id") { popUpTo("main") }
                    },
                    onRetry = { startAnalysis(nav, navigate = false) },
                    onCancel = { analysisVm.discardVideo(); nav.popBackStack("main", inclusive = false) },
                )
            }
            composable("report/{id}") { entry ->
                val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                ReportScreen(
                    id, graph.repo, onBack = { nav.popBackStack() }, onDeleted = { nav.popBackStack() },
                    onCompare = { a, b -> nav.navigate("compare/${SessionKind.TECHNIQUE.name}/$a/$b") },
                )
            }
            composable("compare/{kind}/{a}/{b}") { entry ->
                val a = entry.arguments?.getString("a")?.toLongOrNull() ?: 0L
                val b = entry.arguments?.getString("b")?.toLongOrNull() ?: 0L
                if (entry.arguments?.getString("kind") == SessionKind.SHOOTING.name) {
                    ShootingCompareScreen(a, b, graph.repo, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("shootresult/$it") })
                } else {
                    TechniqueCompareScreen(a, b, graph.repo, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("report/$it") })
                }
            }
            composable("shootsetup") {
                ShootingSetupScreen(
                    graph.prefs,
                    onRecord = { nav.navigate("shootcapture") },
                    onSettings = { tab = Tab.SETTINGS; nav.popBackStack("main", inclusive = false) },
                    onBack = { nav.popBackStack() },
                )
            }
            composable("shootcapture") {
                CaptureScreen(
                    shotType = ShotType.WRIST,
                    outputDir = cacheDir,
                    behindView = true,
                    onLens = { shootingVm.fovLongDeg = it },
                    onRecorded = { file ->
                        shootingVm.pendingVideo = file
                        nav.navigate("netcal") { popUpTo("shootcapture") { inclusive = true } }
                    },
                    onBack = { nav.popBackStack() },
                )
            }
            composable("netcal") {
                val file = shootingVm.pendingVideo
                if (file == null) {
                    LaunchedEffect(Unit) { nav.popBackStack() }
                } else {
                    NetCalibrationScreen(
                        file,
                        initial = NetCorners.decode(graph.prefs.lastNetCorners) ?: NetCorners.DEFAULT,
                        propose = if (graph.prefs.trackingOn) shootingVm::proposeNet else null,
                        onConfirm = { corners ->
                            graph.prefs.lastNetCorners = corners.encode()
                            shootingVm.corners = corners
                            startShooting(nav)
                        },
                        onRetake = { shootingVm.discardVideo(); nav.navigate("shootcapture") { popUpTo("netcal") { inclusive = true } } },
                    )
                }
            }
            composable("shootprocessing") {
                val state by shootingVm.state.collectAsState()
                AnalyzingScreen(
                    state,
                    onDone = { id ->
                        shootingVm.reset()
                        nav.navigate("shootresult/$id") { popUpTo("main") }
                    },
                    onRetry = { startShooting(nav, navigate = false) },
                    onCancel = { shootingVm.discardVideo(); nav.popBackStack("main", inclusive = false) },
                )
            }
            composable("shootresult/{id}") { entry ->
                val id = entry.arguments?.getString("id")?.toLongOrNull() ?: 0L
                ShootingResultScreen(
                    id, graph.repo, onBack = { nav.popBackStack() }, onDeleted = { nav.popBackStack() },
                    onCompare = { a, b -> nav.navigate("compare/${SessionKind.SHOOTING.name}/$a/$b") },
                )
            }
        }
    }

    /** The player new recordings are saved for: the one picked on the Rink tab. */
    private var activePlayer: Player? = null

    /** Starts analysis of the behind-view clip for the active player. */
    private fun startShooting(nav: NavHostController, navigate: Boolean = true) {
        val player = activePlayer ?: return
        shootingVm.start(player)
        if (navigate) nav.navigate("shootprocessing") { popUpTo("netcal") { inclusive = true } }
    }

    /** Starts analysis for the active player. */
    private fun startAnalysis(nav: NavHostController, navigate: Boolean = true) {
        val player = activePlayer ?: return
        analysisVm.start(player)
        if (navigate) nav.navigate("analyzing")
    }
}
