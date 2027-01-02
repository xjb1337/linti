package com.xjb.linti.data.prefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class SecureSettingsStoreTest {

    @Test
    fun reportsPlaintextFallbackWhenEncryptedPrefsFactoryThrows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SecureSettingsStore(context) {
            error("keystore unavailable")
        }

        assertTrue(store.plaintextFallbackState.value)
        assertTrue(store.isUsingPlaintextFallback)
        store.saveAiConfiguration(AiProvider.DEEPSEEK, "sk-test-1234", "", "")
        assertTrue(store.snapshot().hasApiKey)

        store.clearApiKey()
        assertFalse(store.snapshot().hasApiKey)
    }

    @Test
    fun initAndClearApiKeyRemoveStrandedFallbackAndLegacyOcrEntries() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fallback = context.getSharedPreferences(SecureSettingsStore.FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
        fallback.edit()
            .putString("ai_api_key", "stranded-ai")
            .putString("deepseek_ocr_api_key", "stranded-ocr")
            .putString("ocr_api_key", "stranded-plain-ocr")
            .commit()

        val encryptedFake = context.getSharedPreferences("fake_encrypted_prefs", Context.MODE_PRIVATE)
        val store = SecureSettingsStore(context) { encryptedFake }

        assertFalse(store.isUsingPlaintextFallback)
        assertFalse(store.plaintextFallbackState.value)
        assertEquals("", fallback.getString("ai_api_key", ""))
        assertEquals("", fallback.getString("deepseek_ocr_api_key", ""))
        assertEquals("", fallback.getString("ocr_api_key", ""))

        store.saveAiConfiguration(AiProvider.OPENAI_COMPATIBLE, "active-ai", "https://example.com", "gpt")
        store.clearApiKey()

        assertEquals("", fallback.getString("ai_api_key", ""))
        assertEquals("", fallback.getString("deepseek_ocr_api_key", ""))
        assertEquals("", fallback.getString("ocr_api_key", ""))
        assertFalse(store.snapshot().hasApiKey)
    }

    @Test
    fun aiExplanationReasoningEffortDefaultsToHighAndPersistsAcrossSettingsChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("linti_secure_settings", "linti_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        val store = SecureSettingsStore(context)
        assertEquals(AiExplanationReasoningEffort.HIGH, store.snapshot().aiExplanationReasoningEffort)
        for (effort in AiExplanationReasoningEffort.entries) {
            store.setAiExplanationReasoningEffort(effort)
            assertEquals(effort, store.snapshot().aiExplanationReasoningEffort)
            assertEquals(effort, SecureSettingsStore(context).snapshot().aiExplanationReasoningEffort)
        }
        store.saveAiConfiguration(AiProvider.DEEPSEEK, "fictional-key", "https://example.invalid/v1", "")
        store.setCallAiOnlyWhenLocalFails(false)
        assertEquals(AiExplanationReasoningEffort.HIGH, store.snapshot().aiExplanationReasoningEffort)
    }
}
