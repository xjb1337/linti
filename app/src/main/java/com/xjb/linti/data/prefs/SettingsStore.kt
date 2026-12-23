package com.xjb.linti.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AiProvider(val label: String) {
    DEEPSEEK("DeepSeek"),
    OPENAI_COMPATIBLE("OpenAI 兼容"),
    CUSTOM("自定义"),
}

enum class AiExplanationReasoningEffort(
    val label: String,
    val apiValue: String,
    val explanationMaxTokens: Int,
    val generationMaxTokens: Int,
) {
    NONE("不思考", "none", 2048, 4096),
    LOW("低", "low", 4096, 8192),
    HIGH("高", "high", 8192, 16384),
}

data class SettingsSnapshot(
    val provider: AiProvider = AiProvider.DEEPSEEK,
    val hasApiKey: Boolean = false,
    val apiKeyHint: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val callAiOnlyWhenLocalFails: Boolean = true,
    val aiExplanationReasoningEffort: AiExplanationReasoningEffort = AiExplanationReasoningEffort.HIGH,
)

interface SettingsStore {
    val isUsingPlaintextFallback: Boolean
        get() = false
    val plaintextFallbackState: StateFlow<Boolean>
        get() = DefaultFalseFallbackState

    fun snapshot(): SettingsSnapshot
    fun saveAiConfiguration(
        provider: AiProvider,
        apiKey: String?,
        baseUrl: String,
        model: String = "",
    )
    fun clearApiKey()
    fun setAiExplanationReasoningEffort(effort: AiExplanationReasoningEffort)
    fun setCallAiOnlyWhenLocalFails(enabled: Boolean)
    fun apiKeyForRequest(): String
}

private val DefaultFalseFallbackState: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

class SecureSettingsStore(
    context: Context,
    private val encryptedPrefsFactory: ((Context) -> SharedPreferences)? = null,
) : SettingsStore {
    private val appContext = context.applicationContext
    private val _isUsingPlaintextFallback = MutableStateFlow(false)
    private val _plaintextFallbackState: StateFlow<Boolean> = _isUsingPlaintextFallback.asStateFlow()
    private val prefsHolder: Pair<SharedPreferences, Boolean> by lazy { createPreferences() }
    private val prefs: SharedPreferences get() = prefsHolder.first

    override val isUsingPlaintextFallback: Boolean
        get() = prefsHolder.second

    override val plaintextFallbackState: StateFlow<Boolean>
        get() {
            // Ensure lazy prefs initialization has run so StateFlow reflects actual fallback status
            prefsHolder
            return _plaintextFallbackState
        }

    override fun snapshot(): SettingsSnapshot {
        val key = prefs.getString(KEY_API_KEY, "").orEmpty()
        return SettingsSnapshot(
            provider = runCatching {
                AiProvider.valueOf(prefs.getString(KEY_PROVIDER, AiProvider.DEEPSEEK.name).orEmpty())
            }.getOrDefault(AiProvider.DEEPSEEK),
            hasApiKey = key.isNotBlank(),
            apiKeyHint = if (key.isNotBlank()) "已保存" else "",
            baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
            model = prefs.getString(KEY_MODEL, "").orEmpty(),
            callAiOnlyWhenLocalFails = prefs.getBoolean(KEY_AI_ONLY_ON_FAILURE, true),
            aiExplanationReasoningEffort = runCatching {
                AiExplanationReasoningEffort.valueOf(
                    prefs.getString(KEY_AI_EXPLANATION_REASONING_EFFORT, AiExplanationReasoningEffort.HIGH.name).orEmpty(),
                )
            }.getOrDefault(AiExplanationReasoningEffort.HIGH),
        )
    }

    override fun saveAiConfiguration(
        provider: AiProvider,
        apiKey: String?,
        baseUrl: String,
        model: String,
    ) {
        val editor = prefs.edit()
            .putString(KEY_PROVIDER, provider.name)
            .putString(KEY_BASE_URL, baseUrl.trim())
            .putString(KEY_MODEL, model.trim())
            .remove(LEGACY_KEY_OCR_API_KEY)
            .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
        if (!apiKey.isNullOrBlank()) {
            editor.putString(KEY_API_KEY, apiKey.trim())
        }
        editor.apply()
        clearFallbackKey(KEY_API_KEY)
        clearLegacyOcrFallbackKeys()
    }

    override fun clearApiKey() {
        prefs.edit()
            .remove(KEY_API_KEY)
            .remove(LEGACY_KEY_OCR_API_KEY)
            .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
            .apply()
        clearFallbackKey(KEY_API_KEY)
        clearLegacyOcrFallbackKeys()
    }

    override fun setAiExplanationReasoningEffort(effort: AiExplanationReasoningEffort) {
        prefs.edit().putString(KEY_AI_EXPLANATION_REASONING_EFFORT, effort.name).apply()
    }

    override fun setCallAiOnlyWhenLocalFails(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_ONLY_ON_FAILURE, enabled).apply()
    }

    override fun apiKeyForRequest(): String =
        prefs.getString(KEY_API_KEY, "").orEmpty()

    private fun clearFallbackKey(key: String) {
        val fallback = appContext.getSharedPreferences(FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
        if (fallback !== prefs && fallback.contains(key)) {
            fallback.edit().remove(key).apply()
        }
    }

    private fun clearLegacyOcrFallbackKeys() {
        val fallback = appContext.getSharedPreferences(FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
        val hasLegacy = fallback.contains(LEGACY_KEY_OCR_API_KEY) || fallback.contains(LEGACY_KEY_PLAIN_OCR_API_KEY)
        if (hasLegacy) {
            fallback.edit()
                .remove(LEGACY_KEY_OCR_API_KEY)
                .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
                .apply()
        }
    }

    private fun createPreferences(): Pair<SharedPreferences, Boolean> {
        val encrypted = runCatching {
            encryptedPrefsFactory?.invoke(appContext) ?: run {
                val masterKey = MasterKey.Builder(appContext)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    appContext,
                    SECURE_FILE_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }
        }
        return encrypted.getOrNull()?.let { pref ->
            _isUsingPlaintextFallback.value = false
            // Clean legacy OCR keys from encrypted prefs and any stale plaintext keys from fallback.
            if (pref.contains(LEGACY_KEY_OCR_API_KEY) || pref.contains(LEGACY_KEY_PLAIN_OCR_API_KEY)) {
                pref.edit()
                    .remove(LEGACY_KEY_OCR_API_KEY)
                    .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
                    .apply()
            }
            val fallback = appContext.getSharedPreferences(FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
            if (fallback !== pref && (
                    fallback.contains(KEY_API_KEY) ||
                        fallback.contains(LEGACY_KEY_OCR_API_KEY) ||
                        fallback.contains(LEGACY_KEY_PLAIN_OCR_API_KEY)
                    )
            ) {
                fallback.edit()
                    .remove(KEY_API_KEY)
                    .remove(LEGACY_KEY_OCR_API_KEY)
                    .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
                    .apply()
            }
            pref to false
        } ?: run {
            // Keeps the app usable on devices with a broken keystore. Keys never leave the sandbox.
            _isUsingPlaintextFallback.value = true
            val fallback = appContext.getSharedPreferences(FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
            if (fallback.contains(LEGACY_KEY_OCR_API_KEY) || fallback.contains(LEGACY_KEY_PLAIN_OCR_API_KEY)) {
                fallback.edit()
                    .remove(LEGACY_KEY_OCR_API_KEY)
                    .remove(LEGACY_KEY_PLAIN_OCR_API_KEY)
                    .apply()
            }
            fallback to true
        }
    }

    companion object {
        const val SECURE_FILE_NAME = "linti_secure_settings"
        const val FALLBACK_FILE_NAME = "linti_settings"
        private const val KEY_PROVIDER = "ai_provider"
        private const val KEY_API_KEY = "ai_api_key"
        private const val KEY_BASE_URL = "ai_base_url"
        private const val KEY_MODEL = "ai_model"
        private const val KEY_AI_EXPLANATION_REASONING_EFFORT = "ai_explanation_reasoning_effort"
        private const val KEY_AI_ONLY_ON_FAILURE = "ai_only_on_failure"
        private const val LEGACY_KEY_OCR_API_KEY = "deepseek_ocr_api_key"
        private const val LEGACY_KEY_PLAIN_OCR_API_KEY = "ocr_api_key"
    }
}
