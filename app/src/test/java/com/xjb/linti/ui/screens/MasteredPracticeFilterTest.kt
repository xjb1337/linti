package com.xjb.linti.ui.screens

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class MasteredPracticeFilterTest {
    private lateinit var fixture: QuizToggleTestFixture

    @Before
    fun setUp() = runBlocking {
        fixture = QuizToggleTestFixture()
        fixture.setup()
    }

    @After
    fun tearDown() = fixture.close()

    @Test
    fun sequenceAndTopicSkipMasteredByDefault() = runBlocking {
        fixture.container.repository.markQuestionMastered(2, 100)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val state = fixture.viewModel.quizState.value
        assertEquals(listOf(1L, 3L), state.questions.map { it.questionId })
        assertEquals(setOf(2L), state.masteredIds)

        val topic = fixture.viewModel.startTopicQuiz(
            bankIds = setOf(1),
            types = QuestionType.entries.toSet(),
            count = 3,
        )
        assertTrue(topic.started)
        assertEquals(listOf(1L, 3L), fixture.viewModel.quizState.value.questions.map { it.questionId }.sorted())
    }

    @Test
    fun disablingSkipMasteredKeepsAllQuestions() = runBlocking {
        fixture.container.quizPreferences.setSkipMasteredInPractice(false)
        fixture.container.repository.markQuestionMastered(2, 100)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        assertEquals(listOf(1L, 2L, 3L), fixture.viewModel.quizState.value.questions.map { it.questionId })
    }

    @Test
    fun toggleCurrentMasteredPersistsAndAdvances() = runBlocking {
        fixture.container.quizPreferences.setSkipMasteredInPractice(false)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        fixture.viewModel.toggleCurrentMastered()
        assertTrue(1L in fixture.viewModel.quizState.value.masteredIds)
        repeat(50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (fixture.viewModel.quizState.value.currentIndex == 1) return@repeat
            Thread.sleep(20)
        }
        assertTrue(1L in fixture.container.repository.getMasteredQuestionIds())
        assertEquals(1, fixture.viewModel.quizState.value.currentIndex)
    }

    @Test
    fun startSequenceQuizMapsSavedSourceIndexAcrossMasteredQuestions() = runBlocking {
        (4L..6L).forEach { id ->
            fixture.db.questionDao().insert(
                QuestionEntity(
                    id = id, bankId = 1, sourceNumber = "$id", type = "SINGLE", stem = "虚构题干 $id",
                    optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                    answer = "A", explanation = "", sourceFileName = "虚构来源", createdAt = id, updatedAt = id,
                ),
            )
        }
        // 全量 6 题（index 0..5），斩掉第 2、4 题（id 2、4），保存全量 index 4（id 5）
        fixture.container.repository.markQuestionMastered(2, 100)
        fixture.container.repository.markQuestionMastered(4, 100)
        fixture.container.repository.saveSequencePosition(bankId = 1, currentIndex = 4, now = 200)

        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val state = fixture.viewModel.quizState.value
        assertEquals(listOf(1L, 3L, 5L, 6L), state.questions.map { it.questionId })
        assertEquals(2, state.currentIndex)
        assertEquals(5L, state.currentQuestion?.questionId)
        assertEquals(4, state.sequenceSourceIndex())
    }

    @Test
    fun startSequenceQuizRejectsWhenAllQuestionsAreMastered() = runBlocking {
        (1L..3L).forEach { fixture.container.repository.markQuestionMastered(it, 100) }
        val result = fixture.viewModel.startSequenceQuiz(1)
        assertFalse(result.started)
        assertEquals("本题库所有题目均已斩完，可在题库详情中恢复", result.message)
    }

    @Test
    fun sequenceRoundCompleteIgnoresMasteredAnsweredQuestions() = runBlocking {
        val repo = fixture.container.repository
        repo.saveSequencePosition(bankId = 1, currentIndex = 0, now = 100)
        val roundStart = repo.getSequenceProgress(1)!!.roundStartedAt
        fixture.db.questionAttemptDao().insertAll(
            listOf(
                QuestionAttemptEntity(questionId = 1, bankId = 1, mode = "SEQUENCE", answer = "AC", isCorrect = true, answerViewed = false, answeredAt = roundStart + 1),
                QuestionAttemptEntity(questionId = 2, bankId = 1, mode = "SEQUENCE", answer = "AC", isCorrect = true, answerViewed = false, answeredAt = roundStart + 2),
            ),
        )
        repo.markQuestionMastered(1, roundStart + 3)

        // 总题 3 题，斩 1 题后剩余 2 题（id 2、3）；仅答完 id 2，不应提前判完成
        assertFalse(fixture.viewModel.sequenceRoundComplete(1))

        fixture.db.questionAttemptDao().insertAll(
            listOf(
                QuestionAttemptEntity(questionId = 3, bankId = 1, mode = "SEQUENCE", answer = "AC", isCorrect = true, answerViewed = false, answeredAt = roundStart + 4),
            ),
        )
        assertTrue(fixture.viewModel.sequenceRoundComplete(1))
    }

    @Test
    fun filterBankQuestionsMasteredReturnsOnlyMasteredIds() {
        val items = listOf(
            BankQuestionSummary(id = 1, bankId = 1, sourceNumber = "1", type = QuestionType.SINGLE, stem = "a", chapterId = null, chapterName = null, needsReview = false, isAnswered = false, isWrongPending = false, isFavorite = false),
            BankQuestionSummary(id = 2, bankId = 1, sourceNumber = "2", type = QuestionType.SINGLE, stem = "b", chapterId = null, chapterName = null, needsReview = false, isAnswered = true, isWrongPending = false, isFavorite = false),
        )
        assertEquals(listOf(2L), filterBankQuestions(items, BankQuestionFilter.MASTERED, setOf(2L)).map { it.id })
    }
}
