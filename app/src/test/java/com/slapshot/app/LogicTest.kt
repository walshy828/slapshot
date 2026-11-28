package com.slapshot.app

import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.ai.CategoryResult
import com.slapshot.app.ai.GeminiProvider
import com.slapshot.app.ai.Rubric
import com.slapshot.app.reference.ReferenceCatalog
import com.slapshot.app.data.Handedness
import com.slapshot.app.data.PlayLevel
import com.slapshot.app.data.Player
import com.slapshot.app.data.Position
import com.slapshot.app.data.ShotType
import com.slapshot.app.stats.TrendDirection
import com.slapshot.app.stats.trendOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LogicTest {
    private val player = Player(
        id = 1, name = "Sam", birthYear = 2012, position = Position.FORWARD, shoots = Handedness.LEFT,
        heightCm = 150, weightKg = 40, level = PlayLevel.PEEWEE, goal = "harder",
    )

    @Test fun weightsSumToOne() {
        ShotType.entries.forEach { t -> assertEquals(1.0, Rubric.weights(t).values.sum(), 1e-9) }
        ShotType.entries.forEach { t -> assertEquals(Rubric.categories.map { it.key }.toSet(), Rubric.weights(t).keys) }
    }

    @Test fun overallIsWeightedAndRenormalized() {
        val all = Rubric.categories.map { CategoryResult(it.key, 6.0) }
        assertEquals(6.0, Rubric.overall(ShotType.SLAP, all), 1e-9)
        val partial = listOf(CategoryResult("release", 10.0), CategoryResult("rotation", 0.0), CategoryResult("bogus", 10.0))
        // slap: release .10, rotation .18 -> 1.0 / .28
        assertEquals(10.0 * .10 / .28, Rubric.overall(ShotType.SLAP, partial), 1e-9)
        assertEquals(0.0, Rubric.overall(ShotType.WRIST, emptyList()), 0.0)
        assertEquals(10.0, Rubric.overall(ShotType.WRIST, listOf(CategoryResult("release", 99.0))), 0.0)
    }

    @Test fun trendDetection() {
        assertEquals(TrendDirection.NOT_ENOUGH_DATA, trendOf(listOf(5.0, 6.0)))
        assertEquals(TrendDirection.IMPROVING, trendOf(listOf(4.0, 4.5, 5.5, 6.5)))
        assertEquals(TrendDirection.DECLINING, trendOf(listOf(7.0, 6.5, 5.0, 4.5)))
        assertEquals(TrendDirection.FLAT, trendOf(listOf(5.0, 5.2, 4.9, 5.1, 5.0)))
    }

    @Test fun promptMentionsPlayerAndAllCategories() {
        val p = Rubric.prompt(player, ShotType.SNAP)
        assertTrue(p.contains("Sam") && p.contains("SNAP") && p.contains("harder"))
        Rubric.categories.forEach { assertTrue(p.contains(it.key)) }
    }

    @Test fun schemaRequiresCategories() {
        val schema = Rubric.responseSchema().toString()
        assertTrue(schema.contains("\"categories\"") && schema.contains("\"recommendations\""))
    }

    @Test fun parsesGeminiResponse() {
        val inner = """{"videoUsable":true,"shotsDetected":3,"summary":"Good.","categories":[{"key":"release","score":7.5,"note":"ok"}],
            "strengths":["balance"],"weaknesses":["rotation"],"recommendations":[{"priority":1,"text":"Turn hips","drill":"Med ball 3x10"}],"extra":1}"""
        val response = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(inner)}}]}}]}"""
        val a = GeminiProvider.parse(GeminiProvider.extractText(response))
        assertEquals(3, a.shotsDetected)
        assertEquals(7.5, a.categories.single().score, 0.0)
        assertEquals("Med ball 3x10", a.recommendations.single().drill)
    }

    @Test fun referenceCatalogCoversEveryCategoryAndShotType() {
        Rubric.categories.forEach { c ->
            ShotType.entries.forEach { t ->
                val ref = ReferenceCatalog.forCategory(c.key, t)!!
                assertTrue("${c.key}/$t", ref.checkpoints.isNotEmpty())
                assertTrue(ref.watchUrl.startsWith("https://"))
            }
        }
        assertEquals(null, ReferenceCatalog.forCategory("", ShotType.WRIST))
    }

    @Test fun recommendationCategoryKeyIsParsedAndOptional() {
        val a = GeminiProvider.parse("""{"recommendations":[{"priority":1,"text":"t","drill":"d","categoryKey":"rotation"},{"priority":2,"text":"t2"}]}""")
        assertEquals("rotation", a.recommendations[0].categoryKey)
        assertEquals("", a.recommendations[1].categoryKey)
        assertTrue(Rubric.responseSchema().toString().contains("categoryKey"))
    }

    @Test fun parseToleratesCodeFence() {
        val a = GeminiProvider.parse("```json\n{\"videoUsable\":false,\"videoIssue\":\"dark\"}\n```")
        assertEquals(false, a.videoUsable)
        assertEquals("dark", a.videoIssue)
    }

    @Test fun emptyOrBlockedResponsesFail() {
        listOf("""{"candidates":[]}""", """{"promptFeedback":{"blockReason":"SAFETY"}}""").forEach {
            try { GeminiProvider.extractText(it); fail() } catch (e: AnalysisException) { }
        }
        try { GeminiProvider.parse("not json"); fail() } catch (e: AnalysisException) { }
    }
}
