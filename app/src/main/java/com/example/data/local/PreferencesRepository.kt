package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AiProvider
import com.example.data.model.ApiProfile
import com.example.data.model.CreditBalanceInfo
import com.example.data.model.ModelInfo
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "omnichat_prefs")

data class UserPreferencesState(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val profiles: List<ApiProfile> = emptyList(),
    val activeProfileId: String? = null,
    val autoMemoryEnabled: Boolean = true,
    val customSystemPrompt: String = "",
    val lastActiveSessionId: String? = null,
    val draftComposerText: String = "",
) {
    val activeProfile: ApiProfile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()
}

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PROFILES_JSON = stringPreferencesKey("api_profiles_json")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val AUTO_MEMORY = booleanPreferencesKey("auto_memory_enabled")
        val CUSTOM_SYSTEM_PROMPT = stringPreferencesKey("custom_system_prompt")
        val LAST_ACTIVE_SESSION_ID = stringPreferencesKey("last_active_session_id")
        val DRAFT_COMPOSER_TEXT = stringPreferencesKey("draft_composer_text")
    }

    val preferencesFlow: Flow<UserPreferencesState> = context.dataStore.data.map { prefs ->
        val theme = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        val profiles = parseProfiles(prefs[Keys.PROFILES_JSON] ?: "[]")
        val activeId = prefs[Keys.ACTIVE_PROFILE_ID]
        val autoMemory = prefs[Keys.AUTO_MEMORY] ?: true
        val systemPrompt = prefs[Keys.CUSTOM_SYSTEM_PROMPT] ?: ""
        val lastSession = prefs[Keys.LAST_ACTIVE_SESSION_ID]?.takeIf { it.isNotBlank() }
        val draftText = prefs[Keys.DRAFT_COMPOSER_TEXT] ?: ""
        UserPreferencesState(
            themeMode = theme,
            profiles = profiles,
            activeProfileId = activeId,
            autoMemoryEnabled = autoMemory,
            customSystemPrompt = systemPrompt,
            lastActiveSessionId = lastSession,
            draftComposerText = draftText,
        )
    }

    suspend fun getInitialSnapshot(): UserPreferencesState = preferencesFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAutoMemoryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_MEMORY] = enabled }
    }

    suspend fun setCustomSystemPrompt(prompt: String) {
        context.dataStore.edit { it[Keys.CUSTOM_SYSTEM_PROMPT] = prompt }
    }

    suspend fun setLastActiveSessionId(sessionId: String?) {
        context.dataStore.edit { it[Keys.LAST_ACTIVE_SESSION_ID] = sessionId ?: "" }
    }

    suspend fun setDraftComposerText(text: String) {
        context.dataStore.edit { it[Keys.DRAFT_COMPOSER_TEXT] = text }
    }

    suspend fun setActiveProfileId(profileId: String) {
        context.dataStore.edit { it[Keys.ACTIVE_PROFILE_ID] = profileId }
    }

    suspend fun upsertProfile(profile: ApiProfile, makeActive: Boolean = true) {
        context.dataStore.edit { prefs ->
            val current = parseProfiles(prefs[Keys.PROFILES_JSON] ?: "[]").toMutableList()
            val idx = current.indexOfFirst { it.id == profile.id }
            if (idx >= 0) {
                current[idx] = profile
            } else {
                current.add(profile)
            }
            prefs[Keys.PROFILES_JSON] = serializeProfiles(current)
            if (makeActive || prefs[Keys.ACTIVE_PROFILE_ID].isNullOrBlank()) {
                prefs[Keys.ACTIVE_PROFILE_ID] = profile.id
            }
        }
    }

    suspend fun deleteProfile(profileId: String) {
        context.dataStore.edit { prefs ->
            val current = parseProfiles(prefs[Keys.PROFILES_JSON] ?: "[]")
                .filterNot { it.id == profileId }
            prefs[Keys.PROFILES_JSON] = serializeProfiles(current)
            if (prefs[Keys.ACTIVE_PROFILE_ID] == profileId) {
                prefs[Keys.ACTIVE_PROFILE_ID] = current.firstOrNull()?.id ?: ""
            }
        }
    }

    private fun serializeProfiles(profiles: List<ApiProfile>): String {
        val arr = JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("label", p.label)
                    put("provider", p.provider.name)
                    put("apiKey", p.apiKey)
                    put("baseUrl", p.baseUrl)
                    put("selectedModel", p.selectedModel)
                    p.lastVerifiedMs?.let { put("lastVerifiedMs", it) }
                    put("detectedModels", JSONArray().apply {
                        p.detectedModels.forEach { m ->
                            put(
                                JSONObject().apply {
                                    put("id", m.id)
                                    put("displayName", m.displayName)
                                    m.contextWindow?.let { put("contextWindow", it) }
                                    m.pricingHint?.let { put("pricingHint", it) }
                                    put("supportsVision", m.supportsVision)
                                }
                            )
                        }
                    })
                    p.creditInfo?.let { c ->
                        put(
                            "creditInfo",
                            JSONObject().apply {
                                put("statusTitle", c.statusTitle)
                                put("balanceDisplay", c.balanceDisplay)
                                put("details", c.details)
                                put("isAvailable", c.isAvailable)
                                put("lastCheckedMs", c.lastCheckedMs)
                            }
                        )
                    }
                }
            )
        }
        return arr.toString()
    }

    private fun parseProfiles(json: String): List<ApiProfile> {
        if (json.isBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val provider = runCatching {
                        AiProvider.valueOf(obj.optString("provider", AiProvider.GEMINI.name))
                    }.getOrDefault(AiProvider.GEMINI)
                    val modelsArr = obj.optJSONArray("detectedModels") ?: JSONArray()
                    val models = buildList {
                        for (j in 0 until modelsArr.length()) {
                            val m = modelsArr.getJSONObject(j)
                            add(
                                ModelInfo(
                                    id = m.optString("id"),
                                    displayName = m.optString("displayName", m.optString("id")),
                                    contextWindow = if (m.has("contextWindow")) m.optInt("contextWindow") else null,
                                    pricingHint = if (m.has("pricingHint")) m.optString("pricingHint") else null,
                                    supportsVision = m.optBoolean("supportsVision", true),
                                )
                            )
                        }
                    }
                    val creditObj = obj.optJSONObject("creditInfo")
                    val creditInfo = creditObj?.let { c ->
                        CreditBalanceInfo(
                            statusTitle = c.optString("statusTitle"),
                            balanceDisplay = c.optString("balanceDisplay"),
                            details = c.optString("details"),
                            isAvailable = c.optBoolean("isAvailable", true),
                            lastCheckedMs = c.optLong("lastCheckedMs", System.currentTimeMillis()),
                        )
                    }
                    add(
                        ApiProfile(
                            id = obj.optString("id"),
                            label = obj.optString("label", provider.shortName),
                            provider = provider,
                            apiKey = obj.optString("apiKey"),
                            baseUrl = obj.optString("baseUrl", provider.defaultBaseUrl),
                            selectedModel = obj.optString("selectedModel", provider.defaultModels.firstOrNull().orEmpty()),
                            detectedModels = models.ifEmpty { provider.defaultModels.map { ModelInfo(it) } },
                            creditInfo = creditInfo,
                            lastVerifiedMs = if (obj.has("lastVerifiedMs")) obj.optLong("lastVerifiedMs") else null,
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
