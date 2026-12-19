package com.xjb.linti.domain

enum class AppearanceMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
}

enum class ColorTheme(val label: String) {
    DEFAULT("默认"),
    JADE("青绿"),
    INDIGO("靛蓝"),
    ROSE("玫瑰"),
    AMBER("琥珀"),
    DYNAMIC("动态取色"),
}

enum class FontScale(val factor: Float, val label: String) {
    SMALL(0.875f, "小"),
    STANDARD(1.0f, "标准"),
    LARGE(1.125f, "大"),
    EXTRA_LARGE(1.25f, "较大"),
}

enum class PaletteStyle(val label: String) {
    DEFAULT("默认克制"),
    VIBRANT("鲜明"),
    SOFT("柔和"),
    MONOCHROME("单色极简"),
}

enum class BottomBarStyle(val label: String) {
    FLOATING("悬浮"),
    FIXED("固定"),
}

enum class TabTransitionStyle(val label: String) {
    SLIDE("滑动"),
    FADE("淡入"),
    NONE("无"),
}

enum class LiquidGlassLevel(val label: String) {
    NONE("无"),
    STANDARD("标准"),
    EXTREME("极致"),
}

enum class AppFontFamily(val label: String) {
    SYSTEM("默认"),
    SERIF("书卷衬线"),
    MONOSPACE("清晰等宽"),
    CUSTOM("自定义字体"),
}

enum class TextScaleMode(val label: String) {
    SYSTEM("跟随系统"),
    CUSTOM("自定义"),
}

enum class ThemeColorSource {
    DYNAMIC,
    PRESET,
    CUSTOM,
}

data class ThemeSeedPreset(
    val id: String,
    val label: String,
    val argb: Int,
    val legacyTheme: ColorTheme? = null,
)

object ThemeSeedPresets {
    val all: List<ThemeSeedPreset> = listOf(
        ThemeSeedPreset("cobalt", "钴蓝", 0xFF1D4ED8.toInt(), ColorTheme.DEFAULT),
        ThemeSeedPreset("vermilion", "朱橙", 0xFFEA580C.toInt()),
        ThemeSeedPreset("sky", "晴空", 0xFF0284C7.toInt()),
        ThemeSeedPreset("indigo", "靛紫", 0xFF4F46E5.toInt(), ColorTheme.INDIGO),
        ThemeSeedPreset("rose", "玫瑰", 0xFFE11D48.toInt(), ColorTheme.ROSE),
        ThemeSeedPreset("crimson", "绯红", 0xFFEF4444.toInt()),
        ThemeSeedPreset("amber", "琥珀", 0xFFD97706.toInt(), ColorTheme.AMBER),
        ThemeSeedPreset("jade", "翠玉", 0xFF15803D.toInt(), ColorTheme.JADE),
        ThemeSeedPreset("slate", "石墨", 0xFF64748B.toInt()),
    )
}

data class AppearanceConfig(
    val appearanceMode: AppearanceMode = AppearanceMode.SYSTEM,
    val eyeCarePaper: Boolean = false,
    val colorSource: ThemeColorSource = ThemeColorSource.PRESET,
    val colorTheme: ColorTheme = ColorTheme.DEFAULT,
    val customSeedArgb: Int = 0xFF1D4ED8.toInt(),
    val paletteStyle: PaletteStyle = PaletteStyle.DEFAULT,
    val bottomBarStyle: BottomBarStyle = BottomBarStyle.FLOATING,
    val tabTransitionStyle: TabTransitionStyle = TabTransitionStyle.FADE,
    val liquidGlassLevel: LiquidGlassLevel = LiquidGlassLevel.STANDARD,
    val sheetBackdropBlur: Boolean = true,
    val filledIcons: Boolean = false,
    val fontFamily: AppFontFamily = AppFontFamily.SYSTEM,
    val customFontName: String? = null,
    val customFontFileName: String? = null,
    val textScaleMode: TextScaleMode = TextScaleMode.SYSTEM,
    val customTextScale: Float = 1.0f,
)
