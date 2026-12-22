package com.xjb.linti.data.lanweb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import java.io.File
import java.net.Proxy
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
class LanExamApiIntegrationTest {
    private lateinit var db: LintiDatabase
    private lateinit var repository: LintiRepository
    private lateinit var imageDir: File
    private lateinit var imageStore: QuestionImageStore
    private lateinit var quizPreferences: QuizPreferences
    private lateinit var authManager: LanAuthManager
    private lateinit var server: LanHttpServer
    private lateinit var client: OkHttpClient
    private lateinit var baseUrl: String

    private val nowMs = AtomicLong(1_735_000_000_000L)
    private val sampleImageName = "b".repeat(64) + ".jpg"
    private val sampleImageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)

    private var bankId: Long = 0L
    private var singleQId: Long = 0L
    private var singleMasteredQId: Long = 0L
    private var multiQId: Long = 0L
    private var xPairQ1Id: Long = 0L
    private var xPairQ2Id: Long = 0L
    private var judgeQId: Long = 0L
    private var fillQId: Long = 0L
    private var essayQId: Long = 0L

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        imageDir = Files.createTempDirectory("linti-lan-exam-images").toFile()
        imageStore = QuestionImageStore(imageDir)
        File(imageDir, sampleImageName).writeBytes(sampleImageBytes)

        quizPreferences = QuizPreferences(context)
        quizPreferences.setSkipMasteredInPractice(false)

        repository = LintiRepository(
            database = db,
            imageStore = imageStore,
            masteryThreshold = { quizPreferences.masteryThreshold.value },
        )

        seedDatabase()

        authManager = LanAuthManager(
            nowProvider = { nowMs.get() },
            random = SecureRandom(),
        )
        val router = LanApiRouter(
            repository = repository,
            authManager = authManager,
            imageStore = imageStore,
            quizPreferences = quizPreferences,
            assetProvider = { null },
            appVersion = "1.5.0",
            clock = { nowMs.get() },
        )
        server = LanHttpServer(handler = router, clock = { nowMs.get() })
        val port = server.start(preferredPort = 0)
        baseUrl = "http://127.0.0.1:$port"
        client = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.stop()
        db.close()
        imageDir.deleteRecursively()
    }

    private suspend fun seedDatabase() {
        val t = nowMs.get()
        bankId = db.questionBankDao().insert(
            QuestionBankEntity(name = "临床医学模考题库", createdAt = t, updatedAt = t),
        )
        val chapterId = db.chapterDao().insert(
            ChapterEntity(bankId = bankId, name = "第一章 总论", sortOrder = 0, createdAt = t, updatedAt = t),
        )
        val xPairGroupId = db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = bankId,
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                sharedStem = "共用备选答案",
                sharedOptionsJson = """[{"label":"A","text":"青霉素"},{"label":"B","text":"红霉素"},{"label":"C","text":"头孢曲松"},{"label":"D","text":"阿奇霉素"}]""",
                createdAt = t,
            ),
        )

        singleQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "正常成人安静状态下的心率范围是？",
                options = listOf(
                    QuestionOption("A", "40-60次/分"),
                    QuestionOption("B", "60-100次/分"),
                    QuestionOption("C", "100-120次/分"),
                    QuestionOption("D", "120-140次/分"),
                ),
                answer = "B",
                explanation = "正常成人窦性心律为 60-100 次/分。",
                images = listOf(QuestionImage(sampleImageName, 400, 300)),
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        singleMasteredQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "1b",
                type = QuestionType.SINGLE,
                stem = "已斩单选题示例？",
                options = listOf(
                    QuestionOption("A", "选项一"),
                    QuestionOption("B", "选项二"),
                ),
                answer = "A",
                explanation = "解析",
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        repository.markQuestionMastered(singleMasteredQId, t)

        multiQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "2",
                type = QuestionType.MULTI,
                stem = "以下属于一线抗结核药物的有？",
                options = listOf(
                    QuestionOption("A", "异烟肼"),
                    QuestionOption("B", "利福平"),
                    QuestionOption("C", "吡嗪酰胺"),
                    QuestionOption("D", "阿莫西林"),
                ),
                answer = "ABC",
                explanation = "一线抗结核药物包括异烟肼、利福平、吡嗪酰胺、乙胺丁醇。",
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        xPairQ1Id = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "3",
                type = QuestionType.MULTI,
                stem = "大环内酯类抗生素包括？",
                options = emptyList(),
                answer = "BD",
                explanation = "红霉素和阿奇霉素属于大环内酯类。",
                groupId = xPairGroupId,
                groupOrder = 1,
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        xPairQ2Id = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "4",
                type = QuestionType.MULTI,
                stem = "β-内酰胺类抗生素包括？",
                options = emptyList(),
                answer = "AC",
                explanation = "青霉素和头孢曲松属于β-内酰胺类。",
                groupId = xPairGroupId,
                groupOrder = 2,
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        judgeQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "5",
                type = QuestionType.JUDGE,
                stem = "动脉血氧分压正常值约为 80-100 mmHg。",
                answer = "正确",
                explanation = "PaO2 正常范围 80-100 mmHg。",
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        fillQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "6",
                type = QuestionType.FILL,
                stem = "人体最大的消化腺是____。",
                answer = "肝脏",
                acceptedAnswers = listOf(listOf("肝脏", "肝")),
                explanation = "肝脏是人体最大的腺体。",
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        essayQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "7",
                type = QuestionType.ESSAY,
                stem = "简述休克的分类。",
                answer = "低血容量性、心源性、分布性、梗阻性休克。",
                explanation = "按血流动力学特征分为四类。",
                sourceFileName = "exam.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )

        // Seed one wrong & answered question so wrongCount/unansweredCount are non-trivial.
        repository.commitPracticeAnswer(
            PracticeCommit(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE,
                questionId = singleQId,
                questionBankId = bankId,
                answer = "A",
                isCorrect = false,
                currentIndex = 0,
                answeredAt = t - 10_000L,
                roundStartedAt = t - 20_000L,
            ),
        )
        repository.toggleFavorite(multiQId, t)
    }

    @Test
    fun pendingAnswersCannotCrossPairings() {
        val path = "/api/auth/status"
        assertFalse(getJson(path, null).second.has("sessionScope"))
        val cookie = pairCookie()
        val scope = getJson(path, cookie).second.getString("sessionScope")
        assertTrue(scope.isNotBlank() && !cookie.contains(scope))
        assertEquals(scope, getJson(path, cookie).second.getString("sessionScope"))
        val submit = "/api/practice/submit"
        val body = JSONObject().put("sessionScope", scope)
            .put("questionId", singleQId).put("answer", "A").put("submissionId", "offline-retry")
        assertEquals(200, sendJson("POST", submit, body, cookie).first)
        assertEquals(200, sendJson("POST", submit, body, cookie).first)
        val other = pairCookie()
        assertFalse(scope == getJson(path, other).second.getString("sessionScope"))
        val staleSave = Request.Builder()
            .url("$baseUrl/api/exam/drafts/old-draft-id")
            .header("Cookie", other)
            .header("Origin", baseUrl)
            .header(LanAuthManager.CLIENT_HEADER_NAME, LanAuthManager.CLIENT_HEADER_VALUE)
            .header("X-Linti-Session-Scope", scope)
            .put("{}".toRequestBody(JSON_TYPE))
            .build()
        client.newCall(staleSave).execute().use { assertEquals(401, it.code) }
        assertEquals(401, sendJson("POST", submit, body, other).first)
        assertEquals(401, sendJson("POST", submit, body, cookie).first)
    }

    private fun pairCookie(): String {
        authManager.rotateCredentials(nowMs.get())
        val req = Request.Builder()
            .url("$baseUrl/api/auth/pair")
            .header("Origin", baseUrl)
            .header(LanAuthManager.CLIENT_HEADER_NAME, LanAuthManager.CLIENT_HEADER_VALUE)
            .post(JSONObject().put("pin", authManager.currentPin).toString().toRequestBody(JSON_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
            return resp.header("Set-Cookie")!!.substringBefore(';')
        }
    }

    private fun getJson(path: String, cookie: String?): Pair<Int, JSONObject> {
        val builder = Request.Builder().url("$baseUrl$path").get()
        if (cookie != null) builder.header("Cookie", cookie)
        client.newCall(builder.build()).execute().use { resp ->
            return resp.code to JSONObject(resp.body!!.string())
        }
    }

    private fun sendJson(
        method: String,
        path: String,
        body: JSONObject?,
        cookie: String?,
        origin: String? = baseUrl,
    ): Pair<Int, JSONObject> {
        val reqBody = (body?.toString() ?: "").toRequestBody(JSON_TYPE)
        val builder = Request.Builder().url("$baseUrl$path").method(method, reqBody)
        if (cookie != null) builder.header("Cookie", cookie)
        if (origin != null) builder.header("Origin", origin)
        builder.header(LanAuthManager.CLIENT_HEADER_NAME, LanAuthManager.CLIENT_HEADER_VALUE)
        client.newCall(builder.build()).execute().use { resp ->
            return resp.code to JSONObject(resp.body!!.string())
        }
    }

    private fun fullConfig(
        shuffleOptions: Boolean = false,
        multiSelectRule: String = "LESS_PARTIAL",
        durationMinutes: Int = 30,
        passScore: Double = 10.0,
        showAnswerAfterAnswer: Boolean = false,
    ): JSONObject = JSONObject()
        .put("singleCount", 1)
        .put("multiCount", 1)
        .put("xPairCount", 2)
        .put("judgeCount", 1)
        .put("fillCount", 1)
        .put("essayCount", 1)
        .put("singlePoints", 2.0)
        .put("multiPoints", 3.0)
        .put("xPairPoints", 2.5)
        .put("judgePoints", 1.0)
        .put("fillPoints", 2.0)
        .put("essayPoints", 5.0)
        .put("durationMinutes", durationMinutes)
        .put("passScore", passScore)
        .put("shuffleOptions", shuffleOptions)
        .put("wrongFirst", true)
        .put("unansweredFirst", true)
        .put("multiSelectRule", multiSelectRule)
        .put("showAnswerAfterAnswer", showAnswerAfterAnswer)

    @Test
    fun authAndSameOriginAreEnforcedOnExamEndpoints() {
        val cookie = pairCookie()

        val (unauthStatus, unauthBody) = getJson("/api/exam/setup?bankId=$bankId", cookie = null)
        assertEquals(401, unauthStatus)
        assertEquals("UNAUTHORIZED", unauthBody.getString("code"))

        val (unauthHistoryStatus, _) = getJson("/api/exam/history", cookie = null)
        assertEquals(401, unauthHistoryStatus)

        val (crossStatus, crossBody) = sendJson(
            method = "POST",
            path = "/api/exam/start",
            body = JSONObject().put("bankId", bankId).put("config", fullConfig()),
            cookie = cookie,
            origin = "http://evil.example",
        )
        assertEquals(403, crossStatus)
        assertEquals("FORBIDDEN_ORIGIN", crossBody.getString("code"))

        val (crossDelStatus, _) = sendJson(
            method = "DELETE",
            path = "/api/exam/history",
            body = null,
            cookie = cookie,
            origin = "http://evil.example",
        )
        assertEquals(403, crossDelStatus)
    }

    @Test
    fun setupCountsIncludeXPairAndRespectSkipMastered() {
        val cookie = pairCookie()

        val (status1, setup1) = getJson("/api/exam/setup?bankId=$bankId", cookie)
        assertEquals(200, status1)
        val avail1 = setup1.getJSONObject("available")
        assertEquals(2, avail1.getInt("SINGLE"))
        assertEquals(1, avail1.getInt("MULTI"))
        assertEquals(2, avail1.getInt("X_PAIR"))
        assertEquals(1, avail1.getInt("JUDGE"))
        assertEquals(1, avail1.getInt("FILL"))
        assertEquals(1, avail1.getInt("ESSAY"))
        assertEquals(8, setup1.getInt("totalEligible"))
        assertEquals(1, setup1.getInt("wrongCount"))
        assertEquals(7, setup1.getInt("unansweredCount"))
        assertEquals(1, setup1.getInt("masteredCount"))
        assertFalse(setup1.getBoolean("skipMastered"))
        assertTrue(setup1.isNull("activeDraft"))

        quizPreferences.setSkipMasteredInPractice(true)
        val (status2, setup2) = getJson("/api/exam/setup?bankId=$bankId", cookie)
        assertEquals(200, status2)
        assertEquals(1, setup2.getJSONObject("available").getInt("SINGLE"))
        assertEquals(7, setup2.getInt("totalEligible"))
        assertTrue(setup2.getBoolean("skipMastered"))
    }

    @Test
    fun startResumeCodecPreservesXPairConfigAndOptimisticConcurrency() {
        val cookie1 = pairCookie()

        val (startStatus, startBody) = sendJson(
            "POST",
            "/api/exam/start",
            JSONObject().put("bankId", bankId).put("config", fullConfig(shuffleOptions = true)),
            cookie1,
        )
        assertEquals(200, startStatus)
        val draft = startBody.getJSONObject("draft")
        val draftId = draft.getString("draftId")
        assertEquals(0L, draft.getLong("revision"))
        assertEquals(7, draft.getJSONArray("questions").length())

        // Verify ExamDraftCodec decoded xPairCount and xPairPoints faithfully.
        val draftConfig = draft.getJSONObject("config")
        assertEquals(2, draftConfig.getInt("xPairCount"))
        assertEquals(2.5, draftConfig.getDouble("xPairPoints"), 0.001)

        // Starting a second exam while draft exists returns 409 ACTIVE_DRAFT_EXISTS.
        val (dupStatus, dupBody) = sendJson(
            "POST",
            "/api/exam/start",
            JSONObject().put("bankId", bankId).put("config", fullConfig()),
            cookie1,
        )
        assertEquals(409, dupStatus)
        assertEquals("ACTIVE_DRAFT_EXISTS", dupBody.getString("code"))
        assertEquals(draftId, dupBody.getJSONObject("activeDraft").getString("draftId"))

        // Fresh login session (no in-memory sessionLabelMaps) resumes full shuffled draft from DB.
        val cookie2 = pairCookie()
        val (resumeStatus, resumeBody) = getJson("/api/exam/draft?bankId=$bankId", cookie2)
        assertEquals(200, resumeStatus)
        val resumed = resumeBody.getJSONObject("draft")
        assertEquals(draftId, resumed.getString("draftId"))
        assertEquals(2, resumed.getJSONObject("config").getInt("xPairCount"))
        assertEquals(2.5, resumed.getJSONObject("config").getDouble("xPairPoints"), 0.001)
        assertEquals(7, resumed.getJSONArray("questions").length())

        val (listStatus, listBody) = getJson("/api/exam/drafts", cookie2)
        assertEquals(200, listStatus)
        assertEquals(1, listBody.getJSONArray("drafts").length())

        // Verify X_PAIR questions carry group sharedOptions & siblingIndices.
        val resumedQuestions = resumed.getJSONArray("questions")
        var xPairSeen = 0
        for (i in 0 until resumedQuestions.length()) {
            val q = resumedQuestions.getJSONObject(i)
            if (q.getString("displayType") == "X_PAIR") {
                xPairSeen++
                assertEquals(2.5, q.getDouble("points"), 0.001)
                val group = q.getJSONObject("group")
                assertEquals("SHARED_OPTIONS", group.getString("groupType"))
                assertEquals(4, group.getJSONArray("sharedOptions").length())
                assertEquals(2, group.getJSONArray("siblingIndices").length())
            }
        }
        assertEquals(2, xPairSeen)

        // Save progress rev 0 -> 1.
        val (save1Status, save1Body) = sendJson(
            "PUT",
            "/api/exam/drafts/$draftId",
            JSONObject()
                .put("bankId", bankId)
                .put("baseRevision", 0)
                .put("revision", 1)
                .put("answers", JSONObject().put(singleQId.toString(), "B"))
                .put("committedIds", JSONArray().put(singleQId))
                .put("flaggedIds", JSONArray().put(multiQId))
                .put("bookmarkedIds", JSONArray().put(multiQId))
                .put("currentIndex", 1),
            cookie2,
        )
        assertEquals(200, save1Status)
        assertEquals(1L, save1Body.getLong("revision"))

        // Concurrent/stale save with baseRevision=0 even if revision=5 MUST return 409 and NOT overwrite!
        val (conflictStatus, conflictBody) = sendJson(
            "PUT",
            "/api/exam/drafts/$draftId",
            JSONObject()
                .put("bankId", bankId)
                .put("baseRevision", 0)
                .put("revision", 5)
                .put("answers", JSONObject().put(singleQId.toString(), "A"))
                .put("currentIndex", 3),
            cookie2,
        )
        assertEquals(409, conflictStatus)
        assertEquals("REVISION_CONFLICT", conflictBody.getString("code"))
        assertEquals("STALE_REVISION", conflictBody.getString("reason"))
        val latest = conflictBody.getJSONObject("latestDraft")
        assertEquals(1L, latest.getLong("revision"))
        assertEquals("B", latest.getJSONObject("answers").getString(singleQId.toString()))
        assertEquals(1, latest.getInt("currentIndex"))

        // Mismatched draftId returns 409 DRAFT_MISMATCH with latestDraft.
        val (mismatchStatus, mismatchBody) = sendJson(
            "PUT",
            "/api/exam/drafts/old-draft-id",
            JSONObject()
                .put("bankId", bankId)
                .put("baseRevision", 1)
                .put("answers", JSONObject()),
            cookie2,
        )
        assertEquals(409, mismatchStatus)
        assertEquals("REVISION_CONFLICT", mismatchBody.getString("code"))
        assertEquals("DRAFT_MISMATCH", mismatchBody.getString("reason"))
        assertEquals(draftId, mismatchBody.getJSONObject("latestDraft").getString("draftId"))

        // Discard draft succeeds; second discard returns 404; subsequent save returns 409 DRAFT_NOT_FOUND with null latestDraft.
        val (delStatus, delBody) = sendJson("DELETE", "/api/exam/drafts/$draftId", null, cookie2)
        assertEquals(200, delStatus)
        assertTrue(delBody.getBoolean("deleted"))

        val (del2Status, _) = sendJson("DELETE", "/api/exam/drafts/$draftId", null, cookie2)
        assertEquals(404, del2Status)

        val (ghostStatus, ghostBody) = sendJson(
            "PUT",
            "/api/exam/drafts/$draftId",
            JSONObject().put("bankId", bankId).put("baseRevision", 1).put("answers", JSONObject()),
            cookie2,
        )
        assertEquals(409, ghostStatus)
        assertEquals("REVISION_CONFLICT", ghostBody.getString("code"))
        assertEquals("DRAFT_NOT_FOUND", ghostBody.getString("reason"))
        assertTrue(ghostBody.isNull("latestDraft"))
    }

    @Test
    fun submitGradesPartialMultiEssayHistoryAndPaperReview() = runBlocking {
        val cookie = pairCookie()

        val (startStatus, startBody) = sendJson(
            "POST",
            "/api/exam/start",
            JSONObject().put("bankId", bankId).put(
                "config",
                fullConfig(shuffleOptions = false, multiSelectRule = "LESS_PARTIAL", durationMinutes = 30, passScore = 10.0),
            ),
            cookie,
        )
        assertEquals(200, startStatus)
        val draft = startBody.getJSONObject("draft")
        val draftId = draft.getString("draftId")

        // Answers:
        // singleQId (2.0): B -> CORRECT (2.0)
        // multiQId (3.0): AB out of ABC -> WRONG outcome, LESS_PARTIAL = 2.0
        // xPairQ1Id (2.5): BD -> CORRECT (2.5)
        // xPairQ2Id (2.5): A out of AC -> WRONG outcome, LESS_PARTIAL = 1.25
        // judgeQId (1.0): true -> CORRECT (1.0)
        // fillQId (2.0): 肝 -> CORRECT (2.0)
        // essayQId (5.0): pending unassessed -> UNANSWERED (0.0) + warning
        val answers = JSONObject()
            .put(singleQId.toString(), "B")
            .put(multiQId.toString(), "AB")
            .put(xPairQ1Id.toString(), "BD")
            .put(xPairQ2Id.toString(), "A")
            .put(judgeQId.toString(), "true")
            .put(fillQId.toString(), "肝")
            .put(essayQId.toString(), EssayAnswer.pending("分为四类"))

        val flagged = JSONArray().put(multiQId).put(essayQId)

        // Advance time by 5 minutes.
        nowMs.addAndGet(5 * 60_000L)

        // Stale baseRevision on submit must fail 409 without deleting draft.
        val (staleSubmitStatus, staleSubmitBody) = sendJson(
            "POST",
            "/api/exam/drafts/$draftId/submit",
            JSONObject().put("bankId", bankId).put("baseRevision", 99).put("answers", answers),
            cookie,
        )
        assertEquals(409, staleSubmitStatus)
        assertEquals("REVISION_CONFLICT", staleSubmitBody.getString("code"))
        assertTrue(repository.hasExamDraft(bankId))

        // Valid submit.
        val (submitStatus, submitBody) = sendJson(
            "POST",
            "/api/exam/drafts/$draftId/submit",
            JSONObject()
                .put("bankId", bankId)
                .put("baseRevision", 0)
                .put("answers", answers)
                .put("flaggedIds", flagged),
            cookie,
        )
        assertEquals(200, submitStatus)
        val sessionId = submitBody.getLong("sessionId")
        assertTrue(sessionId > 0L)
        assertFalse(repository.hasExamDraft(bankId))

        assertEquals(10.75, submitBody.getDouble("totalScore"), 0.001)
        assertEquals(18.0, submitBody.getDouble("totalPoints"), 0.001)
        assertEquals(10.0, submitBody.getDouble("passScore"), 0.001)
        assertTrue(submitBody.getBoolean("passed"))
        assertEquals(4, submitBody.getInt("correctCount"))
        assertEquals(2, submitBody.getInt("wrongCount"))
        assertEquals(1, submitBody.getInt("unansweredCount"))
        assertEquals(300L, submitBody.getLong("durationSeconds"))
        assertFalse(submitBody.getBoolean("autoSubmitted"))
        assertTrue(submitBody.getBoolean("hasPaper"))
        assertEquals(1, submitBody.getJSONArray("warnings").length())

        val breakdown = submitBody.getJSONArray("sectionBreakdown")
        assertEquals(6, breakdown.length())
        val xPairSection = (0 until breakdown.length())
            .map { breakdown.getJSONObject(it) }
            .first { it.getString("displayType") == "X_PAIR" }
        assertEquals(2, xPairSection.getInt("total"))
        assertEquals(3.75, xPairSection.getDouble("score"), 0.001)
        assertEquals(5.0, xPairSection.getDouble("maxScore"), 0.001)

        // Re-submitting same draft returns 409 DRAFT_NOT_FOUND.
        val (resubmitStatus, _) = sendJson(
            "POST",
            "/api/exam/drafts/$draftId/submit",
            JSONObject().put("bankId", bankId),
            cookie,
        )
        assertEquals(409, resubmitStatus)

        // History list.
        val (histStatus, histBody) = getJson("/api/exam/history", cookie)
        assertEquals(200, histStatus)
        assertEquals(1, histBody.getJSONArray("entries").length())
        assertEquals(1, histBody.getJSONArray("accuracyPoints").length())
        assertEquals(sessionId, histBody.getJSONArray("entries").getJSONObject(0).getLong("sessionId"))

        // History detail.
        val (detStatus, detBody) = getJson("/api/exam/history/$sessionId", cookie)
        assertEquals(200, detStatus)
        assertEquals(10.75, detBody.getDouble("score"), 0.001)
        assertEquals(18.0, detBody.getDouble("maxScore"), 0.001)
        assertTrue(detBody.getBoolean("hasPaper"))
        assertEquals(6, detBody.getJSONArray("sectionBreakdown").length())

        // Paper review.
        val (paperStatus, paperBody) = getJson("/api/exam/history/$sessionId/paper", cookie)
        assertEquals(200, paperStatus)
        assertEquals(sessionId, paperBody.getLong("sessionId"))
        assertEquals(2, paperBody.getJSONArray("flaggedIds").length())
        val paperQuestions = paperBody.getJSONArray("questions")
        assertEquals(7, paperQuestions.length())
        val reviewMulti = (0 until paperQuestions.length())
            .map { paperQuestions.getJSONObject(it) }
            .first { it.getLong("questionId") == multiQId }
        assertTrue(reviewMulti.getBoolean("flagged"))
        assertEquals("WRONG", reviewMulti.getString("outcome"))
        assertEquals(2.0, reviewMulti.getDouble("score"), 0.001)
        assertEquals(3.0, reviewMulti.getDouble("maxScore"), 0.001)
        val reviewSingle = (0 until paperQuestions.length())
            .map { paperQuestions.getJSONObject(it) }
            .first { it.getLong("questionId") == singleQId }
        assertEquals(1, reviewSingle.getJSONArray("images").length())

        // Delete single history item.
        val (delHistStatus, delHistBody) = sendJson("DELETE", "/api/exam/history/$sessionId", null, cookie)
        assertEquals(200, delHistStatus)
        assertTrue(delHistBody.getBoolean("deleted"))

        val (histAfterDelStatus, histAfterDelBody) = getJson("/api/exam/history", cookie)
        assertEquals(200, histAfterDelStatus)
        assertEquals(0, histAfterDelBody.getJSONArray("entries").length())

        val (missingPaperStatus, _) = getJson("/api/exam/history/$sessionId/paper", cookie)
        assertEquals(404, missingPaperStatus)

        // Clear all history succeeds cleanly even when empty.
        val (clearStatus, clearBody) = sendJson("DELETE", "/api/exam/history", null, cookie)
        assertEquals(200, clearStatus)
        assertTrue(clearBody.getBoolean("ok"))
    }

    @Test
    fun submitAutoSubmitsOnExpiryAndAssessedEssayCountsCorrectAndShuffledLabelMap() = runBlocking {
        val cookie = pairCookie()

        val (startStatus, startBody) = sendJson(
            "POST",
            "/api/exam/start",
            JSONObject().put("bankId", bankId).put(
                "config",
                fullConfig(shuffleOptions = true, multiSelectRule = "LESS_NO_SCORE", durationMinutes = 10, passScore = 5.0),
            ),
            cookie,
        )
        assertEquals(200, startStatus)
        val draft = startBody.getJSONObject("draft")
        val draftId = draft.getString("draftId")
        val questions = draft.getJSONArray("questions")
        val shuffledSingle = (0 until questions.length())
            .map { questions.getJSONObject(it) }
            .first { it.getLong("id") == singleQId }
        val displayedCorrectSingleLabel = shuffledSingle.getString("answer")

        // Submit shuffled correct single answer + partial multi (should be 0 under LESS_NO_SCORE) + assessed correct essay.
        val answers = JSONObject()
            .put(singleQId.toString(), displayedCorrectSingleLabel)
            .put(multiQId.toString(), "A")
            .put(essayQId.toString(), EssayAnswer.encode("低血容量、心源性、分布性、梗阻性", true))

        // Expire timer by advancing 15 minutes past a 10-minute exam.
        nowMs.addAndGet(15 * 60_000L)

        val (submitStatus, submitBody) = sendJson(
            "POST",
            "/api/exam/drafts/$draftId/submit",
            JSONObject().put("bankId", bankId).put("baseRevision", 0).put("answers", answers),
            cookie,
        )
        assertEquals(200, submitStatus)
        assertTrue(submitBody.getBoolean("autoSubmitted"))
        assertEquals(600L, submitBody.getLong("durationSeconds"))
        assertEquals(7.0, submitBody.getDouble("totalScore"), 0.001)
        assertTrue(submitBody.getBoolean("passed"))
        assertEquals(2, submitBody.getInt("correctCount"))

        // Verify original label was stored in question_attempts for shuffled single question.
        val attempt = db.questionAttemptDao().getAll()
            .first { it.questionId == singleQId && it.mode == "EXAM" }
        assertTrue(attempt.isCorrect)
        assertEquals("B", attempt.answer)

        // Verify ExamPaperSnapshot preserves exam-time shuffled correctAnswer.
        val sessionId = submitBody.getLong("sessionId")
        val (paperStatus, paperBody) = getJson("/api/exam/history/$sessionId/paper", cookie)
        assertEquals(200, paperStatus)
        val paperSingle = (0 until paperBody.getJSONArray("questions").length())
            .map { paperBody.getJSONArray("questions").getJSONObject(it) }
            .first { it.getLong("questionId") == singleQId }
        assertEquals(displayedCorrectSingleLabel, paperSingle.getString("correctAnswer"))
        assertEquals(displayedCorrectSingleLabel, paperSingle.getString("userAnswer"))
        assertNotNull(paperSingle.getString("explanation"))
    }

    @Test
    fun saveAndSubmitRequireBaseRevision() {
        val cookie = pairCookie()
        val (startStatus, startBody) = sendJson(
            method = "POST",
            path = "/api/exam/start",
            body = JSONObject().put("bankId", bankId).put("config", fullConfig()),
            cookie = cookie,
        )
        assertEquals(200, startStatus)
        val draftId = startBody.getJSONObject("draft").getString("draftId")

        val (saveStatus, saveBody) = sendJson(
            method = "PUT",
            path = "/api/exam/drafts/$draftId",
            body = JSONObject().put("bankId", bankId).put("revision", 5),
            cookie = cookie,
        )
        assertEquals(400, saveStatus)
        assertEquals("INVALID_PARAM", saveBody.getString("code"))

        val (submitStatus, submitBody) = sendJson(
            method = "POST",
            path = "/api/exam/drafts/$draftId/submit",
            body = JSONObject().put("bankId", bankId).put("answers", JSONObject()),
            cookie = cookie,
        )
        assertEquals(400, submitStatus)
        assertEquals("INVALID_PARAM", submitBody.getString("code"))

        val (delStatus, _) = sendJson("DELETE", "/api/exam/drafts/$draftId", null, cookie)
        assertEquals(200, delStatus)
    }

    @Test
    fun unusedQuestionRefSanity() {
        assertNull(runBlocking { repository.getExamDraft(bankId) })
        assertTrue(xPairQ1Id > 0 && xPairQ2Id > 0)
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
