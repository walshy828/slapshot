@file:OptIn(ExperimentalMaterial3Api::class, androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)

package com.slapshot.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Range
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.ExtendableBuilder
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.FallbackStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background

import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.slapshot.app.data.ShotType
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.io.File

const val MAX_RECORD_SECONDS = 40

/** Behind-view sessions are not uploaded, so they can run longer: 10-20 shots. */
const val MAX_SHOOTING_SECONDS = 180

private fun hasCameraPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun hasMicPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Copies a picked clip into the app cache so it can be uploaded like a recording. */
private fun importClip(ctx: Context, uri: Uri, dir: File): File? = runCatching {
    dir.mkdirs()
    val out = File(dir, "import_${System.currentTimeMillis()}.mp4")
    ctx.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
    out
}.getOrNull()

private suspend fun awaitCameraProvider(ctx: Context): ProcessCameraProvider =
    suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({ cont.resume(future.get()) }, ContextCompat.getMainExecutor(ctx))
    }

private fun <T> antiFlicker(builder: ExtendableBuilder<T>) {
    Camera2Interop.Extender(builder).setCaptureRequestOption(
        CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO,
    )
}

/**
 * Field of view along the long side of the sensor, in degrees, from the lens focal length and sensor size. Video
 * stabilisation crops a little tighter than this, so tracked speeds can read a few percent high.
 */
private fun lensFovDeg(info: CameraInfo): Double? = runCatching {
    val c = Camera2CameraInfo.from(info)
    val focal = c.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
    val sensor = c.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    val long = maxOf(sensor.width, sensor.height)
    Math.toDegrees(2 * kotlin.math.atan(long / (2.0 * focal))).takeIf { it in 30.0..130.0 }
}.getOrNull()

/**
 * Records a clip. [behindView] is the shooting-results setup: the phone behind the shooter facing the net, recording
 * sound (used to time shots and hear posts) at the fastest steady frame rate the camera offers. [onLens] reports the
 * lens field of view for a recorded clip, or null for an imported one.
 */
@Composable
fun CaptureScreen(
    shotType: ShotType,
    outputDir: File,
    onRecorded: (File) -> Unit,
    onBack: () -> Unit,
    behindView: Boolean = false,
    onLens: (Double?) -> Unit = {},
) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraPermission(ctx)) }
    var mic by remember { mutableStateOf(hasMicPermission(ctx)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasCameraPermission(ctx)
        mic = hasMicPermission(ctx)
    }
    val wanted = if (behindView) arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO) else arrayOf(Manifest.permission.CAMERA)
    LaunchedEffect(Unit) { if (behindView && granted && !mic) permission.launch(wanted) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { importClip(ctx, it, outputDir) }?.let { onLens(null); onRecorded(it) }
    }

    val title = if (behindView) "Record shooting session" else "Record ${shotType.name.lowercase()} shots"
    Screen(title, onBack, scroll = false) {
        if (!granted) {
            SectionCard("Camera access") {
                Text(if (behindView) "Camera and microphone access are needed to record and time the shots." else "Camera access is needed to record the shot.")
                Button(onClick = { permission.launch(wanted) }) { Text(if (behindView) "Allow camera and microphone" else "Allow camera") }
                OutlinedButton(onClick = { picker.launch("video/*") }) { Text("Import a clip instead") }
            }
        } else {
            RecorderPane(outputDir, onRecorded, onImport = { picker.launch("video/*") }, behindView = behindView, audio = behindView && mic, onLens = onLens)
        }
    }
}

@Composable
private fun ColumnScope.RecorderPane(
    outputDir: File,
    onRecorded: (File) -> Unit,
    onImport: () -> Unit,
    behindView: Boolean = false,
    audio: Boolean = false,
    onLens: (Double?) -> Unit = {},
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(ctx) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var lensFov by remember { mutableStateOf<Double?>(null) }

    LaunchedEffect(Unit) {
        val provider = awaitCameraProvider(ctx)
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        // Behind view: the fastest steady rate on offer (60 or more), since the puck is only in flight for a
        // fraction of a second; otherwise let the camera pick 30-60.
        val info = CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.availableCameraInfos).firstOrNull()
        val ranges = info?.supportedFrameRateRanges.orEmpty()
        val fpsRange = if (behindView) ranges.filter { it.lower == it.upper && it.lower >= 60 }.maxByOrNull { it.lower } ?: Range(30, 60) else Range(30, 60)
        lensFov = info?.let(::lensFovDeg)
        // Indoor LED and fluorescent lights flicker with the mains; ask the camera to pick exposures that hide it.
        // At high frame rates the shutter is too short to hide it fully, so the tracker also ignores broad bands.
        val captureBuilder = VideoCapture.Builder(recorder).setTargetFrameRate(fpsRange)
        val previewBuilder = Preview.Builder()
        antiFlicker(captureBuilder)
        antiFlicker(previewBuilder)
        val capture = captureBuilder.build()
        val preview = previewBuilder.build().also { it.surfaceProvider = previewView.surfaceProvider }
        provider.unbindAll()
        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
        videoCapture = capture
    }

    DisposableEffect(Unit) {
        onDispose {
            recording?.stop()
            runCatching { ProcessCameraProvider.getInstance(ctx).get().unbindAll() }
        }
    }

    LaunchedEffect(recording) {
        seconds = 0
        while (recording != null) {
            delay(1_000)
            seconds++
            if (seconds >= (if (behindView) MAX_SHOOTING_SECONDS else MAX_RECORD_SECONDS)) recording?.stop()
        }
    }

    fun toggle() {
        val capture = videoCapture ?: return
        val active = recording
        if (active != null) {
            active.stop()
            return
        }
        outputDir.mkdirs()
        val file = File(outputDir, "shot_${System.currentTimeMillis()}.mp4")
        val pending = capture.output.prepareRecording(ctx, FileOutputOptions.Builder(file).build())
        if (audio && hasMicPermission(ctx)) pending.withAudioEnabled()
        recording = pending
            .start(ContextCompat.getMainExecutor(ctx)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    recording = null
                    if (event.hasError()) {
                        file.delete()
                        error = "Recording failed (code ${event.error}). Try again."
                    } else {
                        onLens(lensFov)
                        onRecorded(file)
                    }
                }
            }
    }

    Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp))) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        if (recording != null) {
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(50))
                    .background(androidx.compose.ui.graphics.Color(0x99000000)).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(RedLine))
                Text("  REC %d:%02d".format(seconds / 60, seconds % 60), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    Hint(
        if (behindView) {
            "Tripod 6-10 ft behind you, a little to the side away from your stick, at chest height, with the whole net in frame. " +
                "Keep it quiet and leave about 2 seconds between shots."
        } else {
            "Film from the side at hip height, about 10 ft away, with the whole player and stick in frame. " +
                "Take 3 shots in a row (about 20-30 seconds)."
        },
    )
    if (behindView && !audio) Hint("Microphone is off: shots can't be timed or posts heard without sound.", color = MaterialTheme.colorScheme.error)
    error?.let { Hint(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = ::toggle, enabled = videoCapture != null, modifier = Modifier.weight(1f).height(52.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = if (recording == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                contentColor = if (recording == null) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.surface,
            ),
        ) {
            Text(if (recording == null) "●  Record" else "■  Stop  %d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = onImport, enabled = recording == null, modifier = Modifier.height(52.dp)) { Text("Import") }
    }
}

@Composable
fun VideoPlayer(file: File, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val player = remember(file) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView({ PlayerView(it).apply { this.player = player } }, modifier)
}

@Composable
fun ReviewScreen(file: File, onAnalyze: () -> Unit, onRetake: () -> Unit) {
    Screen("Review clip", onBack = onRetake, scroll = false) {
        VideoPlayer(file, Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)))
        Hint("Check that every shot and the whole player are in view, then analyze.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAnalyze, modifier = Modifier.weight(1f)) { Text("Analyze") }
            OutlinedButton(onClick = onRetake) { Text("Retake") }
        }
    }
}
