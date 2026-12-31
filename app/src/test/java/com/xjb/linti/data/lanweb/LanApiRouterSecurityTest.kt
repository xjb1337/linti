package com.xjb.linti.data.lanweb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ExamDraftSnapshot
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LanApiRouterSecurityTest {
    private lateinit var context: Context
    private lateinit var db: LintiDatabase
    private lateinit var repo: LintiRepository
    private lateinit var authManager: LanAuthManager
    private lateinit var router: LanApiRouter
    private lateinit var tempImageDir: File
    private lateinit var session: LanClientSession

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db)
        tempImageDir = File(context.cacheDir, "lan-router-sec-test-${System.nanoTime()}").apply { mkdirs() }
        val prefs = QuizPreferences(context)
        authManager = LanAuthManager(nowProvider = { 1_000L })
        authManager.rotateCredentials(now = 1_000L)
        val verified = authManager.verifyPin(authManager.currentPin, "TestBrowser", 1_100L) as PinVerifyResult.Success
        session = verified.session

        router = LanApiRouter(
            repository = repo,
            authManager = authManager,
            imageStore = QuestionImageStore(tempImageDir),
            quizPreferences = prefs,
            assetProvider = { null },
            appVersion = "2.4.1",
            clock = { 2_000L },
        )

        db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "LAN题库", createdAt = 1L, updatedAt = 1L))
        db.questionDao().insert(
            QuestionEntity(
                id = 1L,
                bankId = 1L,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "LAN测试题",
                optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                answer = "A",
                explanation = "",
                sourceFileName = "t",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
    }

    @After
    fun tearDown() {
        router.closeAllSseStreams()
        db.close()
        tempImageDir.deleteRecursively()
    }

    private fun buildRequest(
        method: String,
        path: String,
        queryParams: Map<String, String> = emptyMap(),
        body: String = "",
        sessionScope: String? = session.sessionScope,
        includeAuthCookie: Boolean = true,
    ): HttpRequest {
        val headers = linkedMapOf(
            "host" to "127.0.0.1:8088",
            "origin" to "http://127.0.0.1:8088",
            "x-linti-client" to "1",
        )
        if (includeAuthCookie) {
            headers["cookie"] = "${LanAuthManager.COOKIE_NAME}=${session.token}"
        }
        if (sessionScope != null) {
            headers["x-linti-session-scope"] = sessionScope
        }
        return HttpRequest(
            method = method,
            path = path,
            rawPath = path,
            queryParams = queryParams,
            headers = headers,
            body = body.toByteArray(Charsets.UTF_8),
            remoteAddress = "127.0.0.1",
        )
    }

    private suspend fun createDraft(draftId: String, revision: Long) {
        val q = QuizQuestion(
            questionId = 1L,
            bankId = 1L,
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "LAN测试题",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            correctAnswer = "A",
            explanation = "",
        )
        repo.createExamDraft(
            ExamDraftSnapshot(
                draftId = draftId,
                bankId = 1L,
                bankName = "LAN题库",
                config = ExamConfig(singleCount = 1, passScore = 1.0),
                questions = listOf(q),
                answers = emptyMap(),
                committedIds = emptySet(),
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                currentIndex = 0,
                startedAt = 100L,
                revision = revision,
            ),
        )
    }

    @Test
    fun deleteExamDraftEnforcesBaseRevisionViaQueryAndBody() = runBlocking {
        createDraft("draft-1", revision = 2L)

        // 1. 缺失 baseRevision 返回 400
        val missing = router.handle(buildRequest("DELETE", "/api/exam/drafts/draft-1"))
        assertEquals(400, missing.status)
        assertEquals("INVALID_PARAM", JSONObject(missing.body.toString(Charsets.UTF_8)).getString("code"))
        assertNotNull(repo.getExamDraft(1L))

        // 2. query param 版本不匹配返回 409 REVISION_CONFLICT
        val staleQuery = router.handle(
            buildRequest("DELETE", "/api/exam/drafts/draft-1", queryParams = mapOf("baseRevision" to "1")),
        )
        assertEquals(409, staleQuery.status)
        val staleQueryJson = JSONObject(staleQuery.body.toString(Charsets.UTF_8))
        assertEquals("REVISION_CONFLICT", staleQueryJson.getString("code"))
        assertEquals("STALE_REVISION", staleQueryJson.getString("reason"))
        assertEquals(2L, staleQueryJson.getJSONObject("latestDraft").getLong("revision"))
        assertNotNull(repo.getExamDraft(1L))

        // 3. JSON body 版本不匹配返回 409 REVISION_CONFLICT
        val staleBody = router.handle(
            buildRequest("DELETE", "/api/exam/drafts/draft-1", body = """{"baseRevision":0}"""),
        )
        assertEquals(409, staleBody.status)
        assertEquals("REVISION_CONFLICT", JSONObject(staleBody.body.toString(Charsets.UTF_8)).getString("code"))

        // 4. query param 版本匹配成功删除
        val okQuery = router.handle(
            buildRequest("DELETE", "/api/exam/drafts/draft-1", queryParams = mapOf("baseRevision" to "2")),
        )
        assertEquals(200, okQuery.status)
        assertNull(repo.getExamDraft(1L))

        // 5. 兼容 JSON body 版本匹配成功删除
        createDraft("draft-2", revision = 3L)
        val okBody = router.handle(
            buildRequest("DELETE", "/api/exam/drafts/draft-2", body = """{"baseRevision":3}"""),
        )
        assertEquals(200, okBody.status)
        assertNull(repo.getExamDraft(1L))
    }

    @Test
    fun allProtectedWriteEndpointsRequireMatchingSessionScope() = runBlocking {
        db.wrongItemDao().upsert(WrongItemEntity(1L, 1L, 1, 100L, false, true))

        val writeCases = listOf(
            Triple("POST", "/api/questions/1/favorite", ""),
            Triple("PUT", "/api/questions/1/note", """{"content":"笔记"}"""),
            Triple("PUT", "/api/questions/1/mastered", """{"mastered":true}"""),
            Triple("POST", "/api/flashcards/1/review", """{"rating":"GOOD"}"""),
            Triple("POST", "/api/wrong/batch-resolve", JSONObject().put("questionIds", JSONArray().put(1)).toString()),
        )

        writeCases.forEach { (method, path, body) ->
            val missing = router.handle(buildRequest(method, path, body = body, sessionScope = null))
            assertEquals("$method $path missing scope", 401, missing.status)
            assertEquals("SESSION_CHANGED", JSONObject(missing.body.toString(Charsets.UTF_8)).getString("code"))

            val mismatched = router.handle(buildRequest(method, path, body = body, sessionScope = "stale-scope"))
            assertEquals("$method $path wrong scope", 401, mismatched.status)
            assertEquals("SESSION_CHANGED", JSONObject(mismatched.body.toString(Charsets.UTF_8)).getString("code"))
        }

        // 传入匹配的 X-Linti-Session-Scope 后写接口正常放行
        val favOk = router.handle(buildRequest("POST", "/api/questions/1/favorite"))
        assertEquals(200, favOk.status)

        // GET 接口无需强制携带 X-Linti-Session-Scope
        val getOk = router.handle(buildRequest("GET", "/api/banks", sessionScope = null))
        assertEquals(200, getOk.status)

        // 登出免 X-Linti-Session-Scope 守卫
        val logoutOk = router.handle(buildRequest("POST", "/api/auth/logout", sessionScope = null))
        assertEquals(200, logoutOk.status)
    }

    @Test
    fun revokingSseClosesUnderlyingSocketBeforeCancellingJob() = runBlocking {
        val sseResp = router.handle(buildRequest("GET", "/api/events", sessionScope = null))
        assertEquals(200, sseResp.status)
        val sseStream = sseResp.sseStream
        assertNotNull(sseStream)

        ServerSocket(0).use { server ->
            val client = Socket("127.0.0.1", server.localPort)
            val accepted = server.accept()
            try {
                val initWritten = CountDownLatch(1)
                val out = object : ByteArrayOutputStream() {
                    override fun flush() {
                        super.flush()
                        if (size() > 0) initWritten.countDown()
                    }
                }
                val streamJob = launch(Dispatchers.IO + SseSocketContextElement(accepted)) {
                    sseStream!!(out)
                }
                assertTrue("SSE init frame should flush", initWritten.await(3, TimeUnit.SECONDS))
                assertFalse(accepted.isClosed)

                // 通过登出触发 closeSseStreamsForSession，底层 Socket 应立即关闭且协程取消
                val logoutResp = router.handle(buildRequest("POST", "/api/auth/logout", sessionScope = null))
                assertEquals(200, logoutResp.status)
                assertTrue("Underlying SSE socket must be closed on revocation", accepted.isClosed)
                streamJob.join()
                assertTrue(streamJob.isCancelled || streamJob.isCompleted)
            } finally {
                runCatching { client.close() }
                runCatching { accepted.close() }
            }
        }
    }
}
