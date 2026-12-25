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

    @Test
    fun trimFollowUpHistoryRespectsTurnLimitCharBudgetAndStartsWithUser() {
        val history = listOf(
            AiFollowUpTurn(AiFollowUpRole.USER, "问题1"),
            AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回答1"),
            AiFollowUpTurn(AiFollowUpRole.USER, "问题2"),
            AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回答2"),
            AiFollowUpTurn(AiFollowUpRole.USER, "问题3"),
            AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回答3"),
        )
        // 限制最多 3 条：原始倒取 [A2, U3, A3] -> 剔除前导 A2 -> [U3, A3]
        assertEquals(
            listOf(
                AiFollowUpTurn(AiFollowUpRole.USER, "问题3"),
                AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回答3"),
            ),
            trimFollowUpHistory(history, maxTurns = 3, maxChars = 100),
        )
        // 字符预算仅容纳最近 1 轮（6 字符）
        assertEquals(
            listOf(
                AiFollowUpTurn(AiFollowUpRole.USER, "问题3"),
                AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "回答3"),
            ),
            trimFollowUpHistory(history, maxTurns = 10, maxChars = 6),
        )
    }

    @Test
    fun coordinatorTrimsRequestHistoryWhileKeepingFullUiMessages() = runTest {
        val capturedHistories = mutableListOf<List<AiFollowUpTurn>>()
        val coordinator = AiFollowUpCoordinator.createWithHistoryBudget(
            scope = this,
            maxHistoryTurns = 2,
            maxHistoryChars = 100,
        ) { _, _, history, _ ->
            capturedHistories += history
            Result.success("答${capturedHistories.size}")
        }

        coordinator.sendFollowUp(10L, "问1", null)
        advanceUntilIdle()
        coordinator.sendFollowUp(10L, "问2", null)
        advanceUntilIdle()
        coordinator.sendFollowUp(10L, "问3", null)
        advanceUntilIdle()

        // UI 保留完整 6 条消息，但第 3 轮发给服务端的 history 只保留最近 2 条
        assertEquals(6, coordinator.stateFor(10L).messages.size)
        assertEquals(
            listOf(
                AiFollowUpTurn(AiFollowUpRole.USER, "问2"),
                AiFollowUpTurn(AiFollowUpRole.ASSISTANT, "答2"),
            ),
            capturedHistories[2],
        )
    }

    @Test
    fun streamingCoordinatorUpdatesDeltasAndSupportsCancel() = runTest {
        val gate = CompletableDeferred<Unit>()
        val emitted = mutableListOf<String>()
        val coordinator = AiFollowUpCoordinator.createStreaming(scope = this) { _, _, _, _, onDelta ->
            onDelta?.invoke("第一段")
            gate.await()
            onDelta?.invoke("第二段")
            Result.success("第一段第二段")
        }

        coordinator.sendFollowUp(20L, "请流式讲解", null, onDelta = { emitted += it })
        testScheduler.runCurrent()

        val midState = coordinator.stateFor(20L)
        assertTrue(midState.loading)
        assertEquals(2, midState.messages.size)
        assertTrue(midState.messages[1].isStreaming)
        assertEquals("第一段", midState.messages[1].content)
        assertEquals(listOf("第一段"), emitted)

        gate.complete(Unit)
        advanceUntilIdle()
        val doneState = coordinator.stateFor(20L)
        assertFalse(doneState.loading)
        assertFalse(doneState.messages[1].isStreaming)
        assertEquals("第一段第二段", doneState.messages[1].content)

        // 取消时结束加载态并保留已收到的部分文本
        val cancelGate = CompletableDeferred<Unit>()
        val cancelCoordinator = AiFollowUpCoordinator.createStreaming(scope = this) { _, _, _, _, onDelta ->
            onDelta?.invoke("已收到部分")
            cancelGate.await()
            Result.success("完整回复")
        }
        cancelCoordinator.sendFollowUp(21L, "可取消追问", null)
        testScheduler.runCurrent()
        cancelCoordinator.cancel(21L)
        val cancelledState = cancelCoordinator.stateFor(21L)
        assertFalse(cancelledState.loading)
        assertEquals(2, cancelledState.messages.size)
        assertFalse(cancelledState.messages[1].isStreaming)
        assertEquals("已收到部分", cancelledState.messages[1].content)
    }

    @Test
    fun cancelBeforeFirstChunkTrimsTrailingUserAndPreventsUserUser() = runTest {
        val gate = CompletableDeferred<Unit>()
        val capturedHistories = mutableListOf<List<AiFollowUpTurn>>()
        var callCount = 0
        val coordinator = AiFollowUpCoordinator.createStreaming(scope = this) { _, _, history, _, _ ->
            callCount++
            capturedHistories += history
            if (callCount == 1) {
                gate.await()
                Result.success("迟到回复")
            } else {
                Result.success("新回复")
            }
        }

        coordinator.sendFollowUp(30L, "会被取消的问题", null)
        testScheduler.runCurrent()
        coordinator.cancel(30L)
        val afterCancel = coordinator.stateFor(30L)
        assertFalse(afterCancel.loading)
        assertTrue(afterCancel.messages.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(coordinator.stateFor(30L).messages.isEmpty())

        coordinator.sendFollowUp(30L, "新的问题", null)
        advanceUntilIdle()
        assertEquals(emptyList<AiFollowUpTurn>(), capturedHistories.last())
        assertEquals(2, coordinator.stateFor(30L).messages.size)
        assertEquals("新的问题", coordinator.stateFor(30L).messages[0].content)
        assertEquals("新回复", coordinator.stateFor(30L).messages[1].content)
    }

    @Test
    fun lateFailureAfterCancelDoesNotOverwriteStateOrOpenSettings() = runTest {
        val gate = CompletableDeferred<Unit>()
        var openSettingsCount = 0
        val coordinator = AiFollowUpCoordinator(scope = this) { _, _, _, _ ->
            gate.await()
            Result.failure(AiExplanationException(AiExplanationError.NOT_CONFIGURED))
        }

        coordinator.sendFollowUp(31L, "取消后才失败", null) { openSettingsCount++ }
        testScheduler.runCurrent()
        coordinator.cancel(31L)
        gate.complete(Unit)
        advanceUntilIdle()

        val state = coordinator.stateFor(31L)
        assertFalse(state.loading)
        assertNull(state.error)
        assertEquals(0, openSettingsCount)
    }
}
