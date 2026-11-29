package com.slapshot.app.data

import androidx.room.withTransaction
import com.slapshot.app.ai.AnalysisException
import com.slapshot.app.ai.AnalysisJson
import com.slapshot.app.ai.Rubric
import com.slapshot.app.ai.ShotAnalysis
import com.slapshot.app.pose.PoseSummary
import com.slapshot.app.shoot.NetCorners
import com.slapshot.app.shoot.Pt
import com.slapshot.app.shoot.ShootingResult
import com.slapshot.app.shoot.ShotCall
import com.slapshot.app.shoot.TrackedShot
import kotlinx.coroutines.flow.Flow

/** Bump when the audio detection rules change, so old and new sessions can be told apart. */
const val SHOOTING_DETECTOR = "audio v1"

class Repository(private val db: AppDatabase) {
    val players: Flow<List<Player>> = db.playerDao().observeAll()

    suspend fun player(id: Long): Player? = db.playerDao().get(id)

    fun sessions(playerId: Long): Flow<List<Session>> = db.sessionDao().observeForPlayer(playerId)

    fun scoresForPlayer(playerId: Long): Flow<List<CategoryScore>> = db.sessionDao().observeScoresForPlayer(playerId)

    suspend fun session(id: Long): Session? = db.sessionDao().get(id)
    suspend fun scores(sessionId: Long): List<CategoryScore> = db.sessionDao().scoresFor(sessionId)
    suspend fun recommendations(sessionId: Long): List<Recommendation> = db.sessionDao().recommendationsFor(sessionId)
    suspend fun deleteSession(id: Long) = db.sessionDao().delete(id)

    fun shootingSessions(playerId: Long): Flow<List<ShootingSession>> = db.shootingDao().observeForPlayer(playerId)
    suspend fun shootingSession(id: Long): ShootingSession? = db.shootingDao().get(id)
    suspend fun deleteShootingSession(id: Long) = db.shootingDao().delete(id)

    fun shootingResult(s: ShootingSession): ShootingResult? =
        runCatching { AnalysisJson.decodeFromString(ShootingResult.serializer(), s.resultJson) }.getOrNull()

    /** The net a session was shot at (regulation for sessions saved before net size was recorded). */
    fun netSize(s: ShootingSession?): NetSize =
        s?.let { shootingResult(it) }?.let { NetSize(it.netWidthIn, it.netHeightIn, NetSize.REGULATION.postIn) }?.takeIf { it.valid }
            ?: NetSize.REGULATION

    /** Accuracy against the session's target, or null when no target was picked. */
    fun targetAccuracy(s: ShootingSession, shots: List<ShotRecord>): com.slapshot.app.stats.TargetAccuracy.Result? =
        com.slapshot.app.stats.Target.of(s.target)?.let { com.slapshot.app.stats.TargetAccuracy.session(shots, it, netSize(s)) }

    suspend fun shots(sessionId: Long): List<ShotRecord> = db.shootingDao().shotsFor(sessionId)
    fun shotsForPlayer(playerId: Long): Flow<List<ShotRecord>> = db.shootingDao().observeShotsForPlayer(playerId)

    /**
     * Stores a shooting session and one row per shot. [shots] is the combined list (heard and tracked); [tracked]
     * says whether puck tracking ran, which is what makes goals and misses meaningful.
     */
    suspend fun saveShooting(
        player: Player,
        distanceFt: Double,
        cameraBehindFt: Double,
        corners: NetCorners?,
        result: ShootingResult,
        videoPath: String?,
        shots: List<TrackedShot> = emptyList(),
        tracked: Boolean = false,
        detector: String = SHOOTING_DETECTOR,
        now: Long = System.currentTimeMillis(),
        shotType: String? = null,
        target: String? = null,
    ): Long {
        val speeds = if (shots.isNotEmpty()) shots.mapNotNull { it.mph } else result.speeds
        fun count(vararg calls: ShotCall) = shots.count { it.call in calls }
        return db.withTransaction {
            val id = db.shootingDao().insert(
                ShootingSession(
                    playerId = player.id, createdAt = now, distanceFt = distanceFt, cameraBehindFt = cameraBehindFt,
                    shots = if (shots.isNotEmpty()) shots.size else result.events.size,
                    posts = if (shots.isNotEmpty()) count(ShotCall.POST, ShotCall.CROSSBAR) else result.posts,
                    impacts = result.impacts,
                    avgMph = speeds.takeIf { it.isNotEmpty() }?.average(), maxMph = speeds.maxOrNull(),
                    netCorners = corners?.encode(), videoPath = videoPath,
                    resultJson = AnalysisJson.encodeToString(ShootingResult.serializer(), result),
                    detector = detector,
                    goals = if (tracked) count(ShotCall.GOAL) else null,
                    misses = if (tracked) count(ShotCall.MISS) else null,
                    shotType = shotType, target = target,
                ),
            )
            db.shootingDao().insertShots(shots.map { it.toRecord(id, player.id, now) })
            id
        }
    }

    fun poseSummary(session: Session): PoseSummary? = session.poseSummary?.let {
        runCatching { AnalysisJson.decodeFromString(PoseSummary.serializer(), it) }.getOrNull()
    }

    /** Validates and stores an analysis; returns the new session id. */
    suspend fun saveAnalysis(
        player: Player,
        shotType: ShotType,
        analysis: ShotAnalysis,
        model: String,
        videoPath: String?,
        pose: PoseSummary? = null,
        posePath: String? = null,
        now: Long = System.currentTimeMillis(),
    ): Long {
        if (!analysis.videoUsable) {
            throw AnalysisException(
                analysis.videoIssue.ifBlank { "The video could not be evaluated. Try again with the whole player in frame." },
            )
        }
        val known = Rubric.categories.map { it.key }.toSet()
        val cats = analysis.categories.filter { it.key in known }
        if (cats.isEmpty()) throw AnalysisException("The analysis had no usable scores. Try again.")

        val overall = Rubric.overall(shotType, cats)
        return db.withTransaction {
            val sessionId = db.sessionDao().insert(
                Session(
                    playerId = player.id,
                    createdAt = now,
                    shotType = shotType,
                    overallScore = overall,
                    summary = analysis.summary,
                    model = model,
                    rubricVersion = Rubric.VERSION,
                    strengths = analysis.strengths.joinToString("\n"),
                    weaknesses = analysis.weaknesses.joinToString("\n"),
                    shotsDetected = analysis.shotsDetected,
                    videoPath = videoPath,
                    poseSummary = pose?.let { AnalysisJson.encodeToString(PoseSummary.serializer(), it) },
                    posePath = posePath,
                ),
            )
            db.sessionDao().insertScores(
                cats.map { CategoryScore(sessionId = sessionId, category = it.key, score = it.score.coerceIn(0.0, 10.0), note = it.note) },
            )
            db.sessionDao().insertRecommendations(
                analysis.recommendations.sortedBy { it.priority }.mapIndexed { i, r ->
                    Recommendation(
                        sessionId = sessionId, priority = i + 1, text = r.text, drill = r.drill,
                        categoryKey = r.categoryKey.takeIf { it in known } ?: "",
                    )
                },
            )
            sessionId
        }
    }
}

private fun encodePts(pts: List<Pt>): String? =
    pts.takeIf { it.isNotEmpty() }?.joinToString(";") { "%.4f,%.4f".format(java.util.Locale.US, it.x, it.y) }

/** Inverse of the "x,y;x,y" encoding used for [ShotRecord.path] and [ShotRecord.impactPoint]. */
fun decodePts(s: String?): List<Pt> = s?.split(";")?.mapNotNull { pair ->
    val v = pair.split(",").mapNotNull { it.toDoubleOrNull() }
    if (v.size == 2) Pt(v[0], v[1]) else null
}.orEmpty()

fun TrackedShot.toRecord(sessionId: Long, playerId: Long, createdAt: Long) = ShotRecord(
    sessionId = sessionId, playerId = playerId, createdAt = createdAt, number = number,
    releaseMs = releaseMs, impactMs = impactMs, outcome = call.name, zone = zone, miss = miss,
    netXIn = netXIn, netYIn = netYIn, netSigmaIn = netSigmaIn, mph = mph, mphSource = mphSource,
    elevationDeg = elevationDeg, azimuthDeg = azimuthDeg, releaseDistanceFt = releaseDistanceFt,
    confidence = confidence, closeCall = closeCall, heardRing = heardRing,
    path = encodePts(path), impactPoint = encodePts(listOfNotNull(impactPoint)),
)

val ShotRecord.call: ShotCall get() = runCatching { ShotCall.valueOf(outcome) }.getOrDefault(ShotCall.UNKNOWN)
