package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatSessionDao {
    @Query("SELECT * FROM chat_sessions ORDER BY isPinned DESC, updatedAt DESC")
    fun observeAllSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: String): ChatSessionEntity?

    // Uses @Upsert (ON CONFLICT DO UPDATE) instead of REPLACE so child chat_messages are never cascade-deleted.
    @Upsert
    suspend fun upsertSession(session: ChatSessionEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSessionIfAbsent(session: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET providerName = :providerName, modelId = :modelId, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionActivity(sessionId: String, providerName: String, modelId: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateTimestamp(sessionId: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET title = :title, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateTitle(sessionId: String, title: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET isPinned = :pinned WHERE id = :sessionId")
    suspend fun updatePinned(sessionId: String, pinned: Boolean)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()
}

@Dao
interface ChatMessageDao {
    @Query(
        "SELECT * FROM chat_messages WHERE sessionId = :sessionId " +
            "ORDER BY createdAt ASC, CASE WHEN role = 'user' THEN 0 ELSE 1 END ASC, id ASC"
    )
    fun observeMessagesForSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query(
        "SELECT * FROM chat_messages WHERE sessionId = :sessionId " +
            "ORDER BY createdAt ASC, CASE WHEN role = 'user' THEN 0 ELSE 1 END ASC, id ASC"
    )
    suspend fun getMessagesForSessionOnce(sessionId: String): List<ChatMessageEntity>

    @Upsert
    suspend fun upsertMessage(message: ChatMessageEntity)

    @Update
    suspend fun updateMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: String)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND createdAt >= :fromTimestamp")
    suspend fun deleteMessagesFrom(sessionId: String, fromTimestamp: Long)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAllMemories(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE isEnabled = 1 ORDER BY updatedAt DESC")
    suspend fun getEnabledMemoriesOnce(): List<MemoryEntity>

    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    suspend fun getAllMemoriesOnce(): List<MemoryEntity>

    @Upsert
    suspend fun upsertMemory(memory: MemoryEntity)

    @Query("UPDATE memories SET isEnabled = :enabled, updatedAt = :updatedAt WHERE id = :memoryId")
    suspend fun setMemoryEnabled(memoryId: String, enabled: Boolean, updatedAt: Long)

    @Query("DELETE FROM memories WHERE id = :memoryId")
    suspend fun deleteMemory(memoryId: String)

    @Query("DELETE FROM memories")
    suspend fun clearAllMemories()
}
