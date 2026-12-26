package com.xjb.linti.ui

import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.AiFollowUpRole
import com.xjb.linti.data.explanation.AiFollowUpTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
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
    val isStreaming: Boolean = false,
)

data class AiFollowUpThreadState(
    val messages: List<AiFollowUpMessage> = emptyList(),
    val loading: Boolean = false,
    val error: AiExplanationError? = null,
    val failedPrompt: String? = null,
    val errorMessage: String? = null,
) {
    val canRetry: Boolean get() = !loading && error != null && !failedPrompt.isNullOrBlank()
}

internal const val DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS = 12
internal const val DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS = 6_000
internal const val STREAM_FLUSH_INTERVAL_MS = 40L

/**
 * 对追问历史做滑窗与字符预算裁剪（从最近轮次向前保留），并尽量保持从 user 轮次开始。
 * 仅作用于发往服务端的请求上下文，不影响 UI 展示的完整对话记录。
 */
internal fun trimFollowUpHistory(
    history: List<AiFollowUpTurn>,
    maxTurns: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS,
    maxChars: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS,
): List<AiFollowUpTurn> {
    if (history.isEmpty() || maxTurns <= 0 || maxChars <= 0) return emptyList()
    val selected = ArrayDeque<AiFollowUpTurn>()
    var usedChars = 0
    for (index in history.lastIndex downTo 0) {
        val turn = history[index]
        val content = turn.content.trim()
        if (content.isEmpty()) continue
        if (selected.size >= maxTurns) break
        if (usedChars + content.length > maxChars) break
        selected.addFirst(turn.copy(content = content))
        usedChars += content.length
    }
    while (selected.isNotEmpty() && selected.first().role != AiFollowUpRole.USER) {
        selected.removeFirst()
    }
    return selected.toList()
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
    private var maxHistoryTurns: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS
    private var maxHistoryChars: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS
    private var askFollowUpStreaming: (suspend (
        questionId: Long,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        onDelta: ((String) -> Unit)?,
    ) -> Result<String>)? = null

    constructor(
        scope: CoroutineScope,
        repository: AiExplanationRepository,
        enableStreaming: Boolean = true,
        maxHistoryTurns: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS,
        maxHistoryChars: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS,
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
    ) {
        this.maxHistoryTurns = maxHistoryTurns
        this.maxHistoryChars = maxHistoryChars
        if (enableStreaming) {
            this.askFollowUpStreaming = { questionId, baseExplanation, history, userQuestion, onDelta ->
                repository.askFollowUp(
                    questionId = questionId,
                    baseExplanation = baseExplanation,
                    history = history,
                    userQuestion = userQuestion,
                    onDelta = onDelta,
                )
            }
        }
    }

    private val drafts = ConcurrentHashMap<Long, String>()
    fun draftFor(id: Long): String = drafts[id].orEmpty()
    fun updateDraft(id: Long, text: String) {
        if (text.isBlank()) drafts.remove(id) else drafts[id] = text
    }

    private val messageIdSeq = AtomicLong(0L)
    private val requestSeqGen = AtomicLong(0L)
    private val activeRequestSeq = ConcurrentHashMap<Long, Long>()
    private val activeCancelFlags = ConcurrentHashMap<Long, AtomicBoolean>()
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val activeFlushJobs = ConcurrentHashMap<Long, Job>()
    private val activeFlushers = ConcurrentHashMap<Long, () -> Unit>()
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
        onDelta: ((String) -> Unit)? = null,
        onOpenSettings: () -> Unit = {},
    ) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        val current = _threads.value[questionId] ?: AiFollowUpThreadState()
        if (current.loading) return

        // 若上一轮失败或取消留下未回复的尾条用户消息，先剔除它以保持 user/assistant 严格交替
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
                    errorMessage = null,
                )
            )
        }
        launchRequest(
            questionId = questionId,
            baseExplanation = baseExplanation,
            historyTurns = historyTurns,
            userQuestion = trimmed,
            onOpenSettings = onOpenSettings,
            externalOnDelta = onDelta,
        )
    }

    fun retry(
        questionId: Long,
        baseExplanation: String?,
        onDelta: ((String) -> Unit)? = null,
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
                    errorMessage = null,
                )
            )
        }
        launchRequest(
            questionId = questionId,
            baseExplanation = baseExplanation,
            historyTurns = historyTurns,
            userQuestion = retryPrompt,
            onOpenSettings = onOpenSettings,
            externalOnDelta = onDelta,
        )
    }

    fun cancel(questionId: Long) {
        activeFlushJobs.remove(questionId)?.cancel()
        // 先刷出已累积的部分流式文本，再标记取消以阻断后续迟到回调
        activeFlushers.remove(questionId)?.invoke()
        activeCancelFlags.remove(questionId)?.set(true)
        activeRequestSeq.remove(questionId)
        activeJobs.remove(questionId)?.cancel()
        _threads.update { map ->
            val state = map[questionId] ?: return@update map
            if (!state.loading) return@update map
            val withoutBlankStreaming = state.messages.mapNotNull { msg ->
                if (msg.isStreaming) {
                    if (msg.content.isBlank()) null else msg.copy(isStreaming = false)
                } else {
                    msg
                }
            }
            val cleaned = if (withoutBlankStreaming.lastOrNull()?.role == AiFollowUpRole.USER) {
                withoutBlankStreaming.dropLast(1)
            } else {
                withoutBlankStreaming
            }
            map + (questionId to state.copy(messages = cleaned, loading = false))
        }
    }

    fun clear(questionId: Long) {
        drafts.remove(questionId)
        if (_threads.value[questionId]?.loading == true) return
        _threads.update { it - questionId }
    }

    private fun launchRequest(
        questionId: Long,
        baseExplanation: String?,
        historyTurns: List<AiFollowUpTurn>,
        userQuestion: String,
        onOpenSettings: () -> Unit,
        externalOnDelta: ((String) -> Unit)? = null,
    ) {
        val reqSeq = requestSeqGen.incrementAndGet()
        val cancelled = AtomicBoolean(false)
        activeRequestSeq[questionId] = reqSeq
        activeCancelFlags[questionId] = cancelled

        val trimmedHistory = trimFollowUpHistory(
            history = historyTurns,
            maxTurns = maxHistoryTurns,
            maxChars = maxHistoryChars,
        )
        val streamingId = messageIdSeq.incrementAndGet()
        val accumulated = StringBuilder()
        val lastEmitMs = AtomicLong(0L)
        val flushScheduled = AtomicBoolean(false)
        fun isRequestActive(): Boolean = !cancelled.get() && activeRequestSeq[questionId] == reqSeq

        fun emitSnapshot() {
            if (!isRequestActive()) return
            val snapshot = synchronized(accumulated) {
                if (accumulated.isEmpty()) return
                accumulated.toString()
            }
            lastEmitMs.set(System.nanoTime() / 1_000_000L)
            _threads.update { map ->
                val state = map[questionId] ?: return@update map
                if (!state.loading || !isRequestActive()) return@update map
                val existingIdx = state.messages.indexOfFirst { it.id == streamingId }
                val nextMessages = if (existingIdx >= 0) {
                    state.messages.toMutableList().also {
                        it[existingIdx] = it[existingIdx].copy(content = snapshot, isStreaming = true)
                    }
                } else {
                    state.messages + AiFollowUpMessage(
                        id = streamingId,
                        role = AiFollowUpRole.ASSISTANT,
                        content = snapshot,
                        isStreaming = true,
                    )
                }
                map + (questionId to state.copy(messages = nextMessages))
            }
        }
        val flusher: () -> Unit = ::emitSnapshot
        activeFlushers[questionId] = flusher
        val deltaHandler: ((String) -> Unit)? = if (askFollowUpStreaming != null || externalOnDelta != null) {
            { delta ->
                if (delta.isNotEmpty() && isRequestActive()) {
                    synchronized(accumulated) {
                        accumulated.append(delta)
                    }
                    val nowMs = System.nanoTime() / 1_000_000L
                    val prevMs = lastEmitMs.get()
                    if (prevMs == 0L || nowMs - prevMs >= STREAM_FLUSH_INTERVAL_MS) {
                        emitSnapshot()
                    } else if (isRequestActive() && flushScheduled.compareAndSet(false, true)) {
                        val waitMs = (STREAM_FLUSH_INTERVAL_MS - (nowMs - prevMs)).coerceAtLeast(1L)
                        val flushJob = scope.launch {
                            try {
                                delay(waitMs)
                                flushScheduled.set(false)
                                emitSnapshot()
                            } catch (e: CancellationException) {
                                flushScheduled.set(false)
                                throw e
                            }
                        }
                        if (!isRequestActive()) {
                            flushJob.cancel()
                        } else {
                            activeFlushJobs.put(questionId, flushJob)?.cancel()
                            if (!isRequestActive()) {
                                flushJob.cancel()
                                activeFlushJobs.remove(questionId, flushJob)
                            }
                        }
                    }
                    if (isRequestActive()) externalOnDelta?.invoke(delta)
                }
            }
        } else {
            null
        }
        val streamingFn = askFollowUpStreaming
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = try {
                    if (streamingFn != null) {
                        streamingFn(questionId, baseExplanation, trimmedHistory, userQuestion, deltaHandler)
                    } else {
                        val plain = askFollowUp(questionId, baseExplanation, trimmedHistory, userQuestion)
                        if (plain.isSuccess && externalOnDelta != null && isRequestActive()) {
                            val reply = plain.getOrNull().orEmpty()
                            if (reply.isNotEmpty()) deltaHandler?.invoke(reply)
                        }
                        plain
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }

                activeFlushJobs.remove(questionId)?.cancel()
                activeFlushers.remove(questionId, flusher)
                if (!isRequestActive()) return@launch
                result.fold(
                    onSuccess = { reply ->
                        val cleanReply = reply.trim()
                        if (cleanReply.isEmpty()) {
                            markFailure(questionId, reqSeq, cancelled, AiExplanationError.RESPONSE, null, userQuestion, onOpenSettings)
                        } else {
                            _threads.update { map ->
                                val state = map[questionId] ?: return@update map
                                if (!state.loading || !isRequestActive()) return@update map
                                val existingIdx = state.messages.indexOfFirst { it.id == streamingId }
                                val nextMessages = if (existingIdx >= 0) {
                                    state.messages.toMutableList().also {
                                        it[existingIdx] = it[existingIdx].copy(content = cleanReply, isStreaming = false)
                                    }
                                } else {
                                    state.messages + AiFollowUpMessage(
                                        id = streamingId,
                                        role = AiFollowUpRole.ASSISTANT,
                                        content = cleanReply,
                                        isStreaming = false,
                                    )
                                }
                                map + (
                                    questionId to state.copy(
                                        messages = nextMessages,
                                        loading = false,
                                        error = null,
                                        failedPrompt = null,
                                        errorMessage = null,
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
                        val detail = (throwable as? AiExplanationException)?.detailMessage
                        markFailure(questionId, reqSeq, cancelled, reason, detail, userQuestion, onOpenSettings)
                    },
                )
            } finally {
                activeFlushJobs.remove(questionId)?.cancel()
                activeFlushers.remove(questionId, flusher)
                activeCancelFlags.remove(questionId, cancelled)
                activeRequestSeq.remove(questionId, reqSeq)
                coroutineContext[Job]?.let { activeJobs.remove(questionId, it) }
            }
        }
        activeJobs[questionId] = job
        job.start()
    }

    private fun markFailure(
        questionId: Long,
        reqSeq: Long,
        cancelled: AtomicBoolean,
        reason: AiExplanationError,
        detailMessage: String?,
        prompt: String,
        onOpenSettings: () -> Unit,
    ) {
        if (cancelled.get() || activeRequestSeq[questionId] != reqSeq) return
        var applied = false
        _threads.update { map ->
            val state = map[questionId] ?: return@update map
            if (!state.loading || cancelled.get() || activeRequestSeq[questionId] != reqSeq) {
                return@update map
            }
            applied = true
            map + (
                questionId to state.copy(
                    messages = state.messages.filterNot { it.isStreaming },
                    loading = false,
                    error = reason,
                    failedPrompt = prompt,
                    errorMessage = detailMessage,
                )
            )
        }
        if (applied && reason.needsSettings) onOpenSettings()
    }

    private fun trimDanglingFailedUserMessage(state: AiFollowUpThreadState): List<AiFollowUpMessage> {
        val withoutStreaming = state.messages.filterNot { it.isStreaming }.toMutableList()
        while (withoutStreaming.lastOrNull()?.role == AiFollowUpRole.USER) {
            withoutStreaming.removeAt(withoutStreaming.lastIndex)
        }
        return withoutStreaming
    }

    companion object {
        internal fun createStreaming(
            scope: CoroutineScope,
            maxHistoryTurns: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS,
            maxHistoryChars: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS,
            askFollowUp: suspend (
                questionId: Long,
                baseExplanation: String?,
                history: List<AiFollowUpTurn>,
                userQuestion: String,
                onDelta: ((String) -> Unit)?,
            ) -> Result<String>,
        ): AiFollowUpCoordinator {
            val coordinator = AiFollowUpCoordinator(
                scope = scope,
                askFollowUp = { qId, base, history, userQuestion ->
                    askFollowUp(qId, base, history, userQuestion, null)
                },
            )
            coordinator.maxHistoryTurns = maxHistoryTurns
            coordinator.maxHistoryChars = maxHistoryChars
            coordinator.askFollowUpStreaming = askFollowUp
            return coordinator
        }

        internal fun createWithHistoryBudget(
            scope: CoroutineScope,
            maxHistoryTurns: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_TURNS,
            maxHistoryChars: Int = DEFAULT_FOLLOW_UP_MAX_HISTORY_CHARS,
            askFollowUp: suspend (
                questionId: Long,
                baseExplanation: String?,
                history: List<AiFollowUpTurn>,
                userQuestion: String,
            ) -> Result<String>,
        ): AiFollowUpCoordinator {
            val coordinator = AiFollowUpCoordinator(scope = scope, askFollowUp = askFollowUp)
            coordinator.maxHistoryTurns = maxHistoryTurns
            coordinator.maxHistoryChars = maxHistoryChars
            return coordinator
        }
    }
}
