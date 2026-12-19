package com.xjb.linti.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.AppearanceConfig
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
class ColorDerivationTest {

    private val styles = PaletteStyle.entries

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
    fun `onPrimary uses the automatic contrast rule`() {
        styles.forEach { style ->
            listOf(false, true).forEach { dark ->
                val p = derivePaletteFromSeed(Color(0xFF1D4ED8), dark = dark, style = style)
                val expected = if (p.primary.luminance() > 0.42f) Color(0xFF0B1220) else Color.White
                assertEquals(expected, p.onPrimary)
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

    @Test
    fun `static handcrafted themes stay pixel identical on the default palette style`() {
        assertEquals(DefaultLightPalette, resolveAppearancePalette(AppearanceConfig(), systemDark = false))
        assertEquals(DefaultDarkPalette, resolveAppearancePalette(AppearanceConfig(appearanceMode = com.xjb.linti.domain.AppearanceMode.DARK), systemDark = false))
        assertEquals(ColorTheme.JADE.palette(dark = false), resolveAppearancePalette(AppearanceConfig(colorTheme = ColorTheme.JADE), systemDark = false))
        assertEquals(EyeCarePaperPalette, resolveAppearancePalette(AppearanceConfig(eyeCarePaper = true), systemDark = false))

        val custom = AppearanceConfig(colorSource = ThemeColorSource.CUSTOM, customSeedArgb = 0xFFEA580C.toInt())
        assertNotEquals(DefaultLightPalette, resolveAppearancePalette(custom, systemDark = false))
    }

    private fun assertContrast(name: String, foreground: Color, background: Color) {
        val lighter = maxOf(foreground.luminance(), background.luminance())
        val darker = minOf(foreground.luminance(), background.luminance())
        val ratio = (lighter + 0.05f) / (darker + 0.05f)
        assertTrue("$name contrast=$ratio", ratio >= 4.5f)
    }
}
