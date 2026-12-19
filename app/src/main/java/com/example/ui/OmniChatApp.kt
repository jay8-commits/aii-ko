package com.example.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.StreamingUiState
import com.example.ui.components.ChatComposerBar
import com.example.ui.components.ChatMessageBubble
import com.example.ui.components.EmptyChatWelcomeView
import com.example.ui.components.ModelAndCreditQuickSheet
import com.example.ui.components.SidebarDrawerContent
import com.example.ui.screens.MemoriesScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.theme.OmniChatTheme
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun OmniChatApp(viewModel: ChatViewModel = viewModel()) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val messagesState by viewModel.activeMessagesState.collectAsStateWithLifecycle()
    val messages = messagesState.messages
    val isLoadingMessages = messagesState.isLoading
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val destination by viewModel.destination.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val isAttachingMedia by viewModel.isAttachingMedia.collectAsStateWithLifecycle()
    val streamingState by viewModel.streamingState.collectAsStateWithLifecycle()
    val draftText by viewModel.draftText.collectAsStateWithLifecycle()
    val isDetectingProvider by viewModel.isDetectingProvider.collectAsStateWithLifecycle()
    val detectionMessage by viewModel.detectionMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Built-in Android TextToSpeech for "Listen" on AI responses
    var speakingMessageId by remember { mutableStateOf<String?>(null) }
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember(context) {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                instance?.language = Locale.getDefault()
                ttsReady = true
            }
        }
        instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                speakingMessageId = null
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                speakingMessageId = null
            }
        })
        instance
    }
    DisposableEffect(tts) {
        onDispose {
            tts.stop()
            tts.shutdown()
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        viewModel.attachMediaUris(uris)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.attachMediaUris(uris)
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.attachMediaUris(uris)
    }

    val voiceScope = rememberCoroutineScope()
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) {
                val current = viewModel.draftText.value
                val updated = if (current.isBlank()) spoken else "${current.trimEnd()} $spoken"
                viewModel.updateDraftText(updated)
            }
        }
    }

    OmniChatTheme(themeMode = prefs.themeMode) {
        when (destination) {
            AppDestination.Providers -> {
                ProvidersScreen(
                    profiles = prefs.profiles,
                    activeProfileId = prefs.activeProfile?.id,
                    customSystemPrompt = prefs.customSystemPrompt,
                    isDetecting = isDetectingProvider,
                    detectionMessage = detectionMessage,
                    onSaveAndVerify = viewModel::saveAndVerifyProfile,
                    onSwitchProfile = viewModel::switchActiveProfile,
                    onSelectModel = viewModel::selectModelForActiveProfile,
                    onRefreshActive = viewModel::refreshActiveProfileModelsAndCredits,
                    onDeleteProfile = viewModel::deleteProfile,
                    onSaveSystemPrompt = viewModel::setCustomSystemPrompt,
                    onBack = {
                        viewModel.clearDetectionBanner()
                        viewModel.navigateTo(AppDestination.Chat)
                    },
                )
            }

            AppDestination.Memories -> {
                MemoriesScreen(
                    memories = memories,
                    autoMemoryEnabled = prefs.autoMemoryEnabled,
                    onToggleAutoMemory = viewModel::setAutoMemoryEnabled,
                    onSaveMemory = viewModel::saveMemory,
                    onToggleMemoryEnabled = viewModel::toggleMemoryEnabled,
                    onDeleteMemory = viewModel::deleteMemory,
                    onClearAll = viewModel::clearAllMemories,
                    onBack = { viewModel.navigateTo(AppDestination.Chat) },
                )
            }

            AppDestination.Chat -> {
                val enabledMemoriesCount = remember(memories) { memories.count { it.isEnabled } }
                val drawerState = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                var showModelSheet by remember { mutableStateOf(false) }

                // Keep drawer & app alive across Back button presses
                BackHandler {
                    if (drawerState.isOpen) {
                        scope.launch { drawerState.close() }
                    } else {
                        activity?.moveTaskToBack(true)
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWideScreen = maxWidth >= 840.dp

                    val drawerBody: @Composable () -> Unit = {
                        SidebarDrawerContent(
                            sessions = sessions,
                            activeSessionId = activeSessionId,
                            activeProfile = prefs.activeProfile,
                            memoriesCount = enabledMemoriesCount,
                            themeMode = prefs.themeMode,
                            onNewChat = {
                                viewModel.startNewChat()
                                if (!isWideScreen) scope.launch { drawerState.close() }
                            },
                            onSelectSession = { id ->
                                viewModel.selectSession(id)
                                if (!isWideScreen) scope.launch { drawerState.close() }
                            },
                            onRenameSession = viewModel::renameSession,
                            onTogglePin = viewModel::togglePinSession,
                            onDeleteSession = viewModel::deleteSession,
                            onOpenMemories = {
                                if (!isWideScreen) scope.launch { drawerState.close() }
                                viewModel.navigateTo(AppDestination.Memories)
                            },
                            onOpenProviders = {
                                if (!isWideScreen) scope.launch { drawerState.close() }
                                viewModel.navigateTo(AppDestination.Providers)
                            },
                            onThemeModeChange = viewModel::setThemeMode,
                        )
                    }

                    val chatMainContent: @Composable () -> Unit = {
                        ChatWorkspaceScaffold(
                            isWideScreen = isWideScreen,
                            activeProfile = prefs.activeProfile,
                            activeSessionId = activeSessionId,
                            messages = messages,
                            isLoadingMessages = isLoadingMessages,
                            composerText = draftText,
                            onComposerTextChange = viewModel::updateDraftText,
                            pendingAttachments = pendingAttachments,
                            isAttachingMedia = isAttachingMedia,
                            streamingState = streamingState,
                            enabledMemoriesCount = enabledMemoriesCount,
                            speakingMessageId = speakingMessageId,
                            snackbarHostState = snackbarHostState,
                            onOpenDrawer = { scope.launch { drawerState.open() } },
                            onNewChat = viewModel::startNewChat,
                            onOpenModelSheet = { showModelSheet = true },
                            onOpenMemories = { viewModel.navigateTo(AppDestination.Memories) },
                            onOpenProviders = { viewModel.navigateTo(AppDestination.Providers) },
                            onPickPhotosAndVideos = {
                                mediaPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            },
                            onPickFiles = {
                                filePickerLauncher.launch(arrayOf("image/*", "video/*"))
                            },
                            onPickDocuments = {
                                documentPickerLauncher.launch(
                                    arrayOf(
                                        "text/*",
                                        "application/json",
                                        "application/xml",
                                        "application/javascript",
                                        "*/*",
                                    )
                                )
                            },
                            onVoiceInput = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(
                                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                    )
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your message...")
                                }
                                runCatching {
                                    voiceLauncher.launch(intent)
                                }.onFailure {
                                    voiceScope.launch {
                                        snackbarHostState.showSnackbar("Voice input is unavailable on this device.")
                                    }
                                }
                            },
                            onExportChat = {
                                val exportMarkdown = buildString {
                                    appendLine("# OmniChat Conversation")
                                    appendLine()
                                    messages.forEach { msg ->
                                        val speaker = if (msg.role == "user") {
                                            "You"
                                        } else {
                                            val modelPart = msg.modelUsed.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                                            "${msg.providerName.ifBlank { "OmniChat" }}$modelPart"
                                        }
                                        appendLine("### $speaker")
                                        val atts = msg.parsedAttachments()
                                        if (atts.isNotEmpty()) {
                                            appendLine("_Attachments: ${atts.joinToString { it.displayName }}_")
                                        }
                                        if (msg.content.isNotBlank()) {
                                            appendLine(msg.content)
                                        }
                                        appendLine()
                                    }
                                }.trim()
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "OmniChat Export")
                                    putExtra(Intent.EXTRA_TEXT, exportMarkdown)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Export Chat as Markdown"))
                            },
                            onRemoveAttachment = viewModel::removePendingAttachment,
                            onSendMessage = { text -> viewModel.sendMessage(text) },
                            onStopStreaming = viewModel::stopStreaming,
                            onSaveToMemory = viewModel::saveMessageToMemory,
                            onRegenerate = viewModel::regenerateFromMessage,
                            onEditUserMessage = viewModel::editAndResendMessage,
                            onSpeakToggle = { msgId, text ->
                                if (speakingMessageId == msgId) {
                                    tts.stop()
                                    speakingMessageId = null
                                } else if (ttsReady) {
                                    speakingMessageId = msgId
                                    val clean = text.replace("```", " ").take(3800)
                                    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, msgId)
                                }
                            },
                            onShareMessage = { text ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(shareIntent, "Share AI Response"))
                            },
                        )
                    }

                    if (isWideScreen) {
                        PermanentNavigationDrawer(
                            drawerContent = {
                                PermanentDrawerSheet(
                                    modifier = Modifier.width(300.dp).fillMaxHeight(),
                                    drawerContainerColor = MaterialTheme.colorScheme.surface,
                                ) {
                                    drawerBody()
                                }
                            },
                            content = chatMainContent,
                        )
                    } else {
                        ModalNavigationDrawer(
                            drawerState = drawerState,
                            drawerContent = {
                                ModalDrawerSheet(
                                    modifier = Modifier.width(308.dp),
                                    drawerContainerColor = MaterialTheme.colorScheme.surface,
                                ) {
                                    drawerBody()
                                }
                            },
                            content = chatMainContent,
                        )
                    }
                }

                if (showModelSheet) {
                    ModelAndCreditQuickSheet(
                        profiles = prefs.profiles,
                        activeProfile = prefs.activeProfile,
                        isDetecting = isDetectingProvider,
                        onDismiss = { showModelSheet = false },
                        onSelectProfile = viewModel::switchActiveProfile,
                        onSelectModel = viewModel::selectModelForActiveProfile,
                        onRefreshDetection = viewModel::refreshActiveProfileModelsAndCredits,
                        onManageKeys = { viewModel.navigateTo(AppDestination.Providers) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatWorkspaceScaffold(
    isWideScreen: Boolean,
    activeProfile: com.example.data.model.ApiProfile?,
    activeSessionId: String?,
    messages: List<com.example.data.local.ChatMessageEntity>,
    isLoadingMessages: Boolean,
    composerText: String,
    onComposerTextChange: (String) -> Unit,
    pendingAttachments: List<com.example.data.model.MediaAttachment>,
    isAttachingMedia: Boolean,
    streamingState: StreamingUiState,
    enabledMemoriesCount: Int,
    speakingMessageId: String?,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenProviders: () -> Unit,
    onPickPhotosAndVideos: () -> Unit,
    onPickFiles: () -> Unit,
    onPickDocuments: () -> Unit,
    onVoiceInput: () -> Unit,
    onExportChat: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onSaveToMemory: (String) -> Unit,
    onRegenerate: (com.example.data.local.ChatMessageEntity) -> Unit,
    onEditUserMessage: (com.example.data.local.ChatMessageEntity, String) -> Unit,
    onSpeakToggle: (String, String) -> Unit,
    onShareMessage: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isThisSessionStreaming = streamingState.isStreaming && streamingState.sessionId == activeSessionId

    val showScrollToBottom by remember {
        derivedStateOf {
            messages.isNotEmpty() && listState.canScrollForward
        }
    }

    // Smart auto-scroll: jump when switching sessions or adding a new message, and follow during stream if near bottom
    LaunchedEffect(activeSessionId, messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    LaunchedEffect(streamingState.content.length) {
        if (isThisSessionStreaming && messages.isNotEmpty() && !listState.canScrollForward) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    if (!isWideScreen) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("menu_drawer_button"),
                        ) {
                            Icon(Icons.Rounded.Menu, contentDescription = "Open menu")
                        }
                    }
                },
                title = {
                    Surface(
                        onClick = onOpenModelSheet,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.testTag("model_selector_pill"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (activeProfile != null) {
                                    "${activeProfile.provider.shortName} • ${activeProfile.selectedModel}"
                                } else {
                                    "Connect API Key"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 210.dp),
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Switch model",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (activeProfile?.creditInfo != null) {
                        Surface(
                            onClick = onOpenModelSheet,
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.padding(end = 4.dp).testTag("credits_badge"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AccountBalanceWallet,
                                    contentDescription = "Credits",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = activeProfile.creditInfo.balanceDisplay,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (messages.isNotEmpty()) {
                        IconButton(
                            onClick = onExportChat,
                            modifier = Modifier.testTag("export_chat_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = "Export chat",
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenMemories,
                        modifier = Modifier.testTag("top_memories_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = "Smart Memory",
                            tint = if (enabledMemoriesCount > 0) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onNewChat,
                        modifier = Modifier.testTag("top_new_chat_button"),
                    ) {
                        Icon(Icons.Rounded.AddComment, contentDescription = "New Chat")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 860.dp)
                    .fillMaxWidth(),
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (isLoadingMessages && messages.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (messages.isEmpty()) {
                        EmptyChatWelcomeView(
                            activeProfile = activeProfile,
                            memoriesCount = enabledMemoriesCount,
                            onOpenProviders = onOpenProviders,
                            onStarterPromptClick = { prompt ->
                                if (activeProfile == null) {
                                    onComposerTextChange(prompt)
                                    onOpenProviders()
                                } else {
                                    onSendMessage(prompt)
                                }
                            },
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            items(messages, key = { it.id }) { message ->
                                val isThisStreaming = isThisSessionStreaming && message.id == streamingState.messageId
                                ChatMessageBubble(
                                    message = message,
                                    isStreaming = isThisStreaming,
                                    streamingOverrideText = if (isThisStreaming) streamingState.content else null,
                                    isSpeakingThisMessage = speakingMessageId == message.id,
                                    onSaveToMemory = onSaveToMemory,
                                    onRegenerate = { onRegenerate(message) },
                                    onEditUserMessage = { edited -> onEditUserMessage(message, edited) },
                                    onSpeakToggle = { txt -> onSpeakToggle(message.id, txt) },
                                    onShareMessage = onShareMessage,
                                )
                            }
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showScrollToBottom,
                            enter = fadeIn(),
                            exit = fadeOut(),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp),
                        ) {
                            SmallFloatingActionButton(
                                onClick = {
                                    scope.launch {
                                        if (messages.isNotEmpty()) {
                                            listState.animateScrollToItem(messages.lastIndex)
                                        }
                                    }
                                },
                                shape = CircleShape,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.primary,
                            ) {
                                Icon(Icons.Rounded.ArrowDownward, contentDescription = "Scroll to bottom")
                            }
                        }
                    }
                }

                ChatComposerBar(
                    inputText = composerText,
                    onInputChange = onComposerTextChange,
                    pendingAttachments = pendingAttachments,
                    isAttachingMedia = isAttachingMedia,
                    isStreaming = isThisSessionStreaming,
                    activeMemoriesCount = enabledMemoriesCount,
                    onPickPhotosAndVideos = onPickPhotosAndVideos,
                    onPickFiles = onPickFiles,
                    onPickDocuments = onPickDocuments,
                    onVoiceInput = onVoiceInput,
                    onRemoveAttachment = onRemoveAttachment,
                    onSend = { onSendMessage(composerText) },
                    onStop = onStopStreaming,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
