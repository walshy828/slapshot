package com.slapshot.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.slapshot.app.AppGraph
import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.data.Player
import com.slapshot.app.data.SHOOTING_DETECTOR
import com.slapshot.app.shoot.AudioAnalyzer
import com.slapshot.app.shoot.AudioDecoder
import com.slapshot.app.shoot.NetCorners
import com.slapshot.app.shoot.ShootingResult
import com.slapshot.app.shoot.ShotFusion
import com.slapshot.app.shoot.ShotGeometry
import com.slapshot.app.shoot.VisionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Behind-view shooting session: record, mark the net, time the shots from the audio, then (when a shot tracking
 * service is set up) track each puck for goal/miss, placement and speed. The clip only ever goes to that service.
 */
class ShootingViewModel(private val graph: AppGraph, private val videoDir: File) : ViewModel() {
    var pendingVideo: File? = null
    var corners: NetCorners? = null

    /** Field of view along the long side of the frame for the clip just recorded; null for imported clips. */
    var fovLongDeg: Double? = null

    private val _state = MutableStateFlow<AnalysisState>(AnalysisState.Idle)
    val state: StateFlow<AnalysisState> = _state
    private var job: Job? = null

    /** Net corners proposed by the tracking service from a still frame; null if it is off, unreachable or unsure. */
    suspend fun proposeNet(jpeg: ByteArray): NetCorners? = try {
        graph.vision()?.detectNet(jpeg, graph.prefs.netSize)
    } catch (e: AnalysisException) {
        null
    }

    fun start(player: Player) {
        val video = pendingVideo ?: return
        if (job?.isActive == true) return
        val prefs = graph.prefs
        val distanceFt = prefs.shootDistanceFt
        val cameraFt = prefs.cameraBehindFt
        val net = prefs.netSize
        val shotType = prefs.lastShotType
        val target = prefs.lastTarget
        val vision = graph.vision()
        _state.value = AnalysisState.Running("Listening for shots…")
        job = viewModelScope.launch {
            try {
                val audio = withContext(Dispatchers.IO) { AudioDecoder.decode(video) }
                if (audio == null && vision == null) {
                    throw AnalysisException("This clip has no sound. Allow microphone access and record again.")
                }
                val heard = audio?.let {
                    withContext(Dispatchers.Default) {
                        AudioAnalyzer.analyze(it.samples, it.sampleRate, it.startOffsetMs, ShotGeometry.feet(distanceFt, cameraFt))
                    }
                } ?: ShootingResult(emptyList(), emptyList(), emptyList())

                val notes = mutableListOf<String>()
                var tracked: VisionResult? = null
                if (vision != null) {
                    _state.value = AnalysisState.Running("Tracking the puck… longer clips take a few minutes.")
                    try {
                        tracked = vision.analyze(video, corners, heard.events.mapNotNull { it.impactMs }, fovLongDeg, net)
                        notes += tracked.warnings
                        if (audio == null) notes += "No sound in this clip, so posts couldn't be heard."
                        if (fovLongDeg == null) notes += "Imported clip: the lens isn't known, so tracked speeds may be off by 10-15%."
                    } catch (e: AnalysisException) {
                        notes += "Puck tracking didn't run: ${e.message} Showing what was heard instead."
                    }
                }
                val merged = ShotFusion.combine(
                    heard.events, tracked?.shots.orEmpty(), trustTrackedSpeed = fovLongDeg != null,
                    trackingWorked = tracked?.camera != null, fps = tracked?.video?.fps,
                )
                val shots = merged.shots
                if (merged.dropped > 0) {
                    notes += "Left out ${merged.dropped} sound(s) or movement(s) that looked like shots but weren't confirmed by both the sound and the puck tracking."
                }
                if (shots.isEmpty()) {
                    throw AnalysisException(
                        notes.firstOrNull { it.startsWith("Puck tracking didn't run") }
                            ?: if (tracked != null) {
                                "No shots were found. Keep the whole net in view, use a tripod, and leave a couple of seconds between shots."
                            } else {
                                "No shots were heard. Check the microphone isn't covered and the room is quiet, then try again."
                            },
                    )
                }
                val result = heard.copy(
                    notes = notes, cameraToNetFt = tracked?.camera?.distanceToGoalLineFt, netWidthIn = net.widthIn, netHeightIn = net.heightIn,
                )
                val kept = if (prefs.keepVideos) withContext(Dispatchers.IO) { keep(video) } else null
                val detector = SHOOTING_DETECTOR + (tracked?.let { " + ${it.version}" } ?: "")
                val id = graph.repo.saveShooting(
                    player, distanceFt, cameraFt, corners, result, kept, shots, tracked != null, detector,
                    shotType = shotType, target = target,
                )
                withContext(Dispatchers.IO) { video.delete() }
                pendingVideo = null
                _state.value = AnalysisState.Done(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AnalysisException) {
                _state.value = AnalysisState.Failed(e.message ?: "Analysis failed.")
            } catch (e: Exception) {
                _state.value = AnalysisState.Failed("Couldn't analyze this clip: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    fun discardVideo() {
        pendingVideo?.delete()
        pendingVideo = null
        fovLongDeg = null
        reset()
    }

    fun reset() {
        job?.cancel()
        _state.value = AnalysisState.Idle
    }

    private fun keep(video: File): String {
        videoDir.mkdirs()
        val dest = File(videoDir, "shooting_${System.currentTimeMillis()}.mp4")
        video.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }
}
