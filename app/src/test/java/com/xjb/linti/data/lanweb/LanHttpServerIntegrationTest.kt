package com.xjb.linti.data.lanweb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.db.toEntity
import com.xjb.linti.data.explanation.AiExplanationClient
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.AiFollowUpTurn
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.data.prefs.SettingsStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.AiFollowUpPreset
import java.io.File
import java.net.Proxy
import java.net.Socket
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LanHttpServerIntegrationTest {
    private lateinit var db: LintiDatabase
    private lateinit var repository: LintiRepository
    private lateinit var imageDir: File
    private lateinit var imageStore: QuestionImageStore
    private lateinit var quizPreferences: QuizPreferences
    private lateinit var authManager: LanAuthManager
    private lateinit var fakeSettingsStore: FakeSettingsStore
    private lateinit var fakeAiClient: FakeAiExplanationClient
    private lateinit var aiExplanationRepository: AiExplanationRepository
    private lateinit var server: LanHttpServer
    private lateinit var client: OkHttpClient
    private lateinit var baseUrl: String

    private val nowMs = AtomicLong(1_735_000_000_000L)
    private val sessionChanges = AtomicInteger(0)

    private var bankId: Long = 0L
    private var chapterId: Long = 0L
    private var groupId: Long = 0L
    private var singleQId: Long = 0L
    private var multiQId: Long = 0L
    private var judgeQId: Long = 0L
    private var fillQId: Long = 0L
    private var essayQId: Long = 0L
    private var uncategorizedQId: Long = 0L

    private val sampleImageName = "a".repeat(64) + ".jpg"
    private val sampleImageBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        imageDir = Files.createTempDirectory("linti-lan-api-images").toFile()
        imageStore = QuestionImageStore(imageDir)
        File(imageDir, sampleImageName).writeBytes(sampleImageBytes)

        quizPreferences = QuizPreferences(context)
        quizPreferences.setAutoNextOnCorrect(true)
        quizPreferences.setAutoNextDelayMs(1200L)
        quizPreferences.setEyeCarePaperMode(true)
        quizPreferences.setMasteryThreshold(2)
        quizPreferences.setSkipMasteredInPractice(true)
        quizPreferences.setShufflePracticeOptions(false)

        repository = LintiRepository(
            database = db,
            imageStore = imageStore,
            masteryThreshold = { quizPreferences.masteryThreshold.value },
        )

        seedDatabase()
        quizPreferences.setActiveBankId(bankId)

        authManager = LanAuthManager(
            nowProvider = { nowMs.get() },
            random = SecureRandom(),
        )
        fakeSettingsStore = FakeSettingsStore()
        fakeAiClient = FakeAiExplanationClient()
        aiExplanationRepository = AiExplanationRepository(
            database = db,
            settings = fakeSettingsStore,
            client = fakeAiClient,
            now = { nowMs.get() },
        )
        val router = LanApiRouter(
            repository = repository,
            authManager = authManager,
            imageStore = imageStore,
            quizPreferences = quizPreferences,
            assetProvider = { relative ->
                when (relative) {
                    "index.html" -> "<!doctype html><html><body>Linti Web</body></html>".toByteArray(Charsets.UTF_8)
                    "app.js" -> "export const ok = true;".toByteArray(Charsets.UTF_8)
                    "large.js" -> ("export const data = \"" + "linti-gzip-test-".repeat(80) + "\";").toByteArray(Charsets.UTF_8)
                    else -> null
                }
            },
            appVersion = "1.4.0",
            clock = { nowMs.get() },
            onSessionChanged = { sessionChanges.incrementAndGet() },
            aiExplanationRepository = aiExplanationRepository,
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
            QuestionBankEntity(name = "测试综合题库", createdAt = t, updatedAt = t),
        )
        chapterId = db.chapterDao().insert(
            ChapterEntity(bankId = bankId, name = "第一章 基础概念", sortOrder = 0, createdAt = t, updatedAt = t),
        )
        groupId = db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = bankId,
                groupType = QuestionGroupType.SHARED_STEM.name,
                sharedStem = "共用材料：患者男性，45岁。",
                sharedOptionsJson = "[]",
                createdAt = t,
            ),
        )

        singleQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "以下哪项是 HTTP 无状态特征的补充方案？",
                options = listOf(
                    QuestionOption("A", "DNS"),
                    QuestionOption("B", "Cookie"),
                    QuestionOption("C", "ARP"),
                    QuestionOption("D", "ICMP"),
                ),
                answer = "B",
                explanation = "Cookie 用于在客户端保存会话状态。",
                knowledgePoint = "网络协议",
                tags = "高频",
                sourceFileName = "test.txt",
                images = listOf(QuestionImage(sampleImageName, 800, 600)),
                groupId = groupId,
                groupOrder = 1,
                createdAt = t,
                updatedAt = t,
            ),
        )
        multiQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "2",
                type = QuestionType.MULTI,
                stem = "以下属于传输层协议的有哪些？",
                options = listOf(
                    QuestionOption("A", "TCP"),
                    QuestionOption("B", "UDP"),
                    QuestionOption("C", "HTTP"),
                    QuestionOption("D", "IP"),
                ),
                answer = "AB",
                explanation = "TCP 和 UDP 位于传输层。",
                knowledgePoint = "网络协议",
                tags = "必考",
                sourceFileName = "test.txt",
                groupId = groupId,
                groupOrder = 2,
                createdAt = t,
                updatedAt = t,
            ),
        )
        judgeQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "3",
                type = QuestionType.JUDGE,
                stem = "HTTPS 默认使用 443 端口。",
                answer = "正确",
                explanation = "HTTPS 默认端口为 443。",
                knowledgePoint = "安全基础",
                sourceFileName = "test.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        fillQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "4",
                type = QuestionType.FILL,
                stem = "TCP 三次握手中客户端首先发送____报文，服务端回复____报文。",
                answer = "SYN；SYN+ACK",
                acceptedAnswers = listOf(
                    listOf("SYN", "syn"),
                    listOf("SYN+ACK", "SYN-ACK"),
                ),
                explanation = "先 SYN，再 SYN+ACK，最后 ACK。",
                knowledgePoint = "传输层",
                sourceFileName = "test.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        essayQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "5",
                type = QuestionType.ESSAY,
                stem = "简述 CSRF 的核心防御措施。",
                answer = "同源校验、SameSite Cookie 与 CSRF Token。",
                explanation = "三者结合可有效防范跨站请求伪造。",
                knowledgePoint = "安全基础",
                sourceFileName = "test.txt",
                createdAt = t,
                updatedAt = t,
            ),
        )
        uncategorizedQId = db.questionDao().insert(
            Question(
                bankId = bankId,
                chapterId = null,
                sourceNumber = "6",
                type = QuestionType.SINGLE,
                stem = "未分类题目示例？",
                options = listOf(
                    QuestionOption("A", "选项一"),
                    QuestionOption("B", "选项二"),
                ),
                answer = "A",
                explanation = "未分类题解析。",
                sourceFileName = "test.txt",
                createdAt = t,
                updatedAt = t,
            ).toEntity(),
        )
    }

    @Test
    fun authQrAndPairFlowWithLockoutAndLogout() {
        // 1. Unauthenticated /api/banks -> 401
        client.newCall(Request.Builder().url("$baseUrl/api/banks").build()).execute().use { res ->
            assertEquals(401, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("UNAUTHORIZED", json.getString("code"))
        }

        // 2. Unauthenticated /api/auth/status -> 200 authenticated=false
        client.newCall(Request.Builder().url("$baseUrl/api/auth/status").build()).execute().use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("authenticated"))
            assertEquals("1.4.0", json.getString("appVersion"))
        }

        // 3. Invalid QR token -> 401 HTML
        client.newCall(Request.Builder().url("$baseUrl/auth/qr?t=badtoken").build()).execute().use { res ->
            assertEquals(401, res.code)
            assertTrue(res.header("Content-Type").orEmpty().contains("text/html"))
            assertTrue(res.body!!.string().contains("扫码链接已失效"))
        }

        // 4. Valid QR token -> 302 redirect to / with Set-Cookie
        val qrCookie = client.newCall(
            Request.Builder().url("$baseUrl/auth/qr?t=${authManager.currentQrToken}").build(),
        ).execute().use { res ->
            assertEquals(302, res.code)
            assertEquals("/", res.header("Location"))
            val setCookie = res.header("Set-Cookie").orEmpty()
            assertTrue(setCookie.startsWith("${LanAuthManager.COOKIE_NAME}="))
            assertTrue(setCookie.contains("HttpOnly"))
            assertTrue(setCookie.contains("SameSite=Lax"))
            extractCookiePair(setCookie)
        }
        assertTrue(sessionChanges.get() >= 1)

        // 5. Authenticated /api/auth/status -> preferences returned
        client.newCall(
            Request.Builder().url("$baseUrl/api/auth/status").header("Cookie", qrCookie).build(),
        ).execute().use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("authenticated"))
            val prefs = json.getJSONObject("preferences")
            assertTrue(prefs.getBoolean("autoAdvanceOnCorrect"))
            assertEquals(1200L, prefs.getLong("autoAdvanceDelayMs"))
            assertTrue(prefs.getBoolean("eyeCarePaperMode"))
            assertEquals(2, prefs.getInt("masteryThreshold"))
            assertTrue(prefs.getBoolean("skipMasteredInPractice"))
            assertFalse(prefs.getBoolean("shufflePracticeOptions"))
        }

        // 6. Cross-origin POST /api/auth/pair -> 403
        postJson(
            path = "/api/auth/pair",
            json = JSONObject().put("pin", authManager.currentPin),
            extraHeaders = mapOf("Origin" to "http://evil.example"),
        ).use { res ->
            assertEquals(403, res.code)
            assertEquals("FORBIDDEN_ORIGIN", JSONObject(res.body!!.string()).getString("code"))
        }

        // 7. Wrong PIN 4 times -> 401 with remainingAttempts, 5th time -> 429 locked
        val wrongPin = if (authManager.currentPin == "000000") "999999" else "000000"
        for (attempt in 1..4) {
            postJson("/api/auth/pair", JSONObject().put("pin", wrongPin)).use { res ->
                assertEquals(401, res.code)
                val json = JSONObject(res.body!!.string())
                assertEquals("INVALID_PIN", json.getString("code"))
                assertEquals(5 - attempt, json.getInt("remainingAttempts"))
            }
        }
        postJson("/api/auth/pair", JSONObject().put("pin", wrongPin)).use { res ->
            assertEquals(429, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("PIN_LOCKED", json.getString("code"))
            assertEquals(60L, json.getLong("retryAfterSeconds"))
            assertEquals("60", res.header("Retry-After"))
        }

        // 8. After lock expires -> correct PIN succeeds
        nowMs.addAndGet(61_000L)
        val pairCookie = postJson("/api/auth/pair", JSONObject().put("pin", authManager.currentPin)).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("ok"))
            extractCookiePair(res.header("Set-Cookie").orEmpty())
        }

        // 9. Logout clears cookie and invalidates session
        postJson("/api/auth/logout", JSONObject(), cookie = pairCookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(res.header("Set-Cookie").orEmpty().contains("Max-Age=0"))
        }
        client.newCall(
            Request.Builder().url("$baseUrl/api/banks").header("Cookie", pairCookie).build(),
        ).execute().use { res ->
            assertEquals(401, res.code)
        }
    }

    @Test
    fun banksMetaQuestionsAndGroupBackfill() {
        val cookie = authenticateViaQr()

        // Banks list
        getJson("/api/banks", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(bankId, json.getLong("activeBankId"))
            val banks = json.getJSONArray("banks")
            assertEquals(1, banks.length())
            val bank = banks.getJSONObject(0)
            assertEquals(bankId, bank.getLong("id"))
            assertEquals("测试综合题库", bank.getString("name"))
            assertEquals(6, bank.getInt("totalCount"))
            assertEquals(0, bank.getInt("answeredCount"))
            assertEquals(0, bank.getInt("wrongCount"))
            assertEquals(0, bank.getInt("masteredCount"))
        }

        // Meta (includes uncategorized chapter -1, typeCounts, tags)
        getJson("/api/banks/$bankId/meta", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            val chapters = json.getJSONArray("chapters")
            assertEquals(2, chapters.length())
            assertEquals(chapterId, chapters.getJSONObject(0).getLong("id"))
            assertEquals(5, chapters.getJSONObject(0).getInt("count"))
            assertEquals(-1L, chapters.getJSONObject(1).getLong("id"))
            assertEquals("未分类", chapters.getJSONObject(1).getString("name"))
            assertEquals(1, chapters.getJSONObject(1).getInt("count"))

            val typeCounts = json.getJSONObject("typeCounts")
            assertEquals(2, typeCounts.getInt("SINGLE"))
            assertEquals(1, typeCounts.getInt("MULTI"))
            assertEquals(1, typeCounts.getInt("JUDGE"))
            assertEquals(1, typeCounts.getInt("FILL"))
            assertEquals(1, typeCounts.getInt("ESSAY"))
            assertTrue(json.getJSONArray("tags").length() >= 3)
        }

        // Submit one wrong answer in SEQUENCE mode and verify round backfill
        val submitBody = JSONObject()
            .put("submissionId", "seq-sub-1")
            .put("bankId", bankId)
            .put("questionId", singleQId)
            .put("mode", "SEQUENCE")
            .put("answer", "A")
            .put("currentIndex", 1)
            .put("roundStartedAt", 0L)
        postJson("/api/practice/submit", submitBody, cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("isCorrect"))
            assertEquals("B", json.getString("correctAnswer"))
            assertTrue(json.getBoolean("isWrongPending"))
            assertEquals(1, json.getInt("sequenceAnsweredCount"))
        }

        // SEQUENCE queue contains group info, image info, startIndex and lastAttempt backfill
        getJson("/api/practice/questions?mode=SEQUENCE&bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(bankId, json.getLong("bankId"))
            assertEquals("SEQUENCE", json.getString("mode"))
            assertEquals(1, json.getInt("startIndex"))
            val questions = json.getJSONArray("questions")
            assertEquals(6, questions.length())

            val q1 = findQuestion(questions, singleQId)
            val group = q1.getJSONObject("group")
            assertEquals(groupId, group.getLong("groupId"))
            assertEquals(1, group.getInt("groupOrder"))
            assertEquals("SHARED_STEM", group.getString("groupType"))
            assertEquals("共用材料：患者男性，45岁。", group.getString("sharedStem"))

            val images = q1.getJSONArray("images")
            assertEquals(1, images.length())
            assertEquals("/api/images/$sampleImageName", images.getJSONObject(0).getString("url"))

            val state = q1.getJSONObject("state")
            assertTrue(state.getBoolean("isWrongPending"))
            val lastAttempt = state.getJSONObject("lastAttempt")
            assertEquals("A", lastAttempt.getString("answer"))
            assertFalse(lastAttempt.getBoolean("isCorrect"))
        }

        // CHAPTER=-1 returns only uncategorized question
        getJson("/api/practice/questions?mode=CHAPTER&bankId=$bankId&chapterId=-1", cookie).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(1, questions.length())
            assertEquals(uncategorizedQId, questions.getJSONObject(0).getLong("id"))
        }

        // TOPIC filters by types and tag
        getJson("/api/practice/questions?mode=TOPIC&bankId=$bankId&types=SINGLE,MULTI&tag=网络协议", cookie).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(2, questions.length())
        }

        // Update sequence position
        putJson("/api/banks/$bankId/sequence-position", JSONObject().put("currentIndex", 4), cookie).use { res ->
            assertEquals(200, res.code)
            assertEquals(4, JSONObject(res.body!!.string()).getInt("currentIndex"))
        }
        getJson("/api/banks", cookie).use { res ->
            val bank = JSONObject(res.body!!.string()).getJSONArray("banks").getJSONObject(0)
            assertEquals(4, bank.getInt("sequenceIndex"))
        }
    }

    @Test
    fun sequencePositionRejectsStaleUpdatesAndUsesPhoneClockForFutureUpdates() = runBlocking {
        val cookie = authenticateViaQr()
        val path = "/api/banks/$bankId/sequence-position"
        val now = nowMs.get()
        repository.saveSequencePosition(bankId, currentIndex = 2, now = now)
        val stale = JSONObject().put("currentIndex", 1).put("updatedAt", now - 1)
        putJson(path, stale, cookie).use { res ->
            assertEquals(200, res.code)
            val result = JSONObject(res.body!!.string())
            assertTrue(result.getBoolean("skippedStale"))
            assertEquals(2, result.getInt("currentIndex"))
            assertEquals(now, result.getLong("lastOpenedAt"))
        }
        val future = JSONObject().put("currentIndex", 3).put("updatedAt", now + 60_000)
        putJson(path, future, cookie).use { res ->
            assertEquals(200, res.code)
            val result = JSONObject(res.body!!.string())
            assertFalse(result.getBoolean("skippedStale"))
            assertEquals(3, result.getInt("currentIndex"))
            assertEquals(now, result.getLong("lastOpenedAt"))
        }
        repository.saveSequencePosition(bankId, currentIndex = 4, now = now + 1)
        assertEquals(4, repository.getSequenceProgress(bankId)?.currentIndex)
    }

    @Test
    fun allFiveQuestionTypesIdempotencyAndShuffledGrading() = runBlocking {
        val cookie = authenticateViaQr()

        // SINGLE (wrong) + idempotent replay
        val singlePayload = JSONObject()
            .put("submissionId", "idem-single-1")
            .put("bankId", bankId)
            .put("questionId", singleQId)
            .put("mode", "SEQUENCE")
            .put("answer", "C")
            .put("currentIndex", 0)
            .put("roundStartedAt", 0L)
        postJson("/api/practice/submit", singlePayload, cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("isCorrect"))
            assertTrue(json.getBoolean("isWrongPending"))
            assertEquals(1, json.getInt("sequenceAnsweredCount"))
        }
        postJson("/api/practice/submit", singlePayload, cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("isCorrect"))
            assertEquals(1, json.getInt("sequenceAnsweredCount"))
        }
        assertEquals(1, repository.getWrongRows().single { it.wrongItem.questionId == singleQId }.wrongItem.wrongCount)

        // MULTI (correct regardless of letter order)
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-multi")
                .put("bankId", bankId)
                .put("questionId", multiQId)
                .put("mode", "SEQUENCE")
                .put("answer", "BA"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }

        // JUDGE
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-judge")
                .put("bankId", bankId)
                .put("questionId", judgeQId)
                .put("mode", "SEQUENCE")
                .put("answer", "true"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }

        // FILL multi-blank using acceptedAnswers
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-fill")
                .put("bankId", bankId)
                .put("questionId", fillQId)
                .put("mode", "SEQUENCE")
                .put("answer", "syn；SYN-ACK"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }

        // ESSAY unassessed rejected with 400
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-essay-bad")
                .put("bankId", bankId)
                .put("questionId", essayQId)
                .put("mode", "SEQUENCE")
                .put("answer", "我的思路"),
            cookie,
        ).use { res ->
            assertEquals(400, res.code)
            assertEquals("INVALID_ANSWER", JSONObject(res.body!!.string()).getString("code"))
        }

        // ESSAY assessed correct
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-essay-ok")
                .put("bankId", bankId)
                .put("questionId", essayQId)
                .put("mode", "SEQUENCE")
                .put("answer", EssayAnswer.encode("SameSite 和 CSRF Token", correct = true)),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }

        // Verify shuffled options grading maps displayed label back accurately
        val shuffledAnswer = getJson(
            "/api/practice/questions?mode=RANDOM&bankId=$bankId&types=SINGLE&shuffleOptions=true",
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            val single = findQuestion(questions, singleQId)
            single.getString("answer")
        }
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-shuffled-single")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "RANDOM")
                .put("answer", shuffledAnswer),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("isCorrect"))
            assertEquals(shuffledAnswer, json.getString("correctAnswer"))
        }
    }

    @Test
    fun favoriteNoteMasteredWrongResolveImagesAndStaticSecurity() {
        val cookie = authenticateViaQr()

        // Favorite toggle on -> appears in FAVORITE mode
        postJson("/api/questions/$judgeQId/favorite", JSONObject(), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isFavorite"))
        }
        getJson("/api/practice/questions?mode=FAVORITE&bankId=$bankId", cookie).use { res ->
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(1, questions.length())
            assertEquals(judgeQId, questions.getJSONObject(0).getLong("id"))
        }

        // Save note and clear note
        putJson("/api/questions/$judgeQId/note", JSONObject().put("content", "重点记住默认端口 443"), cookie).use { res ->
            assertEquals(200, res.code)
            assertEquals("重点记住默认端口 443", JSONObject(res.body!!.string()).getString("note"))
        }
        getJson("/api/practice/questions?mode=FAVORITE&bankId=$bankId", cookie).use { res ->
            val note = JSONObject(res.body!!.string())
                .getJSONArray("questions")
                .getJSONObject(0)
                .getJSONObject("state")
                .getString("note")
            assertEquals("重点记住默认端口 443", note)
        }
        putJson("/api/questions/$judgeQId/note", JSONObject().put("content", ""), cookie).use { res ->
            assertEquals(200, res.code)
            assertEquals("", JSONObject(res.body!!.string()).getString("note"))
        }

        // Mastered toggle skips question when skipMastered=true
        putJson("/api/questions/$judgeQId/mastered", JSONObject().put("mastered", true), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isMastered"))
        }
        getJson("/api/practice/questions?mode=SEQUENCE&bankId=$bankId&skipMastered=true", cookie).use { res ->
            assertEquals(5, JSONObject(res.body!!.string()).getJSONArray("questions").length())
        }
        getJson("/api/practice/questions?mode=SEQUENCE&bankId=$bankId&skipMastered=false", cookie).use { res ->
            assertEquals(6, JSONObject(res.body!!.string()).getJSONArray("questions").length())
        }

        // Create a wrong item and resolve it
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-wrong-resolve")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "SEQUENCE")
                .put("answer", "D"),
            cookie,
        ).use { res ->
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isWrongPending"))
        }
        postJson("/api/wrong/$singleQId/resolve", JSONObject(), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("resolved"))
        }
        getJson("/api/practice/questions?mode=WRONG&bankId=$bankId", cookie).use { res ->
            assertEquals(0, JSONObject(res.body!!.string()).getJSONArray("questions").length())
        }

        // Valid image download with immutable ETag caching
        val imageEtag = client.newCall(
            Request.Builder().url("$baseUrl/api/images/$sampleImageName").header("Cookie", cookie).build(),
        ).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("image/jpeg", res.header("Content-Type"))
            assertEquals("private, max-age=31536000, immutable", res.header("Cache-Control"))
            assertEquals("\"$sampleImageName\"", res.header("ETag"))
            assertArrayEquals(sampleImageBytes, res.body!!.bytes())
            res.header("ETag")!!
        }
        client.newCall(
            Request.Builder()
                .url("$baseUrl/api/images/$sampleImageName")
                .header("Cookie", cookie)
                .header("If-None-Match", imageEtag)
                .build(),
        ).execute().use { res ->
            assertEquals(304, res.code)
        }

        // Missing valid 64-hex image -> 404
        val missingName = "b".repeat(64) + ".jpg"
        client.newCall(
            Request.Builder().url("$baseUrl/api/images/$missingName").header("Cookie", cookie).build(),
        ).execute().use { res ->
            assertEquals(404, res.code)
        }

        // Path traversal & invalid image names -> 400 (use raw socket so OkHttp won't normalize dot segments)
        listOf(
            "/api/images/../../etc/passwd",
            "/api/images/%2e%2e%2fsecret.jpg",
            "/api/images/not-a-hash.jpg",
        ).forEach { badPath ->
            val status = sendRawGetStatus(badPath, cookie)
            assertEquals("Expected 400 for $badPath", 400, status)
        }

        // Static assets & traversal protection
        client.newCall(Request.Builder().url("$baseUrl/").build()).execute().use { res ->
            assertEquals(200, res.code)
            assertTrue(res.header("Content-Type").orEmpty().contains("text/html"))
            assertEquals("no-cache", res.header("Cache-Control"))
            assertTrue(res.body!!.string().contains("Linti Web"))
        }
        client.newCall(Request.Builder().url("$baseUrl/app.js").build()).execute().use { res ->
            assertEquals(200, res.code)
            assertTrue(res.header("Content-Type").orEmpty().contains("javascript"))
        }
        assertEquals(400, sendRawGetStatus("/%2e%2e/secret.html", cookie = null))
        assertEquals(400, sendRawGetStatus("/../secret.html", cookie = null))
        client.newCall(Request.Builder().url("$baseUrl/secret.txt").build()).execute().use { res ->
            assertEquals(404, res.code)
        }
    }

    @Test
    fun v2SummaryBrowseWrongCollectionsAndBatchActions() = runBlocking {
        val cookie = authenticateViaQr()
        quizPreferences.setDailyStudyGoal(30)

        // Unauthenticated V2 endpoints -> 401
        listOf(
            "/api/summary",
            "/api/questions/browse",
            "/api/wrong",
            "/api/collections?tab=favorite",
            "/api/questions/$singleQId/ai-explanation",
        ).forEach { path ->
            client.newCall(Request.Builder().url("$baseUrl$path").build()).execute().use { res ->
                assertEquals("Expected 401 for $path", 401, res.code)
            }
        }

        // Cross-origin V2 mutating endpoints -> 403
        postJson(
            path = "/api/wrong/batch-resolve",
            json = JSONObject().put("questionIds", JSONArray().put(singleQId)),
            cookie = cookie,
            extraHeaders = mapOf("Origin" to "http://evil.example"),
        ).use { res ->
            assertEquals(403, res.code)
        }
        sendJson(
            method = "DELETE",
            path = "/api/questions/$singleQId/highlights",
            json = JSONObject(),
            cookie = cookie,
            extraHeaders = mapOf("Origin" to "http://evil.example"),
        ).use { res ->
            assertEquals(403, res.code)
        }

        // Initial summary: totalAnswered=0 -> accuracy is null
        getJson("/api/summary", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(0, json.getInt("todayAnswered"))
            assertEquals(30, json.getInt("dailyGoal"))
            assertEquals(0, json.getInt("streakDays"))
            assertEquals(0, json.getInt("totalAnswered"))
            assertTrue(json.isNull("accuracy"))
            assertEquals(0, json.getInt("pendingWrong"))
        }

        // Mark one question as needsReview in DB for 6-state browse filter test
        val reviewQId = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "7",
                type = QuestionType.SINGLE,
                stem = "待复核题目：哪项属于安全协议？",
                options = listOf(QuestionOption("A", "TLS"), QuestionOption("B", "FTP")),
                answer = "A",
                explanation = "TLS 提供加密传输。",
                needsReview = true,
                sourceFileName = "test.txt",
                createdAt = nowMs.get(),
                updatedAt = nowMs.get(),
            ),
        )

        // Seed wrong attempts: singleQId wrong twice (older lastWrongAt), multiQId wrong once (newer)
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "v2-w1")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "SEQUENCE")
                .put("answer", "A"),
            cookie,
        ).use { assertEquals(200, it.code) }
        nowMs.addAndGet(1_000L)
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "v2-w2")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "SEQUENCE")
                .put("answer", "C"),
            cookie,
        ).use { assertEquals(200, it.code) }
        nowMs.addAndGet(1_000L)
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "v2-w3")
                .put("bankId", bankId)
                .put("questionId", multiQId)
                .put("mode", "SEQUENCE")
                .put("answer", "CD"),
            cookie,
        ).use { assertEquals(200, it.code) }
        // Answer judgeQId correctly
        nowMs.addAndGet(1_000L)
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "v2-ok1")
                .put("bankId", bankId)
                .put("questionId", judgeQId)
                .put("mode", "SEQUENCE")
                .put("answer", "true"),
            cookie,
        ).use { assertEquals(200, it.code) }

        // Favorite, note, mastered
        postJson("/api/questions/$judgeQId/favorite", JSONObject(), cookie).use { assertEquals(200, it.code) }
        putJson("/api/questions/$judgeQId/note", JSONObject().put("content", "重点TLS与443"), cookie).use { assertEquals(200, it.code) }
        putJson("/api/questions/$fillQId/mastered", JSONObject().put("mastered", true), cookie).use { assertEquals(200, it.code) }

        // Mistake reason valid & invalid
        putJson("/api/questions/$singleQId/mistake-reason", JSONObject().put("reason", "CONFUSED"), cookie).use { res ->
            assertEquals(200, res.code)
            assertEquals("CONFUSED", JSONObject(res.body!!.string()).getString("mistakeReason"))
        }
        putJson("/api/questions/$singleQId/mistake-reason", JSONObject().put("reason", "INVALID_REASON"), cookie).use { res ->
            assertEquals(400, res.code)
        }
        putJson("/api/questions/$singleQId/mistake-reason", JSONObject(), cookie).use { res ->
            assertEquals(400, res.code)
        }
        putJson("/api/questions/999999/mistake-reason", JSONObject().put("reason", "CARELESS"), cookie).use { res ->
            assertEquals(404, res.code)
        }

        // Summary after 4 answers (1 correct, 3 wrong, 2 pending wrong)
        getJson("/api/summary", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(4, json.getInt("todayAnswered"))
            assertEquals(30, json.getInt("dailyGoal"))
            assertEquals(1, json.getInt("streakDays"))
            assertEquals(4, json.getInt("totalAnswered"))
            assertEquals(0.25, json.getDouble("accuracy"), 0.0001)
            assertEquals(2, json.getInt("pendingWrong"))
        }

        // Browse: multi-keyword search spanning stem + option text
        getJson("/api/questions/browse?bankId=$bankId&q=HTTP+Cookie", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            val item = json.getJSONArray("items").getJSONObject(0)
            assertEquals(singleQId, item.getLong("id"))
            assertEquals("测试综合题库", item.getString("bankName"))
            assertEquals("第一章 基础概念", item.getString("chapterName"))
            assertEquals(2, item.getInt("wrongCount"))
            assertEquals("CONFUSED", item.getString("mistakeReason"))
            assertTrue(item.getBoolean("isWrongPending"))
            assertEquals(2, item.getJSONArray("recentHistory").length())
            assertFalse(item.getJSONArray("recentHistory").getBoolean(0))
            assertFalse(item.getBoolean("hasAiExplanation"))
        }

        // Browse: all 6 filters + chapterId=-1 + pagination
        getJson("/api/questions/browse?bankId=$bankId&filter=all&page=1&pageSize=2", cookie).use { res ->
            val json = JSONObject(res.body!!.string())
            assertEquals(7, json.getInt("total"))
            assertEquals(2, json.getJSONArray("items").length())
            assertEquals(7, json.getJSONArray("matchedIds").length())
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=unanswered", cookie).use { res ->
            assertEquals(4, JSONObject(res.body!!.string()).getInt("total"))
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=wrong", cookie).use { res ->
            assertEquals(2, JSONObject(res.body!!.string()).getInt("total"))
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=favorite", cookie).use { res ->
            assertEquals(1, JSONObject(res.body!!.string()).getInt("total"))
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=mastered", cookie).use { res ->
            assertEquals(1, JSONObject(res.body!!.string()).getInt("total"))
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=needs_review", cookie).use { res ->
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            assertEquals(reviewQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/questions/browse?bankId=$bankId&chapterId=-1", cookie).use { res ->
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            assertEquals(uncategorizedQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/questions/browse?filter=bad_filter", cookie).use { res ->
            assertEquals(400, res.code)
        }
        getJson("/api/questions/browse?bankId=999999", cookie).use { res ->
            assertEquals(404, res.code)
        }

        // Wrong book: sort recent vs frequency, filter reason, search
        getJson("/api/wrong?bankId=$bankId&sort=recent", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(2, json.getInt("total"))
            assertEquals(multiQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/wrong?bankId=$bankId&sort=frequency", cookie).use { res ->
            val items = JSONObject(res.body!!.string()).getJSONArray("items")
            assertEquals(singleQId, items.getJSONObject(0).getLong("id"))
            assertEquals(2, items.getJSONObject(0).getInt("wrongCount"))
        }
        getJson("/api/wrong?bankId=$bankId&reason=CONFUSED", cookie).use { res ->
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            assertEquals(singleQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/wrong?bankId=$bankId&reason=UNMARKED", cookie).use { res ->
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            assertEquals(multiQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/wrong?reason=UNKNOWN", cookie).use { res ->
            assertEquals(400, res.code)
        }

        // Batch resolve wrong
        postJson(
            "/api/wrong/batch-resolve",
            JSONObject().put("questionIds", JSONArray().put(singleQId).put(multiQId).put(judgeQId)),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertEquals(2, JSONObject(res.body!!.string()).getInt("resolvedCount"))
        }
        getJson("/api/wrong?bankId=$bankId", cookie).use { res ->
            assertEquals(0, JSONObject(res.body!!.string()).getInt("total"))
        }

        // Collections 3 tabs + search + invalid tab
        getJson("/api/collections?tab=favorite&bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("favorite", json.getString("tab"))
            assertEquals(1, json.getInt("total"))
            assertEquals(judgeQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/collections?tab=note&q=443", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("note", json.getString("tab"))
            assertEquals(1, json.getInt("total"))
            assertEquals(judgeQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/collections?tab=mastered", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("mastered", json.getString("tab"))
            assertEquals(1, json.getInt("total"))
            assertEquals(fillQId, json.getJSONArray("items").getJSONObject(0).getLong("id"))
        }
        getJson("/api/collections?tab=invalid", cookie).use { res ->
            assertEquals(400, res.code)
        }

        // Batch restore mastered
        postJson(
            "/api/mastered/batch-restore",
            JSONObject().put("questionIds", JSONArray().put(fillQId).put(singleQId)),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertEquals(1, JSONObject(res.body!!.string()).getInt("restoredCount"))
        }
        getJson("/api/collections?tab=mastered", cookie).use { res ->
            assertEquals(0, JSONObject(res.body!!.string()).getInt("total"))
        }

        // Clear mistake reason with null
        putJson("/api/questions/$singleQId/mistake-reason", JSONObject().put("reason", JSONObject.NULL), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).isNull("mistakeReason"))
        }
    }

    @Test
    fun v2HighlightsPracticeSessionAndAiExplanationFlow() = runBlocking {
        val cookie = authenticateViaQr()

        // Mark fillQId mastered to verify explicit questionIds defaults skipMastered=false
        putJson("/api/questions/$fillQId/mastered", JSONObject().put("mastered", true), cookie).use { assertEquals(200, it.code) }

        // Highlights: valid add + merge + bounds & enum validation + delete
        postJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put("start", 0).put("end", 4).put("color", "YELLOW"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val spans = JSONObject(res.body!!.string()).getJSONArray("highlights")
            assertEquals(1, spans.length())
            assertEquals("YELLOW", spans.getJSONObject(0).getString("color"))
        }
        postJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put("start", 2).put("end", 6).put("color", "GREEN"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val spans = JSONObject(res.body!!.string()).getJSONArray("highlights")
            assertEquals(2, spans.length())
        }
        // Invalid ranges & colors
        listOf(
            JSONObject().put("start", -1).put("end", 2).put("color", "YELLOW"),
            JSONObject().put("start", 5).put("end", 5).put("color", "YELLOW"),
            JSONObject().put("start", 0).put("end", 999).put("color", "YELLOW"),
            JSONObject().put("start", 0).put("end", 3).put("color", "PURPLE"),
            JSONObject().put("start", 1.5).put("end", 3).put("color", "YELLOW"),
        ).forEach { bad ->
            postJson("/api/questions/$singleQId/highlights", bad, cookie).use { res ->
                assertEquals("Expected 400 for $bad", 400, res.code)
            }
        }
        postJson(
            "/api/questions/999999/highlights",
            JSONObject().put("start", 0).put("end", 2).put("color", "YELLOW"),
            cookie,
        ).use { assertEquals(404, it.code) }

        // GET /api/practice/questions?questionIds=... includes mastered & highlights
        getJson("/api/practice/questions?questionIds=$fillQId,$singleQId", cookie).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(2, questions.length())
            assertEquals(fillQId, questions.getJSONObject(0).getLong("id"))
            val single = questions.getJSONObject(1)
            assertEquals(2, single.getJSONArray("highlights").length())
            assertTrue(single.has("mistakeReason"))
            assertTrue(single.has("recentHistory"))
            assertFalse(single.getBoolean("hasAiExplanation"))
        }

        // POST /api/practice/session + > 500 rejection
        postJson(
            "/api/practice/session",
            JSONObject()
                .put("mode", "CUSTOM")
                .put("questionIds", JSONArray().put(singleQId).put(fillQId))
                .put("shuffleOptions", false),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals("CUSTOM", json.getString("mode"))
            assertEquals(2, json.getJSONArray("questions").length())
        }
        val tooMany = JSONArray().apply { for (i in 1..501) put(i) }
        postJson(
            "/api/practice/session",
            JSONObject().put("questionIds", tooMany),
            cookie,
        ).use { assertEquals(400, it.code) }

        // Clear highlights
        sendJson("DELETE", "/api/questions/$singleQId/highlights", JSONObject(), cookie, emptyMap()).use { res ->
            assertEquals(200, res.code)
            assertEquals(0, JSONObject(res.body!!.string()).getJSONArray("highlights").length())
        }

        // AI unconfigured -> GET reports configured=false, POST generate/followup -> 412
        getJson("/api/questions/$singleQId/ai-explanation", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("configured"))
            assertEquals("NOT_CONFIGURED", json.getString("configErrorCode"))
            assertTrue(json.isNull("cached"))
        }
        postJson("/api/questions/$singleQId/ai-explanation/generate", JSONObject(), cookie).use { res ->
            assertEquals(412, res.code)
            assertEquals("NOT_CONFIGURED", JSONObject(res.body!!.string()).getString("code"))
        }
        postJson(
            "/api/questions/$singleQId/ai-followup",
            JSONObject().put("preset", "ELIMINATE_OPTIONS"),
            cookie,
        ).use { res ->
            assertEquals(412, res.code)
            assertEquals("NOT_CONFIGURED", JSONObject(res.body!!.string()).getString("code"))
        }

        // Configure AI with a secret key -> verify generate caches & redacts key
        val secretKey = "sk-test-secret-key-999"
        fakeSettingsStore.saveAiConfiguration(
            provider = AiProvider.DEEPSEEK,
            apiKey = secretKey,
            baseUrl = "https://api.deepseek.com",
            model = "deepseek-flash",
        )
        fakeAiClient.explainResponse = "### 考点定位\nCookie 状态管理，密钥=$secretKey"
        fakeAiClient.followUpResponse = "追问回复，密钥=$secretKey"

        postJson("/api/questions/$singleQId/ai-explanation/generate", JSONObject(), cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("configured"))
            val cached = json.getJSONObject("cached")
            val content = cached.getString("content")
            assertFalse("Secret key must be redacted", content.contains(secretKey))
            assertTrue(content.contains("[已隐藏]"))
            assertEquals("deepseek-flash", cached.getString("model"))
            assertEquals("DEEPSEEK", cached.getString("provider"))
            assertFalse(cached.getBoolean("stale"))
        }

        // GET now returns cached + browse/practice hasAiExplanation=true
        getJson("/api/questions/$singleQId/ai-explanation", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("configured"))
            assertFalse(json.isNull("cached"))
        }
        getJson("/api/practice/questions?questionIds=$singleQId", cookie).use { res ->
            val q = JSONObject(res.body!!.string()).getJSONArray("questions").getJSONObject(0)
            assertTrue(q.getBoolean("hasAiExplanation"))
        }

        // Follow-up with preset uses AiFollowUpPreset prompt verbatim & redacts key
        postJson(
            "/api/questions/$singleQId/ai-followup",
            JSONObject()
                .put("preset", "ELIMINATE_OPTIONS")
                .put("history", JSONArray().put(JSONObject().put("role", "USER").put("content", "上一问")).put(JSONObject().put("role", "ASSISTANT").put("content", "上一答"))),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val reply = JSONObject(res.body!!.string()).getString("reply")
            assertFalse(reply.contains(secretKey))
            assertTrue(reply.contains("[已隐藏]"))
            assertEquals(AiFollowUpPreset.ELIMINATE_OPTIONS.prompt, fakeAiClient.lastFollowUpQuestion)
            assertEquals(2, fakeAiClient.lastHistorySize)
        }

        // Invalid follow-up inputs -> 400
        postJson("/api/questions/$singleQId/ai-followup", JSONObject().put("preset", "BAD_PRESET"), cookie).use {
            assertEquals(400, it.code)
        }
        postJson("/api/questions/$singleQId/ai-followup", JSONObject().put("prompt", "   "), cookie).use {
            assertEquals(400, it.code)
        }
        postJson(
            "/api/questions/$singleQId/ai-followup",
            JSONObject()
                .put("prompt", "继续解释")
                .put("history", JSONArray().put(JSONObject().put("role", "SYSTEM").put("content", "bad"))),
            cookie,
        ).use {
            assertEquals(400, it.code)
        }

        // Upstream UNAUTHORIZED maps to 502 (never 401 so browser session is not treated as expired)
        fakeAiClient.throwError = AiExplanationError.UNAUTHORIZED
        postJson("/api/questions/$singleQId/ai-explanation/generate", JSONObject(), cookie).use { res ->
            assertEquals(502, res.code)
            assertEquals("UNAUTHORIZED", JSONObject(res.body!!.string()).getString("code"))
        }
    }

    @Test
    fun xPairMetaFilteringSiblingsAndSharedOptionShuffle() = runBlocking {
        val cookie = authenticateViaQr()
        val t = nowMs.get()
        val sharedOptions = listOf(
            QuestionOption("A", "青霉素"),
            QuestionOption("B", "头孢曲松"),
            QuestionOption("C", "阿奇霉素"),
            QuestionOption("D", "万古霉素"),
            QuestionOption("E", "左氧氟沙星"),
        )
        val xGroupId = db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = bankId,
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                sharedStem = "共用备选药物：以下抗菌药作用于不同靶点。",
                sharedOptionsJson = com.xjb.linti.data.db.JsonCodec.encodeOptions(sharedOptions),
                createdAt = t,
            ),
        )
        val xQ1 = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "X1",
                type = QuestionType.MULTI,
                stem = "抑制细菌细胞壁合成的药物有？",
                options = emptyList(),
                answer = "ABD",
                explanation = "青霉素、头孢曲松与万古霉素抑制细胞壁合成。",
                sourceFileName = "xpair.txt",
                groupId = xGroupId,
                groupOrder = 1,
                groupType = QuestionGroupType.SHARED_OPTIONS,
                sharedOptions = sharedOptions,
                createdAt = t,
                updatedAt = t,
            ),
        )
        val xQ2 = repository.saveQuestion(
            Question(
                bankId = bankId,
                chapterId = chapterId,
                sourceNumber = "X2",
                type = QuestionType.MULTI,
                stem = "非 β-内酰胺类药物有？",
                options = emptyList(),
                answer = "CDE",
                explanation = "阿奇霉素、万古霉素、左氧氟沙星均非 β-内酰胺类。",
                sourceFileName = "xpair.txt",
                groupId = xGroupId,
                groupOrder = 2,
                groupType = QuestionGroupType.SHARED_OPTIONS,
                sharedOptions = sharedOptions,
                createdAt = t,
                updatedAt = t,
            ),
        )

        // 1. /api/banks/{id}/meta splits MULTI (1) and X_PAIR (2)
        getJson("/api/banks/$bankId/meta", cookie).use { res ->
            assertEquals(200, res.code)
            val typeCounts = JSONObject(res.body!!.string()).getJSONObject("typeCounts")
            assertEquals(1, typeCounts.getInt("MULTI"))
            assertEquals(2, typeCounts.getInt("X_PAIR"))
        }

        // 2. /api/questions/browse filters MULTI vs X_PAIR and exposes displayType
        getJson("/api/questions/browse?bankId=$bankId&type=X_PAIR", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(2, json.getInt("total"))
            val items = json.getJSONArray("items")
            for (i in 0 until items.length()) {
                assertEquals("X_PAIR", items.getJSONObject(i).getString("displayType"))
            }
        }
        getJson("/api/questions/browse?bankId=$bankId&type=MULTI", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            val item = json.getJSONArray("items").getJSONObject(0)
            assertEquals(multiQId, item.getLong("id"))
            assertEquals("MULTI", item.getString("displayType"))
        }

        // 3. /api/practice/questions?types=X_PAIR includes displayType, totalInGroup, siblingIndices
        getJson("/api/practice/questions?mode=TOPIC&bankId=$bankId&types=X_PAIR&shuffleOptions=false", cookie).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(2, questions.length())
            val first = findQuestion(questions, xQ1)
            val second = findQuestion(questions, xQ2)
            assertEquals("X_PAIR", first.getString("displayType"))
            assertEquals("X_PAIR", second.getString("displayType"))

            val g1 = first.getJSONObject("group")
            assertEquals(2, g1.getInt("totalInGroup"))
            assertEquals("SHARED_OPTIONS", g1.getString("groupType"))
            val siblings = g1.getJSONArray("siblingIndices")
            assertEquals(2, siblings.length())
            assertEquals(xQ1, siblings.getJSONObject(0).getLong("questionId"))
            assertEquals(0, siblings.getJSONObject(0).getInt("index"))
            assertEquals(1, siblings.getJSONObject(0).getInt("order"))
            assertEquals(xQ2, siblings.getJSONObject(1).getLong("questionId"))
            assertEquals(1, siblings.getJSONObject(1).getInt("index"))
            assertEquals(2, siblings.getJSONObject(1).getInt("order"))
        }
        getJson("/api/practice/questions?mode=TOPIC&bankId=$bankId&types=MULTI&shuffleOptions=false", cookie).use { res ->
            assertEquals(200, res.code)
            val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
            assertEquals(1, questions.length())
            assertEquals(multiQId, questions.getJSONObject(0).getLong("id"))
        }

        // 4. Shuffled X_PAIR session shares identical A~E permutation across siblings and grades accurately
        val originalTexts = sharedOptions.map { it.text }
        var sawPermuted = false
        var lastShuffledAnswer1 = ""
        var lastShuffledAnswer2 = ""
        repeat(12) {
            getJson("/api/practice/questions?mode=TOPIC&bankId=$bankId&types=X_PAIR&shuffleOptions=true", cookie).use { res ->
                assertEquals(200, res.code)
                val questions = JSONObject(res.body!!.string()).getJSONArray("questions")
                assertEquals(2, questions.length())
                val first = findQuestion(questions, xQ1)
                val second = findQuestion(questions, xQ2)
                val opts1 = optionTexts(first.getJSONArray("options"))
                val opts2 = optionTexts(second.getJSONArray("options"))
                val shared1 = optionTexts(first.getJSONObject("group").getJSONArray("sharedOptions"))
                val shared2 = optionTexts(second.getJSONObject("group").getJSONArray("sharedOptions"))
                assertEquals(opts1, opts2)
                assertEquals(opts1, shared1)
                assertEquals(opts1, shared2)
                if (opts1 != originalTexts) sawPermuted = true
                lastShuffledAnswer1 = first.getString("answer")
                lastShuffledAnswer2 = second.getString("answer")
            }
        }
        assertTrue("Expected at least one non-identity shared-option permutation", sawPermuted)

        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-xpair-shuffle-1")
                .put("bankId", bankId)
                .put("questionId", xQ1)
                .put("mode", "TOPIC")
                .put("answer", lastShuffledAnswer1),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("isCorrect"))
            assertEquals(lastShuffledAnswer1, json.getString("correctAnswer"))
        }
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-xpair-shuffle-2")
                .put("bankId", bankId)
                .put("questionId", xQ2)
                .put("mode", "TOPIC")
                .put("answer", lastShuffledAnswer2),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("isCorrect"))
            assertEquals(lastShuffledAnswer2, json.getString("correctAnswer"))
        }

        // 5. Wrong endpoint includes displayType & group for X-pair item
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-xpair-wrong")
                .put("bankId", bankId)
                .put("questionId", xQ1)
                .put("mode", "TOPIC")
                .put("answer", "A"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertFalse(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }
        getJson("/api/wrong?bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            val items = JSONObject(res.body!!.string()).getJSONArray("items")
            val wrongItem = findQuestion(items, xQ1)
            assertEquals("X_PAIR", wrongItem.getString("displayType"))
            assertEquals("SHARED_OPTIONS", wrongItem.getJSONObject("group").getString("groupType"))
        }
    }

    private fun optionTexts(array: JSONArray): List<String> =
        (0 until array.length()).map { array.getJSONObject(it).getString("text") }

    private class FakeSettingsStore : SettingsStore {
        private var current = SettingsSnapshot()
        private var storedKey = ""

        override fun snapshot(): SettingsSnapshot = current

        override fun saveAiConfiguration(
            provider: AiProvider,
            apiKey: String?,
            baseUrl: String,
            model: String,
        ) {
            if (apiKey != null) storedKey = apiKey
            current = current.copy(
                provider = provider,
                hasApiKey = storedKey.isNotBlank(),
                apiKeyHint = if (storedKey.isNotBlank()) "已保存" else "",
                baseUrl = baseUrl,
                model = model,
            )
        }

        override fun clearApiKey() {
            storedKey = ""
            current = current.copy(hasApiKey = false, apiKeyHint = "")
        }

        override fun setAiExplanationReasoningEffort(effort: AiExplanationReasoningEffort) {
            current = current.copy(aiExplanationReasoningEffort = effort)
        }

        override fun setCallAiOnlyWhenLocalFails(enabled: Boolean) {
            current = current.copy(callAiOnlyWhenLocalFails = enabled)
        }

        override fun apiKeyForRequest(): String = storedKey
    }

    private class FakeAiExplanationClient : AiExplanationClient {
        var explainResponse: String = "默认 AI 解析"
        var followUpResponse: String = "默认追问回复"
        var throwError: AiExplanationError? = null
        var lastFollowUpQuestion: String? = null
        var lastHistorySize: Int = -1

        override suspend fun explain(question: Question, config: AiExplanationConfig): String {
            throwError?.let { throw AiExplanationException(it) }
            return explainResponse
        }

        override suspend fun askFollowUp(
            question: Question,
            baseExplanation: String?,
            history: List<AiFollowUpTurn>,
            userQuestion: String,
            config: AiExplanationConfig,
        ): String {
            throwError?.let { throw AiExplanationException(it) }
            lastFollowUpQuestion = userQuestion
            lastHistorySize = history.size
            return followUpResponse
        }
    }

    private fun authenticateViaQr(): String =
        client.newCall(
            Request.Builder().url("$baseUrl/auth/qr?t=${authManager.currentQrToken}").build(),
        ).execute().use { res ->
            assertEquals(302, res.code)
            val cookie = extractCookiePair(res.header("Set-Cookie").orEmpty())
            assertTrue(cookie.startsWith("${LanAuthManager.COOKIE_NAME}="))
            cookie
        }

    private fun sendRawGetStatus(rawPath: String, cookie: String?): Int {
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5000
            val cookieLine = if (cookie != null) "Cookie: $cookie\r\n" else ""
            val req = "GET $rawPath HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\n${cookieLine}Connection: close\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val statusLine = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty()
            return statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: -1
        }
    }

    private fun getJson(path: String, cookie: String) =
        client.newCall(
            Request.Builder().url("$baseUrl$path").header("Cookie", cookie).build(),
        ).execute()

    private fun postJson(
        path: String,
        json: JSONObject,
        cookie: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ) = sendJson("POST", path, json, cookie, extraHeaders)

    private fun putJson(
        path: String,
        json: JSONObject,
        cookie: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ) = sendJson("PUT", path, json, cookie, extraHeaders)

    @Test
    fun phase0SecurityIsolationHeartbeatAndIdempotentFavorite() {
        val cookie = authenticateViaQr()

        // 1. DNS rebinding Host rejected with 403 FORBIDDEN_HOST
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5000
            val req = "GET /api/banks HTTP/1.1\r\nHost: evil.example:${server.port}\r\nCookie: $cookie\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val statusLine = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty()
            assertTrue(statusLine.contains(" 403 "))
        }

        // 2. Duplicate Host header rejected with 400 DUPLICATE_HEADER
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5000
            val req = "GET /api/banks HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\nHost: 127.0.0.1:${server.port}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val statusLine = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty()
            assertTrue(statusLine.contains(" 400 "))
        }

        // 3. Passive heartbeat /api/auth/status does not bump server.lastActivityAt
        val beforeHeartbeat = server.lastActivityAt
        nowMs.addAndGet(60_000L)
        client.newCall(
            Request.Builder().url("$baseUrl/api/auth/status").header("Cookie", cookie).build(),
        ).execute().use { res -> assertEquals(200, res.code) }
        assertEquals(beforeHeartbeat, server.lastActivityAt)

        // 4. practiceSessionId isolates shuffled and unshuffled tabs & shuffleSeed reproduces order
        val shuffledRes = getJson(
            "/api/practice/questions?mode=RANDOM&bankId=$bankId&types=SINGLE&shuffleOptions=true&practiceSessionId=tab-shuffled-01&shuffleSeed=424242",
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            JSONObject(res.body!!.string())
        }
        val shuffledAgain = getJson(
            "/api/practice/questions?mode=RANDOM&bankId=$bankId&types=SINGLE&shuffleOptions=true&practiceSessionId=tab-shuffled-02&shuffleSeed=424242",
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            JSONObject(res.body!!.string())
        }
        val shuffledQ1 = findQuestion(shuffledRes.getJSONArray("questions"), singleQId)
        val shuffledQ2 = findQuestion(shuffledAgain.getJSONArray("questions"), singleQId)
        assertEquals(shuffledQ1.getString("answer"), shuffledQ2.getString("answer"))
        assertEquals("424242", shuffledRes.getString("shuffleSeed"))

        // Open unshuffled tab under same cookie — MUST NOT clobber tab-shuffled-01 labelMap!
        getJson(
            "/api/practice/questions?mode=RANDOM&bankId=$bankId&types=SINGLE&shuffleOptions=false&practiceSessionId=tab-plain-01",
            cookie,
        ).use { assertEquals(200, it.code) }

        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "sub-isolated-shuffle-1")
                .put("practiceSessionId", "tab-shuffled-01")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "TOPIC")
                .put("answer", shuffledQ1.getString("answer")),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isCorrect"))
        }

        // 5. PUT /api/questions/{id}/favorite is idempotent
        putJson("/api/questions/$judgeQId/favorite", JSONObject().put("favorite", true), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isFavorite"))
        }
        putJson("/api/questions/$judgeQId/favorite", JSONObject().put("favorite", true), cookie).use { res ->
            assertEquals(200, res.code)
            assertTrue(JSONObject(res.body!!.string()).getBoolean("isFavorite"))
        }
        putJson("/api/questions/$judgeQId/favorite", JSONObject().put("favorite", false), cookie).use { res ->
            assertEquals(200, res.code)
            assertFalse(JSONObject(res.body!!.string()).getBoolean("isFavorite"))
        }
    }

    @Test
    fun phase1aKeepAliveEtagGzipWrongPaginationAndSse() {
        val cookie = authenticateViaQr()

        // 1. Static asset ETag + gzip + 304 Not Modified
        val assetEtag = client.newCall(
            Request.Builder().url("$baseUrl/large.js").header("Accept-Encoding", "gzip").build(),
        ).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("gzip", res.header("Content-Encoding"))
            assertEquals("no-cache", res.header("Cache-Control"))
            val etag = res.header("ETag")
            assertNotNull(etag)
            assertTrue(res.body!!.bytes().isNotEmpty())
            etag!!
        }
        client.newCall(
            Request.Builder().url("$baseUrl/large.js").header("If-None-Match", assetEtag).build(),
        ).execute().use { res ->
            assertEquals(304, res.code)
        }

        // 2. HTTP/1.1 Keep-Alive serves two sequential requests over one TCP socket
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5000
            val out = socket.getOutputStream()
            val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)

            fun readHttpHeadAndBody(): Pair<String, Map<String, String>> {
                val status = reader.readLine().orEmpty()
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = reader.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                }
                return status to headers
            }

            out.write("GET /app.js HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            val (status1, headers1) = readHttpHeadAndBody()
            assertTrue(status1.contains(" 200 "))
            assertEquals("keep-alive", headers1["connection"]?.lowercase())

            out.write("GET /index.html HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            val (status2, headers2) = readHttpHeadAndBody()
            assertTrue(status2.contains(" 200 "))
            assertEquals("close", headers2["connection"]?.lowercase())
        }

        // 3. /api/wrong supports server-side type filter and offset/limit pagination
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "p1a-w-single")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "SEQUENCE")
                .put("answer", "A"),
            cookie,
        ).use { assertEquals(200, it.code) }
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "p1a-w-judge")
                .put("bankId", bankId)
                .put("questionId", judgeQId)
                .put("mode", "SEQUENCE")
                .put("answer", "false"),
            cookie,
        ).use { assertEquals(200, it.code) }

        getJson("/api/wrong?bankId=$bankId&type=SINGLE", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(1, json.getInt("total"))
            assertEquals("SINGLE", json.getJSONArray("items").getJSONObject(0).getString("displayType"))
        }
        getJson("/api/wrong?bankId=$bankId&offset=0&limit=1", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(2, json.getInt("total"))
            assertEquals(0, json.getInt("offset"))
            assertEquals(1, json.getInt("limit"))
            assertEquals(1, json.getJSONArray("items").length())
        }

        // 4. GET /api/events sends initial SSE sync frame and does NOT bump server.lastActivityAt
        val beforeSse = server.lastActivityAt
        nowMs.addAndGet(30_000L)
        Socket("127.0.0.1", server.port).use { socket ->
            socket.soTimeout = 5000
            val req = "GET /api/events?sinceRev=0 HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\nCookie: $cookie\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(Charsets.ISO_8859_1))
            socket.getOutputStream().flush()
            val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val status = reader.readLine().orEmpty()
            assertTrue(status.contains(" 200 "))
            val lines = mutableListOf<String>()
            while (lines.size < 20) {
                val line = reader.readLine() ?: break
                lines.add(line)
                if (line.startsWith("data:")) break
            }
            assertTrue(lines.any { it.contains("event/stream") || it.lowercase().contains("text/event-stream") })
            assertTrue(lines.any { it.startsWith("event: sync") })
            assertTrue(lines.any { it.startsWith("data:") && it.contains("\"topic\":\"init\"") })
        }
        assertEquals(beforeSse, server.lastActivityAt)
    }

    @Test
    fun phase1bStatsReviewAndHighlightReplace() {
        // 1. Unauthenticated /api/stats and /api/questions/{id}/review return 401
        client.newCall(Request.Builder().url("$baseUrl/api/stats").build()).execute().use { res ->
            assertEquals(401, res.code)
        }
        putJson(
            "/api/questions/$singleQId/review",
            JSONObject().put("needsReview", true),
        ).use { res ->
            assertEquals(401, res.code)
        }

        val cookie = authenticateViaQr()

        // 2. Submit one wrong answer so stats reflect activity
        postJson(
            "/api/practice/submit",
            JSONObject()
                .put("submissionId", "p1b-stats-1")
                .put("bankId", bankId)
                .put("questionId", singleQId)
                .put("mode", "SEQUENCE")
                .put("answer", "A"),
            cookie,
        ).use { assertEquals(200, it.code) }

        // 3. GET /api/stats (all banks) returns 200 with expected schema
        getJson("/api/stats", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.isNull("bankId"))
            assertTrue(json.getJSONObject("aggregate").getInt("totalAnswered") >= 1)
            assertEquals(14, json.getJSONArray("trend14Days").length())
            assertTrue(json.has("typeStats"))
            assertTrue(json.has("weakTags"))
            assertTrue(json.has("weakChapters"))
        }

        // 4. GET /api/stats?bankId=... validates bankId and scopes data
        getJson("/api/stats?bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(bankId, json.getLong("bankId"))
            assertTrue(json.getInt("totalQuestions") >= 1)
            assertEquals(14, json.getJSONArray("trend14Days").length())
        }
        getJson("/api/stats?bankId=abc", cookie).use { assertEquals(400, it.code) }
        getJson("/api/stats?bankId=999999", cookie).use { assertEquals(404, it.code) }

        // 5. PUT /api/questions/{id}/review toggles needsReview & surfaces in browse filter
        putJson(
            "/api/questions/$singleQId/review",
            JSONObject().put("needsReview", true).put("reason", "测试待复核"),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("needsReview"))
            assertEquals("测试待复核", json.getJSONArray("reviewReasons").getString(0))
        }
        getJson("/api/questions/browse?bankId=$bankId&filter=needs_review", cookie).use { res ->
            assertEquals(200, res.code)
            val items = JSONObject(res.body!!.string()).getJSONArray("items")
            assertTrue((0 until items.length()).any { items.getJSONObject(it).getLong("id") == singleQId })
        }
        putJson(
            "/api/questions/$singleQId/review",
            JSONObject().put("needsReview", false),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertFalse(json.getBoolean("needsReview"))
            assertEquals(0, json.getJSONArray("reviewReasons").length())
        }

        // 6. PUT /api/questions/{id}/highlights supports single-span delete / replace and bounds checks
        postJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put("start", 0).put("end", 2).put("color", "YELLOW"),
            cookie,
        ).use { assertEquals(200, it.code) }
        postJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put("start", 3).put("end", 5).put("color", "GREEN"),
            cookie,
        ).use { assertEquals(200, it.code) }
        putJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put(
                "highlights",
                JSONArray().put(JSONObject().put("start", 3).put("end", 5).put("color", "BLUE")),
            ),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val list = JSONObject(res.body!!.string()).getJSONArray("highlights")
            assertEquals(1, list.length())
            assertEquals(3, list.getJSONObject(0).getInt("start"))
            assertEquals("BLUE", list.getJSONObject(0).getString("color"))
        }
        putJson(
            "/api/questions/$singleQId/highlights",
            JSONObject().put(
                "highlights",
                JSONArray().put(JSONObject().put("start", 0).put("end", 99999).put("color", "YELLOW")),
            ),
            cookie,
        ).use { assertEquals(400, it.code) }
    }

    @Test
    fun phase2FlashcardsAndPastPapers() {
        // 1. Unauthenticated access must return 401 for all new Phase 2 endpoints
        client.newCall(Request.Builder().url("$baseUrl/api/flashcards/due").build()).execute().use { res ->
            assertEquals(401, res.code)
        }
        postJson(
            "/api/flashcards/$singleQId/review",
            JSONObject().put("rating", "GOOD"),
        ).use { res ->
            assertEquals(401, res.code)
        }
        client.newCall(Request.Builder().url("$baseUrl/api/papers").build()).execute().use { res ->
            assertEquals(401, res.code)
        }

        val cookie = authenticateViaQr()

        // 2. GET /api/flashcards/due returns due/new cards and validates bankId
        val initialDueCount: Int
        getJson("/api/flashcards/due?bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(bankId, json.getLong("bankId"))
            initialDueCount = json.getInt("dueCount")
            assertTrue(initialDueCount >= 1)
            assertTrue(json.getInt("totalQuestions") >= initialDueCount)
            val first = json.getJSONArray("items").getJSONObject(0)
            assertTrue(first.has("intervals"))
            assertTrue(first.getJSONObject("intervals").has("AGAIN"))
            assertTrue(first.getJSONObject("intervals").has("HARD"))
            assertTrue(first.getJSONObject("intervals").has("GOOD"))
            assertTrue(first.getJSONObject("intervals").has("EASY"))
        }
        getJson("/api/flashcards/due?bankId=abc", cookie).use { assertEquals(400, it.code) }
        getJson("/api/flashcards/due?bankId=999999", cookie).use { assertEquals(404, it.code) }

        // 3. POST /api/flashcards/{id}/review supports AGAIN/HARD/GOOD/EASY & validates input
        postJson(
            "/api/flashcards/$singleQId/review",
            JSONObject().put("rating", "INVALID"),
            cookie,
        ).use { assertEquals(400, it.code) }
        postJson(
            "/api/flashcards/999999/review",
            JSONObject().put("rating", "GOOD"),
            cookie,
        ).use { assertEquals(404, it.code) }

        // AGAIN keeps the card due later today (maps to FORGOT)
        postJson(
            "/api/flashcards/$singleQId/review",
            JSONObject().put("rating", "AGAIN").put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertEquals("FORGOT", json.getString("mappedRating"))
            assertEquals(0, json.getJSONObject("review").getInt("step"))
            assertEquals(1, json.getJSONObject("review").getInt("lapseCount"))
            assertTrue(json.getJSONObject("queue").getInt("dueCount") >= 1)
        }

        // HARD maps to FUZZY
        postJson(
            "/api/flashcards/$multiQId/review",
            JSONObject().put("rating", "HARD").put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertEquals("FUZZY", json.getString("mappedRating"))
        }

        // GOOD maps to REMEMBERED and removes card from today's queue
        postJson(
            "/api/flashcards/$singleQId/review",
            JSONObject().put("rating", "GOOD").put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertEquals("REMEMBERED", json.getString("mappedRating"))
            assertEquals(1, json.getJSONObject("review").getInt("step"))
            assertEquals(initialDueCount - 2, json.getJSONObject("queue").getInt("dueCount"))
        }

        // EASY also accepted and maps to REMEMBERED
        postJson(
            "/api/flashcards/$judgeQId/review",
            JSONObject().put("rating", "EASY").put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertTrue(json.getBoolean("ok"))
            assertEquals("REMEMBERED", json.getString("mappedRating"))
        }

        // Legacy domain enum REMEMBERED accepted as well
        postJson(
            "/api/flashcards/$fillQId/review",
            JSONObject().put("rating", "REMEMBERED").put("bankId", bankId),
            cookie,
        ).use { assertEquals(200, it.code) }

        // 4. GET /api/papers returns sorted past papers and supports ?bankId=
        val paper2024Id: Long
        val paper2025Id: Long
        runBlocking {
            paper2024Id = repository.createPastPaper(
                bankId = bankId,
                year = 2024,
                name = "2024年真题卷",
                source = PastPaperSource.RECALLED,
                sourceNote = "考生回忆版",
                now = nowMs.get(),
            )
            paper2025Id = repository.createPastPaper(
                bankId = bankId,
                year = 2025,
                name = "2025年真题卷",
                source = PastPaperSource.OFFICIAL,
                now = nowMs.get(),
            )
            repository.addQuestionsToPastPaper(paper2025Id, listOf(singleQId, multiQId))
        }

        getJson("/api/papers", cookie).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(2, json.getInt("total"))
            val papers = json.getJSONArray("papers")
            assertEquals(2025, papers.getJSONObject(0).getInt("year"))
            assertEquals(paper2025Id, papers.getJSONObject(0).getLong("id"))
            assertEquals("2025年真题卷", papers.getJSONObject(0).getString("title"))
            assertEquals(bankId, papers.getJSONObject(0).getLong("bankId"))
            assertTrue(papers.getJSONObject(0).getString("bankName").isNotEmpty())
            assertEquals(2, papers.getJSONObject(0).getInt("questionCount"))
            assertEquals(2024, papers.getJSONObject(1).getInt("year"))
            assertEquals(paper2024Id, papers.getJSONObject(1).getLong("id"))
            assertEquals(0, papers.getJSONObject(1).getInt("questionCount"))
        }
        getJson("/api/papers?bankId=$bankId", cookie).use { res ->
            assertEquals(200, res.code)
            assertEquals(2, JSONObject(res.body!!.string()).getInt("total"))
        }
        getJson("/api/papers?bankId=abc", cookie).use { assertEquals(400, it.code) }
        getJson("/api/papers?bankId=999999", cookie).use { assertEquals(404, it.code) }

        // 5. Practice session & exam start support paperId
        postJson(
            "/api/practice/session",
            JSONObject().put("paperId", paper2025Id).put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val json = JSONObject(res.body!!.string())
            assertEquals(paper2025Id, json.getLong("paperId"))
            val questions = json.getJSONArray("questions")
            assertEquals(2, questions.length())
            assertEquals(singleQId, questions.getJSONObject(0).getLong("id"))
            assertEquals(multiQId, questions.getJSONObject(1).getLong("id"))
        }
        postJson(
            "/api/practice/session",
            JSONObject().put("paperId", 999999),
            cookie,
        ).use { assertEquals(404, it.code) }

        postJson(
            "/api/exam/start",
            JSONObject().put("paperId", paper2025Id).put("bankId", bankId),
            cookie,
        ).use { res ->
            assertEquals(200, res.code)
            val draft = JSONObject(res.body!!.string()).getJSONObject("draft")
            assertEquals(2, draft.getJSONArray("questions").length())
        }
    }

    private fun sendJson(
        method: String,
        path: String,
        json: JSONObject,
        cookie: String?,
        extraHeaders: Map<String, String>,
    ) = client.newCall(
        Request.Builder()
            .url("$baseUrl$path")
            .method(method, json.toString().toRequestBody(JSON_MEDIA_TYPE))
            .apply {
                if (cookie != null) header("Cookie", cookie)
                header(LanAuthManager.CLIENT_HEADER_NAME, LanAuthManager.CLIENT_HEADER_VALUE)
                extraHeaders.forEach { (k, v) -> header(k, v) }
            }
            .build(),
    ).execute()

    private fun findQuestion(questions: JSONArray, id: Long): JSONObject {
        for (i in 0 until questions.length()) {
            val item = questions.getJSONObject(i)
            if (item.getLong("id") == id) return item
        }
        throw AssertionError("Question $id not found in response")
    }

    private fun extractCookiePair(setCookieHeader: String): String =
        setCookieHeader.substringBefore(';').trim()

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
