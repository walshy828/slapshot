package com.slapshot.app.data

import android.content.Context
import com.slapshot.app.BuildConfig
import com.slapshot.app.ai.GeminiProvider

enum class AnalysisMode(val label: String, val detail: String) {
    AI("AI review", "Gemini scores all 7 categories, helped by the angles measured on this phone. Uses your API key."),
    LOCAL(
        "On-device only",
        "Free and private: nothing is uploaded. Scores stance, weight transfer and rotation from body angles; " +
            "release, stick loading, puck control and follow-through are not scored.",
    ),
}

enum class AiClip(val label: String, val detail: String) {
    SHOTS("Shot moments only", "Sends about 2 seconds around each detected shot. Roughly 80% fewer frames than the full clip."),
    FULL("Full clip", "Sends the whole recording. Use if shots are being missed."),
}

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("slapshot", Context.MODE_PRIVATE)

    var consentAccepted: Boolean
        get() = sp.getBoolean("consent", false)
        set(v) = sp.edit().putBoolean("consent", v).apply()

    /** The player the app opens on; 0 = none chosen yet. */
    var activePlayerId: Long
        get() = sp.getLong("activePlayer", 0L)
        set(v) = sp.edit().putLong("activePlayer", v).apply()

    var keepVideos: Boolean
        get() = sp.getBoolean("keepVideos", false)
        set(v) = sp.edit().putBoolean("keepVideos", v).apply()

    var apiKeyOverride: String
        get() = sp.getString("apiKey", "").orEmpty()
        set(v) = sp.edit().putString("apiKey", v.trim()).apply()

    var model: String
        get() = sp.getString("model", "").orEmpty().ifBlank { GeminiProvider.DEFAULT_MODEL }
        set(v) = sp.edit().putString("model", v.trim()).apply()

    companion object {
        val AI_FPS_CHOICES = listOf(2, 4, 8)
        const val DEFAULT_AI_FPS = 4
    }

    var analysisMode: AnalysisMode
        get() = enumOr(sp.getString("analysisMode", null), AnalysisMode.AI)
        set(v) = sp.edit().putString("analysisMode", v.name).apply()

    var aiClip: AiClip
        get() = enumOr(sp.getString("aiClip", null), AiClip.SHOTS)
        set(v) = sp.edit().putString("aiClip", v.name).apply()

    /** Frames per second Gemini samples from the video; cost scales with it. */
    var aiFps: Int
        get() = sp.getInt("aiFps", DEFAULT_AI_FPS).takeIf { it in AI_FPS_CHOICES } ?: DEFAULT_AI_FPS
        set(v) = sp.edit().putInt("aiFps", v).apply()

    /** Behind-view setup, remembered between sessions. */
    var shootDistanceFt: Double
        get() = sp.getFloat("shootDistanceFt", 20f).toDouble()
        set(v) = sp.edit().putFloat("shootDistanceFt", v.toFloat()).apply()

    var cameraBehindFt: Double
        get() = sp.getFloat("cameraBehindFt", 8f).toDouble()
        set(v) = sp.edit().putFloat("cameraBehindFt", v.toFloat()).apply()

    /** Address of the shot tracking service on the user's network; blank = sound-only sessions. */
    var visionUrl: String
        get() = sp.getString("visionUrl", "").orEmpty()
        set(v) = sp.edit().putString("visionUrl", v.trim()).apply()

    var visionKey: String
        get() = sp.getString("visionKey", "").orEmpty()
        set(v) = sp.edit().putString("visionKey", v.trim()).apply()

    val trackingOn: Boolean get() = visionUrl.isNotBlank()

    var lastNetCorners: String?
        get() = sp.getString("netCorners", null)
        set(v) = sp.edit().putString("netCorners", v).apply()

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    fun effectiveApiKey(): String = apiKeyOverride.ifBlank { BuildConfig.GEMINI_API_KEY }
}
