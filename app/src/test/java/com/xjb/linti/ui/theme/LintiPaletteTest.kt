package com.xjb.linti.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.ColorTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LintiPaletteTest {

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
            assertContrast(name, "正文/背景", palette.textPrimary, palette.background)
            assertContrast(name, "正文/卡片", palette.textPrimary, palette.surface)
            assertContrast(name, "次要文字/背景", palette.textSecondary, palette.background)
            assertContrast(name, "次要文字/卡片", palette.textSecondary, palette.surface)
            assertContrast(name, "主色/浅色底", palette.primary, palette.primaryPale)
            assertContrast(name, "主色/柔和底", palette.primary, palette.primarySoft)
            assertContrast(name, "主色按钮文字", palette.onPrimary, palette.primary)
            assertContrast(name, "禁用按钮", palette.textPrimary, palette.line)
            assertContrast(name, "成功状态", palette.success, palette.successSoft)
            assertContrast(name, "错误状态", palette.error, palette.errorSoft)
            assertContrast(name, "警告状态", palette.warning, palette.warningSoft)
            assertContrast(name, "AI 状态", palette.aiAccent, palette.aiSoft)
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
                assertContrast(name, "主文字", p.textPrimary, background)
                assertContrast(name, "次级文字", p.textSecondary, background)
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
    fun `static themes use distinct accent colors`() {
        val accents = palettes.map { it.second.primary }
        assertEquals(accents.size, accents.toSet().size)
    }

    @Test
    fun `resolveLintiPalette applies eye care paper only in light mode and preserves theme accents`() {
        // Light mode + eye care paper -> warm parchment surfaces
        val defaultPaper = resolveLintiPalette(
            appearanceMode = AppearanceMode.LIGHT,
            colorTheme = ColorTheme.DEFAULT,
            eyeCarePaper = true,
            systemDark = false,
        )
        assertEquals(EyeCarePaperPalette, defaultPaper)

        // System light + eye care paper -> warm parchment surfaces
        val systemLightPaper = resolveLintiPalette(
            appearanceMode = AppearanceMode.SYSTEM,
            colorTheme = ColorTheme.DEFAULT,
            eyeCarePaper = true,
            systemDark = false,
        )
        assertEquals(EyeCarePaperPalette, systemLightPaper)

        // Dark mode overrides eye care paper
        val darkWithPaper = resolveLintiPalette(
            appearanceMode = AppearanceMode.DARK,
            colorTheme = ColorTheme.DEFAULT,
            eyeCarePaper = true,
            systemDark = false,
        )
        assertEquals(ColorTheme.DEFAULT.palette(dark = true), darkWithPaper)

        // System dark overrides eye care paper
        val systemDarkWithPaper = resolveLintiPalette(
            appearanceMode = AppearanceMode.SYSTEM,
            colorTheme = ColorTheme.JADE,
            eyeCarePaper = true,
            systemDark = true,
        )
        assertEquals(ColorTheme.JADE.palette(dark = true), systemDarkWithPaper)

        // Eye care disabled uses standard crisp light palette
        val standardLight = resolveLintiPalette(
            appearanceMode = AppearanceMode.LIGHT,
            colorTheme = ColorTheme.DEFAULT,
            eyeCarePaper = false,
            systemDark = false,
        )
        assertEquals(DefaultLightPalette, standardLight)
        assertNotEquals(EyeCarePaperPalette.background, standardLight.background)

        // All non-default themes in eye-care paper mode keep warm paper canvas & readable contrast
        ColorTheme.entries.forEach { theme ->
            val paper = resolveLintiPalette(
                appearanceMode = AppearanceMode.LIGHT,
                colorTheme = theme,
                eyeCarePaper = true,
                systemDark = false,
            )
            assertEquals(EyeCarePaperPalette.background, paper.background)
            assertEquals(EyeCarePaperPalette.surface, paper.surface)
            assertEquals(EyeCarePaperPalette.textPrimary, paper.textPrimary)
            assertContrast("护眼-${theme.name}", "主色/浅底", paper.primary, paper.primaryPale)
            assertContrast("护眼-${theme.name}", "主色/柔和底", paper.primary, paper.primarySoft)
            assertContrast("护眼-${theme.name}", "主色按钮", paper.onPrimary, paper.primary)
        }
    }

    private fun assertContrast(name: String, pair: String, foreground: Color, background: Color) {
        val ratio = contrastRatio(foreground, background)
        assertTrue(
            "$name $pair 对比度不足：${"%.2f".format(ratio)}",
            ratio >= MIN_TEXT_CONTRAST,
        )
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
