package com.xjb.linti.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import com.xjb.linti.ui.findActivity
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
import com.xjb.linti.domain.ThemeSeedPresets
import com.xjb.linti.data.prefs.CustomFontStore

fun ColorTheme.palette(dark: Boolean): LintiPalette {
    val neutral = if (dark) DefaultDarkPalette else DefaultLightPalette
    val selected = when (this) {
        ColorTheme.DEFAULT, ColorTheme.DYNAMIC -> neutral
        ColorTheme.JADE -> if (dark) JadeDarkPalette else JadeLightPalette
        ColorTheme.INDIGO -> if (dark) IndigoDarkPalette else IndigoLightPalette
        ColorTheme.ROSE -> if (dark) RoseDarkPalette else RoseLightPalette
        ColorTheme.AMBER -> if (dark) AmberDarkPalette else AmberLightPalette
    }
    val tint = if (this == ColorTheme.DEFAULT || this == ColorTheme.DYNAMIC) 0f else 0.18f
    return selected.copy(
        background = lerp(neutral.background, selected.background, tint),
        backgroundTop = lerp(neutral.backgroundTop, selected.background, tint),
        backgroundBottom = lerp(neutral.backgroundBottom, selected.background, tint),
        surface = lerp(neutral.surface, selected.surface, tint * 0.5f),
        textPrimary = neutral.textPrimary,
        textSecondary = neutral.textSecondary,
        textTertiary = neutral.textTertiary,
        line = lerp(neutral.line, selected.line, tint),
        surfaceLowest = neutral.surfaceLowest,
        surfaceLow = neutral.surfaceLow,
        surfaceContainer = lerp(neutral.surfaceContainer, selected.surface, tint * 0.35f),
        surfaceHigh = neutral.surfaceHigh,
        surfaceHighest = neutral.surfaceHighest,
    )
}

fun ColorTheme.eyeCarePalette(): LintiPalette {
    val accentSource = when (this) {
        ColorTheme.DEFAULT, ColorTheme.DYNAMIC -> return EyeCarePaperPalette
        ColorTheme.JADE -> JadeLightPalette
        ColorTheme.INDIGO -> IndigoLightPalette
        ColorTheme.ROSE -> RoseLightPalette
        ColorTheme.AMBER -> AmberLightPalette
    }
    return EyeCarePaperPalette.copy(
        primary = accentSource.primary,
        onPrimary = accentSource.onPrimary,
        primarySoft = lerp(EyeCarePaperPalette.surface, accentSource.primarySoft, 0.55f),
        primaryPale = lerp(EyeCarePaperPalette.surfaceLowest, accentSource.primaryPale, 0.55f),
        heroContainer = lerp(EyeCarePaperPalette.heroContainer, accentSource.heroContainer, 0.45f),
        heroAccent = accentSource.heroAccent,
    )
}

fun resolveLintiPalette(
    appearanceMode: AppearanceMode,
    colorTheme: ColorTheme,
    eyeCarePaper: Boolean = false,
    systemDark: Boolean = false,
): LintiPalette {
    val dark = when (appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    return when {
        dark -> colorTheme.palette(dark = true)
        eyeCarePaper -> colorTheme.eyeCarePalette()
        else -> colorTheme.palette(dark = false)
    }
}

val LocalAppearanceConfig = staticCompositionLocalOf { AppearanceConfig() }
val LocalLintiFilledIcons = staticCompositionLocalOf { false }

private const val FALLBACK_DYNAMIC_SEED_ARGB = 0xFF1D4ED8.toInt()

private fun legacyStaticThemeFor(config: AppearanceConfig): ColorTheme? {
    if (config.colorSource != ThemeColorSource.PRESET || config.paletteStyle != PaletteStyle.DEFAULT) return null
    val exact = ThemeSeedPresets.all.firstOrNull {
        it.legacyTheme == config.colorTheme && it.argb == config.customSeedArgb
    }?.legacyTheme
    if (exact != null) return exact
    // Hand-built legacy configs may not carry the preset seed; keep the old handcrafted palette in that case.
    if (config.customSeedArgb == FALLBACK_DYNAMIC_SEED_ARGB &&
        config.colorTheme in listOf(ColorTheme.DEFAULT, ColorTheme.JADE, ColorTheme.INDIGO, ColorTheme.ROSE, ColorTheme.AMBER)
    ) return config.colorTheme
    return null
}

private fun presetSeedColor(config: AppearanceConfig): Color {
    val legacy = ThemeSeedPresets.all.firstOrNull { it.legacyTheme == config.colorTheme }
    if (config.customSeedArgb == FALLBACK_DYNAMIC_SEED_ARGB &&
        config.colorTheme != ColorTheme.DEFAULT && legacy != null
    ) return Color(legacy.argb)
    return Color(config.customSeedArgb)
}

/**
 * Full appearance-aware palette resolution. Static handcrafted themes stay pixel-identical for the
 * default palette style; every other combination is derived from the active seed.
 */
fun appearanceSeedColor(config: AppearanceConfig, dynamicPrimary: Color? = null): Color = when (config.colorSource) {
    ThemeColorSource.DYNAMIC -> dynamicPrimary ?: Color(FALLBACK_DYNAMIC_SEED_ARGB)
    ThemeColorSource.CUSTOM -> Color(config.customSeedArgb)
    ThemeColorSource.PRESET -> presetSeedColor(config)
}

fun resolveAppearancePalette(
    config: AppearanceConfig,
    systemDark: Boolean,
    dynamicPrimary: Color? = null,
): LintiPalette {
    val dark = when (config.appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    val staticTheme = legacyStaticThemeFor(config)
    if (staticTheme != null) {
        return when {
            dark -> staticTheme.palette(dark = true)
            config.eyeCarePaper -> staticTheme.eyeCarePalette()
            else -> staticTheme.palette(dark = false)
        }
    }
    val seed = appearanceSeedColor(config, dynamicPrimary)
    return derivePaletteFromSeed(seed, dark, config.eyeCarePaper, config.paletteStyle)
}

@Composable
private fun dynamicPrimaryFor(dark: Boolean): Color? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val context = LocalContext.current
    return remember(context, dark) {
        try {
            if (dark) dynamicDarkColorScheme(context).primary else dynamicLightColorScheme(context).primary
        } catch (_: RuntimeException) {
            null
        }
    }
}

@Composable
fun rememberAppearancePalette(config: AppearanceConfig): LintiPalette {
    val systemDark = isSystemInDarkTheme()
    val dark = when (config.appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    val dynamicPrimary = if (config.colorSource == ThemeColorSource.DYNAMIC) dynamicPrimaryFor(dark) else null
    return remember(config, systemDark, dynamicPrimary) {
        resolveAppearancePalette(config, systemDark, dynamicPrimary)
    }
}

@Composable
fun rememberAppearanceSeedColor(config: AppearanceConfig): Color {
    val systemDark = isSystemInDarkTheme()
    val dark = when (config.appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    return if (config.colorSource == ThemeColorSource.DYNAMIC) {
        dynamicPrimaryFor(dark) ?: Color(FALLBACK_DYNAMIC_SEED_ARGB)
    } else {
        appearanceSeedColor(config)
    }
}

private fun legacyAppearanceConfig(
    appearanceMode: AppearanceMode,
    colorTheme: ColorTheme,
    eyeCarePaper: Boolean,
): AppearanceConfig = AppearanceConfig(
    appearanceMode = appearanceMode,
    eyeCarePaper = eyeCarePaper,
    colorSource = if (colorTheme == ColorTheme.DYNAMIC) ThemeColorSource.DYNAMIC else ThemeColorSource.PRESET,
    colorTheme = colorTheme,
    customSeedArgb = ThemeSeedPresets.all.firstOrNull { it.legacyTheme == colorTheme }?.argb
        ?: FALLBACK_DYNAMIC_SEED_ARGB,
)

private fun colorSchemeFor(palette: LintiPalette, night: Boolean): ColorScheme {
    val base = if (night) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = palette.primary,
        onPrimary = palette.onPrimary,
        primaryContainer = palette.primarySoft,
        onPrimaryContainer = palette.primary,
        inversePrimary = inversePrimaryFor(palette, night),
        secondary = palette.textSecondary,
        onSecondary = palette.surface,
        secondaryContainer = palette.primarySoft,
        onSecondaryContainer = palette.primary,
        tertiary = palette.aiAccent,
        onTertiary = palette.surface,
        tertiaryContainer = palette.aiSoft,
        onTertiaryContainer = palette.aiAccent,
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.background,
        surfaceBright = palette.surface,
        surfaceDim = palette.background,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainerLowest = palette.surfaceLowest,
        surfaceContainerLow = palette.surfaceLow,
        surfaceContainer = palette.surfaceContainer,
        surfaceContainerHigh = palette.surfaceHigh,
        surfaceContainerHighest = palette.surfaceHighest,
        outline = palette.textSecondary,
        outlineVariant = palette.line,
        error = palette.error,
        onError = palette.onError,
        errorContainer = palette.errorSoft,
        onErrorContainer = palette.error,
        inverseSurface = palette.textPrimary,
        inverseOnSurface = palette.surface,
        surfaceTint = Color.Transparent,
        scrim = Color(0xFF0A0D12),
    )
}

private fun inversePrimaryContrastRatio(first: Color, second: Color): Float {
    val lighter = maxOf(first.luminance(), second.luminance())
    val darker = minOf(first.luminance(), second.luminance())
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun inversePrimaryFor(palette: LintiPalette, night: Boolean): Color {
    val primaryCandidate = if (night) palette.primarySoft else palette.heroAccent
    if (inversePrimaryContrastRatio(primaryCandidate, palette.textPrimary) >= 4.5f) return primaryCandidate
    val fallbackCandidate = if (night) palette.onPrimary else palette.onHeroContainer
    return if (inversePrimaryContrastRatio(fallbackCandidate, palette.textPrimary) >= 4.5f) {
        fallbackCandidate
    } else {
        bestOnColor(palette.textPrimary)
    }
}

private val LintiTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        lineHeight = 40.sp,
        letterSpacing = (-1.0).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 29.sp,
        lineHeight = 35.sp,
        letterSpacing = (-0.65).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 29.sp,
        letterSpacing = (-0.4).sp,
        fontFeatureSettings = "tnum",
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp,
        fontFeatureSettings = "tnum",
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
        fontFeatureSettings = "tnum",
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.15).sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        letterSpacing = (-0.05).sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        letterSpacing = (-0.15).sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        letterSpacing = (-0.1).sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
)

fun buildLintiTypography(appFontFamily: AppFontFamily, customFontFamily: FontFamily? = null): Typography {
    val family = when (appFontFamily) {
        AppFontFamily.SYSTEM -> FontFamily.SansSerif
        AppFontFamily.SERIF -> FontFamily.Serif
        AppFontFamily.MONOSPACE -> FontFamily.Monospace
        AppFontFamily.CUSTOM -> customFontFamily ?: FontFamily.SansSerif
    }
    fun TextStyle.withFamily(): TextStyle = copy(fontFamily = family)
    return LintiTypography.copy(
        displayLarge = LintiTypography.displayLarge.withFamily(),
        displayMedium = LintiTypography.displayMedium.withFamily(),
        displaySmall = LintiTypography.displaySmall.withFamily(),
        headlineLarge = LintiTypography.headlineLarge.withFamily(),
        headlineMedium = LintiTypography.headlineMedium.withFamily(),
        headlineSmall = LintiTypography.headlineSmall.withFamily(),
        titleLarge = LintiTypography.titleLarge.withFamily(),
        titleMedium = LintiTypography.titleMedium.withFamily(),
        titleSmall = LintiTypography.titleSmall.withFamily(),
        bodyLarge = LintiTypography.bodyLarge.withFamily(),
        bodyMedium = LintiTypography.bodyMedium.withFamily(),
        bodySmall = LintiTypography.bodySmall.withFamily(),
        labelLarge = LintiTypography.labelLarge.withFamily(),
        labelMedium = LintiTypography.labelMedium.withFamily(),
        labelSmall = LintiTypography.labelSmall.withFamily(),
    )
}

private val LintiShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LintiTheme(
    appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    colorTheme: ColorTheme = ColorTheme.DEFAULT,
    eyeCarePaper: Boolean = false,
    appearanceConfig: AppearanceConfig? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val config = appearanceConfig ?: legacyAppearanceConfig(appearanceMode, colorTheme, eyeCarePaper)
    val dark = when (config.appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    val activePaper = !dark && config.eyeCarePaper
    val dynamicPrimary = if (config.colorSource == ThemeColorSource.DYNAMIC) dynamicPrimaryFor(dark) else null
    val palette = remember(config, systemDark, dynamicPrimary) {
        resolveAppearancePalette(config, systemDark, dynamicPrimary)
    }
    val appContext = context.applicationContext
    val customFontStore = remember(appContext) { CustomFontStore(appContext) }
    val customFontKey = if (config.fontFamily == AppFontFamily.CUSTOM) config.customFontFileName else null
    var loadedCustomFont by remember(customFontKey) { mutableStateOf<FontFamily?>(null) }
    LaunchedEffect(customFontKey, customFontStore) {
        loadedCustomFont = if (customFontKey == null) {
            null
        } else {
            customFontStore.loadCustomFontFamilyAsync(customFontKey)
        }
    }
    val typography = remember(config.fontFamily, loadedCustomFont) {
        buildLintiTypography(config.fontFamily, loadedCustomFont)
    }
    val baseDensity = LocalDensity.current
    val density = remember(baseDensity, config.textScaleMode, config.customTextScale) {
        if (config.textScaleMode == TextScaleMode.CUSTOM) {
            Density(baseDensity.density, config.customTextScale.coerceIn(0.85f, 1.35f))
        } else {
            baseDensity
        }
    }
    val scheme = remember(palette, dark) { colorSchemeFor(palette, dark) }
    DisposableEffect(config.appearanceMode, config.colorTheme, activePaper, dark) {
        val activity = context.findActivity() as? ComponentActivity
        if (activity != null) {
            val style = if (dark) {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                )
            }
            activity.enableEdgeToEdge(style, style)
        }
        onDispose { }
    }
    CompositionLocalProvider(
        LocalDensity provides density,
        LocalLintiPalette provides palette,
        LocalEyeCarePaper provides activePaper,
        LocalAppearanceConfig provides config,
        LocalLintiFilledIcons provides config.filledIcons,
        LocalLiquidGlassLevel provides config.liquidGlassLevel,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typography,
            shapes = LintiShapes,
        ) {
            CompositionLocalProvider(
                LocalRippleConfiguration provides null,
                LocalIndication provides LintiPressIndication.Card,
            ) {
                content()
            }
        }
    }
}

/** Shared page backdrop: the content remains transparent so the subtle surface tint can show through. */
@Composable
fun LintiPageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val palette = LocalLintiPalette.current
    val distance = with(LocalDensity.current) { 64.dp.toPx() }
    val headerScroll = remember(distance) { LintiHeaderScrollState(distance) }
    val connection = remember(headerScroll) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                headerScroll.onScroll(consumed.y)
                return Offset.Zero
            }
        }
    }
    CompositionLocalProvider(LocalContentColor provides palette.textPrimary, LocalLintiHeaderScroll provides headerScroll) {
        Box(
            modifier
                .fillMaxSize()
                .nestedScroll(connection)
                .background(Brush.verticalGradient(listOf(palette.backgroundTop, palette.backgroundBottom))),
            content = content,
        )
    }
}
