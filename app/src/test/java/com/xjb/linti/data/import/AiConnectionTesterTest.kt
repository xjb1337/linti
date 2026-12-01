package com.xjb.linti.data.import

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class AiConnectionTesterTest {
    private lateinit var server: MockWebServer
    private lateinit var clientTls: HandshakeCertificates

    @Before fun setup() {
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
    }

    @After fun teardown() {
        server.shutdown()
    }

    private fun testHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .addInterceptor { chain ->
            val original = chain.request()
            chain.proceed(original.newBuilder().url(server.url(original.url.encodedPath)).build())
        }
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test fun officialDeepSeekReadsBalanceSuccessfully() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"42.50"}]}""",
            ),
        )
        val tester = AiConnectionTester(testHttpClient())
        val result = tester.test(apiKey = "sk-valid-key", baseUrl = "")
        assertTrue(result is AiConnectionTestResult.Success)
        val msg = (result as AiConnectionTestResult.Success).message
        assertTrue(msg.contains("42.50 CNY"))
        val recorded = server.takeRequest()
        assertEquals("/user/balance", recorded.path)
        assertEquals("Bearer sk-valid-key", recorded.getHeader("Authorization"))
    }

    @Test fun officialDeepSeekReportsInsufficientBalanceWhenUnavailable() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"is_available":false,"balance_infos":[{"currency":"CNY","total_balance":"0.00"}]}""",
            ),
        )
        val tester = AiConnectionTester(testHttpClient())
        val result = tester.test(apiKey = "sk-zero-balance")
        assertTrue(result is AiConnectionTestResult.Failure)
        assertTrue((result as AiConnectionTestResult.Failure).message.contains("余额不足"))
    }

    @Test fun rejectsUnauthorizedRedirectAndCustomEndpointUsesModels() = runBlocking {
        val tester = AiConnectionTester(testHttpClient())

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad sk-secret"}}"""))
        val authFail = tester.test(apiKey = "sk-secret")
        assertTrue(authFail is AiConnectionTestResult.Failure)
        assertTrue((authFail as AiConnectionTestResult.Failure).message.contains("认证失败"))
        assertTrue(!authFail.message.contains("sk-secret"))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://evil.example.com"))
        val redirect = tester.test(apiKey = "sk-secret")
        assertTrue(redirect is AiConnectionTestResult.Failure)
        assertTrue((redirect as AiConnectionTestResult.Failure).message.contains("重定向"))
        server.takeRequest()

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val customOk = tester.test(apiKey = "sk-custom", baseUrl = "https://example.com/v1")
        assertTrue(customOk is AiConnectionTestResult.Success)
        assertEquals("/v1/models", server.takeRequest().path)
    }
}
