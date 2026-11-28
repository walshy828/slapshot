package com.slapshot.app

import android.app.Application
import com.slapshot.app.ai.AiProvider
import com.slapshot.app.ai.GeminiProvider
import com.slapshot.app.data.AppDatabase
import com.slapshot.app.data.Prefs
import com.slapshot.app.data.Repository
import com.slapshot.app.pose.PoseTracker
import com.slapshot.app.shoot.VisionClient

class AppGraph(app: Application) {
    val db = AppDatabase.create(app)
    val prefs = Prefs(app)
    val repo = Repository(db)
    val poseTracker = PoseTracker(app)

    /** Shot tracking service client, or null when no address is set in Settings. */
    fun vision(): VisionClient? = prefs.visionUrl.takeIf { it.isNotBlank() }?.let { VisionClient(it, prefs.visionKey) }

    /** Provider chosen at call time so Settings changes apply immediately. */
    fun provider(): AiProvider = GeminiProvider(apiKey = { prefs.effectiveApiKey() }, modelName = prefs.model)
}

class SlapShotApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
