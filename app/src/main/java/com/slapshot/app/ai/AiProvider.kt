package com.slapshot.app.ai

import com.slapshot.app.data.Player
import com.slapshot.app.data.ShotType
import java.io.File

interface AiProvider {
    val id: String
    val modelName: String

    suspend fun analyze(
        video: File,
        player: Player,
        shotType: ShotType,
        poseContext: String? = null,
        videoOptions: AiVideoOptions = AiVideoOptions(),
        onProgress: (String) -> Unit = {},
    ): ShotAnalysis
}
