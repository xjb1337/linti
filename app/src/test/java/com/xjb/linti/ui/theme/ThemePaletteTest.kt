package com.xjb.linti.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.ThemeColorSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class ThemePaletteTest {

    private val styles = PaletteStyle.entries

    private val palettes = listOf(
        "默认浅色" to DefaultLightPalette,
        "默认深色" to DefaultDarkPalette,
        "青绿浅色" to JadeLightPalette,
        "青绿深色" to JadeDarkPalette,
        "靛蓝浅色" to IndigoLightPalette,
        "靛蓝深色" to IndigoDarkPalette,
        "玫瑰浅色" to RoseLightPalette,
        "玫瑰深色" to RoseDarkPalette,
        "琥珀浅色" to AmberLightPalette,
        "琥珀深色" to AmberDarkPalette,
    )

    @Test
    fun `all static themes provide readable text and status colors`() {
        (palettes + ("护眼纸张" to EyeCarePaperPalette)).forEach { (name, palette) ->
            assertContrast("$name 正文/背景", palette.textPrimary, palette.background)
            assertContrast("$name 正文/卡片", palette.textPrimary, palette.surface)
            assertContrast("$name 次要文字/背景", palette.textSecondary, palette.background)
            assertContrast("$name 次要文字/卡片", palette.textSecondary, palette.surface)
            assertContrast("$name 主色/浅色底", palette.primary, palette.primaryPale)
            assertContrast("$name 主色/柔和底", palette.primary, palette.primarySoft)
            assertContrast("$name 主色按钮文字", palette.onPrimary, palette.primary)
            assertContrast("$name 禁用按钮", palette.textPrimary, palette.line)
            assertContrast("$name 成功状态", palette.success, palette.successSoft)
            assertContrast("$name 错误状态", palette.error, palette.errorSoft)
            assertContrast("$name 警告状态", palette.warning, palette.warningSoft)
            assertContrast("$name AI 状态", palette.aiAccent, palette.aiSoft)
        }
    }

    @Test
    fun `mist slate and paper text remains readable on gradients and cards`() {
        listOf(
            "浅色" to DefaultLightPalette,
            "深色" to DefaultDarkPalette,
            "护眼纸张" to EyeCarePaperPalette,
        ).forEach { (name, p) ->
            listOf(
                p.backgroundTop,
                p.background,
                p.backgroundBottom,
                p.surface,
                p.surfaceLowest,
                p.surfaceLow,
                p.surfaceContainer,
                p.surfaceHigh,
                p.surfaceHighest,
            ).forEach { background ->
                assertContrast("$name 主文字", p.textPrimary, background)
                assertContrast("$name 次级文字", p.textSecondary, background)
                assertTrue("$name 三级文字对比度不足", contrastRatio(p.textTertiary, background) >= 3.0)
            }
        }
    }

    @Test
    fun `each theme has distinct light and dark surfaces`() {
        val themes = listOf(
            DefaultLightPalette to DefaultDarkPalette,
            JadeLightPalette to JadeDarkPalette,
            IndigoLightPalette to IndigoDarkPalette,
            RoseLightPalette to RoseDarkPalette,
            AmberLightPalette to AmberDarkPalette,
        )
        themes.forEach { (light, dark) ->
            assertTrue(light.background.luminance() > dark.background.luminance())
            assertTrue(light.surface.luminance() > dark.surface.luminance())
            assertTrue(light.textPrimary.luminance() < dark.textPrimary.luminance())
        }
    }

    @Test
    fun `resolveLintiPalette applies eye care paper only in light mode and preserves theme accents`() {
        assertEquals(
            EyeCarePaperPalette,
            resolveLintiPalette(AppearanceMode.LIGHT, ColorTheme.DEFAULT, eyeCarePaper = true, systemDark = false),
        )
        assertEquals(
            EyeCarePaperPalette,
            resolveLintiPalette(AppearanceMode.SYSTEM, ColorTheme.DEFAULT, eyeCarePaper = true, systemDark = false),
        )
        assertEquals(
            ColorTheme.DEFAULT.palette(dark = true),
            resolveLintiPalette(AppearanceMode.DARK, ColorTheme.DEFAULT, eyeCarePaper = true, systemDark = false),
        )
        assertEquals(
            ColorTheme.JADE.palette(dark = true),
            resolveLintiPalette(AppearanceMode.SYSTEM, ColorTheme.JADE, eyeCarePaper = true, systemDark = true),
        )
        val standardLight = resolveLintiPalette(AppearanceMode.LIGHT, ColorTheme.DEFAULT, eyeCarePaper = false, systemDark = false)
        assertEquals(DefaultLightPalette, standardLight)
        assertNotEquals(EyeCarePaperPalette.background, standardLight.background)

        ColorTheme.entries.forEach { theme ->
            val paper = resolveLintiPalette(AppearanceMode.LIGHT, theme, eyeCarePaper = true, systemDark = false)
            assertEquals(EyeCarePaperPalette.background, paper.background)
            assertEquals(EyeCarePaperPalette.surface, paper.surface)
            assertEquals(EyeCarePaperPalette.textPrimary, paper.textPrimary)
            assertContrast("护眼-${theme.name} 主色/浅底", paper.primary, paper.primaryPale)
            assertContrast("护眼-${theme.name} 主色/柔和底", paper.primary, paper.primarySoft)
            assertContrast("护眼-${theme.name} 主色按钮", paper.onPrimary, paper.primary)
        }

        val custom = AppearanceConfig(colorSource = ThemeColorSource.CUSTOM, customSeedArgb = 0xFFEA580C.toInt())
        assertNotEquals(DefaultLightPalette, resolveAppearancePalette(custom, systemDark = false))
    }

    @Test
    fun `derived palettes keep readable contrast across every style and mode`() {
        styles.forEach { style ->
            listOf(false, true).forEach { dark ->
                val palette = derivePaletteFromSeed(Color(0xFF1D4ED8), dark = dark, style = style)
                assertContrast("${style.name} dark=$dark primary/soft", palette.primary, palette.primarySoft)
                assertContrast("${style.name} dark=$dark primary/pale", palette.primary, palette.primaryPale)
                assertContrast("${style.name} dark=$dark onPrimary", palette.onPrimary, palette.primary)
                assertContrast("${style.name} dark=$dark text/background", palette.textPrimary, palette.background)
                assertContrast("${style.name} dark=$dark text/surface", palette.textPrimary, palette.surface)
                assertContrast("${style.name} dark=$dark secondary", palette.textSecondary, palette.background)
            }
        }
    }

    @Test
    fun `palette style shapes the seed and monochrome is ink only`() {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(derivePaletteFromSeed(Color(0xFF1D4ED8), dark = false, style = PaletteStyle.DEFAULT).primary.toArgb(), hsl)
        assertTrue("default lightness ${hsl[2]}", hsl[2] in 0.35f..0.49f)

        ColorUtils.colorToHSL(derivePaletteFromSeed(Color(0xFF1D4ED8), dark = false, style = PaletteStyle.VIBRANT).primary.toArgb(), hsl)
        assertTrue("vibrant saturation ${hsl[1]}", hsl[1] >= 0.775f)

        ColorUtils.colorToHSL(derivePaletteFromSeed(Color(0xFF1D4ED8), dark = false, style = PaletteStyle.SOFT).primary.toArgb(), hsl)
        assertTrue("soft saturation ${hsl[1]}", hsl[1] <= 0.44f)

        val monoLight = derivePaletteFromSeed(Color(0xFF1D4ED8), dark = false, style = PaletteStyle.MONOCHROME)
        assertEquals(Color(0xFF18181B), monoLight.primary)
        val monoDark = derivePaletteFromSeed(Color(0xFF1D4ED8), dark = true, style = PaletteStyle.MONOCHROME)
        assertEquals(Color(0xFFF4F4F5), monoDark.primary)
        listOf(monoLight, monoDark).forEach { mono ->
            listOf(mono.background, mono.surface, mono.textPrimary, mono.textSecondary).forEach { c ->
                val spread = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
                assertTrue("monochrome must be ink grey ${c.toArgb().toUInt().toString(16)}", spread <= 0.004f)
            }
        }
    }

    @Test
    fun `eye care paper keeps the paper surfaces and only replaces accents`() {
        val derived = derivePaletteFromSeed(Color(0xFFEA580C), dark = false, eyeCarePaper = true, style = PaletteStyle.VIBRANT)
        assertEquals(EyeCarePaperPalette.background, derived.background)
        assertEquals(EyeCarePaperPalette.surface, derived.surface)
        assertEquals(EyeCarePaperPalette.textPrimary, derived.textPrimary)
        assertNotEquals(EyeCarePaperPalette.primary, derived.primary)
        assertContrast("eye care primary/soft", derived.primary, derived.primarySoft)
        assertContrast("eye care primary/pale", derived.primary, derived.primaryPale)
        assertContrast("eye care onPrimary", derived.onPrimary, derived.primary)
    }

    @Test
    fun `monochrome eye care keeps the paper canvas with a charcoal primary`() {
        val derived = derivePaletteFromSeed(Color(0xFF1D4ED8), dark = false, eyeCarePaper = true, style = PaletteStyle.MONOCHROME)
        assertEquals(EyeCarePaperPalette.background, derived.background)
        assertEquals(EyeCarePaperPalette.surface, derived.surface)
        assertEquals(EyeCarePaperPalette.textPrimary, derived.textPrimary)
        assertEquals(Color(0xFF18181B), derived.primary)
        assertEquals(Color.White, derived.onPrimary)
        assertContrast("monochrome eye care primary/soft", derived.primary, derived.primarySoft)
        assertContrast("monochrome eye care primary/pale", derived.primary, derived.primaryPale)
    }

    private fun assertContrast(label: String, foreground: Color, background: Color) {
        val ratio = contrastRatio(foreground, background)
        assertTrue("$label 对比度不足：${"%.2f".format(ratio)}", ratio >= MIN_TEXT_CONTRAST)
    }

    private fun contrastRatio(first: Color, second: Color): Double {
        val lighter = maxOf(first.luminance(), second.luminance()).toDouble()
        val darker = minOf(first.luminance(), second.luminance()).toDouble()
        return (lighter + 0.05) / (darker + 0.05)
    }

    private companion object {
        const val MIN_TEXT_CONTRAST = 4.5
    }
}
