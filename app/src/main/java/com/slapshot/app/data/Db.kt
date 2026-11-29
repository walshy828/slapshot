package com.slapshot.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface PlayerDao {
    @Query("SELECT * FROM players ORDER BY name")
    fun observeAll(): Flow<List<Player>>

    @Query("SELECT * FROM players WHERE id = :id")
    suspend fun get(id: Long): Player?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(player: Player): Long

    @Delete
    suspend fun delete(player: Player)
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE playerId = :playerId ORDER BY createdAt DESC")
    fun observeForPlayer(playerId: Long): Flow<List<Session>>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun get(id: Long): Session?

    @Query("SELECT * FROM category_scores WHERE sessionId = :sessionId")
    suspend fun scoresFor(sessionId: Long): List<CategoryScore>

    @Query("SELECT * FROM recommendations WHERE sessionId = :sessionId ORDER BY priority")
    suspend fun recommendationsFor(sessionId: Long): List<Recommendation>

    @Query(
        "SELECT cs.* FROM category_scores cs JOIN sessions s ON s.id = cs.sessionId WHERE s.playerId = :playerId",
    )
    fun observeScoresForPlayer(playerId: Long): Flow<List<CategoryScore>>

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insert(session: Session): Long

    @Insert
    suspend fun insertScores(scores: List<CategoryScore>)

    @Insert
    suspend fun insertRecommendations(recs: List<Recommendation>)
}

@Dao
interface ShootingDao {
    @Query("SELECT * FROM shooting_sessions WHERE playerId = :playerId ORDER BY createdAt DESC")
    fun observeForPlayer(playerId: Long): Flow<List<ShootingSession>>

    @Query("SELECT * FROM shooting_sessions WHERE id = :id")
    suspend fun get(id: Long): ShootingSession?

    @Insert
    suspend fun insert(session: ShootingSession): Long

    @Query("DELETE FROM shooting_sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insertShots(shots: List<ShotRecord>)

    @Query("SELECT * FROM shots WHERE sessionId = :sessionId ORDER BY number")
    suspend fun shotsFor(sessionId: Long): List<ShotRecord>

    @Query("SELECT * FROM shots WHERE playerId = :playerId ORDER BY createdAt, number")
    fun observeShotsForPlayer(playerId: Long): Flow<List<ShotRecord>>
}

@Database(
    entities = [Player::class, Session::class, CategoryScore::class, Recommendation::class, ShootingSession::class, ShotRecord::class],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun playerDao(): PlayerDao
    abstract fun sessionDao(): SessionDao
    abstract fun shootingDao(): ShootingDao

    companion object {
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recommendations ADD COLUMN categoryKey TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN poseSummary TEXT")
                db.execSQL("ALTER TABLE sessions ADD COLUMN posePath TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shooting_sessions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playerId` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`distanceFt` REAL NOT NULL, `cameraBehindFt` REAL NOT NULL, `shots` INTEGER NOT NULL, `posts` INTEGER NOT NULL, " +
                        "`impacts` INTEGER NOT NULL, `avgMph` REAL, `maxMph` REAL, `netCorners` TEXT, `videoPath` TEXT, " +
                        "`resultJson` TEXT NOT NULL, `detector` TEXT NOT NULL, " +
                        "FOREIGN KEY(`playerId`) REFERENCES `players`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shooting_sessions_playerId` ON `shooting_sessions` (`playerId`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shooting_sessions ADD COLUMN goals INTEGER")
                db.execSQL("ALTER TABLE shooting_sessions ADD COLUMN misses INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shots` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sessionId` INTEGER NOT NULL, `playerId` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `number` INTEGER NOT NULL, `releaseMs` REAL, `impactMs` REAL, " +
                        "`outcome` TEXT NOT NULL, `zone` TEXT, `miss` TEXT, `netXIn` REAL, `netYIn` REAL, `netSigmaIn` REAL, " +
                        "`mph` REAL, `mphSource` TEXT, `elevationDeg` REAL, `azimuthDeg` REAL, `releaseDistanceFt` REAL, " +
                        "`confidence` REAL, `closeCall` INTEGER NOT NULL, `heardRing` INTEGER NOT NULL, `path` TEXT, `impactPoint` TEXT, " +
                        "FOREIGN KEY(`sessionId`) REFERENCES `shooting_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shots_sessionId` ON `shots` (`sessionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shots_playerId` ON `shots` (`playerId`)")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shooting_sessions ADD COLUMN shotType TEXT")
                db.execSQL("ALTER TABLE shooting_sessions ADD COLUMN target TEXT")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "slapshot.db")
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .fallbackToDestructiveMigration(true)
                .build()
    }
}
