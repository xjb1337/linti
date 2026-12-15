package com.xjb.linti.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class Phase1PolishUiTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf("linti_secure_settings", "linti_settings").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setFontScale(FontScale.STANDARD)
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.SYSTEM)
        fixture.container.practiceSessionStore.clear()
    }

    @After fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.container.quizPreferences.setFontScale(FontScale.STANDARD)
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.SYSTEM)
        fixture.container.practiceSessionStore.clear()
        fixture.close()
    }

    @Test fun formatAiServiceSubtitleCoversAllProvidersAndUrls() {
        assertEquals("未配置", formatAiServiceSubtitle(SettingsSnapshot(hasApiKey = false)))
        assertEquals(
            "DeepSeek · deepseek-flash + OCR",
            formatAiServiceSubtitle(SettingsSnapshot(provider = AiProvider.DEEPSEEK, hasApiKey = true)),
        )
        assertEquals(
            "DeepSeek · deepseek-chat + OCR",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.DEEPSEEK,
                    hasApiKey = true,
                    baseUrl = "https://api.deepseek.com/v1",
                    model = "deepseek-chat",
                ),
            ),
        )
        assertEquals(
            "DeepSeek · gpt-4o-mini",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.DEEPSEEK,
                    hasApiKey = true,
                    baseUrl = "https://proxy.example.com/v1",
                ),
            ),
        )
        assertEquals(
            "OpenAI 兼容 · gpt-4o-mini",
            formatAiServiceSubtitle(SettingsSnapshot(provider = AiProvider.OPENAI_COMPATIBLE, hasApiKey = true)),
        )
        assertEquals(
            "OpenAI 兼容 · qwen-plus",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.OPENAI_COMPATIBLE,
                    hasApiKey = true,
                    baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                    model = "qwen-plus",
                ),
            ),
        )
        assertEquals(
            "自定义 · my-model",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.CUSTOM,
                    hasApiKey = true,
                    baseUrl = "https://llm.example.com/v1",
                    model = "my-model",
                ),
            ),
        )
    }

    @Test fun settingsScreenReflectsConfiguredOpenAiModelAndFontScale() {
        compose.runOnIdle {
            fixture.viewModel.saveAiSettings(
                provider = AiProvider.OPENAI_COMPATIBLE,
                apiKey = "sk-test-1234",
                baseUrl = "https://api.openai.com/v1",
                model = "gpt-4o-mini",
            )
        }
        compose.setContent {
            if (rendering) LintiTheme { Surface(Modifier.fillMaxSize()) { SettingsScreen(fixture.viewModel) } }
        }
        compose.onNodeWithText("OpenAI 兼容 · gpt-4o-mini").assertIsDisplayed()
        compose.onNodeWithText("跟随系统 · 默认 · 标准字号").assertIsDisplayed()
    }

    @Test fun appearanceScreenShowsLivePreviewAndPersistsFontScale() {
        compose.setContent {
            if (rendering) LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-preview-card").assertIsDisplayed()
        compose.onNodeWithTag("appearance-font-large").performClick()
        compose.runOnIdle {
            assertEquals(FontScale.LARGE, fixture.container.quizPreferences.fontScale.value)
        }
        compose.onNodeWithTag("appearance-font-large").assertIsSelected()
    }

    @Test fun banksImportHubCollapsesFormatPillsByDefault() {
        compose.setContent {
            if (rendering) LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    BanksScreen(
                        viewModel = fixture.viewModel,
                        onOpenBank = {},
                        onQuiz = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("banks-import-trigger").performClick()
        assertTrue(compose.onAllNodesWithText("Word").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("toggle-format-pills").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Word").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Word").assertExists()
        compose.onNodeWithText("PDF").assertExists()
    }

    @Test fun practiceHubResumesActiveTopicSession() {
        runBlocking {
            assertTrue(fixture.viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
            fixture.viewModel.goToQuestion(1)
            fixture.viewModel.leaveQuiz()
        }
        var navigatedToQuiz = false
        compose.setContent {
            if (rendering) LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    PracticeHubScreen(
                        viewModel = fixture.viewModel,
                        onOpenBank = {},
                        onOpenHome = {},
                        onQuiz = { navigatedToQuiz = true },
                        onExamSetup = {},
                        onTopicPractice = {},
                        onExamHistory = {},
                        onWrongBook = {},
                        onFavorites = {},
                        onFlashcards = {},
                        onRecite = {},
                    )
                }
            }
        }
        compose.onNodeWithText("继续上次练习").assertIsDisplayed()
        compose.onNodeWithText("专项练习 · 第 2/3 题").assertIsDisplayed()
        compose.onNodeWithText("继续练习").performClick()
        compose.waitUntil(5_000) { navigatedToQuiz }
        assertTrue(fixture.viewModel.quizState.value.active)
        assertEquals(PracticeMode.TOPIC, fixture.viewModel.quizState.value.mode)
        assertEquals(1, fixture.viewModel.quizState.value.currentIndex)
    }
}
