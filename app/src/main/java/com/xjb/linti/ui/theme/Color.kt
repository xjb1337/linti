package com.xjb.linti.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.graphics.ColorUtils
import com.xjb.linti.domain.PaletteStyle
import kotlin.math.max
import kotlin.math.min

data class LintiPalette(
    val primary: Color,
    val onPrimary: Color,
    val primarySoft: Color,
    val primaryPale: Color,
    val background: Color,
    val surface: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val line: Color,
    val success: Color,
    val successSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val onError: Color = bestOnColor(error),
    val warning: Color,
    val warningSoft: Color,
    val aiAccent: Color,
    val aiSoft: Color,
    val textTertiary: Color,
    val backgroundTop: Color = background,
    val backgroundBottom: Color = background,
    val surfaceLowest: Color = background,
    val surfaceLow: Color = surface,
    val surfaceContainer: Color = surface,
    val surfaceHigh: Color = line,
    val surfaceHighest: Color = line,
    val heroContainer: Color,
    val onHeroContainer: Color,
    val heroSecondary: Color,
    val heroAccent: Color,
    val heroSuccess: Color = Color(0xFF4ADE80),
    val heroError: Color = Color(0xFFFCA5A5),
    val heroWarning: Color = Color(0xFFFCD34D),
    val xPairAccent: Color = aiAccent,
    val xPairSoft: Color = aiSoft,
    val xPairBorder: Color = line,
    val hairlineStrong: Color = line,
)

/** 深墨清纸 · 默认浅色（纯净冷白石青画布 + 墨黑排版 + 克制钴蓝强调 + 深墨主卡焦点） */
val DefaultLightPalette = LintiPalette(
    primary = Color(0xFF1D4ED8), onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFE8F0FE), primaryPale = Color(0xFFF3F7FE),
    background = Color(0xFFF3F5F8), surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0F172A), textSecondary = Color(0xFF475569),
    textTertiary = Color(0xFF5A687D), line = Color(0xFFE2E8F0),
    backgroundTop = Color(0xFFF6F8FB), backgroundBottom = Color(0xFFEFF2F7),
    surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFFAFBFD), surfaceContainer = Color(0xFFECEFF4),
    surfaceHigh = Color(0xFFE2E7F0), surfaceHighest = Color(0xFFD6DDE8),
    success = Color(0xFF15803D), successSoft = Color(0xFFE9F7EF),
    error = Color(0xFFB91C1C), errorSoft = Color(0xFFFDF0F0),
    warning = Color(0xFFB45309), warningSoft = Color(0xFFFEF5E7),
    aiAccent = Color(0xFF4338CA), aiSoft = Color(0xFFEEF0FE),
    heroContainer = Color(0xFF111827), onHeroContainer = Color(0xFFF8FAFC),
    heroSecondary = Color(0xFF94A3B8), heroAccent = Color(0xFF60A5FA),
    heroSuccess = Color(0xFF4ADE80), heroError = Color(0xFFFCA5A5), heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0F766E), xPairSoft = Color(0xFFE6F4F2), xPairBorder = Color(0xFF9CCFC8),
)

/** 深墨清纸 · 默认深色（曜石炭墨分层表面 + 柔和钴蓝高亮） */
val DefaultDarkPalette = LintiPalette(
    primary = Color(0xFF60A5FA), onPrimary = Color(0xFF07162B),
    primarySoft = Color(0xFF162945), primaryPale = Color(0xFF111E33),
    background = Color(0xFF07080A), surface = Color(0xFF0F1012),
    textPrimary = Color(0xFFF3F6FC), textSecondary = Color(0xFFA8B3C7),
    textTertiary = Color(0xFF8692A8), line = Color(0xFF23252A),
    backgroundTop = Color(0xFF07080A), backgroundBottom = Color(0xFF07080A),
    surfaceLowest = Color(0xFF07080A), surfaceLow = Color(0xFF141518), surfaceContainer = Color(0xFF141518),
    surfaceHigh = Color(0xFF1A1B1F), surfaceHighest = Color(0xFF1A1B1F),
    success = Color(0xFF4ADE80), successSoft = Color(0xFF102B1F),
    error = Color(0xFFF87171), errorSoft = Color(0xFF35171C),
    warning = Color(0xFFFBBF24), warningSoft = Color(0xFF322411),
    aiAccent = Color(0xFFA5B4FC), aiSoft = Color(0xFF1E1E42),
    heroContainer = Color(0xFF141518), onHeroContainer = Color(0xFFF8FAFC),
    heroSecondary = Color(0xFFA2B1C9), heroAccent = Color(0xFF60A5FA),
    heroSuccess = Color(0xFF4ADE80), heroError = Color(0xFFFCA5A5), heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF5EEAD4), xPairSoft = Color(0xFF10332F), xPairBorder = Color(0xFF27635D),
    hairlineStrong = Color(0xFF34343A),
)

/** 护眼纸张 · 宣纸墨韵（低刺激温润米纸 + 深棕墨字 + 靛蓝点缀） */
val EyeCarePaperPalette = LintiPalette(
    primary = Color(0xFF1B4F8A), onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFE3EAEF), primaryPale = Color(0xFFF2ECE0),
    background = Color(0xFFF2ECE0), surface = Color(0xFFFCF9F1),
    textPrimary = Color(0xFF231E17), textSecondary = Color(0xFF574E40),
    textTertiary = Color(0xFF695E4E), line = Color(0xFFE2D7C0),
    backgroundTop = Color(0xFFF5F0E4), backgroundBottom = Color(0xFFECE4D3),
    surfaceLowest = Color(0xFFFFFDF7), surfaceLow = Color(0xFFF8F3E7), surfaceContainer = Color(0xFFEBE3D1),
    surfaceHigh = Color(0xFFE2D7C1), surfaceHighest = Color(0xFFD7CAB1),
    success = Color(0xFF246A42), successSoft = Color(0xFFE6EFE2),
    error = Color(0xFFB33834), errorSoft = Color(0xFFF6E6DF),
    warning = Color(0xFF8F530F), warningSoft = Color(0xFFF5EBD3),
    aiAccent = Color(0xFF4B43A0), aiSoft = Color(0xFFEAE7F2),
    heroContainer = Color(0xFF272119), onHeroContainer = Color(0xFFFAF6EC),
    heroSecondary = Color(0xFFC2B5A2), heroAccent = Color(0xFF8AB4E8),
    heroSuccess = Color(0xFF4ADE80), heroError = Color(0xFFFCA5A5), heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0E6B62), xPairSoft = Color(0xFFE5EFE7), xPairBorder = Color(0xFFB6CFC2),
)

val JadeLightPalette = LintiPalette(
    primary = Color(0xFF15673B),
    onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFDCF5E7),
    primaryPale = Color(0xFFEFFBF4),
    background = Color(0xFFF3F6F4),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF0F1A14),
    textSecondary = Color(0xFF46574D),
    textTertiary = Color(0xFF5E6F65),
    line = Color(0xFFDCE6DF),
    success = Color(0xFF15803D),
    successSoft = Color(0xFFEAF9F0),
    error = Color(0xFFB91C1C),
    errorSoft = Color(0xFFFDF0F0),
    warning = Color(0xFFB45309),
    warningSoft = Color(0xFFFEF5E7),
    aiAccent = Color(0xFF4338CA),
    aiSoft = Color(0xFFEEF0FE),
    heroContainer = Color(0xFF0F2419),
    onHeroContainer = Color(0xFFF4FBF7),
    heroSecondary = Color(0xFF9BB8A8),
    heroAccent = Color(0xFF4ADE80),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0F766E),
    xPairSoft = Color(0xFFE1F3EA),
    xPairBorder = Color(0xFF9BCBBB),
)

val JadeDarkPalette = LintiPalette(
    primary = Color(0xFF6EE7A8),
    onPrimary = Color(0xFF052915),
    primarySoft = Color(0xFF133D26),
    primaryPale = Color(0xFF0E2B1B),
    background = Color(0xFF0B120E),
    surface = Color(0xFF131E18),
    textPrimary = Color(0xFFF1F7F4),
    textSecondary = Color(0xFFA2B8AC),
    textTertiary = Color(0xFF7C9386),
    line = Color(0xFF24352B),
    success = Color(0xFF4ADE80),
    successSoft = Color(0xFF133B25),
    error = Color(0xFFF87171),
    errorSoft = Color(0xFF3A1A1E),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0xFF342511),
    aiAccent = Color(0xFFC4B5FD),
    aiSoft = Color(0xFF251E4A),
    heroContainer = Color(0xFF142A1E),
    onHeroContainer = Color(0xFFF3FBF6),
    heroSecondary = Color(0xFF9CB8A8),
    heroAccent = Color(0xFF6EE7A8),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF5EEAD4),
    xPairSoft = Color(0xFF10352D),
    xPairBorder = Color(0xFF286659),
)

val IndigoLightPalette = LintiPalette(
    primary = Color(0xFF3F37C9),
    onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFE4E6FE),
    primaryPale = Color(0xFFF1F2FF),
    background = Color(0xFFF4F4F9),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF121326),
    textSecondary = Color(0xFF4C506B),
    textTertiary = Color(0xFF646985),
    line = Color(0xFFE0E2F0),
    success = Color(0xFF047857),
    successSoft = Color(0xFFECFDF5),
    error = Color(0xFFB91C1C),
    errorSoft = Color(0xFFFDF0F0),
    warning = Color(0xFFB45309),
    warningSoft = Color(0xFFFEF5E7),
    aiAccent = Color(0xFF0F766E),
    aiSoft = Color(0xFFE6FAF7),
    heroContainer = Color(0xFF161533),
    onHeroContainer = Color(0xFFF6F7FF),
    heroSecondary = Color(0xFFA5A9CA),
    heroAccent = Color(0xFF99A5FF),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0E7490),
    xPairSoft = Color(0xFFE3F3F7),
    xPairBorder = Color(0xFF99CBD8),
)

val IndigoDarkPalette = LintiPalette(
    primary = Color(0xFFA5B4FC),
    onPrimary = Color(0xFF1B1946),
    primarySoft = Color(0xFF26245E),
    primaryPale = Color(0xFF1B1942),
    background = Color(0xFF0C0D18),
    surface = Color(0xFF161829),
    textPrimary = Color(0xFFF2F3FA),
    textSecondary = Color(0xFFA8ADCA),
    textTertiary = Color(0xFF8389AB),
    line = Color(0xFF292D45),
    success = Color(0xFF34D399),
    successSoft = Color(0xFF0B382C),
    error = Color(0xFFF87171),
    errorSoft = Color(0xFF3A1A1E),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0xFF342511),
    aiAccent = Color(0xFF67E8F9),
    aiSoft = Color(0xFF133B4A),
    heroContainer = Color(0xFF1E2040),
    onHeroContainer = Color(0xFFF6F7FF),
    heroSecondary = Color(0xFFA8ADCC),
    heroAccent = Color(0xFFA5B4FC),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF67E8F9),
    xPairSoft = Color(0xFF103541),
    xPairBorder = Color(0xFF276174),
)

val RoseLightPalette = LintiPalette(
    primary = Color(0xFFBE123C),
    onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFFFE4E8),
    primaryPale = Color(0xFFFFF2F4),
    background = Color(0xFFF8F4F5),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF1E1418),
    textSecondary = Color(0xFF5F4C54),
    textTertiary = Color(0xFF75616A),
    line = Color(0xFFE9DCE0),
    success = Color(0xFF047857),
    successSoft = Color(0xFFECFDF5),
    error = Color(0xFFB91C1C),
    errorSoft = Color(0xFFFDF0F0),
    warning = Color(0xFFB45309),
    warningSoft = Color(0xFFFEF5E7),
    aiAccent = Color(0xFF7E22CE),
    aiSoft = Color(0xFFF3E8FF),
    heroContainer = Color(0xFF28121B),
    onHeroContainer = Color(0xFFFFF5F7),
    heroSecondary = Color(0xFFC9AAB6),
    heroAccent = Color(0xFFFDA4AF),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0F766E),
    xPairSoft = Color(0xFFE7F2EE),
    xPairBorder = Color(0xFFA0CBC2),
)

val RoseDarkPalette = LintiPalette(
    primary = Color(0xFFFDA4AF),
    onPrimary = Color(0xFF470618),
    primarySoft = Color(0xFF5E142B),
    primaryPale = Color(0xFF3B0E1D),
    background = Color(0xFF130D10),
    surface = Color(0xFF20151A),
    textPrimary = Color(0xFFFBF1F3),
    textSecondary = Color(0xFFC2A8B1),
    textTertiary = Color(0xFF9D848D),
    line = Color(0xFF3C2831),
    success = Color(0xFF34D399),
    successSoft = Color(0xFF0B382C),
    error = Color(0xFFF87171),
    errorSoft = Color(0xFF3A1A1E),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0xFF342511),
    aiAccent = Color(0xFFD8B4FE),
    aiSoft = Color(0xFF321A48),
    heroContainer = Color(0xFF2C1821),
    onHeroContainer = Color(0xFFFFF5F7),
    heroSecondary = Color(0xFFC4A8B2),
    heroAccent = Color(0xFFFDA4AF),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF5EEAD4),
    xPairSoft = Color(0xFF123531),
    xPairBorder = Color(0xFF2C655F),
)

val AmberLightPalette = LintiPalette(
    primary = Color(0xFFB45309),
    onPrimary = Color(0xFFFFFFFF),
    primarySoft = Color(0xFFFEF5D4),
    primaryPale = Color(0xFFFFFAEC),
    background = Color(0xFFF8F5EE),
    surface = Color(0xFFFFFFFF),
    textPrimary = Color(0xFF1E1912),
    textSecondary = Color(0xFF5E5241),
    textTertiary = Color(0xFF746756),
    line = Color(0xFFE7DFCE),
    success = Color(0xFF047857),
    successSoft = Color(0xFFECFDF5),
    error = Color(0xFFB91C1C),
    errorSoft = Color(0xFFFDF0F0),
    warning = Color(0xFF92400E),
    warningSoft = Color(0xFFFEF3C7),
    aiAccent = Color(0xFF4338CA),
    aiSoft = Color(0xFFEEF0FE),
    heroContainer = Color(0xFF241A0F),
    onHeroContainer = Color(0xFFFFFAF0),
    heroSecondary = Color(0xFFC4B59E),
    heroAccent = Color(0xFFFCD34D),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF0F766E),
    xPairSoft = Color(0xFFE6F1EA),
    xPairBorder = Color(0xFFA1C8BA),
)

val AmberDarkPalette = LintiPalette(
    primary = Color(0xFFFCD34D),
    onPrimary = Color(0xFF3F1E06),
    primarySoft = Color(0xFF592B0E),
    primaryPale = Color(0xFF38200D),
    background = Color(0xFF130F0A),
    surface = Color(0xFF201A12),
    textPrimary = Color(0xFFFAF5E9),
    textSecondary = Color(0xFFC0B197),
    textTertiary = Color(0xFF9D8E76),
    line = Color(0xFF3B3122),
    success = Color(0xFF34D399),
    successSoft = Color(0xFF0B382C),
    error = Color(0xFFF87171),
    errorSoft = Color(0xFF3A1A1E),
    warning = Color(0xFFFDE68A),
    warningSoft = Color(0xFF342511),
    aiAccent = Color(0xFFA5B4FC),
    aiSoft = Color(0xFF231F48),
    heroContainer = Color(0xFF2B2114),
    onHeroContainer = Color(0xFFFFFAF0),
    heroSecondary = Color(0xFFC2B299),
    heroAccent = Color(0xFFFCD34D),
    heroSuccess = Color(0xFF4ADE80),
    heroError = Color(0xFFFCA5A5),
    heroWarning = Color(0xFFFCD34D),
    xPairAccent = Color(0xFF5EEAD4),
    xPairSoft = Color(0xFF11342D),
    xPairBorder = Color(0xFF2A6458),
)

val LocalLintiPalette = staticCompositionLocalOf { DefaultLightPalette }
val LocalEyeCarePaper = staticCompositionLocalOf { false }

private fun Color.toHslArray(): FloatArray =
    FloatArray(3).also { ColorUtils.colorToHSL(toArgb(), it) }

private fun colorFromHsl(hsl: FloatArray): Color = Color(ColorUtils.HSLToColor(hsl))

private fun blendColors(first: Color, second: Color, fraction: Float): Color =
    Color(ColorUtils.blendARGB(first.toArgb(), second.toArgb(), fraction))

private fun contrastRatio(first: Color, second: Color): Float {
    val lighter = maxOf(first.luminance(), second.luminance())
    val darker = minOf(first.luminance(), second.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
}

/** Returns whichever of deep ink or pure white achieves higher WCAG contrast on [background]. */
fun bestOnColor(background: Color): Color {
    val darkInk = Color(0xFF0B111A)
    return if (contrastRatio(darkInk, background) >= contrastRatio(Color.White, background)) {
        darkInk
    } else {
        Color.White
    }
}

private fun autoOnPrimary(primary: Color): Color =
    if (primary.luminance() > 0.42f) Color(0xFF0B1220) else Color.White

/** Nudges the candidate until the spec's automatic onPrimary rule also clears WCAG AA. */
private fun readablePrimary(candidate: Color, dark: Boolean): Color {
    var current = candidate
    repeat(48) {
        if (contrastRatio(current, autoOnPrimary(current)) >= 4.5f) return current
        val hsl = current.toHslArray()
        hsl[2] = (hsl[2] + if (dark) 0.02f else -0.02f).coerceIn(0f, 1f)
        current = colorFromHsl(hsl)
    }
    return current
}

private fun Color.grayscale(): Color {
    val argb = toArgb()
    val red = (argb ushr 16) and 0xFF
    val green = (argb ushr 8) and 0xFF
    val blue = argb and 0xFF
    val grey = (0.2126f * red + 0.7152f * green + 0.0722f * blue).toInt().coerceIn(0, 255)
    return Color(android.graphics.Color.rgb(grey, grey, grey))
}

private fun LintiPalette.grayscale(): LintiPalette = copy(
    primary = primary.grayscale(),
    onPrimary = onPrimary.grayscale(),
    primarySoft = primarySoft.grayscale(),
    primaryPale = primaryPale.grayscale(),
    background = background.grayscale(),
    surface = surface.grayscale(),
    textPrimary = textPrimary.grayscale(),
    textSecondary = textSecondary.grayscale(),
    line = line.grayscale(),
    success = success.grayscale(),
    successSoft = successSoft.grayscale(),
    error = error.grayscale(),
    errorSoft = errorSoft.grayscale(),
    warning = warning.grayscale(),
    warningSoft = warningSoft.grayscale(),
    aiAccent = aiAccent.grayscale(),
    aiSoft = aiSoft.grayscale(),
    textTertiary = textTertiary.grayscale(),
    backgroundTop = backgroundTop.grayscale(),
    backgroundBottom = backgroundBottom.grayscale(),
    surfaceLowest = surfaceLowest.grayscale(),
    surfaceLow = surfaceLow.grayscale(),
    surfaceContainer = surfaceContainer.grayscale(),
    surfaceHigh = surfaceHigh.grayscale(),
    surfaceHighest = surfaceHighest.grayscale(),
    heroContainer = heroContainer.grayscale(),
    onHeroContainer = onHeroContainer.grayscale(),
    heroSecondary = heroSecondary.grayscale(),
    heroAccent = heroAccent.grayscale(),
    heroSuccess = heroSuccess.grayscale(),
    heroError = heroError.grayscale(),
    heroWarning = heroWarning.grayscale(),
    xPairAccent = xPairAccent.grayscale(),
    xPairSoft = xPairSoft.grayscale(),
    xPairBorder = xPairBorder.grayscale(),
    hairlineStrong = hairlineStrong.grayscale(),
)

/**
 * Derives a complete palette from a seed colour. DEFAULT keeps the neutral mist/obsidian surfaces with
 * a restrained tint, VIBRANT and SOFT change saturation, and MONOCHROME collapses everything to ink greys.
 */
fun derivePaletteFromSeed(
    seedColor: Color,
    dark: Boolean,
    eyeCarePaper: Boolean = false,
    style: PaletteStyle = PaletteStyle.DEFAULT,
): LintiPalette {
    val base = if (dark) DefaultDarkPalette else DefaultLightPalette
    val seedHsl = seedColor.toHslArray()
    val hue = seedHsl[0]
    val seedSaturation = seedHsl[1]
    val seedLightness = seedHsl[2]

    if (style == PaletteStyle.MONOCHROME) {
        val primary = if (dark) Color(0xFFF4F4F5) else Color(0xFF18181B)
        val onPrimary = autoOnPrimary(primary)
        if (!dark && eyeCarePaper) {
            val paper = EyeCarePaperPalette
            return paper.copy(
                primary = primary,
                onPrimary = onPrimary,
                primarySoft = blendColors(paper.surface, primary, 0.08f),
                primaryPale = blendColors(paper.surfaceLowest, primary, 0.04f),
                heroAccent = blendColors(primary, Color.White, 0.30f),
                xPairAccent = paper.xPairAccent.grayscale(),
                xPairSoft = paper.xPairSoft.grayscale(),
                xPairBorder = paper.xPairBorder.grayscale(),
                hairlineStrong = paper.hairlineStrong.grayscale(),
            )
        }
        val mono = base.grayscale()
        return mono.copy(
            primary = primary,
            onPrimary = onPrimary,
            primarySoft = blendColors(mono.surface, primary, if (dark) 0.18f else 0.12f),
            primaryPale = blendColors(mono.surface, primary, if (dark) 0.09f else 0.06f),
            heroAccent = blendColors(primary, Color.White, if (dark) 0.15f else 0.35f),
        )
    }

    val saturation = when (style) {
        PaletteStyle.VIBRANT -> max(seedSaturation, 0.78f)
        PaletteStyle.SOFT -> min(seedSaturation, 0.44f)
        else -> seedSaturation
    }.coerceIn(0f, 1f)
    val lightness = if (dark) {
        seedLightness.coerceIn(0.68f, 0.78f)
    } else {
        seedLightness.coerceIn(0.36f, 0.48f)
    }
    val primary = readablePrimary(
        colorFromHsl(floatArrayOf(hue, saturation, lightness)),
        dark,
    )
    val onPrimary = autoOnPrimary(primary)
    val tint = when (style) {
        PaletteStyle.VIBRANT -> 0.16f
        PaletteStyle.SOFT -> 0.12f
        else -> 0.08f
    }
    val softFraction = when (style) {
        PaletteStyle.VIBRANT -> if (dark) 0.28f else 0.18f
        PaletteStyle.SOFT -> if (dark) 0.16f else 0.10f
        else -> if (dark) 0.20f else 0.12f
    }
    val paleFraction = softFraction * 0.45f
    val surfaceTint = tint * 0.25f

    if (!dark && eyeCarePaper) {
        val paper = EyeCarePaperPalette
        var eyePrimary = primary
        repeat(24) {
            if (contrastRatio(eyePrimary, paper.surface) >= 4.5f) return@repeat
            val hsl = eyePrimary.toHslArray()
            hsl[2] = (hsl[2] - 0.02f).coerceAtLeast(0f)
            eyePrimary = colorFromHsl(hsl)
        }
        var eyeSoftFraction = minOf(softFraction, if (style == PaletteStyle.VIBRANT) 0.08f else 0.06f)
        var eyeSoftColor = blendColors(paper.surface, eyePrimary, eyeSoftFraction)
        repeat(16) {
            if (contrastRatio(eyePrimary, eyeSoftColor) >= 4.5f) return@repeat
            eyeSoftFraction *= 0.5f
            eyeSoftColor = blendColors(paper.surface, eyePrimary, eyeSoftFraction)
        }
        return paper.copy(
            primary = eyePrimary,
            onPrimary = autoOnPrimary(eyePrimary),
            primarySoft = eyeSoftColor,
            primaryPale = blendColors(paper.surfaceLowest, eyePrimary, eyeSoftFraction * 0.4f),
            heroAccent = if (style == PaletteStyle.VIBRANT) {
                blendColors(eyePrimary, Color.White, 0.18f)
            } else {
                blendColors(eyePrimary, Color.White, 0.30f)
            },
        )
    }

    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primarySoft = blendColors(base.surface, primary, softFraction),
        primaryPale = blendColors(base.surface, primary, paleFraction),
        background = blendColors(base.background, primary, tint),
        backgroundTop = blendColors(base.backgroundTop, primary, tint),
        backgroundBottom = blendColors(base.backgroundBottom, primary, tint),
        surface = blendColors(base.surface, primary, surfaceTint),
        surfaceLow = blendColors(base.surfaceLow, primary, surfaceTint),
        surfaceContainer = blendColors(base.surfaceContainer, primary, surfaceTint),
        surfaceHigh = blendColors(base.surfaceHigh, primary, surfaceTint),
        surfaceHighest = blendColors(base.surfaceHighest, primary, surfaceTint),
        heroAccent = if (style == PaletteStyle.VIBRANT) {
            blendColors(primary, Color.White, 0.15f)
        } else {
            blendColors(primary, Color.White, if (dark) 0.22f else 0.30f)
        },
    )
}
