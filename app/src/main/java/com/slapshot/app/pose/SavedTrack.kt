package com.slapshot.app.pose

import com.slapshot.app.data.Handedness
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.roundToInt

/**
 * Compact skeleton track saved next to a kept video for the overlay. Landmarks are image x/y × 1000, with -1 for a
 * landmark that was not visible; an empty list means no player was found in that frame.
 */
@Serializable
data class TrackFrame(val t: Long, val xy: List<Int> = emptyList(), val frontKnee: Int = -1, val backKnee: Int = -1)

@Serializable
data class SavedTrack(val aspect: Float, val shots: List<ShotPose>, val frames: List<TrackFrame>) {
    /** Frame shown at [positionMs]: the last one at or before it. */
    fun frameAt(positionMs: Long): TrackFrame? {
        if (frames.isEmpty()) return null
        var lo = 0
        var hi = frames.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (frames[mid].t <= positionMs) lo = mid else hi = mid - 1
        }
        return frames[lo]
    }

    fun write(file: File) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(serializer(), this))
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun read(file: File): SavedTrack? = runCatching { json.decodeFromString(serializer(), file.readText()) }.getOrNull()

        fun from(video: TrackedVideo, summary: PoseSummary, shoots: Handedness): SavedTrack {
            val s = Sides.of(shoots)
            val frames = video.frames.map { f ->
                if (f.image.size < 33 || f.world.size < 33) {
                    TrackFrame(f.tMs)
                } else {
                    TrackFrame(
                        t = f.tMs,
                        xy = f.image.flatMap { p ->
                            if (p.visibility < 0.5f) listOf(-1, -1) else listOf((p.x * 1000).roundToInt(), (p.y * 1000).roundToInt())
                        },
                        frontKnee = PoseMath.kneeFlex(f.world, s.frontHip, s.frontKnee, s.frontAnkle).toIntOrMissing(),
                        backKnee = PoseMath.kneeFlex(f.world, s.backHip, s.backKnee, s.backAnkle).toIntOrMissing(),
                    )
                }
            }
            return SavedTrack(video.aspect, summary.shots, frames)
        }

        private fun Double.toIntOrMissing() = if (isFinite()) roundToInt() else -1
    }
}
