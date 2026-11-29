package com.slapshot.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class Handedness { LEFT, RIGHT }

enum class Position { FORWARD, DEFENSE, GOALIE }

enum class PlayLevel(val label: String) {
    MITE("Mite / 8U"),
    SQUIRT("Squirt / 10U"),
    PEEWEE("Peewee / 12U"),
    BANTAM("Bantam / 14U"),
    U16("U16 / Midget"),
    U18("U18"),
    HS_JV("High school JV"),
    HS_VARSITY("High school varsity"),
}

enum class ShotType { WRIST, SNAP, SLAP }

@Entity(tableName = "players")
data class Player(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val birthYear: Int,
    val position: Position,
    val shoots: Handedness,
    val heightCm: Int,
    val weightKg: Int,
    val level: PlayLevel,
    val yearsPlaying: Int = 0,
    val stickFlex: Int? = null,
    val stickLengthIn: Int? = null,
    val goal: String = "",
)

@Entity(
    tableName = "sessions",
    foreignKeys = [ForeignKey(Player::class, ["id"], ["playerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playerId")],
)
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playerId: Long,
    val createdAt: Long,
    val shotType: ShotType,
    val overallScore: Double,
    val summary: String,
    val model: String,
    val rubricVersion: Int,
    val strengths: String = "",
    val weaknesses: String = "",
    val shotsDetected: Int = 0,
    val videoPath: String? = null,
    /** JSON-encoded `PoseSummary` from on-device pose tracking, if it found the player. */
    val poseSummary: String? = null,
    /** Saved skeleton track for the overlay; only kept alongside a kept video. */
    val posePath: String? = null,
)

@Entity(
    tableName = "category_scores",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class CategoryScore(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val category: String,
    val score: Double,
    val note: String,
)

@Entity(
    tableName = "recommendations",
    foreignKeys = [ForeignKey(Session::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class Recommendation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val priority: Int,
    val text: String,
    val drill: String,
    @ColumnInfo(defaultValue = "") val categoryKey: String = "",
)

/** A behind-the-shooter session: shots, posts, impacts and speed from sound, plus goals and misses when tracked. */
@Entity(
    tableName = "shooting_sessions",
    foreignKeys = [ForeignKey(Player::class, ["id"], ["playerId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("playerId")],
)
data class ShootingSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playerId: Long,
    val createdAt: Long,
    val distanceFt: Double,
    val cameraBehindFt: Double,
    val shots: Int,
    val posts: Int,
    val impacts: Int,
    val avgMph: Double?,
    val maxMph: Double?,
    /** Encoded `NetCorners`, normalized image coordinates. */
    val netCorners: String?,
    val videoPath: String?,
    /** JSON-encoded `ShootingResult`. */
    val resultJson: String,
    val detector: String,
    /** Filled only when the puck was tracked; null for sound-only sessions. */
    val goals: Int? = null,
    val misses: Int? = null,
    /** What the set was for: a `ShotType` name, or null for mixed shots. */
    val shotType: String? = null,
    /** Where the player aimed: a `Target` name, or null when no target was picked. */
    val target: String? = null,
)

/** One shot of a shooting session: where it went and how fast. The unit that progress is measured in. */
@Entity(
    tableName = "shots",
    foreignKeys = [ForeignKey(ShootingSession::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId"), Index("playerId")],
)
data class ShotRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val playerId: Long,
    val createdAt: Long,
    val number: Int,
    val releaseMs: Double?,
    val impactMs: Double?,
    /** A `ShotCall` name. */
    val outcome: String,
    val zone: String?,
    val miss: String?,
    /** Inches from the left post and down from the crossbar. */
    val netXIn: Double?,
    val netYIn: Double?,
    val netSigmaIn: Double?,
    val mph: Double?,
    val mphSource: String?,
    val elevationDeg: Double?,
    val azimuthDeg: Double?,
    val releaseDistanceFt: Double?,
    val confidence: Double?,
    val closeCall: Boolean,
    val heardRing: Boolean,
    /** Normalized image points "x,y;x,y;…" for drawing the path over the video. */
    val path: String?,
    val impactPoint: String?,
)
