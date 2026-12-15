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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

data class StreamingUiState(
    val isStreaming: Boolean = false,
    val sessionId: String? = null,
    val messageId: String? = null,
    val content: String = "",
)

/**
 * Application-scoped coordinator so AI generation continues uninterrupted across
 * screen locks, Back navigation, configuration changes, and backgrounding, while
 * throttling UI updates and checkpointing partial replies to Room.
 */
class ChatGenerationCoordinator private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val db = AppDatabase.getInstance(appContext)
    private val repository = ChatRepository(db.chatSessionDao(), db.chatMessageDao(), db.memoryDao())
    private val aiService = AiProviderService()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _streamingState = MutableStateFlow(StreamingUiState())
    val streamingState: StateFlow<StreamingUiState> = _streamingState.asStateFlow()

    fun startGeneration(
        sessionId: String,
        profile: ApiProfile,
        autoMemoryEnabled: Boolean,
        customSystemPrompt: String,
    ) {
        activeJob?.cancel()
        val assistantId = UUID.randomUUID().toString()
        val createdAt = System.currentTimeMillis()

        activeJob = scope.launch {
            _streamingState.value = StreamingUiState(
                isStreaming = true,
                sessionId = sessionId,
                messageId = assistantId,
                content = "",
            )

            val history = repository.getMessagesOnce(sessionId)
            val enabledMemories = repository.getEnabledMemories()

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

            val buffer = StringBuilder()
            var tokenInfo = ""
            var errorText: String? = null
            var lastUiEmitMs = 0L
            var lastDbCheckpointMs = System.currentTimeMillis()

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
                            _streamingState.value = _streamingState.value.copy(content = visible)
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

            val parsed = MemoryTagParser.extract(buffer.toString())
            val savedMemoryNotes = mutableListOf<String>()
            if (autoMemoryEnabled) {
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
                parsed.cleanDisplayText.isNotBlank() -> parsed.cleanDisplayText
                errorText != null -> errorText!!
                else -> "No response received from provider."
            }

            repository.upsertMessage(
                placeholder.copy(
                    content = finalContent,
                    tokenInfo = tokenInfo,
                    memorySavedNote = savedMemoryNotes.joinToString(" • "),
                    isError = errorText != null && parsed.cleanDisplayText.isBlank(),
                )
            )

            _streamingState.value = StreamingUiState()
        }
    }

    fun stopGeneration() {
        val current = _streamingState.value
        activeJob?.cancel()
        activeJob = null
        _streamingState.value = StreamingUiState()

        val msgId = current.messageId
        val sessId = current.sessionId
        if (msgId != null && sessId != null) {
            scope.launch {
                val existing = repository.getMessagesOnce(sessId).firstOrNull { it.id == msgId }
                if (existing != null && existing.content.isBlank()) {
                    repository.upsertMessage(
                        existing.copy(
                            content = current.content.ifBlank { "Generation stopped." }
                        )
                    )
                }
            }
        }
    }

    fun repairInterruptedPlaceholders(sessionId: String) {
        if (_streamingState.value.isStreaming && _streamingState.value.sessionId == sessionId) return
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
