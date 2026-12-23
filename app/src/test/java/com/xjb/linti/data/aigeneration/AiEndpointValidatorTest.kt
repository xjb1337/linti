package com.xjb.linti.data.aigeneration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEndpointValidatorTest {

    @Test
    fun isOfficialDeepSeekBaseUrlRejectsUserInfoBypass() {
        assertTrue(AiEndpointValidator.isOfficialDeepSeekBaseUrl(""))
        assertTrue(AiEndpointValidator.isOfficialDeepSeekBaseUrl("https://api.deepseek.com"))
        assertTrue(AiEndpointValidator.isOfficialDeepSeekBaseUrl("https://api.deepseek.com/v1/"))
        assertFalse(AiEndpointValidator.isOfficialDeepSeekBaseUrl("https://evil.com@api.deepseek.com"))
        assertFalse(AiEndpointValidator.isOfficialDeepSeekBaseUrl("https://user:pass@api.deepseek.com/v1"))
        assertFalse(AiEndpointValidator.isOfficialDeepSeekBaseUrl("http://api.deepseek.com"))
        assertFalse(AiEndpointValidator.isOfficialDeepSeekBaseUrl("https://api.deepseek.com.evil.com"))
    }

    @Test
    fun validateApiKeyChecksPrintableAscii() {
        assertNull(AiEndpointValidator.validateApiKey("sk-valid_123!@#"))
        assertNotNull(AiEndpointValidator.validateApiKey("   "))
        assertNotNull(AiEndpointValidator.validateApiKey("sk-with space"))
        assertNotNull(AiEndpointValidator.validateApiKey("sk-with\nnewline"))
        assertNotNull(AiEndpointValidator.validateApiKey("sk-中文"))
    }

    @Test
    fun parseRetryAfterMsClampsAndValidates() {
        assertEquals(2_000L, AiEndpointValidator.parseRetryAfterMs("2"))
        assertEquals(30_000L, AiEndpointValidator.parseRetryAfterMs("999"))
        assertNull(AiEndpointValidator.parseRetryAfterMs("-1"))
        assertNull(AiEndpointValidator.parseRetryAfterMs("invalid"))
    }

    @Test
    fun streamingSecretRedactorMasksSecretSplitAcrossChunks() {
        val secret = "sk-secret12345"
        val emitted = StringBuilder()
        val redactor = StreamingSecretRedactor(secret) { emitted.append(it) }

        redactor.accept("答案是 A，key=sk-sec")
        assertFalse(emitted.toString().contains("sk-sec"))

        redactor.accept("ret12345 完成")
        redactor.flush()

        assertEquals("答案是 A，key=[已隐藏] 完成", emitted.toString())
        assertFalse(emitted.toString().contains(secret))
    }

    @Test
    fun streamingSecretRedactorFlushesFalsePrefix() {
        val emitted = StringBuilder()
        val redactor = StreamingSecretRedactor("sk-secret123") { emitted.append(it) }

        redactor.accept("参考 sk-")
        redactor.accept("normal 文本")
        redactor.flush()

        assertEquals("参考 sk-normal 文本", emitted.toString())
    }
}
