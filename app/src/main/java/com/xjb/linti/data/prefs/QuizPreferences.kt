package com.xjb.linti.data.prefs

import android.content.Context
import android.content.SharedPreferences
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.FontScale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class QuizPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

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

    private val _fontScale = MutableStateFlow(readFontScale())
    val fontScale: StateFlow<FontScale> = _fontScale

    private val _appearanceMode = MutableStateFlow(readAppearanceMode())
    val appearanceMode: StateFlow<AppearanceMode> = _appearanceMode

    private val _colorTheme = MutableStateFlow(readColorTheme())
    val colorTheme: StateFlow<ColorTheme> = _colorTheme

    private val _autoCheckUpdates = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true))
    val autoCheckUpdates: StateFlow<Boolean> = _autoCheckUpdates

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

    fun setFontScale(value: FontScale) {
        prefs.edit().putString(KEY_FONT_SCALE, value.name).apply()
        _fontScale.value = value
    }

    fun setAppearanceMode(value: AppearanceMode) {
        prefs.edit().putString(KEY_APPEARANCE_MODE, value.name).apply()
        _appearanceMode.value = value
    }

    fun setColorTheme(value: ColorTheme) {
        prefs.edit().putString(KEY_COLOR_THEME, value.name).apply()
        _colorTheme.value = value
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
        private const val KEY_FONT_SCALE = "fontScale"
        private const val KEY_APPEARANCE_MODE = "appearanceMode"
        private const val KEY_COLOR_THEME = "colorTheme"
        private const val KEY_AUTO_CHECK_UPDATES = "autoCheckUpdates"
        private const val KEY_LEGACY_READING_MODE = "readingMode"
    }
}
