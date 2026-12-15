package com.xjb.linti.ui.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LintiProgressRingTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun progressRingDisplaysCenterTextSubtextAndAccessibilityDescription() {
        compose.setContent {
            LintiTheme(eyeCarePaper = true) {
                LintiProgressRing(
                    progress = 0.68f,
                    centerText = "68%",
                    centerSubtext = "已刷",
                    progressDescription = "当前题库进度 68%",
                )
            }
        }
        compose.onNodeWithContentDescription("当前题库进度 68%").assertIsDisplayed()
        compose.onNodeWithText("68%", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("已刷", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun progressRingClampsOutOfRangeValuesSafely() {
        compose.setContent {
            LintiTheme {
                LintiProgressRing(progress = 1.5f, centerText = "100%")
            }
        }
        compose.onNodeWithText("100%").assertIsDisplayed()
    }
}
