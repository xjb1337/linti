package com.xjb.linti.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.explanation.AiExplanationClient
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.AiFollowUpTurn
import com.xjb.linti.data.explanation.FakeExplanationSettings
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.ui.AiFollowUpCoordinator
import com.xjb.linti.ui.AiFollowUpPreset
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LocalAiExplanationSettings
import com.xjb.linti.ui.components.LocalAiFollowUpCoordinator
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class QuizUxUpgradeTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private lateinit var aiRepo: AiExplanationRepository
    private lateinit var followUpCoordinator: AiFollowUpCoordinator
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        fixture = QuizToggleTestFixture().also { it.setup(createViewModel = false) }
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
        fixture.container.quizPreferences.setAutoNextOnCorrect(false)
        val fakeClient = object : AiExplanationClient {
            override suspend fun explain(question: Question, config: AiExplanationConfig): String =
                "基础 AI 解析内容"

            override suspend fun askFollowUp(
                question: Question,
                baseExplanation: String?,
                history: List<AiFollowUpTurn>,
                userQuestion: String,
                config: AiExplanationConfig,
            ): String = "追问回复（第 ${history.size / 2 + 1} 轮）：$userQuestion"
        }
        aiRepo = AiExplanationRepository(fixture.db, FakeExplanationSettings(), fakeClient)
        fixture.viewModel = LintiViewModel(
            ApplicationProvider.getApplicationContext(),
            fixture.container,
            clock = QuizClock { 2_000_000L },
            aiExplanationRepository = aiRepo,
        )
        followUpCoordinator = AiFollowUpCoordinator(fixture.viewModel.viewModelScope, aiRepo)
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.close()
        Dispatchers.resetMain()
    }

    @Test
    fun modalAnswerSheetEyeCareEliminationNoteAndFollowUpWorkEndToEnd() = runBlocking {
        fixture.startPractice()
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    CompositionLocalProvider(
                        LocalAiExplanationSettings provides {},
                        LocalAiFollowUpCoordinator provides followUpCoordinator,
                    ) {
                        Surface(Modifier.fillMaxSize()) {
                            QuizScreen(
                                viewModel = fixture.viewModel,
                                onBack = {},
                            )
                        }
                    }
                }
            }
        }

        // 1. 选项排除法：长按选项 -> 出现已排除语义 -> 点击选中自动取消排除
        compose.onAllNodesWithContentDescription("B，虚构选项乙").onFirst()
            .performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithContentDescription("B，虚构选项乙，已排除").assertExists()
        compose.onAllNodesWithText("虚构选项乙").onFirst().performClick()
        compose.onNodeWithContentDescription("B，虚构选项乙，已选").assertExists()

        // 2. 底部抽屉式答题卡：打开、筛选、跳转题号
        compose.onNodeWithTag("quiz-answer-sheet-button").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-answer-sheet-modal").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("answer-sheet-filter-UNANSWERED").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("answer-sheet-cell-2").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { fixture.viewModel.quizState.value.currentIndex == 1 }

        // 3. 提交本题触发 AI 解析与多轮追问 + 一键存入笔记
        compose.runOnIdle {
            fixture.viewModel.selectAnswer(2L, "A")
            fixture.viewModel.selectAnswer(2L, "C")
            fixture.viewModel.commitAnswer(2L)
        }
        compose.waitUntil(5_000) { 2L in fixture.viewModel.quizState.value.committedIds }
        compose.onNodeWithTag("ai-explanation-generate").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("ai-followup-panel").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("ai-followup-preset-${AiFollowUpPreset.ELIMINATE_OPTIONS.name}")
            .performScrollTo()
            .performClick()
        compose.waitUntil(10_000) {
            followUpCoordinator.stateFor(2L).messages.size == 2
        }
        val assistantMsg = followUpCoordinator.stateFor(2L).messages.last()
        compose.onNodeWithTag("ai-followup-save-note-${assistantMsg.id}")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            runBlocking { fixture.viewModel.loadNote(2L).contains("追问回复（第 1 轮）") }
        }

        // 自定义第二轮追问
        compose.onNodeWithTag("ai-followup-input").performScrollTo().performTextInput("口诀怎么记？")
        compose.onNodeWithTag("ai-followup-send").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            followUpCoordinator.stateFor(2L).messages.size == 4
        }

        // 4. QuizNoteSheet 快捷标签插入与保存（笔记入口已收纳至更多设置）
        compose.onNodeWithTag("quiz-note-indicator", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("更多设置").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-note-toggle").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("quiz-note-toggle")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-note-sheet").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("note-quick-tag-#易混点").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("quiz-note-save").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            runBlocking { fixture.viewModel.loadNote(2L).contains("#易混点") }
        }
        assertTrue(fixture.viewModel.loadNote(2L).contains("#易混点"))
        assertEquals(4, followUpCoordinator.stateFor(2L).messages.size)
    }

    @Test
    fun practiceBottomConfirmAndQuizSettingsPersist() = runBlocking {
        fixture.startPractice()
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        QuizScreen(viewModel = fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("quiz-bottom-confirm").assertIsDisplayed()
        compose.onAllNodesWithText("虚构选项甲").onFirst().performClick()
        compose.onAllNodesWithText("虚构选项丙").onFirst().performClick()
        compose.onNodeWithTag("quiz-bottom-confirm").performClick()
        compose.waitUntil(5_000) { 1L in fixture.viewModel.quizState.value.committedIds }
        compose.onNodeWithTag("quiz-bottom-confirm").assertDoesNotExist()

        compose.runOnIdle { fixture.container.quizPreferences.setAutoNextOnCorrect(true) }
        compose.onNodeWithContentDescription("更多设置").performClick()
        compose.onNodeWithTag("quiz-setting-shuffle-options").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("quiz-setting-auto-next-1200").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertTrue(fixture.container.quizPreferences.shufflePracticeOptions.value)
            assertEquals(1200L, fixture.container.quizPreferences.autoNextDelayMs.value)
        }
    }

    @Test
    fun examModalAnswerSheetShowsSubmitButton() = runBlocking {
        fixture.startExam()
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        QuizScreen(viewModel = fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("quiz-bottom-confirm").assertDoesNotExist()
        compose.onNodeWithTag("quiz-answer-sheet-button").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-answer-sheet-modal").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("answer-sheet-filter-EXAM_UNANSWERED").assertIsDisplayed()
        compose.onNodeWithTag("answer-sheet-submit-exam").assertIsDisplayed()
        Unit
    }

    @Test
    fun examImmediateGradingPinsBottomConfirmButton() = runBlocking {
        val result = fixture.viewModel.startExam(
            1,
            ExamConfig(
                multiCount = 1,
                durationMinutes = 30,
                passScore = 0.0,
                showAnswerAfterAnswer = true,
            ),
        )
        assertTrue(result.started)
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        QuizScreen(viewModel = fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("quiz-bottom-confirm").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithText("确认答案").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("虚构选项甲").onFirst().performClick()
        compose.onAllNodesWithText("虚构选项丙").onFirst().performClick()
        compose.onNodeWithTag("quiz-bottom-confirm").performClick()
        compose.waitUntil(5_000) { fixture.viewModel.quizState.value.committedIds.isNotEmpty() }
        compose.onNodeWithTag("quiz-bottom-confirm").assertDoesNotExist()
    }
}
