package com.xjb.linti.data.db

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class BankBatchRepositoryTest {
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private var bankId = 0L
    private var otherBankId = 0L

    @Before
    fun setup() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        bankId = container.repository.createBank("测试题库A", now = 1L)
        otherBankId = container.repository.createBank("测试题库B", now = 1L)
    }

    @After
    fun close() {
        db.close()
    }

    private fun sampleQuestion(
        bank: Long = bankId,
        number: String = "1",
        stem: String = "题干$number",
        needsReview: Boolean = false,
        chapterId: Long? = null,
        images: List<QuestionImage> = emptyList(),
    ) = Question(
        bankId = bank,
        sourceNumber = number,
        type = QuestionType.SINGLE,
        stem = stem,
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = "A",
        explanation = "解析",
        needsReview = needsReview,
        chapterId = chapterId,
        images = images,
        createdAt = 1L,
        updatedAt = 1L,
    )

    @Test
    fun questionStemsForBankReturnsOnlyTargetBankStems() = runBlocking {
        container.repository.saveQuestion(sampleQuestion(bankId, "1", "题干甲"))
        container.repository.saveQuestion(sampleQuestion(bankId, "2", "题干乙"))
        container.repository.saveQuestion(sampleQuestion(otherBankId, "1", "他库题干"))

        val stems = container.repository.questionStemsForBank(bankId)
        assertEquals(listOf("题干甲", "题干乙"), stems)
    }

    @Test
    fun moveQuestionsToChapterUpdatesAtomicallyAndValidatesOwnership() = runBlocking {
        val ch1 = container.repository.createChapter(bankId, "第一章", now = 10L)
        val chOther = container.repository.createChapter(otherBankId, "他库章", now = 10L)
        val q1 = container.repository.saveQuestion(sampleQuestion(bankId, "1"))
        val q2 = container.repository.saveQuestion(sampleQuestion(bankId, "2"))
        val qOther = container.repository.saveQuestion(sampleQuestion(otherBankId, "3"))

        // Cross-bank question set rejected
        assertTrue(runCatching { container.repository.moveQuestionsToChapter(setOf(q1, qOther), ch1) }.isFailure)
        assertNull(container.repository.getQuestion(q1)!!.chapterId)

        // Foreign chapter rejected
        assertTrue(runCatching { container.repository.moveQuestionsToChapter(setOf(q1, q2), chOther) }.isFailure)
        assertNull(container.repository.getQuestion(q1)!!.chapterId)

        // Valid batch move
        container.repository.moveQuestionsToChapter(setOf(q1, q2), ch1)
        assertEquals(ch1, container.repository.getQuestion(q1)!!.chapterId)
        assertEquals(ch1, container.repository.getQuestion(q2)!!.chapterId)

        // Move back to uncategorized
        container.repository.moveQuestionsToChapter(setOf(q1, q2), null)
        assertNull(container.repository.getQuestion(q1)!!.chapterId)
        assertNull(container.repository.getQuestion(q2)!!.chapterId)
    }

    @Test
    fun deleteQuestionsRenumbersPastPaperAndCleansOrphanImagesSafely() = runBlocking {
        val orphanImg = "1".repeat(64) + ".png"
        val keptImg = "2".repeat(64) + ".png"
        val snapImg = "3".repeat(64) + ".png"
        val imageDir = container.imageStore.directory.apply { mkdirs() }

        val orphanFile = File(imageDir, orphanImg).apply { writeBytes(byteArrayOf(1, 2)) }
        val q1 = container.repository.saveQuestion(
            sampleQuestion(bankId, "1", "删题一", images = listOf(QuestionImage(orphanImg, 100, 100))),
        )
        val snapFile = File(imageDir, snapImg).apply { writeBytes(byteArrayOf(5, 6)) }
        val q2 = container.repository.saveQuestion(
            sampleQuestion(bankId, "2", "删题二", images = listOf(QuestionImage(snapImg, 100, 100))),
        )
        val keptFile = File(imageDir, keptImg).apply { writeBytes(byteArrayOf(3, 4)) }
        val q3 = container.repository.saveQuestion(
            sampleQuestion(bankId, "3", "保留题", images = listOf(QuestionImage(keptImg, 100, 100))),
        )

        val paperId = container.repository.createPastPaper(bankId, 2025, "真题卷", PastPaperSource.OFFICIAL)
        container.repository.addQuestionsToPastPaper(paperId, listOf(q1, q2, q3))

        // Create an exam snapshot referencing snapImg so cleanImages must keep it
        val snapped = QuizQuestion(
            questionId = q2,
            bankId = bankId,
            sourceNumber = "2",
            type = QuestionType.SINGLE,
            stem = "删题二",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            correctAnswer = "A",
            explanation = "解析",
            images = listOf(QuestionImage(snapImg, 100, 100)),
        )
        val config = ExamConfig(singleCount = 1, passScore = 0.0)
        val answers = mapOf(q2 to "A")
        container.repository.createExamDraft(
            ExamDraftSnapshot(
                "draft-batch-1",
                bankId,
                "测试题库A",
                config,
                listOf(snapped),
                answers,
                emptySet(),
                emptySet(),
                emptySet(),
                0,
                100L,
                0,
            ),
        )
        container.repository.submitExamSession(
            SessionSnapshot(
                bankId,
                "测试题库A",
                PracticeMode.EXAM,
                config,
                listOf(snapped),
                answers,
                emptySet(),
                emptySet(),
                100L,
                200L,
                Grader.grade(listOf(snapped), answers, config),
            ),
            listOf(ExamRecord(q2, bankId, "A", true)),
            draftId = "draft-batch-1",
        )

        container.repository.deleteQuestions(setOf(q1, q2))

        val remaining = container.repository.getQuestions(bankId)
        assertEquals(listOf(q3), remaining.map { it.id })
        val items = container.repository.getPastPaperItems(paperId)
        assertEquals(1, items.size)
        assertEquals(q3, items.single().questionId)
        assertEquals(1, items.single().position)

        assertFalse("Orphan image should be cleaned", orphanFile.exists())
        assertTrue("Active question image should remain", keptFile.exists())
        assertTrue("Exam snapshot image should remain protected", snapFile.exists())
    }

    @Test
    fun bankQuestionSummariesReflectStatusFlagsAndChapterInfo() = runBlocking {
        val ch = container.repository.createChapter(bankId, "心血管")
        val qUnanswered = container.repository.saveQuestion(sampleQuestion(bankId, "1", "未做题", needsReview = true, chapterId = ch))
        val qWrongFav = container.repository.saveQuestion(sampleQuestion(bankId, "2", "错题且收藏"))
        val qMastered = container.repository.saveQuestion(sampleQuestion(bankId, "3", "已掌握题"))

        container.repository.commitPracticeAnswer(
            PracticeCommit(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE,
                questionId = qWrongFav,
                questionBankId = bankId,
                answer = "B",
                isCorrect = false,
                currentIndex = 1,
                answeredAt = 100L,
                roundStartedAt = 0L,
            ),
        )
        container.repository.toggleFavorite(qWrongFav, 110L)

        container.repository.commitPracticeAnswer(
            PracticeCommit(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE,
                questionId = qMastered,
                questionBankId = bankId,
                answer = "B",
                isCorrect = false,
                currentIndex = 2,
                answeredAt = 120L,
                roundStartedAt = 0L,
            ),
        )
        container.repository.markWrongCorrectedWithPrevious(qMastered, 130L)

        val summaries = container.repository.bankQuestionSummaries(bankId)
        assertEquals(3, summaries.size)

        val s1 = summaries.first { it.id == qUnanswered }
        assertFalse(s1.isAnswered)
        assertFalse(s1.isWrongPending)
        assertFalse(s1.isFavorite)
        assertTrue(s1.needsReview)
        assertEquals(ch, s1.chapterId)
        assertEquals("心血管", s1.chapterName)

        val s2 = summaries.first { it.id == qWrongFav }
        assertTrue(s2.isAnswered)
        assertTrue(s2.isWrongPending)
        assertTrue(s2.isFavorite)
        assertFalse(s2.needsReview)
        assertNull(s2.chapterName)

        val s3 = summaries.first { it.id == qMastered }
        assertTrue(s3.isAnswered)
        assertFalse(s3.isWrongPending)
        assertFalse(s3.isFavorite)

        val observed = container.repository.observeBankQuestionSummaries(bankId).first()
        assertEquals(summaries, observed)
    }
}
