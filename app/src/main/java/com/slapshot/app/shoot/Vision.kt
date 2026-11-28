package com.slapshot.app.shoot

import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.ai.AnalysisJson
import com.slapshot.app.data.NetSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** One tracked puck from the shot tracking service. Field names follow the service's JSON. */
@Serializable
data class VisionShot(
    val index: Int = 0,
    @SerialName("release_ms") val releaseMs: Double? = null,
    @SerialName("impact_ms") val impactMs: Double? = null,
    val outcome: String = "",
    val zone: String? = null,
    val miss: String? = null,
    @SerialName("close_call") val closeCall: Boolean = false,
    @SerialName("timed_by_sound") val timedBySound: Boolean = false,
    @SerialName("net_x_in") val netXIn: Double? = null,
    @SerialName("net_y_in") val netYIn: Double? = null,
    @SerialName("net_sigma_in") val netSigmaIn: Double? = null,
    @SerialName("speed_mph") val speedMph: Double? = null,
    @SerialName("elevation_deg") val elevationDeg: Double? = null,
    @SerialName("azimuth_deg") val azimuthDeg: Double? = null,
    @SerialName("release_distance_ft") val releaseDistanceFt: Double? = null,
    val confidence: Double? = null,
    @SerialName("frames_seen") val framesSeen: Int? = null,
    /** Normalized image points from the release to the goal line. */
    val path: List<List<Double>> = emptyList(),
    @SerialName("impact_point") val impactPoint: List<Double> = emptyList(),
)

@Serializable
data class VisionNet(val found: Boolean = false, val corners: String? = null, val confidence: Double? = null)

@Serializable
data class VisionCamera(@SerialName("distance_to_goal_line_ft") val distanceToGoalLineFt: Double? = null)

@Serializable
data class VisionVideo(val fps: Double? = null)

@Serializable
data class VisionResult(
    val version: String = "",
    val video: VisionVideo? = null,
    val net: VisionNet = VisionNet(),
    val camera: VisionCamera? = null,
    val shots: List<VisionShot> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
private data class VisionHealth(val ok: Boolean = false, val version: String = "")

/** Talks to the SlapShot vision service running on the user's own network. */
class VisionClient(
    baseUrl: String,
    private val apiKey: String = "",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.MINUTES)
        .readTimeout(10, TimeUnit.MINUTES)
        .build(),
) {
    private val base = normalizeUrl(baseUrl)

    /** Service version, or an [AnalysisException] saying why it can't be reached. */
    suspend fun health(): String = call(Request.Builder().url("$base/health").get()) {
        AnalysisJson.decodeFromString(VisionHealth.serializer(), it).version
    }

    /** Net corners proposed from one still frame; null when no net was found. */
    suspend fun detectNet(jpeg: ByteArray, net: NetSize = NetSize.REGULATION): NetCorners? {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("image", "still.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
            .addNet(net)
            .build()
        return call(Request.Builder().url("$base/net/detect").post(body)) {
            AnalysisJson.decodeFromString(VisionNet.serializer(), it).takeIf { n -> n.found }?.let { n -> NetCorners.decode(n.corners) }
        }
    }

    suspend fun analyze(
        video: File,
        corners: NetCorners?,
        impactsHeardMs: List<Double>,
        fovLongDeg: Double?,
        net: NetSize = NetSize.REGULATION,
    ): VisionResult {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("video", video.name, video.asRequestBody("video/mp4".toMediaType()))
            .addNet(net)
            .apply {
                corners?.let { addFormDataPart("corners", it.encode()) }
                fovLongDeg?.let { addFormDataPart("fov_long_deg", "%.2f".format(java.util.Locale.US, it)) }
                if (impactsHeardMs.isNotEmpty()) addFormDataPart("impacts_ms", impactsHeardMs.joinToString(",", "[", "]") { "%.1f".format(java.util.Locale.US, it) })
            }
            .build()
        return call(Request.Builder().url("$base/analyze").post(body)) { parseResult(it) }
    }

    private suspend fun <T> call(request: Request.Builder, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        if (apiKey.isNotBlank()) request.header("X-API-Key", apiKey.trim())
        try {
            client.newCall(request.build()).execute().use { res ->
                val text = res.body?.string().orEmpty()
                when {
                    res.code == 401 -> throw AnalysisException("The shot tracking service rejected the API key.")
                    !res.isSuccessful -> throw AnalysisException("The shot tracking service returned an error (${res.code}).")
                    else -> parse(text)
                }
            }
        } catch (e: IOException) {
            throw AnalysisException("Couldn't reach the shot tracking service at $base. Check it is running and the phone is on the same network.", e)
        } catch (e: kotlinx.serialization.SerializationException) {
            throw AnalysisException("The shot tracking service sent a reply this app version doesn't understand.", e)
        }
    }

    private fun MultipartBody.Builder.addNet(net: NetSize) = apply {
        fun f(v: Double) = "%.3f".format(java.util.Locale.US, v)
        addFormDataPart("net_width_in", f(net.widthIn))
        addFormDataPart("net_height_in", f(net.heightIn))
        addFormDataPart("post_in", f(net.postIn))
    }

    companion object {
        /** Accepts "192.168.1.20:8000", "http://host:8000/" and similar. */
        fun normalizeUrl(raw: String): String {
            val t = raw.trim().trimEnd('/')
            return if (t.startsWith("http://") || t.startsWith("https://")) t else "http://$t"
        }

        fun parseResult(json: String): VisionResult = AnalysisJson.decodeFromString(VisionResult.serializer(), json)
    }
}

enum class ShotCall(val label: String) {
    GOAL("Goal"),
    POST("Post"),
    CROSSBAR("Crossbar"),
    MISS("Miss"),
    /** Heard but not tracked, so where it went is unknown. */
    UNKNOWN("Not tracked"),
}

/** One shot after combining what was heard with what was tracked. */
data class TrackedShot(
    val number: Int,
    val releaseMs: Double?,
    val impactMs: Double?,
    val call: ShotCall,
    val zone: String? = null,
    val miss: String? = null,
    /** Inches from the left post and down from the crossbar, as the shooter sees the net. */
    val netXIn: Double? = null,
    val netYIn: Double? = null,
    val netSigmaIn: Double? = null,
    val mph: Double? = null,
    /** "tracking" or "sound": which measurement [mph] came from. */
    val mphSource: String? = null,
    val elevationDeg: Double? = null,
    val azimuthDeg: Double? = null,
    val releaseDistanceFt: Double? = null,
    val confidence: Double? = null,
    val closeCall: Boolean = false,
    val heardRing: Boolean = false,
    val path: List<Pt> = emptyList(),
    val impactPoint: Pt? = null,
)

object ShotFusion {
    /** A heard shot and a tracked shot this close together in time are the same shot. */
    const val MATCH_MS = 300.0

    /** A track seen for less than this, with no sound to back it up, is more likely a stick or a body than a puck. */
    const val SILENT_MIN_SEEN_S = 0.1

    /** Combined shots, and how many shots only one of sound or tracking noticed were left out. */
    data class Merged(val shots: List<TrackedShot>, val dropped: Int)

    fun merge(audio: List<ShotEvent>, vision: List<VisionShot>, trustTrackedSpeed: Boolean): List<TrackedShot> =
        combine(audio, vision, trustTrackedSpeed).shots

    /**
     * Pairs each tracked puck with the sound of the same shot. Tracking decides where the puck went; the sound adds
     * the ring of a post and a second speed measurement. Shots that were only heard are kept as [ShotCall.UNKNOWN]
     * (or [ShotCall.POST] when they rang).
     *
     * @param trustTrackedSpeed false when the lens is unknown (an imported clip), where the tracked speed can be
     * off by 10-15% and the sound-timed speed is preferred if there is one.
     * @param trackingWorked the net was found and the camera solved. Then a heard shot tracking never saw is more
     * likely a stray sound (on a hard floor, stickhandling or a puck rattling back), and only posts are kept.
     * @param fps the clip's frame rate. When sound was heard at all, a track seen for under [SILENT_MIN_SEEN_S] with no
     * sound of its own is dropped too.
     */
    fun combine(
        audio: List<ShotEvent>,
        vision: List<VisionShot>,
        trustTrackedSpeed: Boolean,
        trackingWorked: Boolean = false,
        fps: Double? = null,
    ): Merged {
        val used = BooleanArray(audio.size)
        val out = mutableListOf<TrackedShot>()
        var dropped = 0
        for (v in vision) {
            val vt = v.impactMs ?: v.releaseMs
            val match = audio.indices.filter { !used[it] }.minByOrNull { i -> gap(audio[i], v) }
                ?.takeIf { vt != null && gap(audio[it], v) <= MATCH_MS }
            val a = match?.let { used[it] = true; audio[it] }
            if (a == null && audio.isNotEmpty() && fps != null && (v.framesSeen ?: Int.MAX_VALUE) < SILENT_MIN_SEEN_S * fps) {
                dropped++
                continue
            }
            val rang = a?.outcome == ShotOutcome.POST
            var call = runCatching { ShotCall.valueOf(v.outcome) }.getOrDefault(ShotCall.UNKNOWN)
            // Tracking couldn't separate "just in" from "off the iron", and the iron was heard.
            if (call == ShotCall.GOAL && v.closeCall && rang) call = ShotCall.POST
            val useSound = a?.mph != null && (!trustTrackedSpeed || v.speedMph == null)
            out += TrackedShot(
                number = 0,
                releaseMs = v.releaseMs ?: a?.releaseMs,
                impactMs = v.impactMs ?: a?.impactMs,
                call = call,
                zone = v.zone.takeIf { call != ShotCall.MISS },
                miss = v.miss,
                netXIn = v.netXIn, netYIn = v.netYIn, netSigmaIn = v.netSigmaIn,
                mph = if (useSound) a?.mph else v.speedMph,
                mphSource = if (useSound) "sound" else v.speedMph?.let { "tracking" },
                elevationDeg = v.elevationDeg, azimuthDeg = v.azimuthDeg, releaseDistanceFt = v.releaseDistanceFt,
                confidence = v.confidence,
                closeCall = v.closeCall && !(rang && call == ShotCall.POST),
                heardRing = rang,
                path = v.path.mapNotNull { p -> p.takeIf { it.size == 2 }?.let { Pt(it[0], it[1]) } },
                impactPoint = v.impactPoint.takeIf { it.size == 2 }?.let { Pt(it[0], it[1]) },
            )
        }
        audio.forEachIndexed { i, a ->
            if (used[i]) return@forEachIndexed
            val rang = a.outcome == ShotOutcome.POST
            if (trackingWorked && !rang) {
                dropped++
                return@forEachIndexed
            }
            out += TrackedShot(
                number = 0, releaseMs = a.releaseMs, impactMs = a.impactMs,
                call = if (rang) ShotCall.POST else ShotCall.UNKNOWN,
                mph = a.mph, mphSource = a.mph?.let { "sound" }, heardRing = rang,
            )
        }
        return Merged(out.sortedBy { it.releaseMs ?: it.impactMs ?: 0.0 }.mapIndexed { i, s -> s.copy(number = i + 1) }, dropped)
    }

    private fun gap(a: ShotEvent, v: VisionShot): Double {
        val byImpact = if (a.impactMs != null && v.impactMs != null) abs(a.impactMs - v.impactMs) else null
        val byRelease = if (a.releaseMs != null && v.releaseMs != null) abs(a.releaseMs - v.releaseMs) else null
        return listOfNotNull(byImpact, byRelease).minOrNull() ?: Double.MAX_VALUE
    }
}
