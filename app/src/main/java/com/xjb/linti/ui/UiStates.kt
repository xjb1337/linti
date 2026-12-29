package com.xjb.linti.ui

import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.data.aigeneration.AiGenerationProgress
import com.xjb.linti.data.aigeneration.AiQuestionDraft
import com.xjb.linti.data.aigeneration.AiQuestionDraftIssue
import com.xjb.linti.data.aigeneration.AiQuestionTarget
import com.xjb.linti.data.aigeneration.MaterialBatch
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.lanweb.LanAddressOption
import com.xjb.linti.data.db.ExamDraftSnapshot
import com.xjb.linti.data.update.UpdateRelease
import com.xjb.linti.domain.AnswerState
import com.xjb.linti.domain.AttemptStats
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.DailyStudyPoint
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.ExamAccuracyPoint
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.ExamHistoryDetail
import com.xjb.linti.domain.ExamHistoryEntry
import com.xjb.linti.domain.ExamPaperReview
import com.xjb.linti.domain.GradingResult
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionBank
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuestionTypeStat
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.QuizSession
import com.xjb.linti.domain.WeakChapterMetric
import com.xjb.linti.domain.WeakTagStat
import com.xjb.linti.domain.recentExamAccuracyPoints

enum class ToastTone {
    Neutral,
    Success,
    Warning,
    Error,
}

data class UiToastEvent(
    val message: String,
    val tone: ToastTone = ToastTone.Neutral,
    val actionLabel: String? = null,
    val durationMs: Long = 4500L,
    val onAction: (() -> Unit)? = null,
)

data class AiConnectionTestUiState(
    val isTesting: Boolean = false,
    val isSuccess: Boolean? = null,
    val message: String? = null,
)

data class AiQuestionGenerationCompletion(
    val id: Long,
    val createdBankId: Long? = null,
    val createdBankName: String = "",
    val openReview: Boolean = false,
    val openSettings: Boolean = false,
    val message: String? = null,
)

data class AiQuestionGenerationUiState(
    val loading: Boolean = false,
    val progress: AiGenerationProgress? = null,
    val error: AiExplanationError? = null,
    val errorDetail: String? = null,
    val createdBankId: Long? = null,
    val createdBankName: String = "",
    val pendingCompletion: AiQuestionGenerationCompletion? = null,
)

data class AiQuestionDraftsUiState(
    val bankId: Long? = null,
    val drafts: List<AiQuestionDraft> = emptyList(),
    val invalid: List<AiQuestionDraftIssue> = emptyList(),
    val loading: Boolean = false,
    val loadError: String? = null,
)

data class MaterialBatchStatus(
    val batch: MaterialBatch,
    val state: String = "待发送",
    val error: AiExplanationError? = null,
)

data class MaterialGenerationUiState(
    val material: String = "",
    val fileName: String = "",
    val counts: Map<QuestionType, Int> = QuestionType.entries.associateWith { if (it == QuestionType.SINGLE) 5 else 0 },
    val loading: Boolean = false,
    val loadingText: String = "",
    val fileError: MaterialFileResult.Failed? = null,
    val ocrConfirm: MaterialFileResult.NeedsOcr? = null,
    val confirmVisible: Boolean = false,
    val host: String = "",
    val batches: List<MaterialBatchStatus> = emptyList(),
    val config: AiExplanationConfig? = null,
    val generationError: AiExplanationError? = null,
    val activeTarget: AiQuestionTarget? = null,
    val createdBankId: Long? = null,
    val createdBankName: String = "",
)

data class ImportProgressUiState(
    val isImporting: Boolean = false,
    val isBackgrounded: Boolean = false,
    val fileName: String = "",
    val progressText: String = "",
    val method: ImportMethod = ImportMethod.LOCAL_ONLY,
    val kind: DocumentKind? = null,
    val error: String? = null,
    val failureType: ImportFailureType = ImportFailureType.NONE,
    val canRetryFile: Boolean = false,
    val awaitingPdfDecision: Boolean = false,
    val activeOcrSource: OcrImportSource? = null,
)

enum class ImportTaskStatus {
    QUEUED,
    RUNNING,
    FAILED,
}

data class ImportTaskUiState(
    val taskId: Long,
    val fileName: String,
    val progressText: String = "",
    val method: ImportMethod = ImportMethod.LOCAL_ONLY,
    val kind: DocumentKind? = null,
    val status: ImportTaskStatus = ImportTaskStatus.QUEUED,
    val isBackgrounded: Boolean = false,
    val queuePosition: Int = 0,
    val error: String? = null,
    val failureType: ImportFailureType = ImportFailureType.NONE,
    val canRetryFile: Boolean = false,
    val createdAt: Long = 0L,
    val activeOcrSource: OcrImportSource? = null,
)

data class ImportTasksUiState(
    val tasks: List<ImportTaskUiState> = emptyList(),
) {
    val runningTasks: List<ImportTaskUiState>
        get() = tasks.filter { it.status == ImportTaskStatus.RUNNING }

    val queuedTasks: List<ImportTaskUiState>
        get() = tasks.filter { it.status == ImportTaskStatus.QUEUED }

    val failedTasks: List<ImportTaskUiState>
        get() = tasks.filter { it.status == ImportTaskStatus.FAILED }

    val inFlightCount: Int
        get() = tasks.count { it.status == ImportTaskStatus.RUNNING || it.status == ImportTaskStatus.QUEUED }

    val hasInFlight: Boolean
        get() = inFlightCount > 0

    val foregroundTask: ImportTaskUiState?
        get() = tasks.firstOrNull {
            !it.isBackgrounded && (it.status == ImportTaskStatus.RUNNING || it.status == ImportTaskStatus.QUEUED)
        }

    val summaryText: String
        get() {
            val running = runningTasks.size
            val queued = queuedTasks.size
            val failed = failedTasks.size
            val parts = buildList {
                if (running > 0) add("正在导入 $running 个")
                if (queued > 0) add("排队 $queued 个")
                if (failed > 0) add("失败 $failed 个")
            }
            return parts.joinToString(" · ")
        }
}

internal fun ImportTasksUiState.toLegacyProgress(): ImportProgressUiState {
    val selected = foregroundTask
        ?: runningTasks.firstOrNull()
        ?: queuedTasks.firstOrNull()
        ?: failedTasks.firstOrNull()
        ?: return ImportProgressUiState()
    val isImporting = selected.status == ImportTaskStatus.RUNNING || selected.status == ImportTaskStatus.QUEUED
    val progressText = if (selected.status == ImportTaskStatus.QUEUED && selected.progressText.isBlank()) {
        if (selected.queuePosition > 0) "排队中（第 ${selected.queuePosition} 位）" else "排队等待中…"
    } else {
        selected.progressText
    }
    return ImportProgressUiState(
        isImporting = isImporting,
        isBackgrounded = selected.isBackgrounded,
        fileName = selected.fileName,
        progressText = progressText,
        method = selected.method,
        kind = selected.kind,
        error = if (selected.status == ImportTaskStatus.FAILED) selected.error else null,
        failureType = if (selected.status == ImportTaskStatus.FAILED) selected.failureType else ImportFailureType.NONE,
        canRetryFile = if (selected.status == ImportTaskStatus.FAILED) selected.canRetryFile else false,
        awaitingPdfDecision = false,
        activeOcrSource = selected.activeOcrSource,
    )
}

enum class ImportFailureType {
    NONE,
    AI_SETTINGS,
    EMPTY_CONTENT,
    NETWORK,
    WRITE,
    UNKNOWN,
}

enum class ImportNavigationTarget {
    REVIEW,
}

data class ImportBatchNotice(
    val id: Long = 0L,
    val bankId: Long,
    val bankName: String,
    val questionIds: List<Long>,
    val skippedDuplicates: Int = 0,
    val pendingCount: Int = 0,
    val createdBank: Boolean = false,
)

data class ImportUiState(
    val isImporting: Boolean = false,
    val progressText: String = "",
    val jobId: Long? = null,
    val fileName: String = "",
    val method: ImportMethod = ImportMethod.LOCAL_ONLY,
    val kind: DocumentKind? = null,
    val drafts: List<DraftQuestion> = emptyList(),
    val warnings: List<String> = emptyList(),
    val failedCount: Int = 0,
    val targetBankId: Long? = null,
    val targetChapterId: Long? = null,
    val newBankName: String = "",
    val isConfirming: Boolean = false,
    val confirmedBankId: Long? = null,
    val error: String? = null,
    val isSplitFile: Boolean = false,
    val answerFileName: String = "",
    // 分文件匹配绑定到草稿的问题（索引 → 问题）；解决后由 VM 移除。
    val splitProblems: Map<Int, SplitDraftProblem> = emptyMap(),
    // 多模态 AI 导题（图片/扫描 PDF）来源、严格保存门槛与原文对照信息
    val ocrSource: OcrImportSource? = null,
    val requiresValidAnswers: Boolean = false,
    val sourcePages: Map<Int, Int> = emptyMap(),
    val originalPreviewPath: String? = null,
    val originalPreviewPaths: List<String> = emptyList(),
    val pdfPreviewPath: String? = null,
    val isManualEntry: Boolean = false,
    val aiFailures: List<com.xjb.linti.data.import.AiParseFailure> = emptyList(),
    val aiTruncated: Boolean = false,
) {
    val recognizedCount: Int get() = drafts.size
    val pendingCount: Int get() = drafts.count { it.needsReview }
    val confirmedCount: Int get() = drafts.count { !it.needsReview }

    internal val blockingAnalysis: ImportBlockingAnalysis
        get() = analyzeImportBlocking(
            drafts = drafts,
            splitProblems = splitProblems,
            isSplitFile = isSplitFile,
            requiresValidAnswers = requiresValidAnswers,
        )
    internal val blockingDraftCount: Int get() = blockingAnalysis.count
    val saveBlocked: Boolean get() = blockingDraftCount > 0

    fun originalImagePreviewPathFor(index: Int): String? {
        val page = sourcePages[index]
        if (page != null) {
            return originalPreviewPaths.getOrNull(page - 1)
        }
        return originalPreviewPaths.singleOrNull()
            ?: originalPreviewPath?.takeIf { originalPreviewPaths.isEmpty() }
    }
}

data class SplitSlotUiState(
    val uri: String? = null,
    val fileName: String = "",
    val error: String? = null,
    // 选择请求的代际号：查询文件名的 IO 完成时仍与本槽位 token 一致才落盘，防乱序
    val selectionToken: Long = 0,
) {
    val isSelected: Boolean get() = uri != null
}

data class SplitImportUiState(
    val question: SplitSlotUiState = SplitSlotUiState(),
    val answer: SplitSlotUiState = SplitSlotUiState(),
    val isMatching: Boolean = false,
    val matchError: String? = null,
) {
    val canMatch: Boolean get() = question.isSelected && answer.isSelected && !isMatching
}

enum class OcrImportSource(val label: String) {
    IMAGE("AI 图片识别"),
    PDF("AI PDF 识别"),
}

/** PDF 导入分流结果。 */
sealed interface PdfImportDecision {
    data object ProceedLocal : PdfImportDecision
    data object NeedsDecision : PdfImportDecision
    data class Failed(val message: String) : PdfImportDecision
}

sealed interface MaterialFileResult {
    data class Text(val text: String, val fileName: String = "") : MaterialFileResult
    data class NeedsOcr(val scanPages: Int, val totalPages: Int) : MaterialFileResult
    data class Failed(val message: String, val needsSettings: Boolean = false) : MaterialFileResult
}

data class QuizUiState(
    val active: Boolean = false,
    val sessionToken: Long = 0,
    val bankId: Long? = null,
    val bankName: String = "",
    val mode: PracticeMode = PracticeMode.SEQUENCE,
    val questions: List<QuizQuestion> = emptyList(),
    val config: ExamConfig = ExamConfig(),
    val answers: Map<Long, String> = emptyMap(),
    val flaggedIds: Set<Long> = emptySet(),
    val bookmarkedIds: Set<Long> = emptySet(),
    val committedIds: Set<Long> = emptySet(),
    val answerViewedIds: Set<Long> = emptySet(),
    val essayRevealedIds: Set<Long> = emptySet(),
    val masteredIds: Set<Long> = emptySet(),
    val sequenceSourceIndexByQuestionId: Map<Long, Int> = emptyMap(),
    val recentHistory: Map<Long, List<Boolean>> = emptyMap(),
    val mistakeReasons: Map<Long, MistakeReason> = emptyMap(),
    val reciting: Boolean = false,
    val attemptStats: Map<Long, AttemptStats> = emptyMap(),
    val autoSubmitted: Boolean = false,
    val lockedAt: Long? = null,
    val currentIndex: Int = 0,
    val startedAt: Long = 0,
    val roundStartedAt: Long = 0,
    val examDraftId: String? = null,
    val paperId: Long? = null,
    val isStandaloneQuestion: Boolean = false,
    val questionById: Map<Long, QuizQuestion> = emptyMap(),
    val outcomesByQuestionId: Map<Long, com.xjb.linti.domain.QuestionOutcome> = emptyMap(),
) {
    val tracksSequencePosition: Boolean get() = mode == PracticeMode.SEQUENCE && !isStandaloneQuestion

    val currentQuestion: QuizQuestion?
        get() = questions.getOrNull(currentIndex)

    val strictExam: Boolean get() = mode == PracticeMode.EXAM && !config.showAnswerAfterAnswer

    val pendingEssays: List<QuizQuestion>
        get() = questions.filter { q ->
            val raw = answers[q.questionId].orEmpty()
            q.type == QuestionType.ESSAY && !EssayAnswer.isAssessed(raw) && EssayAnswer.text(raw).isNotBlank()
        }

    fun hasResponse(question: QuizQuestion): Boolean {
        val raw = answers[question.questionId].orEmpty()
        return when (question.type) {
            QuestionType.ESSAY -> EssayAnswer.isAssessed(raw) || EssayAnswer.text(raw).isNotBlank()
            QuestionType.FILL -> if (question.acceptedAnswers.size > 1) {
                AnswerNormalizer.fillParts(raw).any { it.isNotBlank() }
            } else raw.isNotBlank()
            else -> raw.isNotBlank()
        }
    }

    val answeredCount: Int
        get() = questions.count(::hasResponse)

    val currentFlagged: Boolean
        get() = currentQuestion?.questionId in flaggedIds

    val currentBookmarked: Boolean
        get() = currentQuestion?.questionId in bookmarkedIds

    val currentMastered: Boolean
        get() = currentQuestion?.questionId in masteredIds

    fun sequenceSourceIndex(): Int = sequenceSourceIndexByQuestionId[currentQuestion?.questionId] ?: currentIndex

    val canSwitchRecite: Boolean
        get() = active && QuizSession.supportsRecite(mode)

    fun revealed(questionId: Long): Boolean =
        QuizSession.isRevealed(AnswerState(committedIds = committedIds), questionId, mode, config) ||
            (canSwitchRecite && reciting && currentQuestion?.questionId == questionId &&
                questionId in answerViewedIds)
}

internal data class PendingExamDraftWrite(val token: Long, val snapshot: ExamDraftSnapshot)

data class QuizStartResult(
    val started: Boolean,
    val message: String? = null,
    val warnings: List<String> = emptyList(),
)

data class ExamSetupData(
    val available: Map<QuestionType, Int>,
    val config: ExamConfig,
    val availableByDisplayType: Map<QuestionDisplayType, Int> = emptyMap(),
) {
    fun countAvailable(displayType: QuestionDisplayType): Int =
        availableByDisplayType[displayType] ?: available[displayType.baseType] ?: 0
}

data class TopicSetupData(
    val banks: List<QuestionBank>,
    val questions: List<Question>,
    val chapters: List<Chapter> = emptyList(),
)

data class ResultUiState(
    val sessionId: Long,
    val grading: GradingResult,
    val bankId: Long?,
    val bankName: String,
    val mode: PracticeMode,
    val durationSeconds: Long,
    val config: ExamConfig,
    val questions: List<QuizQuestion>,
    val answers: Map<Long, String>,
    val autoSubmitted: Boolean = false,
)

data class ExamHistoryState(
    val loading: Boolean = false,
    val failed: Boolean = false,
    val entries: List<ExamHistoryEntry> = emptyList(),
) {
    // 「最近 10 次模考正确率」直接从列表已查询的会话数据派生，不逐点读取详情
    val accuracyPoints: List<ExamAccuracyPoint>
        get() = entries.recentExamAccuracyPoints()
}

data class ExamHistoryDetailState(
    val sessionId: Long = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val detail: ExamHistoryDetail? = null,
)

data class ExamPaperReviewState(
    val sessionId: Long = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val review: ExamPaperReview? = null,
)

data class QuestionCollectionState(
    val bankId: Long?,
    val title: String,
    val questions: List<Question> = emptyList(),
    val loading: Boolean = false,
)

data class StudySummary(
    val totalAnswered: Int,
    val todayAnswered: Int,
    val accuracy: Double,
    val pendingWrong: Int,
    val totalQuestions: Int,
    val sessionCount: Int,
    val streakDays: Int,
)

data class StudyStatsSnapshot(
    val bankId: Long?,
    val summary: StudySummary,
    val trend14Days: List<DailyStudyPoint>,
    val trend30Days: List<DailyStudyPoint>,
    val heatmap84Days: List<DailyStudyPoint> = emptyList(),
    val typeStats: List<QuestionTypeStat>,
    val weakTags: List<WeakTagStat>,
    val weakChapters: List<WeakChapterMetric> = emptyList(),
)

data class AiExplanationRequestState(
    val loading: Boolean = false,
    val error: AiExplanationError? = null,
)

data class UpdateUiState(
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val release: UpdateRelease? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val dialogVisible: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val permissionRequired: Boolean = false,
)

data class LanWebUiState(
    val running: Boolean = false,
    val starting: Boolean = false,
    val port: Int = 8088,
    val addresses: List<LanAddressOption> = emptyList(),
    val selectedAddressIndex: Int = 0,
    val pin: String = "",
    val qrUrl: String = "",
    val connectedClients: Int = 0,
    val clientLabels: List<String> = emptyList(),
    val lastActivityAt: Long = 0L,
    val errorMessage: String? = null,
    val idleStoppedNotice: Boolean = false,
    val notificationPermissionDenied: Boolean = false,
) {
    val primaryAddress: LanAddressOption?
        get() = addresses.getOrNull(selectedAddressIndex) ?: addresses.firstOrNull()

    val baseUrl: String?
        get() = primaryAddress?.let { "http://${it.ip}:$port" }
}

data class ScratchpadSessionState(
    val sessionToken: Long = -1L,
    val strokesByQuestion: Map<Long, List<com.xjb.linti.ui.components.StrokePath>> = emptyMap(),
)

internal data class QuestionEditSessionState(
    val key: Pair<Long, Long?>,
    val sessionToken: String,
    val original: Question? = null,
    val draft: DraftQuestion? = null,
    val chapterId: Long? = null,
    val bankId: Long? = null,
    val importedImages: List<com.xjb.linti.domain.QuestionImage> = emptyList(),
    val loading: Boolean = true,
    val addingImage: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val savedEventToken: Long = 0L,
)

