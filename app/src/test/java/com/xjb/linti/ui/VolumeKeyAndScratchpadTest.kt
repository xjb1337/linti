package com.xjb.linti.ui

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.ui.components.StrokePath
import com.xjb.linti.ui.components.StrokePoint
import com.xjb.linti.ui.components.decodeScratchpadMap
import com.xjb.linti.ui.components.encodeScratchpadMap
import com.xjb.linti.ui.components.eraseStrokeAt
import com.xjb.linti.ui.components.undoLastStroke
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class VolumeKeyAndScratchpadTest {
    @After
    fun tearDown() = VolumeKeyDispatcher.clearForTest()

    @Test
    fun volumeKeyDispatcherRespectsEnabledAndConsumesRepeatAndUp() {
        var next = 0
        var prev = 0
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))

        val reg = VolumeKeyDispatcher.register(enabled = false, onNext = { next++ }, onPrev = { prev++ })
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertEquals(0, next)

        VolumeKeyDispatcher.updateEnabled(reg, true)
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 1))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, 0))
        assertEquals(1, next)

        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP, 0))
        assertEquals(1, prev)

        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0))

        VolumeKeyDispatcher.unregister(reg)
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertEquals(1, next)
    }

    @Test
    fun keyboardShortcutsSupportSelectionConfirmNavigationWithoutHijackingInput() {
        val selected = mutableListOf<Int>()
        var confirms = 0
        var next = 0
        var prev = 0
        val reg = VolumeKeyDispatcher.register(
            enabled = false,
            onNext = { next++ },
            onPrev = { prev++ },
            keyboardEnabled = false,
            onSelectOption = { idx ->
                if (idx in 0..3) {
                    selected += idx
                    true
                } else {
                    false
                }
            },
            onConfirmOrNext = {
                confirms++
                true
            },
        )

        // 键盘分发未开启时不拦截
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN, 0))
        assertEquals(emptyList<Int>(), selected)

        VolumeKeyDispatcher.updateKeyboardEnabled(reg, true)

        // 输入框聚焦时不劫持任何快捷键
        listOf(
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_1,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
        ).forEach { code ->
            assertFalse(
                VolumeKeyDispatcher.dispatchKeyEvent(
                    keyCode = code,
                    action = KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                    inputFocused = true,
                ),
            )
        }
        assertEquals(emptyList<Int>(), selected)
        assertEquals(0, confirms)
        assertEquals(0, prev)
        assertEquals(0, next)

        // Ctrl / Alt / Meta 组合键不劫持
        listOf(KeyEvent.META_CTRL_ON, KeyEvent.META_ALT_ON, KeyEvent.META_META_ON).forEach { meta ->
            assertFalse(
                VolumeKeyDispatcher.dispatchKeyEvent(
                    keyCode = KeyEvent.KEYCODE_A,
                    action = KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                    metaState = meta,
                ),
            )
        }
        assertEquals(emptyList<Int>(), selected)

        // A–D / 1–4 正常选择，且 repeat / ACTION_UP 被消费但不重复触发
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_A, KeyEvent.ACTION_DOWN, 1))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_A, KeyEvent.ACTION_UP, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_2, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_NUMPAD_3, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_D, KeyEvent.ACTION_DOWN, 0))
        assertEquals(listOf(0, 1, 2, 3), selected)

        // E/F (index 4/5) 在仅 4 项时由回调返回 false，且不触发选择；G/0/7 无映射
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_E, KeyEvent.ACTION_DOWN, 0))
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_6, KeyEvent.ACTION_DOWN, 0))
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_G, KeyEvent.ACTION_DOWN, 0))
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_0, KeyEvent.ACTION_DOWN, 0))
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_7, KeyEvent.ACTION_DOWN, 0))

        // 校验 resolveShortcut 映射完整覆盖 A–F / 1–6 / Enter / Space / ArrowLeft / ArrowRight
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.SELECT_OPTION, 4),
            VolumeKeyDispatcher.resolveShortcut(KeyEvent.KEYCODE_E),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.SELECT_OPTION, 5),
            VolumeKeyDispatcher.resolveShortcut(KeyEvent.KEYCODE_6),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.CONFIRM_OR_NEXT),
            VolumeKeyDispatcher.resolveShortcut(KeyEvent.KEYCODE_NUMPAD_ENTER),
        )

        // Enter / Space 确认或下一题，ArrowLeft / ArrowRight 切题
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_ENTER, KeyEvent.ACTION_UP, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_SPACE, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_SPACE, KeyEvent.ACTION_UP, 0))
        assertEquals(2, confirms)

        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_UP, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 0))
        assertTrue(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP, 0))
        assertEquals(1, prev)
        assertEquals(1, next)

        // 音量键开关独立于键盘快捷键开关
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0))
        assertEquals(1, next)

        VolumeKeyDispatcher.unregister(reg)
        assertFalse(VolumeKeyDispatcher.dispatchKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 0))
    }

    @Test
    fun scratchpadUndoEraseAndRoundTripPreservePerQuestionStrokes() {
        val s1 = StrokePath(listOf(StrokePoint(0f, 0f), StrokePoint(100f, 0f)), widthDp = 3f, colorIndex = 0)
        val s2 = StrokePath(listOf(StrokePoint(0f, 80f), StrokePoint(100f, 80f)), widthDp = 6f, colorIndex = 1)
        val strokes = listOf(s1, s2)

        assertEquals(listOf(s1), undoLastStroke(strokes))
        assertEquals(listOf(s2), eraseStrokeAt(strokes, 50f, 4f, hitRadiusPx = 12f))
        assertEquals(strokes, eraseStrokeAt(strokes, 50f, 40f, hitRadiusPx = 12f))

        val map = mapOf(1L to listOf(s1), 2L to listOf(s2))
        val encoded = encodeScratchpadMap(map)
        assertEquals(map, decodeScratchpadMap(encoded))
        assertTrue(decodeScratchpadMap("").isEmpty())
        assertTrue(decodeScratchpadMap("{not valid json").isEmpty())
    }
}
