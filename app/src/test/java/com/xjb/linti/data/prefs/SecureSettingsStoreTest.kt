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
        store.saveOcrApiKey("ocr-secret-5678")
        assertTrue(store.snapshot().hasApiKey)
        assertTrue(store.snapshot().hasOcrApiKey)

        store.clearApiKey()
        store.clearOcrApiKey()
        assertFalse(store.snapshot().hasApiKey)
        assertFalse(store.snapshot().hasOcrApiKey)
    }

    @Test
    fun clearApiKeyAndOcrKeyAlsoRemoveStrandedFallbackEntries() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fallback = context.getSharedPreferences(SecureSettingsStore.FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
        fallback.edit()
            .putString("ai_api_key", "stranded-ai")
            .putString("deepseek_ocr_api_key", "stranded-ocr")
            .commit()

        val encryptedFake = context.getSharedPreferences("fake_encrypted_prefs", Context.MODE_PRIVATE)
        val store = SecureSettingsStore(context) { encryptedFake }

        assertFalse(store.isUsingPlaintextFallback)
        assertFalse(store.plaintextFallbackState.value)
        store.saveAiConfiguration(AiProvider.OPENAI_COMPATIBLE, "active-ai", "https://example.com", "gpt")
        store.saveOcrApiKey("active-ocr")

        store.clearApiKey()
        store.clearOcrApiKey()

        assertEquals("", fallback.getString("ai_api_key", ""))
        assertEquals("", fallback.getString("deepseek_ocr_api_key", ""))
        assertFalse(store.snapshot().hasApiKey)
        assertFalse(store.snapshot().hasOcrApiKey)
    }
}
