package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class FlashcardScheduleContentTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun completionShowsNextDueTextAfterThreeTierRating() {
        var rated: FlashcardRating? = null
        compose.setContent {
            var show by remember { mutableStateOf(false) }
            var finished by remember { mutableStateOf(false) }
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    FlashcardStudyContent(
                        questions = if (finished) emptyList() else listOf(fakeQuestion()),
                        index = 0,
                        dueCount = if (finished) 0 else 1,
                        all = false,
                        loading = false,
                        nextDueText = "2026-06-02 10:00",
                        showAnswer = show,
                        fuzzyDays = 1,
                        rememberedDays = 4,
                        saving = false,
                        banks = emptyList(),
                        selectedBankId = null,
                        onBankFilterChange = {},
                        canUndo = false,
                        onUndo = {},
                        fontScale = FontScale.STANDARD,
                        onBack = {},
                        onModeChange = {},
                        onToggleAnswer = { show = !show },
                        onPrevious = {},
                        onNext = {},
                        onRate = { rated = it; show = false; finished = true },
                    )
                }
            }
        }
        compose.onNodeWithText("待复习 1").assertExists()
        compose.onNodeWithTag("flashcard-flip-button").performClick()
        compose.onNodeWithTag("flashcard-remembered").performClick()
        assertEquals(FlashcardRating.REMEMBERED, rated)
        compose.onNodeWithText("今天复习完了").assertExists()
        compose.onNodeWithText("下次到期：2026-06-02 10:00").assertExists()
    }

    @Test
    fun completionWithoutDueTimeAndDailySetting() {
        var selected: Int? = 20
        compose.setContent {
            var limit by remember { mutableStateOf<Int?>(20) }
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Column {
                    DailyNewCardsSettingsContent(limit) { limit = it; selected = it }
                    FlashcardStudyContent(
                        questions = emptyList(),
                        index = 0,
                        dueCount = 0,
                        all = false,
                        loading = false,
                        nextDueText = null,
                        showAnswer = false,
                        fuzzyDays = 1,
                        rememberedDays = 1,
                        saving = false,
                        banks = emptyList(),
                        selectedBankId = null,
                        onBankFilterChange = {},
                        canUndo = false,
                        onUndo = {},
                        fontScale = FontScale.STANDARD,
                        onBack = {},
                        onModeChange = {},
                        onToggleAnswer = {},
                        onPrevious = {},
                        onNext = {},
                        onRate = {},
                    )
                }
            }
        }
        compose.onNodeWithText("每日新卡").assertExists()
        listOf("10", "20", "50", "不限").forEach { compose.onNodeWithText(it).assertExists() }
        compose.onNodeWithText("不限").performClick()
        assertNull(selected)
        compose.onNodeWithText("今天复习完了").assertExists()
        compose.onAllNodesWithText("下次到期", substring = true).assertCountEquals(0)
    }

    private fun fakeQuestion() = Question(
        id = 1,
        bankId = 1,
        stem = "虚构题面",
        options = listOf(QuestionOption("A", "虚构选项甲"), QuestionOption("B", "虚构选项乙")),
        answer = "A",
        explanation = "虚构解析",
    )
}
