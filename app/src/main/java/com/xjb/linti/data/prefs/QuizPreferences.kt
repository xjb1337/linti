package com.xjb.linti.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.TabTransitionStyle
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
import com.xjb.linti.domain.ThemeSeedPresets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class ExamRules(
    val shuffleOptions: Boolean = true,
    val wrongFirst: Boolean = true,
    val unansweredFirst: Boolean = false,
    val showAnswerAfterAnswer: Boolean = false,
    val multiSelectRule: MultiSelectRule = MultiSelectRule.LESS_NO_SCORE,
)

class QuizPreferences(
    context: Context,
    private val backgroundExecutor: (Runnable) -> Unit = { defaultBackgroundExecutor.execute(it) },
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 0 表示关闭自动掌握；其余值是需要连续答对的次数。
    private val _masteryThreshold = MutableStateFlow(prefs.getInt(KEY_MASTERY_THRESHOLD, 2).takeIf { it in 1..5 })
    val masteryThreshold: StateFlow<Int?> = _masteryThreshold

    fun setMasteryThreshold(value: Int?) {
        require(value == null || value in 1..5)
        prefs.edit().putInt(KEY_MASTERY_THRESHOLD, value ?: 0).apply()
        _masteryThreshold.value = value
    }

    // 0 表示不限；缺失或无效的设置回退到默认值 20。
    private val _dailyNewCards = MutableStateFlow(prefs.getInt(KEY_DAILY_NEW_CARDS, 20).let { if (it in listOf(0, 10, 20, 50)) it.takeIf { value -> value != 0 } else 20 })
    val dailyNewCards: StateFlow<Int?> = _dailyNewCards

    fun setDailyNewCards(value: Int?) {
        require(value == null || value in listOf(10, 20, 50))
        prefs.edit().putInt(KEY_DAILY_NEW_CARDS, value ?: 0).apply()
        _dailyNewCards.value = value
    }

    private val _dailyStudyGoal = MutableStateFlow(readDailyStudyGoal())
    val dailyStudyGoal: StateFlow<Int?> = _dailyStudyGoal

    fun setDailyStudyGoal(value: Int?) {
        require(value == null || value in DAILY_STUDY_GOAL_OPTIONS)
        prefs.edit().putInt(KEY_DAILY_STUDY_GOAL, value ?: 0).apply()
        _dailyStudyGoal.value = value
    }

    private val _autoNextOnCorrect = MutableStateFlow(prefs.getBoolean(KEY_AUTO_NEXT, true))
    val autoNextOnCorrect: StateFlow<Boolean> = _autoNextOnCorrect

    private val _autoNextDelayMs = MutableStateFlow(readAutoNextDelayMs())
    val autoNextDelayMs: StateFlow<Long> = _autoNextDelayMs

    private val _shufflePracticeOptions = MutableStateFlow(prefs.getBoolean(KEY_SHUFFLE_PRACTICE_OPTIONS, false))
    val shufflePracticeOptions: StateFlow<Boolean> = _shufflePracticeOptions

    private val _skipMasteredInPractice = MutableStateFlow(prefs.getBoolean(KEY_SKIP_MASTERED_IN_PRACTICE, true))
    val skipMasteredInPractice: StateFlow<Boolean> = _skipMasteredInPractice

    private val _volumeKeyNavigation = MutableStateFlow(prefs.getBoolean(KEY_VOLUME_KEY_NAVIGATION, false))
    val volumeKeyNavigation: StateFlow<Boolean> = _volumeKeyNavigation

    private val _examRules = MutableStateFlow(readExamRules())
    val examRules: StateFlow<ExamRules> = _examRules

    fun setExamRules(value: ExamRules) {
        prefs.edit()
            .putBoolean(KEY_EXAM_SHUFFLE_OPTIONS, value.shuffleOptions)
            .putBoolean(KEY_EXAM_WRONG_FIRST, value.wrongFirst)
            .putBoolean(KEY_EXAM_UNANSWERED_FIRST, value.unansweredFirst)
            .putBoolean(KEY_EXAM_SHOW_ANSWER_AFTER_ANSWER, value.showAnswerAfterAnswer)
            .putString(KEY_EXAM_MULTI_SELECT_RULE, value.multiSelectRule.name)
            .apply()
        _examRules.value = value
    }

    private val _fontScale = MutableStateFlow(readFontScale())
    val fontScale: StateFlow<FontScale> = _fontScale

    private val _appearanceMode = MutableStateFlow(readAppearanceMode())
    val appearanceMode: StateFlow<AppearanceMode> = _appearanceMode

    private val _colorTheme = MutableStateFlow(readColorTheme())
    val colorTheme: StateFlow<ColorTheme> = _colorTheme

    private val _eyeCarePaperMode = MutableStateFlow(prefs.getBoolean(KEY_EYE_CARE_PAPER_MODE, false))
    val eyeCarePaperMode: StateFlow<Boolean> = _eyeCarePaperMode

    private val _appearanceConfig = MutableStateFlow(readAppearanceConfig())
    val appearanceConfig: StateFlow<AppearanceConfig> = _appearanceConfig

    private val _pinnedBanks = MutableStateFlow(
        prefs.getStringSet("pinned_banks", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
    )
    val pinnedBanks: StateFlow<Set<Long>> = _pinnedBanks

    fun togglePinnedBank(id: Long) {
        val current = _pinnedBanks.value
        val next = if (id in current) current - id else current + id
        prefs.edit().putStringSet("pinned_banks", next.map { it.toString() }.toSet()).apply()
        _pinnedBanks.value = next
    }

    private val _activeBankId = MutableStateFlow(readActiveBankId())
    val activeBankId: StateFlow<Long?> = _activeBankId

    private val _autoCheckUpdates = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true))
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates

    var hideReciteAnswers: Boolean
        get() = prefs.getBoolean("hide_recite_answers", false)
        set(value) { prefs.edit().putBoolean("hide_recite_answers", value).apply() }

    fun consumeEliminationHint(): Boolean {
        if (prefs.getBoolean("elimination_hint_seen", false)) return false
        prefs.edit().putBoolean("elimination_hint_seen", true).apply()
        return true
    }

    fun setAutoNextOnCorrect(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_NEXT, value).apply()
        _autoNextOnCorrect.value = value
    }

    fun setAutoNextDelayMs(value: Long) {
        require(value in AUTO_NEXT_DELAY_OPTIONS)
        prefs.edit().putLong(KEY_AUTO_NEXT_DELAY_MS, value).apply()
        _autoNextDelayMs.value = value
    }

    fun setShufflePracticeOptions(value: Boolean) {
        prefs.edit().putBoolean(KEY_SHUFFLE_PRACTICE_OPTIONS, value).apply()
        _shufflePracticeOptions.value = value
    }

    fun setSkipMasteredInPractice(value: Boolean) {
        prefs.edit().putBoolean(KEY_SKIP_MASTERED_IN_PRACTICE, value).apply()
        _skipMasteredInPractice.value = value
    }

    fun setVolumeKeyNavigation(value: Boolean) {
        prefs.edit().putBoolean(KEY_VOLUME_KEY_NAVIGATION, value).apply()
        _volumeKeyNavigation.value = value
    }

    fun setFontScale(value: FontScale) {
        prefs.edit().putString(KEY_FONT_SCALE, value.name).apply()
        _fontScale.value = value
    }

    fun setAppearanceMode(value: AppearanceMode) {
        prefs.edit().putString(KEY_APPEARANCE_MODE, value.name).apply()
        _appearanceMode.value = value
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setColorTheme(value: ColorTheme) {
        val editor = prefs.edit()
            .putString(KEY_COLOR_THEME, value.name)
            .putString(
                KEY_THEME_COLOR_SOURCE,
                if (value == ColorTheme.DYNAMIC) ThemeColorSource.DYNAMIC.name else ThemeColorSource.PRESET.name,
            )
        if (value != ColorTheme.DYNAMIC) {
            ThemeSeedPresets.all.firstOrNull { it.legacyTheme == value }?.let { editor.putInt(KEY_CUSTOM_SEED_ARGB, it.argb) }
        }
        editor.apply()
        _colorTheme.value = value
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setEyeCarePaperMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_EYE_CARE_PAPER_MODE, enabled).apply()
        _eyeCarePaperMode.value = enabled
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setThemeColorSource(value: ThemeColorSource) {
        prefs.edit().putString(KEY_THEME_COLOR_SOURCE, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setCustomSeedArgb(value: Int) {
        prefs.edit()
            .putInt(KEY_CUSTOM_SEED_ARGB, value or OPAQUE_ALPHA)
            .putString(KEY_THEME_COLOR_SOURCE, ThemeColorSource.CUSTOM.name)
            .apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun selectThemePreset(id: String) {
        val preset = ThemeSeedPresets.all.firstOrNull { it.id == id } ?: return
        val editor = prefs.edit()
            .putString(KEY_THEME_COLOR_SOURCE, ThemeColorSource.PRESET.name)
            .putInt(KEY_CUSTOM_SEED_ARGB, preset.argb)
            .putString(KEY_COLOR_THEME, (preset.legacyTheme ?: ColorTheme.DEFAULT).name)
        editor.apply()
        _colorTheme.value = preset.legacyTheme ?: ColorTheme.DEFAULT
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setPaletteStyle(value: PaletteStyle) {
        prefs.edit().putString(KEY_PALETTE_STYLE, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setBottomBarStyle(value: BottomBarStyle) {
        prefs.edit().putString(KEY_BOTTOM_BAR_STYLE, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setTabTransitionStyle(value: TabTransitionStyle) {
        prefs.edit().putString(KEY_TAB_TRANSITION_STYLE, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setLiquidGlassLevel(value: LiquidGlassLevel) {
        prefs.edit().putString(KEY_LIQUID_GLASS_LEVEL, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setSheetBackdropBlur(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHEET_BACKDROP_BLUR, enabled).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setFilledIcons(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FILLED_ICONS, enabled).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setAppFontFamily(value: AppFontFamily) {
        prefs.edit().putString(KEY_APP_FONT_FAMILY, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setCustomFontName(value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(KEY_CUSTOM_FONT_NAME) else editor.putString(KEY_CUSTOM_FONT_NAME, value)
        editor.apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setCustomFontFileName(value: String?) {
        require(value == null || isSafeFontFileName(value)) { "非法的自定义字体文件名" }
        val editor = prefs.edit()
        if (value == null) editor.remove(KEY_CUSTOM_FONT_FILE_NAME) else editor.putString(KEY_CUSTOM_FONT_FILE_NAME, value)
        editor.apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setTextScaleMode(value: TextScaleMode) {
        prefs.edit().putString(KEY_TEXT_SCALE_MODE, value.name).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun setCustomTextScale(value: Float) {
        prefs.edit().putFloat(KEY_CUSTOM_TEXT_SCALE, quantizeTextScale(value)).apply()
        _appearanceConfig.value = readAppearanceConfig()
    }

    fun resetAppearanceDefaults() {
        val defaults = AppearanceConfig()
        prefs.edit()
            .putString(KEY_APPEARANCE_MODE, defaults.appearanceMode.name)
            .putBoolean(KEY_EYE_CARE_PAPER_MODE, defaults.eyeCarePaper)
            .putString(KEY_THEME_COLOR_SOURCE, defaults.colorSource.name)
            .putString(KEY_COLOR_THEME, defaults.colorTheme.name)
            .putInt(KEY_CUSTOM_SEED_ARGB, defaults.customSeedArgb)
            .putString(KEY_PALETTE_STYLE, defaults.paletteStyle.name)
            .putString(KEY_BOTTOM_BAR_STYLE, defaults.bottomBarStyle.name)
            .putString(KEY_TAB_TRANSITION_STYLE, defaults.tabTransitionStyle.name)
            .putString(KEY_LIQUID_GLASS_LEVEL, defaults.liquidGlassLevel.name)
            .putBoolean(KEY_SHEET_BACKDROP_BLUR, defaults.sheetBackdropBlur)
            .putBoolean(KEY_FILLED_ICONS, defaults.filledIcons)
            .putString(KEY_APP_FONT_FAMILY, defaults.fontFamily.name)
            .remove(KEY_CUSTOM_FONT_NAME)
            .remove(KEY_CUSTOM_FONT_FILE_NAME)
            .putString(KEY_TEXT_SCALE_MODE, defaults.textScaleMode.name)
            .putFloat(KEY_CUSTOM_TEXT_SCALE, defaults.customTextScale)
            .putString(KEY_FONT_SCALE, FontScale.STANDARD.name)
            .apply()
        _appearanceMode.value = defaults.appearanceMode
        _eyeCarePaperMode.value = defaults.eyeCarePaper
        _colorTheme.value = defaults.colorTheme
        _fontScale.value = FontScale.STANDARD
        _appearanceConfig.value = readAppearanceConfig()
        backgroundExecutor(Runnable { CustomFontStore(appContext).clearCustomFonts() })
    }

    fun setActiveBankId(bankId: Long?) {
        require(bankId == null || bankId > 0L)
        val editor = prefs.edit()
        if (bankId == null) {
            editor.remove(KEY_ACTIVE_BANK_ID)
        } else {
            editor.putLong(KEY_ACTIVE_BANK_ID, bankId)
        }
        editor.apply()
        _activeBankId.value = bankId
    }

    fun setAutoCheckUpdates(value: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, value).apply()
        _autoCheckUpdates.value = value
    }

    private fun readDailyStudyGoal(): Int? {
        val stored = prefs.getInt(KEY_DAILY_STUDY_GOAL, DEFAULT_DAILY_STUDY_GOAL)
        return when {
            stored == 0 -> null
            stored in DAILY_STUDY_GOAL_OPTIONS -> stored
            else -> DEFAULT_DAILY_STUDY_GOAL
        }
    }

    private fun readAutoNextDelayMs(): Long {
        val stored = prefs.getLong(KEY_AUTO_NEXT_DELAY_MS, DEFAULT_AUTO_NEXT_DELAY_MS)
        return if (stored in AUTO_NEXT_DELAY_OPTIONS) stored else DEFAULT_AUTO_NEXT_DELAY_MS
    }

    private fun readFontScale(): FontScale =
        FontScale.entries.firstOrNull { it.name == prefs.getString(KEY_FONT_SCALE, null) }
            ?: FontScale.STANDARD

    private fun readAppearanceMode(): AppearanceMode {
        AppearanceMode.entries.firstOrNull {
            it.name == prefs.getString(KEY_APPEARANCE_MODE, null)
        }?.let { return it }
        return when (prefs.getString(KEY_LEGACY_READING_MODE, null)) {
            "NIGHT" -> AppearanceMode.DARK
            "EYE_CARE" -> AppearanceMode.LIGHT
            else -> AppearanceMode.SYSTEM
        }
    }

    private fun readColorTheme(): ColorTheme =
        ColorTheme.entries.firstOrNull { it.name == prefs.getString(KEY_COLOR_THEME, null) }
            ?: ColorTheme.DEFAULT

    private fun readThemeColorSource(): ThemeColorSource {
        ThemeColorSource.entries.firstOrNull { it.name == prefs.getString(KEY_THEME_COLOR_SOURCE, null) }
            ?.let { return it }
        return if (readColorTheme() == ColorTheme.DYNAMIC) ThemeColorSource.DYNAMIC else ThemeColorSource.PRESET
    }

    private fun readPaletteStyle(): PaletteStyle =
        PaletteStyle.entries.firstOrNull { it.name == prefs.getString(KEY_PALETTE_STYLE, null) }
            ?: PaletteStyle.DEFAULT

    private fun readBottomBarStyle(): BottomBarStyle =
        BottomBarStyle.entries.firstOrNull { it.name == prefs.getString(KEY_BOTTOM_BAR_STYLE, null) }
            ?: BottomBarStyle.FLOATING

    private fun readTabTransitionStyle(): TabTransitionStyle =
        TabTransitionStyle.entries.firstOrNull { it.name == prefs.getString(KEY_TAB_TRANSITION_STYLE, null) }
            ?: TabTransitionStyle.FADE

    private fun readLiquidGlassLevel(): LiquidGlassLevel =
        LiquidGlassLevel.entries.firstOrNull { it.name == prefs.getString(KEY_LIQUID_GLASS_LEVEL, null) }
            ?: LiquidGlassLevel.STANDARD

    private fun readAppFontFamily(): AppFontFamily =
        AppFontFamily.entries.firstOrNull { it.name == prefs.getString(KEY_APP_FONT_FAMILY, null) }
            ?: AppFontFamily.SYSTEM

    private fun readTextScaleMode(): TextScaleMode =
        TextScaleMode.entries.firstOrNull { it.name == prefs.getString(KEY_TEXT_SCALE_MODE, null) }
            ?: TextScaleMode.SYSTEM

    private fun readCustomTextScale(): Float {
        val raw = prefs.getFloat(KEY_CUSTOM_TEXT_SCALE, 1.0f)
        return if (raw.isNaN() || raw.isInfinite()) 1.0f else quantizeTextScale(raw)
    }

    private fun quantizeTextScale(value: Float): Float {
        val clamped = value.coerceIn(0.85f, 1.35f)
        val step = ((clamped - 0.85f) / 0.05f).roundToInt().coerceIn(0, 10)
        return ((0.85f + step * 0.05f) * 100f).roundToInt() / 100f
    }

    private fun isSafeFontFileName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')

    private fun readAppearanceConfig(): AppearanceConfig = AppearanceConfig(
        appearanceMode = _appearanceMode.value,
        eyeCarePaper = _eyeCarePaperMode.value,
        colorSource = readThemeColorSource(),
        colorTheme = _colorTheme.value,
        customSeedArgb = prefs.getInt(KEY_CUSTOM_SEED_ARGB, DEFAULT_CUSTOM_SEED_ARGB) or OPAQUE_ALPHA,
        paletteStyle = readPaletteStyle(),
        bottomBarStyle = readBottomBarStyle(),
        tabTransitionStyle = readTabTransitionStyle(),
        liquidGlassLevel = readLiquidGlassLevel(),
        sheetBackdropBlur = prefs.getBoolean(KEY_SHEET_BACKDROP_BLUR, true),
        filledIcons = prefs.getBoolean(KEY_FILLED_ICONS, false),
        fontFamily = readAppFontFamily(),
        customFontName = prefs.getString(KEY_CUSTOM_FONT_NAME, null),
        customFontFileName = prefs.getString(KEY_CUSTOM_FONT_FILE_NAME, null)?.takeIf(::isSafeFontFileName),
        textScaleMode = readTextScaleMode(),
        customTextScale = readCustomTextScale(),
    )

    private fun readActiveBankId(): Long? =
        prefs.getLong(KEY_ACTIVE_BANK_ID, NO_ACTIVE_BANK_ID).takeIf { it > 0L }

    private fun readExamRules(): ExamRules = ExamRules(
        shuffleOptions = prefs.getBoolean(KEY_EXAM_SHUFFLE_OPTIONS, true),
        wrongFirst = prefs.getBoolean(KEY_EXAM_WRONG_FIRST, true),
        unansweredFirst = prefs.getBoolean(KEY_EXAM_UNANSWERED_FIRST, false),
        showAnswerAfterAnswer = prefs.getBoolean(KEY_EXAM_SHOW_ANSWER_AFTER_ANSWER, false),
        multiSelectRule = MultiSelectRule.entries.firstOrNull {
            it.name == prefs.getString(KEY_EXAM_MULTI_SELECT_RULE, null)
        } ?: MultiSelectRule.LESS_NO_SCORE,
    )

    companion object {
        const val DEFAULT_AUTO_NEXT_DELAY_MS = 600L
        val AUTO_NEXT_DELAY_OPTIONS = listOf(600L, 1200L, 2000L)
        const val DEFAULT_DAILY_STUDY_GOAL = 30
        val DAILY_STUDY_GOAL_OPTIONS = listOf(20, 30, 50, 100)

        private const val FILE_NAME = "linti_quiz_prefs"
        private const val KEY_DAILY_NEW_CARDS = "dailyNewCards"
        private const val KEY_DAILY_STUDY_GOAL = "daily_study_goal"
        private const val KEY_MASTERY_THRESHOLD = "masteryThreshold"
        private const val KEY_AUTO_NEXT = "autoNextOnCorrect"
        private const val KEY_AUTO_NEXT_DELAY_MS = "auto_next_delay_ms"
        private const val KEY_SHUFFLE_PRACTICE_OPTIONS = "shuffle_practice_options"
        private const val KEY_SKIP_MASTERED_IN_PRACTICE = "skip_mastered_in_practice"
        private const val KEY_VOLUME_KEY_NAVIGATION = "volume_key_navigation"
        private const val KEY_FONT_SCALE = "fontScale"
        private const val KEY_APPEARANCE_MODE = "appearanceMode"
        private const val KEY_COLOR_THEME = "colorTheme"
        private const val KEY_EYE_CARE_PAPER_MODE = "eye_care_paper_mode"
        private const val KEY_ACTIVE_BANK_ID = "active_bank_id"
        private const val NO_ACTIVE_BANK_ID = -1L
        private const val KEY_AUTO_CHECK_UPDATES = "autoCheckUpdates"
        private const val KEY_LEGACY_READING_MODE = "readingMode"

        private const val KEY_THEME_COLOR_SOURCE = "theme_color_source"
        private const val KEY_CUSTOM_SEED_ARGB = "custom_seed_argb"
        private const val KEY_PALETTE_STYLE = "palette_style"
        private const val KEY_BOTTOM_BAR_STYLE = "bottom_bar_style"
        private const val KEY_TAB_TRANSITION_STYLE = "tab_transition_style"
        private const val KEY_LIQUID_GLASS_LEVEL = "liquid_glass_level"
        private const val KEY_SHEET_BACKDROP_BLUR = "sheet_backdrop_blur"
        private const val KEY_FILLED_ICONS = "filled_icons"
        private const val KEY_APP_FONT_FAMILY = "app_font_family"
        private const val KEY_CUSTOM_FONT_NAME = "custom_font_name"
        private const val KEY_CUSTOM_FONT_FILE_NAME = "custom_font_file_name"
        private const val KEY_TEXT_SCALE_MODE = "text_scale_mode"
        private const val KEY_CUSTOM_TEXT_SCALE = "custom_text_scale"
        private const val KEY_EXAM_SHUFFLE_OPTIONS = "exam_shuffle_options"
        private const val KEY_EXAM_WRONG_FIRST = "exam_wrong_first"
        private const val KEY_EXAM_UNANSWERED_FIRST = "exam_unanswered_first"
        private const val KEY_EXAM_SHOW_ANSWER_AFTER_ANSWER = "exam_show_answer_after_answer"
        private const val KEY_EXAM_MULTI_SELECT_RULE = "exam_multi_select_rule"
        private val DEFAULT_CUSTOM_SEED_ARGB = 0xFF1D4ED8.toInt()
        private val OPAQUE_ALPHA = 0xFF000000.toInt()
        private val defaultBackgroundExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "linti-prefs-bg").apply { isDaemon = true }
        }
    }
}
