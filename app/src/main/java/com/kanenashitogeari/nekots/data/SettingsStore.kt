package com.kanenashitogeari.nekots.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kanenashitogeari.nekots.llm.Lang
import com.kanenashitogeari.nekots.llm.LlmConfig
import com.kanenashitogeari.nekots.llm.ModelInfo
import com.kanenashitogeari.nekots.llm.PROVIDERS
import com.kanenashitogeari.nekots.llm.Provider
import com.kanenashitogeari.nekots.llm.langByLabel
import com.kanenashitogeari.nekots.llm.providerById
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class Settings(
    val providerId: String = PROVIDERS.first().id,
    /** 회사별로 고른 모델 — 회사를 바꿨다 돌아와도 남아 있게 따로 기억한다 */
    val models: Map<String, String> = emptyMap(),
    /** 회사별 API 키(복호화된 값). 키도 회사마다 따로 둔다. */
    val apiKeys: Map<String, String> = emptyMap(),
    /** 회사별로 서버에서 받아 온 모델 목록 */
    val modelLists: Map<String, List<ModelInfo>> = emptyMap(),
    val customBaseUrl: String = "",
    val targetLang: String = "한국어",
    val autoTranslate: Boolean = false,
) {
    val provider: Provider get() = providerById(providerId)
    val lang: Lang get() = langByLabel(targetLang)

    fun modelOf(provider: Provider): String = models[provider.id] ?: provider.suggested.firstOrNull().orEmpty()
    fun keyOf(provider: Provider): String = apiKeys[provider.id].orEmpty()
    fun baseUrlOf(provider: Provider): String =
        (if (provider.id == "custom") customBaseUrl else provider.baseUrl).trim().trimEnd('/')

    /** 번역을 시작할 수 있을 만큼 채워졌으면 연결 정보를, 아니면 null */
    fun activeConfig(): LlmConfig? {
        val p = provider
        val key = keyOf(p)
        val model = modelOf(p)
        val baseUrl = baseUrlOf(p)
        if (model.isBlank() || baseUrl.isBlank() || (key.isBlank() && !p.keyOptional)) return null
        return LlmConfig(p, baseUrl, key, model)
    }
}

class SettingsStore(private val context: Context) {
    private val providerKey = stringPreferencesKey("provider")
    private val modelsKey = stringPreferencesKey("models")
    private val customBaseUrlKey = stringPreferencesKey("custom_base_url")
    private val targetLangKey = stringPreferencesKey("target_lang")
    private val autoTranslateKey = booleanPreferencesKey("auto_translate")
    private fun apiKeyKey(providerId: String) = stringPreferencesKey("api_key_$providerId")
    private fun modelListKey(providerId: String) = stringPreferencesKey("model_list_$providerId")

    val settings: Flow<Settings> = context.dataStore.data.map { prefs ->
        Settings(
            providerId = prefs[providerKey] ?: PROVIDERS.first().id,
            models = prefs[modelsKey]?.let { runCatching { LenientJson.decodeFromString<Map<String, String>>(it) }.getOrNull() }
                ?: emptyMap(),
            apiKeys = PROVIDERS.mapNotNull { p ->
                prefs[apiKeyKey(p.id)]?.let(KeyVault::decrypt)?.takeIf { it.isNotBlank() }?.let { p.id to it }
            }.toMap(),
            modelLists = PROVIDERS.mapNotNull { p ->
                prefs[modelListKey(p.id)]
                    ?.let { runCatching { LenientJson.decodeFromString<List<ModelInfo>>(it) }.getOrNull() }
                    ?.let { p.id to it }
            }.toMap(),
            customBaseUrl = prefs[customBaseUrlKey].orEmpty(),
            targetLang = prefs[targetLangKey] ?: "한국어",
            autoTranslate = prefs[autoTranslateKey] ?: false,
        )
    }

    suspend fun current(): Settings = settings.first()

    suspend fun setProvider(id: String) = context.dataStore.edit { it[providerKey] = id }

    suspend fun setModel(providerId: String, model: String) = context.dataStore.edit { prefs ->
        val models = prefs[modelsKey]?.let { runCatching { LenientJson.decodeFromString<Map<String, String>>(it) }.getOrNull() }
            ?: emptyMap()
        prefs[modelsKey] = LenientJson.encodeToString(models + (providerId to model.trim()))
    }

    suspend fun setApiKey(providerId: String, key: String) = context.dataStore.edit { prefs ->
        val trimmed = key.trim()
        if (trimmed.isEmpty()) prefs.remove(apiKeyKey(providerId)) else prefs[apiKeyKey(providerId)] = KeyVault.encrypt(trimmed)
    }

    suspend fun setModelList(providerId: String, models: List<ModelInfo>) =
        context.dataStore.edit { it[modelListKey(providerId)] = LenientJson.encodeToString(models) }

    suspend fun setCustomBaseUrl(url: String) = context.dataStore.edit { it[customBaseUrlKey] = url.trim() }
    suspend fun setTargetLang(label: String) = context.dataStore.edit { it[targetLangKey] = label }
    suspend fun setAutoTranslate(on: Boolean) = context.dataStore.edit { it[autoTranslateKey] = on }
}
