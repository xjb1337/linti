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
