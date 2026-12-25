package com.xjb.linti.data.aigeneration

import com.xjb.linti.data.explanation.*
import com.xjb.linti.domain.*
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

class AiQuestionClientTest {
    private val key = "fictional-secret-key"
    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiQuestionClient
    private lateinit var settings: FakeExplanationSettings
    private val content = """{"questions":[{"type":"SINGLE","stem":"虚构题干","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"虚构解析"}]}"""
    private fun response(value: String = content) = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", value).put("reasoning_content", "不得使用")))).toString()
    @Before fun setup() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        client = OpenAiQuestionClient(OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build()) }
            .readTimeout(200, TimeUnit.MILLISECONDS).callTimeout(1, TimeUnit.SECONDS).build())
        settings = FakeExplanationSettings(key, server.url("/v1").toString().trimEnd('/'))
    }
    @After fun close() = server.shutdown()

    @Test fun sendsOnlyTopicOrSelectedReferenceFields() = runBlocking {
        server.enqueue(MockResponse().setBody(response()))
        client.generate(AiQuestionSource.Topic("虚构植物"), QuestionType.SINGLE, 1, explanationConfig(settings))
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("Bearer $key", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals(setOf("model", "messages", "max_tokens", "response_format"), body.keySet())
        val system = body.getJSONArray("messages").getJSONObject(0)
        assertEquals("system", system.getString("role"))
        assertEquals(OpenAiQuestionClient.SYSTEM_PROMPT, system.getString("content"))
        assertTrue(system.getString("content").contains("单选和多选的正确答案应在各选项位置中随机均匀分布，不要集中在同一位置。"))
        val input = JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(setOf("type", "count", "topic"), input.keySet())
        assertEquals("虚构植物", input.getString("topic"))
        val question = Question(id = 12345, bankId = 6789, stem = "虚构参照题", options = listOf(QuestionOption("A", "甲")), answer = "A", explanation = "原解析", tags = "不得发送标签", rawSnippet = "不得发送原文", images = listOf(com.xjb.linti.domain.QuestionImage("b".repeat(64) + ".png", 10, 10)))
        server.enqueue(MockResponse().setBody(response()))
        client.generate(AiQuestionSource.References(listOf(question)), QuestionType.SINGLE, 1, explanationConfig(settings))
        val text = server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8()
        val refInput = JSONObject(JSONObject(text).getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(setOf("type", "count", "references"), refInput.keySet())
        assertEquals(setOf("stem", "options", "answer", "explanation"), refInput.getJSONArray("references").getJSONObject(0).keySet())
        assertFalse(text.contains(key)); assertFalse(text.contains("不得发送")); assertFalse(text.contains("12345")); assertFalse(text.contains("6789")); assertFalse(text.contains("b".repeat(64))); assertFalse(text.contains("images"))
    }

    @Test fun officialDeepSeekHasReasoningAndJsonFormatOnlyForOfficialAddress() = runBlocking {
        settings.baseUrl = "https://api.deepseek.com/v1"
        server.enqueue(MockResponse().setBody(response()))
        client.generate(AiQuestionSource.Topic("虚构主题"), QuestionType.SINGLE, 1, explanationConfig(settings))
        val official = JSONObject(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8())
        assertEquals("high", official.getString("reasoning_effort"))
        assertEquals("enabled", official.getJSONObject("thinking").getString("type"))
        assertTrue(official.has("max_tokens"))
        assertEquals("json_object", official.getJSONObject("response_format").getString("type"))
        settings.baseUrl = "https://api.deepseek.com.evil.test/v1"
        server.enqueue(MockResponse().setBody(response()))
        client.generate(AiQuestionSource.Topic("虚构主题"), QuestionType.SINGLE, 1, explanationConfig(settings))
        val other = JSONObject(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8())
        assertFalse(other.has("reasoning_effort"))
        assertFalse(other.has("thinking"))
        assertTrue(other.has("max_tokens"))
        assertEquals("json_object", other.getJSONObject("response_format").getString("type"))
    }

    @Test fun escapedKeyIsRemovedAfterJsonDecoding() = runBlocking {
        settings.key = "fictional\"secret\\key"
        val generated = JSONObject(content)
        generated.getJSONArray("questions").getJSONObject(0).put("stem", "虚构题 ${settings.key}")
        server.enqueue(MockResponse().setBody(response(generated.toString())))
        val result = client.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings))
        assertFalse(result.toString().contains(settings.key))
        assertEquals("虚构题 [已隐藏]", result.single().stem)
    }

    @Test fun failuresAndRedirectsDoNotLeakKeyOrRetry() = runBlocking {
        val logs = StringBuilder()
        val logger = Logger.getLogger("okhttp3.mockwebserver.MockWebServer")
        val handler = object : Handler() { override fun publish(record: LogRecord) { logs.append(record.message) }; override fun flush() = Unit; override fun close() = Unit }
        logger.addHandler(handler)
        try {
            for (status in listOf(401, 403, 500, 302)) {
                server.enqueue(MockResponse().setResponseCode(status).setHeader("Location", server.url("/other")).setBody(key))
                assertEquals(if (status == 401 || status == 403) AiExplanationError.UNAUTHORIZED else AiExplanationError.SERVER, failure { client.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings)) })
            }
            for (body in listOf("不是 JSON $key", "{}", response("不是 JSON"), response("{\"questions\":[]}"))) {
                server.enqueue(MockResponse().setBody(body))
                assertEquals(AiExplanationError.RESPONSE, failure { client.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings)) })
            }
            server.enqueue(MockResponse().setBody(response(content.replace("虚构题干", "虚构题干 $key"))))
            val redacted = client.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings))
            assertFalse(redacted.toString().contains(key))
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            assertEquals(AiExplanationError.TIMEOUT, failure { client.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings)) })
            assertEquals(10, server.requestCount)
            val failing = OpenAiQuestionClient(OkHttpClient.Builder().addInterceptor { throw IOException("模拟 $key") }.build())
            assertEquals(AiExplanationError.NETWORK, failure { failing.generate(AiQuestionSource.Topic("虚构"), QuestionType.SINGLE, 1, explanationConfig(settings)) })
            assertFalse(logs.toString().contains(key))
        } finally { logger.removeHandler(handler) }
    }
    private suspend fun failure(block: suspend () -> Any): AiExplanationError {
        val e = try { block(); throw AssertionError("expected failure") } catch (e: AiExplanationException) { e }
        assertFalse(e.toString().contains(key)); assertFalse(e.message.orEmpty().contains(key)); assertNull(e.cause)
        return e.reason
    }

    @Test fun mixedCountsSendsCountsPayloadParsesAllTypesAndFlagsMismatch() = runBlocking {
        val mixedJson = """
            ```json
            {
              "questions": [
                {"type":"SINGLE","stem":"单选题干","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"单选解析"},
                {"type":"JUDGE","stem":"判断题干","options":[],"answer":"true","explanation":"判断解析"},
                {"type":"FILL","stem":"HTTP 默认端口是____。","options":[],"answer":"80","acceptedAnswers":[["80","80端口"]],"explanation":"填空解析"},
                {"type":"ESSAY","stem":"简述三次握手。","options":[],"answer":"SYN、SYN-ACK、ACK","explanation":"问答解析"}
              ]
            }
            ```
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(mixedJson)))
        val counts = mapOf(
            QuestionType.SINGLE to 1,
            QuestionType.MULTI to 1,
            QuestionType.JUDGE to 1,
            QuestionType.FILL to 1,
            QuestionType.ESSAY to 1,
        )
        val result = client.generate(AiQuestionSource.Topic("计算机网络"), counts, explanationConfig(settings))
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        val body = JSONObject(request.body.readUtf8())
        val system = body.getJSONArray("messages").getJSONObject(0)
        assertEquals(OpenAiQuestionClient.MIXED_SYSTEM_PROMPT, system.getString("content"))
        val input = JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("计算机网络", input.getString("topic"))
        val sentCounts = input.getJSONObject("counts")
        assertEquals(1, sentCounts.getInt("SINGLE"))
        assertEquals(1, sentCounts.getInt("MULTI"))
        assertEquals(1, sentCounts.getInt("JUDGE"))
        assertEquals(1, sentCounts.getInt("FILL"))
        assertEquals(1, sentCounts.getInt("ESSAY"))
        // 返回 4 题 + 补 1 条缺失的 MULTI 占位草稿
        assertEquals(5, result.size)
        assertTrue(AiDraftValidator.validate(result[0]).isEmpty())
        assertTrue(AiDraftValidator.validate(result[1]).isEmpty())
        assertTrue(AiDraftValidator.validate(result[2]).isEmpty())
        assertEquals("80", result[2].answer)
        assertTrue(AiDraftValidator.validate(result[3]).isEmpty())
        assertEquals("MULTI", result[4].type)
        assertEquals("返回数量不足", result[4].generationProblem)
    }

    @Test fun mixedCountsTruncatesMoreQuestionsThanRequestedPreservingBilledItems() = runBlocking {
        val tooMany = """{"questions":[
            {"type":"SINGLE","stem":"一","options":[{"label":"A","text":"甲"}],"answer":"A","explanation":"解析"},
            {"type":"SINGLE","stem":"二","options":[{"label":"A","text":"甲"}],"answer":"A","explanation":"解析"},
            {"type":"SINGLE","stem":"三","options":[{"label":"A","text":"甲"}],"answer":"A","explanation":"解析"}]}"""
        server.enqueue(MockResponse().setBody(response(tooMany)))

        val result = client.generate(
            AiQuestionSource.Topic("虚构主题"),
            mapOf(QuestionType.SINGLE to 1, QuestionType.FILL to 1),
            explanationConfig(settings),
        )

        // Truncated rawItems to total requested (2), keeping 1 valid SINGLE, 1 mismatched SINGLE, and 1 missing FILL placeholder.
        assertEquals(3, result.size)
        assertEquals("一", result[0].stem)
        assertEquals("", result[0].generationProblem)
        assertEquals("二", result[1].stem)
        assertEquals("题型或数量不符合要求", result[1].generationProblem)
        assertEquals(QuestionType.FILL.name, result[2].type)
        assertEquals("返回数量不足", result[2].generationProblem)
    }

    @Test fun xPairGenerationSupportsFlatGroupedShapesPropagationRedactionAndLimits() = runBlocking {
        // 1. Flat schema with sharedOptions omitted on second sibling + secret redaction
        val flatJson = """
            {
              "questions": [
                {"type":"SINGLE","stem":"普通单选","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"单选解析"},
                {
                  "type":"MULTI",
                  "draftGroupKey":"xpair-1",
                  "groupType":"SHARED_OPTIONS",
                  "sharedStem":"共用题干 $key",
                  "sharedOptions":[
                    {"label":"A","text":"选项A $key"},
                    {"label":"B","text":"选项B"},
                    {"label":"C","text":"选项C"},
                    {"label":"D","text":"选项D"},
                    {"label":"E","text":"选项E"}
                  ],
                  "groupOrder":1,
                  "stem":"子题一",
                  "options":[],
                  "answer":"AC",
                  "explanation":"解析一"
                },
                {
                  "type":"MULTI",
                  "draftGroupKey":"xpair-1",
                  "groupType":"SHARED_OPTIONS",
                  "groupOrder":2,
                  "stem":"子题二",
                  "options":[],
                  "answer":"BDE",
                  "explanation":"解析二"
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(flatJson)))
        val flatResult = client.generate(
            AiQuestionSource.Topic("药理学"),
            mapOf(QuestionType.SINGLE to 1),
            xPairGroupCount = 1,
            config = explanationConfig(settings),
        )
        val reqBody = JSONObject(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8())
        assertEquals(
            OpenAiQuestionClient.MIXED_WITH_XPAIR_SYSTEM_PROMPT,
            reqBody.getJSONArray("messages").getJSONObject(0).getString("content"),
        )
        val sentInput = JSONObject(reqBody.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals(1, sentInput.getInt("xPairGroupCount"))
        assertEquals(3, flatResult.size)
        assertFalse(flatResult.toString().contains(key))
        assertTrue(flatResult[0].sharedOptions.isEmpty())
        assertEquals("xpair-1", flatResult[1].draftGroupKey)
        assertEquals("SHARED_OPTIONS", flatResult[1].groupType)
        assertEquals(5, flatResult[1].sharedOptions.size)
        assertEquals(5, flatResult[2].sharedOptions.size)
        assertEquals("共用题干 [已隐藏]", flatResult[2].sharedStem)
        assertTrue(flatResult.all { AiDraftValidator.validate(it).isEmpty() })

        // 2. Grouped schema under top-level "groups" array
        val groupedJson = """
            {
              "groups": [
                {
                  "draftGroupKey":"g-1",
                  "groupType":"SHARED_OPTIONS",
                  "sharedStem":"组提示",
                  "sharedOptions":[
                    {"label":"A","text":"甲"},{"label":"B","text":"乙"},{"label":"C","text":"丙"},{"label":"D","text":"丁"},{"label":"E","text":"戊"}
                  ],
                  "questions":[
                    {"type":"MULTI","stem":"子题1","answer":"AB","explanation":"解1"},
                    {"type":"MULTI","stem":"子题2","answer":"CD","explanation":"解2"}
                  ]
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(groupedJson)))
        val groupedResult = client.generate(
            AiQuestionSource.Topic("临床医学"),
            emptyMap(),
            xPairGroupCount = 1,
            config = explanationConfig(settings),
        )
        assertEquals(2, groupedResult.size)
        assertEquals(listOf(1, 2), groupedResult.map { it.groupOrder })
        assertTrue(groupedResult.all { AiDraftValidator.validate(it).isEmpty() })

        // 3. Shortage adds placeholder draft; excess flags second group
        val shortageJson = """{"questions":[{"type":"SINGLE","stem":"普通","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"解"}]}"""
        server.enqueue(MockResponse().setBody(response(shortageJson)))
        val shortageResult = client.generate(
            AiQuestionSource.Topic("主题"),
            mapOf(QuestionType.SINGLE to 1),
            xPairGroupCount = 1,
            config = explanationConfig(settings),
        )
        assertEquals(2, shortageResult.size)
        assertEquals("SHARED_OPTIONS", shortageResult[1].groupType)
        assertEquals("返回数量不足", shortageResult[1].generationProblem)

        val excessJson = """
            {
              "groups": [
                {
                  "draftGroupKey":"g-1",
                  "sharedOptions":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],
                  "questions":[{"type":"MULTI","stem":"子1","answer":"AB","explanation":"解"}]
                },
                {
                  "draftGroupKey":"g-2",
                  "sharedOptions":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],
                  "questions":[{"type":"MULTI","stem":"子2","answer":"AB","explanation":"解"}]
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(excessJson)))
        val excessResult = client.generate(
            AiQuestionSource.Topic("主题"),
            emptyMap(),
            xPairGroupCount = 1,
            config = explanationConfig(settings),
        )
        assertEquals(2, excessResult.size)
        assertEquals("", excessResult[0].generationProblem)
        assertEquals("X型配对组数超出要求", excessResult[1].generationProblem)

        // 4. Total estimate guard: normalCount + xPairGroupCount * 3 <= 25
        val tooBig = runCatching {
            client.generate(
                AiQuestionSource.Topic("超限"),
                mapOf(QuestionType.SINGLE to 10, QuestionType.MULTI to 10),
                xPairGroupCount = 2,
                config = explanationConfig(settings),
            )
        }.exceptionOrNull()
        assertTrue(tooBig is IllegalArgumentException)
    }

    @Test fun materialWithXPairSendsPromptAndPreservesSourceMetadata() = runBlocking {
        val materialText = "材料段落：甲乙丙丁戊为五种常见药物。"
        val json = """
            {
              "questions": [
                {
                  "type":"MULTI",
                  "draftGroupKey":"mx-1",
                  "groupType":"SHARED_OPTIONS",
                  "sharedOptions":[
                    {"label":"A","text":"甲"},{"label":"B","text":"乙"},{"label":"C","text":"丙"},{"label":"D","text":"丁"},{"label":"E","text":"戊"}
                  ],
                  "groupOrder":1,
                  "stem":"属于材料中的前两项？",
                  "options":[],
                  "answer":"AB",
                  "explanation":"甲乙在前。",
                  "sourceExcerpt":"甲乙丙丁戊"
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(json)))
        val result = client.generateMaterial(
            MaterialBatch(1, materialText, emptyMap()),
            xPairGroupCount = 1,
            config = explanationConfig(settings),
        )
        val reqBody = JSONObject(server.takeRequest(1, TimeUnit.SECONDS)!!.body.readUtf8())
        assertEquals(
            OpenAiQuestionClient.MATERIAL_WITH_XPAIR_PROMPT,
            reqBody.getJSONArray("messages").getJSONObject(0).getString("content"),
        )
        assertEquals(1, JSONObject(reqBody.getJSONArray("messages").getJSONObject(1).getString("content")).getInt("xPairGroupCount"))
        assertEquals(1, result.size)
        assertTrue(result[0].material)
        assertEquals(materialText, result[0].materialText)
        assertTrue(AiDraftValidator.validate(result[0]).isEmpty())
    }

    @Test fun finishReasonLengthIsInterceptedForSingleMixedAndMaterial() = runBlocking {
        val truncatedResponse = JSONObject()
            .put(
                "choices",
                org.json.JSONArray().put(
                    JSONObject()
                        .put("finish_reason", "length")
                        .put("message", JSONObject().put("content", """{"questions":[""")),
                ),
            ).toString()

        server.enqueue(MockResponse().setBody(truncatedResponse))
        val singleErr = try {
            client.generate(AiQuestionSource.Topic("主题"), QuestionType.SINGLE, 1, explanationConfig(settings))
            throw AssertionError("expected length truncation error")
        } catch (e: AiExplanationException) { e }
        assertEquals(AiExplanationError.RESPONSE, singleErr.reason)
        assertTrue(singleErr.message.orEmpty().contains("截断"))

        server.enqueue(MockResponse().setBody(truncatedResponse))
        val mixedErr = try {
            client.generate(
                AiQuestionSource.Topic("主题"),
                mapOf(QuestionType.SINGLE to 1, QuestionType.JUDGE to 1),
                explanationConfig(settings),
            )
            throw AssertionError("expected length truncation error")
        } catch (e: AiExplanationException) { e }
        assertEquals(AiExplanationError.RESPONSE, mixedErr.reason)
        assertTrue(mixedErr.message.orEmpty().contains("截断"))

        server.enqueue(MockResponse().setBody(truncatedResponse))
        val matErr = try {
            client.generateMaterial(
                MaterialBatch(1, "材料内容", mapOf(QuestionType.SINGLE to 1)),
                explanationConfig(settings),
            )
            throw AssertionError("expected length truncation error")
        } catch (e: AiExplanationException) { e }
        assertEquals(AiExplanationError.RESPONSE, matErr.reason)
        assertTrue(matErr.message.orEmpty().contains("截断"))
    }

    @Test fun retries429And503AndReports402BalanceError() = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val retryServer = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        try {
            val retryClient = OpenAiQuestionClient(
                httpClient = OkHttpClient.Builder()
                    .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                    .readTimeout(500, TimeUnit.MILLISECONDS)
                    .callTimeout(2, TimeUnit.SECONDS)
                    .build(),
                maxRetries = 2,
                retryDelayMs = 1L,
            )
            val cfg = AiExplanationConfig(retryServer.url("/v1").toString().trimEnd('/'), key, "m", "CUSTOM")

            retryServer.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"rate limit"}}"""))
            retryServer.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"unavailable"}}"""))
            retryServer.enqueue(MockResponse().setBody(response()))
            assertEquals(1, retryClient.generate(AiQuestionSource.Topic("主题"), QuestionType.SINGLE, 1, cfg).size)
            assertEquals(3, retryServer.requestCount)

            retryServer.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"insufficient balance $key"}}"""))
            val balanceErr = try {
                retryClient.generate(AiQuestionSource.Topic("主题"), QuestionType.SINGLE, 1, cfg)
                throw AssertionError("expected 402 error")
            } catch (e: AiExplanationException) { e }
            assertEquals(AiExplanationError.SERVER, balanceErr.reason)
            assertTrue(balanceErr.message.orEmpty().contains("余额不足"))
            assertFalse(balanceErr.message.orEmpty().contains(key))
            assertEquals(4, retryServer.requestCount)
        } finally {
            retryServer.shutdown()
        }
    }

    @Test fun mixedGenerationPreservesValidSubsetWhenDuplicateTypeOrBadItemPresent() = runBlocking {
        val partialJson = """
            {
              "questions": [
                {"type":"SINGLE","stem":"合法单选","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"解析"},
                {"type":"SINGLE","stem":"多余单选","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"B","explanation":"解析"},
                "not-an-object"
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(response(partialJson)))
        val result = client.generate(
            AiQuestionSource.Topic("混合主题"),
            mapOf(QuestionType.SINGLE to 1, QuestionType.JUDGE to 1, QuestionType.FILL to 1),
            explanationConfig(settings),
        )
        assertEquals(1, result.count { it.generationProblem.isBlank() && AiDraftValidator.validate(it).isEmpty() })
        assertTrue(result.any { it.stem == "合法单选" })
        assertTrue(result.any { it.generationProblem == "题型或数量不符合要求" })
        assertTrue(result.any { it.generationProblem == "题目格式异常" })
        assertEquals(2, result.count { it.generationProblem == "返回数量不足" })
    }
}
