package com.xjb.linti.ui.screens

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.AttemptHistoryPoint
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.WrongItemState
import com.xjb.linti.domain.WrongItemStateMachine
import com.xjb.linti.domain.computeRecentHistory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class RecentHistoryAndMistakeReasonTest {
    private lateinit var fixture: QuizToggleTestFixture

    @Before
    fun setUp() = runBlocking {
        fixture = QuizToggleTestFixture()
        fixture.setup()
    }

    @After
    fun tearDown() = fixture.close()

    @Test
    fun computeRecentHistoryOrdersOldToNewTruncatesToFiveAndTreatsViewedAsNotCorrect() {
        val points = listOf(
            AttemptHistoryPoint(id = 1, questionId = 10, isCorrect = false, answerViewed = false, answeredAt = 10),
            AttemptHistoryPoint(id = 2, questionId = 10, isCorrect = false, answerViewed = false, answeredAt = 20),
            AttemptHistoryPoint(id = 3, questionId = 10, isCorrect = false, answerViewed = false, answeredAt = 30),
            AttemptHistoryPoint(id = 4, questionId = 10, isCorrect = true, answerViewed = false, answeredAt = 40),
        )
        assertEquals(
            mapOf(10L to listOf(false, false, false, true)),
            computeRecentHistory(points, limit = 5),
        )

        val extended = points + listOf(
            AttemptHistoryPoint(id = 5, questionId = 10, isCorrect = true, answerViewed = true, answeredAt = 50),
            AttemptHistoryPoint(id = 6, questionId = 10, isCorrect = true, answerViewed = false, answeredAt = 60),
        )
        assertEquals(
            mapOf(10L to listOf(false, false, true, false, true)),
            computeRecentHistory(extended, limit = 5),
        )
        assertTrue(computeRecentHistory(emptyList()).isEmpty())
    }

    @Test
    fun wrongItemStateMachinePreservesMistakeReasonOnRepeatedWrong() {
        val existing = WrongItemState(
            questionId = 1, bankId = 1, wrongCount = 1, lastWrongAt = 10,
            corrected = false, pendingReview = true, mistakeReason = MistakeReason.MISREAD,
        )
        val updated = WrongItemStateMachine.onWrong(existing, questionId = 1, bankId = 1, now = 20)
        assertEquals(2, updated.wrongCount)
        assertEquals(MistakeReason.MISREAD, updated.mistakeReason)
    }

    @Test
    fun startSequenceQuizLoadsRecentHistoryAndMistakeReasonsAndPersistsUpdates() = runBlocking {
        fixture.db.questionAttemptDao().insertAll(
            listOf(
                QuestionAttemptEntity(questionId = 1, bankId = 1, mode = "SEQUENCE", answer = "A", isCorrect = false, answerViewed = false, answeredAt = 10),
                QuestionAttemptEntity(questionId = 1, bankId = 1, mode = "SEQUENCE", answer = "AC", isCorrect = true, answerViewed = false, answeredAt = 20),
            ),
        )
        fixture.db.wrongItemDao().upsert(
            WrongItemEntity(
                questionId = 1, bankId = 1, wrongCount = 1, lastWrongAt = 10,
                corrected = false, pendingReview = true, mistakeReason = MistakeReason.CARELESS.name,
            ),
        )

        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val state = fixture.viewModel.quizState.value
        assertEquals(listOf(false, true), state.recentHistory[1L])
        assertEquals(MistakeReason.CARELESS, state.mistakeReasons[1L])

        fixture.viewModel.setMistakeReason(1L, MistakeReason.CONFUSED)
        assertEquals(MistakeReason.CONFUSED, fixture.viewModel.quizState.value.mistakeReasons[1L])
        repeat(50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason == MistakeReason.CONFUSED.name) return@repeat
            Thread.sleep(20)
        }
        assertEquals(MistakeReason.CONFUSED.name, fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason)

        fixture.viewModel.setMistakeReason(1L, null)
        assertNull(fixture.viewModel.quizState.value.mistakeReasons[1L])
        repeat(50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason == null) return@repeat
            Thread.sleep(20)
        }
        assertNull(fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason)
    }

    @Test
    fun wrongFavoriteTopicFilteredAndResumeEntriesLoadRecentHistoryAndMistakeReasons() = runBlocking {
        fixture.db.questionAttemptDao().insertAll(
            listOf(
                QuestionAttemptEntity(questionId = 1, bankId = 1, mode = "SEQUENCE", answer = "A", isCorrect = false, answerViewed = false, answeredAt = 10),
                QuestionAttemptEntity(questionId = 1, bankId = 1, mode = "SEQUENCE", answer = "AC", isCorrect = true, answerViewed = false, answeredAt = 20),
            ),
        )
        fixture.db.wrongItemDao().upsert(
            WrongItemEntity(
                questionId = 1, bankId = 1, wrongCount = 1, lastWrongAt = 10,
                corrected = false, pendingReview = true, mistakeReason = MistakeReason.KNOWLEDGE_GAP.name,
            ),
        )
        fixture.db.favoriteDao().upsert(FavoriteEntity(questionId = 1L, createdAt = 30L))

        assertTrue(fixture.viewModel.startWrongQuiz(bankId = 1L).started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])

        assertTrue(fixture.viewModel.startFavoriteQuiz(bankId = 1L).started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])

        assertTrue(fixture.viewModel.startTopicQuiz(setOf(1L), QuestionType.entries.toSet(), count = 10).started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])

        assertTrue(fixture.viewModel.startWeakPointQuiz(bankId = 1L, maxCount = 10).started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])

        assertTrue(fixture.viewModel.startFilteredBankQuiz(1L, listOf(1L)).started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])

        assertTrue(fixture.viewModel.resumeLastPractice().started)
        assertEquals(listOf(false, true), fixture.viewModel.quizState.value.recentHistory[1L])
        assertEquals(MistakeReason.KNOWLEDGE_GAP, fixture.viewModel.quizState.value.mistakeReasons[1L])
    }

    @Test
    fun setMistakeReasonRightAfterWrongCommitPersistsReliably() = runBlocking {
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        // 多选题 1 正确答案为 AC，仅选 A 并提交触发答错入错题本，紧接着立刻标注错因
        fixture.viewModel.selectAnswer(1L, "A")
        fixture.viewModel.commitAnswer(1L)
        fixture.viewModel.setMistakeReason(1L, MistakeReason.MISREAD)

        repeat(50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason == MistakeReason.MISREAD.name) return@repeat
            Thread.sleep(20)
        }
        assertEquals(MistakeReason.MISREAD.name, fixture.db.wrongItemDao().getByQuestion(1L)?.mistakeReason)
    }
}
