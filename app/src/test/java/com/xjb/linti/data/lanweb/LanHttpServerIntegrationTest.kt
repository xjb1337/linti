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
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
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
        val router = LanApiRouter(
            repository = repository,
            authManager = authManager,
            imageStore = imageStore,
            quizPreferences = quizPreferences,
            assetProvider = { relative ->
                when (relative) {
                    "index.html" -> "<!doctype html><html><body>Linti Web</body></html>".toByteArray(Charsets.UTF_8)
                    "app.js" -> "export const ok = true;".toByteArray(Charsets.UTF_8)
                    else -> null
                }
            },
            appVersion = "1.4.0",
            clock = { nowMs.get() },
            onSessionChanged = { sessionChanges.incrementAndGet() },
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

        // Valid image download
        client.newCall(
            Request.Builder().url("$baseUrl/api/images/$sampleImageName").header("Cookie", cookie).build(),
        ).execute().use { res ->
            assertEquals(200, res.code)
            assertEquals("image/jpeg", res.header("Content-Type"))
            assertEquals("private, max-age=86400", res.header("Cache-Control"))
            assertArrayEquals(sampleImageBytes, res.body!!.bytes())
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
