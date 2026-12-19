package com.example.data.repository

import com.example.data.local.ChatMessageDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionDao
import com.example.data.local.ChatSessionEntity
import com.example.data.local.MemoryDao
import com.example.data.local.MemoryEntity
import com.example.data.model.MemoryCategory
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ChatRepository(
    private val sessionDao: ChatSessionDao,
    private val messageDao: ChatMessageDao,
    private val memoryDao: MemoryDao,
) {
    val sessions: Flow<List<ChatSessionEntity>> = sessionDao.observeAllSessions()
    val memories: Flow<List<MemoryEntity>> = memoryDao.observeAllMemories()

    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>> =
        messageDao.observeMessagesForSession(sessionId)

    suspend fun getMessagesOnce(sessionId: String): List<ChatMessageEntity> =
        messageDao.getMessagesForSessionOnce(sessionId)

    suspend fun getSession(sessionId: String): ChatSessionEntity? =
        sessionDao.getSessionById(sessionId)

    suspend fun upsertSession(session: ChatSessionEntity) =
        sessionDao.upsertSession(session)

    suspend fun ensureSessionAndRecordActivity(session: ChatSessionEntity) {
        val inserted = sessionDao.insertSessionIfAbsent(session)
        if (inserted == -1L) {
            sessionDao.updateSessionActivity(
                sessionId = session.id,
                providerName = session.providerName,
                modelId = session.modelId,
                updatedAt = session.updatedAt,
            )
        }
    }

    suspend fun updateSessionTimestamp(sessionId: String, updatedAt: Long = System.currentTimeMillis()) =
        sessionDao.updateTimestamp(sessionId, updatedAt)

    suspend fun renameSession(sessionId: String, title: String) =
        sessionDao.updateTitle(sessionId, title.trim(), System.currentTimeMillis())

    suspend fun togglePinSession(sessionId: String, pinned: Boolean) =
        sessionDao.updatePinned(sessionId, pinned)

    suspend fun deleteSession(sessionId: String) =
        sessionDao.deleteSession(sessionId)

    suspend fun upsertMessage(message: ChatMessageEntity) =
        messageDao.upsertMessage(message)

    suspend fun deleteMessagesFrom(sessionId: String, fromTimestamp: Long) =
        messageDao.deleteMessagesFrom(sessionId, fromTimestamp)

    suspend fun getEnabledMemories(): List<MemoryEntity> =
        memoryDao.getEnabledMemoriesOnce()

    suspend fun addMemoryIfUnique(content: String, category: String): Boolean {
        val cleaned = content.trim()
        if (cleaned.isBlank()) return false
        val existing = memoryDao.getAllMemoriesOnce()
        val duplicate = existing.any {
            it.content.equals(cleaned, ignoreCase = true) ||
                it.content.lowercase().contains(cleaned.lowercase()) && cleaned.length > 15
        }
        if (duplicate) return false
        val now = System.currentTimeMillis()
        memoryDao.upsertMemory(
            MemoryEntity(
                id = UUID.randomUUID().toString(),
                content = cleaned,
                category = category.ifBlank { MemoryCategory.NOTE.label },
                isEnabled = true,
                createdAt = now,
                updatedAt = now,
            )
        )
        return true
    }

    suspend fun saveOrUpdateMemory(
        id: String? = null,
        content: String,
        category: String,
        isEnabled: Boolean = true,
    ) {
        val now = System.currentTimeMillis()
        memoryDao.upsertMemory(
            MemoryEntity(
                id = id ?: UUID.randomUUID().toString(),
                content = content.trim(),
                category = category.ifBlank { MemoryCategory.NOTE.label },
                isEnabled = isEnabled,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun setMemoryEnabled(id: String, enabled: Boolean) =
        memoryDao.setMemoryEnabled(id, enabled, System.currentTimeMillis())

    suspend fun deleteMemory(id: String) =
        memoryDao.deleteMemory(id)

    suspend fun clearAllMemories() =
        memoryDao.clearAllMemories()
}
