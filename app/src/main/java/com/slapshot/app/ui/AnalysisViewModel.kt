package com.slapshot.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.slapshot.app.AppGraph
import com.slapshot.app.ai.AiVideoOptions
import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.data.AiClip
import com.slapshot.app.data.AnalysisMode
import com.slapshot.app.pose.LocalScorer
import com.slapshot.app.data.Player
import com.slapshot.app.data.ShotType
import com.slapshot.app.pose.PoseAnalyzer
import com.slapshot.app.pose.SavedTrack
import com.slapshot.app.pose.TrackedVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface AnalysisState {
    data object Idle : AnalysisState
    data class Running(val message: String) : AnalysisState
    data class Done(val sessionId: Long) : AnalysisState
    data class Failed(val message: String) : AnalysisState
}

class AnalysisViewModel(private val graph: AppGraph, private val videoDir: File) : ViewModel() {
    var pendingVideo: File? = null
    var shotType: ShotType = ShotType.WRIST

    private val _state = MutableStateFlow<AnalysisState>(AnalysisState.Idle)
    val state: StateFlow<AnalysisState> = _state

    private var job: Job? = null

    fun start(player: Player) {
        val video = pendingVideo ?: return
        if (job?.isActive == true) return
        val type = shotType
        _state.value = AnalysisState.Running("Starting…")
        job = viewModelScope.launch {
            try {
                val tracked = trackPose(video)
                val pose = tracked?.let { PoseAnalyzer.analyze(it.frames, player.shoots, it.aspect) }?.takeIf { it.framesWithPlayer > 0 }
                val prefs = graph.prefs
                val (analysis, modelName) = if (prefs.analysisMode == AnalysisMode.LOCAL) {
                    if (tracked == null) throw AnalysisException("Body tracking failed on this video, so on-device scoring isn't possible. Try again or switch to AI review.")
                    LocalScorer.score(pose ?: PoseAnalyzer.analyze(emptyList(), player.shoots, 1f), type) to LocalScorer.MODEL_NAME
                } else {
                    val provider = graph.provider()
                    val clips = if (prefs.aiClip == AiClip.SHOTS && pose != null && tracked != null) {
                        PoseAnalyzer.shotWindows(pose, (tracked.frames.lastOrNull()?.tMs ?: 0L) + 200)
                    } else {
                        emptyList()
                    }
                    withContext(Dispatchers.IO) {
                        provider.analyze(video, player, type, pose?.let { PoseAnalyzer.promptContext(it, type) }, AiVideoOptions(prefs.aiFps, clips), prefs.surface) {
                            _state.value = AnalysisState.Running(it)
                        }
                    } to provider.modelName
                }
                val keptPath = if (graph.prefs.keepVideos) withContext(Dispatchers.IO) { keep(video) } else null
                val posePath = if (keptPath != null && tracked != null && pose != null) {
                    withContext(Dispatchers.IO) {
                        File(keptPath.removeSuffix(".mp4") + ".pose.json").also { SavedTrack.from(tracked, pose, player.shoots).write(it) }.absolutePath
                    }
                } else {
                    null
                }
                val id = graph.repo.saveAnalysis(player, type, analysis, modelName, keptPath, pose, posePath)
                withContext(Dispatchers.IO) { video.delete() }
                pendingVideo = null
                _state.value = AnalysisState.Done(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AnalysisException) {
                _state.value = AnalysisState.Failed(e.message ?: "Analysis failed.")
            } catch (e: Exception) {
                _state.value = AnalysisState.Failed("Network or unexpected error: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    /** On-device skeleton tracking. Failure is not fatal: the AI review still runs without measured angles. */
    private suspend fun trackPose(video: File): TrackedVideo? = try {
        graph.poseTracker.track(video) { _state.value = AnalysisState.Running("Tracking body angles… $it%") }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        android.util.Log.w("SlapShot", "Pose tracking failed", e)
        null
    }

    fun discardVideo() {
        pendingVideo?.delete()
        pendingVideo = null
        reset()
    }

    fun reset() {
        job?.cancel()
        _state.value = AnalysisState.Idle
    }

    private fun keep(video: File): String {
        videoDir.mkdirs()
        val dest = File(videoDir, "shot_${System.currentTimeMillis()}.mp4")
        video.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }
}
