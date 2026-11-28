package com.slapshot.app.reference

import com.slapshot.app.ai.Rubric
import com.slapshot.app.data.ShotType
import java.net.URLEncoder

/** Visual-guide content for one rubric category and shot type. The diagram itself is drawn by `ReferenceDiagram`. */
data class Reference(
    val categoryKey: String,
    val shotType: ShotType,
    val checkpoints: List<String>,
    val watchUrl: String,
)

object ReferenceCatalog {
    /**
     * Hand-picked example videos, keyed by category and shot type. Anything missing falls back to a YouTube search,
     * which can't go stale. Add direct links here as they are vetted.
     */
    private val curatedVideos = emptyMap<Pair<String, ShotType>, String>()

    private val searchPhrase = mapOf(
        "stance_balance" to "stance and balance",
        "weight_transfer" to "weight transfer",
        "puck_position" to "puck position and hand placement",
        "stick_loading" to "stick loading and flex",
        "rotation" to "hip and trunk rotation",
        "release" to "release",
        "follow_through" to "follow through",
    )

    private val shared = mapOf(
        "stance_balance" to listOf(
            "Feet a little wider than your shoulders",
            "Knees bent with your chest over your knees",
            "Head up, eyes on the target",
            "Weight centered, not tipping forward or back",
        ),
        "rotation" to listOf(
            "Hips start the turn, shoulders follow",
            "Chest turns toward the target",
            "Keep rotating after the puck is gone",
        ),
        "follow_through" to listOf(
            "Blade points at the target when you finish",
            "Finish higher for a high shot, lower for a low shot",
            "Head and eyes stay on the target",
        ),
    )

    private val byType = mapOf(
        "weight_transfer" to mapOf(
            ShotType.WRIST to listOf(
                "Load onto the back leg as the blade draws back",
                "Drive onto the front leg as the puck starts to move",
                "Smooth rhythm: no early or late shift",
            ),
            ShotType.SNAP to listOf(
                "Shift onto the leg nearest the blade",
                "Push into the front foot as you release",
                "Keep the whole motion short and smooth",
            ),
            ShotType.SLAP to listOf(
                "Weight on the back leg during the backswing",
                "Shift into the front foot at contact",
                "Finish with your weight fully on the front leg",
            ),
        ),
        "puck_position" to mapOf(
            ShotType.WRIST to listOf(
                "Start the puck about mid-stance, then drag it toward the front foot",
                "Hands about a forearm apart",
                "Puck cupped on the blade, not pushed away",
            ),
            ShotType.SNAP to listOf(
                "Puck close to your body, between your feet",
                "Hands out in front, about a forearm apart",
                "Puck stays controlled until the quick release",
            ),
            ShotType.SLAP to listOf(
                "Puck lined up off your front foot",
                "Hands about a forearm apart, bottom hand low on the shaft",
                "Eyes on the puck through the wind-up",
            ),
        ),
        "stick_loading" to mapOf(
            ShotType.WRIST to listOf(
                "Blade drawn back with the puck cupped",
                "Shaft bows as you press down and forward",
                "The bend releases as the puck leaves the blade",
            ),
            ShotType.SNAP to listOf(
                "Quick press down into the stick",
                "Partial bend: no big wind-up",
                "Shaft springs forward at release",
            ),
            ShotType.SLAP to listOf(
                "Backswing, then strike the ice just behind the puck",
                "Shaft flexes as the blade hits the ice",
                "Bottom hand pushes while the top hand pulls",
            ),
        ),
        "release" to mapOf(
            ShotType.WRIST to listOf(
                "Puck rolls heel to toe on the blade",
                "Wrists snap to finish the roll",
                "No extra motion before the release",
            ),
            ShotType.SNAP to listOf(
                "Quick, compact release",
                "Top hand pulls back while the bottom hand pushes",
                "Puck leaves right after the blade makes contact",
            ),
            ShotType.SLAP to listOf(
                "Blade meets the puck near the front foot",
                "Clean, solid contact",
                "Sweep through the puck with no hitch",
            ),
        ),
    )

    fun checkpoints(categoryKey: String, shotType: ShotType): List<String> =
        shared[categoryKey] ?: byType[categoryKey]?.get(shotType).orEmpty()

    /** Null for an unknown [categoryKey] (for example an old session saved before recommendations were linked). */
    fun forCategory(categoryKey: String, shotType: ShotType): Reference? {
        if (Rubric.categories.none { it.key == categoryKey }) return null
        return Reference(categoryKey, shotType, checkpoints(categoryKey, shotType), watchUrl(categoryKey, shotType))
    }

    fun watchUrl(categoryKey: String, shotType: ShotType): String =
        curatedVideos[categoryKey to shotType] ?: run {
            val query = "hockey ${shotType.name.lowercase()} shot ${searchPhrase[categoryKey] ?: Rubric.label(categoryKey)} technique"
            "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")
        }
}
