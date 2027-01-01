package com.phonepilot.android.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "runs")
data class RunRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goal: String,
    val status: String,
    val startedAt: Long,
    val endedAt: Long?,
    val summary: String,
    val stepsJson: String,
    /** JSON list of ChatAttachment for this turn. */
    @ColumnInfo(defaultValue = "'[]'")
    val attachmentsJson: String = "[]",
    /** Conversation this turn belongs to. Migration 2→3 assigns all old turns to session 1. */
    @ColumnInfo(defaultValue = "1")
    val sessionId: Long = 1
)

@Entity(tableName = "sessions")
data class SessionRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class SessionSummary(
    val id: Long,
    val title: String,
    val updatedAt: Long,
    val turnCount: Int
)

@Dao
interface RunDao {
    @Insert
    suspend fun insert(record: RunRecord): Long

    @Query("SELECT * FROM runs ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<RunRecord>

    @Query("SELECT * FROM runs ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RunRecord>>

    @Query("SELECT * FROM runs WHERE sessionId = :sessionId ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recentForSession(sessionId: Long, limit: Int): List<RunRecord>

    @Query("SELECT * FROM runs WHERE sessionId = :sessionId ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecentForSession(sessionId: Long, limit: Int): Flow<List<RunRecord>>

    @Query("SELECT * FROM runs WHERE sessionId = :sessionId ORDER BY startedAt ASC")
    suspend fun runsForSession(sessionId: Long): List<RunRecord>

    @Query("DELETE FROM runs WHERE sessionId = :sessionId")
    suspend fun clearSession(sessionId: Long)

    @Query("DELETE FROM runs")
    suspend fun clear()
}

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionRecord): Long

    @Query("SELECT * FROM sessions WHERE id = :id LIMIT 1")
    suspend fun get(id: Long): SessionRecord?

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC, id DESC")
    suspend fun all(): List<SessionRecord>

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int

    @Query(
        "SELECT s.id AS id, s.title AS title, s.updatedAt AS updatedAt, COUNT(r.id) AS turnCount " +
            "FROM sessions s LEFT JOIN runs r ON r.sessionId = s.id " +
            "GROUP BY s.id ORDER BY s.updatedAt DESC, s.id DESC"
    )
    fun observeSummaries(): Flow<List<SessionSummary>>

    @Query("SELECT COUNT(*) FROM runs WHERE sessionId = :sessionId")
    suspend fun runCount(sessionId: Long): Int

    @Query("UPDATE sessions SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("UPDATE sessions SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun retitle(id: Long, title: String, updatedAt: Long)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [RunRecord::class, SessionRecord::class], version = 3, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun runDao(): RunDao
    abstract fun sessionDao(): SessionDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE runs ADD COLUMN attachmentsJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sessions (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "title TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL)"
                )
                db.execSQL("ALTER TABLE runs ADD COLUMN sessionId INTEGER NOT NULL DEFAULT 1")
                // Keep existing conversations: all old turns become one historical session.
                db.execSQL(
                    "INSERT INTO sessions (id, title, createdAt, updatedAt) " +
                        "SELECT 1, '历史会话', MIN(startedAt), MAX(COALESCE(endedAt, startedAt)) " +
                        "FROM runs HAVING COUNT(*) > 0"
                )
            }
        }
    }
}
