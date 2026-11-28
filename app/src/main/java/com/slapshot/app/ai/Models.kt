package com.slapshot.app.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CategoryResult(val key: String, val score: Double, val note: String = "")

@Serializable
data class ShotResult(val index: Int, val score: Double, val note: String = "")

@Serializable
data class RecommendationResult(val priority: Int, val text: String, val drill: String = "", val categoryKey: String = "")

@Serializable
data class ShotAnalysis(
    val videoUsable: Boolean = true,
    val videoIssue: String = "",
    val shotsDetected: Int = 0,
    val summary: String = "",
    val shots: List<ShotResult> = emptyList(),
    val categories: List<CategoryResult> = emptyList(),
    val strengths: List<String> = emptyList(),
    val weaknesses: List<String> = emptyList(),
    val recommendations: List<RecommendationResult> = emptyList(),
)

/** A stretch of the recording to send, in milliseconds from the start. */
data class ClipWindow(val startMs: Long, val endMs: Long)

/** How much video the AI sees. Empty [clips] means the whole recording. */
data class AiVideoOptions(val fps: Int = 4, val clips: List<ClipWindow> = emptyList())

class AnalysisException(message: String, cause: Throwable? = null) : Exception(message, cause)

val AnalysisJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
}
