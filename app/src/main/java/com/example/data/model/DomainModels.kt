package com.example.data.model

import java.util.UUID

enum class AiProvider(
    val displayName: String,
    val shortName: String,
    val defaultBaseUrl: String,
    val keyHint: String,
    val supportsNativeVideo: Boolean,
    val defaultModels: List<String>,
) {
    GEMINI(
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        keyHint = "AIza...",
        supportsNativeVideo = true,
        defaultModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
    ),
    OPENAI(
        displayName = "OpenAI (ChatGPT)",
        shortName = "ChatGPT",
        defaultBaseUrl = "https://api.openai.com/v1",
        keyHint = "sk-...",
        supportsNativeVideo = false,
        defaultModels = listOf("gpt-4o", "gpt-4o-mini", "gpt-4.1", "o3-mini"),
    ),
    ANTHROPIC(
        displayName = "Anthropic (Claude)",
        shortName = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        keyHint = "sk-ant-...",
        supportsNativeVideo = false,
        defaultModels = listOf("claude-sonnet-4-20250514", "claude-3-7-sonnet-latest", "claude-3-5-haiku-latest"),
    ),
    OPENROUTER(
        displayName = "OpenRouter (Multi-Model)",
        shortName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        keyHint = "sk-or-v1-...",
        supportsNativeVideo = false,
        defaultModels = listOf("google/gemini-2.5-flash", "openai/gpt-4o", "anthropic/claude-sonnet-4", "deepseek/deepseek-chat-v3-0324:free"),
    ),
    DEEPSEEK(
        displayName = "DeepSeek",
        shortName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com",
        keyHint = "sk-...",
        supportsNativeVideo = false,
        defaultModels = listOf("deepseek-chat", "deepseek-reasoner"),
    ),
    GROQ(
        displayName = "Groq",
        shortName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        keyHint = "gsk_...",
        supportsNativeVideo = false,
        defaultModels = listOf("llama-3.3-70b-versatile", "meta-llama/llama-4-scout-17b-16e-instruct"),
    ),
    XAI(
        displayName = "xAI (Grok)",
        shortName = "Grok",
        defaultBaseUrl = "https://api.x.ai/v1",
        keyHint = "xai-...",
        supportsNativeVideo = false,
        defaultModels = listOf("grok-3", "grok-3-mini", "grok-2-vision-1212"),
    ),
    CUSTOM(
        displayName = "Custom / 3rd-Party (OpenAI API)",
        shortName = "Custom API",
        defaultBaseUrl = "",
        keyHint = "sk-... or any bearer key",
        supportsNativeVideo = false,
        defaultModels = emptyList(),
    );

    companion object {
        fun detectFromKey(apiKey: String): AiProvider? {
            val trimmed = apiKey.trim()
            if (trimmed.isEmpty()) return null
            return when {
                trimmed.startsWith("AIza") -> GEMINI
                trimmed.startsWith("sk-ant-") -> ANTHROPIC
                trimmed.startsWith("sk-or-") -> OPENROUTER
                trimmed.startsWith("gsk_") -> GROQ
                trimmed.startsWith("xai-") -> XAI
                trimmed.startsWith("sk-proj-") || trimmed.startsWith("sk-") -> OPENAI
                else -> null
            }
        }
    }
}

enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System"),
}

data class ModelInfo(
    val id: String,
    val displayName: String = id,
    val contextWindow: Int? = null,
    val pricingHint: String? = null,
    val supportsVision: Boolean = true,
)

data class CreditBalanceInfo(
    val statusTitle: String,
    val balanceDisplay: String,
    val details: String,
    val isAvailable: Boolean = true,
    val lastCheckedMs: Long = System.currentTimeMillis(),
)

data class ApiProfile(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val provider: AiProvider,
    val apiKey: String,
    val baseUrl: String = provider.defaultBaseUrl,
    val selectedModel: String = provider.defaultModels.firstOrNull().orEmpty(),
    val detectedModels: List<ModelInfo> = provider.defaultModels.map { ModelInfo(it) },
    val creditInfo: CreditBalanceInfo? = null,
    val lastVerifiedMs: Long? = null,
)

enum class MediaKind {
    IMAGE,
    VIDEO,
    DOCUMENT,
}

data class MediaAttachment(
    val id: String = UUID.randomUUID().toString(),
    val localPath: String,
    val displayName: String,
    val mimeType: String,
    val kind: MediaKind,
    val sizeBytes: Long,
    val durationMs: Long = 0L,
)

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    FACT("Personal Fact"),
    PROJECT("Project"),
    INSTRUCTION("Instruction"),
    NOTE("Note"),
}
