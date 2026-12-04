package com.xjb.linti.ui.screens

import android.app.Application
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.OptionShuffler
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizSession
import com.xjb.linti.ui.components.parseInlineMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class Phase2QuizLogicTest {
    private lateinit var fixture: QuizToggleTestFixture

    @Before fun setup() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
    }

    @After fun close() {
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
        fixture.close()
        Dispatchers.resetMain()
    }

    @Test fun parseInlineMarkdownFormatsBoldItalicCodeAndKeepsUnclosedMarkers() {
        val parsed = parseInlineMarkdown("重点**记忆**与*斜体*以及`code`，保留*未闭合")
        assertEquals("重点记忆与斜体以及code，保留*未闭合", parsed.text)
        assertTrue(parsed.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold && parsed.text.substring(it.start, it.end) == "记忆" })
        assertTrue(parsed.spanStyles.any { it.item.fontStyle == FontStyle.Italic && parsed.text.substring(it.start, it.end) == "斜体" })
        assertTrue(parsed.spanStyles.any { parsed.text.substring(it.start, it.end) == "code" })
    }

    @Test fun optionShufflerIsDeterministicAndRoundTripsAnswersAccurately() {
        val multi = Question(
            id = 42L,
            bankId = 1L,
            type = QuestionType.MULTI,
            stem = "多选测试",
            options = listOf(
                QuestionOption("A", "选项一"),
                QuestionOption("B", "选项二"),
                QuestionOption("C", "选项三"),
                QuestionOption("D", "选项四"),
            ),
            answer = "BD",
            sourceFileName = "测试",
        )
        val first = OptionShuffler.shuffleDeterministic(multi, 1.0, seed = 7L)
        val second = OptionShuffler.shuffleDeterministic(multi, 1.0, seed = 7L)
        assertEquals(first.options, second.options)
        assertEquals(first.correctAnswer, second.correctAnswer)
        assertEquals(first.labelMap, second.labelMap)

        val mapped = OptionShuffler.mapOriginalAnswerToShuffled("BD", first.labelMap)
        assertEquals(first.correctAnswer, mapped)
        assertEquals("BD", QuizSession.mapAnswerToOriginal(mapped, first.labelMap))
        assertEquals(
            QuestionOutcome.CORRECT,
            Grader.gradeQuestion(first, mapped, MultiSelectRule.LESS_NO_SCORE).outcome,
        )

        val judge = Question(id = 43L, bankId = 1L, type = QuestionType.JUDGE, stem = "判断", answer = "true", sourceFileName = "测试")
        val judgeQuiz = OptionShuffler.shuffleDeterministic(judge, 1.0, seed = 7L)
        assertTrue(judgeQuiz.labelMap.isEmpty())
    }

    @Test fun practiceOptionShufflingStoresOriginalLabelsAndRestoresPrefill() = runBlocking {
        fixture.container.quizPreferences.setShufflePracticeOptions(true)
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val q1 = fixture.viewModel.quizState.value.questions.first()
        val shuffledCorrect = q1.correctAnswer
        shuffledCorrect.forEach { ch ->
            fixture.viewModel.selectAnswer(1L, ch.toString())
        }
        fixture.viewModel.commitAnswer(1L)
        withTimeout(5_000) {
            while (fixture.db.questionAttemptDao().getAll().isEmpty()) delay(10)
        }
        val storedAttempt = fixture.db.questionAttemptDao().getAll().single()
        assertEquals("AC", storedAttempt.answer)
        assertTrue(storedAttempt.isCorrect)

        fixture.viewModel.leaveQuiz()
        assertTrue(fixture.viewModel.startSequenceQuiz(1).started)
        val restartedQ1 = fixture.viewModel.quizState.value.questions.first()
        assertEquals(
            restartedQ1.correctAnswer,
            fixture.viewModel.quizState.value.answers[1L],
        )
    }
}
