package com.xjb.linti.ui

import android.view.KeyEvent

/**
 * 进程级音量键切题与外接键盘快捷键分发器。
 * 键盘快捷键在浮层、输入框或 IME 聚焦时自动停用，不劫持组合键。
 */
object VolumeKeyDispatcher {
    enum class QuizShortcut {
        SELECT_OPTION,
        ELIMINATE_OPTION,
        CONFIRM_OR_NEXT,
        PREV,
        NEXT,
        FAVORITE,
        NOTE,
        MASTERED,
        TOGGLE_MATERIAL,
        TOGGLE_FLAG,
        HELP,
    }

    data class ShortcutMatch(
        val shortcut: QuizShortcut,
        val optionIndex: Int = -1,
    )

    class Registration internal constructor(
        @Volatile internal var enabled: Boolean,
        @Volatile internal var keyboardEnabled: Boolean,
        internal val onNext: () -> Unit,
        internal val onPrev: () -> Unit,
        internal val onSelectOption: ((Int) -> Boolean)? = null,
        internal val onConfirmOrNext: (() -> Boolean)? = null,
        internal val onToggleEliminate: ((Int) -> Boolean)? = null,
        internal val onFavorite: (() -> Boolean)? = null,
        internal val onNote: (() -> Boolean)? = null,
        internal val onMastered: (() -> Boolean)? = null,
        internal val onToggleMaterial: (() -> Boolean)? = null,
        internal val onToggleHelp: (() -> Boolean)? = null,
        internal val onToggleFlag: (() -> Boolean)? = null,
    )

    private val lock = Any()
    private val stack = ArrayList<Registration>()

    fun register(
        enabled: Boolean,
        onNext: () -> Unit,
        onPrev: () -> Unit,
        keyboardEnabled: Boolean = false,
        onSelectOption: ((Int) -> Boolean)? = null,
        onConfirmOrNext: (() -> Boolean)? = null,
        onToggleEliminate: ((Int) -> Boolean)? = null,
        onFavorite: (() -> Boolean)? = null,
        onNote: (() -> Boolean)? = null,
        onMastered: (() -> Boolean)? = null,
        onToggleMaterial: (() -> Boolean)? = null,
        onToggleHelp: (() -> Boolean)? = null,
        onToggleFlag: (() -> Boolean)? = null,
    ): Registration {
        val reg = Registration(
            enabled = enabled,
            keyboardEnabled = keyboardEnabled,
            onNext = onNext,
            onPrev = onPrev,
            onSelectOption = onSelectOption,
            onConfirmOrNext = onConfirmOrNext,
            onToggleEliminate = onToggleEliminate,
            onFavorite = onFavorite,
            onNote = onNote,
            onMastered = onMastered,
            onToggleMaterial = onToggleMaterial,
            onToggleHelp = onToggleHelp,
            onToggleFlag = onToggleFlag,
        )
        synchronized(lock) { stack.add(reg) }
        return reg
    }

    fun updateEnabled(registration: Registration, enabled: Boolean) {
        registration.enabled = enabled
    }

    fun updateKeyboardEnabled(registration: Registration, enabled: Boolean) {
        registration.keyboardEnabled = enabled
    }

    fun unregister(registration: Registration) {
        synchronized(lock) { stack.remove(registration) }
    }

    fun resolveShortcut(keyCode: Int): ShortcutMatch? = when (keyCode) {
        KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 0)
        KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 1)
        KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 2)
        KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 3)
        KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 4)
        KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 ->
            ShortcutMatch(QuizShortcut.SELECT_OPTION, 5)
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE ->
            ShortcutMatch(QuizShortcut.CONFIRM_OR_NEXT)
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_K ->
            ShortcutMatch(QuizShortcut.PREV)
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_J ->
            ShortcutMatch(QuizShortcut.NEXT)
        else -> null
    }

    fun resolveKeyboardShortcut(
        keyCode: Int,
        metaState: Int = 0,
    ): ShortcutMatch? {
        val shiftDown = (metaState and (
            KeyEvent.META_SHIFT_ON or
                KeyEvent.META_SHIFT_LEFT_ON or
                KeyEvent.META_SHIFT_RIGHT_ON
            )) != 0
        val optionIndex = when (keyCode) {
            KeyEvent.KEYCODE_A -> 0
            KeyEvent.KEYCODE_B -> 1
            KeyEvent.KEYCODE_C -> 2
            KeyEvent.KEYCODE_D -> 3
            KeyEvent.KEYCODE_E -> 4
            KeyEvent.KEYCODE_F -> 5
            else -> -1
        }
        if (optionIndex >= 0) {
            return ShortcutMatch(
                shortcut = if (shiftDown) QuizShortcut.ELIMINATE_OPTION else QuizShortcut.SELECT_OPTION,
                optionIndex = optionIndex,
            )
        }
        if (keyCode == KeyEvent.KEYCODE_SLASH && shiftDown) {
            return ShortcutMatch(QuizShortcut.HELP)
        }
        if (shiftDown) return null
        val numberedIndex = when (keyCode) {
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 0
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 1
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 2
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 3
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 4
            KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 5
            else -> -1
        }
        if (numberedIndex >= 0) {
            return ShortcutMatch(QuizShortcut.SELECT_OPTION, numberedIndex)
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE ->
                ShortcutMatch(QuizShortcut.CONFIRM_OR_NEXT)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_K ->
                ShortcutMatch(QuizShortcut.PREV)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_J ->
                ShortcutMatch(QuizShortcut.NEXT)
            KeyEvent.KEYCODE_S -> ShortcutMatch(QuizShortcut.FAVORITE)
            KeyEvent.KEYCODE_N -> ShortcutMatch(QuizShortcut.NOTE)
            KeyEvent.KEYCODE_X -> ShortcutMatch(QuizShortcut.MASTERED)
            KeyEvent.KEYCODE_M -> ShortcutMatch(QuizShortcut.TOGGLE_MATERIAL)
            else -> null
        }
    }

    fun dispatchKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        metaState: Int = 0,
        inputFocused: Boolean = false,
    ): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            val active = synchronized(lock) { stack.lastOrNull() } ?: return false
            if (!active.enabled) return false
            return when (action) {
                KeyEvent.ACTION_DOWN -> {
                    if (repeatCount == 0) {
                        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) active.onPrev() else active.onNext()
                    }
                    true
                }
                KeyEvent.ACTION_UP -> true
                else -> false
            }
        }
        return dispatchKeyboardShortcut(keyCode, action, repeatCount, metaState, inputFocused)
    }

    fun dispatchKeyboardShortcut(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        metaState: Int = 0,
        inputFocused: Boolean = false,
    ): Boolean {
        if (inputFocused) return false
        val unsupportedModifiers = KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON or KeyEvent.META_META_ON
        if ((metaState and unsupportedModifiers) != 0) return false
        val active = synchronized(lock) { stack.lastOrNull() } ?: return false
        if (!active.keyboardEnabled) return false
        val match = resolveKeyboardShortcut(keyCode, metaState) ?: return false
        val supported = when (match.shortcut) {
            QuizShortcut.SELECT_OPTION ->
                active.onSelectOption != null || (keyCode == KeyEvent.KEYCODE_F && active.onToggleFlag != null)
            QuizShortcut.ELIMINATE_OPTION -> active.onToggleEliminate != null
            QuizShortcut.CONFIRM_OR_NEXT -> active.onConfirmOrNext != null
            QuizShortcut.PREV, QuizShortcut.NEXT -> true
            QuizShortcut.FAVORITE -> active.onFavorite != null
            QuizShortcut.NOTE -> active.onNote != null
            QuizShortcut.MASTERED -> active.onMastered != null
            QuizShortcut.TOGGLE_MATERIAL -> active.onToggleMaterial != null
            QuizShortcut.TOGGLE_FLAG -> active.onToggleFlag != null
            QuizShortcut.HELP -> active.onToggleHelp != null
        }
        if (!supported) return false
        fun perform(): Boolean = when (match.shortcut) {
            QuizShortcut.SELECT_OPTION -> {
                val selected = active.onSelectOption?.invoke(match.optionIndex) ?: false
                if (!selected && keyCode == KeyEvent.KEYCODE_F) {
                    active.onToggleFlag?.invoke() ?: false
                } else {
                    selected
                }
            }
            QuizShortcut.ELIMINATE_OPTION -> active.onToggleEliminate?.invoke(match.optionIndex) ?: false
            QuizShortcut.CONFIRM_OR_NEXT -> active.onConfirmOrNext?.invoke() ?: false
            QuizShortcut.PREV -> {
                active.onPrev()
                true
            }
            QuizShortcut.NEXT -> {
                active.onNext()
                true
            }
            QuizShortcut.FAVORITE -> active.onFavorite?.invoke() ?: false
            QuizShortcut.NOTE -> active.onNote?.invoke() ?: false
            QuizShortcut.MASTERED -> active.onMastered?.invoke() ?: false
            QuizShortcut.TOGGLE_MATERIAL -> active.onToggleMaterial?.invoke() ?: false
            QuizShortcut.TOGGLE_FLAG -> active.onToggleFlag?.invoke() ?: false
            QuizShortcut.HELP -> active.onToggleHelp?.invoke() ?: false
        }
        return when (action) {
            KeyEvent.ACTION_DOWN -> if (repeatCount == 0) {
                perform()
            } else {
                match.shortcut == QuizShortcut.PREV || match.shortcut == QuizShortcut.NEXT
            }
            KeyEvent.ACTION_UP -> true
            else -> false
        }
    }
}
