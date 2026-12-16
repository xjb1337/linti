package com.xjb.linti.audit

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.xjb.linti.data.aigeneration.AiDraftFields
import com.xjb.linti.data.aigeneration.AiQuestionClient
import com.xjb.linti.data.aigeneration.AiQuestionRepository
import com.xjb.linti.data.aigeneration.AiQuestionSource
import com.xjb.linti.data.aigeneration.AiQuestionTarget
import com.xjb.linti.data.aigeneration.MaterialBatch
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.FakeExplanationSettings
import com.xjb.linti.data.net.executeCancellable
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.update.SemanticVersion
import com.xjb.linti.data.update.UpdateClient
import com.xjb.linti.data.update.UpdateException
import com.xjb.linti.data.update.UpdateFailure
import com.xjb.linti.data.update.UpdateRelease
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuditRegressionTest {

    @Test
    fun zeroPointMultiSelectWrongAnswerIsMarkedWrong() {
        val question = QuizQuestion(
            questionId = 1L,
            bankId = 1L,
            sourceNumber = "1",
            type = QuestionType.MULTI,
            stem = "零分多选题",
            options = listOf(
                QuestionOption("A", "甲"),
                QuestionOption("B", "乙"),
                QuestionOption("C", "丙"),
            ),
            correctAnswer = "AB",
            explanation = "解析",
            points = 0.0,
        )
        val wrong = Grader.gradeQuestion(question, "C", MultiSelectRule.LESS_NO_SCORE)
        assertEquals(QuestionOutcome.WRONG, wrong.outcome)
        assertEquals(0.0, wrong.score, 0.0001)

        val partial = Grader.gradeQuestion(question, "A", MultiSelectRule.LESS_PARTIAL)
        assertEquals(QuestionOutcome.WRONG, partial.outcome)

        val right = Grader.gradeQuestion(question, "AB", MultiSelectRule.LESS_NO_SCORE)
        assertEquals(QuestionOutcome.CORRECT, right.outcome)
    }

    @Test
    fun largeQuestionBatchQueriesAndLikeSearchEscapeWork() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LintiDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            val bankId = repo.createBank("大题库回归", now = 1000L)

            val insertedIds = mutableListOf<Long>()
            val specialStem1 = "浓度为 50% 的葡萄糖溶液"
            val specialStem2 = "化学式 Na_Cl 的性质"
            val normalStem = "普通解剖学题目 500 毫升"

            insertedIds += repo.saveQuestion(
                Question(bankId = bankId, type = QuestionType.SINGLE, stem = specialStem1, answer = "A", createdAt = 1000L, updatedAt = 1000L),
            )
            insertedIds += repo.saveQuestion(
                Question(bankId = bankId, type = QuestionType.SINGLE, stem = specialStem2, answer = "A", createdAt = 1000L, updatedAt = 1000L),
            )
            insertedIds += repo.saveQuestion(
                Question(bankId = bankId, type = QuestionType.SINGLE, stem = normalStem, answer = "A", createdAt = 1000L, updatedAt = 1000L),
            )

            // Bulk insert > 1000 questions to exceed SQLite 999 bind parameter limit
            val bulk = (1..1050).map { i ->
                Question(
                    bankId = bankId,
                    type = QuestionType.SINGLE,
                    stem = "批量题 $i",
                    answer = "A",
                    createdAt = 1000L,
                    updatedAt = 1000L,
                )
            }
            insertedIds += repo.insertImportQuestions(bulk)
            assertTrue(insertedIds.size > 1000)

            // 1. getQuestionsByIds > 1000 IDs
            val fetched = repo.getQuestionsByIds(insertedIds)
            assertEquals(insertedIds.size, fetched.size)
            assertEquals(insertedIds.first(), fetched.first().id)
            assertEquals(insertedIds.last(), fetched.last().id)

            // 2. statsFor > 1000 IDs
            val stats = repo.statsFor(insertedIds)
            assertTrue(stats.isEmpty())

            // 3. LIKE wildcard escaping for '%' and '_'
            val percentMatches = repo.searchQuestions(bankId, "50%")
            assertEquals(1, percentMatches.size)
            assertEquals(specialStem1, percentMatches.single().stem)

            val underscoreMatches = repo.searchQuestions(bankId, "_")
            assertEquals(1, underscoreMatches.size)
            assertEquals(specialStem2, underscoreMatches.single().stem)

            val gradeResult = Grader.grade(
                questions = fetched.map {
                    QuizQuestion(
                        questionId = it.id,
                        bankId = it.bankId,
                        sourceNumber = it.sourceNumber,
                        type = it.type,
                        stem = it.stem,
                        options = it.options,
                        correctAnswer = it.answer,
                        explanation = it.explanation,
                        points = 1.0,
                    )
                },
                answers = mapOf(insertedIds.first() to "A"),
                config = ExamConfig(passScore = 1.0),
            )
            assertEquals(1, gradeResult.correctCount)
            assertEquals(insertedIds.size - 1, gradeResult.unansweredCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun aiQuestionApproveAllTouchesBankUpdatedAt() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LintiDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            val bankId = repo.createBank("AI 题库", now = 1_000L)
            var currentTime = 5_000L
            val fakeClient = object : AiQuestionClient {
                override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig) = listOf(
                    AiDraftFields(
                        type = QuestionType.SINGLE.name,
                        stem = "测试 AI 题",
                        options = listOf(QuestionOption("A", "选项1"), QuestionOption("B", "选项2")),
                        answer = "A",
                        explanation = "解析",
                        expectedType = QuestionType.SINGLE.name,
                    ),
                )
                override suspend fun generateMaterial(batch: MaterialBatch, config: AiExplanationConfig) = emptyList<AiDraftFields>()
            }
            val aiRepo = AiQuestionRepository(db, FakeExplanationSettings(), fakeClient, now = { currentTime })
            aiRepo.generate(AiQuestionTarget.Existing(bankId), "主题", emptyList(), mapOf(QuestionType.SINGLE to 1))
            val draftId = db.aiQuestionDraftDao().getByBank(bankId).single().id

            currentTime = 9_999L
            aiRepo.approveAll(listOf(draftId))

            val updatedBank = repo.getBank(bankId)!!
            assertEquals(9_999L, updatedBank.updatedAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun executeCancellableAbortsInFlightHttpCallImmediately() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start()
            val client = OkHttpClient.Builder()
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder().url(server.url("/slow")).build()
            val cancelledCaught = java.util.concurrent.atomic.AtomicBoolean(false)
            val entered = java.util.concurrent.CountDownLatch(1)
            val started = System.nanoTime()
            val job = launch(Dispatchers.IO) {
                try {
                    entered.countDown()
                    client.executeCancellable(request) { it.body?.string().orEmpty() }
                } catch (_: CancellationException) {
                    cancelledCaught.set(true)
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            delay(150L)
            job.cancel()
            job.join()
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("Expected CancellationException to be thrown", cancelledCaught.get())
            assertTrue("Expected fast cancellation (< 3s), took ${elapsedMs}ms", elapsedMs < 3_000L)
        }
    }

    @Test
    fun updateClientClassifiesDownloadDisconnectAsNetworkAndCleansStaleApks() = runBlocking {
        val tempDir = Files.createTempDirectory("update-client-test").toFile()
        val updatesDir = File(tempDir, "updates").apply { mkdirs() }
        val staleApk = File(updatesDir, "linti-0.1.0.apk").apply { writeText("old") }
        try {
            MockWebServer().use { server ->
                val payload = ByteArray(1024) { 0x5A }
                val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it.toInt() and 0xff) }
                // 1. Checksum response succeeds, 2. APK stream disconnects mid-body
                server.enqueue(MockResponse().setResponseCode(200).setBody("$sha  linti-9.9.9.apk\n"))
                server.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", "102400")
                        .setBody("partial-data")
                        .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
                )
                val localhostCert = okhttp3.tls.HeldCertificate.Builder()
                    .addSubjectAlternativeName("localhost")
                    .addSubjectAlternativeName("127.0.0.1")
                    .build()
                val serverCerts = okhttp3.tls.HandshakeCertificates.Builder()
                    .heldCertificate(localhostCert)
                    .build()
                val clientCerts = okhttp3.tls.HandshakeCertificates.Builder()
                    .addTrustedCertificate(localhostCert.certificate)
                    .build()
                server.useHttps(serverCerts.sslSocketFactory(), false)
                server.start()

                val httpClient = OkHttpClient.Builder()
                    .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .build()
                val updateClient = UpdateClient(cacheDirectory = tempDir, httpClient = httpClient)
                val release = UpdateRelease(
                    version = SemanticVersion(9, 9, 9),
                    notes = "",
                    apkUrl = server.url("/linti-9.9.9.apk").toString(),
                    checksumUrl = server.url("/linti-9.9.9.apk.sha256").toString(),
                    releaseUrl = server.url("/releases/v9.9.9").toString(),
                    apkSize = null,
                )
                try {
                    updateClient.download(release) { _, _ -> }
                    fail("Expected UpdateException on truncated download")
                } catch (e: UpdateException) {
                    assertTrue(
                        "Expected NETWORK or TIMEOUT failure, got ${e.failure}",
                        e.failure == UpdateFailure.NETWORK || e.failure == UpdateFailure.TIMEOUT,
                    )
                }
                assertFalse("Stale APK should be cleaned up", staleApk.exists())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
