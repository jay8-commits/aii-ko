package com.example.data

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.model.ApiProfile
import com.example.data.model.MemoryCategory
import com.example.data.remote.AiProviderService
import com.example.data.remote.MemoryTagParser
import com.example.data.remote.StreamEvent
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class StreamingUiState(
    val isStreaming: Boolean = false,
    val sessionId: String? = null,
    val messageId: String? = null,
    val content: String = "",
)

/**
 * Application-scoped coordinator so AI generation continues uninterrupted across
 * screen locks, Back navigation, configuration changes, switching chats, and backgrounding,
 * while throttling UI updates, checkpointing partial replies to Room, and guaranteeing
 * final persistence even if stopped or cancelled.
 */
class ChatGenerationCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDatabase.getInstance(appContext)
    private val repository = ChatRepository(db.chatSessionDao(), db.chatMessageDao(), db.memoryDao())
    private val aiService = AiProviderService()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _activeStreams = MutableStateFlow<Map<String, StreamingUiState>>(emptyMap())
    val activeStreams: StateFlow<Map<String, StreamingUiState>> = _activeStreams.asStateFlow()

    fun startGeneration(
        sessionId: String,
        profile: ApiProfile,
        autoMemoryEnabled: Boolean,
        customSystemPrompt: String,
    ) {
        activeJobs.remove(sessionId)?.cancel()
        val assistantId = UUID.randomUUID().toString()

        val job = scope.launch {
            val history = repository.getMessagesOnce(sessionId)
            val enabledMemories = repository.getEnabledMemories()
            val lastCreated = history.maxOfOrNull { it.createdAt } ?: 0L
            val createdAt = maxOf(System.currentTimeMillis(), lastCreated + 1L)

            val placeholder = ChatMessageEntity(
                id = assistantId,
                sessionId = sessionId,
                role = "assistant",
                content = "",
                modelUsed = profile.selectedModel,
                providerName = profile.provider.shortName,
                createdAt = createdAt,
            )
            repository.upsertMessage(placeholder)

            _activeStreams.update { map ->
                map + (
                    sessionId to StreamingUiState(
                        isStreaming = true,
                        sessionId = sessionId,
                        messageId = assistantId,
                        content = "",
                    )
                    )
            }

            val buffer = StringBuilder()
            var tokenInfo = ""
            var errorText: String? = null
            var wasCancelled = false
            var lastUiEmitMs = 0L
            var lastDbCheckpointMs = System.currentTimeMillis()

            try {
                aiService.streamChat(
                    profile = profile,
                    history = history,
                    memories = enabledMemories,
                    autoMemoryEnabled = autoMemoryEnabled,
                    customSystemPrompt = customSystemPrompt,
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> {
                            buffer.append(event.text)
                            val now = System.currentTimeMillis()
                            if (now - lastUiEmitMs >= 65L) {
                                lastUiEmitMs = now
                                val visible = MemoryTagParser.stripPartialStreamingTag(buffer.toString())
                                _activeStreams.update { map ->
                                    val cur = map[sessionId]
                                    if (cur != null && cur.messageId == assistantId) {
                                        map + (sessionId to cur.copy(content = visible))
                                    } else {
                                        map
                                    }
                                }
                                if (now - lastDbCheckpointMs >= 1200L && visible.isNotBlank()) {
                                    lastDbCheckpointMs = now
                                    repository.upsertMessage(placeholder.copy(content = visible))
                                }
                            }
                        }

                        is StreamEvent.Meta -> {
                            tokenInfo = listOf(event.tokenInfo, event.rateLimitNote)
                                .filter { it.isNotBlank() }
                                .joinToString(" • ")
                        }

                        StreamEvent.Completed -> Unit

                        is StreamEvent.Error -> {
                            errorText = event.message
                        }
                    }
                }
            } catch (_: CancellationException) {
                wasCancelled = true
            } catch (t: Throwable) {
                errorText = t.message ?: "Unexpected generation error."
            } finally {
                withContext(NonCancellable) {
                    val parsed = MemoryTagParser.extract(buffer.toString())
                    val savedMemoryNotes = mutableListOf<String>()
                    if (autoMemoryEnabled && !wasCancelled) {
                        parsed.extractedMemories.forEach { (cat, fact) ->
                            if (repository.addMemoryIfUnique(fact, cat)) {
                                savedMemoryNotes.add(fact)
                            }
                        }
                        if (savedMemoryNotes.isEmpty() && errorText == null) {
                            val lastUserText = history.lastOrNull { it.role == "user" }?.content.orEmpty()
                            extractExplicitRememberRequest(lastUserText)?.let { explicitFact ->
                                if (repository.addMemoryIfUnique(explicitFact, MemoryCategory.NOTE.label)) {
                                    savedMemoryNotes.add(explicitFact)
                                }
                            }
                        }
                    }

                    val finalContent = when {
                        parsed.cleanDisplayText.isNotBlank() && errorText != null ->
                            "${parsed.cleanDisplayText}\n\n> ⚠️ $errorText"
                        parsed.cleanDisplayText.isNotBlank() -> parsed.cleanDisplayText
                        errorText != null -> errorText!!
                        wasCancelled -> "Generation stopped."
                        else -> "No response received from provider."
                    }

                    val isPureError = errorText != null && parsed.cleanDisplayText.isBlank()

                    runCatching {
                        repository.upsertMessage(
                            placeholder.copy(
                                content = finalContent,
                                tokenInfo = tokenInfo,
                                memorySavedNote = savedMemoryNotes.joinToString(" • "),
                                isError = isPureError,
                            )
                        )
                        repository.updateSessionTimestamp(sessionId, System.currentTimeMillis())
                    }

                    _activeStreams.update { map ->
                        val cur = map[sessionId]
                        if (cur?.messageId == assistantId) map - sessionId else map
                    }
                    activeJobs.remove(sessionId)
                }
            }
        }

        activeJobs[sessionId] = job
    }

    fun stopGeneration(sessionId: String? = null) {
        if (sessionId != null) {
            activeJobs.remove(sessionId)?.cancel()
            _activeStreams.update { it - sessionId }
        } else {
            val keys = activeJobs.keys.toList()
            keys.forEach { activeJobs.remove(it)?.cancel() }
            _activeStreams.value = emptyMap()
        }
    }

    suspend fun stopGenerationAndAwait(sessionId: String) {
        val job = activeJobs.remove(sessionId)
        if (job != null) {
            job.cancelAndJoin()
        }
        _activeStreams.update { it - sessionId }
    }

    fun repairInterruptedPlaceholders(sessionId: String) {
        if (_activeStreams.value[sessionId]?.isStreaming == true) return
        scope.launch {
            val messages = repository.getMessagesOnce(sessionId)
            messages.filter { it.role == "assistant" && it.content.isBlank() && !it.isError }
                .forEach { orphan ->
                    repository.upsertMessage(
                        orphan.copy(
                            content = "Interrupted before response finished. Tap Retry to continue.",
                            isError = true,
                        )
                    )
                }
        }
    }

    private fun extractExplicitRememberRequest(userText: String): String? {
        val trimmed = userText.trim()
        if (trimmed.length < 12) return null
        val triggers = listOf(
            Regex("""^(?:please\s+)?remember\s+(?:that\s+)?(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""^(?:pakitandaan|tandaan\s+mo|wag\s+mong\s+kalimutan|huwag\s+mong\s+kakalimutan)\s+(?:na\s+)?(.+)$""", RegexOption.IGNORE_CASE),
            Regex("""^save\s+(?:this\s+)?to\s+memory[:\s]+(.+)$""", RegexOption.IGNORE_CASE),
        )
        for (pattern in triggers) {
            val match = pattern.find(trimmed)
            val captured = match?.groupValues?.getOrNull(1)?.trim()
            if (!captured.isNullOrBlank() && captured.length >= 4) {
                return captured.take(240)
            }
        }
        return null
    }

    companion object {
        @Volatile
        private var INSTANCE: ChatGenerationCoordinator? = null

        fun getInstance(context: Context): ChatGenerationCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ChatGenerationCoordinator(context).also { INSTANCE = it }
            }
        }
    }
}
