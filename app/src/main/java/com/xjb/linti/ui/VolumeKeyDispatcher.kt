package com.xjb.linti.ui

import android.view.KeyEvent

/**
 * 进程级音量键切题分发器。
 * 仅在注册方处于答题页、开关打开且无任何浮层/输入框焦点时消费音量键。
 */
object VolumeKeyDispatcher {
    class Registration internal constructor(
        @Volatile internal var enabled: Boolean,
        internal val onNext: () -> Unit,
        internal val onPrev: () -> Unit,
    )

    private val lock = Any()
    private val stack = ArrayList<Registration>()

    fun register(
        enabled: Boolean,
        onNext: () -> Unit,
        onPrev: () -> Unit,
    ): Registration {
        val reg = Registration(enabled = enabled, onNext = onNext, onPrev = onPrev)
        synchronized(lock) { stack.add(reg) }
        return reg
    }

    fun updateEnabled(registration: Registration, enabled: Boolean) {
        registration.enabled = enabled
    }

    fun unregister(registration: Registration) {
        synchronized(lock) { stack.remove(registration) }
    }

    fun dispatchKeyEvent(keyCode: Int, action: Int, repeatCount: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false
        }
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

    internal fun clearForTest() {
        synchronized(lock) { stack.clear() }
    }
}
