package com.xjb.linti.data.explanation

import com.xjb.linti.data.import.AiConnectionTestResult
import com.xjb.linti.data.import.AiConnectionTester
import com.xjb.linti.data.import.OpenAiCompatibleAiClient
import com.xjb.linti.data.prefs.AiProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleUrlTest {

    @Test
    fun normalizeOpenAiBaseUrlStripsTrailingSlashesAndChatCompletionsSuffix() {
        assertEquals("https://api.openai.com/v1", normalizeOpenAiBaseUrl("https://api.openai.com/v1/").trimEnd('/'))
        assertEquals("https://api.openai.com/v1", normalizeOpenAiBaseUrl("https://api.openai.com/v1/chat/completions"))
        assertEquals("https://api.openai.com/v1", normalizeOpenAiBaseUrl("  https://api.openai.com/v1/chat/completions/  "))
        assertEquals("https://proxy.example.com/openai/v1", normalizeOpenAiBaseUrl("https://proxy.example.com/openai/v1/CHAT/COMPLETIONS"))
        assertEquals("", normalizeOpenAiBaseUrl("   "))
    }

    @Test
    fun explanationConfigAndConnectionTesterHandleFullChatCompletionsUrl() = runBlocking {
        val settings = FakeExplanationSettings().apply {
            saveAiConfiguration(
                provider = AiProvider.OPENAI_COMPATIBLE,
                apiKey = "sk-custom-openai-key",
                baseUrl = "https://openrouter.ai/api/v1/chat/completions",
                model = "openai/gpt-4o-mini",
            )
        }
        val config = explanationConfig(settings)
        assertEquals("https://openrouter.ai/api/v1", config.baseUrl)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", config.endpoint)
        assertEquals("openai/gpt-4o-mini", config.model)

        // Verify AiConnectionTester hits /models without duplicating /chat/completions
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverCerts = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientCerts = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverCerts.sslSocketFactory(), false)
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
            server.start()
            val httpClient = OkHttpClient.Builder()
                .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                .build()
            val tester = AiConnectionTester(httpClient)
            val fullUrl = server.url("/v1/chat/completions").toString()
            val result = tester.test(apiKey = "sk-custom-openai-key", baseUrl = fullUrl)
            assertTrue(result is AiConnectionTestResult.Success)
            val recorded = server.takeRequest()
            assertEquals("/v1/models", recorded.path)

            // Verify OpenAiCompatibleAiClient also strips /chat/completions cleanly
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"choices":[{"message":{"content":"[{\"type\":\"SINGLE\",\"stem\":\"1+1=?\",\"options\":[{\"label\":\"A\",\"text\":\"2\"},{\"label\":\"B\",\"text\":\"3\"}],\"answer\":\"A\"}]"}}]}""",
                ),
            )
            val aiClient = OpenAiCompatibleAiClient(
                baseUrl = fullUrl,
                apiKey = "sk-custom-openai-key",
                model = "gpt-4o-mini",
                httpClient = httpClient,
            )
            val parsed = aiClient.parseQuestions("1. 1+1=?")
            assertEquals(1, parsed.size)
            assertEquals("/v1/chat/completions", server.takeRequest().path)
        }
    }
}
