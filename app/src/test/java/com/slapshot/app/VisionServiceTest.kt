package com.slapshot.app

import com.slapshot.app.shoot.NetModel
import com.slapshot.app.shoot.ShotCall
import com.slapshot.app.shoot.ShotFusion
import com.slapshot.app.shoot.VisionClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Talks to a real vision service. Skipped unless SLAPSHOT_VISION_URL is set; SLAPSHOT_VISION_CLIP and
 * SLAPSHOT_VISION_STILL point at the service's five-shot demo clip and one frame of it.
 */
class VisionServiceTest {
    private val url = System.getenv("SLAPSHOT_VISION_URL").orEmpty()

    @Test fun appClientWorksAgainstTheRunningService() = runBlocking {
        assumeTrue(url.isNotBlank())
        val client = VisionClient(url)
        assertTrue(client.health().startsWith("vision-"))

        val corners = client.detectNet(File(System.getenv("SLAPSHOT_VISION_STILL")!!).readBytes())
        assertNotNull(corners)
        assertTrue(NetModel(corners!!).valid)

        val result = client.analyze(File(System.getenv("SLAPSHOT_VISION_CLIP")!!), corners, impactsHeardMs = emptyList(), fovLongDeg = 66.0)
        assertEquals(5, result.shots.size)
        val shots = ShotFusion.merge(emptyList(), result.shots, trustTrackedSpeed = true)
        assertEquals(ShotCall.GOAL, shots[0].call)
        assertEquals("top-right", shots[0].zone)
        assertEquals(ShotCall.MISS, shots[2].call)
        assertTrue(shots.all { it.path.size >= 2 && it.impactPoint != null && it.mph != null })
    }
}
