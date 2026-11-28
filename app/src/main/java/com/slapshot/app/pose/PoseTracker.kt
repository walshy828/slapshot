package com.slapshot.app.pose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Pose frames for a clip plus the displayed frame's width/height ratio. */
class TrackedVideo(val frames: List<PoseFrame>, val aspect: Float)

/** Runs MediaPipe Pose Landmarker over a recorded clip, entirely on the device. */
class PoseTracker(private val context: Context) {

    suspend fun track(video: File, onProgress: (Int) -> Unit = {}): TrackedVideo = withContext(Dispatchers.Default) {
        val retriever = MediaMetadataRetriever()
        val landmarker = PoseLandmarker.createFromOptions(
            context,
            PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .build(),
        )
        try {
            retriever.setDataSource(video.absolutePath)
            fun meta(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            val durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()
            val rawW = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val rawH = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            val sideways = rotation == 90 || rotation == 270
            val aspect = if (rawW > 0 && rawH > 0) (if (sideways) rawH.toFloat() / rawW else rawW.toFloat() / rawH) else 9f / 16f

            fun upright(b: Bitmap): Bitmap {
                if (rotation == 0 || rawW == rawH || b.width != rawW || b.height != rawH) return b
                val rotated = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
                if (rotated !== b) b.recycle()
                return rotated
            }

            val frames = mutableListOf<PoseFrame>()
            fun detect(bitmap: Bitmap, tMs: Long) {
                val b = upright(bitmap)
                val result = landmarker.detectForVideo(BitmapImageBuilder(b).build(), tMs)
                b.recycle()
                val img = result.landmarks().firstOrNull()
                val world = result.worldLandmarks().firstOrNull()
                frames += if (img == null || world == null) {
                    PoseFrame(tMs, emptyList(), emptyList())
                } else {
                    PoseFrame(
                        tMs,
                        img.map { P3(it.x(), it.y(), it.z(), it.visibility().orElse(1f)) },
                        world.map { P3(it.x(), it.y(), it.z(), it.visibility().orElse(1f)) },
                    )
                }
            }

            val frameCount = if (Build.VERSION.SDK_INT >= 28) meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT).toInt() else 0
            if (Build.VERSION.SDK_INT >= 28 && frameCount > 0 && durationMs > 0) {
                // Sequential decoding in small batches is far faster than seeking for each frame.
                val fps = frameCount * 1000.0 / durationMs
                val stride = max(1, (fps / TARGET_FPS).roundToInt())
                val batch = stride * 4
                var start = 0
                var lastT = -1L
                while (start < frameCount) {
                    coroutineContext.ensureActive()
                    val count = minOf(batch, frameCount - start)
                    val bitmaps = retriever.getFramesAtIndex(start, count)
                    bitmaps.forEachIndexed { j, b ->
                        val index = start + j
                        val tMs = (index * 1000.0 / fps).toLong()
                        if (index % stride == 0 && tMs > lastT) {
                            detect(b, tMs)
                            lastT = tMs
                        } else {
                            b.recycle()
                        }
                    }
                    start += count
                    onProgress((start * 100 / frameCount).coerceAtMost(100))
                }
            } else {
                // Older devices: seek per frame at a lower rate.
                val stepMs = 1000L / FALLBACK_FPS
                var t = 0L
                while (t <= durationMs) {
                    coroutineContext.ensureActive()
                    retriever.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST)?.let { detect(it, t) }
                    onProgress(if (durationMs > 0) (t * 100 / durationMs).toInt() else 100)
                    t += stepMs
                }
            }
            TrackedVideo(frames, aspect)
        } finally {
            landmarker.close()
            retriever.release()
        }
    }

    companion object {
        const val MODEL = "pose_landmarker_full.task"
        private const val TARGET_FPS = 20.0
        private const val FALLBACK_FPS = 10
    }
}
