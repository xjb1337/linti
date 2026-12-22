package com.xjb.linti.ui

import android.view.KeyEvent

/**
 * 进程级音量键切题与外接键盘快捷键分发器。
 * - 音量键：仅在注册方处于答题页、音量键开关打开且无任何浮层/输入框焦点时消费。
 * - 外接键盘快捷键（A–F / 1–6 / Enter / Space / ArrowLeft / ArrowRight）：
 *   仅在注册方处于答题页且无任何浮层/输入框焦点时消费，且不劫持输入法或组合键。
 */
object VolumeKeyDispatcher {
    enum class QuizShortcut {
        SELECT_OPTION,
        CONFIRM_OR_NEXT,
        PREV,
        NEXT,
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
    ): Registration {
        val reg = Registration(
            enabled = enabled,
            keyboardEnabled = keyboardEnabled,
            onNext = onNext,
            onPrev = onPrev,
            onSelectOption = onSelectOption,
            onConfirmOrNext = onConfirmOrNext,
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
        KeyEvent.KEYCODE_DPAD_LEFT ->
            ShortcutMatch(QuizShortcut.PREV)
        KeyEvent.KEYCODE_DPAD_RIGHT ->
            ShortcutMatch(QuizShortcut.NEXT)
        else -> null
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
                // 同步吞掉 ACTION_UP，避免松手时触发系统音量调节。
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
        val match = resolveShortcut(keyCode) ?: return false
        val active = synchronized(lock) { stack.lastOrNull() } ?: return false
        if (!active.keyboardEnabled) return false
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) {
                    when (match.shortcut) {
                        QuizShortcut.SELECT_OPTION -> active.onSelectOption?.invoke(match.optionIndex) ?: false
                        QuizShortcut.CONFIRM_OR_NEXT -> active.onConfirmOrNext?.invoke() ?: false
                        QuizShortcut.PREV -> {
                            active.onPrev()
                            true
                        }
                        QuizShortcut.NEXT -> {
                            active.onNext()
                            true
                        }
                    }
                } else {
                    when (match.shortcut) {
                        QuizShortcut.SELECT_OPTION -> active.onSelectOption != null
                        QuizShortcut.CONFIRM_OR_NEXT -> active.onConfirmOrNext != null
                        QuizShortcut.PREV, QuizShortcut.NEXT -> true
                    }
                }
            }
            KeyEvent.ACTION_UP -> when (match.shortcut) {
                QuizShortcut.SELECT_OPTION -> active.onSelectOption != null
                QuizShortcut.CONFIRM_OR_NEXT -> active.onConfirmOrNext != null
                QuizShortcut.PREV, QuizShortcut.NEXT -> true
            }
            else -> false
        }
    }

    internal fun clearForTest() {
        synchronized(lock) { stack.clear() }
    }
}
