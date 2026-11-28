package com.slapshot.app.ai

import com.slapshot.app.data.Player
import com.slapshot.app.data.ShotType
import com.slapshot.app.data.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Gemini via REST: resumable Files API upload, wait for ACTIVE, generateContent with a JSON response schema,
 * then delete the uploaded file.
 */
class GeminiProvider(
    private val apiKey: () -> String,
    override val modelName: String = DEFAULT_MODEL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build(),
) : AiProvider {
    override val id = "gemini"

    override suspend fun analyze(
        video: File,
        player: Player,
        shotType: ShotType,
        poseContext: String?,
        videoOptions: AiVideoOptions,
        surface: Surface,
        onProgress: (String) -> Unit,
    ): ShotAnalysis = withContext(Dispatchers.IO) {
        val key = apiKey().trim()
        if (key.isEmpty()) throw AnalysisException("No Gemini API key set. Add one in Settings.")

        onProgress("Uploading video…")
        val mime = "video/mp4"
        val file = upload(key, video, mime)
        try {
            onProgress("Processing video…")
            val active = waitUntilActive(key, file)
            onProgress("Analyzing technique…")
            val text = generate(key, active.uri, mime, videoOptions, Rubric.prompt(player, shotType, poseContext, videoOptions.clips.size, surface))
            parse(text)
        } finally {
            runCatching { delete(key, file.name) }
        }
    }

    private class UploadedFile(val name: String, val uri: String, val state: String)

    private fun upload(key: String, video: File, mime: String): UploadedFile {
        val start = Request.Builder()
            .url("$BASE/upload/v1beta/files")
            .header("x-goog-api-key", key)
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", video.length().toString())
            .header("X-Goog-Upload-Header-Content-Type", mime)
            .post("""{"file":{"display_name":"slapshot"}}""".toRequestBody(JSON))
            .build()
        val uploadUrl = client.newCall(start).execute().use { r ->
            if (!r.isSuccessful) throw httpError("Upload start", r.code, r.body?.string())
            r.header("x-goog-upload-url") ?: throw AnalysisException("Upload URL missing from Gemini response.")
        }

        val body = object : RequestBody() {
            override fun contentType() = mime.toMediaType()
            override fun contentLength() = video.length()
            override fun writeTo(sink: BufferedSink) {
                video.source().use { sink.writeAll(it) }
            }
        }
        val send = Request.Builder()
            .url(uploadUrl)
            .header("X-Goog-Upload-Offset", "0")
            .header("X-Goog-Upload-Command", "upload, finalize")
            .post(body)
            .build()
        return client.newCall(send).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw httpError("Upload", r.code, text)
            parseFile(AnalysisJson.parseToJsonElement(text).jsonObject["file"]?.jsonObject)
        }
    }

    private fun parseFile(o: JsonObject?): UploadedFile {
        o ?: throw AnalysisException("Unexpected upload response from Gemini.")
        return UploadedFile(
            name = o["name"]?.jsonPrimitive?.contentOrNull ?: throw AnalysisException("Uploaded file has no name."),
            uri = o["uri"]?.jsonPrimitive?.contentOrNull ?: "",
            state = o["state"]?.jsonPrimitive?.contentOrNull ?: "ACTIVE",
        )
    }

    private suspend fun waitUntilActive(key: String, initial: UploadedFile): UploadedFile {
        var current = initial
        repeat(60) {
            when (current.state) {
                "ACTIVE" -> return current
                "FAILED" -> throw AnalysisException("Gemini could not process the video. Try recording again.")
            }
            delay(2_000)
            val req = Request.Builder().url("$BASE/v1beta/${current.name}").header("x-goog-api-key", key).build()
            current = client.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw httpError("File status", r.code, text)
                val o = AnalysisJson.parseToJsonElement(text).jsonObject
                UploadedFile(current.name, o["uri"]?.jsonPrimitive?.contentOrNull ?: current.uri, o["state"]?.jsonPrimitive?.contentOrNull ?: "ACTIVE")
            }
        }
        throw AnalysisException("Timed out waiting for Gemini to process the video.")
    }

    private fun generate(key: String, fileUri: String, mime: String, options: AiVideoOptions, prompt: String): String {
        val payload = buildJsonObject {
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        putJsonArray("parts") {
                            videoParts(fileUri, mime, options).forEach { add(it) }
                            add(buildJsonObject { put("text", prompt) })
                        }
                    },
                )
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseSchema", Rubric.responseSchema())
                put("temperature", 0.3)
            }
        }
        val req = Request.Builder()
            .url("$BASE/v1beta/models/$modelName:generateContent")
            .header("x-goog-api-key", key)
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw httpError("Analysis", r.code, text)
            return extractText(text)
        }
    }

    private fun delete(key: String, name: String) {
        val req = Request.Builder().url("$BASE/v1beta/$name").header("x-goog-api-key", key).delete().build()
        client.newCall(req).execute().close()
    }

    private fun httpError(step: String, code: Int, body: String?): AnalysisException {
        val detail = runCatching {
            AnalysisJson.parseToJsonElement(body.orEmpty()).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val hint = when (code) {
            400, 403 -> " Check the API key and model name in Settings."
            429 -> " Rate limit reached; try again shortly."
            else -> ""
        }
        return AnalysisException("$step failed ($code).${detail?.let { " $it" } ?: ""}$hint")
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.8-flash"
        private const val BASE = "https://generativelanguage.googleapis.com"
        private val JSON = "application/json".toMediaType()

        /** One video part for the whole file, or one per clip window, all pointing at the same uploaded file. */
        fun videoParts(fileUri: String, mime: String, options: AiVideoOptions): List<JsonObject> {
            fun part(clip: ClipWindow?) = buildJsonObject {
                putJsonObject("file_data") {
                    put("mime_type", mime)
                    put("file_uri", fileUri)
                }
                putJsonObject("video_metadata") {
                    put("fps", options.fps)
                    if (clip != null) {
                        put("start_offset", seconds(clip.startMs))
                        put("end_offset", seconds(clip.endMs))
                    }
                }
            }
            return if (options.clips.isEmpty()) listOf(part(null)) else options.clips.map { part(it) }
        }

        private fun seconds(ms: Long) = "%d.%03ds".format(ms / 1000, ms % 1000)

        /** Pulls the model's JSON text out of a generateContent response. */
        fun extractText(response: String): String {
            val root = AnalysisJson.parseToJsonElement(response).jsonObject
            val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            val text = parts?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }?.joinToString("")
            if (text.isNullOrBlank()) {
                val reason = root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
                throw AnalysisException(
                    if (reason != null) "Gemini declined to analyze this video ($reason)." else "Gemini returned an empty response.",
                )
            }
            return text
        }

        fun parse(text: String): ShotAnalysis = try {
            AnalysisJson.decodeFromString(ShotAnalysis.serializer(), text.trim().removePrefix("```json").removeSuffix("```").trim())
        } catch (e: Exception) {
            throw AnalysisException("Could not read the analysis result. Try again.", e)
        }
    }
}
