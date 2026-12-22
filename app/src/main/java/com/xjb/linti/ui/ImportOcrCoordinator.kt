package com.xjb.linti.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.import.AiConfigurationException
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.DraftValidator
import com.xjb.linti.data.import.MergedPdfPage
import com.xjb.linti.data.import.OcrDraftPostProcessor
import com.xjb.linti.data.import.OpenAiCompatibleAiClient
import com.xjb.linti.data.import.PdfOcrMergeMode
import com.xjb.linti.data.import.PdfOcrMergeResult
import com.xjb.linti.data.import.PdfOcrMerger
import com.xjb.linti.data.import.PdfOcrPlan
import com.xjb.linti.data.import.PdfOcrPlanner
import com.xjb.linti.data.import.PdfPageInspection
import com.xjb.linti.data.import.PdfPageInspector
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.import.SplitDraftResolver
import com.xjb.linti.data.import.SplitFileMatcher
import com.xjb.linti.data.import.SplitImportOutcome
import com.xjb.linti.data.ocr.CropRect
import com.xjb.linti.data.ocr.DeepSeekOcrClient
import com.xjb.linti.data.ocr.ImageOcrBitmaps
import com.xjb.linti.data.ocr.OcrException
import com.xjb.linti.data.ocr.OcrFailureKind
import com.xjb.linti.data.ocr.OcrKeyResolver
import com.xjb.linti.data.ocr.OcrKeySource
import com.xjb.linti.data.ocr.OcrLimits
import com.xjb.linti.data.ocr.OcrPageData
import com.xjb.linti.data.ocr.OcrRecognitionMode
import com.xjb.linti.data.ocr.OcrUploadNaming
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 导题、分文件校对、未入库草稿持久化与 DeepSeek 在线 OCR 协调器。 */
internal class ImportOcrCoordinator(
    private val application: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val ocrClientFactory: () -> DeepSeekOcrClient?,
    private val ocrKeySourceOverride: OcrKeySource?,
    private val queryDisplayName: (Uri) -> String?,
    private val releaseQuestionImages: (List<QuestionImage>) -> Unit,
    private val onSettingsChanged: (SettingsSnapshot) -> Unit,
    private val onMessage: (String) -> Unit,
) {
    private val repository = container.repository

    private val _importState = MutableStateFlow(ImportUiState())
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    private val _importProgress = MutableStateFlow(ImportProgressUiState())
    val importProgress: StateFlow<ImportProgressUiState> = _importProgress.asStateFlow()

    private val _importNavigation = Channel<ImportNavigationTarget>(Channel.BUFFERED)
    val importNavigation = _importNavigation.receiveAsFlow()

    private val _splitImportState = MutableStateFlow(SplitImportUiState())
    val splitImportState: StateFlow<SplitImportUiState> = _splitImportState.asStateFlow()

    private val _imageOcrState = MutableStateFlow(ImageOcrUiState())
    val imageOcrState: StateFlow<ImageOcrUiState> = _imageOcrState.asStateFlow()

    private val _imageOcrPreview = MutableStateFlow<android.graphics.Bitmap?>(null)
    val imageOcrPreview: StateFlow<android.graphics.Bitmap?> = _imageOcrPreview.asStateFlow()

    private val _pdfOcrState = MutableStateFlow(PdfOcrUiState())
    val pdfOcrState: StateFlow<PdfOcrUiState> = _pdfOcrState.asStateFlow()

    private data class CachedImageOcr(
        val text: String,
        val purpose: String,
        val uploadCopyPath: String,
    )

    private data class CachedPdfOcr(
        val pages: List<OcrPageData>,
        val purpose: String,
        val scanPageIndices: List<Int>? = null,
    )

    private var activeImportJob: Job? = null
    private val draftPersistMutex = Mutex()
    private val draftLocalIdTracker = DraftLocalIdTracker()
    private val _draftLocalIds = MutableStateFlow<List<Long>>(emptyList())
    internal val draftLocalIds: StateFlow<List<Long>> = _draftLocalIds.asStateFlow()
    private val splitMatchGeneration = AtomicLong()
    private val ocrGeneration = AtomicLong()
    private val imagePageIdSeq = AtomicLong()
    private var ocrJob: Job? = null
    private var pdfInspection: PdfPageInspection? = null
    private val imagePreviewBitmaps = object : LruCache<Long, Bitmap>(MAX_PREVIEW_CACHE_KB) {
        override fun sizeOf(key: Long, value: Bitmap): Int =
            if (value.isRecycled) 1 else maxOf(1, value.allocationByteCount / 1024)
    }
    private val imageOcrCache = mutableMapOf<Long, CachedImageOcr>()
    private var cachedPdfOcr: CachedPdfOcr? = null

    private fun resetDraftLocalIds(count: Int) {
        _draftLocalIds.value = draftLocalIdTracker.reset(count)
    }

    private fun removeDraftLocalIds(indices: Set<Int>) {
        _draftLocalIds.value = draftLocalIdTracker.removeIndices(indices)
    }

    private var materialPdf: File? = null
    private var materialPdfName: String = ""
    private var materialInspection: PdfPageInspection? = null

    fun backgroundImport() {
        _importProgress.update { state ->
            if (state.isImporting) state.copy(isBackgrounded = true) else state
        }
    }

    fun cancelActiveImport() {
        if (_importProgress.value.activeOcrSource != null) {
            cancelOcr()
            _importProgress.value = ImportProgressUiState()
        }
        activeImportJob?.cancel()
    }

    fun clearImportProgressError() {
        _importProgress.update { it.copy(error = null) }
    }

    fun startImport(uri: Uri, kind: DocumentKind, method: ImportMethod) {
        if (activeImportJob?.isCompleted == false ||
            _importProgress.value.awaitingPdfDecision ||
            _importProgress.value.activeOcrSource != null
        ) {
            return
        }
        activeImportJob = scope.launch {
            try {
                if (kind == DocumentKind.PDF) {
                    importPdfFromUri(uri, method, navigateOnSuccess = true)
                } else {
                    importFromUri(uri, kind, method, navigateOnSuccess = true)
                }
            } catch (cancelled: CancellationException) {
                _importProgress.value = ImportProgressUiState()
                throw cancelled
            } finally {
                if (activeImportJob === coroutineContext[Job]) {
                    activeImportJob = null
                }
            }
        }
    }

    fun startPasteImport(rawText: String, method: ImportMethod) {
        if (rawText.isBlank()) {
            onMessage("请先输入或粘贴题目内容")
            return
        }
        if (activeImportJob?.isCompleted == false ||
            _importProgress.value.awaitingPdfDecision ||
            _importProgress.value.activeOcrSource != null
        ) {
            return
        }
        activeImportJob = scope.launch {
            try {
                importFromText(rawText, method, navigateOnSuccess = true)
            } catch (cancelled: CancellationException) {
                _importProgress.value = ImportProgressUiState()
                throw cancelled
            } finally {
                if (activeImportJob === coroutineContext[Job]) {
                    activeImportJob = null
                }
            }
        }
    }

    suspend fun importFromText(
        rawText: String,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            onMessage("请先输入或粘贴题目内容")
            return false
        }
        _importProgress.value = ImportProgressUiState(
            isImporting = true,
            isBackgrounded = false,
            fileName = PASTE_IMPORT_LABEL,
            progressText = "正在解析粘贴文本…",
            method = method,
            kind = DocumentKind.TXT,
        )
        var emptyReason: String? = null
        var recognizedCount = 0
        var builtState: ImportUiState? = null
        return try {
            withContext(Dispatchers.IO) {
                val run = trimmed.toByteArray(Charsets.UTF_8).inputStream().use { input ->
                    container.importPipeline.run(
                        input = input,
                        fileName = PASTE_IMPORT_FILE_NAME,
                        method = method,
                        kindOverride = DocumentKind.TXT,
                    ) { progress ->
                        _importProgress.update { state -> state.copy(progressText = progress) }
                    }
                }
                val now = System.currentTimeMillis()
                val job = ImportJob(
                    fileName = PASTE_IMPORT_LABEL,
                    mimeType = "text/plain",
                    kind = DocumentKind.TXT.storageValue,
                    method = run.method,
                    status = if (run.questions.isEmpty()) ImportStatus.FAILED else ImportStatus.REVIEW,
                    recognizedCount = run.recognizedCount,
                    confirmedCount = run.confirmedCount,
                    pendingCount = run.pendingCount,
                    failedCount = run.failedCount,
                    createdAt = now,
                    warnings = run.warnings,
                )
                emptyReason = if (run.questions.isEmpty()) {
                    run.warnings.firstOrNull() ?: "未能从文本中识别出题目，请检查格式或切换 AI 解析"
                } else {
                    null
                }
                recognizedCount = run.questions.size
                if (emptyReason == null) {
                    val reviewState = ImportUiState(
                        fileName = PASTE_IMPORT_LABEL,
                        method = run.method,
                        kind = DocumentKind.TXT,
                        drafts = run.questions,
                        warnings = run.warnings,
                        failedCount = run.failedCount,
                        targetBankId = null,
                        newBankName = defaultImportBankName(PASTE_IMPORT_LABEL),
                    )
                    val jobId = repository.insertImportReview(job, reviewState.toReviewSnapshot())
                    builtState = reviewState.copy(jobId = jobId)
                } else {
                    repository.insertImportJob(job)
                }
            }
            if (emptyReason != null) {
                _importProgress.value = ImportProgressUiState(error = emptyReason)
                onMessage(emptyReason!!)
                false
            } else {
                val wasBackgrounded = _importProgress.value.isBackgrounded
                if (wasBackgrounded) {
                    onMessage("「$PASTE_IMPORT_LABEL」解析完成（共 $recognizedCount 题），可在「最近导入」中继续校对")
                }
                _importProgress.value = ImportProgressUiState()
                if (!wasBackgrounded && builtState != null) {
                    clearImport()
                    val ready = requireNotNull(builtState)
                    resetDraftLocalIds(ready.drafts.size)
                    _importState.value = ready
                    if (navigateOnSuccess) _importNavigation.trySend(ImportNavigationTarget.REVIEW)
                }
                true
            }
        } catch (error: CancellationException) {
            _importProgress.value = ImportProgressUiState()
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "importFromText failed", error)
            val message = "解析失败：${error.message ?: "未知错误"}"
            _importProgress.value = ImportProgressUiState(error = message)
            onMessage(message)
            false
        }
    }

    suspend fun questionStemsForBank(bankId: Long): List<String> =
        repository.questionStemsForBank(bankId)

    fun openPendingPdf() {
        if (!_importProgress.value.awaitingPdfDecision) return
        _importProgress.value = ImportProgressUiState()
        _importNavigation.trySend(ImportNavigationTarget.PDF_OCR)
    }

    fun dismissPendingPdf() {
        if (!_importProgress.value.awaitingPdfDecision) return
        onPdfOcrScreenLeft()
        _importProgress.value = ImportProgressUiState()
    }

    suspend fun openImportJobForReview(jobId: Long): Boolean {
        val snapshot = draftPersistMutex.withLock {
            repository.getImportReviewDraft(jobId)
        }
        if (snapshot == null) {
            onMessage("该待校对记录缺少草稿数据，请重新导入")
            return false
        }
        val validTargetBankId = snapshot.targetBankId?.takeIf { id -> repository.getBank(id) != null }
        val validTargetChapterId = snapshot.targetChapterId?.takeIf { chapterId ->
            validTargetBankId != null && runCatching {
                repository.getChapters(validTargetBankId).any { it.id == chapterId }
            }.getOrDefault(false)
        }
        val restoredNewBankName = snapshot.newBankName.ifBlank {
            if (validTargetBankId == null) defaultImportBankName(snapshot.fileName) else ""
        }
        if (snapshot.targetBankId != null && validTargetBankId == null) {
            onMessage("原目标题库已不存在，已改为新建题库「$restoredNewBankName」")
        }
        val ocrSource = snapshot.ocrSourceName?.let { name ->
            runCatching { OcrImportSource.valueOf(name) }.getOrNull()
        }
        resetDraftLocalIds(snapshot.drafts.size)
        _importState.value = ImportUiState(
            jobId = jobId,
            fileName = snapshot.fileName,
            method = snapshot.method,
            kind = snapshot.kind,
            drafts = snapshot.drafts,
            warnings = snapshot.warnings,
            failedCount = snapshot.failedCount,
            targetBankId = validTargetBankId,
            targetChapterId = validTargetChapterId,
            newBankName = restoredNewBankName,
            isSplitFile = snapshot.isSplitFile,
            answerFileName = snapshot.answerFileName,
            splitProblems = snapshot.splitProblems,
            ocrSource = ocrSource,
            requiresValidAnswers = snapshot.requiresValidAnswers,
            sourcePages = snapshot.sourcePages,
            originalPreviewPath = snapshot.originalPreviewPath ?: snapshot.originalPreviewPaths.firstOrNull(),
            originalPreviewPaths = snapshot.originalPreviewPaths.ifEmpty { listOfNotNull(snapshot.originalPreviewPath) },
            pdfPreviewPath = snapshot.pdfPreviewPath,
            isManualEntry = snapshot.isManualEntry,
        )
        return true
    }

    fun deleteImportJob(jobId: Long) {
        scope.launch(Dispatchers.IO) {
            try {
                val snapshot = draftPersistMutex.withLock { repository.deletePendingImportReview(jobId) }
                snapshot?.originalPreviewPath?.let { File(it).delete() }
                snapshot?.originalPreviewPaths?.forEach { File(it).delete() }
                snapshot?.pdfPreviewPath?.let { File(it).delete() }
                repository.cleanImages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "deletePendingImportReview failed", error)
                onMessage("删除草稿失败：${error.message ?: "请重试"}")
            }
        }
    }

    private fun ImportUiState.toReviewSnapshot(): ImportReviewSnapshot = ImportReviewSnapshot(
        fileName = fileName,
        method = method,
        kind = kind,
        drafts = drafts,
        warnings = warnings,
        failedCount = failedCount,
        targetBankId = targetBankId,
        targetChapterId = targetChapterId,
        newBankName = newBankName,
        isSplitFile = isSplitFile,
        answerFileName = answerFileName,
        splitProblems = splitProblems,
        ocrSourceName = ocrSource?.name,
        requiresValidAnswers = requiresValidAnswers,
        sourcePages = sourcePages,
        originalPreviewPath = originalPreviewPath ?: originalPreviewPaths.firstOrNull(),
        originalPreviewPaths = originalPreviewPaths.ifEmpty { listOfNotNull(originalPreviewPath) },
        pdfPreviewPath = pdfPreviewPath,
        isManualEntry = isManualEntry,
    )

    private fun schedulePersistReviewDraft() {
        val state = _importState.value
        val jobId = state.jobId ?: return
        if (state.confirmedBankId != null || state.drafts.isEmpty()) return
        val snapshot = state.toReviewSnapshot()
        // 在调用顺序中进入互斥队列，避免较早的编辑在较新的编辑之后保存。
        container.appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                draftPersistMutex.withLock {
                    repository.saveImportReviewDraft(jobId, snapshot)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "saveImportReviewDraft failed", error)
                onMessage("校对草稿保存失败：${error.message ?: "请重试"}")
            }
        }
    }

    suspend fun importFromUri(
        uri: Uri,
        kind: DocumentKind?,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        val preserveBackground = _importProgress.value.isImporting && _importProgress.value.isBackgrounded
        if (!preserveBackground) {
            _importProgress.value = ImportProgressUiState(
                isImporting = true,
                isBackgrounded = false,
                progressText = "正在读取文件…",
                method = method,
                kind = kind,
            )
        } else {
            _importProgress.update {
                it.copy(
                    isImporting = true,
                    progressText = "正在读取文件…",
                    method = method,
                    kind = kind,
                    error = null,
                )
            }
        }
        var stagedImages: List<QuestionImage> = emptyList()
        var emptyReason: String? = null
        var resolvedFileName = "导入文件"
        var recognizedCount = 0
        var builtState: ImportUiState? = null
        return try {
            withContext(Dispatchers.IO) {
                val resolver = application.contentResolver
                val fileName = queryDisplayName(uri) ?: uri.lastPathSegment ?: "导入文件"
                resolvedFileName = fileName
                val mimeType = resolver.getType(uri)
                _importProgress.update { it.copy(fileName = fileName) }
                val run = resolver.openInputStream(uri)?.use { input ->
                    container.importPipeline.run(input, fileName, method, kind) { progress ->
                        _importProgress.update { state -> state.copy(progressText = progress) }
                    }.also { result ->
                        stagedImages = result.questions.flatMap { it.images }
                    }
                } ?: error("无法打开所选文件")
                val now = System.currentTimeMillis()
                val job = ImportJob(
                    fileName = fileName,
                    mimeType = mimeType,
                    kind = run.extraction.kind.storageValue,
                    method = method,
                    status = if (run.questions.isEmpty()) ImportStatus.FAILED else ImportStatus.REVIEW,
                    recognizedCount = run.recognizedCount,
                    confirmedCount = run.confirmedCount,
                    pendingCount = run.pendingCount,
                    failedCount = run.failedCount,
                    createdAt = now,
                    warnings = run.warnings,
                )
                emptyReason = if (run.questions.isEmpty()) {
                    run.warnings.firstOrNull() ?: "未能从文件中识别出题目"
                } else {
                    null
                }
                recognizedCount = run.questions.size
                if (emptyReason == null) {
                    val reviewState = ImportUiState(
                        fileName = fileName,
                        method = method,
                        kind = run.extraction.kind,
                        drafts = run.questions,
                        warnings = run.warnings,
                        failedCount = run.failedCount,
                        targetBankId = null,
                        newBankName = defaultImportBankName(fileName),
                    )
                    val jobId = repository.insertImportReview(job, reviewState.toReviewSnapshot())
                    builtState = reviewState.copy(jobId = jobId)
                } else {
                    repository.insertImportJob(job)
                }
            }
            if (emptyReason != null) {
                _importProgress.value = ImportProgressUiState(error = emptyReason)
                onMessage(emptyReason)
                false
            } else {
                val wasBackgrounded = _importProgress.value.isBackgrounded
                _importProgress.value = ImportProgressUiState()
                if (!wasBackgrounded && builtState != null) {
                    clearImport()
                    val ready = requireNotNull(builtState)
                    resetDraftLocalIds(ready.drafts.size)
                    _importState.value = ready
                    if (navigateOnSuccess) _importNavigation.trySend(ImportNavigationTarget.REVIEW)
                } else if (wasBackgrounded) {
                    onMessage("「$resolvedFileName」导入完成（共 $recognizedCount 题），可在「最近导入」中继续校对")
                }
                true
            }
        } catch (error: CancellationException) {
            _importProgress.value = ImportProgressUiState()
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "importFromUri failed", error)
            val message = "导入失败：${error.message ?: "未知错误"}"
            _importProgress.value = ImportProgressUiState(error = message)
            onMessage(message)
            false
        } finally {
            // Room 事务提交后由草稿引用保护图片，取消和失败时可清理未引用图片。
            if (stagedImages.isNotEmpty()) releaseQuestionImages(stagedImages)
        }
    }

    suspend fun startManualEntry(): Boolean {
        clearImport()
        val warnings = listOf("手动录入仅保存在本机，确认入库前请逐项核对")
        val state = ImportUiState(
            fileName = "手动录入",
            method = ImportMethod.LOCAL_ONLY,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "",
                    options = listOf(
                        QuestionOption("A", ""),
                        QuestionOption("B", ""),
                        QuestionOption("C", ""),
                        QuestionOption("D", ""),
                    ),
                    answer = "",
                    explanation = "",
                    confidence = 0.3,
                    needsReview = true,
                    reviewReasons = listOf("手动录入，请核对题干、选项与答案"),
                    sourceFileName = "手动录入",
                ),
            ),
            warnings = warnings,
            targetBankId = null,
            newBankName = defaultImportBankName("手动录入"),
            isManualEntry = true,
        )
        val job = ImportJob(
            fileName = "手动录入",
            mimeType = null,
            kind = DocumentKind.TXT.storageValue,
            method = ImportMethod.LOCAL_ONLY,
            status = ImportStatus.REVIEW,
            recognizedCount = 1,
            confirmedCount = 0,
            pendingCount = 1,
            failedCount = 0,
            createdAt = System.currentTimeMillis(),
            warnings = warnings,
        )
        val jobId = repository.insertImportReview(job, state.toReviewSnapshot())
        resetDraftLocalIds(state.drafts.size)
        _importState.value = state.copy(jobId = jobId)
        return true
    }

    fun updateImportDraft(index: Int, draft: DraftQuestion) {
        _importState.update { state ->
            if (index !in state.drafts.indices) return@update state
            if (!state.isSplitFile && !state.requiresValidAnswers) {
                return@update state.copy(drafts = state.drafts.toMutableList().also { it[index] = draft })
            }
            val old = state.drafts[index]
            val result = SplitDraftResolver.afterEdit(draft, old, state.splitProblems[index])
            state.copy(
                drafts = state.drafts.toMutableList().also { it[index] = result.draft },
                splitProblems = if (result.resolved) state.splitProblems - index else state.splitProblems,
            )
        }
        schedulePersistReviewDraft()
    }

    fun batchDeleteDrafts(indices: Set<Int>) {
        if (indices.isEmpty()) return
        var removedImages: List<QuestionImage> = emptyList()
        var shouldReleaseImmediately = false
        var emptyJobIdToDelete: Long? = null
        var deletedIndices: Set<Int> = emptySet()
        _importState.update { state ->
            val validIndices = indices.filterTo(HashSet()) { it in state.drafts.indices }
            if (validIndices.isEmpty()) return@update state
            deletedIndices = validIndices
            val keptEntries = state.drafts.withIndex().filter { it.index !in validIndices }
            val removedDrafts = state.drafts.filterIndexed { index, _ -> index in validIndices }
            removedImages = removedDrafts.flatMap { it.images }
            shouldReleaseImmediately = state.jobId == null
            val indexRemap = keptEntries.withIndex().associate { (newIndex, entry) -> entry.index to newIndex }
            val newDrafts = keptEntries.map { it.value }
            val newSplitProblems = state.splitProblems.mapNotNull { (oldIdx, problem) ->
                indexRemap[oldIdx]?.let { newIdx -> newIdx to problem }
            }.toMap()
            val newSourcePages = state.sourcePages.mapNotNull { (oldIdx, page) ->
                indexRemap[oldIdx]?.let { newIdx -> newIdx to page }
            }.toMap()
            if (newDrafts.isEmpty()) {
                emptyJobIdToDelete = state.jobId
            }
            state.copy(
                jobId = if (newDrafts.isEmpty()) null else state.jobId,
                drafts = newDrafts,
                splitProblems = newSplitProblems,
                sourcePages = newSourcePages,
                error = null,
            )
        }
        if (deletedIndices.isNotEmpty()) {
            removeDraftLocalIds(deletedIndices)
        }
        if (shouldReleaseImmediately && removedImages.isNotEmpty()) {
            releaseQuestionImages(removedImages)
        }
        emptyJobIdToDelete?.let { deleteImportJob(it) } ?: schedulePersistReviewDraft()
    }

    fun batchChangeDraftType(indices: Set<Int>, type: QuestionType) {
        if (indices.isEmpty()) return
        _importState.update { state ->
            val validIndices = indices.filterTo(HashSet()) { it in state.drafts.indices }
            if (validIndices.isEmpty()) return@update state
            val updatedProblems = state.splitProblems.toMutableMap()
            val updatedDrafts = state.drafts.mapIndexed { index, draft ->
                if (index !in validIndices || draft.type == type) return@mapIndexed draft
                val adapted = adaptDraftToType(draft, type)
                if (state.isSplitFile || state.requiresValidAnswers) {
                    val result = SplitDraftResolver.afterEdit(adapted, draft, updatedProblems[index])
                    if (result.resolved) updatedProblems.remove(index)
                    result.draft
                } else {
                    adapted
                }
            }
            state.copy(drafts = updatedDrafts, splitProblems = updatedProblems)
        }
        schedulePersistReviewDraft()
    }

    fun confirmAllValidImportDrafts(): Int {
        var confirmed = 0
        _importState.update { state ->
            val updatedProblems = state.splitProblems.toMutableMap()
            val updatedDrafts = state.drafts.mapIndexed { index, draft ->
                if (!draft.needsReview) return@mapIndexed draft
                val candidate = draft.copy(
                    needsReview = false,
                    reviewReasons = emptyList(),
                    confidence = 1.0,
                )
                if (state.isSplitFile || state.requiresValidAnswers) {
                    val result = SplitDraftResolver.afterEdit(candidate, draft, updatedProblems[index])
                    if (result.resolved) updatedProblems.remove(index)
                    if (!result.draft.needsReview) confirmed++
                    result.draft
                } else {
                    if (DraftValidator.validate(candidate).reasons.isEmpty()) {
                        confirmed++
                        candidate
                    } else {
                        draft
                    }
                }
            }
            state.copy(drafts = updatedDrafts, splitProblems = updatedProblems)
        }
        schedulePersistReviewDraft()
        return confirmed
    }

    fun resolveSplitConflict(index: Int, useExternalAnswer: Boolean) {
        _importState.update { state ->
            if (!state.isSplitFile || index !in state.drafts.indices) return@update state
            val problem = state.splitProblems[index] as? SplitDraftProblem.Conflict ?: return@update state
            val draft = state.drafts[index]
            val candidate = if (useExternalAnswer) {
                SplitFileMatcher.applyExternalAnswer(draft, problem.externalAnswer)
                    ?: return@update state.copy(
                        drafts = state.drafts.toMutableList().also { current ->
                            current[index] = current[index].copy(
                                needsReview = true,
                                reviewReasons = (
                                    current[index].reviewReasons +
                                        "外部答案「${problem.externalAnswer}」无法用于当前题型"
                                    ).distinct(),
                            )
                        },
                    )
            } else {
                draft
            }
            val merged = SplitDraftResolver.afterConflictResolve(candidate, problem)
            state.copy(
                drafts = state.drafts.toMutableList().also { it[index] = merged },
                splitProblems = state.splitProblems - index,
            )
        }
        schedulePersistReviewDraft()
    }

    fun updateImportTargetBank(bankId: Long?) {
        _importState.update { state ->
            if (state.targetBankId == bankId) return@update state
            if (bankId == null) {
                state.copy(
                    targetBankId = null,
                    targetChapterId = null,
                    newBankName = state.newBankName.ifBlank { defaultImportBankName(state.fileName) },
                )
            } else {
                state.copy(targetBankId = bankId, targetChapterId = null)
            }
        }
        schedulePersistReviewDraft()
    }

    fun updateImportTargetChapter(chapterId: Long?) {
        _importState.update { it.copy(targetChapterId = chapterId) }
        schedulePersistReviewDraft()
    }

    fun updateImportNewBankName(name: String) {
        _importState.update { it.copy(newBankName = name) }
        schedulePersistReviewDraft()
    }

    fun selectSplitQuestionFile(uri: Uri?) = selectSplitSlot(isQuestion = true, uri = uri)

    fun selectSplitAnswerFile(uri: Uri?) = selectSplitSlot(isQuestion = false, uri = uri)

    private fun selectSplitSlot(isQuestion: Boolean, uri: Uri?) {
        if (uri == null) return
        val token = splitMatchGeneration.incrementAndGet()
        val provisionalName = uri.lastPathSegment?.substringAfterLast('/') ?: "所选文件"
        _splitImportState.update { state ->
            val slot = SplitSlotUiState(
                uri = uri.toString(),
                fileName = provisionalName,
                error = null,
                selectionToken = token,
            )
            val updated = if (isQuestion) state.copy(question = slot) else state.copy(answer = slot)
            updated.copy(isMatching = false)
        }
        scope.launch(Dispatchers.IO) {
            val displayName = queryDisplayName(uri) ?: return@launch
            _splitImportState.update { state ->
                val current = if (isQuestion) state.question else state.answer
                if (current.selectionToken != token || current.uri != uri.toString()) {
                    return@update state
                }
                val slot = current.copy(fileName = displayName)
                if (isQuestion) state.copy(question = slot) else state.copy(answer = slot)
            }
        }
    }

    fun onSplitScreenLeft() {
        splitMatchGeneration.incrementAndGet()
        _splitImportState.update { it.copy(isMatching = false) }
    }

    suspend fun matchSplitFiles(): Boolean {
        if (_splitImportState.value.isMatching) return false
        val slots = _splitImportState.value
        val questionUri = slots.question.uri?.let(Uri::parse)
        val answerUri = slots.answer.uri?.let(Uri::parse)
        if (questionUri == null || answerUri == null) return false
        val generation = splitMatchGeneration.get()
        _splitImportState.update {
            it.copy(
                isMatching = true,
                matchError = null,
                question = it.question.copy(error = null),
                answer = it.answer.copy(error = null),
            )
        }
        var stagedImages: List<QuestionImage> = emptyList()
        try {
            val resolver = application.contentResolver
            val questionStream = withContext(Dispatchers.IO) {
                try {
                    resolver.openInputStream(questionUri)
                } catch (e: Exception) {
                    Log.w("ImportOcrCoordinator", "Failed to open question stream", e)
                    null
                }
            }
            if (splitMatchGeneration.get() != generation) {
                questionStream?.close()
                return false
            }
            if (questionStream == null) {
                _splitImportState.update {
                    it.copy(question = it.question.copy(error = "无法打开试题文件，请更换文件后重试"))
                }
                return false
            }
            val answerStream = withContext(Dispatchers.IO) {
                try {
                    resolver.openInputStream(answerUri)
                } catch (e: Exception) {
                    Log.w("ImportOcrCoordinator", "Failed to open answer stream", e)
                    null
                }
            }
            if (splitMatchGeneration.get() != generation) {
                questionStream.close()
                answerStream?.close()
                return false
            }
            if (answerStream == null) {
                questionStream.close()
                _splitImportState.update {
                    it.copy(answer = it.answer.copy(error = "无法打开答案文件，请更换文件后重试"))
                }
                return false
            }
            val outcome = withContext(Dispatchers.IO) {
                questionStream.use { questionInput ->
                    answerStream.use { answerInput ->
                        container.splitFileImporter.import(
                            questionInput = questionInput,
                            questionFileName = slots.question.fileName,
                            answerInput = answerInput,
                            answerFileName = slots.answer.fileName,
                        ).also { result ->
                            stagedImages = (result as? SplitImportOutcome.Success)?.drafts.orEmpty().flatMap { it.images }
                        }
                    }
                }
            }
            if (splitMatchGeneration.get() != generation) return false
            when (outcome) {
                is SplitImportOutcome.SlotErrors -> {
                    _splitImportState.update {
                        it.copy(
                            question = it.question.copy(error = outcome.question.error),
                            answer = it.answer.copy(error = outcome.answer.error),
                        )
                    }
                    return false
                }
                is SplitImportOutcome.Success -> {
                    if (splitMatchGeneration.get() != generation) return false
                    val job = ImportJob(
                        fileName = "${slots.question.fileName} ＋ ${slots.answer.fileName}",
                        mimeType = null,
                        kind = outcome.questionKind.storageValue,
                        method = ImportMethod.LOCAL_ONLY,
                        status = ImportStatus.REVIEW,
                        recognizedCount = outcome.drafts.size,
                        confirmedCount = 0,
                        pendingCount = outcome.drafts.count { it.needsReview },
                        failedCount = 0,
                        createdAt = System.currentTimeMillis(),
                        warnings = outcome.warnings,
                    )
                    val drafts = outcome.drafts.mapIndexed { index, draft ->
                        SplitDraftResolver.applyMatchProblems(draft, outcome.problems[index])
                    }
                    val review = ImportUiState(
                        fileName = slots.question.fileName,
                        method = ImportMethod.LOCAL_ONLY,
                        kind = outcome.questionKind,
                        drafts = drafts,
                        warnings = outcome.warnings,
                        failedCount = 0,
                        targetBankId = null,
                        newBankName = defaultImportBankName(slots.question.fileName),
                        isSplitFile = true,
                        answerFileName = slots.answer.fileName,
                        splitProblems = outcome.problems,
                    )
                    if (splitMatchGeneration.get() != generation) return false
                    val jobId = repository.insertImportReview(job, review.toReviewSnapshot())
                    if (splitMatchGeneration.get() != generation) {
                        runCatching {
                            draftPersistMutex.withLock { repository.deletePendingImportReview(jobId) }
                        }
                        return false
                    }
                    clearImport()
                    resetDraftLocalIds(review.drafts.size)
                    _importState.value = review.copy(jobId = jobId)
                    return true
                }
            }
        } finally {
            if (stagedImages.isNotEmpty()) releaseQuestionImages(stagedImages)
            if (splitMatchGeneration.get() == generation) {
                _splitImportState.update { it.copy(isMatching = false) }
            }
        }
    }

    suspend fun confirmImport(): ConfirmImportResult {
        val state = _importState.value
        if (state.isConfirming || state.confirmedBankId != null) {
            return ConfirmImportResult.Failure("该导入正在入库或已入库")
        }
        val blocking = state.blockingDraftCount
        if (blocking > 0) {
            val message = "还有 $blocking 题待处理（待核对或缺少答案），全部解决后才能入库"
            _importState.update { it.copy(error = message) }
            return ConfirmImportResult.Failure(message)
        }
        _importState.update { it.copy(isConfirming = true, error = null) }
        val result = try {
            container.confirmImportUseCase.execute(
                drafts = state.drafts,
                target = ConfirmTarget(
                    bankId = state.targetBankId,
                    newBankName = state.newBankName,
                    chapterId = state.targetChapterId,
                ),
                sourceFileName = state.fileName,
                importJobId = state.jobId,
                onlyValidAnswers = state.isSplitFile || state.requiresValidAnswers,
            )
        } catch (cancelled: CancellationException) {
            _importState.update { it.copy(isConfirming = false) }
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "confirmImport failed", error)
            ConfirmImportResult.Failure("入库失败：${error.message ?: "请重试"}")
        }
        when (result) {
            is ConfirmImportResult.Success -> {
                deleteOcrPreviewFiles()
                _importState.update {
                    it.copy(
                        isConfirming = false,
                        confirmedBankId = result.value.bankId,
                    )
                }
                onMessage("已入库 ${result.value.questionIds.size} 道题")
            }
            is ConfirmImportResult.Failure -> {
                _importState.update {
                    it.copy(isConfirming = false, error = result.message)
                }
                onMessage(result.message)
            }
        }
        return result
    }

    fun clearImport() {
        val state = _importState.value
        if (state.jobId == null) {
            val images = state.drafts.flatMap { it.images }
            if (images.isNotEmpty()) releaseQuestionImages(images)
            deleteOcrPreviewFiles()
        }
        resetDraftLocalIds(0)
        _importState.value = ImportUiState()
    }

    fun ocrKeyState(): OcrKeySource {
        ocrKeySourceOverride?.let { return it }
        val snapshot = container.settingsStore.snapshot()
        return OcrKeyResolver.resolve(
            provider = snapshot.provider,
            baseUrl = snapshot.baseUrl,
            aiKeyPresent = snapshot.hasApiKey,
            dedicatedKeyPresent = container.settingsStore.ocrApiKeyForRequest().isNotBlank(),
        )
    }

    fun saveOcrApiKey(key: String) {
        container.settingsStore.saveOcrApiKey(key)
        onSettingsChanged(container.settingsStore.snapshot())
        onMessage("DeepSeek OCR Key 已保存")
    }

    fun clearOcrApiKey() {
        container.settingsStore.clearOcrApiKey()
        onSettingsChanged(container.settingsStore.snapshot())
        onMessage("DeepSeek OCR Key 已清除")
    }

    suspend fun prepareImageOcr(
        uri: Uri,
        kind: DocumentKind,
        method: ImportMethod = ImportMethod.LOCAL_ONLY,
    ): Boolean = prepareImageOcrBatch(listOf(uri), kind, method)

    suspend fun prepareImageOcrBatch(
        uris: List<Uri>,
        kind: DocumentKind,
        method: ImportMethod = ImportMethod.LOCAL_ONLY,
    ): Boolean {
        if (_imageOcrState.value.isRunning || uris.isEmpty()) return false
        cancelOcrRequest()
        val generation = ocrGeneration.get()
        val limited = uris.take(MAX_BATCH_IMAGES)
        if (uris.size > MAX_BATCH_IMAGES) {
            onMessage("单次最多导入 $MAX_BATCH_IMAGES 张图片，已选取前 $MAX_BATCH_IMAGES 张")
        }
        val loaded = loadImagePages(limited, kind, generation)
        if (ocrGeneration.get() != generation) {
            loaded.forEach { cleanupLoadedPage(it) }
            return false
        }
        if (loaded.isEmpty()) {
            onMessage("无法读取所选图片，请更换图片后重试")
            return false
        }
        if (loaded.size < limited.size) {
            onMessage("已跳过 ${limited.size - loaded.size} 张无法读取的图片")
        }
        clearImageOcrResources()
        loaded.forEach { page ->
            page.preview?.let { imagePreviewBitmaps.put(page.item.id, it) }
        }
        _imageOcrPreview.value = loaded.first().preview
        _imageOcrState.value = ImageOcrUiState(
            pages = loaded.map { it.item },
            selectedIndex = 0,
            importMethod = method,
            recognitionMode = OcrRecognitionMode.TEXT,
        )
        if (loaded.first().preview == null) {
            loadPreviewAsync(loaded.first().item, generation)
        }
        return true
    }

    suspend fun appendImageOcrPages(
        uris: List<Uri>,
        kind: DocumentKind,
    ): Boolean {
        val current = _imageOcrState.value
        if (current.isRunning || uris.isEmpty()) return false
        val remaining = MAX_BATCH_IMAGES - current.pages.size
        if (remaining <= 0) {
            onMessage("单次最多添加 $MAX_BATCH_IMAGES 张图片")
            return false
        }
        val limited = uris.take(remaining)
        if (uris.size > remaining) {
            onMessage("最多支持 $MAX_BATCH_IMAGES 张，已追加前 $remaining 张")
        }
        val generation = ocrGeneration.get()
        val loaded = loadImagePages(limited, kind, generation)
        if (ocrGeneration.get() != generation) {
            loaded.forEach { cleanupLoadedPage(it) }
            return false
        }
        if (loaded.isEmpty()) {
            onMessage("无法读取所选图片，请更换图片后重试")
            return false
        }
        loaded.forEach { page ->
            page.preview?.let { imagePreviewBitmaps.put(page.item.id, it) }
        }
        val newIndex = current.pages.size
        val updatedPages = current.pages + loaded.map { it.item }
        _imageOcrPreview.value = loaded.first().preview
        _imageOcrState.update {
            it.copy(
                pages = updatedPages,
                selectedIndex = newIndex,
                error = null,
                canRetryAiOnly = false,
                pendingBillingConfirm = false,
            )
        }
        if (loaded.first().preview == null) {
            loadPreviewAsync(loaded.first().item, generation)
        }
        return true
    }

    suspend fun replaceCurrentImageOcr(
        uri: Uri,
        kind: DocumentKind,
    ): Boolean {
        val current = _imageOcrState.value
        if (current.isRunning) return false
        if (current.pages.isEmpty()) {
            return prepareImageOcrBatch(listOf(uri), kind, current.importMethod)
        }
        val generation = ocrGeneration.get()
        val loaded = loadImagePages(listOf(uri), kind, generation).firstOrNull()
        if (ocrGeneration.get() != generation) {
            loaded?.let(::cleanupLoadedPage)
            return false
        }
        if (loaded == null) {
            onMessage("无法读取所选图片，请更换图片后重试")
            return false
        }
        val index = current.selectedIndex.coerceIn(current.pages.indices)
        val old = current.pages[index]
        cleanupImagePage(old)
        loaded.preview?.let { imagePreviewBitmaps.put(loaded.item.id, it) }
        val updatedPages = current.pages.toMutableList().also { it[index] = loaded.item }
        _imageOcrPreview.value = loaded.preview
        _imageOcrState.update {
            it.copy(
                pages = updatedPages,
                selectedIndex = index,
                error = null,
                canRetryAiOnly = false,
                pendingBillingConfirm = false,
            )
        }
        if (loaded.preview == null) {
            loadPreviewAsync(loaded.item, generation)
        }
        return true
    }

    fun selectImageOcrPage(index: Int) {
        val current = _imageOcrState.value
        if (index !in current.pages.indices || index == current.selectedIndex) return
        val target = current.pages[index]
        _imageOcrState.update { it.copy(selectedIndex = index) }
        val cachedBitmap = imagePreviewBitmaps.get(target.id)
        if (cachedBitmap != null && !cachedBitmap.isRecycled) {
            _imageOcrPreview.value = cachedBitmap
        } else {
            loadPreviewAsync(target, ocrGeneration.get())
        }
    }

    private fun loadPreviewAsync(target: ImageOcrPageItem, generation: Long) {
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                try {
                    ImageOcrBitmaps.decodeExifCorrectedPreview(target.sourcePath)
                } catch (e: Exception) {
                    Log.w("ImportOcrCoordinator", "Failed to decode OCR preview for ${target.id}", e)
                    null
                }
            }
            val stillValid = ocrGeneration.get() == generation &&
                _imageOcrState.value.pages.any { it.id == target.id }
            if (decoded != null) {
                if (!stillValid) {
                    decoded.recycle()
                } else {
                    imagePreviewBitmaps.put(target.id, decoded)
                    if (_imageOcrState.value.currentPage?.id == target.id) {
                        _imageOcrPreview.value = decoded
                    }
                }
            } else if (stillValid && _imageOcrState.value.currentPage?.id == target.id) {
                _imageOcrPreview.value = null
            }
        }
    }

    fun removeImageOcrPage(index: Int): Boolean {
        val current = _imageOcrState.value
        if (current.isRunning || index !in current.pages.indices) return false
        val removed = current.pages[index]
        val remaining = current.pages.toMutableList().also { it.removeAt(index) }
        cleanupImagePage(removed)
        if (remaining.isEmpty()) {
            _imageOcrPreview.value = null
            _imageOcrState.value = ImageOcrUiState()
            return true
        }
        val nextIndex = index.coerceAtMost(remaining.lastIndex)
        val nextPage = remaining[nextIndex]
        val cachedNext = imagePreviewBitmaps.get(nextPage.id)?.takeIf { !it.isRecycled }
        _imageOcrPreview.value = cachedNext
        val allCached = remaining.all { page ->
            val cached = imageOcrCache[page.id]
            cached != null && cached.purpose == current.recognitionMode.purpose
        }
        _imageOcrState.update {
            it.copy(
                pages = remaining,
                selectedIndex = nextIndex,
                error = null,
                canRetryAiOnly = allCached && it.canRetryAiOnly,
            )
        }
        if (cachedNext == null) {
            loadPreviewAsync(nextPage, ocrGeneration.get())
        }
        return false
    }

    fun rotateCurrentImageOcr() {
        val current = _imageOcrState.value
        if (current.isRunning) return
        val page = current.currentPage ?: return
        invalidatePageCache(page.id)
        val updatedPage = page.copy(
            rotationDegrees = (page.rotationDegrees + 90) % 360,
            crop = CropFractions(),
            hasCachedOcr = false,
        )
        val updatedPages = current.pages.toMutableList().also { it[current.selectedIndex] = updatedPage }
        _imageOcrState.update { it.copy(pages = updatedPages, canRetryAiOnly = false) }
    }

    fun updateCurrentImageOcrCrop(crop: CropFractions) {
        val current = _imageOcrState.value
        if (current.isRunning) return
        val page = current.currentPage ?: return
        if (page.crop == crop) return
        invalidatePageCache(page.id)
        val updatedPage = page.copy(crop = crop, hasCachedOcr = false)
        val updatedPages = current.pages.toMutableList().also { it[current.selectedIndex] = updatedPage }
        _imageOcrState.update { it.copy(pages = updatedPages, canRetryAiOnly = false) }
    }

    fun resetCurrentImageOcrCrop() {
        updateCurrentImageOcrCrop(CropFractions())
    }

    fun setImageOcrImportMethod(method: ImportMethod) {
        if (_imageOcrState.value.isRunning) return
        _imageOcrState.update { it.copy(importMethod = method, error = null) }
    }

    fun setImageOcrRecognitionMode(mode: OcrRecognitionMode) {
        val current = _imageOcrState.value
        if (current.isRunning || current.recognitionMode == mode) return
        val updatedPages = current.pages.map { page ->
            val cached = imageOcrCache[page.id]
            if (cached != null && cached.purpose != mode.purpose) {
                invalidatePageCache(page.id)
                page.copy(hasCachedOcr = false)
            } else {
                page
            }
        }
        _imageOcrState.update {
            it.copy(
                pages = updatedPages,
                recognitionMode = mode,
                error = null,
                canRetryAiOnly = false,
                pendingBillingConfirm = false,
            )
        }
    }

    fun setPdfOcrImportMethod(method: ImportMethod) {
        if (_pdfOcrState.value.isRunning) return
        _pdfOcrState.update { it.copy(importMethod = method, error = null) }
    }

    fun setPdfOcrRecognitionMode(mode: OcrRecognitionMode) {
        val current = _pdfOcrState.value
        if (current.isRunning || current.recognitionMode == mode) return
        if (cachedPdfOcr != null && cachedPdfOcr?.purpose != mode.purpose) {
            cachedPdfOcr = null
        }
        _pdfOcrState.update {
            it.copy(
                recognitionMode = mode,
                hasCachedOcrText = cachedPdfOcr?.purpose == mode.purpose,
                canRetryAiOnly = false,
                error = null,
                pendingBillingConfirm = false,
            )
        }
    }

    fun backgroundImageOcr() {
        val state = _imageOcrState.value
        if (!state.isRunning) return
        _imageOcrState.update { it.copy(isBackgrounded = true) }
        _importProgress.value = ImportProgressUiState(
            isImporting = true,
            isBackgrounded = true,
            fileName = state.fileName.ifBlank { "图片识别" },
            progressText = state.statusText.ifBlank { "图片识别中…" },
            method = state.importMethod,
            kind = state.kind ?: DocumentKind.IMAGE,
            activeOcrSource = OcrImportSource.IMAGE,
        )
    }

    fun backgroundPdfOcr() {
        val state = _pdfOcrState.value
        if (!state.isRunning) return
        _pdfOcrState.update { it.copy(isBackgrounded = true) }
        _importProgress.value = ImportProgressUiState(
            isImporting = true,
            isBackgrounded = true,
            fileName = state.fileName.ifBlank { "PDF 识别" },
            progressText = state.statusText.ifBlank { "PDF 识别中…" },
            method = state.importMethod,
            kind = DocumentKind.PDF,
            activeOcrSource = OcrImportSource.PDF,
        )
    }

    fun onImageOcrScreenLeft() {
        invalidateOcrRequest()
        clearImageOcrResources()
        _imageOcrState.value = ImageOcrUiState()
        _imageOcrPreview.value = null
        if (_importProgress.value.activeOcrSource == OcrImportSource.IMAGE) {
            _importProgress.value = ImportProgressUiState()
        }
    }

    fun startImageOcr(billingConfirmed: Boolean = false) {
        if (_imageOcrState.value.isRunning) return
        scope.launch {
            submitImageOcrBatch(billingConfirmed = billingConfirmed, navigateOnSuccess = true)
        }
    }

    fun startPdfOcr(mode: PdfOcrMergeMode, billingConfirmed: Boolean = false) {
        if (_pdfOcrState.value.isRunning) return
        scope.launch {
            submitPdfOcr(mode = mode, billingConfirmed = billingConfirmed, navigateOnSuccess = true)
        }
    }

    suspend fun submitImageOcr(
        rotationDegrees: Int,
        previewCropRect: CropRect,
        previewWidth: Float,
        previewHeight: Float,
        billingConfirmed: Boolean = false,
    ): Boolean {
        val state = _imageOcrState.value
        val currentPage = state.currentPage ?: return false
        val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
        val normalizedCrop = if (previewWidth > 0f && previewHeight > 0f) {
            CropFractions(
                left = (previewCropRect.left / previewWidth).coerceIn(0f, 1f),
                top = (previewCropRect.top / previewHeight).coerceIn(0f, 1f),
                right = (previewCropRect.right / previewWidth).coerceIn(0f, 1f),
                bottom = (previewCropRect.bottom / previewHeight).coerceIn(0f, 1f),
            )
        } else {
            CropFractions()
        }
        if (currentPage.rotationDegrees != normalizedRotation || currentPage.crop != normalizedCrop) {
            invalidatePageCache(currentPage.id)
            val updated = currentPage.copy(
                rotationDegrees = normalizedRotation,
                crop = normalizedCrop,
                hasCachedOcr = false,
            )
            val updatedPages = state.pages.toMutableList().also { it[state.selectedIndex] = updated }
            _imageOcrState.update { it.copy(pages = updatedPages, canRetryAiOnly = false) }
        }
        return submitImageOcrBatch(billingConfirmed = billingConfirmed, navigateOnSuccess = false)
    }

    suspend fun submitImageOcrBatch(
        billingConfirmed: Boolean = false,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        val state = _imageOcrState.value
        if (state.isRunning || state.pages.isEmpty()) return false
        val purpose = state.recognitionMode.purpose
        val allPagesCached = state.pages.all { page ->
            val cached = imageOcrCache[page.id]
            cached != null && cached.purpose == purpose && File(cached.uploadCopyPath).exists()
        }
        if (!allPagesCached && state.pendingBillingConfirm && !billingConfirmed) return false
        val client = if (allPagesCached) null else {
            ocrClientFactory() ?: run {
                _imageOcrState.update { it.copy(error = OCR_KEY_MISSING_MESSAGE) }
                return false
            }
        }
        val generation = ocrGeneration.get()
        val pagesSnapshot = state.pages
        val fileName = state.fileName.ifBlank { "图片" }
        val kind = state.kind ?: DocumentKind.IMAGE
        val importMethod = state.importMethod
        val modeLabel = state.recognitionMode.label
        val initialStatus = if (allPagesCached) {
            "复用已识别的 OCR 文字，正在整理题目…"
        } else {
            "正在准备上传副本…"
        }
        _imageOcrState.update {
            it.copy(
                phase = OcrPhase.PREPARING,
                statusText = initialStatus,
                error = null,
                pendingBillingConfirm = false,
                isBackgrounded = false,
            )
        }
        fun updateStatus(phase: OcrPhase? = null, status: String) {
            if (ocrGeneration.get() != generation) return
            _imageOcrState.update { current ->
                current.copy(phase = phase ?: current.phase, statusText = status)
            }
            if (_imageOcrState.value.isBackgrounded) {
                _importProgress.update { progress ->
                    if (progress.activeOcrSource == OcrImportSource.IMAGE) {
                        progress.copy(progressText = status)
                    } else {
                        progress
                    }
                }
            }
        }
        val deferred = scope.async {
            val cacheMutex = Mutex()
            val inFlightUploadFiles = mutableSetOf<File>()
            var ocrStageCompleted = allPagesCached
            try {
                val pageTexts = arrayOfNulls<String>(pagesSnapshot.size)
                val uploadPaths = arrayOfNulls<String>(pagesSnapshot.size)
                val uncachedItems = mutableListOf<Pair<Int, ImageOcrPageItem>>()
                pagesSnapshot.forEachIndexed { index, page ->
                    val existing = imageOcrCache[page.id]?.takeIf {
                        it.purpose == purpose && File(it.uploadCopyPath).exists()
                    }
                    if (existing != null) {
                        pageTexts[index] = existing.text
                        uploadPaths[index] = existing.uploadCopyPath
                    } else {
                        uncachedItems += index to page
                    }
                }
                if (uncachedItems.isNotEmpty()) {
                    val semaphore = Semaphore(IMAGE_OCR_CONCURRENCY)
                    val completedCount = AtomicInteger(pagesSnapshot.size - uncachedItems.size)
                    val ocrClient = requireNotNull(client)
                    updateStatus(
                        OcrPhase.RUNNING,
                        if (pagesSnapshot.size > 1) {
                            "正在并发上传至 DeepSeek 识别（已完成 ${completedCount.get()}/${pagesSnapshot.size} 张）…"
                        } else {
                            "正在上传至 DeepSeek 识别…"
                        },
                    )
                    coroutineScope {
                        uncachedItems.map { (index, page) ->
                            async {
                                semaphore.withPermit {
                                    if (ocrGeneration.get() != generation) return@withPermit
                                    val pagePrefix = if (pagesSnapshot.size > 1) "（第 ${index + 1}/${pagesSnapshot.size} 张）" else ""
                                    if (pagesSnapshot.size == 1) {
                                        updateStatus(OcrPhase.PREPARING, "正在准备图片$pagePrefix…")
                                    }
                                    val uploadFile = withContext(Dispatchers.IO) {
                                        ImageOcrBitmaps.prepareUploadCopy(
                                            sourcePath = page.sourcePath,
                                            rotationDegrees = page.rotationDegrees,
                                            previewCropRect = CropRect(page.crop.left, page.crop.top, page.crop.right, page.crop.bottom),
                                            previewWidth = 1f,
                                            previewHeight = 1f,
                                            outputDir = ocrTempDir(),
                                        )
                                    }
                                    cacheMutex.withLock { inFlightUploadFiles += uploadFile }
                                    try {
                                        if (ocrGeneration.get() != generation) {
                                            return@withPermit
                                        }
                                        if (pagesSnapshot.size == 1) {
                                            updateStatus(OcrPhase.RUNNING, "正在上传至 DeepSeek 识别$pagePrefix…")
                                        }
                                        val success = ocrClient.recognizeFile(
                                            file = uploadFile,
                                            fileName = OcrUploadNaming.imageUploadFileName(page.fileName),
                                            knownPageCount = 1,
                                            purpose = purpose,
                                        )
                                        if (ocrGeneration.get() != generation) {
                                            return@withPermit
                                        }
                                        if (success.pages.size != 1) {
                                            throw OcrException(
                                                OcrFailureKind.PAGE_MISMATCH,
                                                "OCR 返回页数与图片不符（期望 1 页，实际 ${success.pages.size} 页），本次结果不可用",
                                            )
                                        }
                                        val recognizedText = success.pages.single().text.trim()
                                        cacheMutex.withLock {
                                            inFlightUploadFiles -= uploadFile
                                            imageOcrCache[page.id] = CachedImageOcr(
                                                text = recognizedText,
                                                purpose = purpose,
                                                uploadCopyPath = uploadFile.absolutePath,
                                            )
                                        }
                                        _imageOcrState.update { current ->
                                            current.copy(
                                                pages = current.pages.map { item ->
                                                    if (item.id == page.id) item.copy(hasCachedOcr = true) else item
                                                },
                                            )
                                        }
                                        pageTexts[index] = recognizedText
                                        uploadPaths[index] = uploadFile.absolutePath
                                        val done = completedCount.incrementAndGet()
                                        if (pagesSnapshot.size > 1) {
                                            updateStatus(OcrPhase.RUNNING, "已完成 $done/${pagesSnapshot.size} 张图片识别…")
                                        }
                                    } finally {
                                        val shouldDelete = cacheMutex.withLock { inFlightUploadFiles.remove(uploadFile) }
                                        if (shouldDelete) uploadFile.delete()
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                    if (ocrGeneration.get() != generation) {
                        return@async false
                    }
                }
                val orderedPageTexts = pageTexts.map { it.orEmpty() }
                val orderedUploadPaths = uploadPaths.mapNotNull { it }
                ocrStageCompleted = true
                val extraWarnings = buildList {
                    val countNote = if (pagesSnapshot.size > 1) "共 ${pagesSnapshot.size} 张图片，" else ""
                    add("题目文字来自 DeepSeek 在线识别（$countNote$modeLabel），已上传至 DeepSeek 官方服务")
                }
                val importState = buildOcrImportState(
                    source = OcrImportSource.IMAGE,
                    kind = kind,
                    fileName = fileName,
                    pageTexts = orderedPageTexts,
                    extraWarnings = extraWarnings,
                    previewPath = orderedUploadPaths.firstOrNull(),
                    previewPaths = orderedUploadPaths,
                    pdfPath = null,
                    sourcePagesAllFirst = pagesSnapshot.size == 1,
                    importMethod = importMethod,
                    onStatus = { status -> updateStatus(status = status) },
                )
                if (importState == null) {
                    val hasAnyText = orderedPageTexts.any { it.isNotBlank() }
                    val errorText = if (hasAnyText) {
                        "OCR 已转写文字，但未识别出题目；可切换「AI 整理」重试（无需重新上传图片）"
                    } else {
                        "OCR 未识别到有效文字，本次结果不入库；请确认图片清晰度后重试"
                    }
                    handleImageOcrFailure(
                        OcrException(OcrFailureKind.BAD_REQUEST, errorText),
                        ocrStageCompleted = hasAnyText,
                    )
                    return@async false
                }
                val wasBackgrounded = _imageOcrState.value.isBackgrounded
                // 识别预览副本已移交给待校对草稿，从 OCR 缓存剥离避免离开 OCR 页时被删
                imageOcrCache.clear()
                if (wasBackgrounded) {
                    clearImageOcrResources()
                    _imageOcrState.value = ImageOcrUiState()
                    _imageOcrPreview.value = null
                    onMessage("「$fileName」识别完成（共 ${importState.recognizedCount} 题），可在「最近导入」中继续校对")
                    if (_importProgress.value.activeOcrSource == OcrImportSource.IMAGE) {
                        _importProgress.value = ImportProgressUiState()
                    }
                } else {
                    clearImport()
                    resetDraftLocalIds(importState.drafts.size)
                    _importState.value = importState
                    _imageOcrState.update {
                        it.copy(
                            phase = null,
                            statusText = "",
                            error = null,
                            canRetryAiOnly = false,
                            isBackgrounded = false,
                        )
                    }
                    if (navigateOnSuccess) {
                        _importNavigation.trySend(ImportNavigationTarget.REVIEW)
                    }
                }
                true
            } catch (cancelled: CancellationException) {
                inFlightUploadFiles.toList().forEach { it.delete() }
                inFlightUploadFiles.clear()
                throw cancelled
            } catch (error: Exception) {
                inFlightUploadFiles.toList().forEach { it.delete() }
                inFlightUploadFiles.clear()
                if (ocrGeneration.get() != generation) {
                    return@async false
                }
                Log.w(TAG, "Image OCR failed", error)
                handleImageOcrFailure(error, ocrStageCompleted = ocrStageCompleted)
                false
            }
        }
        ocrJob = deferred
        return try {
            deferred.await()
        } catch (cancelled: CancellationException) {
            if (ocrGeneration.get() == generation) throw cancelled
            false
        } finally {
            if (ocrJob === deferred) ocrJob = null
        }
    }

    private data class LoadedImagePage(
        val item: ImageOcrPageItem,
        val preview: Bitmap?,
    )

    private suspend fun loadImagePages(
        uris: List<Uri>,
        kind: DocumentKind,
        generation: Long,
    ): List<LoadedImagePage> = withContext(Dispatchers.IO) {
        val result = mutableListOf<LoadedImagePage>()
        for (uri in uris) {
            if (ocrGeneration.get() != generation) break
            var temp: File? = null
            try {
                val copied = copyUriToOcrTemp(uri)
                temp = copied
                // 仅对首批可见的第一张图立即解码预览位图，其余张仅做轻量尺寸校验并按需懒解码，避免 20 张同时常驻内存 OOM。
                val preview = if (result.isEmpty()) {
                    ImageOcrBitmaps.decodeExifCorrectedPreview(copied.absolutePath)
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(copied.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        error("图片无法解码，请重拍或更换图片")
                    }
                    null
                }
                if (ocrGeneration.get() != generation) {
                    preview?.recycle()
                    copied.delete()
                    break
                }
                val item = ImageOcrPageItem(
                    id = imagePageIdSeq.incrementAndGet(),
                    sourcePath = copied.absolutePath,
                    fileName = queryDisplayName(uri) ?: copied.name,
                    kind = kind,
                )
                result += LoadedImagePage(item, preview)
                temp = null
            } catch (cancelled: CancellationException) {
                temp?.delete()
                throw cancelled
            } catch (e: Exception) {
                Log.w("ImportOcrCoordinator", "Failed to load OCR image from URI", e)
                temp?.delete()
            }
        }
        result
    }

    private fun cleanupLoadedPage(page: LoadedImagePage) {
        page.preview?.takeIf { !it.isRecycled && it !== _imageOcrPreview.value }?.recycle()
        File(page.item.sourcePath).delete()
    }

    private fun invalidatePageCache(pageId: Long) {
        imageOcrCache.remove(pageId)?.let { cached ->
            File(cached.uploadCopyPath).delete()
        }
    }

    private fun cleanupImagePage(page: ImageOcrPageItem) {
        invalidatePageCache(page.id)
        imagePreviewBitmaps.remove(page.id)?.let { bmp ->
            if (bmp !== _imageOcrPreview.value && !bmp.isRecycled) bmp.recycle()
        }
        File(page.sourcePath).delete()
    }

    private fun clearImageOcrResources() {
        _imageOcrPreview.value = null
        _imageOcrState.value.pages.forEach { page ->
            File(page.sourcePath).delete()
        }
        imageOcrCache.values.forEach { cached ->
            File(cached.uploadCopyPath).delete()
        }
        imageOcrCache.clear()
        val cachedBitmaps = imagePreviewBitmaps.snapshot().values
        imagePreviewBitmaps.evictAll()
        cachedBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    fun clearMaterialFile() {
        materialPdf?.delete()
        materialPdf = null
        materialInspection = null
    }

    suspend fun readMaterial(uri: Uri): MaterialFileResult = withContext(Dispatchers.IO) {
        clearMaterialFile()
        try {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment.orEmpty()
            val kind = DocumentKind.fromFileName(name)
            if (kind !in setOf(DocumentKind.PDF, DocumentKind.DOCX, DocumentKind.TXT, DocumentKind.XLSX, DocumentKind.CSV) ||
                name.endsWith(".doc", true) || name.endsWith(".xls", true)
            ) {
                return@withContext MaterialFileResult.Failed("请选择 PDF、DOCX、TXT、XLSX 或 CSV 文件")
            }
            if (kind == DocumentKind.PDF) {
                var tempPdf: File? = null
                try {
                    val file = copyUriToPdfTemp(uri)
                    tempPdf = file
                    val inspection = PdfPageInspector().inspectFile(file)
                    when (val plan = PdfOcrPlanner.plan(inspection)) {
                        is PdfOcrPlan.AllTextUsable -> {
                            file.delete()
                            tempPdf = null
                        }
                        is PdfOcrPlan.NeedsOcr, is PdfOcrPlan.LoadFailed -> {
                            materialPdf = file
                            materialPdfName = name
                            materialInspection = inspection.takeIf { plan is PdfOcrPlan.NeedsOcr }
                            tempPdf = null
                            return@withContext MaterialFileResult.NeedsOcr(inspection.scanPages.size, inspection.pageCount)
                        }
                        is PdfOcrPlan.Encrypted -> {
                            return@withContext MaterialFileResult.Failed(plan.message)
                        }
                        is PdfOcrPlan.Empty -> {
                            return@withContext MaterialFileResult.Failed(plan.message)
                        }
                        is PdfOcrPlan.TooManyPages -> {
                            return@withContext MaterialFileResult.Failed("PDF 超过在线识别页数上限，请拆分文件")
                        }
                    }
                } finally {
                    tempPdf?.delete()
                }
            }
            val input = application.contentResolver.openInputStream(uri)
                ?: return@withContext MaterialFileResult.Failed("无法读取文件")
            val result = input.use { container.extractorRegistry.extract(it, name, kind) }
            if (result.text.isBlank()) MaterialFileResult.Failed("文件未读取到文字") else MaterialFileResult.Text(result.text, name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ImportOcrCoordinator", "Failed to read material file", e)
            MaterialFileResult.Failed("无法读取文件，请检查文件格式")
        }
    }

    suspend fun recognizeMaterialPdf(): MaterialFileResult {
        val file = materialPdf ?: return MaterialFileResult.Failed("请重新选择文件")
        val client = ocrClientFactory() ?: return MaterialFileResult.Failed("尚未配置 DeepSeek OCR Key", true)
        var subsetFile: File? = null
        return try {
            val inspection = materialInspection
            val scanPages = inspection?.scanPages.orEmpty()
            val canSubset = inspection != null && scanPages.isNotEmpty() && inspection.usablePageCount > 0
            val text = if (canSubset) {
                val extracted = withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("ocr_mat_scans_", ".pdf", ocrTempDir())
                    subsetFile = temp
                    runCatching {
                        PdfOcrMerger.extractPagesPdf(file, scanPages, temp)
                        temp.takeIf { it.length() in 1L..OcrLimits.MAX_FILE_BYTES }
                    }.getOrNull()
                }
                if (extracted != null) {
                    val result = client.recognizeFile(
                        file = extracted,
                        fileName = OcrUploadNaming.pdfUploadFileName(materialPdfName),
                        knownPageCount = scanPages.size,
                        allowPartialTruncation = true,
                    )
                    PdfOcrMerger.mergeSubset(inspection!!, scanPages, result.pages).joinedText
                } else {
                    subsetFile?.delete()
                    subsetFile = null
                    val result = client.recognizeFile(
                        file = file,
                        fileName = OcrUploadNaming.pdfUploadFileName(materialPdfName),
                        knownPageCount = inspection!!.pageCount,
                        allowPartialTruncation = true,
                    )
                    PdfOcrMerger.merge(inspection, result.pages, PdfOcrMergeMode.SCANS_ONLY).joinedText
                }
            } else {
                val result = client.recognizeFile(
                    file = file,
                    fileName = OcrUploadNaming.pdfUploadFileName(materialPdfName),
                    knownPageCount = inspection?.pageCount,
                    allowPartialTruncation = true,
                )
                if (inspection == null) {
                    result.pages.joinToString("\n") { it.text }
                } else {
                    PdfOcrMerger.merge(inspection, result.pages, PdfOcrMergeMode.SCANS_ONLY).joinedText
                }
            }
            if (text.isBlank()) {
                MaterialFileResult.Failed("文件未识别到文字")
            } else {
                val name = materialPdfName
                clearMaterialFile()
                MaterialFileResult.Text(text, name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OcrException) {
            MaterialFileResult.Failed(e.message ?: "OCR 识别失败，请重试")
        } catch (e: Exception) {
            Log.w("ImportOcrCoordinator", "Failed to recognize material PDF", e)
            MaterialFileResult.Failed("OCR 识别失败，请检查网络后重试")
        } finally {
            subsetFile?.delete()
        }
    }

    suspend fun importPdfFromUri(
        uri: Uri,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): PdfImportDecision {
        invalidateOcrRequest()
        val fileName = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "PDF 文件"
        _importProgress.value = ImportProgressUiState(
            isImporting = true,
            isBackgrounded = false,
            progressText = "正在检查 PDF 页面与文字层…",
            fileName = fileName,
            method = method,
            kind = DocumentKind.PDF,
        )
        fun failPdf(message: String): PdfImportDecision.Failed {
            _importProgress.value = ImportProgressUiState(error = message)
            onMessage(message)
            return PdfImportDecision.Failed(message)
        }
        var temp: File? = null
        return try {
            val inspection = withContext(Dispatchers.IO) {
                val copied = copyUriToPdfTemp(uri)
                temp = copied
                PdfPageInspector().inspectFile(copied)
            }
            when (val plan = PdfOcrPlanner.plan(inspection)) {
                is PdfOcrPlan.AllTextUsable -> {
                    if (importFromUri(uri, DocumentKind.PDF, method, navigateOnSuccess)) {
                        PdfImportDecision.ProceedLocal
                    } else {
                        PdfImportDecision.Failed(_importProgress.value.error ?: "PDF 解析失败，未能识别出题目")
                    }
                }
                is PdfOcrPlan.NeedsOcr, is PdfOcrPlan.LoadFailed -> {
                    val wasBackgrounded = _importProgress.value.isBackgrounded
                    _pdfOcrState.value.sourcePath?.let { File(it).delete() }
                    cachedPdfOcr = null
                    pdfInspection = if (plan is PdfOcrPlan.NeedsOcr) inspection else null
                    _pdfOcrState.value = PdfOcrUiState(
                        sourcePath = requireNotNull(temp).absolutePath,
                        fileName = fileName,
                        pageCount = inspection.pageCount,
                        usablePageCount = inspection.usablePageCount,
                        scanPages = (plan as? PdfOcrPlan.NeedsOcr)?.scanPages.orEmpty(),
                        loadErrorMessage = (plan as? PdfOcrPlan.LoadFailed)?.message,
                        importMethod = method,
                        recognitionMode = OcrRecognitionMode.TEXT,
                    )
                    temp = null
                    if (navigateOnSuccess && wasBackgrounded) {
                        _importProgress.value = ImportProgressUiState(fileName = fileName, awaitingPdfDecision = true)
                        onMessage("PDF 待确认，返回首页可继续处理")
                    } else {
                        _importProgress.value = ImportProgressUiState()
                        if (navigateOnSuccess) _importNavigation.trySend(ImportNavigationTarget.PDF_OCR)
                    }
                    PdfImportDecision.NeedsDecision
                }
                is PdfOcrPlan.TooManyPages -> {
                    if (importFromUri(uri, DocumentKind.PDF, method, navigateOnSuccess)) {
                        PdfImportDecision.ProceedLocal
                    } else {
                        failPdf(
                            "PDF 超过 ${OcrLimits.MAX_PAGES} 页在线识别上限" +
                                "（当前 ${plan.pageCount} 页），且未能提取到可用题目；请拆分后重试",
                        )
                    }
                }
                is PdfOcrPlan.Encrypted -> failPdf(plan.message)
                is PdfOcrPlan.Empty -> failPdf(plan.message)
            }
        } catch (cancelled: CancellationException) {
            _importProgress.value = ImportProgressUiState()
            throw cancelled
        } catch (_: OcrFileTooLargeException) {
            failPdf("PDF 超过 ${OcrLimits.MAX_FILE_BYTES / (1024 * 1024)} MB 上限，请压缩或拆分后再试")
        } catch (error: Exception) {
            failPdf("无法读取所选 PDF：${error.message ?: "文件不可读"}")
        } finally {
            temp?.delete()
        }
    }

    fun onPdfOcrScreenLeft() {
        val source = _pdfOcrState.value.sourcePath
        invalidateOcrRequest()
        cachedPdfOcr = null
        _pdfOcrState.value = PdfOcrUiState()
        pdfInspection = null
        source?.let { path -> File(path).delete() }
        if (_importProgress.value.activeOcrSource == OcrImportSource.PDF) {
            _importProgress.value = ImportProgressUiState()
        }
    }

    suspend fun submitPdfOcr(
        mode: PdfOcrMergeMode,
        billingConfirmed: Boolean = false,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        val state = _pdfOcrState.value
        if (state.isRunning || state.sourcePath == null) return false
        val purpose = state.recognitionMode.purpose
        val inspection = pdfInspection
        val effectiveMode = if (inspection == null) PdfOcrMergeMode.FULL_OCR else mode
        // 仅扫描页缓存不能用于 FULL_OCR；整份缓存可同时复用于 SCANS_ONLY 和 FULL_OCR
        val cached = cachedPdfOcr?.takeIf {
            it.purpose == purpose && (effectiveMode == PdfOcrMergeMode.SCANS_ONLY || it.scanPageIndices == null)
        }
        if (cached == null && state.pendingBillingConfirm && !billingConfirmed) return false
        val client = if (cached != null) null else {
            ocrClientFactory() ?: run {
                _pdfOcrState.update { it.copy(error = OCR_KEY_MISSING_MESSAGE) }
                return false
            }
        }
        val generation = ocrGeneration.get()
        val sourcePath = state.sourcePath
        val fileName = state.fileName.ifBlank { "scan.pdf" }
        val importMethod = state.importMethod
        val modeLabel = state.recognitionMode.label
        val willTrySubset = effectiveMode == PdfOcrMergeMode.SCANS_ONLY &&
            inspection != null && inspection.scanPages.isNotEmpty() && inspection.usablePageCount > 0
        _pdfOcrState.update {
            it.copy(
                phase = OcrPhase.PREPARING,
                statusText = when {
                    cached != null -> "复用已识别的 OCR 文字，正在整理题目…"
                    willTrySubset -> "正在拆分 ${inspection!!.scanPages.size} 个扫描页…"
                    else -> "正在准备上传整份 PDF…"
                },
                error = null,
                pendingBillingConfirm = false,
                isBackgrounded = false,
            )
        }
        fun updateStatus(phase: OcrPhase? = null, status: String) {
            if (ocrGeneration.get() != generation) return
            _pdfOcrState.update { current ->
                current.copy(phase = phase ?: current.phase, statusText = status)
            }
            if (_pdfOcrState.value.isBackgrounded) {
                _importProgress.update { progress ->
                    if (progress.activeOcrSource == OcrImportSource.PDF) {
                        progress.copy(progressText = status)
                    } else {
                        progress
                    }
                }
            }
        }
        val file = File(sourcePath)
        val deferred = scope.async {
            var ocrStageCompleted = cached != null
            var subsetTempFile: File? = null
            try {
                var usedScanPageIndices: List<Int>? = cached?.scanPageIndices
                val uploadNotes = mutableListOf<String>()
                val ocrPages = if (cached != null) {
                    cached.pages
                } else {
                    val scanPages = inspection?.scanPages.orEmpty()
                    val canSubset = effectiveMode == PdfOcrMergeMode.SCANS_ONLY &&
                        inspection != null && scanPages.isNotEmpty() && inspection.usablePageCount > 0
                    val extractedSubset = if (canSubset) {
                        withContext(Dispatchers.IO) {
                            val temp = File.createTempFile("ocr_pdf_scans_", ".pdf", ocrTempDir())
                            subsetTempFile = temp
                            try {
                                PdfOcrMerger.extractPagesPdf(file, scanPages, temp)
                                temp.takeIf { it.length() in 1L..OcrLimits.MAX_FILE_BYTES }
                            } catch (e: Exception) {
                                Log.w(TAG, "Failed to extract scan pages subset PDF, falling back to full upload", e)
                                temp.delete()
                                subsetTempFile = null
                                null
                            }
                        }
                    } else {
                        null
                    }
                    if (extractedSubset != null && inspection != null) {
                        updateStatus(
                            OcrPhase.RUNNING,
                            "仅上传 ${scanPages.size} 个扫描页（共 ${inspection.pageCount} 页）至 DeepSeek 识别中…",
                        )
                        val success = requireNotNull(client).recognizeFile(
                            file = extractedSubset,
                            fileName = OcrUploadNaming.pdfUploadFileName(fileName),
                            knownPageCount = scanPages.size,
                            purpose = purpose,
                            allowPartialTruncation = true,
                        )
                        if (ocrGeneration.get() != generation) return@async false
                        usedScanPageIndices = scanPages
                        cachedPdfOcr = CachedPdfOcr(
                            pages = success.pages,
                            purpose = purpose,
                            scanPageIndices = scanPages,
                        )
                        _pdfOcrState.update { it.copy(hasCachedOcrText = true) }
                        if (success.truncatedPageIndices.isNotEmpty()) {
                            val originalLabels = success.truncatedPageIndices
                                .mapNotNull { scanPages.getOrNull(it) }
                                .joinToString("、") { "第 ${it + 1} 页" }
                            uploadNotes += "$originalLabels 识别被截断，已保留其余已计费页结果"
                        }
                        success.pages
                    } else {
                        if (canSubset) {
                            subsetTempFile?.delete()
                            subsetTempFile = null
                            uploadNotes += "扫描页拆分失败，已自动回退为整份 PDF 上传识别"
                        }
                        if (file.length() > OcrLimits.MAX_FILE_BYTES) {
                            throw OcrException(
                                OcrFailureKind.TOO_LARGE,
                                "PDF 超过 ${OcrLimits.MAX_FILE_BYTES / (1024 * 1024)} MB 上限，请压缩或拆分后再试",
                            )
                        }
                        if (inspection != null && inspection.pageCount > OcrLimits.MAX_PAGES) {
                            throw OcrException(
                                OcrFailureKind.TOO_MANY_PAGES,
                                "PDF 超过 ${OcrLimits.MAX_PAGES} 页上限（当前 ${inspection.pageCount} 页），请拆分后再试",
                            )
                        }
                        updateStatus(OcrPhase.RUNNING, "整份 PDF 上传至 DeepSeek 识别中…")
                        val success = requireNotNull(client).recognizeFile(
                            file = file,
                            fileName = OcrUploadNaming.pdfUploadFileName(fileName),
                            knownPageCount = inspection?.pageCount,
                            purpose = purpose,
                            allowPartialTruncation = true,
                        )
                        if (ocrGeneration.get() != generation) return@async false
                        usedScanPageIndices = null
                        cachedPdfOcr = CachedPdfOcr(
                            pages = success.pages,
                            purpose = purpose,
                            scanPageIndices = null,
                        )
                        _pdfOcrState.update { it.copy(hasCachedOcrText = true) }
                        success.warning?.let { uploadNotes += it }
                        success.pages
                    }
                }
                ocrStageCompleted = true
                val activeScanPages = usedScanPageIndices
                val merged = when {
                    inspection != null && activeScanPages != null -> {
                        PdfOcrMerger.mergeSubset(inspection, activeScanPages, ocrPages)
                    }
                    inspection != null -> {
                        PdfOcrMerger.merge(inspection, ocrPages, effectiveMode)
                    }
                    else -> {
                        val truncatedWarnings = ocrPages
                            .filter { it.finishReason == DeepSeekOcrClient.FINISH_LENGTH }
                            .map { "第 ${it.index + 1} 页识别被截断（达到输出上限），已保留其余页结果，请核对补录" }
                        PdfOcrMergeResult(
                            pages = ocrPages.map { page ->
                                MergedPdfPage(index = page.index, text = page.text.trim(), fromOcr = true)
                            },
                            warnings = truncatedWarnings + "整份 PDF 已采用在线识别文字（本地未解析出文字层）",
                        )
                    }
                }
                val provenanceNote = if (activeScanPages != null) {
                    "题目文字来自 DeepSeek 在线识别（$modeLabel），仅上传 ${activeScanPages.size} 个扫描页至 DeepSeek 官方服务"
                } else {
                    "题目文字来自 DeepSeek 在线识别（$modeLabel），整份 PDF 已上传至 DeepSeek 官方服务"
                }
                val importState = buildOcrImportState(
                    source = OcrImportSource.PDF,
                    kind = DocumentKind.PDF,
                    fileName = fileName,
                    pageTexts = merged.pages.map { it.text },
                    extraWarnings = (merged.warnings + uploadNotes + provenanceNote).distinct(),
                    previewPath = null,
                    previewPaths = emptyList(),
                    pdfPath = file.absolutePath,
                    sourcePagesAllFirst = false,
                    importMethod = importMethod,
                    onStatus = { status -> updateStatus(status = status) },
                )
                if (importState == null) {
                    val hasAnyText = merged.pages.any { it.text.isNotBlank() }
                    val errorText = if (hasAnyText) {
                        "OCR 已转写文字，但未识别出题目；可切换「AI 整理」重试（无需重新上传 PDF）"
                    } else {
                        "OCR 未识别到有效文字，本次结果不入库；请确认文件内容后重试"
                    }
                    handlePdfOcrFailure(
                        OcrException(OcrFailureKind.BAD_REQUEST, errorText),
                        ocrStageCompleted = hasAnyText,
                    )
                    return@async false
                }
                val wasBackgrounded = _pdfOcrState.value.isBackgrounded
                cachedPdfOcr = null
                pdfInspection = null
                if (wasBackgrounded) {
                    _pdfOcrState.value = PdfOcrUiState()
                    onMessage("「$fileName」识别完成（共 ${importState.recognizedCount} 题），可在「最近导入」中继续校对")
                    if (_importProgress.value.activeOcrSource == OcrImportSource.PDF) {
                        _importProgress.value = ImportProgressUiState()
                    }
                } else {
                    clearImport()
                    resetDraftLocalIds(importState.drafts.size)
                    _importState.value = importState
                    _pdfOcrState.update {
                        it.copy(
                            sourcePath = null,
                            phase = null,
                            statusText = "",
                            error = null,
                            hasCachedOcrText = false,
                            canRetryAiOnly = false,
                            isBackgrounded = false,
                        )
                    }
                    if (navigateOnSuccess) {
                        _importNavigation.trySend(ImportNavigationTarget.REVIEW)
                    }
                }
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (ocrGeneration.get() != generation) {
                    return@async false
                }
                Log.w(TAG, "PDF OCR failed", error)
                handlePdfOcrFailure(error, ocrStageCompleted = ocrStageCompleted)
                false
            } finally {
                subsetTempFile?.delete()
            }
        }
        ocrJob = deferred
        return try {
            deferred.await()
        } catch (cancelled: CancellationException) {
            if (ocrGeneration.get() == generation) throw cancelled
            false
        } finally {
            if (ocrJob === deferred) ocrJob = null
        }
    }

    fun cancelOcr() {
        val imageState = _imageOcrState.value
        val pdfState = _pdfOcrState.value
        if (!imageState.isRunning && !pdfState.isRunning) return
        val imageRisk = imageState.phase == OcrPhase.RUNNING
        val pdfRisk = pdfState.phase == OcrPhase.RUNNING
        cancelOcrRequest()
        _imageOcrState.update {
            it.copy(
                phase = if (imageRisk) OcrPhase.FAILED else null,
                statusText = "",
                pendingBillingConfirm = imageRisk,
                isBackgrounded = false,
                error = if (imageRisk) OCR_CANCELLED_BILLING_MESSAGE else null,
            )
        }
        _pdfOcrState.update {
            it.copy(
                phase = if (pdfRisk) OcrPhase.FAILED else null,
                statusText = "",
                pendingBillingConfirm = pdfRisk,
                isBackgrounded = false,
                error = if (pdfRisk) OCR_CANCELLED_BILLING_MESSAGE else null,
            )
        }
        if (_importProgress.value.activeOcrSource != null) {
            _importProgress.value = ImportProgressUiState()
        }
    }

    fun onReviewScreenLeft() {
        val state = _importState.value
        if (state.confirmedBankId != null) {
            deleteOcrPreviewFiles()
            resetDraftLocalIds(0)
            _importState.value = ImportUiState()
        } else if (state.jobId != null && state.drafts.isNotEmpty()) {
            if (state.isManualEntry && !state.hasManualEntryContent()) {
                // 手动录入尚未填写任何内容，直接退出时经 draftPersistMutex 串行清理空白草稿，避免竞态与污染待校对列表。
                deleteImportJob(state.jobId)
            } else {
                schedulePersistReviewDraft()
            }
            resetDraftLocalIds(0)
            _importState.value = ImportUiState()
        } else if (state.ocrSource != null || state.drafts.any { it.images.isNotEmpty() }) {
            clearImport()
        }
    }

    private fun deleteOcrPreviewFiles() {
        val state = _importState.value
        state.originalPreviewPath?.let { path -> File(path).delete() }
        state.originalPreviewPaths.forEach { path -> File(path).delete() }
        state.pdfPreviewPath?.let { path -> File(path).delete() }
    }

    private fun cancelOcrRequest() {
        ocrGeneration.incrementAndGet()
        ocrJob?.cancel()
        ocrJob = null
    }

    private fun invalidateOcrRequest() {
        cancelOcrRequest()
        _imageOcrPreview.value = null
        pdfInspection = null
    }

    private suspend fun buildOcrImportState(
        source: OcrImportSource,
        kind: DocumentKind,
        fileName: String,
        pageTexts: List<String>,
        extraWarnings: List<String>,
        previewPath: String?,
        previewPaths: List<String> = listOfNotNull(previewPath),
        pdfPath: String?,
        sourcePagesAllFirst: Boolean,
        importMethod: ImportMethod = ImportMethod.LOCAL_ONLY,
        onStatus: (String) -> Unit = {},
    ): ImportUiState? {
        val joined = pageTexts.joinToString("\n")
        val parse = container.parser.parse(joined)
        var usedAi = false
        val aiExtraWarnings = mutableListOf<String>()
        val resolvedDrafts: List<DraftQuestion>
        val sourcePages: Map<Int, Int>

        val allowAutoAiFallback = container.settingsStore.snapshot().callAiOnlyWhenLocalFails
        val shouldTryAi = importMethod == ImportMethod.AI_ONLY ||
            (allowAutoAiFallback && parse.questions.isEmpty() && joined.isNotBlank())

        if (shouldTryAi) {
            if (joined.length > OpenAiCompatibleAiClient.MAX_INPUT_CHARS) {
                aiExtraWarnings += "OCR 文字超过 AI 单次处理上限（${OpenAiCompatibleAiClient.MAX_INPUT_CHARS} 字），超出部分未送入识别，建议拆分文档后分批导入"
            }
            val aiClient = try {
                container.createAiClient()
            } catch (e: AiConfigurationException) {
                if (importMethod == ImportMethod.AI_ONLY) {
                    throw OcrException(OcrFailureKind.BAD_REQUEST, e.message ?: "AI 配置无效")
                }
                null
            }
            if (aiClient != null) {
                onStatus("OCR 文字提取完成，正在调用 AI 整理题目…")
                val aiResult = try {
                    aiClient.parseQuestionsDetailed(joined, onStatus)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw OcrException(
                        OcrFailureKind.SERVER,
                        "OCR 已识别文字，但 AI 整理题目失败：${e.message ?: "未知错误"}（可直接重试 AI，不重复上传）",
                    )
                }
                val aiDrafts = aiResult.questions
                if (aiDrafts.isEmpty()) return null
                usedAi = true
                if (importMethod != ImportMethod.AI_ONLY) {
                    aiExtraWarnings += "本地规则未能切分 OCR 文字，已按设置自动调用 AI 整理题目"
                }
                aiExtraWarnings += aiResult.warnings
                aiExtraWarnings += "以下题目由 OCR 转写后经 AI 整理，入库前请逐条核对"
                resolvedDrafts = aiDrafts.map { draft ->
                    val validation = DraftValidator.validate(draft)
                    draft.copy(
                        needsReview = true,
                        reviewReasons = (validation.reasons + draft.reviewReasons).distinct(),
                    )
                }
                sourcePages = if (sourcePagesAllFirst) {
                    aiDrafts.indices.associateWith { 1 }
                } else {
                    aiDrafts.mapIndexedNotNull { index, draft ->
                        OcrDraftPostProcessor.locatePage(pageTexts, draft)?.let { page -> index to page }
                    }.toMap()
                }
            } else {
                if (parse.questions.isEmpty()) {
                    if (importMethod == ImportMethod.AI_ONLY && joined.isNotBlank()) {
                        throw OcrException(
                            OcrFailureKind.NO_KEY,
                            "OCR 已转写文字，但尚未配置 AI Key 且本地未能切分题目；请先在「我的 → AI 服务」配置 Key 后直接重试（不重复上传）",
                        )
                    }
                    return null
                }
                if (importMethod == ImportMethod.AI_ONLY) {
                    aiExtraWarnings += "未配置 AI 服务，已改用本地规则解析识别文字"
                }
                val post = OcrDraftPostProcessor.process(parse, pageTexts, extraWarnings)
                resolvedDrafts = post.drafts
                aiExtraWarnings += post.warnings
                sourcePages = if (sourcePagesAllFirst) {
                    post.drafts.indices.associateWith { 1 }
                } else {
                    post.sourcePages
                }
            }
        } else {
            if (parse.questions.isEmpty()) return null
            val post = OcrDraftPostProcessor.process(parse, pageTexts, extraWarnings)
            resolvedDrafts = post.drafts
            aiExtraWarnings += post.warnings
            sourcePages = if (sourcePagesAllFirst) {
                post.drafts.indices.associateWith { 1 }
            } else {
                post.sourcePages
            }
        }

        val effectiveMethod = if (usedAi) ImportMethod.AI_ONLY else ImportMethod.LOCAL_ONLY
        val allWarnings = (
            if (usedAi) (extraWarnings + aiExtraWarnings) else (parse.warnings + aiExtraWarnings)
            ).distinct()
        val job = ImportJob(
            fileName = fileName,
            mimeType = null,
            kind = kind.storageValue,
            method = effectiveMethod,
            status = ImportStatus.REVIEW,
            recognizedCount = resolvedDrafts.size,
            confirmedCount = resolvedDrafts.count { !it.needsReview },
            pendingCount = resolvedDrafts.count { it.needsReview },
            failedCount = 0,
            createdAt = System.currentTimeMillis(),
            warnings = allWarnings,
        )
        val built = ImportUiState(
            fileName = fileName,
            method = effectiveMethod,
            kind = kind,
            drafts = resolvedDrafts,
            warnings = allWarnings,
            failedCount = 0,
            targetBankId = null,
            newBankName = defaultImportBankName(fileName),
            ocrSource = source,
            requiresValidAnswers = true,
            sourcePages = sourcePages,
            originalPreviewPath = previewPath ?: previewPaths.firstOrNull(),
            originalPreviewPaths = previewPaths.ifEmpty { listOfNotNull(previewPath) },
            pdfPreviewPath = pdfPath,
        )
        val jobId = repository.insertImportReview(job, built.toReviewSnapshot())
        return built.copy(jobId = jobId)
    }

    private fun handleImageOcrFailure(error: Throwable, ocrStageCompleted: Boolean = false) {
        val failure = toOcrFailure(error)
        val wasBackgrounded = _imageOcrState.value.isBackgrounded
        _imageOcrState.update {
            it.copy(
                phase = OcrPhase.FAILED,
                statusText = "",
                error = failure.message,
                pendingBillingConfirm = !ocrStageCompleted && failure.kind in OCR_BILLING_RISK_KINDS,
                canRetryAiOnly = ocrStageCompleted,
                isBackgrounded = false,
            )
        }
        if (wasBackgrounded && _importProgress.value.activeOcrSource == OcrImportSource.IMAGE) {
            _importProgress.value = ImportProgressUiState(error = failure.message)
            onMessage(failure.message ?: "图片识别失败")
        }
    }

    private fun handlePdfOcrFailure(error: Throwable, ocrStageCompleted: Boolean = false) {
        val failure = toOcrFailure(error)
        val wasBackgrounded = _pdfOcrState.value.isBackgrounded
        _pdfOcrState.update {
            it.copy(
                phase = OcrPhase.FAILED,
                statusText = "",
                error = failure.message,
                pendingBillingConfirm = !ocrStageCompleted && failure.kind in OCR_BILLING_RISK_KINDS,
                canRetryAiOnly = ocrStageCompleted,
                isBackgrounded = false,
            )
        }
        if (wasBackgrounded && _importProgress.value.activeOcrSource == OcrImportSource.PDF) {
            _importProgress.value = ImportProgressUiState(error = failure.message)
            onMessage(failure.message ?: "PDF 识别失败")
        }
    }

    private fun toOcrFailure(error: Throwable): OcrException = when (error) {
        is OcrException -> error
        is IllegalStateException, is IllegalArgumentException ->
            OcrException(OcrFailureKind.BAD_REQUEST, error.message ?: "文件无法处理")
        else -> OcrException(
            OcrFailureKind.NETWORK,
            "OCR 请求失败：${error.message ?: "未知错误"}，请检查网络后重试",
        )
    }

    private fun ocrTempDir(): File =
        File(application.cacheDir, "ocr_import").apply { mkdirs() }

    private class OcrFileTooLargeException : Exception("文件超过大小上限")

    private fun copyUriToPdfTemp(uri: Uri): File =
        copyUriToTempFile(uri, prefix = "ocr_pdf_", extension = "pdf", emptyError = "所选 PDF 为空")

    private fun copyUriToOcrTemp(uri: Uri): File {
        val displayName = queryDisplayName(uri)
        val extension = displayName?.substringAfterLast('.', "")?.lowercase()?.takeIf {
            it.matches(Regex("[a-z0-9]{1,8}"))
        } ?: "jpg"
        return copyUriToTempFile(uri, prefix = "ocr_img_", extension = extension, emptyError = "所选图片为空")
    }

    private fun copyUriToTempFile(
        uri: Uri,
        prefix: String,
        extension: String,
        emptyError: String,
    ): File {
        val resolver = application.contentResolver
        val file = File.createTempFile(prefix, ".$extension", ocrTempDir())
        try {
            val stream = resolver.openInputStream(uri) ?: error("无法打开所选文件")
            stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > OcrLimits.MAX_FILE_BYTES) throw OcrFileTooLargeException()
                        output.write(buffer, 0, read)
                    }
                }
            }
            check(file.length() > 0L) { emptyError }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private companion object {
        const val MAX_BATCH_IMAGES = 20
        const val IMAGE_OCR_CONCURRENCY = 3
        const val MAX_PREVIEW_CACHE_KB = 32 * 1024
        const val PASTE_IMPORT_LABEL = "文本粘贴导入"
        const val PASTE_IMPORT_FILE_NAME = "paste_import.txt"
        const val TAG = "ImportOcrCoordinator"
    }
}

/**
 * 按导入来源文件名/标签生成默认的新题库名：去掉目录与扩展名，保留可读的原始名称。
 * 例如「病理学 第1-3章.pdf」→「病理学 第1-3章」；没有可用名称时回退为「导入题库」。
 */
internal fun defaultImportBankName(sourceName: String): String {
    val leaf = sourceName.substringAfterLast('/').substringAfterLast('\\').trim()
    val extension = leaf.substringAfterLast('.', "")
    val stem = if (extension.isNotEmpty() && extension.length <= 8 && extension.all { it.isLetterOrDigit() }) {
        leaf.dropLast(extension.length + 1)
    } else {
        leaf
    }
    return stem.trim().take(40).ifBlank { "导入题库" }
}

/** 手动录入是否已有实际输入（用于决定离开时是否保留待校对草稿）。 */
internal fun ImportUiState.hasManualEntryContent(): Boolean = drafts.any { draft ->
    draft.stem.isNotBlank() || draft.answer.isNotBlank() || draft.explanation.isNotBlank() ||
        !draft.tags.isNullOrBlank() || !draft.knowledgePoint.isNullOrBlank() ||
        draft.options.any { it.text.isNotBlank() } || draft.acceptedAnswers.any { it.isNotEmpty() } ||
        draft.images.isNotEmpty()
}

internal fun adaptDraftToType(draft: DraftQuestion, targetType: QuestionType): DraftQuestion {
    if (draft.type == targetType) return draft
    val nextOptions = when (targetType) {
        QuestionType.SINGLE, QuestionType.MULTI -> draft.options.ifEmpty {
            listOf(
                QuestionOption("A", ""),
                QuestionOption("B", ""),
                QuestionOption("C", ""),
                QuestionOption("D", ""),
            )
        }
        QuestionType.JUDGE, QuestionType.FILL, QuestionType.ESSAY -> emptyList()
    }
    val nextAnswer = when (targetType) {
        QuestionType.SINGLE -> AnswerNormalizer.normalizeLetters(draft.answer).take(1)
        QuestionType.MULTI -> AnswerNormalizer.normalizeLetters(draft.answer)
        QuestionType.JUDGE -> AnswerNormalizer.normalizeJudge(draft.answer).orEmpty()
        QuestionType.FILL, QuestionType.ESSAY -> draft.answer.trim()
    }
    val nextAccepted = if (targetType == QuestionType.FILL) draft.acceptedAnswers else emptyList()
    return draft.copy(
        type = targetType,
        explicitType = targetType,
        options = nextOptions,
        answer = nextAnswer,
        acceptedAnswers = nextAccepted,
    )
}

/**
 * 在不修改 domain `DraftQuestion` 结构的前提下，为校对草稿维护一一对应的稳定本地 ID。
 * 文本编辑、题型转换、单题/批量确认都不会改变 ID；仅在整批加载时重置，在删除时按保留索引重排。
 */
internal class DraftLocalIdTracker {
    private val seq = AtomicLong(0L)
    private var ids: MutableList<Long> = mutableListOf()

    fun current(): List<Long> = synchronized(this) { ids.toList() }

    fun reset(size: Int): List<Long> = synchronized(this) {
        ids = MutableList(size.coerceAtLeast(0)) { seq.incrementAndGet() }
        ids.toList()
    }

    fun syncToSize(size: Int): List<Long> = synchronized(this) {
        val target = size.coerceAtLeast(0)
        while (ids.size < target) {
            ids.add(seq.incrementAndGet())
        }
        if (ids.size > target) {
            ids = ids.subList(0, target).toMutableList()
        }
        ids.toList()
    }

    fun removeIndices(removed: Set<Int>): List<Long> = synchronized(this) {
        if (removed.isEmpty()) return ids.toList()
        ids = ids.filterIndexedTo(mutableListOf()) { index, _ -> index !in removed }
        ids.toList()
    }
}
