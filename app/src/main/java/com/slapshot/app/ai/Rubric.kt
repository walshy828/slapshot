package com.slapshot.app.ai

import com.slapshot.app.data.Player
import com.slapshot.app.data.ShotType
import com.slapshot.app.data.Surface
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Scoring rubric and prompt. Bump [VERSION] whenever categories, weights or prompt wording change. */
object Rubric {
    const val VERSION = 5

    data class Category(val key: String, val label: String, val criteria: String)

    val categories = listOf(
        Category(
            "stance_balance", "Stance & balance",
            "Athletic base a little wider than the shoulders, knees bent, head up, weight centered and stable through release.",
        ),
        Category(
            "weight_transfer", "Weight transfer",
            "Weight loads onto the back side then drives into the front side (wrist/slap), or a short, quick transfer onto the front foot (snap). Timing is smooth, not early or late.",
        ),
        Category(
            "puck_position", "Puck position & hands",
            "Puck placed well relative to the feet, hands spaced about a forearm apart, puck cupped and controlled before release.",
        ),
        Category(
            "stick_loading", "Stick loading & flex",
            "Shaft is bent by pressure into the surface/puck (slap: backswing and strike just behind the puck; snap: partial load; wrist: blade drawn back and shaft bowed).",
        ),
        Category(
            "rotation", "Hip & trunk rotation",
            "Power chain from legs through hips and shoulders; trunk rotates toward the target and keeps rotating after release.",
        ),
        Category(
            "release", "Release & wrist snap",
            "Wrist: puck rolls heel to toe and wrists snap. Snap: quick, compact release. Slap: clean contact with the puck at the front foot. No wasted motion before release.",
        ),
        Category(
            "follow_through", "Follow-through & aim",
            "Blade and body finish pointing at the target; follow-through height matches the intended shot; head and eyes on the target.",
        ),
    )

    fun label(key: String): String = categories.firstOrNull { it.key == key }?.label ?: key

    fun weights(type: ShotType): Map<String, Double> = when (type) {
        ShotType.WRIST -> mapOf(
            "stance_balance" to .12, "weight_transfer" to .20, "puck_position" to .12, "stick_loading" to .10,
            "rotation" to .14, "release" to .20, "follow_through" to .12,
        )
        ShotType.SNAP -> mapOf(
            "stance_balance" to .12, "weight_transfer" to .20, "puck_position" to .12, "stick_loading" to .10,
            "rotation" to .12, "release" to .22, "follow_through" to .12,
        )
        ShotType.SLAP -> mapOf(
            "stance_balance" to .10, "weight_transfer" to .18, "puck_position" to .08, "stick_loading" to .22,
            "rotation" to .18, "release" to .10, "follow_through" to .14,
        )
    }

    /** Weighted 0-10 average over the categories present, clamped to the valid range. */
    fun overall(type: ShotType, results: List<CategoryResult>): Double {
        val w = weights(type)
        var sum = 0.0
        var total = 0.0
        for (r in results) {
            val weight = w[r.key] ?: continue
            sum += r.score.coerceIn(0.0, 10.0) * weight
            total += weight
        }
        return if (total == 0.0) 0.0 else sum / total
    }

    private fun typeGuidance(type: ShotType) = when (type) {
        ShotType.WRIST ->
            "WRIST SHOT: lower hand slides down the shaft, blade drawn back behind the rear leg, weight moves rear to front, " +
                "puck rolls heel to toe along the curve, wrists snap, follow-through direction sets height and aim. Power comes mainly from legs and trunk, not arms."
        ShotType.SNAP ->
            "SNAP SHOT: fastest release. Short, quick weight transfer onto the front foot, hands out in front, top hand pulls back and " +
                "bottom hand pushes, puck close to the body, minimal wind-up. Power comes from sudden blade-puck contact with partial stick loading."
        ShotType.SLAP ->
            "SLAP SHOT: backswing, blade strikes the surface just behind the puck so the shaft flexes, weight shifts back to front, hips and " +
                "torso rotate, puck is met near the front foot, full follow-through."
    }

    /** What the AI is told about where the player shoots, so off-ice technique is judged as off-ice technique. */
    fun settingNote(surface: Surface): String = if (surface.offIce) {
        "SETTING: filmed ${surface.setting}. Judge stance, balance and weight transfer for off-ice shooting: a player in " +
            "shoes plants and pushes off differently from one on skates, so don't mark them down for that. Drills must fit a " +
            "small home space such as a basement or garage with a net and a shooting surface."
    } else {
        "SETTING: filmed ${surface.setting}."
    }

    fun prompt(player: Player, type: ShotType, poseContext: String? = null, clipCount: Int = 0, surface: Surface = Surface.SYNTHETIC): String {
        val age = java.time.Year.now().value - player.birthYear
        val cats = categories.joinToString("\n") { "- ${it.key} (${it.label}): ${it.criteria}" }
        val measured = poseContext?.let {
            "\nMEASURED BODY ANGLES (on-device pose estimate from one camera; approximate, especially rotation):\n$it\n" +
                "Use these numbers to support your scores for stance_balance, weight_transfer, rotation, release (timing only) and follow_through (hand height only) and cite them in notes " +
                "where relevant. If they clearly conflict with what the video shows, trust the video.\n"
        } ?: ""
        return """
You are an experienced youth and high-school hockey shooting coach reviewing a short video of one player.

PLAYER: ${player.name}, age about $age, ${player.heightCm} cm, ${player.weightKg} kg, plays ${player.position.name.lowercase()} at ${player.level.label}, ${player.yearsPlaying} years playing, shoots ${player.shoots.name.lowercase()}${player.stickFlex?.let { ", stick flex $it" } ?: ""}.${if (player.goal.isNotBlank()) " Player goal: ${player.goal}." else ""}
${settingNote(surface)}
SHOT TYPE BEING EVALUATED: ${type.name}
${typeGuidance(type)}
$measured
TASK:
${if (clipCount > 0) "1. The video is sent as $clipCount short clip(s), one around each shot detected on the phone. Treat each clip as one shot (a clip may show no shot if detection was wrong). Judge each shot and the player's typical technique across them." else "1. Count the shots in the video (expect about 3). Judge each shot and the player's typical technique across them."}
2. Score each category below from 0 to 10 (decimals allowed). 5 is average for the player's level and age; 8+ is excellent for that level. Judge against what is realistic for their age, size and level.
$cats
3. Give each category a one-sentence note citing what you actually saw.
4. List 2-3 strengths and 2-3 weaknesses (plain language, specific).
5. Give exactly 3 prioritized recommendations (priority 1 = most important). Each has a short coaching cue, one concrete drill with reps/sets that can be done ${if (surface.offIce) "at home" else "at home or on the ice"}, and categoryKey: the single category key above that the recommendation mainly addresses.
6. Write a 2-sentence summary addressed to the parent/coach.

RULES:
- Only comment on what is visible. If the player, stick or puck are not clearly visible, the video shows no shot, or it is the wrong shot type, set videoUsable to false and explain in videoIssue. Do not invent scores.
- You cannot measure shot speed or whether the puck hit a target; do not claim to. Judge technique only.
- Be encouraging but honest. Keep language suitable for a youth player and their parent.
- Respond with JSON only, matching the provided schema, using exactly the category keys listed.
""".trimIndent()
    }

    private fun str() = buildJsonObject { put("type", "STRING") }

    private fun arr(items: JsonObject) = buildJsonObject {
        put("type", "ARRAY")
        put("items", items)
    }

    private fun obj(props: Map<String, JsonObject>, required: List<String>) = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        put("required", JsonArray(required.map { JsonPrimitive(it) }))
    }

    private fun num() = buildJsonObject { put("type", "NUMBER") }

    /** Gemini `responseSchema` for [ShotAnalysis]. */
    fun responseSchema(): JsonObject = obj(
        mapOf(
            "videoUsable" to buildJsonObject { put("type", "BOOLEAN") },
            "videoIssue" to str(),
            "shotsDetected" to buildJsonObject { put("type", "INTEGER") },
            "summary" to str(),
            "shots" to arr(
                obj(
                    mapOf("index" to buildJsonObject { put("type", "INTEGER") }, "score" to num(), "note" to str()),
                    listOf("index", "score"),
                ),
            ),
            "categories" to arr(
                obj(mapOf("key" to str(), "score" to num(), "note" to str()), listOf("key", "score", "note")),
            ),
            "strengths" to arr(str()),
            "weaknesses" to arr(str()),
            "recommendations" to arr(
                obj(
                    mapOf(
                        "priority" to buildJsonObject { put("type", "INTEGER") }, "text" to str(), "drill" to str(),
                        "categoryKey" to str(),
                    ),
                    listOf("priority", "text", "drill", "categoryKey"),
                ),
            ),
        ),
        listOf("videoUsable", "summary", "categories", "strengths", "weaknesses", "recommendations"),
    )
}
