package com.xjb.linti.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class AppearanceEyeCareSwitchTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.LIGHT)
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.container.quizPreferences.setEyeCarePaperMode(false)
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.SYSTEM)
        fixture.close()
    }

    @Test
    fun standaloneEyeCareSwitchTogglesPreferencesAndPreview() {
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        AppearanceSettingsScreen(fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("appearance-eye-care-switch").assertIsDisplayed().assertIsOff()
        compose.onNodeWithTag("appearance-eye-care-switch").performClick()
        compose.onNodeWithTag("appearance-eye-care-switch").assertIsOn()
        compose.onNodeWithText("护眼纸张").assertIsDisplayed()
        compose.runOnIdle {
            val context = ApplicationProvider.getApplicationContext<Context>()
            assertTrue(QuizPreferences(context).eyeCarePaperMode.value)
        }
    }

    @Test
    fun boundEyeCareSwitchDelegatesToCallback() {
        var eyeCare by mutableStateOf(false)
        compose.setContent {
            if (rendering) {
                LintiTheme(eyeCarePaper = eyeCare) {
                    Surface(Modifier.fillMaxSize()) {
                        AppearanceSettingsScreen(
                            viewModel = fixture.viewModel,
                            onBack = {},
                            eyeCarePaper = eyeCare,
                            onEyeCarePaperChange = { eyeCare = it },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("appearance-eye-care-switch").assertIsOff().performClick()
        compose.runOnIdle { assertTrue(eyeCare) }
        compose.onNodeWithTag("appearance-eye-care-switch").assertIsOn().performClick()
        compose.runOnIdle { assertFalse(eyeCare) }
    }
}
