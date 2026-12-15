package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Psychology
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.components.ChatComposerBar
import com.example.ui.components.ChatMessageBubble
import com.example.ui.components.EmptyChatWelcomeView
import com.example.ui.components.ModelAndCreditQuickSheet
import com.example.ui.components.SidebarDrawerContent
import com.example.ui.screens.MemoriesScreen
import com.example.ui.screens.ProvidersScreen
import com.example.ui.theme.OmniChatTheme
import kotlinx.coroutines.launch

@Composable
fun OmniChatApp(viewModel: ChatViewModel = viewModel()) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val messages by viewModel.activeMessages.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val destination by viewModel.destination.collectAsStateWithLifecycle()
    val pendingAttachments by viewModel.pendingAttachments.collectAsStateWithLifecycle()
    val isAttachingMedia by viewModel.isAttachingMedia.collectAsStateWithLifecycle()
    val isStreaming by viewModel.isStreaming.collectAsStateWithLifecycle()
    val streamingMessageId by viewModel.streamingMessageId.collectAsStateWithLifecycle()
    val streamingContent by viewModel.streamingContent.collectAsStateWithLifecycle()
    val isDetectingProvider by viewModel.isDetectingProvider.collectAsStateWithLifecycle()
    val detectionMessage by viewModel.detectionMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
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
                            messages = messages,
                            pendingAttachments = pendingAttachments,
                            isAttachingMedia = isAttachingMedia,
                            isStreaming = isStreaming,
                            streamingMessageId = streamingMessageId,
                            streamingContent = streamingContent,
                            enabledMemoriesCount = enabledMemoriesCount,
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
                            onRemoveAttachment = viewModel::removePendingAttachment,
                            onSendMessage = viewModel::sendMessage,
                            onStopStreaming = viewModel::stopStreaming,
                            onSaveToMemory = viewModel::saveMessageToMemory,
                            onRegenerate = viewModel::regenerateFromMessage,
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
    messages: List<com.example.data.local.ChatMessageEntity>,
    pendingAttachments: List<com.example.data.model.MediaAttachment>,
    isAttachingMedia: Boolean,
    isStreaming: Boolean,
    streamingMessageId: String?,
    streamingContent: String,
    enabledMemoriesCount: Int,
    snackbarHostState: SnackbarHostState,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenProviders: () -> Unit,
    onPickPhotosAndVideos: () -> Unit,
    onPickFiles: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopStreaming: () -> Unit,
    onSaveToMemory: (String) -> Unit,
    onRegenerate: (com.example.data.local.ChatMessageEntity) -> Unit,
) {
    var composerText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, streamingContent.length) {
        if (messages.isNotEmpty()) {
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
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = 860.dp)
                    .fillMaxWidth(),
            ) {
                if (messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        EmptyChatWelcomeView(
                            activeProfile = activeProfile,
                            memoriesCount = enabledMemoriesCount,
                            onOpenProviders = onOpenProviders,
                            onStarterPromptClick = { prompt ->
                                if (activeProfile == null) {
                                    composerText = prompt
                                    onOpenProviders()
                                } else {
                                    onSendMessage(prompt)
                                }
                            },
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(messages, key = { it.id }) { message ->
                            val isThisStreaming = isStreaming && message.id == streamingMessageId
                            ChatMessageBubble(
                                message = message,
                                isStreaming = isThisStreaming,
                                streamingOverrideText = if (isThisStreaming) streamingContent else null,
                                onSaveToMemory = onSaveToMemory,
                                onRegenerate = { onRegenerate(message) },
                            )
                        }
                    }
                }

                ChatComposerBar(
                    inputText = composerText,
                    onInputChange = { composerText = it },
                    pendingAttachments = pendingAttachments,
                    isAttachingMedia = isAttachingMedia,
                    isStreaming = isStreaming,
                    activeMemoriesCount = enabledMemoriesCount,
                    onPickPhotosAndVideos = onPickPhotosAndVideos,
                    onPickFiles = onPickFiles,
                    onRemoveAttachment = onRemoveAttachment,
                    onSend = {
                        val toSend = composerText
                        composerText = ""
                        onSendMessage(toSend)
                    },
                    onStop = onStopStreaming,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }
    }
}
