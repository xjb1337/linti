package com.xjb.linti.ui

import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.AiFollowUpRole
import com.xjb.linti.data.explanation.AiFollowUpTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicLong

/** AI 解析多轮追问的高频快捷芯片。 */
enum class AiFollowUpPreset(
    val label: String,
    val prompt: String,
) {
    ELIMINATE_OPTIONS(
        label = "逐项排错",
        prompt = "请逐项分析每个选项为什么正确或错误，指出最容易混淆的干扰项。",
    ),
    MNEMONIC(
        label = "助记口诀",
        prompt = "请把本题核心考点提炼成简短好记的助记口诀或记忆技巧。",
    ),
    ANALOGY(
        label = "举一反三",
        prompt = "请围绕本题核心考点举一反三，补充 1～2 个常见变形或易错延伸点。",
    ),
}

data class AiFollowUpMessage(
    val id: Long,
    val role: AiFollowUpRole,
    val content: String,
    val presetLabel: String? = null,
)

data class AiFollowUpThreadState(
    val messages: List<AiFollowUpMessage> = emptyList(),
    val loading: Boolean = false,
    val error: AiExplanationError? = null,
    val failedPrompt: String? = null,
) {
    val canRetry: Boolean get() = !loading && error != null && !failedPrompt.isNullOrBlank()
}

/**
 * 管理每道题（按 questionId）的 AI 解析多轮追问对话、加载态与错误重试。
 * 耗时请求在外部传入的持久化 [scope]（通常为 viewModelScope）中执行，切页不取消。
 */
class AiFollowUpCoordinator(
    private val scope: CoroutineScope,
    private val askFollowUp: suspend (
        questionId: Long,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
    ) -> Result<String>,
) {
    constructor(
        scope: CoroutineScope,
        repository: AiExplanationRepository,
    ) : this(
        scope = scope,
        askFollowUp = { questionId, baseExplanation, history, userQuestion ->
            repository.askFollowUp(
                questionId = questionId,
                baseExplanation = baseExplanation,
                history = history,
                userQuestion = userQuestion,
            )
        },
    )

    private val messageIdSeq = AtomicLong(0L)
    private val _threads = MutableStateFlow<Map<Long, AiFollowUpThreadState>>(emptyMap())
    val threads: StateFlow<Map<Long, AiFollowUpThreadState>> = _threads.asStateFlow()

    fun stateFor(questionId: Long): AiFollowUpThreadState =
        _threads.value[questionId] ?: AiFollowUpThreadState()

    fun sendPreset(
        questionId: Long,
        preset: AiFollowUpPreset,
        baseExplanation: String?,
        onOpenSettings: () -> Unit = {},
    ) {
        sendFollowUp(
            questionId = questionId,
            prompt = preset.prompt,
            baseExplanation = baseExplanation,
            presetLabel = preset.label,
            onOpenSettings = onOpenSettings,
        )
    }

    fun sendFollowUp(
        questionId: Long,
        prompt: String,
        baseExplanation: String?,
        presetLabel: String? = null,
        onOpenSettings: () -> Unit = {},
    ) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        val current = _threads.value[questionId] ?: AiFollowUpThreadState()
        if (current.loading) return

        // 若上一轮失败留下未回复的尾条用户消息，先剔除它以保持 user/assistant 严格交替
        val cleanHistoryMessages = trimDanglingFailedUserMessage(current)
        val historyTurns = cleanHistoryMessages.map { AiFollowUpTurn(it.role, it.content) }
        val userMessage = AiFollowUpMessage(
            id = messageIdSeq.incrementAndGet(),
            role = AiFollowUpRole.USER,
            content = trimmed,
            presetLabel = presetLabel,
        )
        _threads.update { map ->
            map + (
                questionId to AiFollowUpThreadState(
                    messages = cleanHistoryMessages + userMessage,
                    loading = true,
                    error = null,
                    failedPrompt = null,
                )
            )
        }
        launchRequest(
            questionId = questionId,
            baseExplanation = baseExplanation,
            historyTurns = historyTurns,
            userQuestion = trimmed,
            onOpenSettings = onOpenSettings,
        )
    }

    fun retry(
        questionId: Long,
        baseExplanation: String?,
        onOpenSettings: () -> Unit = {},
    ) {
        val current = _threads.value[questionId] ?: return
        val retryPrompt = current.failedPrompt?.trim().orEmpty()
        if (current.loading || retryPrompt.isEmpty()) return

        val historyMessages = trimDanglingFailedUserMessage(current)
        val historyTurns = historyMessages.map { AiFollowUpTurn(it.role, it.content) }
        _threads.update { map ->
            map + (
                questionId to current.copy(
                    loading = true,
                    error = null,
                    failedPrompt = null,
                )
            )
        }
        launchRequest(
            questionId = questionId,
            baseExplanation = baseExplanation,
            historyTurns = historyTurns,
            userQuestion = retryPrompt,
            onOpenSettings = onOpenSettings,
        )
    }

    fun clear(questionId: Long) {
        if (_threads.value[questionId]?.loading == true) return
        _threads.update { it - questionId }
    }

    private fun launchRequest(
        questionId: Long,
        baseExplanation: String?,
        historyTurns: List<AiFollowUpTurn>,
        userQuestion: String,
        onOpenSettings: () -> Unit,
    ) {
        scope.launch {
            val result = try {
                askFollowUp(questionId, baseExplanation, historyTurns, userQuestion)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiExplanationException) {
                Result.failure(e)
            } catch (e: IOException) {
                Result.failure(
                    AiExplanationException(
                        if (e is InterruptedIOException) AiExplanationError.TIMEOUT else AiExplanationError.NETWORK,
                    ),
                )
            } catch (_: Exception) {
                Result.failure(AiExplanationException(AiExplanationError.SERVER))
            }

            result.fold(
                onSuccess = { reply ->
                    val cleanReply = reply.trim()
                    if (cleanReply.isEmpty()) {
                        markFailure(questionId, AiExplanationError.RESPONSE, userQuestion, onOpenSettings)
                    } else {
                        val assistantMessage = AiFollowUpMessage(
                            id = messageIdSeq.incrementAndGet(),
                            role = AiFollowUpRole.ASSISTANT,
                            content = cleanReply,
                        )
                        _threads.update { map ->
                            val state = map[questionId] ?: return@update map
                            map + (
                                questionId to state.copy(
                                    messages = state.messages + assistantMessage,
                                    loading = false,
                                    error = null,
                                    failedPrompt = null,
                                )
                            )
                        }
                    }
                },
                onFailure = { throwable ->
                    val reason = when (throwable) {
                        is AiExplanationException -> throwable.reason
                        is InterruptedIOException -> AiExplanationError.TIMEOUT
                        is IOException -> AiExplanationError.NETWORK
                        else -> AiExplanationError.SERVER
                    }
                    markFailure(questionId, reason, userQuestion, onOpenSettings)
                },
            )
        }
    }

    private fun markFailure(
        questionId: Long,
        reason: AiExplanationError,
        prompt: String,
        onOpenSettings: () -> Unit,
    ) {
        _threads.update { map ->
            val state = map[questionId] ?: return@update map
            map + (
                questionId to state.copy(
                    loading = false,
                    error = reason,
                    failedPrompt = prompt,
                )
            )
        }
        if (reason.needsSettings) onOpenSettings()
    }

    private fun trimDanglingFailedUserMessage(state: AiFollowUpThreadState): List<AiFollowUpMessage> {
        return if (state.error != null && state.messages.lastOrNull()?.role == AiFollowUpRole.USER) {
            state.messages.dropLast(1)
        } else {
            state.messages
        }
    }
}
