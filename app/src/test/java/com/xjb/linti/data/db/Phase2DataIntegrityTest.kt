package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.GradingResult
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGrade
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class Phase2DataIntegrityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: LintiDatabase
    private lateinit var imageDir: File
    private lateinit var store: QuestionImageStore
    private lateinit var repo: LintiRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        imageDir = tempFolder.newFolder("question_images")
        store = QuestionImageStore(imageDir)
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db, store)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun restoreRemapsImportReviewDraftTargetChapterIdAndClearsMissing() = runBlocking {
        val bankId = repo.createBank("章节映射题库", now = 100L)
        val firstChapter = repo.createChapter(bankId, "第一章", now = 100L)
        val secondChapter = repo.createChapter(bankId, "第二章", now = 100L)
        val draft = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "待校对题干",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
            sourceFileName = "doc.txt",
        )
        val jobValid = repo.insertImportReview(
            ImportJob(
                fileName = "doc.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.LOCAL_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 1,
                pendingCount = 0,
                failedCount = 0,
                createdAt = 100L,
                targetBankId = bankId,
            ),
            ImportReviewSnapshot(
                fileName = "doc.txt",
                method = ImportMethod.LOCAL_ONLY,
                kind = DocumentKind.TXT,
                drafts = listOf(draft),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = bankId,
                newBankName = "",
                targetChapterId = secondChapter,
            ),
        )
        val jobMissing = repo.insertImportReview(
            ImportJob(
                fileName = "doc2.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.LOCAL_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 1,
                pendingCount = 0,
                failedCount = 0,
                createdAt = 101L,
                targetBankId = bankId,
            ),
            ImportReviewSnapshot(
                fileName = "doc2.txt",
                method = ImportMethod.LOCAL_ONLY,
                kind = DocumentKind.TXT,
                drafts = listOf(draft),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = bankId,
                newBankName = "",
                targetChapterId = 9999L,
            ),
        )

        val backup = repo.exportBackupJson(200L)
        repo.restoreBackupJson(backup)

        val restoredChapters = repo.getChapters(bankId).associateBy { it.name }
        val newSecondId = restoredChapters.getValue("第二章").id
        assertTrue(newSecondId != firstChapter)
        assertTrue(newSecondId != secondChapter)
        assertEquals(newSecondId, repo.getImportReviewDraft(jobValid)?.targetChapterId)
        assertNull(repo.getImportReviewDraft(jobMissing)?.targetChapterId)
    }

    @Test
    fun importReviewCodecSurvivesSingleMalformedImageWithoutDroppingDraft() {
        val validName = "a".repeat(64) + ".png"
        val json = """
            {
              "fileName": "test.pdf",
              "method": "LOCAL_ONLY",
              "kind": "pdf",
              "drafts": [
                {
                  "sourceNumber": "1",
                  "type": "SINGLE",
                  "stem": "保留的题干",
                  "options": [{"label":"A","text":"甲"}],
                  "answer": "A",
                  "confidence": "NaN",
                  "images": [
                    {"fileName": "bad-name.png", "width": 100, "height": 100},
                    {"fileName": "$validName", "width": 100, "height": 80}
                  ]
                }
              ]
            }
        """.trimIndent()
        val decoded = ImportReviewCodec.decode(json)
        assertNotNull(decoded)
        assertEquals(1, decoded!!.drafts.size)
        assertEquals("保留的题干", decoded.drafts.single().stem)
        assertEquals(1.0, decoded.drafts.single().confidence, 0.0)
        assertEquals(listOf(QuestionImage(validName, 100, 80)), decoded.drafts.single().images)
    }

    @Test
    fun essayPracticeAndExamEmitFlashcardsSyncEvent() = runBlocking {
        val bankId = repo.createBank("简答同步题库", now = 100L)
        val essayId = repo.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                type = QuestionType.ESSAY,
                stem = "简述题干",
                answer = "参考答案",
                sourceFileName = "t.txt",
            ),
        )

        val practiceTopics = async(start = CoroutineStart.UNDISPATCHED) {
            repo.lanSyncEvents.take(3).toList()
        }
        repo.commitPracticeAnswer(
            PracticeCommit(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE,
                questionId = essayId,
                questionBankId = bankId,
                answer = "[自评:答对]答案",
                isCorrect = true,
                currentIndex = 0,
                answeredAt = 1_000L,
                roundStartedAt = 0L,
                submissionId = "p2-essay-1",
            ),
        )
        assertTrue("flashcards" in practiceTopics.await())

        val draftId = "draft-p2-essay"
        val quizQ = QuizQuestion(
            questionId = essayId,
            bankId = bankId,
            sourceNumber = "1",
            type = QuestionType.ESSAY,
            stem = "简述题干",
            options = emptyList(),
            correctAnswer = "参考答案",
            explanation = "",
        )
        repo.createExamDraft(
            ExamDraftSnapshot(
                draftId = draftId,
                bankId = bankId,
                bankName = "简答同步题库",
                config = ExamConfig(essayCount = 1),
                questions = listOf(quizQ),
                answers = mapOf(essayId to "答案"),
                committedIds = setOf(essayId),
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                currentIndex = 0,
                startedAt = 2_000L,
                revision = 1L,
            ),
        )
        val examTopics = async(start = CoroutineStart.UNDISPATCHED) {
            repo.lanSyncEvents.take(3).toList()
        }
        repo.submitExamSession(
            snapshot = SessionSnapshot(
                bankId = bankId,
                bankName = "简答同步题库",
                mode = PracticeMode.EXAM,
                config = ExamConfig(essayCount = 1),
                questions = listOf(quizQ),
                answers = mapOf(essayId to "答案"),
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                startedAt = 2_000L,
                endedAt = 3_000L,
                grading = GradingResult(
                    totalScore = 2.0,
                    maxScore = 2.0,
                    passed = true,
                    correctCount = 1,
                    wrongCount = 0,
                    unansweredCount = 0,
                    typeStats = emptyList(),
                    outcomes = mapOf(
                        essayId to QuestionGrade(
                            questionId = essayId,
                            outcome = QuestionOutcome.CORRECT,
                            score = 2.0,
                            maxScore = 2.0,
                            userAnswer = "答案",
                            correctAnswer = "参考答案",
                        ),
                    ),
                    answeredCount = 1,
                ),
            ),
            records = listOf(ExamRecord(essayId, bankId, "答案", true)),
            draftId = draftId,
        )
        assertTrue("flashcards" in examTopics.await())
    }

    @Test
    fun localPositionRecoversFromLegacyFutureClientClock() = runBlocking {
        val bankId = repo.createBank("旧版进度", now = 100L)
        db.practiceProgressDao().upsert(
            PracticeProgressEntity(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE.name,
                currentIndex = 1,
                answeredCount = 0,
                lastOpenedAt = Long.MAX_VALUE,
                roundStartedAt = 200L,
            ),
        )
        repo.saveSequencePosition(bankId, currentIndex = 2, now = 500L)
        val progress = requireNotNull(repo.getSequenceProgress(bankId))
        assertEquals(500L, progress.lastOpenedAt)
        assertEquals(2, progress.currentIndex)
        assertEquals(200L, progress.roundStartedAt)
    }

    @Test
    fun delayedPositionCannotRewindProgressOrRestorePreviousRound() = runBlocking {
        val bankId = repo.createBank("顺序练习", now = 100L)
        repo.saveSequencePosition(bankId, currentIndex = 2, now = 1_000L)
        val revision = repo.syncRevision.value
        repo.saveSequencePosition(bankId, currentIndex = 1, now = 500L)
        assertEquals(2, repo.getSequenceProgress(bankId)?.currentIndex)
        assertEquals(revision, repo.syncRevision.value)

        repo.saveSequencePosition(bankId, currentIndex = 1, now = 1_000L)
        assertEquals(1, repo.getSequenceProgress(bankId)?.currentIndex)
        repo.startNewRound(bankId, now = 2_000L)
        repo.saveSequencePosition(bankId, currentIndex = 2, now = 1_500L)
        val progress = requireNotNull(repo.getSequenceProgress(bankId))
        assertEquals(0, progress.currentIndex)
        assertEquals(2_000L, progress.roundStartedAt)
    }

    @Test
    fun crossBankMoveAndDeletePendingReviewAndMonotonicSequenceAndMoveQuestionsGuard() = runBlocking {
        val bankA = repo.createBank("题库A", now = 100L)
        val bankB = repo.createBank("题库B", now = 100L)
        val qid = repo.saveQuestion(
            Question(
                bankId = bankA,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "待移动题",
                options = listOf(QuestionOption("A", "甲")),
                answer = "A",
                sourceFileName = "t.txt",
            ),
        )

        val moveTopics = async(start = CoroutineStart.UNDISPATCHED) {
            repo.lanSyncEvents.take(4).toList()
        }
        repo.moveQuestionsToBank(setOf(qid), bankB, now = 500L)
        val emitted = moveTopics.await()
        assertTrue("questions" in emitted)
        assertTrue("banks" in emitted)
        assertTrue("wrong" in emitted)
        assertTrue("flashcards" in emitted)

        repo.saveSequencePosition(bankB, currentIndex = 2, now = 1_000L)
        repo.saveSequencePosition(bankB, currentIndex = 1, now = 500L)
        assertEquals(1_000L, repo.getSequenceProgress(bankB)?.lastOpenedAt)

        val revBefore = repo.syncRevision.value
        val updatedBefore = repo.getBank(bankB)!!.updatedAt
        repo.moveQuestions(bankB, emptySet(), chapterId = null, now = 9_999L)
        assertEquals(revBefore, repo.syncRevision.value)
        assertEquals(updatedBefore, repo.getBank(bankB)!!.updatedAt)

        val chB = repo.createChapter(bankB, "章B", now = 600L)
        repo.moveQuestions(bankB, setOf(qid), chapterId = chB, now = 8_888L)
        assertEquals(8_888L, repo.getBank(bankB)!!.updatedAt)

        val orphanName = "c".repeat(64) + ".jpg"
        val orphanFile = File(imageDir, orphanName).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val draft = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "带暂存图草稿",
            options = listOf(QuestionOption("A", "甲")),
            answer = "A",
            sourceFileName = "img.pdf",
            images = listOf(QuestionImage(orphanName, 10, 10)),
        )
        val jobId = repo.insertImportReview(
            ImportJob(
                fileName = "img.pdf",
                mimeType = "application/pdf",
                kind = "pdf",
                method = ImportMethod.LOCAL_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 1,
                pendingCount = 0,
                failedCount = 0,
                createdAt = 100L,
            ),
            ImportReviewSnapshot(
                fileName = "img.pdf",
                method = ImportMethod.LOCAL_ONLY,
                kind = DocumentKind.PDF,
                drafts = listOf(draft),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = null,
                newBankName = "待删除",
            ),
        )
        assertTrue(orphanFile.exists())
        assertNotNull(repo.deletePendingImportReview(jobId))
        assertFalse(orphanFile.exists())

        val paperTopics = async(start = CoroutineStart.UNDISPATCHED) {
            repo.lanSyncEvents.take(1).toList()
        }
        repo.createPastPaper(bankB, 2025, "2025 真题", PastPaperSource.OFFICIAL, now = 9_000L)
        assertEquals(listOf("questions"), paperTopics.await())
    }
}
