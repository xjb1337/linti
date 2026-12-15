package com.xjb.linti.data.explanation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class AiFollowUpClientRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var settings: FakeExplanationSettings
    private lateinit var client: OpenAiExplanationClient
    private lateinit var db: LintiDatabase
    private lateinit var repository: AiExplanationRepository
    private val key = "secret-followup-key"
    private val question = Question(
        id = 77,
        bankId = 1,
        type = QuestionType.SINGLE,
        stem = "虚构题干：哪一项正确？",
        options = listOf(QuestionOption("A", "选项甲"), QuestionOption("B", "选项乙")),
        answer = "A",
        explanation = "原题解析",
        tags = "隐私标签",
        rawSnippet = "隐私原文",
        images = listOf(QuestionImage("b".repeat(64) + ".png", 10, 10)),
    )

    @Before
    fun setup() = runBlocking {
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        settings = FakeExplanationSettings(key, server.url("/v1").toString().trimEnd('/'))
        client = OpenAiExplanationClient(
            OkHttpClient.Builder()
                .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .readTimeout(300, TimeUnit.MILLISECONDS)
                .callTimeout(2, TimeUnit.SECONDS)
                .build(),
        )
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LintiDatabase::class.java,
        ).allowMainThreadQueries().build()
        db.questionBankDao().insert(QuestionBankEntity(1, "测试题库", 1, 1))
        db.questionDao().insert(
            QuestionEntity(
                id = 77,
                bankId = 1,
                sourceNumber = "1",
                type = "SINGLE",
                stem = question.stem,
                optionsJson = """[{"label":"A","text":"选项甲"},{"label":"B","text":"选项乙"}]""",
                answer = "A",
                explanation = "原题解析",
                sourceFileName = "测试",
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        repository = AiExplanationRepository(db, settings, client)
    }

    @After
    fun close() {
        db.close()
        server.shutdown()
    }

    @Test
    fun followUpBuildsMultiTurnMessagesAndStripsSensitiveFields() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"reasoning_content":"不展示思考","content":"因为甲成立，且隐藏 $key"}}]}""",
            ),
        )
        val history = listOf(
            AiFollowUpTurn(AiFollowUpRole.USER, "为什么不选 B？"),
            AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "B 属于常见干扰项。"),
        )
        val result = repository.askFollowUp(
            question = question,
            baseExplanation = "基础 AI 解析内容",
            history = history,
            userQuestion = "给我一个助记口诀",
        )
        assertTrue(result.isSuccess)
        assertEquals("因为甲成立，且隐藏 [已隐藏]", result.getOrThrow())

        val recorded = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer $key", recorded.getHeader("Authorization"))
        val rawBody = recorded.body.readUtf8()
        assertFalse(rawBody.contains(key))
        assertFalse(rawBody.contains("隐私标签"))
        assertFalse(rawBody.contains("隐私原文"))
        assertFalse(rawBody.contains("b".repeat(64)))

        val messages = JSONObject(rawBody).getJSONArray("messages")
        assertEquals(5, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("user", messages.getJSONObject(1).getString("role"))
        assertTrue(messages.getJSONObject(1).getString("content").contains("基础 AI 解析内容"))
        assertEquals("user", messages.getJSONObject(2).getString("role"))
        assertEquals("为什么不选 B？", messages.getJSONObject(2).getString("content"))
        assertEquals("assistant", messages.getJSONObject(3).getString("role"))
        assertEquals("B 属于常见干扰项。", messages.getJSONObject(3).getString("content"))
        assertEquals("user", messages.getJSONObject(4).getString("role"))
        assertEquals("给我一个助记口诀", messages.getJSONObject(4).getString("content"))
    }

    @Test
    fun repositoryByQuestionIdHandlesMissingQuestionConfigAndErrors() = runBlocking {
        // 不存在的题目
        val missing = repository.askFollowUp(999L, null, emptyList(), "追问")
        assertTrue(missing.isFailure)
        assertEquals(AiExplanationError.QUESTION_MISSING, (missing.exceptionOrNull() as AiExplanationException).reason)

        // 空白问题不发请求
        val blank = repository.askFollowUp(77L, null, emptyList(), "   ")
        assertTrue(blank.isFailure)
        assertEquals(AiExplanationError.RESPONSE, (blank.exceptionOrNull() as AiExplanationException).reason)
        assertEquals(0, server.requestCount)

        // 未配置 API Key
        settings.key = ""
        val noKey = repository.askFollowUp(77L, null, emptyList(), "追问")
        assertTrue(noKey.isFailure)
        assertEquals(AiExplanationError.NOT_CONFIGURED, (noKey.exceptionOrNull() as AiExplanationException).reason)
        settings.key = key

        // 401 认证失败
        server.enqueue(MockResponse().setResponseCode(401))
        val unauth = repository.askFollowUp(77L, null, emptyList(), "追问")
        assertEquals(AiExplanationError.UNAUTHORIZED, (unauth.exceptionOrNull() as AiExplanationException).reason)

        // 超时
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val timeout = repository.askFollowUp(77L, null, emptyList(), "追问")
        assertEquals(AiExplanationError.TIMEOUT, (timeout.exceptionOrNull() as AiExplanationException).reason)
    }
}
