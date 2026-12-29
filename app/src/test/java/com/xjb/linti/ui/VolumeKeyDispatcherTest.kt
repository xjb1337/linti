package com.xjb.linti.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyDispatcherTest {
    @Test
    fun resolvesAtoFArrowsAndToolShortcuts() {
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.SELECT_OPTION, 0),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_A),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.ELIMINATE_OPTION, 5),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_F, KeyEvent.META_SHIFT_ON),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.NEXT),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_J),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.PREV),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_K),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.PREV),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_DPAD_LEFT),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.NEXT),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_DPAD_RIGHT),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.CONFIRM_OR_NEXT),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_SPACE),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.FAVORITE),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_S),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.NOTE),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_N),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.MASTERED),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_X),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.TOGGLE_MATERIAL),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_M),
        )
        assertEquals(
            VolumeKeyDispatcher.ShortcutMatch(VolumeKeyDispatcher.QuizShortcut.HELP),
            VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_SLASH, KeyEvent.META_SHIFT_ON),
        )
        assertNull(VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_SLASH))
        assertNull(VolumeKeyDispatcher.resolveKeyboardShortcut(KeyEvent.KEYCODE_S, KeyEvent.META_SHIFT_ON))
    }

    @Test
    fun dispatchesShiftEliminationAndSuppressesWhileInputFocused() {
        val eliminated = mutableListOf<Int>()
        val registration = VolumeKeyDispatcher.register(
            enabled = false,
            onNext = {},
            onPrev = {},
            keyboardEnabled = true,
            onSelectOption = { true },
            onToggleEliminate = { index ->
                eliminated += index
                true
            },
        )
        try {
            assertTrue(
                VolumeKeyDispatcher.dispatchKeyboardShortcut(
                    KeyEvent.KEYCODE_B,
                    KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                    metaState = KeyEvent.META_SHIFT_ON,
                ),
            )
            assertEquals(listOf(1), eliminated)
            assertFalse(
                VolumeKeyDispatcher.dispatchKeyboardShortcut(
                    KeyEvent.KEYCODE_B,
                    KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                    metaState = KeyEvent.META_SHIFT_ON,
                    inputFocused = true,
                ),
            )
            assertEquals(listOf(1), eliminated)
        } finally {
            VolumeKeyDispatcher.unregister(registration)
        }
    }

    @Test
    fun examFallsBackToFlagWhenNoFResolvesAsOption() {
        var flagged = 0
        val registration = VolumeKeyDispatcher.register(
            enabled = false,
            onNext = {},
            onPrev = {},
            keyboardEnabled = true,
            onSelectOption = { false },
            onToggleFlag = {
                flagged += 1
                true
            },
        )
        try {
            assertTrue(
                VolumeKeyDispatcher.dispatchKeyboardShortcut(
                    KeyEvent.KEYCODE_F,
                    KeyEvent.ACTION_DOWN,
                    repeatCount = 0,
                ),
            )
            assertEquals(1, flagged)
        } finally {
            VolumeKeyDispatcher.unregister(registration)
        }
    }
}
