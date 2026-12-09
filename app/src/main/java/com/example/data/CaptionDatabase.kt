package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "caption_sessions")
data class CaptionSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAtMs: Long,
    val engineMode: String,
    val sourceMode: String,
    val primaryLanguage: String
)

@Entity(
    tableName = "caption_segments",
    foreignKeys = [
        ForeignKey(
            entity = CaptionSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class CaptionSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val timestampMs: Long,
    val detectedLanguage: String,
    val originalText: String,
    val vietnameseText: String
)

data class SessionWithSegments(
    @Embedded val session: CaptionSessionEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "sessionId"
    )
    val segments: List<CaptionSegmentEntity>
)

@Dao
interface CaptionDao {
    @Transaction
    @Query("SELECT * FROM caption_sessions ORDER BY createdAtMs DESC")
    fun observeAllSessions(): Flow<List<SessionWithSegments>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: CaptionSessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegment(segment: CaptionSegmentEntity): Long

    @Query("UPDATE caption_sessions SET primaryLanguage = :language WHERE id = :sessionId")
    suspend fun updateSessionLanguage(sessionId: Long, language: String)

    @Query("DELETE FROM caption_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Query("DELETE FROM caption_sessions")
    suspend fun clearAllSessions()
}

@Database(
    entities = [CaptionSessionEntity::class, CaptionSegmentEntity::class],
    version = 1,
    exportSchema = false
)
abstract class CaptionDatabase : RoomDatabase() {
    abstract fun captionDao(): CaptionDao

    companion object {
        @Volatile
        private var INSTANCE: CaptionDatabase? = null

        fun getInstance(context: Context): CaptionDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CaptionDatabase::class.java,
                    "phu_de_ai.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

class CaptionHistoryRepository(private val dao: CaptionDao) {
    val sessions: Flow<List<SessionWithSegments>> = dao.observeAllSessions()

    suspend fun createSession(
        title: String,
        engineMode: CaptionEngineMode,
        sourceMode: AudioSourceMode
    ): Long {
        return dao.insertSession(
            CaptionSessionEntity(
                title = title,
                createdAtMs = System.currentTimeMillis(),
                engineMode = engineMode.badge,
                sourceMode = sourceMode.title,
                primaryLanguage = "AUTO"
            )
        )
    }

    suspend fun addSegment(
        sessionId: Long,
        detectedLanguage: String,
        originalText: String,
        vietnameseText: String,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        dao.insertSegment(
            CaptionSegmentEntity(
                sessionId = sessionId,
                timestampMs = timestampMs,
                detectedLanguage = detectedLanguage,
                originalText = originalText,
                vietnameseText = vietnameseText
            )
        )
        if (detectedLanguage.isNotBlank() && detectedLanguage != "AUTO") {
            dao.updateSessionLanguage(sessionId, detectedLanguage)
        }
    }

    suspend fun deleteSession(sessionId: Long) = dao.deleteSession(sessionId)

    suspend fun clearAll() = dao.clearAllSessions()
}
