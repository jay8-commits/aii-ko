package com.example.data.remote

import android.util.Base64
import com.example.data.local.ChatMessageEntity
import com.example.data.local.MemoryEntity
import com.example.data.media.MediaProcessor
import com.example.data.model.AiProvider
import com.example.data.model.ApiProfile
import com.example.data.model.CreditBalanceInfo
import com.example.data.model.MediaAttachment
import com.example.data.model.MediaKind
import com.example.data.model.ModelInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

sealed class StreamEvent {
    data class Delta(val text: String) : StreamEvent()
    data class Meta(val tokenInfo: String = "", val rateLimitNote: String = "") : StreamEvent()
    data object Completed : StreamEvent()
    data class Error(val message: String) : StreamEvent()
}

data class DetectionResult(
    val models: List<ModelInfo>,
    val creditInfo: CreditBalanceInfo,
    val errorMessage: String? = null,
)

data class ParsedMemoryExtraction(
    val cleanDisplayText: String,
    val extractedMemories: List<Pair<String, String>>,
)

object MemoryTagParser {
    private val completeTagRegex =
        Regex("""\[\[REMEMBER:\s*([^|\]]+?)\s*\|\s*([^\]]+?)\s*]]""", RegexOption.IGNORE_CASE)
    private val fallbackTagRegex =
        Regex("""\[\[REMEMBER:\s*([^\]]+?)\s*]]""", RegexOption.IGNORE_CASE)

    fun extract(rawText: String): ParsedMemoryExtraction {
        val found = mutableListOf<Pair<String, String>>()
        var cleaned = completeTagRegex.replace(rawText) { match ->
            val cat = match.groupValues[1].trim()
            val fact = match.groupValues[2].trim()
            if (fact.isNotBlank()) found.add(cat to fact)
            ""
        }
        cleaned = fallbackTagRegex.replace(cleaned) { match ->
            val fact = match.groupValues[1].trim()
            if (fact.isNotBlank()) found.add("Note" to fact)
            ""
        }
        return ParsedMemoryExtraction(
            cleanDisplayText = cleaned.trimEnd(),
            extractedMemories = found,
        )
    }

    fun stripPartialStreamingTag(text: String): String {
        val extracted = extract(text).cleanDisplayText
        val openIdx = extracted.lastIndexOf("[[REMEMBER:")
        return if (openIdx >= 0 && !extracted.substring(openIdx).contains("]]")) {
            extracted.substring(0, openIdx).trimEnd()
        } else {
            extracted
        }
    }
}

private data class PreparedTurn(
    val role: String,
    val text: String,
    val attachments: List<MediaAttachment>,
)

class AiProviderService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    suspend fun detectModelsAndCredits(profile: ApiProfile): DetectionResult =
        withContext(Dispatchers.IO) {
            val apiKey = profile.apiKey.trim()
            if (apiKey.isEmpty() && profile.provider != AiProvider.CUSTOM) {
                return@withContext DetectionResult(
                    models = profile.detectedModels,
                    creditInfo = CreditBalanceInfo(
                        statusTitle = "API Key Required",
                        balanceDisplay = "Not connected",
                        details = "Enter your API key to detect available models and credits.",
                        isAvailable = false,
                    ),
                    errorMessage = "Please enter an API key first.",
                )
            }

            val base = normalizeBaseUrl(profile.baseUrl, profile.provider)
            if (base.isBlank()) {
                return@withContext DetectionResult(
                    models = emptyList(),
                    creditInfo = CreditBalanceInfo(
                        statusTitle = "Base URL Required",
                        balanceDisplay = "Missing URL",
                        details = "Enter the 3rd-party endpoint Base URL (e.g. https://api.together.xyz/v1).",
                        isAvailable = false,
                    ),
                    errorMessage = "Please enter a valid Endpoint Base URL.",
                )
            }

            when (profile.provider) {
                AiProvider.GEMINI -> detectGemini(base, apiKey)
                AiProvider.ANTHROPIC -> detectAnthropic(base, apiKey)
                AiProvider.OPENROUTER -> detectOpenRouter(base, apiKey)
                AiProvider.DEEPSEEK -> detectDeepSeek(base, apiKey)
                AiProvider.OPENAI,
                AiProvider.GROQ,
                AiProvider.XAI,
                AiProvider.CUSTOM -> detectOpenAiCompatible(base, apiKey, profile.provider)
            }
        }

    private fun normalizeBaseUrl(raw: String, provider: AiProvider): String {
        val chosen = raw.trim().ifBlank { provider.defaultBaseUrl }.trimEnd('/')
        if (chosen.isBlank()) return ""
        return if (chosen.startsWith("http://") || chosen.startsWith("https://")) {
            chosen
        } else {
            "https://$chosen"
        }
    }

    private fun detectGemini(base: String, apiKey: String): DetectionResult {
        val url = "$base/v1beta/models?key=$apiKey&pageSize=100"
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = parseErrorMessage(bodyStr, resp.code)
                    return DetectionResult(
                        models = AiProvider.GEMINI.defaultModels.map { ModelInfo(it) },
                        creditInfo = CreditBalanceInfo(
                            statusTitle = "Connection Failed",
                            balanceDisplay = "Error ${resp.code}",
                            details = err,
                            isAvailable = false,
                        ),
                        errorMessage = err,
                    )
                }
                val json = JSONObject(bodyStr)
                val arr = json.optJSONArray("models") ?: JSONArray()
                val models = buildList {
                    for (i in 0 until arr.length()) {
                        val m = arr.getJSONObject(i)
                        val methods = m.optJSONArray("supportedGenerationMethods")
                        val supportsChat = methods == null || (0 until methods.length()).any {
                            methods.optString(it) == "generateContent"
                        }
                        if (!supportsChat) continue
                        val rawName = m.optString("name").removePrefix("models/")
                        if (rawName.contains("embedding") || rawName.contains("aqa")) continue
                        add(
                            ModelInfo(
                                id = rawName,
                                displayName = m.optString("displayName", rawName),
                                contextWindow = m.optInt("inputTokenLimit").takeIf { it > 0 },
                                supportsVision = true,
                            )
                        )
                    }
                }.sortedByDescending {
                    when {
                        it.id.contains("2.5-pro") -> 5
                        it.id.contains("2.5-flash") -> 4
                        it.id.contains("2.0-flash") -> 3
                        it.id.contains("1.5") -> 2
                        else -> 1
                    }
                }
                DetectionResult(
                    models = models.ifEmpty { AiProvider.GEMINI.defaultModels.map { ModelInfo(it) } },
                    creditInfo = CreditBalanceInfo(
                        statusTitle = "Key Active • Gemini API",
                        balanceDisplay = "${models.size} models ready",
                        details = "Google Gemini API keys do not expose billing balances via public API. Manage quota & billing in Google AI Studio.",
                        isAvailable = true,
                    ),
                )
            }
        }.getOrElse { e ->
            DetectionResult(
                models = AiProvider.GEMINI.defaultModels.map { ModelInfo(it) },
                creditInfo = CreditBalanceInfo("Network Error", "Offline", e.message ?: "Request failed", false),
                errorMessage = e.message,
            )
        }
    }

    private fun detectAnthropic(base: String, apiKey: String): DetectionResult {
        val candidates = listOf("$base/models", "$base/v1/models").distinct()
        var lastError = "Failed to connect"
        for (url in candidates) {
            val req = Request.Builder()
                .url(url)
                .addHeader("x-api-key", apiKey)
                .addHeader("anthropic-version", "2023-06-01")
                .get()
                .build()
            val result = runCatching {
                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.code == 404 && url != candidates.last()) return@use null
                    if (!resp.isSuccessful) {
                        val err = parseErrorMessage(bodyStr, resp.code)
                        return DetectionResult(
                            models = AiProvider.ANTHROPIC.defaultModels.map { ModelInfo(it) },
                            creditInfo = CreditBalanceInfo("Connection Failed", "Error ${resp.code}", err, false),
                            errorMessage = err,
                        )
                    }
                    val json = JSONObject(bodyStr)
                    val arr = json.optJSONArray("data") ?: JSONArray()
                    val models = buildList {
                        for (i in 0 until arr.length()) {
                            val m = arr.getJSONObject(i)
                            val id = m.optString("id")
                            if (id.isNotBlank()) {
                                add(
                                    ModelInfo(
                                        id = id,
                                        displayName = m.optString("display_name", id),
                                        supportsVision = true,
                                    )
                                )
                            }
                        }
                    }
                    val remReq = resp.header("anthropic-ratelimit-requests-remaining")
                    val remTok = resp.header("anthropic-ratelimit-tokens-remaining")
                    val rateDetails = buildString {
                        append("Anthropic keys do not expose wallet USD balance directly via API.")
                        if (!remReq.isNullOrBlank() || !remTok.isNullOrBlank()) {
                            append(" Rate limits remaining: ")
                            if (!remReq.isNullOrBlank()) append("$remReq reqs ")
                            if (!remTok.isNullOrBlank()) append("$remTok tokens")
                        }
                    }
                    DetectionResult(
                        models = models.ifEmpty { AiProvider.ANTHROPIC.defaultModels.map { ModelInfo(it) } },
                        creditInfo = CreditBalanceInfo(
                            statusTitle = "Key Active • Claude API",
                            balanceDisplay = "${models.size} models ready",
                            details = rateDetails,
                            isAvailable = true,
                        ),
                    )
                }
            }.getOrElse { e ->
                lastError = e.message ?: "Request failed"
                null
            }
            if (result != null) return result
        }
        return DetectionResult(
            models = AiProvider.ANTHROPIC.defaultModels.map { ModelInfo(it) },
            creditInfo = CreditBalanceInfo("Network Error", "Offline", lastError, false),
            errorMessage = lastError,
        )
    }

    private fun detectOpenRouter(base: String, apiKey: String): DetectionResult {
        val (models, err, _) = fetchOpenAiModelsWithHeaders(base, apiKey, AiProvider.OPENROUTER)
        val creditInfo = fetchOpenRouterCredits(base, apiKey)
        return DetectionResult(
            models = models,
            creditInfo = creditInfo,
            errorMessage = err,
        )
    }

    private fun fetchOpenRouterCredits(base: String, apiKey: String): CreditBalanceInfo {
        val creditsReq = Request.Builder()
            .url("$base/credits")
            .addHeader("Authorization", "Bearer $apiKey")
            .get()
            .build()
        runCatching {
            client.newCall(creditsReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                    if (data != null) {
                        val total = data.optDouble("total_credits", 0.0)
                        val used = data.optDouble("total_usage", 0.0)
                        val remaining = (total - used).coerceAtLeast(0.0)
                        return CreditBalanceInfo(
                            statusTitle = "OpenRouter Credits",
                            balanceDisplay = "$${"%.4f".format(remaining)} left",
                            details = "Total credits: $${"%.4f".format(total)} • Used: $${"%.4f".format(used)}",
                            isAvailable = true,
                        )
                    }
                }
            }
        }
        val keyReq = Request.Builder()
            .url("$base/auth/key")
            .addHeader("Authorization", "Bearer $apiKey")
            .get()
            .build()
        runCatching {
            client.newCall(keyReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")
                    if (data != null) {
                        val usage = data.optDouble("usage", 0.0)
                        val hasLimit = !data.isNull("limit_remaining")
                        val remaining = data.optDouble("limit_remaining", 0.0)
                        val isFree = data.optBoolean("is_free_tier", false)
                        val display = when {
                            hasLimit -> "$${"%.4f".format(remaining)} left"
                            isFree -> "Free Tier"
                            else -> "Used: $${"%.4f".format(usage)}"
                        }
                        return CreditBalanceInfo(
                            statusTitle = "OpenRouter Key",
                            balanceDisplay = display,
                            details = "Key usage: $${"%.4f".format(usage)}${if (isFree) " • Free Tier" else ""}",
                            isAvailable = true,
                        )
                    }
                }
            }
        }
        return CreditBalanceInfo(
            statusTitle = "OpenRouter Connected",
            balanceDisplay = "Balance unavailable",
            details = "Models loaded, but this key cannot read /credits.",
            isAvailable = true,
        )
    }

    private fun detectDeepSeek(base: String, apiKey: String): DetectionResult {
        val (models, err, _) = fetchOpenAiModelsWithHeaders(base, apiKey, AiProvider.DEEPSEEK)
        var creditInfo = CreditBalanceInfo(
            statusTitle = "DeepSeek API",
            balanceDisplay = if (err == null) "${models.size} models ready" else "Error",
            details = err ?: "Connected to DeepSeek.",
            isAvailable = err == null,
        )
        runCatching {
            val balReq = Request.Builder()
                .url("$base/user/balance")
                .addHeader("Authorization", "Bearer $apiKey")
                .get()
                .build()
            client.newCall(balReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val infos = json.optJSONArray("balance_infos")
                    if (infos != null && infos.length() > 0) {
                        val first = infos.getJSONObject(0)
                        val total = first.optString("total_balance", "0")
                        val currency = first.optString("currency", "USD")
                        val granted = first.optString("granted_balance", "0")
                        val topped = first.optString("topped_up_balance", "0")
                        creditInfo = CreditBalanceInfo(
                            statusTitle = "DeepSeek Balance",
                            balanceDisplay = "$total $currency",
                            details = "Topped up: $topped $currency • Granted: $granted $currency",
                            isAvailable = json.optBoolean("is_available", true),
                        )
                    }
                }
            }
        }
        return DetectionResult(models = models, creditInfo = creditInfo, errorMessage = err)
    }

    private fun detectOpenAiCompatible(
        base: String,
        apiKey: String,
        provider: AiProvider,
    ): DetectionResult {
        val (models, err, headersNote) = fetchOpenAiModelsWithHeaders(base, apiKey, provider)
        if (err != null) {
            return DetectionResult(
                models = models,
                creditInfo = CreditBalanceInfo("Connection Failed", "Error", err, false),
                errorMessage = err,
            )
        }
        val probedCredit = probeThirdPartyCredits(base, apiKey)
        if (probedCredit != null) {
            return DetectionResult(models = models, creditInfo = probedCredit)
        }
        return DetectionResult(
            models = models,
            creditInfo = CreditBalanceInfo(
                statusTitle = "Key Active • ${provider.shortName}",
                balanceDisplay = "${models.size} models ready",
                details = buildString {
                    append("Connected to $base.")
                    if (headersNote.isNotBlank()) {
                        append(" $headersNote")
                    } else {
                        append(" This endpoint does not expose wallet USD balance via API key.")
                    }
                },
                isAvailable = true,
            ),
        )
    }

    private fun probeThirdPartyCredits(base: String, apiKey: String): CreditBalanceInfo? {
        if (apiKey.isBlank()) return null
        val creditUrls = listOf("$base/credits", "$base/v1/credits").distinct()
        for (url in creditUrls) {
            runCatching {
                val req = Request.Builder().url(url)
                    .addHeader("Authorization", "Bearer $apiKey").get().build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val json = JSONObject(body)
                        val data = json.optJSONObject("data") ?: json
                        if (data.has("total_credits") || data.has("remaining_credits") || data.has("balance")) {
                            val rem = when {
                                data.has("remaining_credits") -> data.optDouble("remaining_credits")
                                data.has("balance") -> data.optDouble("balance")
                                else -> (data.optDouble("total_credits") - data.optDouble("total_usage")).coerceAtLeast(0.0)
                            }
                            return CreditBalanceInfo(
                                statusTitle = "Credits Detected",
                                balanceDisplay = "$${"%.4f".format(rem)} left",
                                details = "Detected from $url",
                                isAvailable = true,
                            )
                        }
                    }
                }
            }
        }
        runCatching {
            val req = Request.Builder().url("$base/user/balance")
                .addHeader("Authorization", "Bearer $apiKey").get().build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val infos = json.optJSONArray("balance_infos")
                    if (infos != null && infos.length() > 0) {
                        val first = infos.getJSONObject(0)
                        val total = first.optString("total_balance", "0")
                        val currency = first.optString("currency", "USD")
                        return CreditBalanceInfo(
                            statusTitle = "Balance Detected",
                            balanceDisplay = "$total $currency",
                            details = "Detected from $base/user/balance",
                            isAvailable = json.optBoolean("is_available", true),
                        )
                    }
                }
            }
        }
        return null
    }

    private fun fetchOpenAiModelsWithHeaders(
        base: String,
        apiKey: String,
        provider: AiProvider,
    ): Triple<List<ModelInfo>, String?, String> {
        val candidates = buildList {
            if (base.endsWith("/models")) {
                add(base)
            } else {
                add("$base/models")
                if (!base.endsWith("/v1")) add("$base/v1/models")
            }
        }.distinct()

        var lastError = "Failed to connect"
        for (url in candidates) {
            val builder = Request.Builder().url(url).get()
            if (apiKey.isNotBlank()) {
                builder.addHeader("Authorization", "Bearer $apiKey")
            }
            val result = runCatching {
                client.newCall(builder.build()).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (resp.code == 404 && url != candidates.last()) return@use null
                    if (!resp.isSuccessful) {
                        val err = parseErrorMessage(bodyStr, resp.code)
                        return Triple(provider.defaultModels.map { ModelInfo(it) }, err, "")
                    }
                    val json = JSONObject(bodyStr)
                    val arr = json.optJSONArray("data") ?: json.optJSONArray("models") ?: JSONArray()
                    val models = buildList {
                        for (i in 0 until arr.length()) {
                            val m = arr.getJSONObject(i)
                            val id = m.optString("id").ifBlank { m.optString("name") }
                            if (id.isBlank()) continue
                            if (id.contains("embedding") || id.contains("tts") || id.contains("whisper") || id.contains("dall-e")) {
                                continue
                            }
                            val display = m.optString("name", id).ifBlank { id }
                            val ctx = m.optInt("context_length").takeIf { it > 0 }
                            val pricingObj = m.optJSONObject("pricing")
                            val pricingHint = pricingObj?.let { p ->
                                val promptCost = p.optString("prompt").toDoubleOrNull()
                                when {
                                    promptCost == null -> null
                                    promptCost == 0.0 -> "FREE"
                                    else -> "$${"%.2f".format(promptCost * 1_000_000)}/1M"
                                }
                            }
                            add(
                                ModelInfo(
                                    id = id,
                                    displayName = display,
                                    contextWindow = ctx,
                                    pricingHint = pricingHint,
                                    supportsVision = true,
                                )
                            )
                        }
                    }.sortedWith(compareByDescending<ModelInfo> {
                        val lower = it.id.lowercase()
                        when {
                            lower.contains("gpt-4o") || lower.contains("claude") || lower.contains("gemini-2.5") -> 4
                            lower.contains("deepseek") || lower.contains("grok") || lower.contains("o3") -> 3
                            lower.contains(":free") -> 2
                            else -> 1
                        }
                    }.thenBy { it.id })

                    val remReq = resp.header("x-ratelimit-remaining-requests")
                    val remTok = resp.header("x-ratelimit-remaining-tokens")
                    val headerNote = buildString {
                        if (!remReq.isNullOrBlank()) append("Req limit left: $remReq. ")
                        if (!remTok.isNullOrBlank()) append("Token limit left: $remTok.")
                    }.trim()

                    Triple(
                        models.ifEmpty { provider.defaultModels.map { ModelInfo(it) } },
                        null,
                        headerNote,
                    )
                }
            }.getOrElse { e ->
                lastError = e.message ?: "Failed to connect"
                null
            }
            if (result != null) return result
        }
        return Triple(provider.defaultModels.map { ModelInfo(it) }, lastError, "")
    }

    fun streamChat(
        profile: ApiProfile,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntity>,
        autoMemoryEnabled: Boolean,
        customSystemPrompt: String,
    ): Flow<StreamEvent> = flow {
        val apiKey = profile.apiKey.trim()
        if (apiKey.isEmpty() && profile.provider != AiProvider.CUSTOM) {
            emit(StreamEvent.Error("No API key configured. Tap API Keys & Credits to add one."))
            return@flow
        }
        val model = profile.selectedModel.trim().ifBlank {
            profile.provider.defaultModels.firstOrNull() ?: ""
        }
        if (model.isBlank()) {
            emit(StreamEvent.Error("No model selected. Detect models or enter a model ID in API Settings."))
            return@flow
        }
        val base = normalizeBaseUrl(profile.baseUrl, profile.provider)
        if (base.isBlank()) {
            emit(StreamEvent.Error("No Base URL configured for Custom endpoint."))
            return@flow
        }

        val systemInstruction = buildSystemPrompt(memories, autoMemoryEnabled, customSystemPrompt)
        val normalizedHistory = normalizeConversationTurns(history)

        when (profile.provider) {
            AiProvider.GEMINI -> streamGemini(base, apiKey, model, systemInstruction, normalizedHistory) { emit(it) }
            AiProvider.ANTHROPIC -> streamAnthropic(base, apiKey, model, systemInstruction, normalizedHistory) { emit(it) }
            AiProvider.OPENAI,
            AiProvider.OPENROUTER,
            AiProvider.DEEPSEEK,
            AiProvider.GROQ,
            AiProvider.XAI,
            AiProvider.CUSTOM -> streamOpenAiCompatible(base, apiKey, model, systemInstruction, normalizedHistory, profile.provider) { emit(it) }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Ensures:
     * 1) Error placeholders are skipped.
     * 2) Consecutive same-role messages are coalesced (required by Gemini & Anthropic).
     * 3) Only the most recent media turn(s) retain heavy binary attachments so multi-turn follow-ups never OOM or hit payload caps.
     */
    private fun normalizeConversationTurns(raw: List<ChatMessageEntity>): List<PreparedTurn> {
        val valid = raw.filter { !it.isError && (it.content.isNotBlank() || it.parsedAttachments().isNotEmpty()) }
        if (valid.isEmpty()) return emptyList()

        val lastMediaMsgIndex = valid.indexOfLast { it.parsedAttachments().isNotEmpty() }
        val coalesced = mutableListOf<PreparedTurn>()

        valid.forEachIndexed { idx, msg ->
            val role = if (msg.role == "user") "user" else "assistant"
            val rawAttachments = msg.parsedAttachments()
            val keepBinary = idx >= lastMediaMsgIndex && rawAttachments.isNotEmpty()
            val text = if (!keepBinary && rawAttachments.isNotEmpty()) {
                val names = rawAttachments.joinToString(", ") { it.displayName }
                "${msg.content}\n[Previously attached media: $names]".trim()
            } else {
                msg.content
            }
            val turnAttachments = if (keepBinary) rawAttachments else emptyList()

            val last = coalesced.lastOrNull()
            if (last != null && last.role == role) {
                coalesced[coalesced.lastIndex] = last.copy(
                    text = listOf(last.text, text).filter { it.isNotBlank() }.joinToString("\n\n"),
                    attachments = last.attachments + turnAttachments,
                )
            } else {
                coalesced.add(PreparedTurn(role = role, text = text, attachments = turnAttachments))
            }
        }
        return coalesced
    }

    private fun buildSystemPrompt(
        memories: List<MemoryEntity>,
        autoMemoryEnabled: Boolean,
        customSystemPrompt: String,
    ): String = buildString {
        appendLine("You are OmniChat, a helpful, clear, and intelligent AI assistant.")
        appendLine("Format responses cleanly with Markdown. Always use fenced code blocks with language tags (e.g. ```kotlin, ```python, ```bash) for code, commands, or copyable blocks.")
        if (customSystemPrompt.isNotBlank()) {
            appendLine()
            appendLine("User custom instructions:")
            appendLine(customSystemPrompt.trim())
        }
        if (memories.isNotEmpty()) {
            appendLine()
            appendLine("[SAVED USER MEMORIES - Keep these facts/preferences in mind naturally:]")
            memories.forEach { m ->
                appendLine("- (${m.category}) ${m.content}")
            }
        }
        if (autoMemoryEnabled) {
            appendLine()
            appendLine("[MEMORY SAVING RULE]:")
            appendLine("If the user explicitly asks you to remember something (e.g. 'remember...', 'tandaan mo...', 'save this...'), OR shares an important durable preference, identity detail, or ongoing project goal, append a silent tag at the very end of your reply in the exact format:")
            appendLine("[[REMEMBER: Category | concise 1-sentence fact to remember]]")
            appendLine("Valid categories: Preference, Personal Fact, Project, Instruction, Note.")
            appendLine("Only emit [[REMEMBER: ...]] when genuinely worth remembering across future chats.")
        }
    }

    private suspend fun streamGemini(
        base: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        history: List<PreparedTurn>,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val contents = JSONArray()
        for (turn in history) {
            val role = if (turn.role == "user") "user" else "model"
            val parts = JSONArray()
            val attachments = turn.attachments
            val maxImgDim = when {
                attachments.size <= 4 -> 1536
                attachments.size <= 12 -> 1024
                else -> 768
            }
            val framesPerVideo = when {
                attachments.count { it.kind == MediaKind.VIDEO } <= 2 -> 6
                attachments.count { it.kind == MediaKind.VIDEO } <= 5 -> 4
                else -> 2
            }

            for (att in attachments) {
                when (att.kind) {
                    MediaKind.IMAGE -> {
                        val b64 = MediaProcessor.encodeImageToBase64(att.localPath, maxImgDim)
                        if (b64 != null) {
                            parts.put(
                                JSONObject().put(
                                    "inlineData",
                                    JSONObject().put("mimeType", "image/jpeg").put("data", b64)
                                )
                            )
                        }
                    }
                    MediaKind.DOCUMENT -> {
                        val docText = MediaProcessor.readDocumentText(att.localPath)
                        parts.put(
                            JSONObject().put(
                                "text",
                                "[Attached file: ${att.displayName}]\n```\n$docText\n```"
                            )
                        )
                    }
                    MediaKind.VIDEO -> {
                        val file = File(att.localPath)
                        if (file.exists()) {
                            if (file.length() <= 12L * 1024L * 1024L) {
                                val bytes = file.readBytes()
                                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                parts.put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject().put("mimeType", att.mimeType.ifBlank { "video/mp4" }).put("data", b64)
                                    )
                                )
                            } else {
                                val uploaded = uploadToGeminiFilesApi(base, apiKey, file, att.mimeType)
                                if (uploaded != null) {
                                    parts.put(
                                        JSONObject().put(
                                            "fileData",
                                            JSONObject().put("mimeType", att.mimeType.ifBlank { "video/mp4" }).put("fileUri", uploaded)
                                        )
                                    )
                                } else {
                                    val frames = MediaProcessor.extractVideoKeyframesBase64(
                                        att.localPath,
                                        maxFrames = framesPerVideo,
                                        maxDimension = maxImgDim,
                                    )
                                    parts.put(JSONObject().put("text", "[Video ${att.displayName} keyframes:]"))
                                    frames.forEach { kf ->
                                        parts.put(
                                            JSONObject().put(
                                                "inlineData",
                                                JSONObject().put("mimeType", "image/jpeg").put("data", kf.base64Jpeg)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (turn.text.isNotBlank() || parts.length() == 0) {
                parts.put(JSONObject().put("text", turn.text.ifBlank { "Analyze the attached media." }))
            }
            contents.put(JSONObject().put("role", role).put("parts", parts))
        }

        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
            put("contents", contents)
        }

        val cleanModel = model.removePrefix("models/")
        val url = "$base/v1beta/models/$cleanModel:streamGenerateContent?alt=sse&key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    emit(StreamEvent.Error(parseErrorMessage(errBody, resp.code)))
                    return
                }
                val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream()))
                var tokenSummary = ""
                var receivedAnyText = false
                var blockNote = ""
                var streamError: String? = null
                var line: String? = null
                while (currentCoroutineContext().isActive && reader.readLine().also { line = it } != null) {
                    val l = line ?: continue
                    if (!l.startsWith("data:")) continue
                    val data = l.removePrefix("data:").trim()
                    if (data.isBlank() || data == "[DONE]") continue
                    runCatching {
                        val obj = JSONObject(data)
                        val errObj = obj.optJSONObject("error")
                        if (errObj != null) {
                            streamError = errObj.optString("message").ifBlank { errObj.toString() }
                        }
                        val feedback = obj.optJSONObject("promptFeedback")
                        val blockReason = feedback?.optString("blockReason").orEmpty()
                        if (blockReason.isNotBlank()) {
                            blockNote = "Request blocked by Gemini safety filter ($blockReason)."
                        }
                        val candidates = obj.optJSONArray("candidates")
                        if (candidates != null && candidates.length() > 0) {
                            val first = candidates.getJSONObject(0)
                            val finish = first.optString("finishReason")
                            if (finish == "SAFETY" || finish == "RECITATION") {
                                blockNote = "Response stopped ($finish)."
                            }
                            val parts = first.optJSONObject("content")?.optJSONArray("parts")
                            if (parts != null) {
                                for (i in 0 until parts.length()) {
                                    val txt = parts.getJSONObject(i).optString("text")
                                    if (txt.isNotEmpty()) {
                                        receivedAnyText = true
                                        emit(StreamEvent.Delta(txt))
                                    }
                                }
                            }
                        }
                        val usage = obj.optJSONObject("usageMetadata")
                        if (usage != null) {
                            val total = usage.optInt("totalTokenCount", 0)
                            if (total > 0) tokenSummary = "$total tokens"
                        }
                    }
                }
                if (streamError != null) {
                    emit(StreamEvent.Error(streamError!!))
                    return
                }
                if (!receivedAnyText && blockNote.isNotBlank()) {
                    emit(StreamEvent.Error(blockNote))
                    return
                }
                if (tokenSummary.isNotBlank()) emit(StreamEvent.Meta(tokenInfo = tokenSummary))
                emit(StreamEvent.Completed)
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            emit(StreamEvent.Error(e.message ?: "Gemini connection failed"))
        }
    }

    private suspend fun uploadToGeminiFilesApi(base: String, apiKey: String, file: File, mimeType: String): String? {
        return runCatching {
            val mime = mimeType.ifBlank { "video/mp4" }
            val startReq = Request.Builder()
                .url("$base/upload/v1beta/files?key=$apiKey")
                .addHeader("X-Goog-Upload-Protocol", "resumable")
                .addHeader("X-Goog-Upload-Command", "start")
                .addHeader("X-Goog-Upload-Header-Content-Length", file.length().toString())
                .addHeader("X-Goog-Upload-Header-Content-Type", mime)
                .post(JSONObject().put("file", JSONObject().put("display_name", file.name)).toString().toRequestBody("application/json".toMediaType()))
                .build()
            val uploadUrl = client.newCall(startReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.header("X-Goog-Upload-URL")
            } ?: return null

            val uploadReq = Request.Builder()
                .url(uploadUrl)
                .addHeader("X-Goog-Upload-Offset", "0")
                .addHeader("X-Goog-Upload-Command", "upload, finalize")
                .post(file.asRequestBody(mime.toMediaType()))
                .build()
            val fileObj = client.newCall(uploadReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string().orEmpty()).optJSONObject("file")
            } ?: return null

            val fileName = fileObj.optString("name")
            val fileUri = fileObj.optString("uri")
            var state = fileObj.optString("state", "ACTIVE")
            var attempts = 0
            while (state == "PROCESSING" && attempts < 15 && fileName.isNotBlank()) {
                delay(1500L)
                attempts++
                val checkReq = Request.Builder()
                    .url("$base/v1beta/$fileName?key=$apiKey")
                    .get()
                    .build()
                client.newCall(checkReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        state = JSONObject(resp.body?.string().orEmpty()).optString("state", state)
                    }
                }
            }
            if (state == "ACTIVE" && fileUri.isNotBlank()) fileUri else null
        }.getOrNull()
    }

    private suspend fun streamAnthropic(
        base: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        history: List<PreparedTurn>,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val messagesArr = JSONArray()
        for (turn in history) {
            if (turn.attachments.isEmpty()) {
                messagesArr.put(JSONObject().put("role", turn.role).put("content", turn.text))
            } else {
                val contentBlocks = JSONArray()
                appendOpenAiOrAnthropicAttachments(turn.attachments, contentBlocks, isAnthropic = true)
                contentBlocks.put(
                    JSONObject().put("type", "text").put("text", turn.text.ifBlank { "Analyze the attached media." })
                )
                messagesArr.put(JSONObject().put("role", turn.role).put("content", contentBlocks))
            }
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("max_tokens", 4096)
            put("system", systemInstruction)
            put("stream", true)
            put("messages", messagesArr)
        }

        val url = if (base.endsWith("/messages")) base else "$base/messages"
        val req = Request.Builder()
            .url(url)
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = parseErrorMessage(resp.body?.string().orEmpty(), resp.code)
                    emit(StreamEvent.Error(err))
                    return
                }
                val remReq = resp.header("anthropic-ratelimit-requests-remaining")
                val rateNote = if (!remReq.isNullOrBlank()) "$remReq reqs left" else ""
                val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream()))
                var inputTok = 0
                var outputTok = 0
                var streamError: String? = null
                var line: String? = null
                while (currentCoroutineContext().isActive && reader.readLine().also { line = it } != null) {
                    val l = line ?: continue
                    if (!l.startsWith("data:")) continue
                    val data = l.removePrefix("data:").trim()
                    if (data.isBlank() || data == "[DONE]") continue
                    runCatching {
                        val obj = JSONObject(data)
                        when (obj.optString("type")) {
                            "error" -> {
                                val msg = obj.optJSONObject("error")?.optString("message").orEmpty()
                                if (msg.isNotBlank()) streamError = msg
                            }
                            "message_start" -> {
                                val u = obj.optJSONObject("message")?.optJSONObject("usage")
                                if (u != null) inputTok = u.optInt("input_tokens", 0)
                            }
                            "content_block_delta" -> {
                                val delta = obj.optJSONObject("delta")
                                if (delta?.optString("type") == "text_delta") {
                                    val txt = delta.optString("text")
                                    if (txt.isNotEmpty()) emit(StreamEvent.Delta(txt))
                                }
                            }
                            "message_delta" -> {
                                val u = obj.optJSONObject("usage")
                                if (u != null) outputTok = u.optInt("output_tokens", outputTok)
                            }
                        }
                    }
                }
                if (streamError != null) {
                    emit(StreamEvent.Error(streamError!!))
                    return
                }
                val total = inputTok + outputTok
                val tokInfo = if (total > 0) "$total tokens" else ""
                if (tokInfo.isNotBlank() || rateNote.isNotBlank()) {
                    emit(StreamEvent.Meta(tokenInfo = tokInfo, rateLimitNote = rateNote))
                }
                emit(StreamEvent.Completed)
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            emit(StreamEvent.Error(e.message ?: "Anthropic connection failed"))
        }
    }

    private suspend fun streamOpenAiCompatible(
        base: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        history: List<PreparedTurn>,
        provider: AiProvider,
        emit: suspend (StreamEvent) -> Unit,
    ) {
        val messagesArr = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemInstruction))
        }
        for (turn in history) {
            if (turn.attachments.isEmpty()) {
                messagesArr.put(JSONObject().put("role", turn.role).put("content", turn.text))
            } else {
                val parts = JSONArray()
                appendOpenAiOrAnthropicAttachments(turn.attachments, parts, isAnthropic = false)
                parts.put(
                    JSONObject().put("type", "text").put("text", turn.text.ifBlank { "Analyze the attached media." })
                )
                messagesArr.put(JSONObject().put("role", turn.role).put("content", parts))
            }
        }

        val urlCandidates = buildList {
            if (base.endsWith("/chat/completions")) {
                add(base)
            } else {
                add("$base/chat/completions")
                if (!base.endsWith("/v1")) add("$base/v1/chat/completions")
            }
        }.distinct()

        suspend fun executeAttempt(url: String, includeStreamOptions: Boolean): Int {
            val payload = JSONObject().apply {
                put("model", model)
                put("messages", messagesArr)
                put("stream", true)
                if (includeStreamOptions) {
                    put("stream_options", JSONObject().put("include_usage", true))
                }
            }
            val builder = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
            if (apiKey.isNotBlank()) {
                builder.addHeader("Authorization", "Bearer $apiKey")
            }
            if (provider == AiProvider.OPENROUTER) {
                builder.addHeader("HTTP-Referer", "https://omnichat.android.app")
                builder.addHeader("X-Title", "OmniChat Android")
            }

            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    if (resp.code == 404) return 404
                    if (includeStreamOptions && resp.code == 400 && errBody.contains("stream_options", ignoreCase = true)) {
                        return 400
                    }
                    emit(StreamEvent.Error(parseErrorMessage(errBody, resp.code)))
                    return 200
                }

                val remReq = resp.header("x-ratelimit-remaining-requests")
                val rateNote = if (!remReq.isNullOrBlank()) "$remReq reqs left" else ""
                val contentType = resp.header("Content-Type").orEmpty()

                // Some 3rd-party OpenAI-compatible proxies return plain JSON even when stream=true
                if (contentType.contains("application/json", ignoreCase = true) &&
                    !contentType.contains("event-stream", ignoreCase = true)
                ) {
                    val jsonBody = resp.body?.string().orEmpty()
                    val obj = runCatching { JSONObject(jsonBody) }.getOrNull()
                    val errObj = obj?.optJSONObject("error")
                    if (errObj != null) {
                        emit(StreamEvent.Error(errObj.optString("message").ifBlank { errObj.toString() }))
                        return 200
                    }
                    val firstMsg = obj?.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    val text = firstMsg?.optString("content").orEmpty()
                        .ifBlank { firstMsg?.optString("reasoning_content").orEmpty() }
                    if (text.isNotEmpty()) {
                        emit(StreamEvent.Delta(text))
                    } else {
                        emit(StreamEvent.Error(parseErrorMessage(jsonBody, resp.code)))
                        return 200
                    }
                    val usage = obj?.optJSONObject("usage")
                    val total = usage?.optInt("total_tokens", 0) ?: 0
                    val tokInfo = if (total > 0) "$total tokens" else ""
                    if (tokInfo.isNotBlank() || rateNote.isNotBlank()) {
                        emit(StreamEvent.Meta(tokenInfo = tokInfo, rateLimitNote = rateNote))
                    }
                    emit(StreamEvent.Completed)
                    return 200
                }

                val reader = BufferedReader(InputStreamReader(resp.body!!.byteStream()))
                var tokenInfo = ""
                var receivedContent = false
                val reasoningFallback = StringBuilder()
                var streamError: String? = null
                var line: String? = null
                while (currentCoroutineContext().isActive && reader.readLine().also { line = it } != null) {
                    val l = line ?: continue
                    if (!l.startsWith("data:")) continue
                    val data = l.removePrefix("data:").trim()
                    if (data.isBlank() || data == "[DONE]") continue
                    runCatching {
                        val obj = JSONObject(data)
                        val errObj = obj.optJSONObject("error")
                        if (errObj != null) {
                            streamError = errObj.optString("message").ifBlank { errObj.toString() }
                        }
                        val choices = obj.optJSONArray("choices")
                        if (choices != null && choices.length() > 0) {
                            val choice = choices.getJSONObject(0)
                            val delta = choice.optJSONObject("delta")
                            val content = delta?.optString("content").orEmpty()
                            if (content.isNotEmpty()) {
                                receivedContent = true
                                emit(StreamEvent.Delta(content))
                            } else {
                                val reasoning = delta?.optString("reasoning_content").orEmpty()
                                if (reasoning.isNotEmpty()) reasoningFallback.append(reasoning)
                                val nonStreamMsg = choice.optJSONObject("message")?.optString("content").orEmpty()
                                if (nonStreamMsg.isNotEmpty()) {
                                    receivedContent = true
                                    emit(StreamEvent.Delta(nonStreamMsg))
                                }
                            }
                        }
                        val usage = obj.optJSONObject("usage")
                        if (usage != null) {
                            val total = usage.optInt("total_tokens", 0)
                            if (total > 0) tokenInfo = "$total tokens"
                        }
                    }
                }
                if (!receivedContent && reasoningFallback.isNotEmpty()) {
                    emit(StreamEvent.Delta(reasoningFallback.toString()))
                }
                if (streamError != null) {
                    emit(StreamEvent.Error(streamError!!))
                    return 200
                }
                if (tokenInfo.isNotBlank() || rateNote.isNotBlank()) {
                    emit(StreamEvent.Meta(tokenInfo = tokenInfo, rateLimitNote = rateNote))
                }
                emit(StreamEvent.Completed)
                return 200
            }
        }

        runCatching {
            for (url in urlCandidates) {
                val status = executeAttempt(url, includeStreamOptions = true)
                if (status == 200) return
                if (status == 400) {
                    val retryStatus = executeAttempt(url, includeStreamOptions = false)
                    if (retryStatus == 200) return
                }
                if (status == 404 && url == urlCandidates.last()) {
                    emit(StreamEvent.Error("HTTP 404: Chat completions endpoint not found at $url"))
                }
            }
        }.onFailure { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            emit(StreamEvent.Error(e.message ?: "Request failed"))
        }
    }

    private suspend fun appendOpenAiOrAnthropicAttachments(
        attachments: List<MediaAttachment>,
        targetArray: JSONArray,
        isAnthropic: Boolean,
    ) {
        val maxImgDim = when {
            attachments.size <= 4 -> 1536
            attachments.size <= 12 -> 1024
            else -> 768
        }
        val videoCount = attachments.count { it.kind == MediaKind.VIDEO }
        val framesPerVideo = when {
            videoCount <= 2 -> 6
            videoCount <= 5 -> 4
            else -> 2
        }

        for (att in attachments) {
            when (att.kind) {
                MediaKind.IMAGE -> {
                    val b64 = MediaProcessor.encodeImageToBase64(att.localPath, maxImgDim) ?: continue
                    if (isAnthropic) {
                        targetArray.put(
                            JSONObject()
                                .put("type", "image")
                                .put(
                                    "source",
                                    JSONObject()
                                        .put("type", "base64")
                                        .put("media_type", "image/jpeg")
                                        .put("data", b64)
                                )
                        )
                    } else {
                        targetArray.put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                        )
                    }
                }
                MediaKind.DOCUMENT -> {
                    val docText = MediaProcessor.readDocumentText(att.localPath)
                    targetArray.put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", "[Attached file: ${att.displayName}]\n```\n$docText\n```")
                    )
                }
                MediaKind.VIDEO -> {
                    val keyframes = MediaProcessor.extractVideoKeyframesBase64(
                        att.localPath,
                        maxFrames = framesPerVideo,
                        maxDimension = maxImgDim,
                    )
                    if (keyframes.isNotEmpty()) {
                        targetArray.put(
                            JSONObject()
                                .put("type", "text")
                                .put(
                                    "text",
                                    "[Attached video '${att.displayName}' (${MediaProcessor.formatDuration(att.durationMs)}), represented by ${keyframes.size} chronological keyframes:]"
                                )
                        )
                        for (kf in keyframes) {
                            if (isAnthropic) {
                                targetArray.put(
                                    JSONObject()
                                        .put("type", "image")
                                        .put(
                                            "source",
                                            JSONObject()
                                                .put("type", "base64")
                                                .put("media_type", "image/jpeg")
                                                .put("data", kf.base64Jpeg)
                                        )
                                )
                            } else {
                                targetArray.put(
                                    JSONObject()
                                        .put("type", "image_url")
                                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${kf.base64Jpeg}"))
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun parseErrorMessage(body: String, code: Int): String {
        val parsed = runCatching {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()
        return parsed ?: "HTTP $code: ${body.take(180).ifBlank { "Request rejected by provider" }}"
    }
}
