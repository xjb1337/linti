package com.xjb.linti.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.TabTransitionStyle
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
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
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class AppearanceSettingsM1Test {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: QuizToggleTestFixture

    @Before
    fun setup() = runBlocking {
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        fixture = QuizToggleTestFixture().also { it.setup() }
    }

    @After
    fun close() {
        fixture.close()
    }

    @Test
    fun m1ColorAndNavigationControlsUpdatePreferences() {
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-preview-card").assertIsDisplayed()
        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-color-dynamic"))
        compose.onNodeWithTag("appearance-color-dynamic").performClick()
        compose.waitForIdle()
        assertEquals(ThemeColorSource.DYNAMIC, fixture.container.quizPreferences.appearanceConfig.value.colorSource)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-color-cobalt"))
        compose.onNodeWithTag("appearance-color-cobalt").performClick()
        compose.waitForIdle()
        assertEquals(ThemeColorSource.PRESET, fixture.container.quizPreferences.appearanceConfig.value.colorSource)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-palette-style-vibrant"))
        compose.onNodeWithTag("appearance-palette-style-vibrant").performClick()
        compose.waitForIdle()
        assertEquals(PaletteStyle.VIBRANT, fixture.container.quizPreferences.appearanceConfig.value.paletteStyle)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-bottom-bar-fixed"))
        compose.onNodeWithTag("appearance-bottom-bar-fixed").performClick()
        compose.waitForIdle()
        assertEquals(BottomBarStyle.FIXED, fixture.container.quizPreferences.appearanceConfig.value.bottomBarStyle)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-tab-anim-slide"))
        compose.onNodeWithTag("appearance-tab-anim-slide").performClick()
        compose.waitForIdle()
        assertEquals(TabTransitionStyle.SLIDE, fixture.container.quizPreferences.appearanceConfig.value.tabTransitionStyle)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-filled-icons-switch"))
        compose.onNodeWithTag("appearance-filled-icons-switch").performClick()
        compose.waitForIdle()
        assertTrue(fixture.container.quizPreferences.appearanceConfig.value.filledIcons)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-reset-button"))
        compose.onNodeWithTag("appearance-reset-button").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("恢复默认外观？").assertIsDisplayed()
        compose.onNodeWithText("恢复默认").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(AppearanceConfig(), fixture.container.quizPreferences.appearanceConfig.value)
    }

    @Test
    fun m1CustomColorPickerAcceptsSixDigitHex() {
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-color-custom"))
        compose.onNodeWithTag("appearance-color-custom").performScrollTo()
        compose.onNodeWithTag("appearance-color-custom").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("自定义取色").assertExists()
        compose.onNodeWithTag("appearance-color-hex-input").performTextReplacement("FF0000")
        compose.waitForIdle()
        assertEquals(0xFFFF0000.toInt(), fixture.container.quizPreferences.appearanceConfig.value.customSeedArgb)
        assertEquals(ThemeColorSource.CUSTOM, fixture.container.quizPreferences.appearanceConfig.value.colorSource)
    }

    @Test
    fun settingsColorSummaryUsesActualPresetName() {
        assertEquals("默认", appearanceColorSummary(AppearanceConfig()))
        assertEquals("朱橙", appearanceColorSummary(AppearanceConfig(customSeedArgb = 0xFFEA580C.toInt())))
        assertEquals("晴空", appearanceColorSummary(AppearanceConfig(customSeedArgb = 0xFF0284C7.toInt())))
        assertEquals("绯红", appearanceColorSummary(AppearanceConfig(customSeedArgb = 0xFFEF4444.toInt())))
        assertEquals("石墨", appearanceColorSummary(AppearanceConfig(customSeedArgb = 0xFF64748B.toInt())))
    }

    @Test
    fun m2LiquidGlassControlsUpdatePreferences() {
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-glass-extreme"))
        compose.onNodeWithTag("appearance-glass-extreme").performClick()
        compose.waitForIdle()
        assertEquals(LiquidGlassLevel.EXTREME, fixture.container.quizPreferences.appearanceConfig.value.liquidGlassLevel)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-sheet-blur-switch"))
        compose.onNodeWithTag("appearance-sheet-blur-switch").performClick()
        compose.waitForIdle()
        assertEquals(false, fixture.container.quizPreferences.appearanceConfig.value.sheetBackdropBlur)
    }

    @Test
    fun m3FontFamilyAndTextScaleInteractionsUpdatePreferences() {
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) { AppearanceSettingsScreen(fixture.viewModel, onBack = {}) }
            }
        }
        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-font-family"))
        compose.onNodeWithTag("appearance-font-family").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("书卷衬线").assertExists().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(AppFontFamily.SERIF, fixture.container.quizPreferences.appearanceConfig.value.fontFamily)

        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-text-scale-custom"))
        compose.onNodeWithTag("appearance-text-scale-custom").performClick()
        compose.waitForIdle()
        assertEquals(TextScaleMode.CUSTOM, fixture.container.quizPreferences.appearanceConfig.value.textScaleMode)
        compose.onNodeWithTag("appearance-list").performScrollToNode(hasTestTag("appearance-text-scale-slider"))
        compose.onNodeWithTag("appearance-text-scale-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(1.15f) }
        compose.waitForIdle()
        assertEquals(1.15f, fixture.container.quizPreferences.appearanceConfig.value.customTextScale, 0.0001f)
    }
}
