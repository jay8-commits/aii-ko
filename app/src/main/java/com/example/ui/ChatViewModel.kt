package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ChatGenerationCoordinator
import com.example.data.StreamingUiState
import com.example.data.local.AppDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.MemoryEntity
import com.example.data.local.PreferencesRepository
import com.example.data.local.UserPreferencesState
import com.example.data.media.MediaProcessor
import com.example.data.model.AiProvider
import com.example.data.model.ApiProfile
import com.example.data.model.MediaAttachment
import com.example.data.model.MemoryCategory
import com.example.data.model.ThemeMode
import com.example.data.remote.AiProviderService
import com.example.data.repository.ChatRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface AppDestination {
    data object Chat : AppDestination
    data object Providers : AppDestination
    data object Memories : AppDestination
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val repository = ChatRepository(db.chatSessionDao(), db.chatMessageDao(), db.memoryDao())
    private val prefsRepository = PreferencesRepository(application)
    private val aiService = AiProviderService()
    private val coordinator = ChatGenerationCoordinator.getInstance(application)

    val preferences: StateFlow<UserPreferencesState> = prefsRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferencesState())

    val sessions: StateFlow<List<ChatSessionEntity>> = repository.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<MemoryEntity>> = repository.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    val activeMessages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeMessages(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val streamingState: StateFlow<StreamingUiState> = coordinator.streamingState

    val isStreaming: StateFlow<Boolean> = coordinator.streamingState
        .map { it.isStreaming }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _destination = MutableStateFlow<AppDestination>(AppDestination.Chat)
    val destination: StateFlow<AppDestination> = _destination.asStateFlow()

    private val _pendingAttachments = MutableStateFlow<List<MediaAttachment>>(emptyList())
    val pendingAttachments: StateFlow<List<MediaAttachment>> = _pendingAttachments.asStateFlow()

    private val _isAttachingMedia = MutableStateFlow(false)
    val isAttachingMedia: StateFlow<Boolean> = _isAttachingMedia.asStateFlow()

    private val _draftText = MutableStateFlow("")
    val draftText: StateFlow<String> = _draftText.asStateFlow()

    private val _isDetectingProvider = MutableStateFlow(false)
    val isDetectingProvider: StateFlow<Boolean> = _isDetectingProvider.asStateFlow()

    private val _detectionMessage = MutableStateFlow<String?>(null)
    val detectionMessage: StateFlow<String?> = _detectionMessage.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    private var draftSaveJob: Job? = null

    init {
        viewModelScope.launch {
            val snapshot = prefsRepository.getInitialSnapshot()
            if (snapshot.draftComposerText.isNotEmpty() && _draftText.value.isEmpty()) {
                _draftText.value = snapshot.draftComposerText
            }
            val activeStreamSession = coordinator.streamingState.value.sessionId
            val restoredId = activeStreamSession ?: snapshot.lastActiveSessionId
            if (restoredId != null && _activeSessionId.value == null) {
                val exists = repository.getSession(restoredId) != null
                if (exists) {
                    _activeSessionId.value = restoredId
                    coordinator.repairInterruptedPlaceholders(restoredId)
                }
            }
        }
    }

    fun navigateTo(dest: AppDestination) {
        _destination.value = dest
    }

    fun updateDraftText(newText: String) {
        _draftText.value = newText
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(350L)
            prefsRepository.setDraftComposerText(newText)
        }
    }

    fun startNewChat() {
        _activeSessionId.value = null
        _pendingAttachments.value = emptyList()
        _destination.value = AppDestination.Chat
        viewModelScope.launch {
            prefsRepository.setLastActiveSessionId(null)
        }
    }

    fun selectSession(sessionId: String) {
        _activeSessionId.value = sessionId
        _destination.value = AppDestination.Chat
        coordinator.repairInterruptedPlaceholders(sessionId)
        viewModelScope.launch {
            prefsRepository.setLastActiveSessionId(sessionId)
        }
    }

    fun renameSession(sessionId: String, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            repository.renameSession(sessionId, newTitle)
        }
    }

    fun togglePinSession(sessionId: String, currentPinned: Boolean) {
        viewModelScope.launch {
            repository.togglePinSession(sessionId, !currentPinned)
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = null
                prefsRepository.setLastActiveSessionId(null)
            }
            repository.deleteSession(sessionId)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            prefsRepository.setThemeMode(mode)
        }
    }

    fun setAutoMemoryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoMemoryEnabled(enabled)
        }
    }

    fun setCustomSystemPrompt(prompt: String) {
        viewModelScope.launch {
            prefsRepository.setCustomSystemPrompt(prompt)
            _snackbarEvents.tryEmit("System instructions saved")
        }
    }

    fun attachMediaUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isAttachingMedia.value = true
            val imported = uris.mapNotNull { uri ->
                MediaProcessor.importUriToPrivateStorage(getApplication(), uri)
            }
            if (imported.isNotEmpty()) {
                _pendingAttachments.value = _pendingAttachments.value + imported
            } else {
                _snackbarEvents.tryEmit("Could not read selected media file(s).")
            }
            _isAttachingMedia.value = false
        }
    }

    fun removePendingAttachment(id: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
    }

    fun sendMessage(rawText: String = _draftText.value) {
        val text = rawText.trim()
        val attachments = _pendingAttachments.value
        if (text.isEmpty() && attachments.isEmpty()) return

        val profile = preferences.value.activeProfile
        if (profile == null) {
            _snackbarEvents.tryEmit("Add an API key first in API Keys & Credits.")
            _destination.value = AppDestination.Providers
            return
        }

        _pendingAttachments.value = emptyList()
        _draftText.value = ""

        viewModelScope.launch {
            prefsRepository.setDraftComposerText("")
            val now = System.currentTimeMillis()
            val sessionId = _activeSessionId.value ?: UUID.randomUUID().toString().also { newId ->
                val autoTitle = buildSessionTitle(text, attachments)
                repository.upsertSession(
                    ChatSessionEntity(
                        id = newId,
                        title = autoTitle,
                        providerName = profile.provider.shortName,
                        modelId = profile.selectedModel,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
                _activeSessionId.value = newId
                prefsRepository.setLastActiveSessionId(newId)
            }

            repository.getSession(sessionId)?.let { existing ->
                repository.upsertSession(
                    existing.copy(
                        providerName = profile.provider.shortName,
                        modelId = profile.selectedModel,
                        updatedAt = now,
                    )
                )
            }

            val userMsg = ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                role = "user",
                content = text,
                attachmentsJson = ChatMessageEntity.serializeAttachments(attachments),
                createdAt = now,
            )
            repository.upsertMessage(userMsg)

            val prefs = preferences.value
            coordinator.startGeneration(
                sessionId = sessionId,
                profile = profile,
                autoMemoryEnabled = prefs.autoMemoryEnabled,
                customSystemPrompt = prefs.customSystemPrompt,
            )
        }
    }

    fun regenerateFromMessage(assistantMessage: ChatMessageEntity) {
        val profile = preferences.value.activeProfile ?: return
        val sessionId = assistantMessage.sessionId
        viewModelScope.launch {
            coordinator.stopGeneration()
            repository.deleteMessagesFrom(sessionId, assistantMessage.createdAt)
            val prefs = preferences.value
            coordinator.startGeneration(
                sessionId = sessionId,
                profile = profile,
                autoMemoryEnabled = prefs.autoMemoryEnabled,
                customSystemPrompt = prefs.customSystemPrompt,
            )
        }
    }

    fun editAndResendMessage(userMessage: ChatMessageEntity, updatedText: String) {
        val trimmed = updatedText.trim()
        if (trimmed.isEmpty() && userMessage.parsedAttachments().isEmpty()) return
        val profile = preferences.value.activeProfile ?: return
        val sessionId = userMessage.sessionId
        viewModelScope.launch {
            coordinator.stopGeneration()
            repository.deleteMessagesFrom(sessionId, userMessage.createdAt + 1L)
            repository.upsertMessage(userMessage.copy(content = trimmed))
            val prefs = preferences.value
            coordinator.startGeneration(
                sessionId = sessionId,
                profile = profile,
                autoMemoryEnabled = prefs.autoMemoryEnabled,
                customSystemPrompt = prefs.customSystemPrompt,
            )
        }
    }

    fun stopStreaming() {
        coordinator.stopGeneration()
    }

    fun saveAndVerifyProfile(
        existingId: String?,
        label: String,
        provider: AiProvider,
        apiKey: String,
        baseUrl: String,
        preferredModel: String,
    ) {
        viewModelScope.launch {
            _isDetectingProvider.value = true
            _detectionMessage.value = "Detecting models & checking credits..."
            val cleanBase = baseUrl.trim().ifBlank { provider.defaultBaseUrl }
            val draft = ApiProfile(
                id = existingId ?: UUID.randomUUID().toString(),
                label = label.trim().ifBlank { provider.shortName },
                provider = provider,
                apiKey = apiKey.trim(),
                baseUrl = cleanBase,
                selectedModel = preferredModel.trim().ifBlank {
                    provider.defaultModels.firstOrNull().orEmpty()
                },
            )
            val result = aiService.detectModelsAndCredits(draft)
            val chosenModel = when {
                draft.selectedModel.isNotBlank() &&
                    (result.models.any { it.id == draft.selectedModel } || result.models.isEmpty()) -> draft.selectedModel
                result.models.isNotEmpty() -> result.models.first().id
                else -> draft.selectedModel
            }
            val finalProfile = draft.copy(
                selectedModel = chosenModel,
                detectedModels = result.models,
                creditInfo = result.creditInfo,
                lastVerifiedMs = System.currentTimeMillis(),
            )
            prefsRepository.upsertProfile(finalProfile, makeActive = true)
            _isDetectingProvider.value = false
            _detectionMessage.value = result.errorMessage
                ?: "Connected: ${result.models.size} models • ${result.creditInfo.balanceDisplay}"
            _snackbarEvents.tryEmit(
                result.errorMessage ?: "${finalProfile.label} ready (${result.creditInfo.balanceDisplay})"
            )
        }
    }

    fun refreshActiveProfileModelsAndCredits() {
        val profile = preferences.value.activeProfile ?: return
        viewModelScope.launch {
            _isDetectingProvider.value = true
            _detectionMessage.value = "Refreshing models & credits..."
            val result = aiService.detectModelsAndCredits(profile)
            val updatedModel = if (profile.selectedModel.isBlank() && result.models.isNotEmpty()) {
                result.models.first().id
            } else {
                profile.selectedModel
            }
            prefsRepository.upsertProfile(
                profile.copy(
                    selectedModel = updatedModel,
                    detectedModels = result.models,
                    creditInfo = result.creditInfo,
                    lastVerifiedMs = System.currentTimeMillis(),
                ),
                makeActive = true,
            )
            _isDetectingProvider.value = false
            _detectionMessage.value = result.errorMessage
                ?: "${result.models.size} models • ${result.creditInfo.balanceDisplay}"
            _snackbarEvents.tryEmit(result.errorMessage ?: "Updated: ${result.creditInfo.balanceDisplay}")
        }
    }

    fun switchActiveProfile(profileId: String) {
        viewModelScope.launch {
            prefsRepository.setActiveProfileId(profileId)
        }
    }

    fun selectModelForActiveProfile(modelId: String) {
        val active = preferences.value.activeProfile ?: return
        viewModelScope.launch {
            prefsRepository.upsertProfile(active.copy(selectedModel = modelId), makeActive = true)
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            prefsRepository.deleteProfile(profileId)
            _snackbarEvents.tryEmit("API profile removed")
        }
    }

    fun saveMemory(id: String? = null, content: String, category: String) {
        if (content.isBlank()) return
        viewModelScope.launch {
            repository.saveOrUpdateMemory(id = id, content = content, category = category)
            _snackbarEvents.tryEmit("Memory saved")
        }
    }

    fun saveMessageToMemory(content: String) {
        val snippet = content.trim().replace("\n", " ").take(240)
        if (snippet.isBlank()) return
        viewModelScope.launch {
            val added = repository.addMemoryIfUnique(snippet, MemoryCategory.NOTE.label)
            _snackbarEvents.tryEmit(if (added) "Saved to Smart Memory" else "Already in Smart Memory")
        }
    }

    fun toggleMemoryEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.setMemoryEnabled(id, enabled)
        }
    }

    fun deleteMemory(id: String) {
        viewModelScope.launch {
            repository.deleteMemory(id)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repository.clearAllMemories()
            _snackbarEvents.tryEmit("All memories cleared")
        }
    }

    fun clearDetectionBanner() {
        _detectionMessage.value = null
    }

    private fun buildSessionTitle(text: String, attachments: List<MediaAttachment>): String {
        if (text.isNotBlank()) {
            return text.replace("\n", " ").take(42).let {
                if (text.length > 42) "$it…" else it
            }
        }
        val images = attachments.count { it.kind.name == "IMAGE" }
        val videos = attachments.count { it.kind.name == "VIDEO" }
        return buildString {
            if (images > 0) append("$images photo${if (images > 1) "s" else ""}")
            if (images > 0 && videos > 0) append(" & ")
            if (videos > 0) append("$videos video${if (videos > 1) "s" else ""}")
        }.ifBlank { "New Chat" }
    }
}
