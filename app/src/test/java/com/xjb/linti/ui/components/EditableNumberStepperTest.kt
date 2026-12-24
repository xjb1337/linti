package com.xjb.linti.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class EditableNumberStepperTest {
    @get:Rule val compose = createComposeRule()

    @Test fun supportsDirectTypingEmptyFallbackAndClampOnDone() {
        var value by mutableIntStateOf(5)
        var lastClamp by mutableStateOf<Pair<Int, Int>?>(null)
        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Column {
                    EditableNumberStepper(
                        value = value,
                        min = 0,
                        max = 200,
                        onValueChange = { value = it },
                        onClamped = { req, clamped -> lastClamp = req to clamped },
                        minusTag = "minus",
                        valueTag = "value",
                        plusTag = "plus",
                    )
                    Button(onClick = {}) { Text("other") }
                }
            }
        }

        // Direct typing updates live when in range
        compose.onNodeWithTag("value").performClick()
        compose.onNodeWithTag("value").performTextClearance()
        compose.onNodeWithTag("value").performTextInput("35")
        compose.waitForIdle()
        assertEquals(35, value)

        // Temporary empty allowed; Done falls back to min (0)
        compose.onNodeWithTag("value").performTextClearance()
        compose.waitForIdle()
        assertEquals(35, value)
        compose.onNodeWithTag("value").performImeAction()
        compose.waitForIdle()
        assertEquals(0, value)

        // Exceeding max clamps on Done and invokes onClamped
        compose.onNodeWithTag("value").performClick()
        compose.onNodeWithTag("value").performTextClearance()
        compose.onNodeWithTag("value").performTextInput("999")
        compose.onNodeWithTag("value").performImeAction()
        compose.waitForIdle()
        assertEquals(200, value)
        assertEquals(999 to 200, lastClamp)

        // Stepper buttons still work normally
        compose.onNodeWithTag("minus").performClick()
        compose.waitForIdle()
        assertEquals(199, value)
    }
}
