package com.xjb.linti.ui

import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import com.xjb.linti.data.aigeneration.AiQuestionRepository
import com.xjb.linti.data.aigeneration.AiQuestionDraftSnapshot
import com.xjb.linti.data.aigeneration.AiQuestionTarget
import com.xjb.linti.data.aigeneration.MaterialChunks
import com.xjb.linti.data.aigeneration.PartialGenerationException
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * ViewModel 级别的 AI 出题与材料出题协调器：
 * - 统一管理普通/X型配对自动分批出题与材料分批出题的状态、活跃 [Job] 与取消控制；
 * - 离开页面、旋转屏幕或跳转设置页时保留实时进度，重进可继续查看或一键取消；
 * - 避免重复并发提交，也不捕获 Composable 状态或导航回调。
 */
internal class AiQuestionCoordinator(
    private val scope: CoroutineScope,
    private val repository: AiQuestionRepository,
    private val readMaterial: suspend (Uri) -> MaterialFileResult,
    private val recognizeMaterialPdf: suspend () -> MaterialFileResult,
    private val clearMaterialFile: () -> Unit,
    private val onMessage: (String) -> Unit,
    private val draftObserver: (Long) -> Flow<AiQuestionDraftSnapshot> = repository::observeState,
) {
    private val _generationState = MutableStateFlow(AiQuestionGenerationUiState())
    val generationState: StateFlow<AiQuestionGenerationUiState> = _generationState.asStateFlow()

    private val _materialState = MutableStateFlow(MaterialGenerationUiState())
    val materialState: StateFlow<MaterialGenerationUiState> = _materialState.asStateFlow()

    private val _draftState = MutableStateFlow(AiQuestionDraftsUiState())
    val draftState: StateFlow<AiQuestionDraftsUiState> = _draftState.asStateFlow()

    private var activeGenerationJob: Job? = null
    private var activeMaterialJob: Job? = null
    private var activeDraftJob: Job? = null
    private val generationSeq = AtomicLong(0L)
    private val materialSeq = AtomicLong(0L)
    private val completionSeq = AtomicLong(0L)
    private val draftSeq = AtomicLong(0L)

    val isBusy: Boolean
        get() = _generationState.value.loading || _materialState.value.loading

    fun observeDrafts(bankId: Long?, force: Boolean = false) {
        if (!force && bankId == _draftState.value.bankId && activeDraftJob?.isActive == true) return
        draftSeq.incrementAndGet()
        activeDraftJob?.cancel()
        activeDraftJob = null
        val previous = _draftState.value
        _draftState.value = if (previous.bankId == bankId) {
            previous.copy(loading = bankId != null, loadError = null)
        } else {
            AiQuestionDraftsUiState(bankId = bankId, loading = bankId != null)
        }
        if (bankId == null) return
        val seq = draftSeq.get()
        val job = scope.launch {
            try {
                draftObserver(bankId).collect { snapshot ->
                    if (draftSeq.get() == seq) {
                        _draftState.value = AiQuestionDraftsUiState(
                            bankId = bankId,
                            drafts = snapshot.drafts,
                            invalid = snapshot.invalid,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (draftSeq.get() != seq) return@launch
                if (!error.isDraftDatabaseFailure()) throw error
                Log.w(TAG, "AI question draft observation failed", error)
                _draftState.update { state ->
                    if (state.bankId == bankId) {
                        state.copy(loading = false, loadError = "草稿读取失败，请重试")
                    } else {
                        state
                    }
                }
            } finally {
                if (activeDraftJob === coroutineContext[Job] && draftSeq.get() == seq) {
                    activeDraftJob = null
                    _draftState.update { state ->
                        if (state.bankId == bankId && state.loading) state.copy(loading = false) else state
                    }
                }
            }
        }
        activeDraftJob = job
    }

    fun retryDrafts() {
        val bankId = _draftState.value.bankId ?: return
        observeDrafts(bankId, force = true)
    }

    private fun Throwable.isDraftDatabaseFailure(): Boolean =
        generateSequence(this) { it.cause }.any { cause ->
            cause is SQLiteException ||
                cause is java.sql.SQLException ||
                (cause is IllegalStateException &&
                    cause.message.orEmpty().contains("connection pool", ignoreCase = true) &&
                    cause.message.orEmpty().contains("closed", ignoreCase = true))
        }

    fun startGeneration(
        target: AiQuestionTarget,
        topic: String?,
        referenceIds: List<Long>,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
    ): Boolean {
        if (isBusy) {
            onMessage("已有 AI 出题任务正在进行，请稍候或先取消")
            return false
        }
        val seq = generationSeq.incrementAndGet()
        _generationState.update {
            it.copy(
                loading = true,
                progress = null,
                error = null,
                errorDetail = null,
                pendingCompletion = null,
            )
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val bankId = repository.generate(
                    target = target,
                    topic = topic,
                    referenceIds = referenceIds,
                    counts = counts,
                    xPairGroupCount = xPairGroupCount,
                    onProgress = { progress ->
                        if (generationSeq.get() == seq) {
                            _generationState.update { state -> state.copy(progress = progress) }
                        }
                    },
                )
                if (generationSeq.get() != seq) return@launch
                val createdBankId = if (target is AiQuestionTarget.New) bankId else null
                val createdBankName = if (target is AiQuestionTarget.New) target.name.trim() else ""
                _generationState.update {
                    it.copy(
                        loading = false,
                        progress = null,
                        createdBankId = createdBankId ?: it.createdBankId,
                        createdBankName = if (createdBankId != null) createdBankName else it.createdBankName,
                        pendingCompletion = AiQuestionGenerationCompletion(
                            id = completionSeq.incrementAndGet(),
                            createdBankId = createdBankId,
                            createdBankName = createdBankName,
                            openReview = true,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                if (generationSeq.get() == seq) {
                    _generationState.update { it.copy(loading = false, progress = null) }
                }
                throw cancelled
            } catch (partial: PartialGenerationException) {
                if (generationSeq.get() != seq) return@launch
                val underlying = partial.underlying
                val detail = when (underlying) {
                    is AiExplanationException -> underlying.detailMessage?.takeIf { it.isNotBlank() } ?: defaultAiErrorDetail(underlying.reason)
                    else -> underlying.message ?: "未知错误"
                }
                val reason = (underlying as? AiExplanationException)?.reason
                val createdBankId = if (target is AiQuestionTarget.New) partial.bankId else null
                val createdBankName = if (target is AiQuestionTarget.New) target.name.trim() else ""
                val summaryMsg = "已保存 ${partial.savedCount} 题（${partial.completedBatches}/${partial.totalBatches} 批），后续失败：$detail"
                _generationState.update {
                    it.copy(
                        loading = false,
                        progress = null,
                        error = reason,
                        errorDetail = "已保存 ${partial.savedCount} 题（完成 ${partial.completedBatches}/${partial.totalBatches} 批），后续批次失败：$detail",
                        createdBankId = createdBankId ?: it.createdBankId,
                        createdBankName = if (createdBankId != null) createdBankName else it.createdBankName,
                        pendingCompletion = AiQuestionGenerationCompletion(
                            id = completionSeq.incrementAndGet(),
                            createdBankId = createdBankId,
                            createdBankName = createdBankName,
                            openReview = true,
                            message = summaryMsg,
                        ),
                    )
                }
            } catch (error: AiExplanationException) {
                if (generationSeq.get() != seq) return@launch
                val detail = error.detailMessage?.takeIf { it.isNotBlank() } ?: defaultAiErrorDetail(error.reason)
                val openSettings = error.reason == AiExplanationError.NOT_CONFIGURED
                _generationState.update {
                    it.copy(
                        loading = false,
                        progress = null,
                        error = error.reason,
                        errorDetail = detail,
                        pendingCompletion = if (openSettings) {
                            AiQuestionGenerationCompletion(
                                id = completionSeq.incrementAndGet(),
                                openSettings = true,
                                message = error.reason.message,
                            )
                        } else {
                            it.pendingCompletion
                        },
                    )
                }
            } catch (error: Exception) {
                if (generationSeq.get() != seq) return@launch
                Log.w(TAG, "AI question generation failed", error)
                _generationState.update {
                    it.copy(
                        loading = false,
                        progress = null,
                        error = null,
                        errorDetail = "生成失败：${error.message ?: "未知错误，请重试"}",
                    )
                }
            } finally {
                if (activeGenerationJob === coroutineContext[Job]) {
                    activeGenerationJob = null
                }
                if (generationSeq.get() == seq && _generationState.value.loading) {
                    _generationState.update { it.copy(loading = false, progress = null) }
                }
            }
        }
        activeGenerationJob = job
        job.start()
        return true
    }

    fun cancelGeneration() {
        val job = activeGenerationJob ?: return
        if (!job.isActive && !_generationState.value.loading) return
        generationSeq.incrementAndGet()
        activeGenerationJob = null
        job.cancel()
        _generationState.update {
            it.copy(
                loading = false,
                progress = null,
                error = null,
                errorDetail = null,
            )
        }
        onMessage("已取消 AI 出题")
    }

    fun consumeCompletion(id: Long) {
        _generationState.update { state ->
            if (state.pendingCompletion?.id == id) state.copy(pendingCompletion = null) else state
        }
    }

    fun updateMaterialText(text: String) {
        _materialState.update { state ->
            if (state.loading) return@update state
            state.copy(material = text, fileName = "", batches = emptyList(), config = null)
        }
    }

    fun updateMaterialCount(type: QuestionType, value: Int, maxTotal: Int) {
        _materialState.update { state ->
            if (state.loading) return@update state
            val currentTotal = state.counts.values.sum()
            val currentValue = state.counts[type] ?: 0
            val maxAllowed = (maxTotal - (currentTotal - currentValue)).coerceAtLeast(0)
            state.copy(
                counts = state.counts + (type to value.coerceIn(0, maxAllowed)),
                batches = emptyList(),
                config = null,
            )
        }
    }

    fun dismissMaterialFileError() {
        _materialState.update { it.copy(fileError = null) }
    }

    fun dismissMaterialOcrConfirm() {
        _materialState.update { it.copy(ocrConfirm = null) }
        clearMaterialFile()
    }

    fun dismissMaterialConfirm() {
        _materialState.update { it.copy(confirmVisible = false) }
    }

    fun pickMaterialFile(uri: Uri) {
        if (isBusy) {
            onMessage("当前有任务正在进行，请稍候或先取消")
            return
        }
        val seq = materialSeq.incrementAndGet()
        _materialState.update {
            it.copy(loading = true, loadingText = "正在读取并提取文件文字…", fileError = null)
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = readMaterial(uri)
                if (materialSeq.get() == seq) {
                    applyMaterialFileResult(result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "pickMaterialFile failed", error)
                if (materialSeq.get() == seq) {
                    applyMaterialFileResult(
                        MaterialFileResult.Failed(error.message?.takeIf { it.isNotBlank() } ?: "无法读取文件，请检查文件格式"),
                    )
                }
            } finally {
                if (activeMaterialJob === coroutineContext[Job]) {
                    activeMaterialJob = null
                }
                if (materialSeq.get() == seq) {
                    _materialState.update { it.copy(loading = false, loadingText = "") }
                }
            }
        }
        activeMaterialJob = job
        job.start()
    }

    fun confirmMaterialPdfOcr() {
        if (isBusy) {
            onMessage("当前有任务正在进行，请稍候或先取消")
            return
        }
        val seq = materialSeq.incrementAndGet()
        _materialState.update {
            it.copy(ocrConfirm = null, loading = true, loadingText = "正在使用 AI 多模态提取扫描 PDF 文字…")
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = recognizeMaterialPdf()
                if (materialSeq.get() == seq) {
                    applyMaterialFileResult(result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "confirmMaterialPdfOcr failed", error)
                if (materialSeq.get() == seq) {
                    applyMaterialFileResult(
                        MaterialFileResult.Failed(error.message?.takeIf { it.isNotBlank() } ?: "PDF 多模态文字提取失败，请重试"),
                    )
                }
            } finally {
                if (activeMaterialJob === coroutineContext[Job]) {
                    activeMaterialJob = null
                }
                if (materialSeq.get() == seq) {
                    _materialState.update { it.copy(loading = false, loadingText = "") }
                }
            }
        }
        activeMaterialJob = job
        job.start()
    }

    private fun applyMaterialFileResult(result: MaterialFileResult) {
        _materialState.update { state ->
            when (result) {
                is MaterialFileResult.Text -> state.copy(
                    material = result.text,
                    fileName = result.fileName,
                    batches = emptyList(),
                    config = null,
                    fileError = null,
                    ocrConfirm = null,
                )
                is MaterialFileResult.NeedsOcr -> state.copy(
                    material = "",
                    fileName = "",
                    batches = emptyList(),
                    config = null,
                    ocrConfirm = result,
                    fileError = null,
                )
                is MaterialFileResult.Failed -> state.copy(
                    material = "",
                    fileName = "",
                    batches = emptyList(),
                    config = null,
                    fileError = result,
                    ocrConfirm = null,
                )
            }
        }
    }

    /** 准备材料分批计划并弹出发送确认；若未配置 AI 服务返回 false 供界面跳转设置。 */
    fun prepareMaterialGeneration(target: AiQuestionTarget): Boolean {
        if (isBusy) {
            onMessage("已有 AI 出题任务正在进行，请稍候或先取消")
            return true
        }
        val state = _materialState.value
        return try {
            val prepared = repository.materialConfig()
            val host = repository.serviceHost(prepared)
            val batches = MaterialChunks.plan(state.material, state.counts).map { MaterialBatchStatus(it) }
            _materialState.update {
                it.copy(
                    host = host,
                    config = prepared,
                    batches = batches,
                    generationError = null,
                    activeTarget = target,
                    confirmVisible = true,
                )
            }
            true
        } catch (error: AiExplanationException) {
            _materialState.update { it.copy(generationError = error.reason) }
            onMessage(error.reason.message)
            error.reason != AiExplanationError.NOT_CONFIGURED
        }
    }

    fun startMaterialBatches(target: AiQuestionTarget, indices: List<Int>): Boolean {
        val snapshot = _materialState.value
        val requestConfig = snapshot.config ?: return false
        if (isBusy) {
            onMessage("已有 AI 出题任务正在进行，请稍候或先取消")
            return false
        }
        val validIndices = indices.filter { it in snapshot.batches.indices }
        if (validIndices.isEmpty()) return false
        val seq = materialSeq.incrementAndGet()
        _materialState.update {
            it.copy(confirmVisible = false, loading = true, activeTarget = target, generationError = null)
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var currentTarget = target
            try {
                for (index in validIndices) {
                    if (materialSeq.get() != seq) break
                    val batchStatus = _materialState.value.batches.getOrNull(index) ?: continue
                    val totalBatches = _materialState.value.batches.size
                    updateBatchStatus(index, seq, state = "生成中", loadingText = "正在生成第 ${batchStatus.batch.index} / $totalBatches 批题目…")
                    try {
                        val bankId = repository.generateMaterialBatch(currentTarget, batchStatus.batch, requestConfig)
                        if (currentTarget is AiQuestionTarget.New) {
                            val newName = currentTarget.name.trim()
                            currentTarget = AiQuestionTarget.Existing(bankId)
                            _materialState.update { state ->
                                state.copy(
                                    createdBankId = bankId,
                                    createdBankName = newName,
                                    activeTarget = currentTarget,
                                )
                            }
                        }
                        if (materialSeq.get() != seq) break
                        updateBatchStatus(index, seq, state = "已完成")
                    } catch (cancelled: CancellationException) {
                        updateBatchStatus(index, seq, state = "已取消")
                        throw cancelled
                    } catch (error: AiExplanationException) {
                        if (materialSeq.get() != seq) break
                        updateBatchStatus(index, seq, state = "失败", error = error.reason)
                    } catch (error: Exception) {
                        Log.w(TAG, "Material batch generation failed", error)
                        if (materialSeq.get() != seq) break
                        updateBatchStatus(index, seq, state = "失败", error = AiExplanationError.SERVER)
                    }
                }
            } finally {
                if (activeMaterialJob === coroutineContext[Job]) {
                    activeMaterialJob = null
                }
                if (materialSeq.get() == seq) {
                    _materialState.update { it.copy(loading = false, loadingText = "") }
                }
            }
        }
        activeMaterialJob = job
        job.start()
        return true
    }

    private fun updateBatchStatus(
        index: Int,
        seq: Long,
        state: String,
        error: AiExplanationError? = null,
        loadingText: String? = null,
    ) {
        if (materialSeq.get() != seq) return
        _materialState.update { current ->
            if (index !in current.batches.indices) return@update current
            current.copy(
                loadingText = loadingText ?: current.loadingText,
                batches = current.batches.toMutableList().also {
                    it[index] = it[index].copy(state = state, error = error)
                },
            )
        }
    }

    fun cancelMaterialTask() {
        val job = activeMaterialJob ?: return
        if (!job.isActive && !_materialState.value.loading) return
        materialSeq.incrementAndGet()
        activeMaterialJob = null
        job.cancel()
        _materialState.update { state ->
            state.copy(
                loading = false,
                loadingText = "",
                batches = state.batches.map { batch ->
                    if (batch.state == "生成中") batch.copy(state = "已取消", error = null) else batch
                },
            )
        }
        onMessage("已取消当前任务")
    }

    private companion object {
        const val TAG = "AiQuestionCoordinator"

        fun defaultAiErrorDetail(error: AiExplanationError): String = when (error) {
            AiExplanationError.NOT_CONFIGURED -> "请先在「AI 服务」设置中填写并保存 API Key"
            AiExplanationError.INVALID_CONFIGURATION -> "请检查 AI 接口地址与 API Key 格式是否正确"
            AiExplanationError.HTTPS_REQUIRED -> "AI 接口地址必须使用 HTTPS"
            AiExplanationError.UNAUTHORIZED -> "API Key 无效、已过期或无访问权限，请前往设置核对"
            AiExplanationError.TIMEOUT -> "请求等待超时，可减少单次生成题数或调低思考强度后重试"
            AiExplanationError.NETWORK -> "网络连接失败，请检查网络环境后重试"
            AiExplanationError.RESPONSE -> "AI 未按预期 JSON 格式返回或题数不符，可点击生成重试"
            AiExplanationError.SERVER -> "AI 服务端异常或受限（如余额不足、请求频繁），请稍后重试"
            AiExplanationError.QUESTION_MISSING -> "所选参照题目不存在"
        }
    }
}
