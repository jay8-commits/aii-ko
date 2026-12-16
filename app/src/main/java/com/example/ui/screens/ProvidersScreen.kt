package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.AiProvider
import com.example.data.model.ApiProfile
import com.example.ui.theme.MonospaceFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(
    profiles: List<ApiProfile>,
    activeProfileId: String?,
    customSystemPrompt: String,
    isDetecting: Boolean,
    detectionMessage: String?,
    onSaveAndVerify: (existingId: String?, label: String, provider: AiProvider, apiKey: String, baseUrl: String, model: String) -> Unit,
    onSwitchProfile: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onRefreshActive: () -> Unit,
    onDeleteProfile: (String) -> Unit,
    onSaveSystemPrompt: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }

    var editingId by remember { mutableStateOf<String?>(null) }
    var selectedProvider by remember { mutableStateOf(AiProvider.GEMINI) }
    var label by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf(AiProvider.GEMINI.defaultBaseUrl) }
    var preferredModel by remember { mutableStateOf(AiProvider.GEMINI.defaultModels.firstOrNull().orEmpty()) }
    var showKey by remember { mutableStateOf(false) }
    var systemPromptDraft by remember(customSystemPrompt) { mutableStateOf(customSystemPrompt) }

    fun loadForEdit(profile: ApiProfile) {
        editingId = profile.id
        selectedProvider = profile.provider
        label = profile.label
        apiKey = profile.apiKey
        baseUrl = profile.baseUrl
        preferredModel = profile.selectedModel
    }

    fun resetForm() {
        editingId = null
        label = ""
        apiKey = ""
        baseUrl = selectedProvider.defaultBaseUrl
        preferredModel = selectedProvider.defaultModels.firstOrNull().orEmpty()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("API Keys, Models & Credits") },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("providers_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Form Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (editingId == null) "Connect Any AI Provider" else "Edit Connection",
                                style = MaterialTheme.typography.titleLarge,
                            )
                            if (editingId != null) {
                                OutlinedButton(onClick = { resetForm() }) {
                                    Text("New Key")
                                }
                            }
                        }

                        Text(
                            text = "Paste your API key from Gemini, OpenAI, Claude, OpenRouter, DeepSeek, Groq, xAI, or any 3rd-party OpenAI-compatible URL.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        // Provider Chips
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AiProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = selectedProvider == provider,
                                    onClick = {
                                        selectedProvider = provider
                                        baseUrl = provider.defaultBaseUrl
                                        preferredModel = provider.defaultModels.firstOrNull().orEmpty()
                                        if (label.isBlank()) label = provider.shortName
                                    },
                                    label = { Text(provider.shortName) },
                                    modifier = Modifier.testTag("provider_chip_${provider.name.lowercase()}"),
                                )
                            }
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { newKey ->
                                apiKey = newKey
                                // Smart auto-detect provider on paste if user hasn't picked CUSTOM
                                if (editingId == null) {
                                    AiProvider.detectFromKey(newKey)?.let { detected ->
                                        if (selectedProvider != AiProvider.CUSTOM) {
                                            selectedProvider = detected
                                            baseUrl = detected.defaultBaseUrl
                                            preferredModel = detected.defaultModels.firstOrNull().orEmpty()
                                            if (label.isBlank()) label = detected.shortName
                                        }
                                    }
                                }
                            },
                            label = { Text("API Key (${selectedProvider.keyHint})") },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Row {
                                    IconButton(onClick = {
                                        AiProvider.detectFromKey(apiKey)?.let { detected ->
                                            selectedProvider = detected
                                            baseUrl = detected.defaultBaseUrl
                                            preferredModel = detected.defaultModels.firstOrNull().orEmpty()
                                        }
                                    }) {
                                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Auto-detect provider")
                                    }
                                    IconButton(onClick = { showKey = !showKey }) {
                                        Icon(
                                            imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "Toggle key visibility",
                                        )
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("api_key_input"),
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedTextField(
                                value = label,
                                onValueChange = { label = it },
                                label = { Text("Profile Label") },
                                placeholder = { Text(selectedProvider.shortName) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = preferredModel,
                                onValueChange = { preferredModel = it },
                                label = { Text("Model ID (or auto)") },
                                placeholder = { Text("auto-detect") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f).testTag("model_id_input"),
                            )
                        }

                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("Endpoint Base URL") },
                            placeholder = { Text("https://api.example.com/v1") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("base_url_input"),
                        )

                        if (selectedProvider == AiProvider.CUSTOM) {
                            val presets = listOf(
                                "Together AI" to "https://api.together.xyz/v1",
                                "Mistral" to "https://api.mistral.ai/v1",
                                "Fireworks" to "https://api.fireworks.ai/inference/v1",
                                "Ollama Local" to "http://10.0.2.2:11434/v1",
                                "LM Studio" to "http://192.168.1.100:1234/v1",
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                presets.forEach { (presetName, presetUrl) ->
                                    FilterChip(
                                        selected = baseUrl == presetUrl,
                                        onClick = {
                                            baseUrl = presetUrl
                                            if (label.isBlank() || label == "Custom API") label = presetName
                                        },
                                        label = { Text(presetName, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }

                        if (!detectionMessage.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = detectionMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }

                        Button(
                            onClick = {
                                onSaveAndVerify(
                                    editingId,
                                    label,
                                    selectedProvider,
                                    apiKey,
                                    baseUrl,
                                    preferredModel,
                                )
                                editingId = null
                            },
                            enabled = !isDetecting && (apiKey.isNotBlank() || selectedProvider == AiProvider.CUSTOM),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("verify_save_key_button"),
                        ) {
                            if (isDetecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Detecting Models & Credits...")
                            } else {
                                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Save Key & Detect Models / Credits")
                            }
                        }

                        if (profiles.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onBack,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Start Chatting")
                            }
                        }
                    }
                }
            }

            // Saved Connections List
            if (profiles.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "SAVED CONNECTIONS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onRefreshActive, enabled = !isDetecting) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh Active")
                        }
                    }
                }

                items(profiles, key = { it.id }) { profile ->
                    val isActive = profile.id == activeProfileId || (activeProfileId == null && profiles.firstOrNull()?.id == profile.id)
                    Surface(
                        onClick = { onSwitchProfile(profile.id) },
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isActive) 1.5.dp else 1.dp,
                            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (isActive) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Active",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "${profile.label} • ${profile.provider.displayName}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${profile.selectedModel} (${profile.detectedModels.size} detected)",
                                            fontFamily = MonospaceFontFamily,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Row {
                                    IconButton(onClick = { loadForEdit(profile) }) {
                                        Icon(Icons.Outlined.Edit, contentDescription = "Edit connection")
                                    }
                                    IconButton(onClick = { onDeleteProfile(profile.id) }) {
                                        Icon(Icons.Outlined.Delete, contentDescription = "Delete connection")
                                    }
                                }
                            }

                            profile.creditInfo?.let { credit ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AccountBalanceWallet,
                                            contentDescription = null,
                                            tint = if (credit.isAvailable) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${credit.statusTitle}: ${credit.balanceDisplay}",
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            Text(
                                                text = credit.details,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }

                            if (isActive && profile.detectedModels.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    profile.detectedModels.take(12).forEach { m ->
                                        FilterChip(
                                            selected = m.id == profile.selectedModel,
                                            onClick = { onSelectModel(m.id) },
                                            label = {
                                                Text(
                                                    text = m.id,
                                                    fontFamily = MonospaceFontFamily,
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Custom Global Instructions
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Custom System Instructions",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val personas = listOf(
                            "Balanced" to "",
                            "Tagalog / English" to "Speak naturally in Tagalog and English (Taglish), friendly and easy to understand.",
                            "Coding Pro" to "Provide production-ready code blocks with brief, clear explanations and edge-case checks.",
                            "Concise" to "Be ultra-concise, structured with bullet points, and skip filler.",
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            personas.forEach { (title, prompt) ->
                                FilterChip(
                                    selected = systemPromptDraft == prompt,
                                    onClick = { systemPromptDraft = prompt },
                                    label = { Text(title, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = systemPromptDraft,
                            onValueChange = { systemPromptDraft = it },
                            placeholder = { Text("Optional: e.g. Always reply concisely and include copyable code examples.") },
                            minLines = 2,
                            maxLines = 5,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { onSaveSystemPrompt(systemPromptDraft) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Text("Save Instructions")
                        }
                    }
                }
            }
        }
    }
}
