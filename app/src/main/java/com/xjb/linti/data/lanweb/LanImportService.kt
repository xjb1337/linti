package com.xjb.linti.data.lanweb

import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmImportUseCase
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.DraftValidator
import com.xjb.linti.data.import.PdfPageRenderer
import com.xjb.linti.data.import.PdfPageSubsetExtractor
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.import.reason
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.DuplicateDetectionResult
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDeduplicator
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 局域网 import-studio 的会话服务：
 * - 待校对会话直接读写 Room 里持久化的 ImportReviewSnapshot，与手机端校对页共享同一份数据；
 * - 单草稿编辑/确认/跳过、重复跳过、批量确认全部经由 ConfirmImportUseCase 入库，不绕过 DraftValidator；
 * - 上传与粘贴文本通过 [LanImportQueue] 进入 ImportOcrCoordinator 的同一并行队列；
 * - 预览只允许读取当前会话快照引用、且位于允许缓存根目录内的文件。
 */
class LanImportService(
    private val repository: LintiRepository,
    private val confirmImportUseCase: ConfirmImportUseCase = ConfirmImportUseCase(repository),
    private val allowedPreviewRoots: List<File> = emptyList(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var queue: LanImportQueue? = null

    private val jobLocks = ConcurrentHashMap<Long, Mutex>()
    private val pdfPageCountCache = ConcurrentHashMap<String, Int>()
    private val sessionSummaryCache = ConcurrentHashMap<Long, Pair<Long, JSONObject>>()

    fun attachQueue(queue: LanImportQueue?) {
        this.queue = queue
    }

    fun queueTasks(): List<LanImportTaskDto> = queue?.snapshotTasks().orEmpty()

    fun enqueuePaste(rawText: String, method: String?): LanImportMutationOutcome {
        val validation = LanImportUploadValidator.validatePaste(rawText)
        if (validation is LanImportUploadValidator.Result.Invalid) {
            return LanImportMutationOutcome.Invalid(validation.status, validation.code, validation.message)
        }
        val queue = queue ?: return LanImportMutationOutcome.Invalid(
            503,
            "IMPORT_QUEUE_UNAVAILABLE",
            "导入队列尚未就绪，请先在手机端打开临题后重试",
        )
        val importMethod = parseImportMethod(method)
            ?: return LanImportMutationOutcome.Invalid(400, "INVALID_METHOD", "导入方式无效")
        val taskId = queue.enqueuePaste(rawText.orEmpty(), importMethod)
            ?: return LanImportMutationOutcome.Invalid(
                429,
                "IMPORT_QUEUE_FULL",
                "当前导入任务较多或队列暂不可用，请稍后重试",
            )
        return LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("taskId", taskId)
                .put("fileName", "文本粘贴导入")
                .put("method", importMethod.storageValue),
        )
    }

    fun enqueueUpload(
        fileName: String?,
        mimeType: String?,
        bytes: ByteArray,
        method: String?,
    ): LanImportMutationOutcome {
        val validation = LanImportUploadValidator.validateUpload(fileName, mimeType, bytes)
        if (validation is LanImportUploadValidator.Result.Invalid) {
            return LanImportMutationOutcome.Invalid(validation.status, validation.code, validation.message)
        }
        val valid = validation as LanImportUploadValidator.Result.Valid
        val queue = queue ?: return LanImportMutationOutcome.Invalid(
            503,
            "IMPORT_QUEUE_UNAVAILABLE",
            "导入队列尚未就绪，请先在手机端打开临题后重试",
        )
        val importMethod = parseImportMethod(method)
            ?: return LanImportMutationOutcome.Invalid(400, "INVALID_METHOD", "导入方式无效")
        val taskId = queue.enqueueUploadedFile(
            fileName = valid.safeFileName,
            mimeType = mimeType,
            bytes = bytes,
            method = importMethod,
        ) ?: return LanImportMutationOutcome.Invalid(
            429,
            "IMPORT_QUEUE_FULL",
            "当前导入任务较多或队列暂不可用，请稍后重试",
        )
        return LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("taskId", taskId)
                .put("fileName", valid.safeFileName)
                .put("kind", valid.kind.storageValue)
                .put("method", importMethod.storageValue),
        )
    }

    suspend fun listSessions(): JSONObject {
        val pending = withContext(Dispatchers.IO) { repository.pendingImportReviews.first() }
        val sessions = JSONArray()
        for (job in pending.sortedWith(compareByDescending<ImportJob> { it.createdAt }.thenByDescending { it.id })) {
            val revision = repository.getImportReviewDraftRevision(job.id) ?: job.createdAt
            val cached = sessionSummaryCache[job.id]
            if (cached != null && cached.first == revision) {
                sessions.put(cached.second)
                continue
            }
            val snapshot = repository.getImportReviewDraft(job.id)
            if (snapshot == null) {
                val corrupt = JSONObject()
                    .put("id", job.id)
                    .put("fileName", job.fileName)
                    .put("kind", job.kind)
                    .put("method", job.method.storageValue)
                    .put("status", job.status.name)
                    .put("createdAt", job.createdAt)
                    .put("revision", revision)
                    .put("corrupt", true)
                    .put("draftCount", 0)
                    .put("pendingCount", 0)
                    .put("recognizedCount", job.recognizedCount)
                sessionSummaryCache[job.id] = revision to corrupt
                sessions.put(corrupt)
            } else {
                val summary = encodeSessionSummary(job, snapshot, revision)
                sessionSummaryCache[job.id] = revision to summary
                sessions.put(summary)
            }
        }
        val pendingIds = pending.mapTo(HashSet()) { it.id }
        sessionSummaryCache.keys.removeAll { it !in pendingIds }
        return JSONObject()
            .put("sessions", sessions)
            .put("total", sessions.length())
            .put("serverTime", clock())
    }

    suspend fun getSession(jobId: Long): JSONObject? {
        val job = repository.getImportJob(jobId) ?: return null
        if (job.status != ImportStatus.REVIEW) return null
        val snapshot = repository.getImportReviewDraft(jobId) ?: return null
        val revision = repository.getImportReviewDraftRevision(jobId) ?: job.createdAt
        return encodeSessionDetail(job, snapshot, revision)
    }

    suspend fun updateTarget(
        jobId: Long,
        baseRevision: Long,
        bankId: Long?,
        chapterId: Long?,
        newBankName: String?,
    ): LanImportMutationOutcome = mutateSession(jobId, baseRevision) { job, snapshot, revision ->
        if (bankId != null && repository.getBank(bankId) == null) {
            return@mutateSession LanImportMutationOutcome.Invalid(404, "BANK_NOT_FOUND", "目标题库不存在")
        }
        if (chapterId != null) {
            if (bankId == null) {
                return@mutateSession LanImportMutationOutcome.Invalid(400, "INVALID_CHAPTER", "新建题库不能指定已有章节")
            }
            val chapters = repository.getChapters(bankId)
            if (chapters.none { it.id == chapterId }) {
                return@mutateSession LanImportMutationOutcome.Invalid(400, "INVALID_CHAPTER", "目标章节不属于该题库")
            }
        }
        val trimmedName = newBankName?.trim().orEmpty().take(80)
        if (bankId == null && trimmedName.isBlank() && snapshot.newBankName.isBlank()) {
            return@mutateSession LanImportMutationOutcome.Invalid(400, "MISSING_TARGET", "请选择目标题库或填写新题库名称")
        }
        val nextSnapshot = snapshot.copy(
            targetBankId = bankId,
            targetChapterId = chapterId,
            newBankName = if (bankId == null) trimmedName.ifBlank { snapshot.newBankName } else "",
        )
        saveSnapshot(job, nextSnapshot, revision)
    }

    suspend fun updateDraft(
        jobId: Long,
        index: Int,
        baseRevision: Long,
        patch: JSONObject,
    ): LanImportMutationOutcome = mutateSession(jobId, baseRevision) { job, snapshot, revision ->
        if (index !in snapshot.drafts.indices) {
            return@mutateSession LanImportMutationOutcome.Invalid(404, "DRAFT_NOT_FOUND", "草稿不存在")
        }
        val existing = snapshot.drafts[index]
        val parsed = parseDraftPatch(existing, patch)
        val updated = when (parsed) {
            is DraftPatchResult.Invalid -> return@mutateSession LanImportMutationOutcome.Invalid(
                parsed.status,
                parsed.code,
                parsed.message,
            )
            is DraftPatchResult.Valid -> parsed.draft
        }
        val validation = DraftValidator.validate(updated)
        val mergedReasons = DraftValidator.mergeReasons(updated.reviewReasons, validation)
        val nextDraft = updated.copy(
            needsReview = if (validation.reasons.isEmpty()) {
                existing.needsReview
            } else {
                true
            },
            reviewReasons = if (validation.reasons.isEmpty()) {
                updated.reviewReasons.filterNot(DraftValidator::isOwnedReason)
            } else {
                mergedReasons
            },
        )
        val nextSnapshot = snapshot.copy(
            drafts = snapshot.drafts.toMutableList().also { it[index] = nextDraft },
        )
        saveSnapshot(job, nextSnapshot, revision)
    }

    suspend fun confirmDrafts(
        jobId: Long,
        baseRevision: Long,
        indices: List<Int>?,
        bankId: Long?,
        chapterId: Long?,
        newBankName: String?,
    ): LanImportMutationOutcome = mutateSession(jobId, baseRevision) { job, snapshot, revision ->
        val targetBankId = bankId ?: snapshot.targetBankId
        val targetChapterId = if (bankId != null && chapterId != null) {
            chapterId
        } else if (targetBankId == snapshot.targetBankId) {
            snapshot.targetChapterId
        } else {
            null
        }
        val targetNewBankName = newBankName?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot.newBankName.trim()
        if (targetBankId != null) {
            if (repository.getBank(targetBankId) == null) {
                return@mutateSession LanImportMutationOutcome.Invalid(404, "BANK_NOT_FOUND", "目标题库不存在")
            }
            if (targetChapterId != null && repository.getChapters(targetBankId).none { it.id == targetChapterId }) {
                return@mutateSession LanImportMutationOutcome.Invalid(400, "INVALID_CHAPTER", "目标章节不属于该题库")
            }
        } else if (targetNewBankName.isBlank()) {
            return@mutateSession LanImportMutationOutcome.Invalid(400, "MISSING_TARGET", "请选择目标题库或填写新题库名称")
        }

        val explicitSelection = indices != null
        val candidateIndices = if (indices != null) {
            indices.distinct().sorted()
        } else {
            snapshot.drafts.indices.toList()
        }
        if (explicitSelection && candidateIndices.isEmpty()) {
            return@mutateSession LanImportMutationOutcome.Invalid(400, "EMPTY_SELECTION", "请选择要确认的草稿")
        }
        if (candidateIndices.any { it !in snapshot.drafts.indices }) {
            return@mutateSession LanImportMutationOutcome.Invalid(404, "DRAFT_NOT_FOUND", "所选草稿不存在")
        }

        val strict = snapshot.isSplitFile || snapshot.requiresValidAnswers
        val validIndices = ArrayList<Int>()
        candidateIndices.forEach { i ->
            val draft = snapshot.drafts[i]
            val hasSplitProblem = i in snapshot.splitProblems
            val validatorOk = DraftValidator.validate(draft).reasons.isEmpty()
            val allowed = !hasSplitProblem && validatorOk && (
                explicitSelection || (!strict && (!draft.needsReview || draft.reviewReasons.isEmpty())) ||
                    (strict && !draft.needsReview)
                )
            if (allowed) validIndices += i
        }
        if (validIndices.isEmpty()) {
            return@mutateSession LanImportMutationOutcome.Invalid(
                422,
                "NO_VALID_DRAFTS",
                if (explicitSelection) {
                    "所选草稿仍有待修正内容，修复后再确认入库"
                } else {
                    "没有可直接确认的草稿，请逐题检查修正后再确认"
                },
            )
        }
        val draftsToConfirm = validIndices.map { i ->
            snapshot.drafts[i].copy(needsReview = false, reviewReasons = emptyList())
        }
        val target = ConfirmTarget(
            bankId = targetBankId,
            newBankName = if (targetBankId == null) targetNewBankName else "",
            chapterId = targetChapterId,
        )
        val result = confirmImportUseCase.execute(
            drafts = draftsToConfirm,
            target = target,
            sourceFileName = job.fileName,
            importJobId = null,
            now = clock(),
            onlyValidAnswers = false,
        )
        if (result is ConfirmImportResult.Failure) {
            return@mutateSession LanImportMutationOutcome.Invalid(422, "CONFIRM_FAILED", result.message)
        }
        val confirmed = result as ConfirmImportResult.Success
        val remainingSnapshot = removeDrafts(snapshot, validIndices.toSet())
        val remainingCount: Int
        if (remainingSnapshot.drafts.isEmpty()) {
            val deleted = repository.deletePendingImportReview(jobId)
            deletePreviewFiles(deleted)
            remainingCount = 0
        } else {
            remainingCount = remainingSnapshot.drafts.size
            val nextRevision = nextRevision(revision)
            repository.saveImportReviewDraft(jobId, remainingSnapshot, nextRevision)
        }
        val importedQuestions = encodeQuestions(
            repository.getQuestionsByIds(confirmed.value.questionIds),
        )
        LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("confirmedCount", draftsToConfirm.size)
                .put("skippedCount", candidateIndices.size - validIndices.size)
                .put("questionIds", encodeLongArray(confirmed.value.questionIds))
                .put("questions", importedQuestions)
                .put("bankId", confirmed.value.bankId)
                .put("remainingCount", remainingCount)
                .put(
                    "session",
                    if (remainingCount > 0) {
                        encodeSessionDetail(
                            job.copy(
                                targetBankId = confirmed.value.bankId,
                                recognizedCount = remainingCount,
                            ),
                            remainingSnapshot,
                            repository.getImportReviewDraftRevision(jobId) ?: nextRevision(revision),
                        )
                    } else {
                        JSONObject.NULL
                    },
                ),
        )
    }

    suspend fun skipDraft(
        jobId: Long,
        index: Int,
        baseRevision: Long,
    ): LanImportMutationOutcome = mutateSession(jobId, baseRevision) { job, snapshot, revision ->
        if (index !in snapshot.drafts.indices) {
            return@mutateSession LanImportMutationOutcome.Invalid(404, "DRAFT_NOT_FOUND", "草稿不存在")
        }
        val remaining = removeDrafts(snapshot, setOf(index))
        if (remaining.drafts.isEmpty()) {
            val deleted = repository.deletePendingImportReview(jobId)
            deletePreviewFiles(deleted)
            return@mutateSession LanImportMutationOutcome.Success(
                JSONObject()
                    .put("ok", true)
                    .put("remainingCount", 0)
                    .put("session", JSONObject.NULL),
            )
        }
        val nextRevision = nextRevision(revision)
        repository.saveImportReviewDraft(jobId, remaining, nextRevision)
        queue?.notifyExternalReviewChanged(jobId)
        LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("remainingCount", remaining.drafts.size)
                .put("session", encodeSessionDetail(job, remaining, nextRevision)),
        )
    }

    suspend fun skipDuplicates(
        jobId: Long,
        baseRevision: Long,
    ): LanImportMutationOutcome = mutateSession(jobId, baseRevision) { job, snapshot, revision ->
        val duplicates = findDuplicates(snapshot)
        if (duplicates.duplicateIndices.isEmpty()) {
            return@mutateSession LanImportMutationOutcome.Success(
                JSONObject()
                    .put("ok", true)
                    .put("removedCount", 0)
                    .put("session", encodeSessionDetail(job, snapshot, revision)),
            )
        }
        val remaining = removeDrafts(snapshot, duplicates.duplicateIndices)
        if (remaining.drafts.isEmpty()) {
            val deleted = repository.deletePendingImportReview(jobId)
            deletePreviewFiles(deleted)
            return@mutateSession LanImportMutationOutcome.Success(
                JSONObject()
                    .put("ok", true)
                    .put("removedCount", duplicates.duplicateCount)
                    .put("remainingCount", 0)
                    .put("session", JSONObject.NULL),
            )
        }
        val nextRevision = nextRevision(revision)
        repository.saveImportReviewDraft(jobId, remaining, nextRevision)
        queue?.notifyExternalReviewChanged(jobId)
        LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("removedCount", duplicates.duplicateCount)
                .put("remainingCount", remaining.drafts.size)
                .put("session", encodeSessionDetail(job, remaining, nextRevision)),
        )
    }

    suspend fun deleteSession(jobId: Long): Boolean {
        val deleted = repository.deletePendingImportReview(jobId) ?: return false
        deletePreviewFiles(deleted)
        queue?.notifyExternalReviewChanged(jobId)
        return true
    }

    suspend fun previewPage(jobId: Long, page: Int): LanImportPreviewBytes? {
        if (page < 1) return null
        val job = repository.getImportJob(jobId) ?: return null
        if (job.status != ImportStatus.REVIEW) return null
        val snapshot = repository.getImportReviewDraft(jobId) ?: return null
        val pdfPath = snapshot.pdfPreviewPath
        if (pdfPath != null) {
            val file = resolveAllowedFile(pdfPath) ?: return null
            if (!file.isFile) return null
            val pageCount = withContext(Dispatchers.IO) { PdfPageSubsetExtractor.pageCount(file) } ?: return null
            if (page > pageCount) return null
            val bytes = withContext(Dispatchers.IO) {
                PdfPageRenderer.renderPageToJpeg(file, page - 1)
            } ?: return null
            return LanImportPreviewBytes(bytes = bytes, contentType = "image/jpeg")
        }
        val imagePaths = snapshot.originalPreviewPaths.ifEmpty { listOfNotNull(snapshot.originalPreviewPath) }
        val path = imagePaths.getOrNull(page - 1) ?: return null
        val file = resolveAllowedFile(path) ?: return null
        if (!file.isFile || file.length() > LanImportUploadValidator.MAX_UPLOAD_BYTES) return null
        val bytes = withContext(Dispatchers.IO) { file.readBytes() }
        val contentType = if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) {
            "image/png"
        } else {
            "image/jpeg"
        }
        return LanImportPreviewBytes(bytes = bytes, contentType = contentType)
    }

    suspend fun previewInfo(jobId: Long): LanImportPreviewInfo? {
        val job = repository.getImportJob(jobId) ?: return null
        if (job.status != ImportStatus.REVIEW) return null
        val snapshot = repository.getImportReviewDraft(jobId) ?: return null
        return buildPreviewInfo(jobId, snapshot)
    }

    suspend fun getQuestionEdit(questionId: Long): JSONObject? {
        val question = repository.getQuestion(questionId) ?: return null
        return encodeEditableQuestion(question)
    }

    suspend fun saveQuestionEdit(
        questionId: Long,
        body: JSONObject,
    ): LanImportMutationOutcome {
        val question = repository.getQuestion(questionId)
            ?: return LanImportMutationOutcome.NotFound("QUESTION_NOT_FOUND", "题目不存在")
        val parsed = parseQuestionPatch(question, body)
        if (parsed is QuestionPatchResult.Invalid) {
            return LanImportMutationOutcome.Invalid(parsed.status, parsed.code, parsed.message)
        }
        val updated = (parsed as QuestionPatchResult.Valid).question
        if (updated.chapterId != null && repository.getChapters(updated.bankId).none { it.id == updated.chapterId }) {
            return LanImportMutationOutcome.Invalid(400, "INVALID_CHAPTER", "章节不存在或不属于该题库")
        }
        val validation = DraftValidator.validate(
            DraftQuestion(
                sourceNumber = updated.sourceNumber,
                type = updated.type,
                explicitType = updated.type,
                stem = updated.stem,
                options = updated.options,
                answer = updated.answer,
                acceptedAnswers = updated.acceptedAnswers,
            ),
        )
        if (validation.reasons.isNotEmpty()) {
            return LanImportMutationOutcome.Invalid(422, "INVALID_QUESTION", validation.reasons.joinToString("；"))
        }
        val saved = updated.copy(updatedAt = clock())
        repository.saveQuestion(saved)
        return LanImportMutationOutcome.Success(encodeEditableQuestion(saved))
    }

    suspend fun recentImportedQuestions(limit: Int): JSONArray {
        val questions = repository.getRecentQuestions(limit.coerceIn(1, 50))
        return encodeQuestions(questions)
    }

    private suspend fun encodeSessionDetail(
        job: ImportJob,
        snapshot: ImportReviewSnapshot,
        revision: Long,
    ): JSONObject {
        val duplicates = findDuplicates(snapshot)
        val blocking = computeBlocking(snapshot)
        val preview = buildPreviewInfo(job.id, snapshot)
        val drafts = JSONArray()
        snapshot.drafts.forEachIndexed { index, draft ->
            val dup = duplicates.matches[index]
            drafts.put(
                encodeDraft(
                    draft = draft,
                    index = index,
                    sourcePage = snapshot.sourcePages[index],
                    duplicate = dup,
                    blockingReason = blocking[index],
                ),
            )
        }
        val warnings = JSONArray()
        snapshot.warnings.forEach { warnings.put(it) }
        val failures = JSONArray()
        snapshot.aiFailures.forEach { failure ->
            failures.put(
                JSONObject()
                    .put("kind", failure.kind.name)
                    .put("batchNumber", failure.batchNumber ?: JSONObject.NULL)
                    .put("itemNumber", failure.itemNumber ?: JSONObject.NULL)
                    .put("pageNumber", failure.pageNumber ?: JSONObject.NULL)
                    .put("reason", failure.reason),
            )
        }
        val duplicateSummary = JSONObject()
            .put("total", duplicates.duplicateCount)
            .put("existingInBank", duplicates.existingInBankCount)
            .put("inBatch", duplicates.inBatchCount)
            .put(
                "indices",
                JSONArray().also { array -> duplicates.duplicateIndices.sorted().forEach { array.put(it) } },
            )
        return JSONObject()
            .put("id", job.id)
            .put("fileName", job.fileName)
            .put("kind", snapshot.kind?.storageValue ?: job.kind)
            .put("method", snapshot.method.storageValue)
            .put("status", job.status.name)
            .put("revision", revision)
            .put("recognizedCount", snapshot.drafts.size)
            .put("pendingCount", snapshot.drafts.count { it.needsReview })
            .put("confirmedCount", snapshot.drafts.count { !it.needsReview })
            .put("blockingCount", blocking.size)
            .put("failedCount", snapshot.failedCount)
            .put("createdAt", job.createdAt)
            .put("targetBankId", snapshot.targetBankId ?: JSONObject.NULL)
            .put("targetChapterId", snapshot.targetChapterId ?: JSONObject.NULL)
            .put("newBankName", snapshot.newBankName)
            .put("isSplitFile", snapshot.isSplitFile)
            .put("answerFileName", snapshot.answerFileName)
            .put("requiresValidAnswers", snapshot.requiresValidAnswers)
            .put("ocrSource", snapshot.ocrSourceName ?: JSONObject.NULL)
            .put("warnings", warnings)
            .put("aiFailures", failures)
            .put("aiTruncated", snapshot.aiTruncated)
            .put("duplicates", duplicateSummary)
            .put("drafts", drafts)
            .put("preview", preview.toJson())
            .put("serverTime", clock())
    }

    private fun encodeSessionSummary(
        job: ImportJob,
        snapshot: ImportReviewSnapshot,
        revision: Long,
    ): JSONObject {
        val blocking = computeBlocking(snapshot)
        val preview = buildPreviewInfo(job.id, snapshot)
        return JSONObject()
            .put("id", job.id)
            .put("fileName", snapshot.fileName.ifBlank { job.fileName })
            .put("kind", snapshot.kind?.storageValue ?: job.kind)
            .put("method", snapshot.method.storageValue)
            .put("status", job.status.name)
            .put("createdAt", job.createdAt)
            .put("revision", revision)
            .put("draftCount", snapshot.drafts.size)
            .put("recognizedCount", snapshot.drafts.size)
            .put("pendingCount", snapshot.drafts.count { it.needsReview })
            .put("confirmedCount", snapshot.drafts.count { !it.needsReview })
            .put("blockingCount", blocking.size)
            .put("failedCount", snapshot.failedCount)
            .put("targetBankId", snapshot.targetBankId ?: JSONObject.NULL)
            .put("newBankName", snapshot.newBankName)
            .put("ocrSource", snapshot.ocrSourceName ?: JSONObject.NULL)
            .put("warningsCount", snapshot.warnings.size)
            .put("hasPreview", preview.pageCount > 0)
            .put("previewType", preview.type)
            .put("previewPageCount", preview.pageCount)
    }

    private fun buildPreviewInfo(jobId: Long, snapshot: ImportReviewSnapshot): LanImportPreviewInfo {
        val pdfPath = snapshot.pdfPreviewPath
        if (pdfPath != null) {
            val file = resolveAllowedFile(pdfPath)
            val count = if (file != null && file.isFile) {
                val cacheKey = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
                pdfPageCountCache.getOrPut(cacheKey) {
                    runCatching { PdfPageSubsetExtractor.pageCount(file) }.getOrNull() ?: 0
                }
            } else {
                0
            }
            return LanImportPreviewInfo(
                type = "pdf",
                pageCount = count,
                pages = (1..count).map { page ->
                    LanImportPreviewPage(page, "/api/import/sessions/$jobId/preview/$page")
                },
            )
        }
        val imagePaths = snapshot.originalPreviewPaths.ifEmpty { listOfNotNull(snapshot.originalPreviewPath) }
            .filter { resolveAllowedFile(it)?.isFile == true }
        return LanImportPreviewInfo(
            type = if (imagePaths.isEmpty()) "none" else "image",
            pageCount = imagePaths.size,
            pages = imagePaths.mapIndexed { index, _ ->
                LanImportPreviewPage(index + 1, "/api/import/sessions/$jobId/preview/${index + 1}")
            },
        )
    }

    private fun encodeDraft(
        draft: DraftQuestion,
        index: Int,
        sourcePage: Int?,
        duplicate: com.xjb.linti.domain.DuplicateMatch?,
        blockingReason: String?,
    ): JSONObject {
        val reasons = JSONArray()
        draft.reviewReasons.forEach { reasons.put(it) }
        val images = JSONArray()
        draft.images.forEach { image ->
            images.put(
                JSONObject()
                    .put("fileName", image.fileName)
                    .put("url", "/api/images/${image.fileName}")
                    .put("width", image.width)
                    .put("height", image.height),
            )
        }
        return JSONObject()
            .put("index", index)
            .put("sourceNumber", draft.sourceNumber)
            .put("type", draft.type.name)
            .put("explicitType", draft.explicitType?.name ?: JSONObject.NULL)
            .put("stem", draft.stem)
            .put("options", encodeOptions(draft.options))
            .put("answer", draft.answer)
            .put("acceptedAnswers", encodeAcceptedAnswers(draft.acceptedAnswers))
            .put("explanation", draft.explanation)
            .put("tags", draft.tags ?: JSONObject.NULL)
            .put("knowledgePoint", draft.knowledgePoint ?: JSONObject.NULL)
            .put("confidence", draft.confidence)
            .put("needsReview", draft.needsReview)
            .put("reviewReasons", reasons)
            .put("sourceFileName", draft.sourceFileName)
            .put("rawSnippet", draft.rawSnippet ?: JSONObject.NULL)
            .put("images", images)
            .put("draftGroupKey", draft.draftGroupKey ?: JSONObject.NULL)
            .put("groupType", draft.groupType?.name ?: JSONObject.NULL)
            .put("sharedStem", draft.sharedStem ?: JSONObject.NULL)
            .put("sharedOptions", encodeOptions(draft.sharedOptions))
            .put("groupOrder", draft.groupOrder)
            .put("sourcePage", sourcePage ?: JSONObject.NULL)
            .put("blockingReason", blockingReason ?: JSONObject.NULL)
            .put(
                "duplicate",
                duplicate?.let {
                    JSONObject()
                        .put("reason", it.reason.name)
                        .put("similarity", it.similarity)
                        .put("matchedStem", it.matchedStem ?: JSONObject.NULL)
                        .put("matchedIndex", it.matchedIndex ?: JSONObject.NULL)
                } ?: JSONObject.NULL,
            )
    }

    private fun encodeEditableQuestion(question: Question): JSONObject {
        val reasons = JSONArray()
        question.reviewReasons.forEach { reasons.put(it) }
        return JSONObject()
            .put("id", question.id)
            .put("bankId", question.bankId)
            .put("sourceNumber", question.sourceNumber)
            .put("type", question.type.name)
            .put("stem", question.stem)
            .put("options", encodeOptions(question.options))
            .put("answer", question.answer)
            .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
            .put("explanation", question.explanation)
            .put("tags", question.tags ?: JSONObject.NULL)
            .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
            .put("chapterId", question.chapterId ?: JSONObject.NULL)
            .put("needsReview", question.needsReview)
            .put("reviewReasons", reasons)
            .put("sourceFileName", question.sourceFileName)
            .put("images", encodeImages(question.images))
    }

    private suspend fun encodeQuestions(questions: List<Question>): JSONArray {
        val array = JSONArray()
        if (questions.isEmpty()) return array
        val bankNames = repository.getBanks().associate { it.id to it.name }
        questions.forEach { question ->
            array.put(
                JSONObject()
                    .put("id", question.id)
                    .put("bankId", question.bankId)
                    .put("bankName", bankNames[question.bankId].orEmpty())
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("stem", question.stem)
                    .put("needsReview", question.needsReview)
                    .put("createdAt", question.createdAt)
                    .put("updatedAt", question.updatedAt),
            )
        }
        return array
    }

    private fun encodeLongArray(ids: List<Long>): JSONArray = JSONArray().also { array ->
        ids.forEach { array.put(it) }
    }

    private suspend fun findDuplicates(snapshot: ImportReviewSnapshot): DuplicateDetectionResult {
        val stems = snapshot.targetBankId?.let { bankId ->
            runCatching { repository.questionStemsForBank(bankId) }.getOrDefault(emptyList())
        } ?: emptyList()
        return withContext(Dispatchers.Default) {
            QuestionDeduplicator.findDuplicates(snapshot.drafts, stems)
        }
    }

    private fun computeBlocking(snapshot: ImportReviewSnapshot): Map<Int, String> {
        val strict = snapshot.isSplitFile || snapshot.requiresValidAnswers
        val map = LinkedHashMap<Int, String>()
        snapshot.drafts.forEachIndexed { index, draft ->
            val reasons = DraftValidator.validate(draft).reasons.toMutableList()
            snapshot.splitProblems[index]?.let { problem -> reasons += problem.reason() }
            if (strict && draft.needsReview && reasons.isEmpty()) {
                reasons += draft.reviewReasons.firstOrNull() ?: "需要核对后才能入库"
            }
            reasons.firstOrNull()?.let { map[index] = it }
        }
        return map
    }

    private suspend fun mutateSession(
        jobId: Long,
        baseRevision: Long,
        block: suspend (ImportJob, ImportReviewSnapshot, Long) -> LanImportMutationOutcome,
    ): LanImportMutationOutcome {
        if (baseRevision < 0L) {
            return LanImportMutationOutcome.Invalid(400, "INVALID_REVISION", "baseRevision 参数无效")
        }
        val mutex = jobLocks.computeIfAbsent(jobId) { Mutex() }
        return mutex.withLock {
            val job = repository.getImportJob(jobId)
                ?: return@withLock LanImportMutationOutcome.NotFound("IMPORT_NOT_FOUND", "待校对会话不存在")
            if (job.status != ImportStatus.REVIEW) {
                return@withLock LanImportMutationOutcome.NotFound("IMPORT_NOT_PENDING", "该导入不是待校对状态")
            }
            val snapshot = repository.getImportReviewDraft(jobId)
                ?: return@withLock LanImportMutationOutcome.NotFound("IMPORT_DRAFT_MISSING", "校对草稿不存在或已损坏")
            val currentRevision = repository.getImportReviewDraftRevision(jobId) ?: job.createdAt
            if (baseRevision != currentRevision) {
                return@withLock LanImportMutationOutcome.Conflict(
                    encodeSessionDetail(job, snapshot, currentRevision),
                )
            }
            val outcome = block(job, snapshot, currentRevision)
            if (outcome is LanImportMutationOutcome.Success) {
                queue?.notifyExternalReviewChanged(jobId)
            }
            outcome
        }
    }

    private suspend fun saveSnapshot(
        job: ImportJob,
        snapshot: ImportReviewSnapshot,
        baseRevision: Long,
    ): LanImportMutationOutcome {
        val nextRevision = nextRevision(baseRevision)
        repository.saveImportReviewDraft(job.id, snapshot, nextRevision)
        return LanImportMutationOutcome.Success(
            JSONObject()
                .put("ok", true)
                .put("session", encodeSessionDetail(job, snapshot, nextRevision)),
        )
    }

    private fun nextRevision(baseRevision: Long): Long = max(clock(), baseRevision + 1)

    private fun removeDrafts(candidate: ImportReviewSnapshot, removed: Set<Int>): ImportReviewSnapshot {
        val kept = candidate.drafts.withIndex().filter { it.index !in removed }
        val indexMap = kept.withIndex().associate { (newIndex, entry) -> entry.index to newIndex }
        val newDrafts = kept.map { it.value }
        val newSplit = candidate.splitProblems.mapNotNull { (old, problem) ->
            indexMap[old]?.let { it to problem }
        }.toMap()
        val newPages = candidate.sourcePages.mapNotNull { (old, page) ->
            indexMap[old]?.let { it to page }
        }.toMap()
        return candidate.copy(
            drafts = newDrafts,
            splitProblems = newSplit,
            sourcePages = newPages,
        )
    }

    private fun resolveAllowedFile(rawPath: String): File? {
        if (rawPath.isBlank() || allowedPreviewRoots.isEmpty()) return null
        val file = File(rawPath)
        if (!file.isAbsolute) return null
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return null
        val allowed = allowedPreviewRoots.mapNotNull { root ->
            runCatching { root.canonicalFile }.getOrNull()
        }
        val inside = allowed.any { root ->
            canonical == root || canonical.path.startsWith(root.path + File.separator)
        }
        return if (inside) canonical else null
    }

    private fun deletePreviewFiles(snapshot: ImportReviewSnapshot?) {
        snapshot ?: return
        val paths = buildList {
            snapshot.originalPreviewPath?.takeIf { it.isNotBlank() }?.let(::add)
            addAll(snapshot.originalPreviewPaths)
            snapshot.pdfPreviewPath?.takeIf { it.isNotBlank() }?.let(::add)
        }.distinct()
        paths.forEach { path ->
            val file = resolveAllowedFile(path) ?: return@forEach
            runCatching { file.delete() }
        }
    }

    private fun parseImportMethod(raw: String?): com.xjb.linti.domain.ImportMethod? {
        val normalized = raw?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return com.xjb.linti.domain.ImportMethod.LOCAL_ONLY
        return when (normalized) {
            "LOCAL", "LOCAL_ONLY" -> com.xjb.linti.domain.ImportMethod.LOCAL_ONLY
            "AI", "AI_ONLY" -> com.xjb.linti.domain.ImportMethod.AI_ONLY
            else -> null
        }
    }

    private sealed interface DraftPatchResult {
        data class Valid(val draft: DraftQuestion) : DraftPatchResult
        data class Invalid(val status: Int, val code: String, val message: String) : DraftPatchResult
    }

    private fun parseDraftPatch(existing: DraftQuestion, patch: JSONObject): DraftPatchResult {
        fun stringField(key: String, maxLength: Int, allowBlank: Boolean = true): Any? {
            if (!patch.has(key) || patch.isNull(key)) return null
            val value = patch.opt(key) as? String
                ?: return DraftPatchResult.Invalid(400, "INVALID_PARAM", "$key 必须为字符串")
            if (!allowBlank && value.isBlank()) {
                return DraftPatchResult.Invalid(400, "INVALID_PARAM", "$key 不能为空")
            }
            if (value.length > maxLength) {
                return DraftPatchResult.Invalid(400, "INVALID_PARAM", "$key 过长（最多 $maxLength 字）")
            }
            return value
        }

        val stem = stringField("stem", 20_000, allowBlank = false)
        if (stem is DraftPatchResult.Invalid) return stem
        val answer = stringField("answer", 5_000)
        if (answer is DraftPatchResult.Invalid) return answer
        val explanation = stringField("explanation", 50_000)
        if (explanation is DraftPatchResult.Invalid) return explanation
        val tags = stringField("tags", 500)
        if (tags is DraftPatchResult.Invalid) return tags
        val knowledgePoint = stringField("knowledgePoint", 500)
        if (knowledgePoint is DraftPatchResult.Invalid) return knowledgePoint
        val sharedStem = stringField("sharedStem", 20_000)
        if (sharedStem is DraftPatchResult.Invalid) return sharedStem
        val sourceNumber = stringField("sourceNumber", 40, allowBlank = true)
        if (sourceNumber is DraftPatchResult.Invalid) return sourceNumber

        var type = existing.type
        if (patch.has("type") && !patch.isNull("type")) {
            val rawType = (patch.opt("type") as? String)?.trim()?.uppercase(Locale.ROOT)
                ?: return DraftPatchResult.Invalid(400, "INVALID_TYPE", "题型无效")
            type = QuestionType.entries.firstOrNull { it.name == rawType }
                ?: return DraftPatchResult.Invalid(400, "INVALID_TYPE", "未知题型：$rawType")
        }
        val options = if (patch.has("options") && !patch.isNull("options")) {
            parseOptionsPatch(patch.optJSONArray("options"), "options")
                ?: return DraftPatchResult.Invalid(400, "INVALID_OPTIONS", "选项格式无效")
        } else {
            existing.options
        }
        val sharedOptions = if (patch.has("sharedOptions") && !patch.isNull("sharedOptions")) {
            parseOptionsPatch(patch.optJSONArray("sharedOptions"), "sharedOptions")
                ?: return DraftPatchResult.Invalid(400, "INVALID_OPTIONS", "共用选项格式无效")
        } else {
            existing.sharedOptions
        }
        val acceptedAnswers = if (patch.has("acceptedAnswers") && !patch.isNull("acceptedAnswers")) {
            parseAcceptedAnswersPatch(patch.optJSONArray("acceptedAnswers"))
                ?: return DraftPatchResult.Invalid(400, "INVALID_ACCEPTED_ANSWERS", "可接受答案格式无效")
        } else {
            existing.acceptedAnswers
        }
        var groupType = existing.groupType
        if (patch.has("groupType")) {
            if (patch.isNull("groupType")) {
                groupType = null
            } else {
                val rawGroupType = (patch.opt("groupType") as? String)?.trim()?.uppercase(Locale.ROOT)
                    ?: return DraftPatchResult.Invalid(400, "INVALID_GROUP_TYPE", "题组类型无效")
                groupType = QuestionGroupType.entries.firstOrNull { it.name == rawGroupType }
                    ?: return DraftPatchResult.Invalid(400, "INVALID_GROUP_TYPE", "未知题组类型")
            }
        }
        val next = existing.copy(
            sourceNumber = (sourceNumber as? String) ?: existing.sourceNumber,
            type = type,
            stem = (stem as? String) ?: existing.stem,
            options = options,
            answer = (answer as? String) ?: existing.answer,
            acceptedAnswers = acceptedAnswers,
            explanation = (explanation as? String) ?: existing.explanation,
            tags = if (patch.has("tags")) tags as? String else existing.tags,
            knowledgePoint = if (patch.has("knowledgePoint")) knowledgePoint as? String else existing.knowledgePoint,
            sharedStem = if (patch.has("sharedStem")) sharedStem as? String else existing.sharedStem,
            sharedOptions = if (patch.has("sharedOptions")) sharedOptions else existing.sharedOptions,
            groupType = groupType,
        )
        return DraftPatchResult.Valid(next)
    }

    private fun parseOptionsPatch(array: JSONArray?, field: String): List<QuestionOption>? {
        if (array == null || array.length() > 12) return null
        val options = ArrayList<QuestionOption>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: return null
            val label = (obj.opt("label") as? String)?.trim().orEmpty()
            val text = (obj.opt("text") as? String)?.trim().orEmpty()
            if (label.isEmpty() || label.length > 3 || text.length > 2_000) return null
            options += QuestionOption(label = label, text = text)
        }
        return options
    }

    private fun parseAcceptedAnswersPatch(array: JSONArray?): List<List<String>>? {
        if (array == null || array.length() > 8) return null
        val groups = ArrayList<List<String>>(array.length())
        for (i in 0 until array.length()) {
            val inner = array.optJSONArray(i) ?: return null
            if (inner.length() > 20) return null
            val values = ArrayList<String>(inner.length())
            for (j in 0 until inner.length()) {
                val raw = inner.opt(j) as? String ?: return null
                if (raw.length > 500) return null
                values += raw
            }
            groups += values
        }
        return groups
    }

    private sealed interface QuestionPatchResult {
        data class Valid(val question: Question) : QuestionPatchResult
        data class Invalid(val status: Int, val code: String, val message: String) : QuestionPatchResult
    }

    private fun parseQuestionPatch(question: Question, body: JSONObject): QuestionPatchResult {
        fun stringField(key: String, maxLength: Int, allowBlank: Boolean = true): Any? {
            if (!body.has(key) || body.isNull(key)) return null
            val value = body.opt(key) as? String
                ?: return QuestionPatchResult.Invalid(400, "INVALID_PARAM", "$key 必须为字符串")
            if (!allowBlank && value.isBlank()) {
                return QuestionPatchResult.Invalid(400, "INVALID_PARAM", "$key 不能为空")
            }
            if (value.length > maxLength) {
                return QuestionPatchResult.Invalid(400, "INVALID_PARAM", "$key 过长（最多 $maxLength 字）")
            }
            return value
        }

        val stem = stringField("stem", 20_000, allowBlank = false)
        if (stem is QuestionPatchResult.Invalid) return stem
        val answer = stringField("answer", 5_000)
        if (answer is QuestionPatchResult.Invalid) return answer
        val explanation = stringField("explanation", 50_000)
        if (explanation is QuestionPatchResult.Invalid) return explanation
        val tags = stringField("tags", 500)
        if (tags is QuestionPatchResult.Invalid) return tags
        val knowledgePoint = stringField("knowledgePoint", 500)
        if (knowledgePoint is QuestionPatchResult.Invalid) return knowledgePoint
        val sourceNumber = stringField("sourceNumber", 40)
        if (sourceNumber is QuestionPatchResult.Invalid) return sourceNumber

        var type = question.type
        if (body.has("type") && !body.isNull("type")) {
            val rawType = (body.opt("type") as? String)?.trim()?.uppercase(Locale.ROOT)
                ?: return QuestionPatchResult.Invalid(400, "INVALID_TYPE", "题型无效")
            type = QuestionType.entries.firstOrNull { it.name == rawType }
                ?: return QuestionPatchResult.Invalid(400, "INVALID_TYPE", "未知题型：$rawType")
        }
        val options = if (body.has("options") && !body.isNull("options")) {
            parseOptionsPatch(body.optJSONArray("options"), "options")
                ?: return QuestionPatchResult.Invalid(400, "INVALID_OPTIONS", "选项格式无效")
        } else {
            question.options
        }
        val acceptedAnswers = if (body.has("acceptedAnswers") && !body.isNull("acceptedAnswers")) {
            parseAcceptedAnswersPatch(body.optJSONArray("acceptedAnswers"))
                ?: return QuestionPatchResult.Invalid(400, "INVALID_ACCEPTED_ANSWERS", "可接受答案格式无效")
        } else {
            question.acceptedAnswers
        }
        val chapterId = if (body.has("chapterId")) {
            if (body.isNull("chapterId")) {
                null
            } else {
                val raw = body.opt("chapterId")
                when (raw) {
                    is Int -> raw.toLong()
                    is Long -> raw
                    else -> return QuestionPatchResult.Invalid(400, "INVALID_PARAM", "chapterId 参数无效")
                }
            }
        } else {
            question.chapterId
        }
        val next = question.copy(
            sourceNumber = (sourceNumber as? String) ?: question.sourceNumber,
            type = type,
            stem = (stem as? String) ?: question.stem,
            options = options,
            answer = (answer as? String) ?: question.answer,
            acceptedAnswers = acceptedAnswers,
            explanation = (explanation as? String) ?: question.explanation,
            tags = if (body.has("tags")) tags as? String else question.tags,
            knowledgePoint = if (body.has("knowledgePoint")) knowledgePoint as? String else question.knowledgePoint,
            chapterId = chapterId,
        )
        return QuestionPatchResult.Valid(next)
    }
}

data class LanImportPreviewInfo(
    val type: String,
    val pageCount: Int,
    val pages: List<LanImportPreviewPage>,
) {
    fun toJson(): JSONObject {
        val array = JSONArray()
        pages.forEach { page ->
            array.put(JSONObject().put("page", page.page).put("url", page.url))
        }
        return JSONObject()
            .put("type", type)
            .put("pageCount", pageCount)
            .put("pages", array)
    }
}
