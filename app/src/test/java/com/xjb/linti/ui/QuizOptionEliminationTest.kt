package com.xjb.linti.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizOptionEliminationTest {

    @Test
    fun toggleAddsRemovesAndNormalizesOptionKeys() {
        var state: Map<Long, Set<String>> = emptyMap()

        state = toggleEliminatedOption(state, questionId = 1L, optionKey = "a")
        assertEquals(setOf("A"), state[1L])

        state = toggleEliminatedOption(state, questionId = 1L, optionKey = "B")
        assertEquals(setOf("A", "B"), state[1L])

        // 再次切换同一选项取消排除
        state = toggleEliminatedOption(state, questionId = 1L, optionKey = "A")
        assertEquals(setOf("B"), state[1L])

        // 移除最后一个选项时清理 questionId key
        state = toggleEliminatedOption(state, questionId = 1L, optionKey = "b")
        assertFalse(1L in state)
        assertTrue(state.isEmpty())
    }

    @Test
    fun judgeOptionsNormalizeToLowercaseBooleanStrings() {
        var state: Map<Long, Set<String>> = emptyMap()
        state = toggleEliminatedOption(state, 10L, "TRUE")
        state = toggleEliminatedOption(state, 10L, " False ")
        assertEquals(setOf("true", "false"), state[10L])

        state = clearEliminatedOption(state, 10L, "true")
        assertEquals(setOf("false"), state[10L])
    }

    @Test
    fun clearEliminatedOptionAndClearQuestionIsolateOtherQuestions() {
        var state = mapOf(
            1L to setOf("A", "C"),
            2L to setOf("B"),
        )
        state = clearEliminatedOption(state, 1L, "c")
        assertEquals(setOf("A"), state[1L])
        assertEquals(setOf("B"), state[2L])

        // 未排除项无副作用
        val unchanged = clearEliminatedOption(state, 1L, "D")
        assertEquals(state, unchanged)

        // 重练本题仅清空当前题
        state = clearEliminatedForQuestion(state, 1L)
        assertFalse(1L in state)
        assertEquals(setOf("B"), state[2L])
    }

    @Test
    fun blankOptionKeyIsIgnored() {
        val initial = mapOf(1L to setOf("A"))
        assertEquals(initial, toggleEliminatedOption(initial, 1L, "   "))
    }
}
