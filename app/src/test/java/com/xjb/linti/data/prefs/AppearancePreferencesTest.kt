package com.xjb.linti.data.prefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.TabTransitionStyle
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppearancePreferencesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clear() {
        context.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun appearanceConfigDefaultsMatchContract() {
        assertEquals(AppearanceConfig(), QuizPreferences(context).appearanceConfig.value)
        val defaults = AppearanceConfig()
        assertEquals(AppearanceMode.SYSTEM, defaults.appearanceMode)
        assertEquals(ThemeColorSource.PRESET, defaults.colorSource)
        assertEquals(PaletteStyle.DEFAULT, defaults.paletteStyle)
        assertEquals(BottomBarStyle.FLOATING, defaults.bottomBarStyle)
        assertEquals(TabTransitionStyle.FADE, defaults.tabTransitionStyle)
        assertEquals(LiquidGlassLevel.STANDARD, defaults.liquidGlassLevel)
        assertTrue(defaults.sheetBackdropBlur)
        assertFalse(defaults.filledIcons)
        assertEquals(AppFontFamily.SYSTEM, defaults.fontFamily)
        assertEquals(TextScaleMode.SYSTEM, defaults.textScaleMode)
        assertEquals(1.0f, defaults.customTextScale, 0.0001f)
        assertEquals(0xFF1D4ED8.toInt(), defaults.customSeedArgb)
    }

    @Test
    fun everyAppearanceSetterRefreshesTheAggregateFlowAndPersists() {
        val prefs = QuizPreferences(context)
        prefs.setAppearanceMode(AppearanceMode.DARK)
        assertEquals(AppearanceMode.DARK, prefs.appearanceConfig.value.appearanceMode)

        prefs.setEyeCarePaperMode(true)
        assertEquals(true, prefs.appearanceConfig.value.eyeCarePaper)

        prefs.setColorTheme(ColorTheme.ROSE)
        assertEquals(ColorTheme.ROSE, prefs.appearanceConfig.value.colorTheme)
        assertEquals(ThemeColorSource.PRESET, prefs.appearanceConfig.value.colorSource)
        assertEquals(0xFFE11D48.toInt(), prefs.appearanceConfig.value.customSeedArgb)

        prefs.setColorTheme(ColorTheme.DYNAMIC)
        assertEquals(ThemeColorSource.DYNAMIC, prefs.appearanceConfig.value.colorSource)

        prefs.setPaletteStyle(PaletteStyle.VIBRANT)
        prefs.setBottomBarStyle(BottomBarStyle.FIXED)
        prefs.setTabTransitionStyle(TabTransitionStyle.SLIDE)
        prefs.setLiquidGlassLevel(LiquidGlassLevel.EXTREME)
        prefs.setSheetBackdropBlur(false)
        prefs.setFilledIcons(true)
        prefs.setAppFontFamily(AppFontFamily.SERIF)
        prefs.setCustomFontName("LXGW WenKai")
        prefs.setCustomFontFileName("font.ttf")
        prefs.setTextScaleMode(TextScaleMode.CUSTOM)
        prefs.setCustomTextScale(1.08f)

        val config = prefs.appearanceConfig.value
        assertEquals(PaletteStyle.VIBRANT, config.paletteStyle)
        assertEquals(BottomBarStyle.FIXED, config.bottomBarStyle)
        assertEquals(TabTransitionStyle.SLIDE, config.tabTransitionStyle)
        assertEquals(LiquidGlassLevel.EXTREME, config.liquidGlassLevel)
        assertFalse(config.sheetBackdropBlur)
        assertTrue(config.filledIcons)
        assertEquals(AppFontFamily.SERIF, config.fontFamily)
        assertEquals("LXGW WenKai", config.customFontName)
        assertEquals("font.ttf", config.customFontFileName)
        assertEquals(TextScaleMode.CUSTOM, config.textScaleMode)
        assertEquals(1.10f, config.customTextScale, 0.0001f)

        assertEquals(config, QuizPreferences(context).appearanceConfig.value)
    }

    @Test
    fun customSeedForcesOpaqueAndTextScaleQuantizes() {
        val prefs = QuizPreferences(context)
        prefs.setCustomSeedArgb(0x80112233.toInt())
        assertEquals(0xFF112233.toInt(), prefs.appearanceConfig.value.customSeedArgb)
        assertEquals(ThemeColorSource.CUSTOM, prefs.appearanceConfig.value.colorSource)

        prefs.setCustomTextScale(99f)
        assertEquals(1.35f, prefs.appearanceConfig.value.customTextScale, 0.0001f)
        prefs.setCustomTextScale(0.5f)
        assertEquals(0.85f, prefs.appearanceConfig.value.customTextScale, 0.0001f)
    }

    @Test
    fun legacyDynamicColorThemeBecomesDynamicSource() {
        context.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE)
            .edit().putString("colorTheme", ColorTheme.DYNAMIC.name).commit()
        assertEquals(ThemeColorSource.DYNAMIC, QuizPreferences(context).appearanceConfig.value.colorSource)
    }

    @Test
    fun resetAppearanceDefaultsRestoresEverythingAndClearsCustomFontReference() {
        val prefs = QuizPreferences(context)
        prefs.setAppearanceMode(AppearanceMode.DARK)
        prefs.setEyeCarePaperMode(true)
        prefs.setPaletteStyle(PaletteStyle.MONOCHROME)
        prefs.setBottomBarStyle(BottomBarStyle.FIXED)
        prefs.setTabTransitionStyle(TabTransitionStyle.NONE)
        prefs.setLiquidGlassLevel(LiquidGlassLevel.NONE)
        prefs.setSheetBackdropBlur(false)
        prefs.setFilledIcons(true)
        prefs.setAppFontFamily(AppFontFamily.CUSTOM)
        prefs.setCustomFontName("老字体")
        prefs.setCustomFontFileName("old.ttf")
        prefs.setTextScaleMode(TextScaleMode.CUSTOM)
        prefs.setCustomTextScale(1.25f)
        prefs.setFontScale(FontScale.EXTRA_LARGE)

        prefs.resetAppearanceDefaults()

        assertEquals(AppearanceConfig(), prefs.appearanceConfig.value)
        assertEquals(FontScale.STANDARD, prefs.fontScale.value)
        assertNull(prefs.appearanceConfig.value.customFontName)
        assertNull(prefs.appearanceConfig.value.customFontFileName)
        assertEquals(AppearanceConfig(), QuizPreferences(context).appearanceConfig.value)
    }
}
