package com.xjb.linti.ui

import android.app.Application
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.util.Log
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.ImportReviewDraftLookup
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.import.AiClient
import com.xjb.linti.data.import.AiConfigurationException
import com.xjb.linti.data.import.AiParseFailure
import com.xjb.linti.data.import.AiParseFailureKind
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.DraftValidator
import com.xjb.linti.data.import.ImageUploadCompressor
import com.xjb.linti.data.import.MultimodalImageInput
import com.xjb.linti.data.import.PdfBoxLock
import com.xjb.linti.data.import.PdfLimits
import com.xjb.linti.data.import.PdfOcrPlan
import com.xjb.linti.data.import.PdfOcrPlanner
import com.xjb.linti.data.import.PdfPageInspection
import com.xjb.linti.data.import.PdfPageInspector
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.import.SplitDraftResolver
import com.xjb.linti.data.import.SplitFileMatcher
import com.xjb.linti.data.import.SplitImportOutcome
import com.xjb.linti.data.import.visibilityWarnings
import com.xjb.linti.data.lanweb.LanImportQueue
import com.xjb.linti.data.lanweb.LanImportTaskDto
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** 导题、分文件校对、未入库草稿持久化与多模态 AI（图片/PDF）导入协调器。 */
internal class ImportOcrCoordinator(
    private val application: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val aiClientProvider: () -> AiClient? = container::createAiClient,
    private val queryDisplayName: (Uri) -> String?,
    private val releaseQuestionImages: (List<QuestionImage>) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onToast: ((UiToastEvent) -> Unit)? = null,
) : LanImportQueue {
    private val repository = container.repository

    private val _importState = MutableStateFlow(ImportUiState())
    val importState: StateFlow<ImportUiState> = _importState.asStateFlow()

    private val _importTasks = MutableStateFlow(ImportTasksUiState())
    val importTasks: StateFlow<ImportTasksUiState> = _importTasks.asStateFlow()

    private val _importProgress = MutableStateFlow(ImportProgressUiState())
    val importProgress: StateFlow<ImportProgressUiState> = _importProgress.asStateFlow()

    private val _importNavigation = Channel<ImportNavigationTarget>(Channel.BUFFERED)
    val importNavigation = _importNavigation.receiveAsFlow()

    private val _splitImportState = MutableStateFlow(SplitImportUiState())
    val splitImportState: StateFlow<SplitImportUiState> = _splitImportState.asStateFlow()

    private val importSemaphore = Semaphore(MAX_CONCURRENT_IMPORTS)
    private val taskLock = Any()
    private val taskIdSeq = AtomicLong(0L)
    private val tasksOrder = mutableListOf<ImportTaskUiState>()
    private val taskJobs = mutableMapOf<Long, Job>()
    // 仅在当前进程保留可重新打开的来源，拍照临时文件可能已被清理。
    private val taskRetryActions = mutableMapOf<Long, (Long) -> Unit>()
    private val candidateRetryActions = mutableMapOf<Long, (Long) -> Unit>()
    private val taskPreviewPaths = mutableMapOf<Long, Set<String>>()

    private val cleanupRunning = AtomicBoolean(false)
    private val lastCleanupAtMs = AtomicLong(0L)

    private val draftPersistMutex = Mutex()
    private val confirmingGuard = AtomicBoolean(false)
    private val draftLocalIdTracker = DraftLocalIdTracker()
    private val _draftLocalIds = MutableStateFlow<List<Long>>(emptyList())
    internal val draftLocalIds: StateFlow<List<Long>> = _draftLocalIds.asStateFlow()
    private val splitMatchGeneration = AtomicLong()

    private val materialPdfMutex = Mutex()
    private val materialPdfGeneration = AtomicLong()
    private var materialPdfActiveReaders = 0
    private val pendingDeleteMaterialFiles = mutableListOf<File>()
    @Volatile private var materialPdf: File? = null
    @Volatile private var materialPdfName: String = ""
    @Volatile private var materialInspection: PdfPageInspection? = null

    init {
        scheduleStaleAiImportCleanup()
    }

    private fun resetDraftLocalIds(count: Int) {
        _draftLocalIds.value = draftLocalIdTracker.reset(count)
    }

    private fun removeDraftLocalIds(indices: Set<Int>) {
        _draftLocalIds.value = draftLocalIdTracker.removeIndices(indices)
    }

    internal fun hasActiveReviewDraft(): Boolean =
        _importState.value.let { it.jobId != null || it.drafts.isNotEmpty() || it.isManualEntry }

    private fun publishTasksLocked() {
        var nextQueuePos = 1
        val normalized = tasksOrder.map { task ->
            if (task.status == ImportTaskStatus.QUEUED) {
                task.copy(queuePosition = nextQueuePos++)
            } else {
                task.copy(queuePosition = 0)
            }
        }
        tasksOrder.clear()
        tasksOrder.addAll(normalized)
        val state = ImportTasksUiState(normalized)
        _importTasks.value = state
        _importProgress.value = state.toLegacyProgress()
    }

    private fun tryAdmitTask(
        fileName: String,
        method: ImportMethod,
        kind: DocumentKind?,
        progressText: String,
        activeOcrSource: OcrImportSource? = null,
        forceBackground: Boolean = false,
        replaceFailedTaskId: Long? = null,
    ): Long? {
        var messageToEmit: String? = null
        val taskId = synchronized(taskLock) {
            if (replaceFailedTaskId != null &&
                tasksOrder.none { it.taskId == replaceFailedTaskId && it.status == ImportTaskStatus.FAILED }
            ) {
                return@synchronized null
            }
            val inFlight = tasksOrder.count {
                it.status == ImportTaskStatus.RUNNING || it.status == ImportTaskStatus.QUEUED
            }
            if (inFlight >= MAX_IN_FLIGHT_IMPORTS) {
                messageToEmit = "当前导入任务较多（最多 $MAX_IN_FLIGHT_IMPORTS 个），请等待完成后再添加"
                return@synchronized null
            }
            if (replaceFailedTaskId != null) {
                tasksOrder.removeAll { it.taskId == replaceFailedTaskId && it.status == ImportTaskStatus.FAILED }
                taskRetryActions.remove(replaceFailedTaskId)
                candidateRetryActions.remove(replaceFailedTaskId)
            }
            val willQueue = inFlight >= MAX_CONCURRENT_IMPORTS
            val backgrounded = forceBackground || inFlight > 0 || hasActiveReviewDraft()
            val id = taskIdSeq.incrementAndGet()
            tasksOrder += ImportTaskUiState(
                taskId = id,
                fileName = fileName,
                progressText = if (willQueue) "" else progressText,
                method = method,
                kind = kind,
                status = ImportTaskStatus.QUEUED,
                isBackgrounded = backgrounded,
                queuePosition = 0,
                createdAt = System.currentTimeMillis(),
                activeOcrSource = activeOcrSource,
            )
            publishTasksLocked()
            if (backgrounded) {
                messageToEmit = if (willQueue) {
                    "已加入后台导入队列：$fileName"
                } else {
                    "已开始后台导入：$fileName"
                }
            }
            id
        }
        messageToEmit?.let(onMessage)
        return taskId
    }

    private fun markTaskRunning(taskId: Long, progressText: String) {
        synchronized(taskLock) {
            val idx = tasksOrder.indexOfFirst { it.taskId == taskId }
            if (idx < 0) return
            val current = tasksOrder[idx]
            if (current.status == ImportTaskStatus.FAILED) return
            tasksOrder[idx] = current.copy(
                status = ImportTaskStatus.RUNNING,
                progressText = progressText,
                queuePosition = 0,
            )
            publishTasksLocked()
        }
    }

    private fun updateTask(taskId: Long, transform: (ImportTaskUiState) -> ImportTaskUiState) {
        synchronized(taskLock) {
            val idx = tasksOrder.indexOfFirst { it.taskId == taskId }
            if (idx < 0) return
            val current = tasksOrder[idx]
            val updated = transform(current)
            if (updated != current) {
                tasksOrder[idx] = updated
                publishTasksLocked()
            }
        }
    }

    private fun addTaskPreviewPath(taskId: Long, path: String) {
        if (path.isBlank()) return
        synchronized(taskLock) {
            val existing = taskPreviewPaths[taskId].orEmpty()
            taskPreviewPaths[taskId] = existing + path
        }
    }

    private fun removeTask(taskId: Long) {
        synchronized(taskLock) {
            val removed = tasksOrder.removeAll { it.taskId == taskId }
            taskJobs.remove(taskId)
            taskRetryActions.remove(taskId)
            candidateRetryActions.remove(taskId)
            taskPreviewPaths.remove(taskId)
            if (removed) publishTasksLocked()
        }
    }

    private fun failTask(
        taskId: Long,
        error: String,
        failureType: ImportFailureType,
        retryAction: ((Long) -> Unit)? = null,
    ) {
        synchronized(taskLock) {
            val idx = tasksOrder.indexOfFirst { it.taskId == taskId }
            taskJobs.remove(taskId)
            taskPreviewPaths.remove(taskId)
            val candidate = retryAction ?: candidateRetryActions.remove(taskId)
            candidateRetryActions.remove(taskId)
            if (idx < 0) {
                taskRetryActions.remove(taskId)
                return
            }
            val canRetry = candidate != null && failureType == ImportFailureType.NETWORK
            if (canRetry) {
                taskRetryActions[taskId] = candidate
            } else {
                taskRetryActions.remove(taskId)
            }
            tasksOrder[idx] = tasksOrder[idx].copy(
                status = ImportTaskStatus.FAILED,
                progressText = "",
                queuePosition = 0,
                error = error,
                failureType = failureType,
                canRetryFile = canRetry,
            )
            publishTasksLocked()
        }
    }

    private fun launchManagedImportTask(
        fileName: String,
        method: ImportMethod,
        kind: DocumentKind?,
        initialProgressText: String,
        activeOcrSource: OcrImportSource? = null,
        tempFileToDelete: File? = null,
        retryAction: ((Long) -> Unit)? = null,
        replaceFailedTaskId: Long? = null,
        block: suspend (taskId: Long) -> Unit,
    ): Long? {
        val taskId = tryAdmitTask(
            fileName = fileName,
            method = method,
            kind = kind,
            progressText = initialProgressText,
            activeOcrSource = activeOcrSource,
            replaceFailedTaskId = replaceFailedTaskId,
        ) ?: run {
            tempFileToDelete?.let { f -> scope.launch(Dispatchers.IO) { f.delete() } }
            return null
        }
        if (retryAction != null) {
            synchronized(taskLock) {
                if (tasksOrder.any { it.taskId == taskId }) {
                    candidateRetryActions[taskId] = retryAction
                }
            }
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                importSemaphore.withPermit {
                    markTaskRunning(taskId, initialProgressText)
                    block(taskId)
                }
            } catch (cancelled: CancellationException) {
                removeTask(taskId)
                throw cancelled
            } finally {
                synchronized(taskLock) {
                    if (taskJobs[taskId] === coroutineContext[Job]) {
                        taskJobs.remove(taskId)
                    }
                    candidateRetryActions.remove(taskId)
                    taskPreviewPaths.remove(taskId)
                }
                if (tempFileToDelete != null) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        tempFileToDelete.delete()
                    }
                }
                scheduleStaleAiImportCleanup()
            }
        }
        val attached = synchronized(taskLock) {
            if (tasksOrder.any { it.taskId == taskId }) {
                taskJobs[taskId] = job
                true
            } else {
                candidateRetryActions.remove(taskId)
                false
            }
        }
        if (attached) {
            job.start()
        } else {
            job.cancel()
            tempFileToDelete?.let { f -> scope.launch(Dispatchers.IO) { f.delete() } }
        }
        return if (attached) taskId else null
    }

    private suspend fun <T> runManagedImportTask(
        fileName: String,
        method: ImportMethod,
        kind: DocumentKind?,
        initialProgressText: String,
        activeOcrSource: OcrImportSource? = null,
        onRejected: () -> T,
        block: suspend (taskId: Long) -> T,
    ): T {
        val taskId = tryAdmitTask(
            fileName = fileName,
            method = method,
            kind = kind,
            progressText = initialProgressText,
            activeOcrSource = activeOcrSource,
        ) ?: return onRejected()
        val callerJob = currentCoroutineContext()[Job]
        if (callerJob != null) {
            val attached = synchronized(taskLock) {
                if (tasksOrder.any { it.taskId == taskId }) {
                    taskJobs[taskId] = callerJob
                    true
                } else {
                    false
                }
            }
            if (!attached) {
                callerJob.cancel()
                throw CancellationException("Import task was canceled before start")
            }
        }
        return try {
            importSemaphore.withPermit {
                markTaskRunning(taskId, initialProgressText)
                block(taskId)
            }
        } catch (cancelled: CancellationException) {
            removeTask(taskId)
            throw cancelled
        } finally {
            synchronized(taskLock) {
                if (callerJob == null || taskJobs[taskId] === callerJob) {
                    taskJobs.remove(taskId)
                }
                taskPreviewPaths.remove(taskId)
            }
            scheduleStaleAiImportCleanup()
        }
    }

    fun backgroundImport() {
        val targetId = _importTasks.value.foregroundTask?.taskId ?: return
        backgroundImportTask(targetId)
    }

    fun backgroundImportTask(taskId: Long) {
        synchronized(taskLock) {
            val idx = tasksOrder.indexOfFirst { it.taskId == taskId }
            if (idx < 0) return
            val task = tasksOrder[idx]
            if (task.status == ImportTaskStatus.FAILED || task.isBackgrounded) return
            tasksOrder[idx] = task.copy(isBackgrounded = true)
            publishTasksLocked()
        }
    }

    fun cancelActiveImport() {
        val targetId = synchronized(taskLock) {
            val current = ImportTasksUiState(tasksOrder.toList())
            (current.foregroundTask ?: current.runningTasks.firstOrNull())?.taskId
        } ?: return
        cancelImportTask(targetId)
    }

    fun cancelImportTask(taskId: Long) {
        val jobToCancel = synchronized(taskLock) {
            val task = tasksOrder.firstOrNull { it.taskId == taskId } ?: return
            if (task.status == ImportTaskStatus.FAILED) return
            val job = taskJobs.remove(taskId)
            taskRetryActions.remove(taskId)
            candidateRetryActions.remove(taskId)
            taskPreviewPaths.remove(taskId)
            tasksOrder.removeAll { it.taskId == taskId }
            publishTasksLocked()
            job
        }
        jobToCancel?.cancel()
    }

    fun cancelAllImports() {
        val jobsToCancel = synchronized(taskLock) {
            val cancelIds = tasksOrder
                .filter { it.status == ImportTaskStatus.RUNNING || it.status == ImportTaskStatus.QUEUED }
                .map { it.taskId }
                .toSet()
            if (cancelIds.isEmpty()) return
            val jobs = cancelIds.mapNotNull { id -> taskJobs.remove(id) }
            cancelIds.forEach { id ->
                taskRetryActions.remove(id)
                candidateRetryActions.remove(id)
                taskPreviewPaths.remove(id)
            }
            tasksOrder.removeAll { it.taskId in cancelIds }
            publishTasksLocked()
            jobs
        }
        jobsToCancel.forEach { it.cancel() }
    }

    fun retryFileImport() {
        val targetId = synchronized(taskLock) {
            tasksOrder.firstOrNull { it.status == ImportTaskStatus.FAILED && it.canRetryFile }?.taskId
        }
        if (targetId == null) {
            onMessage("请重新选择源文件")
        } else {
            retryImportTask(targetId)
        }
    }

    fun retryImportTask(taskId: Long) {
        val (retry, queueFull) = synchronized(taskLock) {
            val task = tasksOrder.firstOrNull { it.taskId == taskId } ?: return
            if (task.status != ImportTaskStatus.FAILED) return
            val inFlight = tasksOrder.count {
                it.status == ImportTaskStatus.RUNNING || it.status == ImportTaskStatus.QUEUED
            }
            if (inFlight >= MAX_IN_FLIGHT_IMPORTS) {
                null to true
            } else {
                taskRetryActions[taskId] to false
            }
        }
        when {
            queueFull -> onMessage("当前导入任务较多（最多 $MAX_IN_FLIGHT_IMPORTS 个），请等待完成后再添加")
            retry == null -> onMessage("请重新选择源文件")
            else -> retry(taskId)
        }
    }

    fun clearImportProgressError() {
        synchronized(taskLock) {
            val failedIds = tasksOrder
                .filter { it.status == ImportTaskStatus.FAILED }
                .map { it.taskId }
                .toSet()
            if (failedIds.isEmpty()) return
            failedIds.forEach { id -> taskRetryActions.remove(id) }
            tasksOrder.removeAll { it.taskId in failedIds }
            publishTasksLocked()
        }
    }

    fun dismissImportTask(taskId: Long) {
        synchronized(taskLock) {
            val task = tasksOrder.firstOrNull { it.taskId == taskId } ?: return
            if (task.status != ImportTaskStatus.FAILED) return
            taskRetryActions.remove(taskId)
            tasksOrder.removeAll { it.taskId == taskId }
            publishTasksLocked()
        }
    }

    fun onCleared() {
        val jobs = synchronized(taskLock) {
            val active = taskJobs.values.toList()
            taskJobs.clear()
            taskRetryActions.clear()
            candidateRetryActions.clear()
            taskPreviewPaths.clear()
            tasksOrder.clear()
            publishTasksLocked()
            active
        }
        jobs.forEach { it.cancel() }
    }

    private fun provisionalFileName(uri: Uri, kind: DocumentKind?): String =
        uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.takeIf { it.isNotBlank() }
            ?: when (kind) {
                DocumentKind.CAMERA -> "拍照导题.jpg"
                DocumentKind.IMAGE -> "图片导题.jpg"
                DocumentKind.PDF -> "导入文件.pdf"
                else -> "导入文件"
            }

    fun startImport(uri: Uri, kind: DocumentKind, method: ImportMethod) {
        startImportInternal(uri, kind, method, replaceFailedTaskId = null)
    }

    private fun startImportInternal(
        uri: Uri,
        kind: DocumentKind,
        method: ImportMethod,
        replaceFailedTaskId: Long?,
    ) {
        val initialName = provisionalFileName(uri, kind)
        val initialText = when (kind) {
            DocumentKind.PDF -> "正在检查 PDF 页面与文字层…"
            DocumentKind.IMAGE, DocumentKind.CAMERA -> "正在校验 AI 配置…"
            else -> "正在读取文件…"
        }
        val ocrSource = if (kind == DocumentKind.IMAGE || kind == DocumentKind.CAMERA) OcrImportSource.IMAGE else null
        launchManagedImportTask(
            fileName = initialName,
            method = if (ocrSource != null) ImportMethod.AI_ONLY else method,
            kind = kind,
            initialProgressText = initialText,
            activeOcrSource = ocrSource,
            retryAction = if (kind != DocumentKind.CAMERA) {
                { failedId -> startImportInternal(uri, kind, method, replaceFailedTaskId = failedId) }
            } else {
                null
            },
            replaceFailedTaskId = replaceFailedTaskId,
        ) { taskId ->
            when (kind) {
                DocumentKind.PDF -> importPdfFromUriInternal(taskId, uri, method, navigateOnSuccess = true)
                DocumentKind.IMAGE, DocumentKind.CAMERA -> importImagesFromUris(taskId, listOf(uri), kind)
                else -> importFromUriInternal(taskId, uri, kind, method, navigateOnSuccess = true)
            }
        }
    }

    fun startImageImport(uri: Uri, kind: DocumentKind, tempFileToDelete: File? = null) {
        startImageImportBatch(listOf(uri), kind, tempFileToDelete)
    }

    fun startImageImportBatch(uris: List<Uri>, kind: DocumentKind, tempFileToDelete: File? = null) {
        startImageImportBatchInternal(uris, kind, tempFileToDelete, replaceFailedTaskId = null)
    }

    private fun startImageImportBatchInternal(
        uris: List<Uri>,
        kind: DocumentKind,
        tempFileToDelete: File?,
        replaceFailedTaskId: Long?,
    ) {
        if (uris.isEmpty()) {
            tempFileToDelete?.let { f -> scope.launch(Dispatchers.IO) { f.delete() } }
            return
        }
        val firstProvisional = provisionalFileName(uris.first(), kind)
        val displayInitial = if (uris.size == 1) firstProvisional else "$firstProvisional 等 ${uris.size.coerceAtMost(MAX_BATCH_IMAGES)} 张"
        val allowRetry = tempFileToDelete == null && kind != DocumentKind.CAMERA
        launchManagedImportTask(
            fileName = displayInitial,
            method = ImportMethod.AI_ONLY,
            kind = kind,
            initialProgressText = "正在校验 AI 配置…",
            activeOcrSource = OcrImportSource.IMAGE,
            tempFileToDelete = tempFileToDelete,
            retryAction = if (allowRetry) {
                { failedId -> startImageImportBatchInternal(uris, kind, tempFileToDelete = null, replaceFailedTaskId = failedId) }
            } else {
                null
            },
            replaceFailedTaskId = replaceFailedTaskId,
        ) { taskId ->
            importImagesFromUris(taskId, uris, kind)
        }
    }

    fun startPasteImport(rawText: String, method: ImportMethod) {
        if (rawText.isBlank()) {
            onMessage("请先输入或粘贴题目内容")
            return
        }
        launchManagedImportTask(
            fileName = PASTE_IMPORT_LABEL,
            method = method,
            kind = DocumentKind.TXT,
            initialProgressText = "正在解析粘贴文本…",
        ) { taskId ->
            importFromTextInternal(taskId, rawText, method, navigateOnSuccess = true)
        }
    }

    override fun enqueuePaste(rawText: String, method: ImportMethod): Long? {
        if (rawText.isBlank()) {
            onMessage("请先输入或粘贴题目内容")
            return null
        }
        return launchManagedImportTask(
            fileName = PASTE_IMPORT_LABEL,
            method = method,
            kind = DocumentKind.TXT,
            initialProgressText = "正在解析粘贴文本…",
        ) { taskId ->
            importFromTextInternal(taskId, rawText, method, navigateOnSuccess = false)
        }
    }

    override fun enqueueUploadedFile(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
        method: ImportMethod,
    ): Long? {
        val kind = DocumentKind.fromFileName(fileName) ?: return null
        if (bytes.isEmpty()) return null
        val tempFile = try {
            val extension = fileName.substringAfterLast('.', "bin").lowercase()
            val safeExtension = extension.filter { it.isLetterOrDigit() }.take(8).ifBlank { "bin" }
            File.createTempFile("lan_upload_", ".$safeExtension", multimodalTempDir()).also { it.writeBytes(bytes) }
        } catch (error: Exception) {
            Log.w(TAG, "enqueueUploadedFile failed to stage file", error)
            return null
        }
        val uri = Uri.fromFile(tempFile)
        val effectiveMethod = if (kind == DocumentKind.IMAGE) ImportMethod.AI_ONLY else method
        val initialProgressText = when (kind) {
            DocumentKind.PDF -> "正在检查 PDF 页面与文字层…"
            DocumentKind.IMAGE -> "正在校验 AI 配置…"
            else -> "正在读取文件…"
        }
        return launchManagedImportTask(
            fileName = fileName,
            method = effectiveMethod,
            kind = kind,
            initialProgressText = initialProgressText,
            activeOcrSource = if (kind == DocumentKind.IMAGE) OcrImportSource.IMAGE else null,
            tempFileToDelete = tempFile,
        ) { taskId ->
            when (kind) {
                DocumentKind.PDF -> importPdfFromUriInternal(
                    taskId,
                    uri,
                    effectiveMethod,
                    navigateOnSuccess = false,
                    displayFileNameOverride = fileName,
                )
                DocumentKind.IMAGE -> importImagesFromUris(
                    taskId,
                    listOf(uri),
                    kind,
                    displayFileNameOverride = fileName,
                )
                else -> importFromUriInternal(
                    taskId,
                    uri,
                    kind,
                    effectiveMethod,
                    navigateOnSuccess = false,
                    displayFileNameOverride = fileName,
                )
            }
        }
    }

    override fun snapshotTasks(): List<LanImportTaskDto> = synchronized(taskLock) {
        tasksOrder.map { task ->
            LanImportTaskDto(
                taskId = task.taskId,
                fileName = task.fileName,
                progressText = task.progressText,
                method = task.method.storageValue,
                kind = task.kind?.storageValue,
                status = task.status.name,
                queuePosition = task.queuePosition,
                error = task.error,
                createdAt = task.createdAt,
            )
        }
    }

    override fun notifyExternalReviewChanged(jobId: Long) {
        if (_importState.value.jobId != jobId) return
        if (_importState.value.isConfirming || confirmingGuard.get()) return
        scope.launch {
            runCatching {
                val job = repository.getImportJob(jobId)
                if (job == null || job.status != ImportStatus.REVIEW) {
                    resetDraftLocalIds(0)
                    _importState.value = ImportUiState()
                } else {
                    openImportJobForReview(jobId)
                }
            }
        }
    }

    private suspend fun importImagesFromUris(
        taskId: Long,
        uris: List<Uri>,
        kind: DocumentKind,
        displayFileNameOverride: String? = null,
    ): Boolean {
        val limited = uris.take(MAX_BATCH_IMAGES)
        val extraWarning = if (uris.size > MAX_BATCH_IMAGES) {
            listOf("单次最多识别 $MAX_BATCH_IMAGES 张图片，超出部分已忽略")
        } else {
            emptyList()
        }
        val firstName = displayFileNameOverride?.takeIf { it.isNotBlank() }
            ?: withContext(Dispatchers.IO) {
                runCatching { queryDisplayName(limited.first()) }.getOrNull()
            } ?: if (kind == DocumentKind.CAMERA) "拍照导题.jpg" else "图片导题.jpg"
        val displayFileName = if (limited.size == 1) firstName else "$firstName 等 ${limited.size} 张"

        updateTask(taskId) {
            it.copy(
                fileName = displayFileName,
                progressText = "正在校验 AI 配置…",
                method = ImportMethod.AI_ONLY,
                kind = kind,
                activeOcrSource = OcrImportSource.IMAGE,
            )
        }

        val previewFiles = mutableListOf<File>()
        var keepPreviews = false
        var builtState: ImportUiState? = null
        var emptyReason: String? = null
        var recognizedCount = 0
        return try {
            val client = try {
                aiClientProvider()
            } catch (e: AiConfigurationException) {
                val msg = e.message ?: "AI 配置无效，请检查「我的 → AI 服务」"
                failTask(taskId, msg, ImportFailureType.AI_SETTINGS)
                onMessage(msg)
                return false
            }
            if (client == null) {
                val msg = "图片识图导题需要配置 AI 服务，请先在「我的 → AI 服务」填写支持视觉多模态的模型 API Key"
                failTask(taskId, msg, ImportFailureType.AI_SETTINGS)
                onMessage(msg)
                return false
            }

            withContext(Dispatchers.IO) {
                updateTask(taskId) { it.copy(progressText = "正在压缩并预处理图片（共 ${limited.size} 张）…") }
                val inputs = mutableListOf<MultimodalImageInput>()
                val warnings = extraWarning.toMutableList()
                val dir = multimodalTempDir()
                limited.forEachIndexed { idx, uri ->
                    val rawTemp = copyUriToTempFile(
                        uri = uri,
                        prefix = "ai_raw_",
                        extension = "tmp",
                        emptyError = "所选图片为空",
                        maxBytes = PdfLimits.MAX_IMAGE_FILE_BYTES,
                    )
                    try {
                        val compressed = ImageUploadCompressor.compressToJpegFile(rawTemp, dir)
                        previewFiles += compressed
                        addTaskPreviewPath(taskId, compressed.absolutePath)
                        inputs += MultimodalImageInput(
                            bytes = compressed.readBytes(),
                            mimeType = "image/jpeg",
                            pageNumber = idx + 1,
                        )
                    } finally {
                        rawTemp.delete()
                    }
                }
                val aiResult = client.parseImagesWithMultimodal(inputs) { progress ->
                    updateTask(taskId) { it.copy(progressText = progress) }
                }
                warnings += aiResult.warnings
                warnings += aiResult.visibilityWarnings()
                val drafts = aiResult.questions.map { draft ->
                    val validation = DraftValidator.validate(draft)
                    val reasons = (validation.reasons + draft.reviewReasons).distinct()
                    draft.copy(
                        needsReview = reasons.isNotEmpty(),
                        reviewReasons = reasons,
                    )
                }
                recognizedCount = drafts.size
                if (drafts.isEmpty()) {
                    emptyReason = preferredImportFailureMessage(
                        warnings,
                        "未能从图片中识别出题目，请确保画面清晰后重试",
                    )
                } else {
                    val previewPaths = previewFiles.map { it.absolutePath }
                    val job = ImportJob(
                        fileName = displayFileName,
                        mimeType = "image/jpeg",
                        kind = kind.storageValue,
                        method = ImportMethod.AI_ONLY,
                        status = ImportStatus.REVIEW,
                        recognizedCount = drafts.size,
                        confirmedCount = 0,
                        pendingCount = drafts.count { it.needsReview },
                        failedCount = aiResult.failedCount,
                        createdAt = System.currentTimeMillis(),
                        warnings = warnings.distinct(),
                    )
                    val reviewState = ImportUiState(
                        fileName = displayFileName,
                        method = ImportMethod.AI_ONLY,
                        kind = kind,
                        drafts = drafts,
                        warnings = warnings.distinct(),
                        failedCount = aiResult.failedCount,
                        targetBankId = null,
                        newBankName = defaultImportBankName(firstName),
                        ocrSource = OcrImportSource.IMAGE,
                        requiresValidAnswers = false,
                        sourcePages = aiResult.sourcePages,
                        originalPreviewPath = previewPaths.firstOrNull(),
                        originalPreviewPaths = previewPaths,
                        aiFailures = aiResult.failures,
                        aiTruncated = aiResult.truncated,
                    )
                    builtState = persistReviewWithPreview(job, reviewState) { keepPreviews = true }
                }
            }
            if (emptyReason != null) {
                val msg = emptyReason.orEmpty()
                failTask(taskId, msg, ImportFailureType.EMPTY_CONTENT)
                onMessage(msg)
                false
            } else {
                finishImportSuccess(
                    taskId = taskId,
                    builtState = builtState,
                    fileName = displayFileName,
                    recognizedCount = recognizedCount,
                    navigateOnSuccess = true,
                )
                true
            }
        } catch (cancelled: CancellationException) {
            removeTask(taskId)
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "importImagesFromUris failed", error)
            val message = error.message?.takeIf { it.isNotBlank() } ?: "图片识别失败，请重试"
            failTask(taskId, message, importFailureType(error))
            onMessage(message)
            false
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (!keepPreviews) {
                    previewFiles.forEach { it.delete() }
                }
            }
        }
    }

    suspend fun importFromText(
        rawText: String,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        if (rawText.isBlank()) {
            onMessage("请先输入或粘贴题目内容")
            return false
        }
        return runManagedImportTask(
            fileName = PASTE_IMPORT_LABEL,
            method = method,
            kind = DocumentKind.TXT,
            initialProgressText = "正在解析粘贴文本…",
            onRejected = { false },
        ) { taskId ->
            importFromTextInternal(taskId, rawText, method, navigateOnSuccess)
        }
    }

    private suspend fun importFromTextInternal(
        taskId: Long,
        rawText: String,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            removeTask(taskId)
            onMessage("请先输入或粘贴题目内容")
            return false
        }
        updateTask(taskId) {
            it.copy(
                fileName = PASTE_IMPORT_LABEL,
                progressText = "正在解析粘贴文本…",
                method = method,
                kind = DocumentKind.TXT,
            )
        }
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
                        updateTask(taskId) { state -> state.copy(progressText = progress) }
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
                    preferredImportFailureMessage(
                        run.warnings,
                        "未能从文本中识别出题目，请检查格式或切换 AI 解析",
                    )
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
                        aiFailures = run.aiFailures,
                        aiTruncated = run.aiTruncated,
                    )
                    val jobId = repository.insertImportReview(job, reviewState.toReviewSnapshot())
                    builtState = reviewState.copy(jobId = jobId)
                } else {
                    repository.insertImportJob(job)
                }
            }
            if (emptyReason != null) {
                val msg = emptyReason.orEmpty()
                failTask(taskId, msg, ImportFailureType.EMPTY_CONTENT)
                onMessage(msg)
                false
            } else {
                finishImportSuccess(
                    taskId = taskId,
                    builtState = builtState,
                    fileName = PASTE_IMPORT_LABEL,
                    recognizedCount = recognizedCount,
                    navigateOnSuccess = navigateOnSuccess,
                    forceOpenReview = true,
                )
                true
            }
        } catch (error: CancellationException) {
            removeTask(taskId)
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "importFromText failed", error)
            val message = "解析失败：${error.message ?: "未知错误"}"
            failTask(taskId, message, importFailureType(error))
            onMessage(message)
            false
        }
    }

    suspend fun questionStemsForBank(bankId: Long): List<String> =
        repository.questionStemsForBank(bankId)

    suspend fun openImportJobForReview(jobId: Long): Boolean {
        return try {
            val lookup = draftPersistMutex.withLock {
                repository.lookupImportReviewDraft(jobId)
            }
            val snapshot = when (lookup) {
                is ImportReviewDraftLookup.Available -> lookup.snapshot
                ImportReviewDraftLookup.Missing -> {
                    onMessage("该待校对记录缺少草稿数据，请重新导入")
                    return false
                }
                is ImportReviewDraftLookup.Corrupt -> {
                    Log.w(TAG, "Import review draft is corrupt: ${lookup.category}")
                    onMessage("该待校对草稿数据已损坏（${lookup.category}），请重新导入")
                    return false
                }
            }
            val validTargetBankId = snapshot.targetBankId?.takeIf { id -> repository.getBank(id) != null }
            val validTargetChapterId = snapshot.targetChapterId?.takeIf { chapterId ->
                validTargetBankId != null && repository.getChapters(validTargetBankId).any { it.id == chapterId }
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
            val restoredState = ImportUiState(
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
                aiFailures = snapshot.aiFailures,
                aiTruncated = snapshot.aiTruncated,
            )
            resetDraftLocalIds(snapshot.drafts.size)
            _importState.value = restoredState
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!error.isImportDraftDatabaseFailure()) throw error
            Log.w(TAG, "openImportJobForReview failed while reading the database", error)
            onMessage("待校对草稿读取失败，请重试")
            false
        }
    }

    private fun Throwable.isImportDraftDatabaseFailure(): Boolean =
        generateSequence(this) { it.cause }.any { cause ->
            cause is SQLiteException ||
                cause is java.sql.SQLException ||
                (cause is IllegalStateException &&
                    cause.message.orEmpty().contains("connection pool", ignoreCase = true) &&
                    cause.message.orEmpty().contains("closed", ignoreCase = true))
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
        aiFailures = aiFailures,
        aiTruncated = aiTruncated,
    )

    private fun schedulePersistReviewDraft() {
        val state = _importState.value
        val jobId = state.jobId ?: return
        if (state.isConfirming || state.confirmedBankId != null || state.drafts.isEmpty()) return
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
    ): Boolean = runManagedImportTask(
        fileName = provisionalFileName(uri, kind),
        method = method,
        kind = kind,
        initialProgressText = "正在读取文件…",
        onRejected = { false },
    ) { taskId ->
        importFromUriInternal(taskId, uri, kind, method, navigateOnSuccess)
    }

    private suspend fun importFromUriInternal(
        taskId: Long,
        uri: Uri,
        kind: DocumentKind?,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
        displayFileNameOverride: String? = null,
    ): Boolean {
        updateTask(taskId) {
            it.copy(
                progressText = "正在读取文件…",
                method = method,
                kind = kind,
            )
        }
        var stagedImages: List<QuestionImage> = emptyList()
        var emptyReason: String? = null
        var resolvedFileName = "导入文件"
        var recognizedCount = 0
        var builtState: ImportUiState? = null
        return try {
            withContext(Dispatchers.IO) {
                val resolver = application.contentResolver
                val fileName = displayFileNameOverride?.takeIf { it.isNotBlank() }
                    ?: queryDisplayName(uri) ?: uri.lastPathSegment ?: "导入文件"
                resolvedFileName = fileName
                val mimeType = resolver.getType(uri)
                updateTask(taskId) { it.copy(fileName = fileName) }
                val run = resolver.openInputStream(uri)?.use { input ->
                    container.importPipeline.run(input, fileName, method, kind) { progress ->
                        updateTask(taskId) { state -> state.copy(progressText = progress) }
                    }.also { result ->
                        stagedImages = result.questions.flatMap { it.images }
                    }
                } ?: error("无法打开所选文件")
                val now = System.currentTimeMillis()
                val job = ImportJob(
                    fileName = fileName,
                    mimeType = mimeType,
                    kind = run.extraction.kind.storageValue,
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
                    preferredImportFailureMessage(
                        run.warnings,
                        "未能从文件中识别出题目",
                    )
                } else {
                    null
                }
                recognizedCount = run.questions.size
                if (emptyReason == null) {
                    val reviewState = ImportUiState(
                        fileName = fileName,
                        method = run.method,
                        kind = run.extraction.kind,
                        drafts = run.questions,
                        warnings = run.warnings,
                        failedCount = run.failedCount,
                        targetBankId = null,
                        newBankName = defaultImportBankName(fileName),
                        aiFailures = run.aiFailures,
                        aiTruncated = run.aiTruncated,
                    )
                    val jobId = repository.insertImportReview(job, reviewState.toReviewSnapshot())
                    builtState = reviewState.copy(jobId = jobId)
                } else {
                    repository.insertImportJob(job)
                }
            }
            if (emptyReason != null) {
                val msg = emptyReason.orEmpty()
                failTask(taskId, msg, ImportFailureType.EMPTY_CONTENT)
                onMessage(msg)
                false
            } else {
                finishImportSuccess(
                    taskId = taskId,
                    builtState = builtState,
                    fileName = resolvedFileName,
                    recognizedCount = recognizedCount,
                    navigateOnSuccess = navigateOnSuccess,
                )
                true
            }
        } catch (error: CancellationException) {
            removeTask(taskId)
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "importFromUri failed", error)
            val message = "导入失败：${error.message ?: "未知错误"}"
            failTask(taskId, message, importFailureType(error))
            onMessage(message)
            false
        } finally {
            if (stagedImages.isNotEmpty()) releaseQuestionImages(stagedImages)
        }
    }

    suspend fun importPdfFromUri(
        uri: Uri,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
    ): PdfImportDecision = runManagedImportTask(
        fileName = provisionalFileName(uri, DocumentKind.PDF),
        method = method,
        kind = DocumentKind.PDF,
        initialProgressText = "正在检查 PDF 页面与文字层…",
        onRejected = {
            PdfImportDecision.Failed("当前导入任务较多（最多 $MAX_IN_FLIGHT_IMPORTS 个），请等待完成后再添加")
        },
    ) { taskId ->
        importPdfFromUriInternal(taskId, uri, method, navigateOnSuccess)
    }

    private suspend fun importPdfFromUriInternal(
        taskId: Long,
        uri: Uri,
        method: ImportMethod,
        navigateOnSuccess: Boolean = false,
        displayFileNameOverride: String? = null,
    ): PdfImportDecision {
        val fileName = withContext(Dispatchers.IO) {
            displayFileNameOverride?.takeIf { it.isNotBlank() }
                ?: queryDisplayName(uri) ?: uri.lastPathSegment ?: "导入文件.pdf"
        }
        updateTask(taskId) {
            it.copy(
                fileName = fileName,
                progressText = "正在检查 PDF 页面与文字层…",
                method = method,
                kind = DocumentKind.PDF,
            )
        }
        var tempPdf: File? = null
        var keepTempPdf = false
        return try {
            val copied = withContext(Dispatchers.IO) {
                // Cancellation may discard the return value when switching back to the caller.
                copyUriToPdfTemp(uri).also {
                    tempPdf = it
                    addTaskPreviewPath(taskId, it.absolutePath)
                }
            }
            val inspection = withContext(Dispatchers.IO) {
                container.pdfBoxMutex.withLock { PdfPageInspector().inspectFile(copied) }
            }
            when (val plan = PdfOcrPlanner.plan(inspection)) {
                is PdfOcrPlan.AllTextUsable -> {
                    val outcome = importPdfTextFromFile(taskId, copied, fileName, method, navigateOnSuccess)
                    if (outcome.success) PdfImportDecision.ProceedLocal else PdfImportDecision.Failed(outcome.errorMessage ?: "PDF 解析失败")
                }
                is PdfOcrPlan.Encrypted -> failPdf(taskId, plan.message)
                is PdfOcrPlan.Empty -> failPdf(taskId, plan.message, ImportFailureType.EMPTY_CONTENT)
                is PdfOcrPlan.TooManyPages -> failPdf(taskId, "PDF 共 ${plan.pageCount} 页，超过上限（${PdfLimits.MAX_PAGES} 页），请拆分后重试")
                is PdfOcrPlan.NeedsOcr, is PdfOcrPlan.LoadFailed -> {
                    val scanPages = if (plan is PdfOcrPlan.NeedsOcr) plan.scanPages else null
                    val usableText = if (plan is PdfOcrPlan.NeedsOcr && plan.usablePageCount > 0) {
                        inspection.pages.filter { it.usable }.joinToString("\n\n") { it.text }
                    } else {
                        ""
                    }
                    val outcome = importScannedOrMixedPdf(
                        taskId = taskId,
                        pdfFile = copied,
                        fileName = fileName,
                        scanPages = scanPages,
                        usableText = usableText,
                        method = method,
                        navigateOnSuccess = navigateOnSuccess,
                        onPreviewCommitted = { keepTempPdf = true },
                    )
                    if (outcome.success) {
                        PdfImportDecision.ProceedLocal
                    } else {
                        PdfImportDecision.Failed(outcome.errorMessage ?: "PDF 识别失败")
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            removeTask(taskId)
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "importPdfFromUri failed", error)
            failPdf(
                taskId,
                error.message?.takeIf { it.isNotBlank() } ?: "无法读取 PDF 文件",
                importFailureType(error),
            )
        } finally {
            if (!keepTempPdf) {
                withContext(NonCancellable + Dispatchers.IO) { tempPdf?.delete() }
            }
        }
    }

    internal data class ImportRunOutcome(
        val success: Boolean,
        val errorMessage: String? = null,
    )

    private fun failPdf(
        taskId: Long,
        message: String,
        failureType: ImportFailureType = ImportFailureType.UNKNOWN,
    ): PdfImportDecision.Failed {
        failTask(taskId, message, failureType)
        onMessage(message)
        return PdfImportDecision.Failed(message)
    }

    private suspend fun importPdfTextFromFile(
        taskId: Long,
        pdfFile: File,
        fileName: String,
        method: ImportMethod,
        navigateOnSuccess: Boolean,
    ): ImportRunOutcome {
        var builtState: ImportUiState? = null
        var emptyReason: String? = null
        var recognizedCount = 0
        withContext(Dispatchers.IO) {
            val run = pdfFile.inputStream().use { input ->
                container.importPipeline.run(input, fileName, method, DocumentKind.PDF) { progress ->
                    updateTask(taskId) { it.copy(progressText = progress) }
                }
            }
            recognizedCount = run.questions.size
            val job = ImportJob(
                fileName = fileName,
                mimeType = "application/pdf",
                kind = DocumentKind.PDF.storageValue,
                method = run.method,
                status = if (run.questions.isEmpty()) ImportStatus.FAILED else ImportStatus.REVIEW,
                recognizedCount = run.recognizedCount,
                confirmedCount = run.confirmedCount,
                pendingCount = run.pendingCount,
                failedCount = run.failedCount,
                createdAt = System.currentTimeMillis(),
                warnings = run.warnings,
            )
            if (run.questions.isEmpty()) {
                emptyReason = preferredImportFailureMessage(
                    run.warnings,
                    "未能从 PDF 文字层中识别出题目",
                )
                repository.insertImportJob(job)
            } else {
                val reviewState = ImportUiState(
                    fileName = fileName,
                    method = run.method,
                    kind = DocumentKind.PDF,
                    drafts = run.questions,
                    warnings = run.warnings,
                    failedCount = run.failedCount,
                    targetBankId = null,
                    newBankName = defaultImportBankName(fileName),
                    aiFailures = run.aiFailures,
                    aiTruncated = run.aiTruncated,
                )
                val jobId = repository.insertImportReview(job, reviewState.toReviewSnapshot())
                builtState = reviewState.copy(jobId = jobId)
            }
        }
        return if (emptyReason != null) {
            val msg = emptyReason.orEmpty()
            failTask(taskId, msg, ImportFailureType.EMPTY_CONTENT)
            onMessage(msg)
            ImportRunOutcome(success = false, errorMessage = msg)
        } else {
            finishImportSuccess(taskId, builtState, fileName, recognizedCount, navigateOnSuccess)
            ImportRunOutcome(success = true)
        }
    }

    internal suspend fun importScannedOrMixedPdf(
        taskId: Long,
        pdfFile: File,
        fileName: String,
        scanPages: List<Int>?,
        usableText: String,
        method: ImportMethod,
        navigateOnSuccess: Boolean,
        onPreviewCommitted: () -> Unit = {},
    ): ImportRunOutcome {
        val warnings = mutableListOf<String>()
        var textLayerFailedCount = 0
        val textLayerFailures = mutableListOf<AiParseFailure>()
        var textLayerTruncated = false
        val textLayerDrafts = if (usableText.isNotBlank()) {
            withContext(Dispatchers.IO) {
                val run = usableText.toByteArray(Charsets.UTF_8).inputStream().use { input ->
                    container.importPipeline.run(input, fileName, method, DocumentKind.TXT) { progress ->
                        updateTask(taskId) { it.copy(progressText = progress) }
                    }
                }
                warnings += run.warnings
                textLayerFailedCount += run.failedCount
                textLayerFailures += run.aiFailures
                textLayerTruncated = textLayerTruncated || run.aiTruncated
                run.questions
            }
        } else {
            emptyList()
        }

        val client = try {
            aiClientProvider()
        } catch (e: AiConfigurationException) {
            val msg = e.message ?: "AI 配置无效"
            if (textLayerDrafts.isNotEmpty()) {
                warnings += "扫描页未识别（$msg），已保留文字层识别的 ${textLayerDrafts.size} 道题"
                commitPdfReview(
                    taskId,
                    pdfFile,
                    fileName,
                    textLayerDrafts,
                    warnings,
                    emptyMap(),
                    method,
                    navigateOnSuccess,
                    onPreviewCommitted = onPreviewCommitted,
                    failedCount = textLayerFailedCount + 1,
                    aiFailures = textLayerFailures + AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        reason = "扫描页未识别：$msg",
                    ),
                    aiTruncated = textLayerTruncated,
                )
                return ImportRunOutcome(success = true)
            }
            failTask(taskId, msg, ImportFailureType.AI_SETTINGS)
            onMessage(msg)
            return ImportRunOutcome(success = false, errorMessage = msg)
        }

        if (client == null) {
            val msg = "当前 PDF 包含扫描页，请先在「我的 → AI 服务」配置支持视觉多模态的模型 API Key"
            if (textLayerDrafts.isNotEmpty()) {
                warnings += "扫描页未识别（未配置 AI 服务），已保留文字层识别的 ${textLayerDrafts.size} 道题"
                commitPdfReview(
                    taskId,
                    pdfFile,
                    fileName,
                    textLayerDrafts,
                    warnings,
                    emptyMap(),
                    method,
                    navigateOnSuccess,
                    onPreviewCommitted = onPreviewCommitted,
                    failedCount = textLayerFailedCount + 1,
                    aiFailures = textLayerFailures + AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        reason = "扫描页未识别：未配置 AI 服务",
                    ),
                    aiTruncated = textLayerTruncated,
                )
                return ImportRunOutcome(success = true)
            }
            failTask(taskId, msg, ImportFailureType.AI_SETTINGS)
            onMessage(msg)
            return ImportRunOutcome(success = false, errorMessage = msg)
        }

        updateTask(taskId) {
            it.copy(
                activeOcrSource = OcrImportSource.PDF,
                progressText = if (scanPages != null) "正在使用 AI 多模态识别 ${scanPages.size} 页扫描内容…" else "正在使用 AI 多模态识别 PDF…",
            )
        }
        val multimodalResult = try {
            withContext(Dispatchers.IO) {
                client.parsePdfWithMultimodal(
                    pdfFile = pdfFile,
                    scanPageIndices = scanPages,
                    fileName = fileName,
                ) { progress ->
                    updateTask(taskId) { it.copy(progressText = progress) }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "parsePdfWithMultimodal failed", error)
            val errMsg = error.message?.takeIf { it.isNotBlank() } ?: "PDF 多模态识别失败"
            if (textLayerDrafts.isNotEmpty()) {
                warnings += "扫描页 AI 识别失败（$errMsg），已保留文字层识别的 ${textLayerDrafts.size} 道题"
                commitPdfReview(
                    taskId,
                    pdfFile,
                    fileName,
                    textLayerDrafts,
                    warnings,
                    emptyMap(),
                    method,
                    navigateOnSuccess,
                    onPreviewCommitted = onPreviewCommitted,
                    failedCount = textLayerFailedCount + 1,
                    aiFailures = textLayerFailures + AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        reason = "扫描页 AI 识别失败：$errMsg",
                    ),
                    aiTruncated = textLayerTruncated,
                )
                return ImportRunOutcome(success = true)
            }
            failTask(taskId, errMsg, importFailureType(error))
            onMessage(errMsg)
            return ImportRunOutcome(success = false, errorMessage = errMsg)
        }

        warnings += multimodalResult.warnings
        warnings += multimodalResult.visibilityWarnings()
        val combinedDrafts = textLayerDrafts + multimodalResult.questions.map { draft ->
            val validation = DraftValidator.validate(draft)
            val reasons = (validation.reasons + draft.reviewReasons).distinct()
            draft.copy(
                needsReview = reasons.isNotEmpty(),
                reviewReasons = reasons,
            )
        }
        val shiftedSourcePages = multimodalResult.sourcePages.mapKeys { (idx, _) -> idx + textLayerDrafts.size }
        if (combinedDrafts.isEmpty()) {
            val emptyMsg = preferredImportFailureMessage(
                warnings,
                "未能从 PDF 中识别出题目",
            )
            failTask(taskId, emptyMsg, ImportFailureType.EMPTY_CONTENT)
            onMessage(emptyMsg)
            return ImportRunOutcome(success = false, errorMessage = emptyMsg)
        }
        commitPdfReview(
            taskId = taskId,
            pdfFile = pdfFile,
            fileName = fileName,
            drafts = combinedDrafts,
            warnings = warnings.distinct(),
            sourcePages = shiftedSourcePages,
            method = ImportMethod.AI_ONLY,
            navigateOnSuccess = navigateOnSuccess,
            onPreviewCommitted = onPreviewCommitted,
            failedCount = textLayerFailedCount + multimodalResult.failedCount,
            aiFailures = textLayerFailures + multimodalResult.failures,
            aiTruncated = textLayerTruncated || multimodalResult.truncated,
        )
        return ImportRunOutcome(success = true)
    }

    private fun preferredImportFailureMessage(
        warnings: List<String>,
        fallback: String,
    ): String {
        val actionable = warnings.firstOrNull { it.isNotBlank() && "重复计费" !in it }
        val billing = warnings.firstOrNull { "重复计费" in it }
        return listOfNotNull(actionable, billing)
            .distinct()
            .joinToString("；")
            .ifBlank { fallback }
    }

    private suspend fun commitPdfReview(
        taskId: Long,
        pdfFile: File,
        fileName: String,
        drafts: List<DraftQuestion>,
        warnings: List<String>,
        sourcePages: Map<Int, Int>,
        method: ImportMethod,
        navigateOnSuccess: Boolean,
        onPreviewCommitted: () -> Unit,
        failedCount: Int = 0,
        aiFailures: List<AiParseFailure> = emptyList(),
        aiTruncated: Boolean = false,
    ): Boolean {
        val builtState = withContext(Dispatchers.IO) {
            val job = ImportJob(
                fileName = fileName,
                mimeType = "application/pdf",
                kind = DocumentKind.PDF.storageValue,
                method = method,
                status = ImportStatus.REVIEW,
                recognizedCount = drafts.size,
                confirmedCount = drafts.count { !it.needsReview },
                pendingCount = drafts.count { it.needsReview },
                failedCount = failedCount,
                createdAt = System.currentTimeMillis(),
                warnings = warnings,
            )
            val reviewState = ImportUiState(
                fileName = fileName,
                method = method,
                kind = DocumentKind.PDF,
                drafts = drafts,
                warnings = warnings,
                failedCount = failedCount,
                targetBankId = null,
                newBankName = defaultImportBankName(fileName),
                ocrSource = OcrImportSource.PDF,
                requiresValidAnswers = false,
                sourcePages = sourcePages,
                pdfPreviewPath = pdfFile.absolutePath,
                aiFailures = aiFailures,
                aiTruncated = aiTruncated,
            )
            persistReviewWithPreview(job, reviewState, onPreviewCommitted)
        }
        finishImportSuccess(taskId, builtState, fileName, drafts.size, navigateOnSuccess)
        return true
    }

    private suspend fun persistReviewWithPreview(
        job: ImportJob,
        state: ImportUiState,
        onCommitted: () -> Unit,
    ): ImportUiState {
        val snapshot = state.toReviewSnapshot()
        currentCoroutineContext().ensureActive()
        // Once the transaction starts, hand off file ownership before cancellation can resume cleanup.
        val jobId = withContext(NonCancellable) {
            repository.insertImportReview(job, snapshot).also { onCommitted() }
        }
        currentCoroutineContext().ensureActive()
        return state.copy(jobId = jobId)
    }

    private fun finishImportSuccess(
        taskId: Long,
        builtState: ImportUiState?,
        fileName: String,
        recognizedCount: Int,
        navigateOnSuccess: Boolean,
        forceOpenReview: Boolean = false,
    ) {
        val shouldAutoOpen = synchronized(taskLock) {
            val task = tasksOrder.firstOrNull { it.taskId == taskId }
            val isForeground = task != null && !task.isBackgrounded
            taskJobs.remove(taskId)
            taskRetryActions.remove(taskId)
            candidateRetryActions.remove(taskId)
            taskPreviewPaths.remove(taskId)
            tasksOrder.removeAll { it.taskId == taskId }
            publishTasksLocked()
            (isForeground || forceOpenReview) && builtState != null && !hasActiveReviewDraft()
        }
        if (shouldAutoOpen) {
            val ready = requireNotNull(builtState)
            resetDraftLocalIds(ready.drafts.size)
            _importState.value = ready
            if (navigateOnSuccess) _importNavigation.trySend(ImportNavigationTarget.REVIEW)
        } else {
            val summary = "「$fileName」导入完成 · $recognizedCount 题"
            val reviewJobId = builtState?.jobId
            val toastCallback = onToast
            if (toastCallback != null && reviewJobId != null) {
                toastCallback(
                    UiToastEvent(
                        message = summary,
                        tone = ToastTone.Success,
                        actionLabel = "立即校对",
                        durationMs = 6000L,
                        onAction = {
                            scope.launch {
                                if (openImportJobForReview(reviewJobId)) {
                                    _importNavigation.trySend(ImportNavigationTarget.REVIEW)
                                }
                            }
                        },
                    ),
                )
            } else {
                onMessage("$summary，可在「待校对」中继续校对")
            }
        }
    }

    suspend fun startManualEntry(): Boolean {
        val existing = _importState.value
        if (existing.isConfirming || confirmingGuard.get()) {
            onMessage("正在入库中，请稍候")
            return false
        }
        if (existing.confirmedBankId != null) {
            deletePreviewFilesAsync(existing)
        } else if (hasActiveReviewDraft()) {
            if (existing.jobId != null) {
                if (existing.isManualEntry && !existing.hasManualEntryContent()) {
                    draftPersistMutex.withLock { repository.deletePendingImportReview(existing.jobId) }
                } else if (existing.drafts.isNotEmpty()) {
                    val snapshot = existing.toReviewSnapshot()
                    draftPersistMutex.withLock {
                        repository.saveImportReviewDraft(existing.jobId, snapshot)
                    }
                    onMessage("已自动保存当前校对草稿，可在「待校对」中继续")
                }
            } else if (existing.drafts.isNotEmpty() && (!existing.isManualEntry || existing.hasManualEntryContent())) {
                val saveJob = ImportJob(
                    fileName = existing.fileName.ifBlank { if (existing.isManualEntry) "手动录入" else "导入草稿" },
                    mimeType = null,
                    kind = (existing.kind ?: DocumentKind.TXT).storageValue,
                    method = existing.method,
                    status = ImportStatus.REVIEW,
                    recognizedCount = existing.drafts.size,
                    confirmedCount = existing.drafts.count { !it.needsReview },
                    pendingCount = existing.drafts.count { it.needsReview },
                    failedCount = existing.failedCount,
                    createdAt = System.currentTimeMillis(),
                    warnings = existing.warnings,
                )
                draftPersistMutex.withLock {
                    repository.insertImportReview(saveJob, existing.toReviewSnapshot())
                }
                onMessage("已自动保存当前校对草稿，可在「待校对」中继续")
            } else {
                val images = existing.drafts.flatMap { it.images }
                if (images.isNotEmpty()) releaseQuestionImages(images)
                deletePreviewFilesAsync(existing)
            }
        }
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
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null || index !in state.drafts.indices) return@update state
            changed = true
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
        if (changed) schedulePersistReviewDraft()
    }

    fun saveImportDraft(index: Int): Boolean {
        var saved = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null) return@update state
            val draft = state.drafts.getOrNull(index) ?: return@update state
            if (index in state.splitProblems) return@update state
            if (DraftValidator.validate(draft).reasons.isNotEmpty()) return@update state
            saved = true
            state.copy(
                drafts = state.drafts.toMutableList().also { drafts ->
                    drafts[index] = draft.copy(
                        needsReview = false,
                        reviewReasons = emptyList(),
                        confidence = 1.0,
                    )
                },
            )
        }
        if (saved) schedulePersistReviewDraft()
        return saved
    }

    fun batchDeleteDrafts(indices: Set<Int>) {
        if (indices.isEmpty()) return
        var removedImages: List<QuestionImage> = emptyList()
        var shouldReleaseImmediately = false
        var emptyJobIdToDelete: Long? = null
        var deletedIndices: Set<Int> = emptySet()
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null) return@update state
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
            if (shouldReleaseImmediately && removedImages.isNotEmpty()) {
                releaseQuestionImages(removedImages)
            }
            emptyJobIdToDelete?.let { deleteImportJob(it) } ?: schedulePersistReviewDraft()
        }
    }

    fun batchChangeDraftType(indices: Set<Int>, type: QuestionType) {
        if (indices.isEmpty()) return
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null) return@update state
            val validIndices = indices.filterTo(HashSet()) { it in state.drafts.indices }
            if (validIndices.isEmpty()) return@update state
            changed = true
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
        if (changed) schedulePersistReviewDraft()
    }

    fun confirmAllValidImportDrafts(): Int {
        var confirmed = 0
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null) return@update state
            changed = true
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
        if (changed) schedulePersistReviewDraft()
        return confirmed
    }

    fun resolveSplitConflict(index: Int, useExternalAnswer: Boolean) {
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null) return@update state
            if (!state.isSplitFile || index !in state.drafts.indices) return@update state
            val problem = state.splitProblems[index] as? SplitDraftProblem.Conflict ?: return@update state
            changed = true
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
        if (changed) schedulePersistReviewDraft()
    }

    fun updateImportTargetBank(bankId: Long?) {
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null || state.targetBankId == bankId) return@update state
            changed = true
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
        if (changed) schedulePersistReviewDraft()
    }

    fun updateImportTargetChapter(chapterId: Long?) {
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null || state.targetChapterId == chapterId) return@update state
            changed = true
            state.copy(targetChapterId = chapterId)
        }
        if (changed) schedulePersistReviewDraft()
    }

    fun updateImportNewBankName(name: String) {
        var changed = false
        _importState.update { state ->
            if (state.isConfirming || state.confirmedBankId != null || state.newBankName == name) return@update state
            changed = true
            state.copy(newBankName = name)
        }
        if (changed) schedulePersistReviewDraft()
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
                    Log.w(TAG, "Failed to open question stream", e)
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
                    Log.w(TAG, "Failed to open answer stream", e)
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
                    if (hasActiveReviewDraft()) {
                        onMessage("分文件匹配完成（共 ${review.drafts.size} 题），已存入「待校对」，当前校对草稿未受影响")
                        return false
                    }
                    resetDraftLocalIds(review.drafts.size)
                    _importState.value = review.copy(jobId = jobId)
                    return true
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "matchSplitFiles failed", error)
            if (splitMatchGeneration.get() == generation) {
                _splitImportState.update {
                    it.copy(matchError = error.message?.takeIf { msg -> msg.isNotBlank() } ?: "分文件解析匹配失败，请重试")
                }
            }
            return false
        } finally {
            if (stagedImages.isNotEmpty()) releaseQuestionImages(stagedImages)
            if (splitMatchGeneration.get() == generation) {
                _splitImportState.update { it.copy(isMatching = false) }
            }
        }
    }

    suspend fun confirmImport(): ConfirmImportResult {
        if (!confirmingGuard.compareAndSet(false, true)) {
            return ConfirmImportResult.Failure("该导入正在入库或已入库")
        }
        try {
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
                    deletePreviewFilesAsync(state)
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
        } finally {
            confirmingGuard.set(false)
        }
    }

    fun clearImport() {
        val state = _importState.value
        if (state.jobId == null) {
            val images = state.drafts.flatMap { it.images }
            if (images.isNotEmpty()) releaseQuestionImages(images)
            deletePreviewFilesAsync(state)
        }
        resetDraftLocalIds(0)
        _importState.value = ImportUiState()
    }

    fun clearMaterialFile() {
        materialPdfGeneration.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            val toDelete = materialPdfMutex.withLock {
                val old = materialPdf
                materialPdf = null
                materialPdfName = ""
                materialInspection = null
                if (old != null) {
                    if (materialPdfActiveReaders > 0) {
                        pendingDeleteMaterialFiles += old
                        null
                    } else {
                        old
                    }
                } else {
                    null
                }
            }
            toDelete?.delete()
        }
    }

    suspend fun readMaterial(uri: Uri): MaterialFileResult = withContext(Dispatchers.IO) {
        val gen = materialPdfGeneration.incrementAndGet()
        val oldToDelete = materialPdfMutex.withLock {
            val old = materialPdf
            materialPdf = null
            materialPdfName = ""
            materialInspection = null
            if (old != null) {
                if (materialPdfActiveReaders > 0) {
                    pendingDeleteMaterialFiles += old
                    null
                } else {
                    old
                }
            } else {
                null
            }
        }
        oldToDelete?.delete()
        try {
            val name = queryDisplayName(uri) ?: "材料"
            val kind = DocumentKind.fromFileName(name)
                ?.takeIf { it in setOf(DocumentKind.PDF, DocumentKind.DOCX, DocumentKind.TXT, DocumentKind.XLSX, DocumentKind.CSV) }
                ?: return@withContext MaterialFileResult.Failed("请选择 PDF、DOCX、TXT、XLSX 或 CSV 文件")
            if (kind == DocumentKind.PDF) {
                val file = copyUriToPdfTemp(uri)
                var keepFile = false
                try {
                    val inspection = container.pdfBoxMutex.withLock { PdfPageInspector().inspectFile(file) }
                    when (val plan = PdfOcrPlanner.plan(inspection)) {
                        is PdfOcrPlan.AllTextUsable -> {
                            val text = extractPdfAllText(file)
                            if (text.isBlank()) MaterialFileResult.Failed("文件未读取到文字")
                            else MaterialFileResult.Text(text, name)
                        }
                        is PdfOcrPlan.NeedsOcr -> {
                            materialPdfMutex.withLock {
                                if (materialPdfGeneration.get() == gen) {
                                    materialPdf = file
                                    materialPdfName = name
                                    materialInspection = inspection
                                    keepFile = true
                                }
                            }
                            MaterialFileResult.NeedsOcr(inspection.scanPages.size, inspection.pageCount)
                        }
                        is PdfOcrPlan.Encrypted -> MaterialFileResult.Failed(plan.message)
                        is PdfOcrPlan.LoadFailed -> MaterialFileResult.Failed(plan.message)
                        is PdfOcrPlan.Empty -> MaterialFileResult.Failed("PDF 没有可读取的页面")
                        is PdfOcrPlan.TooManyPages -> MaterialFileResult.Failed("PDF 超过页数上限，请拆分文件")
                    }
                } finally {
                    if (!keepFile) file.delete()
                }
            } else {
                val result = application.contentResolver.openInputStream(uri)?.use {
                    container.extractorRegistry.extract(it, name, kind)
                } ?: return@withContext MaterialFileResult.Failed("无法读取文件")
                if (result.text.isBlank()) MaterialFileResult.Failed("文件未读取到文字")
                else MaterialFileResult.Text(result.text, name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "readMaterial failed", e)
            MaterialFileResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "无法读取文件，请检查文件格式")
        }
    }

    suspend fun recognizeMaterialPdf(): MaterialFileResult {
        val snapshot = materialPdfMutex.withLock {
            val file = materialPdf ?: return@withLock null
            materialPdfActiveReaders++
            Triple(file, materialPdfName, materialInspection) to materialPdfGeneration.get()
        } ?: return MaterialFileResult.Failed("请重新选择文件")
        val (triple, gen) = snapshot
        val (file, name, inspection) = triple
        val client = try {
            aiClientProvider()
        } catch (e: AiConfigurationException) {
            releaseMaterialPdfReader()
            return MaterialFileResult.Failed(e.message ?: "AI 配置无效", needsSettings = true)
        }
        if (client == null) {
            releaseMaterialPdfReader()
            return MaterialFileResult.Failed("请先在「我的 → AI 服务」配置支持视觉多模态的模型 API Key", needsSettings = true)
        }

        return try {
            val scanPages = inspection?.scanPages?.takeIf { it.isNotEmpty() }
            val result = withContext(Dispatchers.IO) {
                client.extractTextFromPdfWithMultimodal(
                    pdfFile = file,
                    scanPageIndices = scanPages,
                    fileName = name,
                )
            }
            val usablePrefix = if (inspection != null && inspection.usablePageCount > 0) {
                inspection.pages.filter { it.usable }.joinToString("\n\n") { it.text }.trim()
            } else {
                ""
            }
            val combined = listOf(usablePrefix, result.text.trim()).filter { it.isNotBlank() }.joinToString("\n\n")
            if (combined.isBlank()) {
                val reason = result.warnings.firstOrNull {
                    "未返回" in it || "空内容" in it || "失败" in it
                } ?: "文件未识别到文字"
                MaterialFileResult.Failed(listOfNotNull(reason, result.warnings.firstOrNull { "重复计费" in it })
                    .distinct().joinToString("；"))
            } else {
                result.warnings.forEach { onMessage(it) }
                if (materialPdfGeneration.get() == gen) {
                    clearMaterialFile()
                }
                MaterialFileResult.Text(combined, name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "recognizeMaterialPdf failed", e)
            MaterialFileResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "PDF 多模态文字提取失败，请重试")
        } finally {
            releaseMaterialPdfReader()
        }
    }

    private suspend fun releaseMaterialPdfReader() {
        val toDelete = materialPdfMutex.withLock {
            materialPdfActiveReaders = (materialPdfActiveReaders - 1).coerceAtLeast(0)
            if (materialPdfActiveReaders == 0 && pendingDeleteMaterialFiles.isNotEmpty()) {
                pendingDeleteMaterialFiles.toList().also { pendingDeleteMaterialFiles.clear() }
            } else {
                emptyList()
            }
        }
        if (toDelete.isNotEmpty()) {
            withContext(Dispatchers.IO + NonCancellable) {
                toDelete.forEach { it.delete() }
            }
        }
    }

    fun onReviewScreenLeft() {
        val state = _importState.value
        if (state.isConfirming || confirmingGuard.get()) return
        if (state.confirmedBankId != null) {
            deletePreviewFilesAsync(state)
            resetDraftLocalIds(0)
            _importState.value = ImportUiState()
        } else if (state.jobId != null && state.drafts.isNotEmpty()) {
            if (state.isManualEntry && !state.hasManualEntryContent()) {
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

    private fun deletePreviewFilesAsync(state: ImportUiState) {
        val paths = buildList {
            state.originalPreviewPath?.let(::add)
            addAll(state.originalPreviewPaths)
            state.pdfPreviewPath?.let(::add)
        }.distinct()
        if (paths.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            paths.forEach { path -> File(path).delete() }
        }
    }

    private suspend fun extractPdfAllText(file: File): String = container.pdfBoxMutex.withLock {
        runCatching {
            PdfBoxLock.withLock {
                PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    PDFTextStripper().getText(doc)
                }
            }
        }.getOrDefault("")
    }

    private fun scheduleStaleAiImportCleanup() {
        val now = System.currentTimeMillis()
        val last = lastCleanupAtMs.get()
        if (last > 0L && now - last < CLEANUP_THROTTLE_MS) return
        if (cleanupRunning.get()) return
        scope.launch(Dispatchers.IO) {
            try {
                cleanStaleAiImportFiles(nowMillis = System.currentTimeMillis())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "scheduleStaleAiImportCleanup failed", error)
            }
        }
    }

    /**
     * 安全清理 cacheDir/ai_import 中超过安全宽限期且不被任何活跃任务、当前校对状态、材料 PDF 或待校对草稿引用的残留文件。
     * 读取或解码任一待校对草稿失败时立即中止本轮清理并记录告警，避免误删预览文件。
     */
    internal suspend fun cleanStaleAiImportFiles(
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = STALE_AI_IMPORT_MAX_AGE_MS,
        force: Boolean = false,
    ): Int {
        if (!force) {
            val last = lastCleanupAtMs.get()
            if (last > 0L && nowMillis - last < CLEANUP_THROTTLE_MS) return 0
        }
        if (!cleanupRunning.compareAndSet(false, true)) return 0
        return try {
            withContext(Dispatchers.IO) {
                val dir = File(application.cacheDir, "ai_import")
                if (!dir.isDirectory) return@withContext 0
                val candidates = dir.listFiles()?.filter { it.isFile } ?: return@withContext 0
                if (candidates.isEmpty()) {
                    lastCleanupAtMs.set(nowMillis)
                    return@withContext 0
                }
                val protectedRaw = mutableSetOf<String>()
                synchronized(taskLock) {
                    taskPreviewPaths.values.forEach { protectedRaw.addAll(it) }
                }
                val currentState = _importState.value
                currentState.originalPreviewPath?.takeIf { it.isNotBlank() }?.let(protectedRaw::add)
                currentState.originalPreviewPaths.forEach { if (it.isNotBlank()) protectedRaw += it }
                currentState.pdfPreviewPath?.takeIf { it.isNotBlank() }?.let(protectedRaw::add)
                materialPdfMutex.withLock {
                    materialPdf?.absolutePath?.let(protectedRaw::add)
                    pendingDeleteMaterialFiles.forEach { protectedRaw += it.absolutePath }
                }
                val dbPaths = try {
                    repository.collectPendingImportReviewPreviewPaths()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w(TAG, "cleanStaleAiImportFiles aborted due to pending draft decode failure", error)
                    return@withContext 0
                }
                protectedRaw.addAll(dbPaths)
                val protectedAbsolute = protectedRaw.mapTo(mutableSetOf()) { File(it).absolutePath }
                val protectedCanonical = protectedRaw.mapTo(mutableSetOf()) { raw ->
                    runCatching { File(raw).canonicalPath }.getOrElse { File(raw).absolutePath }
                }
                var removed = 0
                candidates.forEach { file ->
                    if (nowMillis - file.lastModified() <= maxAgeMillis) return@forEach
                    val abs = file.absolutePath
                    val canonical = runCatching { file.canonicalPath }.getOrElse { abs }
                    if (abs in protectedAbsolute || canonical in protectedCanonical) return@forEach
                    if (file.delete()) removed++
                }
                lastCleanupAtMs.set(nowMillis)
                removed
            }
        } finally {
            cleanupRunning.set(false)
        }
    }

    private fun multimodalTempDir(): File =
        File(application.cacheDir, "ai_import").apply { mkdirs() }

    private fun copyUriToPdfTemp(uri: Uri): File =
        copyUriToTempFile(
            uri = uri,
            prefix = "ai_pdf_",
            extension = "pdf",
            emptyError = "所选 PDF 为空",
            maxBytes = PdfLimits.MAX_FILE_BYTES,
        )

    private fun copyUriToTempFile(
        uri: Uri,
        prefix: String,
        extension: String,
        emptyError: String,
        maxBytes: Long,
    ): File {
        val resolver = application.contentResolver
        val file = File.createTempFile(prefix, ".$extension", multimodalTempDir())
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
                        if (total > maxBytes) throw IllegalArgumentException("文件超过大小上限")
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

    private fun importFailureType(error: Throwable): ImportFailureType = when (error) {
        is java.io.IOException -> ImportFailureType.NETWORK
        is android.database.sqlite.SQLiteException -> ImportFailureType.WRITE
        else -> ImportFailureType.UNKNOWN
    }

    companion object {
        const val MAX_CONCURRENT_IMPORTS = 2
        const val MAX_IN_FLIGHT_IMPORTS = 6
        const val STALE_AI_IMPORT_MAX_AGE_MS = 60L * 60L * 1000L
        private const val CLEANUP_THROTTLE_MS = 5L * 60L * 1000L
        private const val MAX_BATCH_IMAGES = 20
        private const val PASTE_IMPORT_LABEL = "文本粘贴导入"
        private const val PASTE_IMPORT_FILE_NAME = "paste_import.txt"
        private const val TAG = "ImportOcrCoordinator"
    }
}

/**
 * 按导入来源文件名/标签生成默认的新题库名：去掉目录与扩展名，保留可读的原始名称。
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
