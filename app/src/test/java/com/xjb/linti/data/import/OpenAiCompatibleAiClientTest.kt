package com.xjb.linti.data.import

import com.xjb.linti.data.net.executeCancellable
import com.xjb.linti.data.net.readBodyTextBounded
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class OpenAiCompatibleAiClientTest {
    @get:Rule val temporary = TemporaryFolder()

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

    private fun question(stem: String, pageNumber: Int? = null): JSONObject = JSONObject()
        .put("sourceNumber", stem)
        .put("type", "SINGLE")
        .put("stem", stem)
        .put("options", JSONArray().put(JSONObject().put("label", "A").put("text", "甲")))
        .put("answer", "A")
        .apply { if (pageNumber != null) put("pageNumber", pageNumber) }

    private fun chatResponse(content: String, finishReason: String = "stop"): String = JSONObject()
        .put(
            "choices",
            JSONArray().put(
                JSONObject()
                    .put("finish_reason", finishReason)
                    .put("message", JSONObject().put("content", content)),
            ),
        )
        .toString()

    private fun pdf(pages: Int): File {
        val file = temporary.newFile("stability-$pages.pdf")
        PDDocument().use { document ->
            repeat(pages) { document.addPage(PDPage()) }
            document.save(file)
        }
        return file
    }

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

    @Test
    fun `batch renderer exception preserves earlier batches and reports failed pages`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"unsupported content type"}}"""),
        )
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("首批成功题", 1)).toString())))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
            pdfPageBatchRenderer = { _, pages ->
                if (pages.any { it >= 4 }) {
                    throw IllegalStateException("模拟第二批渲染失败")
                }
                pages.map { page -> MultimodalImageInput(byteArrayOf(1), pageNumber = page + 1) }
            },
        )

        val result = client.parsePdfWithMultimodal(pdf(5))

        assertEquals(2, server.requestCount)
        assertEquals(listOf("首批成功题"), result.questions.map { it.stem })
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.PAGE && it.pageNumber == 5 })
        assertTrue(result.warnings.any { "第 5 页" in it && "渲染" in it })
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

    @Test
    fun `multimodal PDF maps uploaded subset pages back to ordered original pages`() = runBlocking {
        val content = JSONArray()
            .put(question("第3页题", 1))
            .put(question("第7页题", 2))
            .put(question("第12页题", 3))
            .toString()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parsePdfWithMultimodal(
            pdfFile = pdf(12),
            scanPageIndices = listOf(11, 2, 6),
        )

        assertEquals(mapOf(0 to 3, 1 to 7, 2 to 12), result.sourcePages)
        assertEquals(listOf("第3页题", "第7页题", "第12页题"), result.questions.map { it.stem })
        val requestBody = server.takeRequest().body.readUtf8()
        assertTrue(requestBody.contains("上传文件第 1 页"))
    }

    @Test
    fun `multimodal PDF leaves invalid or missing page hints unmapped when multiple pages exist`() = runBlocking {
        val content = JSONArray()
            .put(question("末页题", 3))
            .put(question("首页题", 1))
            .put(question("越界题", 99))
            .put(question("缺页码题"))
            .toString()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parsePdfWithMultimodal(pdf(3))

        assertEquals(mapOf(0 to 3, 1 to 1), result.sourcePages)
        assertEquals(4, result.questions.size)
        assertTrue(result.warnings.any { it.contains("未定位原页") })

        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("单页题")).toString())))
        val single = client.parsePdfWithMultimodal(pdf(1))
        assertEquals(mapOf(0 to 1), single.sourcePages)
    }

    @Test
    fun `multimodal images keep trustworthy original page hints only`() = runBlocking {
        val content = JSONArray()
            .put(question("第七页甲", 7))
            .put(question("第七页乙", 7))
            .put(question("越界", 99))
            .put(question("缺页码"))
            .toString()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        val images = listOf(3, 7, 12, 15).map { page ->
            MultimodalImageInput(byteArrayOf(1, 2, 3), "image/jpeg", pageNumber = page)
        }

        val result = client.parseImagesWithMultimodal(images)

        assertEquals(mapOf(0 to 7, 1 to 7), result.sourcePages)
        assertTrue(result.warnings.any { it.contains("未定位原页") || it.contains("未定位原图") })
    }

    @Test
    fun `multimodal response keeps valid items and reports original array positions`() = runBlocking {
        val content = JSONArray()
            .put(question("第一项", 1))
            .put(JSONObject.NULL)
            .put(JSONObject().put("sourceNumber", "3").put("pageNumber", 2))
            .put(question("第四项", 4))
            .toString()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseImagesWithMultimodal(
            listOf(1, 2, 3, 4).map { MultimodalImageInput(byteArrayOf(1), pageNumber = it) },
        )

        assertEquals(listOf("第一项", "第四项"), result.questions.map { it.stem })
        assertEquals(mapOf(0 to 1, 1 to 4), result.sourcePages)
        assertEquals(2, result.failedCount)
        val failedItems = result.failures.filter { it.kind == AiParseFailureKind.ITEM }
        assertEquals(listOf(2, 3), failedItems.map { it.itemNumber })
        assertEquals(2, failedItems.last().pageNumber)
        assertTrue(result.warnings.any { it.contains("2 项") && it.contains("2、3") })
    }

    @Test
    fun `empty and fully invalid question arrays are reported instead of silently accepted`() = runBlocking {
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        server.enqueue(MockResponse().setBody(chatResponse("[]")))
        val empty = client.parseImagesWithMultimodal(listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1)))
        assertTrue(empty.questions.isEmpty())
        assertTrue(empty.warnings.any { it.contains("空") })

        server.enqueue(MockResponse().setBody(chatResponse("""[null,{"stem":""}]""")))
        val invalid = client.parseImagesWithMultimodal(
            listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1)),
        )
        assertTrue(invalid.questions.isEmpty())
        assertEquals(2, invalid.failedCount)
        assertTrue(invalid.warnings.any { it.contains("2 项") })
    }

    @Test
    fun `permanent batch failure stops later requests and preserves earlier questions`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("第一批", 1)).toString())))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"multimodal image_url is not supported"}}"""),
        )
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0,
        )
        val images = (1..9).map { MultimodalImageInput(byteArrayOf(1), pageNumber = it) }

        val result = client.parseImagesWithMultimodal(images)

        assertEquals(listOf("第一批"), result.questions.map { it.stem })
        assertEquals(2, server.requestCount)
        assertTrue(result.warnings.any { it.contains("第 9 页") && it.contains("未处理") })
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.BATCH && it.batchNumber == 2 })
    }

    @Test
    fun `transient batch failure retries then continues and warns billing may be uncertain`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("第一批", 1)).toString())))
        server.enqueue(
            MockResponse()
                .setBody("x".repeat(1024))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        server.enqueue(
            MockResponse()
                .setBody("x".repeat(1024))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("第三批", 9)).toString())))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0,
        )
        val images = (1..9).map { MultimodalImageInput(byteArrayOf(1), pageNumber = it) }

        val result = client.parseImagesWithMultimodal(images)

        assertEquals(
            "requests=${server.requestCount}, warnings=${result.warnings}",
            listOf("第一批", "第三批"),
            result.questions.map { it.stem },
        )
        assertEquals(4, server.requestCount)
        assertTrue(result.warnings.any { it.contains("重复计费") })
    }

    @Test
    fun `missing rendered page is reported without dropping other pages from the same batch`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("第一页", 1)).toString())))
        server.enqueue(MockResponse().setBody(chatResponse(JSONArray().put(question("第三页", 3)).toString())))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseImageBatchesLazily(
            totalBatches = 2,
            totalImageCount = 3,
            batchProvider = { batch ->
                if (batch == 0) {
                    listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1))
                } else {
                    listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 3))
                }
            },
            expectedPageNumbersProvider = { batch -> if (batch == 0) listOf(1, 2) else listOf(3) },
            onProgress = {},
        )

        assertEquals(listOf("第一页", "第三页"), result.questions.map { it.stem })
        assertEquals(mapOf(0 to 1, 1 to 3), result.sourcePages)
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.PAGE && it.pageNumber == 2 })
        assertTrue(result.warnings.any { it.contains("第 2 页") && it.contains("未能渲染或编码") })
    }

    @Test
    fun `all pages failing to render preserves a concrete first error`() = runBlocking {
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val error = runCatching {
            client.parseImageBatchesLazily(
                totalBatches = 1,
                totalImageCount = 2,
                batchProvider = { emptyList() },
                expectedPageNumbersProvider = { listOf(1, 2) },
                onProgress = {},
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error?.message.orEmpty().contains("第 1、2 页"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `truncated batch reports recovered count and keeps complete questions`() = runBlocking {
        val content = JSONArray()
            .put(question("完整单页题", 1))
            .toString()
            .dropLast(1) + """,{"sourceNumber":"截断题","stem":"未完成"""
        server.enqueue(MockResponse().setBody(chatResponse(content, finishReason = "length")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseImagesWithMultimodal(
            listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1)),
        )

        assertEquals(listOf("完整单页题"), result.questions.map { it.stem })
        assertTrue(result.truncated)
        assertTrue(result.warnings.any { it.contains("已恢复 1 题") && it.contains("可能缺失") })
    }

    @Test
    fun `cancellation during a batch propagates without returning partial success`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )
        var returned: AiParseResult? = null
        val job = launch(Dispatchers.Default) {
            returned = client.parseImagesWithMultimodal(
                listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1)),
            )
        }
        withContext(Dispatchers.IO) {
            server.takeRequest(5, TimeUnit.SECONDS) ?: error("请求未到达测试服务")
        }

        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertNull(returned)
    }

    @Test
    fun `text extraction keeps prior batches and stops after a permanent failure`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse("第一批材料文字")))
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setBody(chatResponse("不应发送的第三批")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.extractTextFromBatchesLazily(
            totalBatches = 3,
            batchProvider = { batch ->
                listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = batch + 1))
            },
            expectedPageNumbersProvider = { batch -> listOf(batch + 1) },
            onProgress = {},
        )

        assertEquals("第一批材料文字", result.text)
        assertEquals(2, server.requestCount)
        assertTrue(result.warnings.any { "后续" in it && "第 3 页未处理" in it })
    }

    @Test
    fun `text extraction reports a missing rendered page but requests the other page`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse("第一页材料文字")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.extractTextFromBatchesLazily(
            totalBatches = 1,
            batchProvider = {
                listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1))
            },
            expectedPageNumbersProvider = { listOf(1, 2) },
            onProgress = {},
        )

        assertEquals("第一页材料文字", result.text)
        assertEquals(1, server.requestCount)
        assertTrue(result.warnings.any { "第 2 页" in it && "未能渲染" in it })
    }

    @Test
    fun `json null fields are treated as missing instead of literal null text`() = runBlocking {
        val content = """[{"sourceNumber":null,"type":"SINGLE","stem":"空字段题","options":[{"label":"A","text":null},{"label":"B","text":"乙"}],"answer":null,"explanation":null,"reviewReasons":[null,"需要核对"]}]"""
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseQuestionsDetailed("1. 空字段题 A. 甲 B. 乙")

        val draft = result.questions.single()
        assertEquals("空字段题", draft.stem)
        assertEquals("", draft.sourceNumber)
        assertEquals("", draft.answer)
        assertEquals("", draft.explanation)
        assertEquals(listOf("B"), draft.options.map { it.label })
        assertEquals("乙", draft.options.single().text)
        assertTrue(draft.reviewReasons.any { "选项缺少有效标签或内容" in it })
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.ITEM && "选项" in it.reason })
        assertEquals(1, result.failedCount)
    }

    @Test
    fun `malformed question array without length truncation reports failure and warning`() = runBlocking {
        val content = """[{"sourceNumber":"1","type":"SINGLE","stem":"好题一","options":[{"label":"A","text":"甲"}],"answer":"A"}, {"broken": }, {"sourceNumber":"2","type":"SINGLE","stem":"好题二","options":[{"label":"A","text":"甲"}],"answer":"A"}]"""
        server.enqueue(MockResponse().setBody(chatResponse(content, finishReason = "stop")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseQuestionsDetailed("1. 好题一 2. 好题二")

        assertEquals(listOf("好题一", "好题二"), result.questions.map { it.stem })
        assertFalse(result.truncated)
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.BATCH })
        assertTrue(result.warnings.any { "格式异常" in it && "其余题目可能缺失" in it })
    }

    @Test
    fun `root question object is recovered without misreading its nested options array`() = runBlocking {
        val content = """
            {
              "sourceNumber": "1",
              "type": "SINGLE",
              "stem": "根对象虚构题干",
              "options": [{"label": "A", "text": "甲"}, {"label": "B", "text": "乙"}],
              "answer": "A"
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseQuestionsDetailed("1. 根对象虚构题干")

        assertEquals(listOf("根对象虚构题干"), result.questions.map { it.stem })
        assertEquals(listOf("A", "B"), result.questions.single().options.map { it.label })
        assertTrue(result.warnings.any { "格式异常" in it && "尽量恢复 1 题" in it })
    }

    @Test
    fun `cancelling after response headers aborts a stalled body promptly`() = runBlocking {
        val listener = ServerSocket(0)
        val releaseServer = CountDownLatch(1)
        val serverThread = Thread {
            try {
                listener.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val reader = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val output = socket.getOutputStream()
                    output.write(
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Length: 65536\r\n" +
                                "Content-Type: text/plain\r\n\r\n"
                            ).toByteArray(Charsets.US_ASCII),
                    )
                    output.write('A'.code)
                    output.flush()
                    releaseServer.await(10, TimeUnit.SECONDS)
                }
            } catch (_: Exception) {
                // The client closes the socket when the request is cancelled.
            }
        }.apply {
            isDaemon = true
            start()
        }
        val rawClient = OkHttpClient.Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url("http://127.0.0.1:${listener.localPort}/slow-body").build()
        val bodyStarted = CountDownLatch(1)
        val bodyFinished = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val job = launch(Dispatchers.IO) {
            try {
                rawClient.executeCancellable(request) { response ->
                    bodyStarted.countDown()
                    try {
                        response.readBodyTextBounded()
                    } finally {
                        bodyFinished.countDown()
                    }
                }
            } catch (_: CancellationException) {
                cancelled.set(true)
            }
        }

        try {
            assertTrue(bodyStarted.await(5, TimeUnit.SECONDS))
            val startedAt = System.nanoTime()
            job.cancel()
            withTimeout(1_500) { job.join() }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

            assertTrue("Expected cancellation to win over the stalled body", cancelled.get())
            assertTrue("Expected fast body cancellation, took ${elapsedMs}ms", elapsedMs < 1_500)
            assertTrue("Expected the underlying body read to be interrupted", bodyFinished.await(1, TimeUnit.SECONDS))
        } finally {
            releaseServer.countDown()
            listener.close()
            rawClient.dispatcher.executorService.shutdown()
            rawClient.connectionPool.evictAll()
            serverThread.join(1_000)
        }
    }

    @Test
    fun `executeCancellable propagates non exception failures`() = runBlocking {
        server.enqueue(MockResponse().setBody("ok"))
        val request = Request.Builder().url(server.url("/error")).build()
        val failure = AssertionError("虚构解析错误")

        val caught = runCatching {
            testHttpClient().executeCancellable(request) { throw failure }
        }.exceptionOrNull()

        assertTrue(
            "非 Exception 的失败也必须传回调用方，实际为 ${caught?.javaClass?.name}: $caught",
            caught is AssertionError && caught.message == failure.message,
        )
    }

    @Test
    fun `http 400 stops later text batches instead of treating them as transient`() = runBlocking {
        val ok = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"第一批成功题","options":[{"label":"A","text":"甲"}],"answer":"A"}]}"""
        server.enqueue(MockResponse().setBody(chatResponse(ok)))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"bad request"}}"""))
        server.enqueue(MockResponse().setBody(chatResponse(ok)))
        val block = "1. 第一题" + "甲".repeat(2000) + "\n\n2. 第二题" + "乙".repeat(2000) + "\n\n3. 第三题" + "丙".repeat(2000)
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseQuestionsDetailed(block)

        assertEquals(1, result.questions.size)
        assertEquals(2, server.requestCount)
        assertTrue(result.warnings.any { "第 2/3 批整理失败" in it && "后续 1 批未处理" in it })
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.BATCH && it.batchNumber == 2 })
    }

    @Test
    fun `generic http 400 does not trigger pdf image fallback`() = runBlocking {
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(400, """{"error":{"message":"invalid request: content is empty"}}"""))
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(422, """{"error":{"message":"file too large"}}"""))
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(400, """{"error":{"message":"invalid pdf"}}"""))
        assertFalse(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(422, """{"error":{"message":"pdf too large"}}"""))
        assertTrue(OpenAiCompatibleAiClient.isUnsupportedFileBlockError(400, """{"error":{"message":"unsupported content type"}}"""))

        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"invalid request: content is empty"}}"""))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val error = runCatching { client.parsePdfWithMultimodal(pdf(2)) }.exceptionOrNull()

        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("HTTP 400"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `empty material text batch is recorded as failure`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse("第一批材料文字")))
        server.enqueue(MockResponse().setBody(chatResponse("   ")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.extractTextFromBatchesLazily(
            totalBatches = 2,
            batchProvider = { batch -> listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = batch + 1)) },
            expectedPageNumbersProvider = { batch -> listOf(batch + 1) },
            onProgress = {},
        )

        assertEquals("第一批材料文字", result.text)
        assertEquals(1, result.failures.size)
        assertTrue(result.warnings.any { "空内容" in it })
    }

    @Test
    fun `all empty material text batches surface an error`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse("")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val error = runCatching {
            client.extractTextFromBatchesLazily(
                totalBatches = 1,
                batchProvider = { listOf(MultimodalImageInput(byteArrayOf(1), pageNumber = 1)) },
                expectedPageNumbersProvider = { listOf(1) },
                onProgress = {},
            )
        }.exceptionOrNull()

        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("空内容"))
    }

    @Test
    fun `native pdf blank material text reports failure`() = runBlocking {
        server.enqueue(MockResponse().setBody(chatResponse("   ")))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.extractTextFromPdfWithMultimodal(pdf(1))

        assertEquals("", result.text)
        assertEquals(1, result.failures.size)
        assertTrue(result.warnings.any { "未返回识别文字" in it })
    }

    @Test
    fun `null response content is treated as an empty material extraction failure`() = runBlocking {
        val body = JSONObject().put(
            "choices",
            JSONArray().put(
                JSONObject()
                    .put("finish_reason", JSONObject.NULL)
                    .put("message", JSONObject().put("content", JSONObject.NULL)),
            ),
        ).toString()
        server.enqueue(MockResponse().setBody(body))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.extractTextFromPdfWithMultimodal(pdf(1))

        assertEquals("", result.text)
        assertEquals(1, result.failures.size)
        assertTrue(result.warnings.any { "未返回识别文字" in it })
    }

    @Test
    fun `invalid options remain visible without dropping the question`() = runBlocking {
        val content = JSONArray().put(
            JSONObject()
                .put("sourceNumber", "1")
                .put("type", "SINGLE")
                .put("stem", "含非法选项的题")
                .put(
                    "options",
                    JSONArray()
                        .put(JSONObject().put("label", "A").put("text", "甲"))
                        .put(JSONObject.NULL)
                        .put(JSONObject().put("label", "B").put("text", "乙")),
                )
                .put("answer", "A"),
        ).toString()
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 0,
        )

        val result = client.parseQuestionsDetailed("1. 含非法选项的题")

        assertEquals(1, result.questions.size)
        assertEquals(listOf("A", "B"), result.questions.single().options.map { it.label })
        assertTrue(result.failures.any { it.kind == AiParseFailureKind.ITEM && "选项" in it.reason })
        assertTrue(result.questions.single().reviewReasons.any { "选项" in it })
    }

    @Test
    fun `native PDF retry followed by an invalid response preserves billing risk`() = runBlocking {
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(), "test-key", httpClient = testHttpClient(),
            maxRetriesPerChunk = 1, retryDelayMs = 0L,
        )
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":null}}]}"""))
        val questionError = runCatching { client.parsePdfWithMultimodal(pdf(1)) }.exceptionOrNull()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("broken"))
        val textError = runCatching { client.extractTextFromPdfWithMultimodal(pdf(2)) }.exceptionOrNull()
        assertEquals(4, server.requestCount)
        assertTrue(questionError?.message.orEmpty().contains("重复计费"))
        assertTrue(textError?.message.orEmpty().contains("重复计费"))
    }

    @Test
    fun `non array options are reported without calling a retained question skipped`() = runBlocking {
        val content = """[{"stem":"题","options":{},"groupKey":"g","sharedOptions":"错"}]"""
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(server.url("/v1").toString(), "test-key", httpClient = testHttpClient())
        val result = client.parseQuestionsDetailed("1. 题")
        assertEquals(1, result.questions.size)
        assertEquals(1, result.failedCount)
        assertTrue(result.questions.single().reviewReasons.any { "共享选项" in it })
        assertTrue(result.questions.single().reviewReasons.any { "选项" in it && "共享" !in it })
        assertTrue(result.warnings.any { "保留" in it })
        assertFalse(result.warnings.any { "已跳过" in it })
    }

    @Test
    fun `boolean judge answers and numeric source numbers survive parsing`() {
        val client = OpenAiCompatibleAiClient(server.url("/v1").toString(), "test-key", httpClient = testHttpClient())
        val draft = client.parseQuestionArray("""[{"stem":"判断题","sourceNumber":12,"type":"JUDGE","answer":false}]""").single()
        assertEquals("false", draft.answer)
        assertEquals("12", draft.sourceNumber)
    }

    @Test
    fun `exhausted retry still exposes duplicate billing risk`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
        )

        val error = runCatching {
            client.parseQuestionsDetailed("1. 重试最终失败题")
        }.exceptionOrNull()

        assertEquals(2, server.requestCount)
        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("重复计费"))
    }

    @Test
    fun `pdf image fallback keeps billing risk from the retried native attempt`() = runBlocking {
        val content = JSONArray().put(question("回退成功题", 1)).toString()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"unsupported content type"}}"""),
        )
        server.enqueue(MockResponse().setBody(chatResponse(content)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
            pdfPageBatchRenderer = { _, pages ->
                pages.map { page -> MultimodalImageInput(byteArrayOf(1), pageNumber = page + 1) }
            },
        )

        val result = client.parsePdfWithMultimodal(pdf(1))

        assertEquals(1, result.questions.size)
        assertEquals(3, server.requestCount)
        assertTrue(result.warnings.any { "重复计费" in it })
    }

    @Test
    fun `failed pdf image fallback still exposes retried native billing risk`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"unsupported content type"}}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"image decode failed"}}"""),
        )
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
            pdfPageBatchRenderer = { _, pages ->
                pages.map { page -> MultimodalImageInput(byteArrayOf(1), pageNumber = page + 1) }
            },
        )

        val error = runCatching {
            client.parsePdfWithMultimodal(pdf(1))
        }.exceptionOrNull()

        assertEquals(3, server.requestCount)
        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("重复计费"))
    }

    @Test
    fun `failed scanned pdf material fallback still exposes retried native billing risk`() = runBlocking {
        val fallbackCalls = AtomicInteger()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"unsupported content type"}}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"image decode failed"}}"""),
        )
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
            pdfPageBatchRenderer = { _, pages ->
                fallbackCalls.incrementAndGet()
                pages.map { page -> MultimodalImageInput(byteArrayOf(1), pageNumber = page + 1) }
            },
        )

        val error = runCatching {
            client.extractTextFromPdfWithMultimodal(pdf(1), scanPageIndices = listOf(0))
        }.exceptionOrNull()

        assertEquals(
            "fallbackCalls=${fallbackCalls.get()} requests=${server.requestCount} error=${error?.message}",
            1,
            fallbackCalls.get(),
        )
        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains("重复计费"))
    }

    @Test
    fun `retry success still warns about possible duplicate billing`() = runBlocking {
        val ok = """{"questions":[{"sourceNumber":"1","type":"SINGLE","stem":"重试成功题","options":[{"label":"A","text":"甲"}],"answer":"A"}]}"""
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setBody(chatResponse(ok)))
        val client = OpenAiCompatibleAiClient(
            server.url("/v1").toString(),
            "sk-test-key",
            "gpt-4o-mini",
            testHttpClient(),
            maxRetriesPerChunk = 1,
            retryDelayMs = 0L,
        )

        val result = client.parseQuestionsDetailed("1. 重试成功题")

        assertEquals(1, result.questions.size)
        assertEquals(2, server.requestCount)
        assertTrue(result.warnings.any { "重复计费" in it })
    }
}
