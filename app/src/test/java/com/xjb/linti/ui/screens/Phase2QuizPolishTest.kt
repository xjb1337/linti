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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.viewModelScope
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.explanation.AiExplanationClient
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.FakeExplanationSettings
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LocalAiExplanationSettings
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
class Phase2QuizPolishTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before fun setup() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
        fixture.container.quizPreferences.setAutoNextDelayMs(600L)
        fixture.container.quizPreferences.setAutoNextOnCorrect(false)
    }

    @After fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
        fixture.container.quizPreferences.setAutoNextDelayMs(600L)
        fixture.close()
        Dispatchers.resetMain()
    }

    @Test fun quizScreenSupportsBottomConfirmMarkdownSaveNoteAndSettings() = runBlocking {
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 99L,
                bankId = 1L,
                sourceNumber = "4",
                type = "ESSAY",
                stem = "虚构简答题干",
                optionsJson = "[]",
                answer = "虚构参考要点",
                explanation = "虚构简答原解析",
                sourceFileName = "虚构来源",
                createdAt = 4L,
                updatedAt = 4L,
            ),
        )
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fakeClient = object : AiExplanationClient {
            override suspend fun explain(question: Question, config: AiExplanationConfig): String =
                "### 核心结论\n- **要点一**：虚构分析内容"
        }
        fixture.viewModel.viewModelScope.cancel()
        fixture.viewModel = LintiViewModel(
            app,
            fixture.container,
            clock = QuizClock { 1_000_000L },
            aiExplanationRepository = AiExplanationRepository(fixture.db, FakeExplanationSettings(), fakeClient),
        )
        fixture.startPractice()

        compose.setContent {
            if (rendering) LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                CompositionLocalProvider(LocalAiExplanationSettings provides {}) {
                    Surface(Modifier.fillMaxSize()) { QuizScreen(fixture.viewModel, onBack = {}, onAnswerSheet = {}) }
                }
            }
        }

        // 1. 练习模式多选吸底确认按钮
        compose.onNodeWithTag("quiz-bottom-confirm").assertIsDisplayed()
        compose.onAllNodesWithText("虚构选项甲").onFirst().performClick()
        compose.onAllNodesWithText("虚构选项丙").onFirst().performClick()
        compose.onNodeWithTag("quiz-bottom-confirm").performClick()
        compose.waitUntil(5_000) { 1L in fixture.viewModel.quizState.value.committedIds }
        compose.onNodeWithTag("quiz-bottom-confirm").assertDoesNotExist()

        // 2. 生成 Markdown AI 解析并一键存入笔记，顶栏出现笔记标记
        compose.onNodeWithTag("ai-explanation-generate").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("ai-explanation-save-note").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("核心结论").assertExists()
        assertTrue(compose.onAllNodesWithText("**要点一**", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("ai-explanation-save-note").performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-note-indicator", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("笔记（已有内容）").assertExists()
        assertTrue(fixture.viewModel.loadNote(1L).contains("要点一"))

        // 3. 切到简答题并看参考答案后，正常展示原解析和 AI 解析入口
        compose.runOnIdle { fixture.viewModel.goToQuestion(3) }
        compose.waitUntil(5_000) { fixture.viewModel.quizState.value.currentQuestion?.questionId == 99L }
        compose.onNodeWithText("看参考答案").performScrollTo().performClick()
        compose.onNodeWithText("虚构简答原解析").assertExists()
        compose.onNodeWithTag("ai-explanation-generate").assertExists()

        // 4. 打开答题设置并调整选项乱序与自动跳题延迟
        compose.runOnIdle { fixture.container.quizPreferences.setAutoNextOnCorrect(true) }
        compose.onNodeWithContentDescription("更多设置").performClick()
        compose.onNodeWithTag("quiz-setting-shuffle-options").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("quiz-setting-auto-next-1200").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertTrue(fixture.container.quizPreferences.shufflePracticeOptions.value)
            assertEquals(1200L, fixture.container.quizPreferences.autoNextDelayMs.value)
        }
        compose.onNodeWithTag("quiz-setting-auto-next-1200").assertIsSelected()
        Unit
    }
}
