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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.FontScale
import com.xjb.linti.ui.nav.Routes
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
class SettingsAppearanceContentTest {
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
    }

    @After fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.container.quizPreferences.setFontScale(FontScale.STANDARD)
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.SYSTEM)
        fixture.close()
    }

    @Test fun appearanceScreenSavesModeAndFontScaleWithLivePreview() {
        compose.setContent {
            if (rendering) LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-preview-card").assertIsDisplayed()
        compose.onNodeWithTag("appearance-font-large").performClick()
        compose.runOnIdle { assertEquals(FontScale.LARGE, fixture.container.quizPreferences.fontScale.value) }
        compose.onNodeWithTag("appearance-font-large").assertIsSelected()

        compose.onNodeWithText("显示模式").performClick()
        compose.onNodeWithText("深色").assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(AppearanceMode.DARK, fixture.container.quizPreferences.appearanceMode.value) }
        compose.onNodeWithText("深色").assertIsDisplayed()
    }

    @Test fun settingsScreenReflectsConfiguredAiSubtitleAndNavigatesToStats() {
        compose.runOnIdle {
            fixture.viewModel.saveAiSettings(
                provider = AiProvider.OPENAI_COMPATIBLE,
                apiKey = "sk-test-1234",
                baseUrl = "https://api.openai.com/v1",
                model = "gpt-4o-mini",
            )
        }
        var navigatedRoute: String? = null
        compose.setContent {
            if (rendering) LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    SettingsScreen(fixture.viewModel, onNavigate = { navigatedRoute = it })
                }
            }
        }
        compose.onNodeWithText("OpenAI 兼容 · gpt-4o-mini").assertIsDisplayed()
        compose.onNodeWithText("跟随系统 · 默认 · 标准字号").assertIsDisplayed()
        compose.onNodeWithTag("settings-stats-card").assertIsDisplayed().performClick()
        assertEquals(Routes.SettingsStats, navigatedRoute)
    }
}
