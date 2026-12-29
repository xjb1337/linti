package com.xjb.linti.ui

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.ui.components.StrokePath
import com.xjb.linti.ui.components.StrokePoint
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class PracticeResumeTest {
    private lateinit var app: Application
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel
    private var now = 10_000L

    @Before fun setup() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java).allowMainThreadQueries().build()
        db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "虚构题库", createdAt = 1, updatedAt = 1))
        (1L..3L).forEach { id ->
            db.questionDao().insert(QuestionEntity(
                id = id, bankId = 1, sourceNumber = "$id", type = "MULTI", stem = "虚构题$id",
                optionsJson = """[{"label":"A","text":"虚构甲"},{"label":"B","text":"虚构乙"},{"label":"C","text":"虚构丙"}]""",
                answer = "AC", explanation = "虚构解析$id", sourceFileName = "虚构来源", createdAt = id, updatedAt = id,
            ))
        }
        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        container.quizPreferences.setAutoNextOnCorrect(false)
        container.practiceSessionStore.clear()
        viewModel = LintiViewModel(app, container, QuizClock { now })
    }

    private val createdViewModels = mutableListOf<LintiViewModel>()

    @After fun close() {
        (listOf(viewModel) + createdViewModels).forEach { vm ->
            runBlocking { kotlinx.coroutines.withTimeoutOrNull(3_000) { vm.examDrafts.first { it != null } } }
            vm.viewModelScope.cancel()
            vm.viewModelScope.coroutineContext[Job]?.let { job -> val waiter = Thread { runBlocking { job.join() } }; waiter.start(); waiter.join(5_000) }
        }
        container.appScope.cancel()
        container.appScope.coroutineContext[Job]?.let { job -> val waiter = Thread { runBlocking { job.join() } }; waiter.start(); waiter.join(5_000) }
        db.close()
        Dispatchers.resetMain()
    }

    private fun recreatedViewModel(): LintiViewModel =
        LintiViewModel(app, container, QuizClock { now }).also { createdViewModels += it }

    @Test fun topicSessionSurvivesProcessRecreationWithSameQuestionsAndIndex() = runBlocking {
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
        viewModel.goToQuestion(2)
        viewModel.selectAnswer(3, "A")
        viewModel.commitAnswer(3)

        val recreated = recreatedViewModel()
        val descriptor = recreated.lastPracticeSession.value
        assertEquals(PracticeMode.TOPIC, descriptor?.mode)
        assertEquals(3, descriptor?.questionIds?.size)
        assertTrue(recreated.resumeLastPractice().started)
        val state = recreated.quizState.value
        assertTrue(state.active)
        assertEquals(PracticeMode.TOPIC, state.mode)
        assertEquals(3, state.questions.size)
        assertEquals(2, state.currentIndex)
    }

    @Test fun resumeRestoresPendingOptionsFlagsAndShuffledGrading() = runBlocking {
        viewModel.setShufflePracticeOptions(true)
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
        val original = viewModel.quizState.value.questions
        val first = original.first()
        first.correctAnswer.forEach { viewModel.selectAnswer(first.questionId, it.toString()) }
        viewModel.commitAnswer(first.questionId)
        viewModel.goToQuestion(1)
        val second = original[1].questionId
        viewModel.selectAnswer(second, "A")
        viewModel.selectAnswer(second, "B")
        viewModel.toggleEliminated(second, "A")
        assertEquals("B", viewModel.quizState.value.answers[second])
        viewModel.toggleCurrentFlag()
        viewModel.setShufflePracticeOptions(false)
        now += 10_000
        val recreated = recreatedViewModel()
        assertTrue(recreated.resumeLastPractice().started)
        val restored = recreated.quizState.value
        assertEquals(original.map { it.labelMap }, restored.questions.map { it.labelMap })
        assertEquals(setOf(first.questionId), restored.committedIds)
        assertEquals(com.xjb.linti.domain.QuestionOutcome.CORRECT, restored.outcomesByQuestionId[first.questionId])
        assertEquals("B", restored.answers[second])
        assertTrue(restored.currentFlagged)
        assertEquals(setOf("A"), recreated.eliminatedOptions.value[second])
    }

    @Test fun sequenceSessionRestoresPositionAfterRecreation() = runBlocking {
        assertTrue(viewModel.startSequenceQuiz(1).started)
        viewModel.selectAnswer(1, "A")
        viewModel.commitAnswer(1)
        viewModel.goToQuestion(1)

        val recreated = recreatedViewModel()
        assertEquals(PracticeMode.SEQUENCE, recreated.lastPracticeSession.value?.mode)
        assertTrue(recreated.resumeLastPractice().started)
        assertEquals(1, recreated.quizState.value.currentIndex)
    }

    @Test fun pastPaperResumeFollowsTheSameQuestionWhenAnEarlierOneWasDeleted() = runBlocking {
        val paper = container.repository.createPastPaper(1, 2025, "虚构真题卷")
        container.repository.addQuestionsToPastPaper(paper, listOf(1, 2, 3))
        assertTrue(viewModel.startPastPaperQuiz(paper).started)
        viewModel.goToQuestion(2)
        val questionId = viewModel.quizState.value.currentQuestion?.questionId
        val recreated = recreatedViewModel()
        try {
            assertTrue(recreated.resumeLastPractice().started)
            assertEquals(2, recreated.quizState.value.currentIndex)
            assertEquals(questionId, recreated.quizState.value.currentQuestion?.questionId)
            db.questionDao().deleteById(1)
            assertTrue(recreated.resumeLastPractice().started)
            assertEquals(1, recreated.quizState.value.currentIndex)
            assertEquals(questionId, recreated.quizState.value.currentQuestion?.questionId)
        } finally {
            recreated.viewModelScope.cancel()
        }
    }

    @Test fun topicResumeUsesTheNextRemainingQuestionWhenTheCurrentOneWasDeleted() = runBlocking {
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
        viewModel.goToQuestion(1)
        val ordered = viewModel.quizState.value.questions.map { it.questionId }
        db.questionDao().deleteById(ordered[0])
        db.questionDao().deleteById(ordered[1])
        val recreated = recreatedViewModel()
        try {
            assertTrue(recreated.resumeLastPractice().started)
            assertEquals(0, recreated.quizState.value.currentIndex)
            assertEquals(ordered[2], recreated.quizState.value.currentQuestion?.questionId)
        } finally {
            recreated.viewModelScope.cancel()
        }
    }

    @Test fun standaloneQuestionKeepsTheSequenceResumePositionWithoutDroppingItsAttempt() = runBlocking {
        val repository = container.repository
        assertTrue(viewModel.startSequenceQuiz(1).started)
        viewModel.goToQuestion(2)
        withTimeout(5_000) {
            while (repository.getSequenceProgress(1)?.currentIndex != 2) delay(10)
        }
        assertTrue(viewModel.startSingleQuestionQuiz(1, PracticeMode.SEQUENCE).started)
        viewModel.selectAnswer(1, "A")
        viewModel.commitAnswer(1)
        viewModel.leaveQuiz()
        withTimeout(5_000) {
            while (repository.getSequenceRoundAttempts(1, 0).isEmpty()) delay(10)
        }
        assertEquals(2, viewModel.lastPracticeSession.value?.currentIndex)
        assertTrue(viewModel.resumeLastPractice().started)
        assertEquals(2, viewModel.quizState.value.currentIndex)
    }

    @Test fun examDoesNotCreatePracticeDescriptor() = runBlocking {
        assertTrue(viewModel.startExam(1, ExamConfig(multiCount = 3, durationMinutes = 30, passScore = 0.0)).started)
        assertNull(viewModel.lastPracticeSession.value)
        assertNull(recreatedViewModel().lastPracticeSession.value)
    }

    @Test fun dismissClearsDescriptorPersistently() = runBlocking {
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 2).started)
        viewModel.dismissLastPractice()
        assertNull(viewModel.lastPracticeSession.value)
        assertNull(recreatedViewModel().lastPracticeSession.value)
        assertFalse(recreatedViewModel().resumeLastPractice().started)
    }

    @Test fun resumeFailsGracefullyWhenQuestionsDeleted() = runBlocking {
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
        listOf(1L, 2L, 3L).forEach { db.questionDao().deleteById(it) }
        val recreated = recreatedViewModel()
        val result = recreated.resumeLastPractice()
        assertFalse(result.started)
        assertNull(recreated.lastPracticeSession.value)
    }

    @Test fun dismissLastPracticeWithUndoEmitsFiveSecondActionAndRestoresSession() = runBlocking {
        assertTrue(viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 2).started)
        val toastDeferred = async(start = CoroutineStart.UNDISPATCHED) { viewModel.messages.first() }
        viewModel.dismissLastPracticeWithUndo()
        val toast = withTimeout(5_000) { toastDeferred.await() }
        assertEquals("已移除续练入口", toast.message)
        assertEquals(ToastTone.Neutral, toast.tone)
        assertEquals("撤销", toast.actionLabel)
        assertEquals(5000L, toast.durationMs)
        assertNull(viewModel.lastPracticeSession.value)
        toast.onAction?.invoke()
        assertEquals(PracticeMode.TOPIC, viewModel.lastPracticeSession.value?.mode)
    }

    @Test fun clearScratchpadWithUndoRestoresSingleQuestionStrokes() = runBlocking {
        val stroke = StrokePath(listOf(StrokePoint(0.2f, 0.3f), StrokePoint(0.4f, 0.5f)))
        viewModel.setScratchpadStrokes(7L, 1L, listOf(stroke))
        val toastDeferred = async(start = CoroutineStart.UNDISPATCHED) { viewModel.messages.first() }
        viewModel.clearScratchpadWithUndo(7L, 1L)
        val toast = withTimeout(5_000) { toastDeferred.await() }
        assertEquals("已清空本题草稿", toast.message)
        assertEquals("撤销", toast.actionLabel)
        assertEquals(5000L, toast.durationMs)
        assertNull(viewModel.scratchpadState.value.strokesByQuestion[1L])
        toast.onAction?.invoke()
        assertEquals(listOf(stroke), viewModel.scratchpadState.value.strokesByQuestion[1L])
    }

    @Test fun markQuestionsReviewedBatchRestoresReviewFieldsOnUndo() = runBlocking {
        val original = requireNotNull(db.questionDao().getById(1L))
        val reasonsJson = """["缺少答案"]"""
        db.questionDao().update(original.copy(needsReview = true, reviewReasonsJson = reasonsJson))
        val toastDeferred = async(start = CoroutineStart.UNDISPATCHED) { viewModel.messages.first() }
        viewModel.markQuestionsReviewedBatch(setOf(1L))
        val toast = withTimeout(5_000) { toastDeferred.await() }
        assertEquals("已标记 1 题为已复核", toast.message)
        assertEquals(ToastTone.Success, toast.tone)
        assertEquals("撤销", toast.actionLabel)
        assertEquals(5000L, toast.durationMs)
        assertFalse(db.questionDao().getById(1L)?.needsReview ?: true)
        toast.onAction?.invoke()
        withTimeout(5_000) {
            while (db.questionDao().getById(1L)?.needsReview != true) delay(10)
        }
        assertEquals(reasonsJson, db.questionDao().getById(1L)?.reviewReasonsJson)
    }
}
