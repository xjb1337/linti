package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.components.QuizAnswerSheetModalContent
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class AnswerSheetGroupingUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before fun setup() = runBlocking {
        fixture = QuizToggleTestFixture().also { it.setup() }
    }

    @After fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.close()
    }

    private fun sampleQuestion(id: Long, type: QuestionType) = QuizQuestion(
        questionId = id,
        bankId = 1L,
        sourceNumber = id.toString(),
        type = type,
        stem = "题干 $id",
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        correctAnswer = "A",
        explanation = "解析 $id",
    )

    @Test
    fun modalDisplaysTypeSectionsInOrderSkipsEmptyAndJumpsToRealIndex() {
        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(
                sampleQuestion(10L, QuestionType.ESSAY),   // index 0 -> #1
                sampleQuestion(11L, QuestionType.SINGLE),  // index 1 -> #2
                sampleQuestion(12L, QuestionType.JUDGE),   // index 2 -> #3
                sampleQuestion(13L, QuestionType.SINGLE),  // index 3 -> #4
            ),
            currentIndex = 1,
        )
        val jumped = mutableListOf<Int>()

        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        QuizAnswerSheetModalContent(
                            quiz = quiz,
                            outcomeProvider = { QuestionOutcome.UNANSWERED },
                            isSubmitting = false,
                            onSelectQuestion = { jumped += it },
                            onSubmitExam = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        // 显示存在的题型分组，隐藏空分组（多选题、填空题）
        compose.onNodeWithTag("answer-sheet-section-SINGLE").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-JUDGE").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-ESSAY").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-MULTI").assertDoesNotExist()
        compose.onNodeWithTag("answer-sheet-section-FILL").assertDoesNotExist()

        compose.onNodeWithText("单选题").assertIsDisplayed()
        compose.onNodeWithText("2 题").assertIsDisplayed()
        compose.onNodeWithText("判断题").assertIsDisplayed()
        compose.onNodeWithText("简答题").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText("1 题").fetchSemanticsNodes().size)

        // 点击题号跳转到真实原始 index
        compose.onNodeWithTag("answer-sheet-cell-4").performClick()
        compose.onNodeWithTag("answer-sheet-cell-1").performClick()
        assertEquals(listOf(3, 0), jumped)
    }

    @Test
    fun modalFiltersHideEmptySectionsAndUpdateCounts() {
        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(
                sampleQuestion(10L, QuestionType.ESSAY),   // index 0 -> #1 未做
                sampleQuestion(11L, QuestionType.SINGLE),  // index 1 -> #2 错题
                sampleQuestion(12L, QuestionType.JUDGE),   // index 2 -> #3 答对
                sampleQuestion(13L, QuestionType.SINGLE),  // index 3 -> #4 未做
            ),
            answers = mapOf(11L to "B", 12L to "A"),
            committedIds = setOf(11L, 12L),
            currentIndex = 0,
        )
        val outcomes = mapOf(
            10L to QuestionOutcome.UNANSWERED,
            11L to QuestionOutcome.WRONG,
            12L to QuestionOutcome.CORRECT,
            13L to QuestionOutcome.UNANSWERED,
        )

        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        QuizAnswerSheetModalContent(
                            quiz = quiz,
                            outcomeProvider = { outcomes[it] ?: QuestionOutcome.UNANSWERED },
                            isSubmitting = false,
                            onSelectQuestion = {},
                            onSubmitExam = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        // 切换到「错题」：仅保留单选题（1 题）与题号 2
        compose.onNodeWithTag("answer-sheet-filter-WRONG").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("answer-sheet-section-SINGLE").assertIsDisplayed()
        compose.onNodeWithText("1 题").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-cell-2").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-JUDGE").assertDoesNotExist()
        compose.onNodeWithTag("answer-sheet-section-ESSAY").assertDoesNotExist()

        // 切换到「未做」：显示单选题（1 题）与简答题（1 题），隐藏判断题
        compose.onNodeWithTag("answer-sheet-filter-UNANSWERED").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("answer-sheet-section-SINGLE").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-ESSAY").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-JUDGE").assertDoesNotExist()
        compose.onNodeWithTag("answer-sheet-cell-4").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-cell-1").assertIsDisplayed()

        // 切换到「已标星」（0 题）：显示空状态
        compose.onNodeWithTag("answer-sheet-filter-FLAGGED").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("answer-sheet-empty").assertIsDisplayed()
        compose.onNodeWithText("暂无已标星题目").assertIsDisplayed()
    }

    @Test
    fun fullScreenAnswerSheetDisplaysGroupedSectionsAndJumpsToRealIndex() = runBlocking {
        fixture.db.questionBankDao().insert(QuestionBankEntity(id = 2, name = "混合题型库", createdAt = 1, updatedAt = 1))
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 201, bankId = 2, sourceNumber = "1", type = "JUDGE", stem = "判断题 1",
                optionsJson = "[]", answer = "true", explanation = "", sourceFileName = "mix", createdAt = 1, updatedAt = 1,
            ),
        )
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 202, bankId = 2, sourceNumber = "2", type = "SINGLE", stem = "单选题 2",
                optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                answer = "A", explanation = "", sourceFileName = "mix", createdAt = 2, updatedAt = 2,
            ),
        )
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 203, bankId = 2, sourceNumber = "3", type = "FILL", stem = "填空题 3",
                optionsJson = "[]", answer = "答案", explanation = "", sourceFileName = "mix", createdAt = 3, updatedAt = 3,
            ),
        )
        val started = fixture.viewModel.startSequenceQuiz(2)
        assertEquals(true, started.started)
        var backCalled = false

        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        AnswerSheetScreen(
                            viewModel = fixture.viewModel,
                            onBack = { backCalled = true },
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("answer-sheet-section-SINGLE").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-JUDGE").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-FILL").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-section-MULTI").assertDoesNotExist()
        compose.onNodeWithTag("answer-sheet-section-ESSAY").assertDoesNotExist()

        // 第 3 题为填空题（index = 2），点击跳转至真实 index 2 并返回
        compose.onNodeWithTag("answer-sheet-cell-3").performClick()
        compose.waitUntil(5_000) { fixture.viewModel.quizState.value.currentIndex == 2 && backCalled }
        assertEquals(2, fixture.viewModel.quizState.value.currentIndex)
    }
}
