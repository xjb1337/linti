package com.xjb.linti.ui

import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.AiFollowUpRole
import com.xjb.linti.data.explanation.AiFollowUpTurn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiFollowUpCoordinatorTest {

    @Test
    fun presetAndMultiTurnConversationPassAccumulatedHistory() = runTest {
        val capturedHistories = mutableListOf<List<AiFollowUpTurn>>()
        val capturedQuestions = mutableListOf<String>()
        val coordinator = AiFollowUpCoordinator(scope = this) { _, _, history, userQuestion ->
            capturedHistories.add(history)
            capturedQuestions.add(userQuestion)
            Result.success("回复 ${capturedQuestions.size}")
        }

        coordinator.sendPreset(1L, AiFollowUpPreset.MNEMONIC, "基础解析")
        advanceUntilIdle()

        val firstState = coordinator.stateFor(1L)
        assertFalse(firstState.loading)
        assertNull(firstState.error)
        assertEquals(2, firstState.messages.size)
        assertEquals(AiFollowUpPreset.MNEMONIC.label, firstState.messages[0].presetLabel)
        assertEquals("回复 1", firstState.messages[1].content)
        assertEquals(emptyList<AiFollowUpTurn>(), capturedHistories[0])

        coordinator.sendFollowUp(1L, "再举一个反例", "基础解析")
        advanceUntilIdle()

        val secondState = coordinator.stateFor(1L)
        assertEquals(4, secondState.messages.size)
        assertEquals("回复 2", secondState.messages[3].content)
        assertEquals(
            listOf(
                AiFollowUpTurn(AiFollowUpRole.USER, AiFollowUpPreset.MNEMONIC.prompt),
                AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回复 1"),
            ),
            capturedHistories[1],
        )
    }

    @Test
    fun failureSupportsRetryWithoutDuplicatingUserBubbleAndTriggersSettings() = runTest {
        var attempt = 0
        var openedSettings = 0
        val coordinator = AiFollowUpCoordinator(scope = this) { _, _, _, _ ->
            attempt++
            when (attempt) {
                1 -> Result.failure(AiExplanationException(AiExplanationError.NOT_CONFIGURED))
                else -> Result.success("重试成功回复")
            }
        }

        coordinator.sendFollowUp(2L, "帮我拆解难点", null) { openedSettings++ }
        advanceUntilIdle()

        val failed = coordinator.stateFor(2L)
        assertEquals(AiExplanationError.NOT_CONFIGURED, failed.error)
        assertTrue(failed.canRetry)
        assertEquals(1, failed.messages.size)
        assertEquals(1, openedSettings)

        coordinator.retry(2L, null)
        advanceUntilIdle()

        val recovered = coordinator.stateFor(2L)
        assertNull(recovered.error)
        assertFalse(recovered.canRetry)
        assertEquals(2, recovered.messages.size)
        assertEquals("帮我拆解难点", recovered.messages[0].content)
        assertEquals("重试成功回复", recovered.messages[1].content)
    }

    @Test
    fun concurrentSendWhileLoadingIsIgnoredAndClearResetsThread() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val coordinator = AiFollowUpCoordinator(scope = this) { _, _, _, _ ->
            calls++
            gate.await()
            Result.success("完成")
        }

        coordinator.sendFollowUp(3L, "第一问", null)
        coordinator.sendFollowUp(3L, "第二问应被忽略", null)
        assertTrue(coordinator.stateFor(3L).loading)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, calls)
        assertEquals(2, coordinator.stateFor(3L).messages.size)

        coordinator.clear(3L)
        assertTrue(coordinator.stateFor(3L).messages.isEmpty())
    }
}
