package com.xjb.linti.ui.theme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.TextScaleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LintiTypographyAndTextScaleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun buildLintiTypographyAppliesFamilyToEveryStyleAndKeepsTnum() {
        val serif = buildLintiTypography(AppFontFamily.SERIF)
        val styles = listOf(
            serif.displayLarge, serif.displayMedium, serif.displaySmall,
            serif.headlineLarge, serif.headlineMedium, serif.headlineSmall,
            serif.titleLarge, serif.titleMedium, serif.titleSmall,
            serif.bodyLarge, serif.bodyMedium, serif.bodySmall,
            serif.labelLarge, serif.labelMedium, serif.labelSmall,
        )
        styles.forEach { assertEquals(FontFamily.Serif, it.fontFamily) }
        assertEquals("tnum", serif.displaySmall.fontFeatureSettings)
        assertEquals("tnum", serif.labelLarge.fontFeatureSettings)

        assertEquals(FontFamily.Monospace, buildLintiTypography(AppFontFamily.MONOSPACE).bodyLarge.fontFamily)
        assertEquals(FontFamily.SansSerif, buildLintiTypography(AppFontFamily.CUSTOM, null).bodyLarge.fontFamily)
        val customResult = buildLintiTypography(AppFontFamily.CUSTOM, FontFamily.Serif)
        assertEquals(FontFamily.Serif, customResult.bodyLarge.fontFamily)
        assertEquals(customResult.bodyLarge.fontFamily, customResult.labelSmall.fontFamily)
        assertNotEquals(FontFamily.Default, customResult.bodyLarge.fontFamily)
    }

    @Test
    fun customTextScaleOverridesLocalDensityFontScale() {
        var observed = 0f
        compose.setContent {
            LintiTheme(
                appearanceConfig = AppearanceConfig(
                    textScaleMode = TextScaleMode.CUSTOM,
                    customTextScale = 1.15f,
                ),
            ) {
                observed = LocalDensity.current.fontScale
            }
        }
        compose.waitForIdle()
        assertEquals(1.15f, observed, 0.0001f)
    }

    @Test
    fun systemTextScaleKeepsInheritedFontScale() {
        var systemObserved = 0f
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale = 1.25f)) {
                LintiTheme(appearanceConfig = AppearanceConfig(textScaleMode = TextScaleMode.SYSTEM)) {
                    systemObserved = LocalDensity.current.fontScale
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1.25f, systemObserved, 0.0001f)
    }

    @Test
    fun customTextScaleIsClamped() {
        var customObserved = 0f
        compose.setContent {
            LintiTheme(
                appearanceConfig = AppearanceConfig(
                    textScaleMode = TextScaleMode.CUSTOM,
                    customTextScale = 99f,
                ),
            ) {
                customObserved = LocalDensity.current.fontScale
            }
        }
        compose.waitForIdle()
        assertEquals(1.35f, customObserved, 0.0001f)
    }
}
