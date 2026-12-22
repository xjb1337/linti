package com.xjb.linti.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class Phase1UiPerfTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() = runBlocking {
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.close()
    }

    @Test
    fun quizStateMaintainsQuestionIndexAndIncrementalOutcomes() = runBlocking {
        fixture.startPractice()
        val initial = fixture.viewModel.quizState.value
        assertEquals(initial.questions.size, initial.questionById.size)
        assertTrue(initial.outcomesByQuestionId.isEmpty())

        fixture.viewModel.selectAnswer(2L, "A")
        fixture.viewModel.selectAnswer(2L, "C")
        fixture.viewModel.commitAnswer(2L)
        val afterCommit = fixture.viewModel.quizState.value
        val expected = fixture.viewModel.outcomeFor(2L)
        assertEquals(expected, afterCommit.outcomesByQuestionId[2L])
        assertTrue(expected == QuestionOutcome.CORRECT || expected == QuestionOutcome.WRONG)

        fixture.viewModel.retryQuestion(2L)
        val afterRetry = fixture.viewModel.quizState.value
        assertNull(afterRetry.outcomesByQuestionId[2L])
    }

    @Test
    fun aiServiceSettingsWarningMatchesPlaintextFallbackState() {
        val expectWarning = fixture.viewModel.plaintextFallbackState.value
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        AiServiceSettingsScreen(fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        val node = compose.onNodeWithTag("plaintext-fallback-warning")
        if (expectWarning) {
            node.assertIsDisplayed()
        } else {
            node.assertDoesNotExist()
        }
    }

    @Test
    fun ocrSettingsWarningMatchesPlaintextFallbackState() {
        val expectWarning = fixture.viewModel.plaintextFallbackState.value
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        OcrSettingsScreen(fixture.viewModel, onBack = {})
                    }
                }
            }
        }
        val node = compose.onNodeWithTag("plaintext-fallback-warning")
        if (expectWarning) {
            node.assertIsDisplayed()
        } else {
            node.assertDoesNotExist()
        }
    }
}
