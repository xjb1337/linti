package com.xjb.linti.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ExamDraftSnapshot
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.ui.components.AnswerSheetCellState
import com.xjb.linti.ui.components.buildAnswerSheetEntries
import com.xjb.linti.ui.screens.QuizToggleTestFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ExamProgressInSequenceTest {
    private lateinit var fixture: QuizToggleTestFixture
    private var nowMillis: Long = 1_000L

    @Before
    fun setUp() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        fixture = QuizToggleTestFixture()
        fixture.setup(createViewModel = false)
        fixture.container.practiceSessionStore.clear()
        val app = ApplicationProvider.getApplicationContext<Application>()
        fixture.viewModel = LintiViewModel(app, fixture.container, QuizClock { nowMillis })
    }

    @After
    fun tearDown() {
        fixture.close()
        Dispatchers.resetMain()
    }

    private fun quizQuestion(id: Long, answer: String = "AC"): QuizQuestion = QuizQuestion(
        questionId = id,
        bankId = 1,
        sourceNumber = "$id",
        type = QuestionType.MULTI,
        stem = "虚构题干 $id",
        options = listOf(
            QuestionOption("A", "虚构选项甲"),
            QuestionOption("B", "虚构选项乙"),
            QuestionOption("C", "虚构选项丙"),
        ),
        correctAnswer = answer,
        explanation = "虚构解析 $id",
    )

    private suspend fun submitExam(
        draftId: String,
        answersById: Map<Long, String>,
        startedAt: Long,
        endedAt: Long,
    ) {
        val repo = fixture.container.repository
        val questions = answersById.keys.sorted().map { quizQuestion(it) }
        val config = ExamConfig(multiCount = questions.size, durationMinutes = 30, passScore = 0.0)
        val grading = Grader.grade(questions, answersById, config)
        repo.createExamDraft(
            ExamDraftSnapshot(
                draftId = draftId,
                bankId = 1,
                bankName = "虚构题库",
                config = config,
                questions = questions,
                answers = answersById,
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                committedIds = emptySet(),
                currentIndex = 0,
                startedAt = startedAt,
                revision = 0L,
            ),
        )
        val records = questions.map { question ->
            val answer = answersById.getValue(question.questionId)
            ExamRecord(
                questionId = question.questionId,
                bankId = 1,
                answer = answer,
                isCorrect = grading.outcomes[question.questionId]?.outcome == com.xjb.linti.domain.QuestionOutcome.CORRECT,
            )
        }
        repo.submitExamSession(
            snapshot = SessionSnapshot(
                bankId = 1,
                bankName = "虚构题库",
                mode = PracticeMode.EXAM,
                config = config,
                questions = questions,
                answers = answersById,
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                startedAt = startedAt,
                endedAt = endedAt,
                grading = grading,
            ),
            records = records,
            draftId = draftId,
        )
    }

    @Test
    fun submittedExamAnswersShowAsAnsweredInSequenceQuizAndCounts() = runBlocking {
        val repo = fixture.container.repository
        // Question 1 answered right in exam, question 2 answered wrong in exam, question 3 untouched.
        submitExam(
            draftId = "draft-submit-1",
            answersById = mapOf(1L to "AC", 2L to "AB"),
            startedAt = 100L,
            endedAt = 200L,
        )

        assertEquals(2, repo.getSequenceProgress(1)?.answeredCount)
        assertEquals(2, repo.bankSummaries.first().single().sequenceAnsweredCount)
        assertEquals(2, repo.bankSummaries.first().single().answeredCount)

        val started = fixture.viewModel.startSequenceQuiz(1)
        assertTrue(started.started)

        val state = fixture.viewModel.quizState.value
        assertEquals(setOf(1L, 2L), state.committedIds)
        assertEquals("AC", state.answers[1L])
        assertEquals("AB", state.answers[2L])
        assertNull(state.answers[3L])

        val entries = buildAnswerSheetEntries(state) { fixture.viewModel.outcomeFor(it) }
        assertEquals(AnswerSheetCellState.CORRECT, entries.first { it.questionId == 1L }.state)
        assertEquals(AnswerSheetCellState.WRONG, entries.first { it.questionId == 2L }.state)
        assertEquals(AnswerSheetCellState.UNANSWERED, entries.first { it.questionId == 3L }.state)
    }

    @Test
    fun examAnswersAfterSequenceSessionAppearWhenReenteringSequence() = runBlocking {
        val repo = fixture.container.repository
        nowMillis = 1_000L
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        fixture.viewModel.selectAnswer(1L, "A")
        fixture.viewModel.selectAnswer(1L, "C")
        fixture.viewModel.commitAnswer(1L)
        withTimeout(5_000) {
            while (repo.getSequenceRoundAttempts(1, 0).size != 1) delay(10)
        }
        fixture.viewModel.goToQuestion(1)
        fixture.viewModel.leaveQuiz()

        submitExam(
            draftId = "draft-after-seq",
            answersById = mapOf(2L to "AC"),
            startedAt = 1_500L,
            endedAt = 2_000L,
        )

        assertEquals(2, repo.getSequenceProgress(1)?.answeredCount)
        assertEquals(2, repo.bankSummaries.first().single().sequenceAnsweredCount)

        nowMillis = 2_500L
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val state = fixture.viewModel.quizState.value
        assertEquals(setOf(1L, 2L), state.committedIds)
        assertEquals("AC", state.answers[1L])
        assertEquals("AC", state.answers[2L])
        assertFalse(fixture.viewModel.sequenceRoundComplete(1))
    }

    @Test
    fun lockedDraftExamAnswersShowInSequenceAndSubmitDoesNotDuplicate() = runBlocking {
        val repo = fixture.container.repository
        val q1 = quizQuestion(1L)
        val config = ExamConfig(multiCount = 1, durationMinutes = 30, passScore = 0.0, showAnswerAfterAnswer = true)
        val draft = ExamDraftSnapshot(
            draftId = "draft-locked-1",
            bankId = 1,
            bankName = "虚构题库",
            config = config,
            questions = listOf(q1),
            answers = mapOf(1L to "AC"),
            flaggedIds = emptySet(),
            bookmarkedIds = emptySet(),
            committedIds = setOf(1L),
            currentIndex = 0,
            startedAt = 100L,
            revision = 1L,
        )
        repo.createExamDraft(draft)
        val lockedRecord = ExamRecord(questionId = 1L, bankId = 1L, answer = "AC", isCorrect = true)
        assertTrue(repo.saveExamDraft(draft.copy(revision = 2L), lockedRecords = listOf(lockedRecord), now = 150L))

        assertEquals(1, repo.getSequenceProgress(1)?.answeredCount)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        assertEquals(setOf(1L), fixture.viewModel.quizState.value.committedIds)
        assertEquals("AC", fixture.viewModel.quizState.value.answers[1L])

        // Submitting the same draft afterwards should keep count at 1 without duplicating attempts.
        val grading = Grader.grade(listOf(q1), mapOf(1L to "AC"), config)
        repo.submitExamSession(
            snapshot = SessionSnapshot(
                bankId = 1,
                bankName = "虚构题库",
                mode = PracticeMode.EXAM,
                config = config,
                questions = listOf(q1),
                answers = mapOf(1L to "AC"),
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                startedAt = 100L,
                endedAt = 200L,
                grading = grading,
            ),
            records = listOf(lockedRecord),
            draftId = "draft-locked-1",
        )
        assertEquals(1, repo.getSequenceProgress(1)?.answeredCount)
        assertEquals(1, repo.getSequenceRoundAttempts(1, 0L).size)
    }

    @Test
    fun inProgressStrictExamDraftDoesNotMarkSequenceAsAnswered() = runBlocking {
        val repo = fixture.container.repository
        val config = ExamConfig(multiCount = 1, durationMinutes = 30, passScore = 0.0, showAnswerAfterAnswer = false)
        assertTrue(fixture.viewModel.startExam(1, config).started)
        val examQuestion = fixture.viewModel.quizState.value.currentQuestion!!
        fixture.viewModel.selectAnswer(examQuestion.questionId, "A")
        assertTrue(fixture.viewModel.leaveExam())

        assertNull(repo.getSequenceProgress(1))
        assertTrue(repo.getSequenceRoundAttempts(1, 0L).isEmpty())
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        assertTrue(fixture.viewModel.quizState.value.committedIds.isEmpty())
    }

    @Test
    fun newSequenceRoundExcludesEarlierExamAttemptsAndIncludesNewOnesAndIgnoresTopic() = runBlocking {
        val repo = fixture.container.repository
        submitExam(
            draftId = "draft-old-round",
            answersById = mapOf(1L to "AC", 2L to "AC"),
            startedAt = 100L,
            endedAt = 200L,
        )
        assertEquals(2, repo.getSequenceProgress(1)?.answeredCount)

        repo.startNewRound(1L, now = 500L)
        assertEquals(0, repo.getSequenceProgress(1)?.answeredCount)
        assertTrue(repo.getSequenceRoundAttempts(1L, 500L).isEmpty())

        // TOPIC attempt after round start must still stay isolated from sequence progress.
        repo.commitPracticeAnswer(
            PracticeCommit(
                bankId = 1L,
                mode = PracticeMode.TOPIC,
                questionId = 1L,
                questionBankId = 1L,
                answer = "AC",
                isCorrect = true,
                currentIndex = 0,
                answeredAt = 550L,
                roundStartedAt = 500L,
                submissionId = "topic-1",
            ),
        )
        assertEquals(0, repo.getSequenceProgress(1)?.answeredCount)
        assertTrue(repo.getSequenceRoundAttempts(1L, 500L).isEmpty())

        // Exam submitted in the new round counts toward sequence progress.
        submitExam(
            draftId = "draft-new-round",
            answersById = mapOf(3L to "AC"),
            startedAt = 600L,
            endedAt = 700L,
        )
        assertEquals(1, repo.getSequenceProgress(1)?.answeredCount)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        assertEquals(setOf(3L), fixture.viewModel.quizState.value.committedIds)
    }

    @Test
    fun completingAllQuestionsAcrossSequenceAndExamCompletesRound() = runBlocking {
        val repo = fixture.container.repository
        repo.commitPracticeAnswer(
            PracticeCommit(
                bankId = 1L,
                mode = PracticeMode.SEQUENCE,
                questionId = 1L,
                questionBankId = 1L,
                answer = "AC",
                isCorrect = true,
                currentIndex = 0,
                answeredAt = 100L,
                roundStartedAt = 0L,
                submissionId = "seq-1",
            ),
        )
        submitExam(
            draftId = "draft-finish-round",
            answersById = mapOf(2L to "AC", 3L to "AB"),
            startedAt = 200L,
            endedAt = 300L,
        )
        assertEquals(3, repo.getSequenceProgress(1)?.answeredCount)
        assertTrue(fixture.viewModel.sequenceRoundComplete(1L))
    }
}
