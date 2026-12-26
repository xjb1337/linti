package com.xjb.linti.data.import

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiCompatibleAiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var clientTls: HandshakeCertificates

    @Before fun setup() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
    }

    @After fun teardown() {
        server.shutdown()
    }

    private fun testHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
        .addInterceptor { chain ->
            val original = chain.request()
            chain.proceed(original.newBuilder().url(server.url(original.url.encodedPath)).build())
        }
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test fun rejectsUnsafeUrlsAndInvalidApiKey() {
        assertTrue(runCatching { OpenAiCompatibleAiClient("http://example.com", "sk-test") }.exceptionOrNull() is AiConfigurationException)
        assertTrue(runCatching { OpenAiCompatibleAiClient("https://user:pass@example.com", "sk-test") }.exceptionOrNull() is AiConfigurationException)
        assertTrue(runCatching { OpenAiCompatibleAiClient("https://example.com?foo=bar", "sk-test") }.exceptionOrNull() is AiConfigurationException)
        assertTrue(runCatching { OpenAiCompatibleAiClient("https://example.com", "sk-中文") }.exceptionOrNull() is AiConfigurationException)
    }

    @Test fun doesNotFollowRedirects() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/redirected").toString()))
        val client = OpenAiCompatibleAiClient("https://example.com/v1", "sk-test-key", httpClient = testHttpClient())

        val error = runCatching { client.parseQuestions("1. 虚构题干？A. 甲 B. 乙 答案：A") }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertEquals(1, server.requestCount)
    }

    @Test fun officialDeepSeekSendsDisabledThinkingAndParsesDrafts() = runBlocking {
        val content = """[{"sourceNumber":"1","type":"SINGLE","stem":"虚构题干","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"虚构解析"}]"""
        val payload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload.toString()))
        val client = OpenAiCompatibleAiClient("https://api.deepseek.com", "sk-test-key", "deepseek-flash", testHttpClient())

        val drafts = client.parseQuestions("1. 虚构题干？A. 甲 B. 乙 答案：A")

        assertEquals(1, drafts.size)
        assertEquals("虚构题干", drafts.single().stem)
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("deepseek-flash", body.getString("model"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertEquals(0.1, body.getDouble("temperature"), 0.001)
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))
    }

    @Test fun longInputSplitsIntoBatchesAndReportsProgress() = runBlocking {
        val q1 = """[{"sourceNumber":"1","type":"SINGLE","stem":"虚构长文第一题","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","tags":["分类一","分类二"]}]"""
        val q2 = """{"questions":[{"sourceNumber":"2","type":"JUDGE","stem":"虚构长文第二题","options":[],"answer":"true"}]}"""
        server.enqueue(MockResponse().setBody(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q1)))).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q2)))).toString()))
        val block = "1. 虚构题目内容" + "甲".repeat(2000) + "\n\n2. 虚构题目内容" + "乙".repeat(2000)
        val progresses = mutableListOf<String>()
        val client = OpenAiCompatibleAiClient("https://api.deepseek.com", "sk-test-key", "deepseek-flash", testHttpClient())

        val drafts = client.parseQuestions(block) { progresses += it }

        assertEquals(2, server.requestCount)
        assertEquals(2, drafts.size)
        assertEquals("分类一、分类二", drafts[0].tags)
        assertEquals("true", drafts[1].answer)
        assertTrue(progresses.any { "第 1 / 2 批" in it })
        assertTrue(progresses.any { "第 2 / 2 批" in it && "已识别 1 题" in it })
    }

    @Test fun rescuesCompleteObjectsWhenTruncatedAndThrowsOnUnrecoverable() = runBlocking {
        val truncated = """[{"sourceNumber":"1","type":"SINGLE","stem":"完整题目","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A"},{"sourceNumber":"2","stem":"被截断"""
        val payload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("finish_reason", "length").put("message", JSONObject().put("content", truncated))),
        )
        server.enqueue(MockResponse().setBody(payload.toString()))
        val client = OpenAiCompatibleAiClient("https://example.com/v1", "sk-test-key", httpClient = testHttpClient())
        val rescued = client.parseQuestions("1. 完整题目")
        assertEquals(1, rescued.size)
        assertEquals("完整题目", rescued.single().stem)

        val brokenPayload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", "完全不是JSON"))),
        )
        server.enqueue(MockResponse().setBody(brokenPayload.toString()))
        val error = runCatching { client.parseQuestions("1. 坏格式") }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error!!.message!!.contains("未能解析出题目"))
    }

    @Test fun mapsHttpStatusAndTimeoutToClearMessagesWithoutLeakingKey() = runBlocking {
        val key = "sk-secret-key-999"
        val client = OpenAiCompatibleAiClient(
            "https://example.com/v1",
            key,
            httpClient = testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"invalid $key"}}"""))
        val unauthorized = runCatching { client.parseQuestions("1. 题") }.exceptionOrNull()!!
        assertTrue(unauthorized.message!!.contains("认证失败"))
        assertTrue(!unauthorized.message!!.contains(key))

        server.enqueue(MockResponse().setResponseCode(429))
        val rateLimited = runCatching { client.parseQuestions("1. 题") }.exceptionOrNull()!!
        assertTrue(rateLimited.message!!.contains("429"))

        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        val timedOut = runCatching { client.parseQuestions("1. 题") }.exceptionOrNull()!!
        assertTrue(timedOut.message!!.contains("超时"))
    }

    @Test fun retriesOnceOnTransient429AndSucceeds() = runBlocking {
        val content = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"重试成功题","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A"}]}"""
        val okPayload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))),
        ).toString()
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(200).setBody(okPayload))

        val client = OpenAiCompatibleAiClient(
            "https://api.deepseek.com",
            "sk-test-key",
            "deepseek-flash",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
        )
        val drafts = client.parseQuestions("1. 重试成功题")
        assertEquals(2, server.requestCount)
        assertEquals(1, drafts.size)
        assertEquals("重试成功题", drafts.single().stem)
    }

    @Test fun partialBatchFailurePreservesSucceededBatchesWithWarning() = runBlocking {
        val q1 = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"第一批成功题","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A"}]}"""
        val okPayload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q1))),
        ).toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody(okPayload))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))

        val block = "1. 虚构第一题" + "甲".repeat(2000) + "\n\n2. 虚构第二题" + "乙".repeat(2000)
        val client = OpenAiCompatibleAiClient(
            "https://api.deepseek.com",
            "sk-test-key",
            "deepseek-flash",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
        )
        val result = client.parseQuestionsDetailed(block)
        assertEquals(3, server.requestCount)
        assertEquals(1, result.questions.size)
        assertEquals("第一批成功题", result.questions.single().stem)
        assertTrue(result.warnings.any { "第 2/2 批整理失败" in it })
    }

    @Test fun backfillsTrailingEndAnswersAcrossMultipleBatches() = runBlocking {
        val q1 = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"长文第一题","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":""}]}"""
        val q2 = """{"questions":[{"sourceNumber":"2","type":"SINGLE","stem":"长文第二题","options":[{"label":"A","text":"丙"},{"label":"B","text":"丁"}],"answer":""}]}"""
        server.enqueue(MockResponse().setBody(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q1)))).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q2)))).toString()))

        val longText = buildString {
            appendLine("1. 长文第一题" + "甲".repeat(2200))
            appendLine("A. 甲 B. 乙")
            appendLine()
            appendLine("2. 长文第二题" + "乙".repeat(2200))
            appendLine("A. 丙 B. 丁")
            appendLine()
            appendLine("参考答案：")
            appendLine("1. A  2. B")
        }
        val client = OpenAiCompatibleAiClient(
            "https://api.deepseek.com",
            "sk-test-key",
            "deepseek-flash",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        val result = client.parseQuestionsDetailed(longText)
        assertEquals(2, result.questions.size)
        assertEquals("A", result.questions[0].answer)
        assertEquals("B", result.questions[1].answer)
        assertTrue(result.warnings.any { "文末答案列表自动回填 2 道题" in it })
    }

    @Test fun extractionPromptMentionsXPairMatchingSchema() {
        assertTrue(OpenAiCompatibleAiClient.SYSTEM_PROMPT.contains("X型配对题"))
        assertTrue(OpenAiCompatibleAiClient.SYSTEM_PROMPT.contains("SHARED_OPTIONS"))
        assertTrue(OpenAiCompatibleAiClient.SYSTEM_PROMPT.contains("MULTI"))
    }

    @Test fun emitsWarningWhenInputExceedsMaxCharsAndIsTruncated() = runBlocking {
        val q1 = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"截断后题目","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A"}]}"""
        val okPayload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", q1))),
        ).toString()
        val totalChunks = (OpenAiCompatibleAiClient.MAX_INPUT_CHARS + OpenAiCompatibleAiClient.MAX_CHUNK_CHARS - 1) /
            OpenAiCompatibleAiClient.MAX_CHUNK_CHARS
        repeat(totalChunks) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(okPayload))
        }
        val oversized = "甲".repeat(OpenAiCompatibleAiClient.MAX_INPUT_CHARS + 500)
        val client = OpenAiCompatibleAiClient(
            "https://api.deepseek.com",
            "sk-test-key",
            "deepseek-flash",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        val result = client.parseQuestionsDetailed(oversized)
        assertTrue(result.warnings.any { it.contains("超过 AI 单次处理上限") && it.contains("截断") })
    }

    @Test fun parseImagesWithMultimodalSendsImageUrlBlocks() = runBlocking {
        val json = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"图中题干","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A"}]}"""
        val payload = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", json))),
        ).toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody(payload))

        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        val result = client.parseImagesWithMultimodal(
            listOf(MultimodalImageInput(byteArrayOf(1, 2, 3), "image/jpeg", pageNumber = 1)),
        )
        assertEquals(1, result.questions.size)
        assertEquals("图中题干", result.questions.single().stem)
        assertEquals(mapOf(0 to 1), result.sourcePages)

        val requestBody = server.takeRequest().body.readUtf8()
        assertTrue(requestBody.contains("\"type\":\"image_url\""))
        assertTrue(requestBody.contains("data:image/jpeg;base64,"))
    }

    @Test fun unsupportedFileBlockDetectionMatchesHttp400And422Keywords() {
        assertTrue(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(400, """{"error":{"message":"Invalid content type: file"}}"""))
        assertTrue(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(422, """{"error":{"message":"application/pdf is not supported"}}"""))
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(401, """{"error":{"message":"file unauthorized"}}"""))
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(500, """{"error":{"message":"unsupported"}}"""))
    }

    @Test fun nativePdfBlockUsesOpenAiFileSchema() {
        val block = OpenAiCompatibleAiClient.buildNativePdfContentBlock("exam.pdf", byteArrayOf(0x25, 0x50, 0x44, 0x46))
        assertEquals("file", block.getString("type"))
        val fileObj = block.getJSONObject("file")
        assertEquals("exam.pdf", fileObj.getString("filename"))
        assertTrue(fileObj.getString("file_data").startsWith("data:application/pdf;base64,"))
    }

    @Test fun parseQuestionsIsolatesGroupKeysAcrossChunks() = runBlocking {
        val chunk1Json = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"子题1","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","groupKey":"g1","groupType":"SHARED_STEM","sharedStem":"共享病例材料"}]}"""
        val chunk2Json = """{"questions":[{"sourceNumber":"2","type":"SINGLE","stem":"子题2","options":[{"label":"A","text":"丙"},{"label":"B","text":"丁"}],"answer":"B","groupKey":"g1"}]}"""
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", chunk1Json)))).toString(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", chunk2Json)))).toString(),
            ),
        )
        val longText = "1. " + "甲".repeat(OpenAiCompatibleAiClient.MAX_CHUNK_CHARS) + "\n2. 乙题"
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        val result = client.parseQuestionsDetailed(longText)
        assertEquals(2, result.questions.size)
        assertEquals("b0_g1", result.questions[0].draftGroupKey)
        assertEquals("共享病例材料", result.questions[0].sharedStem)
        assertEquals(0, result.questions[0].groupOrder)
        assertNull(result.questions[1].draftGroupKey)
        assertNull(result.questions[1].sharedStem)
        assertEquals(0, result.questions[1].groupOrder)
    }
}
