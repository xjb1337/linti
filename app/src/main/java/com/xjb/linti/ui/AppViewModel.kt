package com.xjb.linti.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import java.io.IOException
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.import.AiConnectionTestResult
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.PracticeSessionStore
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.data.repo.ExamDraftSummary
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.AttemptStats
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.CountdownState
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.FavoriteQuestionItem
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FlashcardReview
import com.xjb.linti.domain.FlashcardSchedule
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.GradingResult
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.NoteQuestionItem
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.domain.SystemQuizClock
import com.xjb.linti.domain.TabTransitionStyle
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
import com.xjb.linti.domain.WrongItemState
import com.xjb.linti.domain.WrongQuestionItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * 应用顶层 ViewModel 门面：对外保持统一的 StateFlow 与操作接口，
 * 内部按业务域委托给 [ImportOcrCoordinator]、[QuizExamCoordinator]、[AiQuestionCoordinator] 与 [UpdateCoordinator]。
 */
class LintiViewModel(
    application: Application,
    private val container: AppContainer,
    private val clock: QuizClock = SystemQuizClock,
    private val flashcardZone: ZoneId = ZoneId.systemDefault(),
    private val aiExplanationRepository: com.xjb.linti.data.explanation.AiExplanationRepository = container.aiExplanationRepository,
    val aiQuestionRepository: com.xjb.linti.data.aigeneration.AiQuestionRepository = container.aiQuestionRepository,
    practiceSessionStore: PracticeSessionStore = container.practiceSessionStore,
) : AndroidViewModel(application) {
    private val repository = container.repository

    // 兼容旧调用方读取 message；新代码统一消费结构化 Toast 事件。
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _toastEvents = Channel<UiToastEvent>(Channel.BUFFERED)
    val messages: Flow<UiToastEvent> = _toastEvents.receiveAsFlow()
    private var importBatchNoticeSeq = 0L
    private val _importBatchNotice = MutableStateFlow<ImportBatchNotice?>(null)
    val importBatchNotice: StateFlow<ImportBatchNotice?> = _importBatchNotice.asStateFlow()

    private val _settings = MutableStateFlow(container.settingsStore.snapshot())
    val settings: StateFlow<SettingsSnapshot> = _settings.asStateFlow()

    val plaintextFallbackState: StateFlow<Boolean> = container.settingsStore.plaintextFallbackState

    private val _aiExplanationRequests = MutableStateFlow<Map<Long, AiExplanationRequestState>>(emptyMap())
    val aiExplanationRequests: StateFlow<Map<Long, AiExplanationRequestState>> = _aiExplanationRequests.asStateFlow()
    private val aiExplanationJobs = ConcurrentHashMap<Long, kotlinx.coroutines.Job>()

    private val _questionCollection = MutableStateFlow<QuestionCollectionState?>(null)
    val questionCollection: StateFlow<QuestionCollectionState?> = _questionCollection.asStateFlow()
    private val collectionRequestSeq = AtomicLong(0L)

    private val _scratchpadState = MutableStateFlow(ScratchpadSessionState())
    val scratchpadState: StateFlow<ScratchpadSessionState> = _scratchpadState.asStateFlow()

    private val _questionEditSession = MutableStateFlow<QuestionEditSessionState?>(null)
    internal val questionEditSession: StateFlow<QuestionEditSessionState?> = _questionEditSession.asStateFlow()
    private val questionEditSavedSeq = AtomicLong(0L)
    private val questionEditSaveWaiters = ConcurrentHashMap<Pair<Long, Long?>, CompletableDeferred<Unit>>()

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    private val _bankShareBusy = MutableStateFlow(false)
    val bankShareBusy: StateFlow<Boolean> = _bankShareBusy.asStateFlow()

    private val _aiConnectionTest = MutableStateFlow(AiConnectionTestUiState())
    val aiConnectionTest: StateFlow<AiConnectionTestUiState> = _aiConnectionTest.asStateFlow()
    private var aiConnectionTestJob: kotlinx.coroutines.Job? = null


    private val updateCoordinator = UpdateCoordinator(
        scope = viewModelScope,
        updateClient = container.updateClient,
        updateInstaller = container.updateInstaller,
        onMessage = ::showMessage,
    )

    private val importOcr = ImportOcrCoordinator(
        application = application,
        container = container,
        scope = viewModelScope,
        aiClientProvider = container::createAiClient,
        queryDisplayName = ::queryDisplayName,
        releaseQuestionImages = ::releaseQuestionImages,
        onMessage = ::showMessage,
        onToast = ::showToast,
    )

    private val lanWebCoordinator = LanWebCoordinator(
        application = application,
        controller = container.lanWebController,
        scope = viewModelScope,
        importQueue = importOcr,
    )

    internal val aiQuestionCoordinator: AiQuestionCoordinator = AiQuestionCoordinator(
        scope = viewModelScope,
        repository = aiQuestionRepository,
        readMaterial = importOcr::readMaterial,
        recognizeMaterialPdf = importOcr::recognizeMaterialPdf,
        clearMaterialFile = importOcr::clearMaterialFile,
        onMessage = ::showMessage,
    )

    private val quizExam = QuizExamCoordinator(
        repository = repository,
        practiceSessionStore = practiceSessionStore,
        clock = clock,
        flashcardZone = flashcardZone,
        scope = viewModelScope,
        shouldShufflePractice = { container.quizPreferences.shufflePracticeOptions.value },
        shouldSkipMastered = { container.quizPreferences.skipMasteredInPractice.value },
        onMessage = ::showMessage,
    )

    val banks: StateFlow<List<BankSummary>> = repository.bankSummaries.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val pendingImportReviews: StateFlow<List<ImportJob>> = repository.pendingImportReviews.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList(),
    )
    val unrecoverableImportReviews: StateFlow<List<ImportJob>> = repository.unrecoverableImportReviews.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList(),
    )
    val wrongQuestions: StateFlow<List<WrongQuestionItem>> = repository.wrongQuestions.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val favoriteQuestions: StateFlow<List<FavoriteQuestionItem>> = repository.favoriteQuestions.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val noteQuestions: StateFlow<List<NoteQuestionItem>> = repository.noteQuestions.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val flashcardReviews: StateFlow<List<FlashcardReview>> = repository.flashcardReviews.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    val attemptCount: StateFlow<Int> = repository.attemptCount.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        0,
    )
    val masteredQuestionIds: StateFlow<Set<Long>> = repository.observeMasteredQuestionIds().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptySet(),
    )
    val examDrafts: StateFlow<List<ExamDraftSummary>?> = repository.examDrafts.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        null,
    )

    val importState: StateFlow<ImportUiState> = importOcr.importState
    val importTasks: StateFlow<ImportTasksUiState> = importOcr.importTasks
    val importProgress: StateFlow<ImportProgressUiState> = importOcr.importProgress
    val importNavigation: Flow<ImportNavigationTarget> = importOcr.importNavigation
    val splitImportState: StateFlow<SplitImportUiState> = importOcr.splitImportState

    val quizState: StateFlow<QuizUiState> = quizExam.quizState
    val eliminatedOptions: StateFlow<Map<Long, Set<String>>> = quizExam.eliminatedOptions
    val lastPracticeSession: StateFlow<PracticeSessionDescriptor?> = quizExam.lastPracticeSession
    val lastResult: StateFlow<ResultUiState?> = quizExam.lastResult
    val submittingExamToken: StateFlow<Long?> = quizExam.submittingExamToken
    val pendingExamNavigation: StateFlow<Long?> = quizExam.pendingExamNavigation
    val pagerJump: StateFlow<Long> = quizExam.pagerJump
    val examHistory: StateFlow<ExamHistoryState> = quizExam.examHistory
    val examHistoryDetail: StateFlow<ExamHistoryDetailState> = quizExam.examHistoryDetail
    val examPaperReview: StateFlow<ExamPaperReviewState> = quizExam.examPaperReview

    val aiFollowUpCoordinator: AiFollowUpCoordinator = AiFollowUpCoordinator(
        scope = viewModelScope,
        repository = aiExplanationRepository,
    )

    val updateState: StateFlow<UpdateUiState> = updateCoordinator.state
    val lanWebState: StateFlow<LanWebUiState> = lanWebCoordinator.state

    val fontScale: StateFlow<FontScale> = container.quizPreferences.fontScale
    val appearanceMode: StateFlow<AppearanceMode> = container.quizPreferences.appearanceMode
    val colorTheme: StateFlow<ColorTheme> = container.quizPreferences.colorTheme
    val eyeCarePaperMode: StateFlow<Boolean> = container.quizPreferences.eyeCarePaperMode
    val appearanceConfig: StateFlow<AppearanceConfig> = container.quizPreferences.appearanceConfig
    val activeBankId: StateFlow<Long?> = container.quizPreferences.activeBankId
    val autoNextOnCorrect: StateFlow<Boolean> = container.quizPreferences.autoNextOnCorrect
    val autoNextDelayMs: StateFlow<Long> = container.quizPreferences.autoNextDelayMs
    val shufflePracticeOptions: StateFlow<Boolean> = container.quizPreferences.shufflePracticeOptions
    val skipMasteredInPractice: StateFlow<Boolean> = container.quizPreferences.skipMasteredInPractice
    val volumeKeyNavigation: StateFlow<Boolean> = container.quizPreferences.volumeKeyNavigation
    val autoCheckUpdates: StateFlow<Boolean> = container.quizPreferences.autoCheckUpdates
    val masteryThreshold: StateFlow<Int?> = container.quizPreferences.masteryThreshold
    val dailyNewCards: StateFlow<Int?> = container.quizPreferences.dailyNewCards
    val dailyStudyGoal: StateFlow<Int?> = container.quizPreferences.dailyStudyGoal

    init {
        if (container.quizPreferences.autoCheckUpdates.value) {
            checkForUpdates(silent = true)
        }
    }

    // ===== 偏好设置与版本更新 =====

    var hideReciteAnswers: Boolean
        get() = container.quizPreferences.hideReciteAnswers
        set(value) { container.quizPreferences.hideReciteAnswers = value }

    fun showEliminationHintOnce() {
        if (container.quizPreferences.consumeEliminationHint()) showMessage("长按选项可排除，点恢复图标即可撤销")
    }

    fun setFontScale(value: FontScale) = container.quizPreferences.setFontScale(value)
    fun setAppearanceMode(value: AppearanceMode) = container.quizPreferences.setAppearanceMode(value)
    fun setColorTheme(value: ColorTheme) = container.quizPreferences.setColorTheme(value)
    fun setEyeCarePaperMode(enabled: Boolean) = container.quizPreferences.setEyeCarePaperMode(enabled)
    fun setThemeColorSource(value: ThemeColorSource) = container.quizPreferences.setThemeColorSource(value)
    fun setCustomSeedArgb(value: Int) = container.quizPreferences.setCustomSeedArgb(value)
    fun selectThemePreset(id: String) = container.quizPreferences.selectThemePreset(id)
    fun setPaletteStyle(value: PaletteStyle) = container.quizPreferences.setPaletteStyle(value)
    fun setBottomBarStyle(value: BottomBarStyle) = container.quizPreferences.setBottomBarStyle(value)
    fun setTabTransitionStyle(value: TabTransitionStyle) = container.quizPreferences.setTabTransitionStyle(value)
    fun setLiquidGlassLevel(value: LiquidGlassLevel) = container.quizPreferences.setLiquidGlassLevel(value)
    fun setSheetBackdropBlur(enabled: Boolean) = container.quizPreferences.setSheetBackdropBlur(enabled)
    fun setFilledIcons(enabled: Boolean) = container.quizPreferences.setFilledIcons(enabled)
    fun setAppFontFamily(value: AppFontFamily) = container.quizPreferences.setAppFontFamily(value)
    fun setCustomFontName(value: String?) = container.quizPreferences.setCustomFontName(value)
    fun setCustomFontFileName(value: String?) = container.quizPreferences.setCustomFontFileName(value)
    fun setTextScaleMode(value: TextScaleMode) = container.quizPreferences.setTextScaleMode(value)
    fun setCustomTextScale(value: Float) = container.quizPreferences.setCustomTextScale(value)
    fun resetAppearanceDefaults() = container.quizPreferences.resetAppearanceDefaults()

    fun importCustomFont(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { container.customFontStore.importFont(uri) }
            result.onSuccess { font ->
                container.quizPreferences.setCustomFontName(font.name)
                container.quizPreferences.setCustomFontFileName(font.fileName)
                container.quizPreferences.setAppFontFamily(AppFontFamily.CUSTOM)
                showMessage("已导入字体「${font.name}」")
            }.onFailure { error ->
                showMessage("字体导入失败：${error.message ?: "字体文件无法解析"}")
            }
        }
    }

    fun removeCustomFont() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.customFontStore.clearCustomFonts() }
            container.quizPreferences.setCustomFontName(null)
            container.quizPreferences.setCustomFontFileName(null)
            if (container.quizPreferences.appearanceConfig.value.fontFamily == AppFontFamily.CUSTOM) {
                container.quizPreferences.setAppFontFamily(AppFontFamily.SYSTEM)
            }
            showMessage("已移除自定义字体")
        }
    }

    val pinnedBanks = container.quizPreferences.pinnedBanks
    fun togglePinnedBank(id: Long) = container.quizPreferences.togglePinnedBank(id)

    fun setActiveBankId(bankId: Long?) = container.quizPreferences.setActiveBankId(bankId)
    fun setAutoNextOnCorrect(value: Boolean) = container.quizPreferences.setAutoNextOnCorrect(value)
    fun setAutoNextDelayMs(value: Long) = container.quizPreferences.setAutoNextDelayMs(value)
    fun setShufflePracticeOptions(value: Boolean) = container.quizPreferences.setShufflePracticeOptions(value)
    fun setSkipMasteredInPractice(value: Boolean) = container.quizPreferences.setSkipMasteredInPractice(value)
    fun observeQuestionHighlights(questionId: Long) = repository.observeQuestionHighlights(questionId)
    fun addQuestionHighlight(
        questionId: Long,
        stemLength: Int,
        start: Int,
        end: Int,
        color: com.xjb.linti.domain.HighlightColor = com.xjb.linti.domain.HighlightColor.YELLOW,
    ) {
        viewModelScope.launch {
            repository.addQuestionHighlight(questionId, stemLength, start, end, color, clock.nowMillis())
        }
    }
    fun clearQuestionHighlights(questionId: Long) {
        viewModelScope.launch { repository.clearQuestionHighlights(questionId) }
    }
    fun setVolumeKeyNavigation(value: Boolean) = container.quizPreferences.setVolumeKeyNavigation(value)
    fun setMistakeReason(questionId: Long, reason: com.xjb.linti.domain.MistakeReason?) =
        quizExam.setMistakeReason(questionId, reason)
    suspend fun restoreMasteredQuestions(ids: Set<Long>) {
        repository.restoreMasteredQuestions(ids)
        showMessage("已恢复 ${ids.size} 题")
    }
    fun restoreMasteredQuestionsBatch(ids: Set<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            restoreMasteredQuestions(ids)
        }
    }
    suspend fun markQuestionsReviewed(ids: Set<Long>): Int =
        repository.markQuestionsReviewed(ids, clock.nowMillis())
    fun markQuestionsReviewedBatch(ids: Set<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val previous = repository.getQuestionReviewSnapshots(ids)
                    .filter { it.needsReview }
                val updated = markQuestionsReviewed(ids)
                if (updated > 0) {
                    showToast(
                        UiToastEvent(
                            message = "已标记 $updated 题为已复核",
                            tone = ToastTone.Success,
                            actionLabel = "撤销",
                            durationMs = 5000L,
                            onAction = {
                                viewModelScope.launch {
                                    try {
                                        repository.restoreQuestionsReviewState(previous)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        Log.w("AppViewModel", "restoreQuestionsReviewState failed", error)
                                        showToast(UiToastEvent("撤销失败，请重试", ToastTone.Error))
                                    }
                                }
                            },
                        ),
                    )
                } else {
                    showMessage("所选题目均已复核")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppViewModel", "markQuestionsReviewedBatch failed", error)
                showToast(
                    UiToastEvent(
                        message = error.message?.takeIf { it.isNotBlank() } ?: "标记已复核失败",
                        tone = ToastTone.Error,
                    ),
                )
            }
        }
    }
    fun setMasteryThreshold(value: Int?) = container.quizPreferences.setMasteryThreshold(value)
    fun setDailyNewCards(value: Int?) = container.quizPreferences.setDailyNewCards(value)
    fun setDailyStudyGoal(value: Int?) = container.quizPreferences.setDailyStudyGoal(value)
    fun setAutoCheckUpdates(value: Boolean) = container.quizPreferences.setAutoCheckUpdates(value)

    fun checkForUpdates(silent: Boolean = false) = updateCoordinator.checkForUpdates(silent)
    fun downloadAndInstallUpdate() = updateCoordinator.downloadAndInstallUpdate()
    fun cancelUpdateDownload() = updateCoordinator.cancelUpdateDownload()
    fun dismissUpdateDialog() = updateCoordinator.dismissUpdateDialog()
    fun openInstallPermissionSettings() = updateCoordinator.openInstallPermissionSettings()
    fun onAppResumed() = updateCoordinator.onAppResumed()

    // ===== 导题、分文件校对与多模态 AI 导题 =====

    fun backgroundImport() = importOcr.backgroundImport()
    fun backgroundImportTask(taskId: Long) = importOcr.backgroundImportTask(taskId)
    fun cancelActiveImport() = importOcr.cancelActiveImport()
    fun cancelImportTask(taskId: Long) = importOcr.cancelImportTask(taskId)
    fun cancelAllImports() = importOcr.cancelAllImports()
    fun retryFileImport() = importOcr.retryFileImport()
    fun retryImportTask(taskId: Long) = importOcr.retryImportTask(taskId)
    fun clearImportProgressError() = importOcr.clearImportProgressError()
    fun dismissImportTask(taskId: Long) = importOcr.dismissImportTask(taskId)
    fun startImport(uri: Uri, kind: DocumentKind, method: ImportMethod) = importOcr.startImport(uri, kind, method)
    fun startImageImport(uri: Uri, kind: DocumentKind, tempFileToDelete: java.io.File? = null) =
        importOcr.startImageImport(uri, kind, tempFileToDelete)
    fun startImageImportBatch(uris: List<Uri>, kind: DocumentKind, tempFileToDelete: java.io.File? = null) =
        importOcr.startImageImportBatch(uris, kind, tempFileToDelete)
    fun startPasteImport(rawText: String, method: ImportMethod) = importOcr.startPasteImport(rawText, method)
    suspend fun openImportJobForReview(jobId: Long): Boolean = importOcr.openImportJobForReview(jobId)
    fun deleteImportJob(jobId: Long) = importOcr.deleteImportJob(jobId)
    suspend fun importFromUri(uri: Uri, kind: DocumentKind?, method: ImportMethod): Boolean =
        importOcr.importFromUri(uri, kind, method)
    suspend fun startManualEntry(): Boolean = importOcr.startManualEntry()
    fun updateImportDraft(index: Int, draft: DraftQuestion) = importOcr.updateImportDraft(index, draft)
    fun saveImportDraft(index: Int): Boolean = importOcr.saveImportDraft(index)
    fun batchDeleteDrafts(indices: Set<Int>) = importOcr.batchDeleteDrafts(indices)
    fun batchChangeDraftType(indices: Set<Int>, type: QuestionType) = importOcr.batchChangeDraftType(indices, type)
    suspend fun questionStemsForBank(bankId: Long): List<String> = importOcr.questionStemsForBank(bankId)
    fun confirmAllValidImportDrafts(): Int = importOcr.confirmAllValidImportDrafts()
    fun resolveSplitConflict(index: Int, useExternalAnswer: Boolean) = importOcr.resolveSplitConflict(index, useExternalAnswer)
    fun updateImportTargetBank(bankId: Long?) = importOcr.updateImportTargetBank(bankId)
    fun updateImportTargetChapter(chapterId: Long?) = importOcr.updateImportTargetChapter(chapterId)
    fun updateImportNewBankName(name: String) = importOcr.updateImportNewBankName(name)
    fun selectSplitQuestionFile(uri: Uri?) = importOcr.selectSplitQuestionFile(uri)
    fun selectSplitAnswerFile(uri: Uri?) = importOcr.selectSplitAnswerFile(uri)
    fun onSplitScreenLeft() = importOcr.onSplitScreenLeft()
    suspend fun matchSplitFiles(): Boolean = importOcr.matchSplitFiles()
    suspend fun confirmImport(): ConfirmImportResult = importOcr.confirmImport()
    fun clearImport() = importOcr.clearImport()
    fun clearMaterialFile() = importOcr.clearMaterialFile()
    suspend fun readMaterial(uri: Uri): MaterialFileResult = importOcr.readMaterial(uri)
    suspend fun recognizeMaterialPdf(): MaterialFileResult = importOcr.recognizeMaterialPdf()
    suspend fun importPdfFromUri(uri: Uri, method: ImportMethod): PdfImportDecision = importOcr.importPdfFromUri(uri, method)
    fun onReviewScreenLeft() = importOcr.onReviewScreenLeft()

    // ===== 练题、模拟考试与历史记录 =====

    fun consumeExamNavigation(token: Long): Boolean = quizExam.consumeExamNavigation(token)
    suspend fun startSequenceQuiz(bankId: Long): QuizStartResult = quizExam.startSequenceQuiz(bankId)
    suspend fun startPastPaperQuiz(paperId: Long): QuizStartResult = quizExam.startPastPaperQuiz(paperId)
    suspend fun startWrongQuiz(bankId: Long? = null, questionId: Long? = null, questionIds: Set<Long>? = null): QuizStartResult =
        quizExam.startWrongQuiz(bankId, questionId, questionIds)
    suspend fun startWrongQuestionIdsQuiz(
        bankId: Long?,
        bankName: String,
        questionIds: List<Long>,
    ): QuizStartResult = quizExam.startWrongQuestionIdsQuiz(bankId, bankName, questionIds)
    suspend fun startFavoriteQuiz(bankId: Long? = null, questionId: Long? = null): QuizStartResult =
        quizExam.startFavoriteQuiz(bankId, questionId)
    suspend fun topicSetupData(): TopicSetupData = quizExam.topicSetupData()
    suspend fun startTopicQuiz(
        bankIds: Set<Long>,
        types: Set<QuestionType>,
        count: Int,
        random: Random = Random.Default,
        chapterIds: Set<Long?>? = null,
    ): QuizStartResult = quizExam.startTopicQuiz(bankIds, types, count, random, chapterIds)

    suspend fun startTopicQuizByDisplayType(
        bankIds: Set<Long>,
        displayTypes: Set<QuestionDisplayType>,
        count: Int,
        random: Random = Random.Default,
        chapterIds: Set<Long?>? = null,
    ): QuizStartResult = quizExam.startTopicQuizByDisplayType(bankIds, displayTypes, count, random, chapterIds)

    suspend fun startChapterDrill(
        bankId: Long,
        chapterId: Long,
        count: Int = 15,
    ): QuizStartResult = quizExam.startChapterDrill(bankId, chapterId, count)

    fun launchChapterDrill(
        bankId: Long,
        chapterId: Long,
        count: Int = 15,
        onStarted: () -> Unit,
    ) {
        viewModelScope.launch {
            val result = quizExam.startChapterDrill(bankId, chapterId, count)
            if (result.started) onStarted()
            else showMessage(result.message ?: "无法发起章节突击")
        }
    }

    fun observeTodayReviewSummary(
        dailyNewCards: Int?,
        clockTicker: kotlinx.coroutines.flow.Flow<Long> = kotlinx.coroutines.flow.flowOf(0L),
    ) = repository.observeTodayReviewSummary(
        now = { clock.nowMillis() },
        zone = flashcardZone,
        dailyNewCards = { dailyNewCards },
        excludeMastered = { container.quizPreferences.skipMasteredInPractice.value },
        clockTicker = clockTicker,
    )
    suspend fun startWeakPointQuiz(
        bankId: Long? = null,
        type: QuestionType? = null,
        tag: String? = null,
        maxCount: Int = 20,
    ): QuizStartResult = quizExam.startWeakPointQuiz(bankId, type, tag, maxCount)
    suspend fun startSingleQuestionQuiz(questionId: Long, mode: PracticeMode = PracticeMode.FAVORITE): QuizStartResult =
        quizExam.startSingleQuestionQuiz(questionId, mode)
    suspend fun startFilteredBankQuiz(bankId: Long, questionIds: List<Long>): QuizStartResult =
        quizExam.startFilteredBankQuiz(bankId, questionIds)
    suspend fun examSetupData(bankId: Long): ExamSetupData = quizExam.examSetupData(bankId)
    suspend fun startExam(bankId: Long, config: ExamConfig): QuizStartResult = quizExam.startExam(bankId, config)
    suspend fun resumeExam(bankId: Long): QuizStartResult = quizExam.resumeExam(bankId)
    suspend fun discardExamDraft(draftId: String): Boolean = quizExam.discardExamDraft(draftId)
    suspend fun leaveExam(): Boolean = quizExam.leaveExam()
    fun isRevealed(questionId: Long): Boolean = quizExam.isRevealed(questionId)
    fun setExamPaperReviewVisible(visible: Boolean) = quizExam.setExamPaperReviewVisible(visible)
    fun setReciting(reciting: Boolean) = quizExam.setReciting(reciting)
    fun needsConfirm(questionId: Long): Boolean = quizExam.needsConfirm(questionId)
    fun canCommit(questionId: Long): Boolean = quizExam.canCommit(questionId)
    fun attemptStatsFor(questionId: Long): AttemptStats = quizExam.attemptStatsFor(questionId)
    fun toggleEliminated(questionId: Long, optionKey: String) = quizExam.toggleEliminated(questionId, optionKey)
    fun selectAnswer(questionId: Long, rawAnswer: String) = quizExam.selectAnswer(questionId, rawAnswer)
    fun setFillAnswer(questionId: Long, text: String) = quizExam.setFillAnswer(questionId, text)
    fun commitAnswer(questionId: Long) = quizExam.commitAnswer(questionId)
    fun revealEssay(questionId: Long) = quizExam.revealEssay(questionId)
    fun assessEssay(questionId: Long, correct: Boolean) = quizExam.assessEssay(questionId, correct)
    fun retryQuestion(questionId: Long) = quizExam.retryQuestion(questionId)
    fun replaceQuestionInSession(question: Question) = quizExam.replaceQuestionInSession(question)
    fun leaveQuiz() = quizExam.leaveQuiz()
    fun dismissLastPractice() = quizExam.dismissLastPractice()
    fun undoDismissPractice() = quizExam.undoDismissPractice()
    fun dismissLastPracticeWithUndo() {
        if (quizExam.lastPracticeSession.value == null) return
        quizExam.dismissLastPractice()
        showToast(
            UiToastEvent(
                message = "已移除续练入口",
                actionLabel = "撤销",
                durationMs = 5000L,
                onAction = { quizExam.undoDismissPractice() },
            ),
        )
    }
    suspend fun resumeLastPractice(): QuizStartResult = quizExam.resumeLastPractice()
    suspend fun sequenceRoundComplete(bankId: Long): Boolean = quizExam.sequenceRoundComplete(bankId)
    suspend fun restartSequenceRound(bankId: Long) = quizExam.restartSequenceRound(bankId)
    fun countdownState(): CountdownState = quizExam.countdownState()
    fun toggleCurrentFlag() = quizExam.toggleCurrentFlag()
    fun toggleCurrentBookmark() = quizExam.toggleCurrentBookmark()
    fun toggleCurrentMastered() = quizExam.toggleCurrentMastered()
    fun toggleMastered(questionId: Long) = quizExam.toggleMastered(questionId)
    fun getNoteDraft(questionId: Long): String? = quizExam.getNoteDraft(questionId)?.text
    fun updateNoteDraft(questionId: Long, text: String) {
        val existing = quizExam.getNoteDraft(questionId)
        quizExam.updateNoteDraft(questionId, text, existing?.original ?: text)
    }
    fun clearNoteDraft(questionId: Long) = quizExam.clearNoteDraft(questionId)
    suspend fun findRelatedQuestionIds(questionId: Long, limit: Int = 15): List<Long> {
        val question = repository.getQuestion(questionId) ?: return emptyList()
        val excludeIds = if (container.quizPreferences.skipMasteredInPractice.value) {
            repository.getMasteredQuestionIds()
        } else {
            emptySet()
        }
        return repository.findRelatedQuestions(question, limit, excludeIds).map { it.id }
    }
    fun startRelatedQuiz(bankId: Long, relatedIds: List<Long>) {
        if (relatedIds.isEmpty()) return
        viewModelScope.launch {
            val result = quizExam.startFilteredBankQuiz(bankId, relatedIds)
            if (!result.started) showMessage(result.message ?: "当前筛选没有可练题")
        }
    }
    fun goToQuestion(index: Int, fromPager: Boolean = false) = quizExam.goToQuestion(index, fromPager)
    fun nextQuestion() = quizExam.nextQuestion()
    fun previousQuestion() = quizExam.previousQuestion()
    fun submitQuiz(sessionToken: Long, autoSubmitted: Boolean = false) = quizExam.submitQuiz(sessionToken, autoSubmitted)
    fun clearLastResult() = quizExam.clearLastResult()
    fun refreshExamHistory() = quizExam.refreshExamHistory()
    fun deleteExamHistory(sessionId: Long) = quizExam.deleteExamHistory(sessionId)
    fun clearExamHistory() = quizExam.clearExamHistory()
    fun loadExamHistoryDetail(sessionId: Long) = quizExam.loadExamHistoryDetail(sessionId)
    fun loadExamPaperReview(sessionId: Long) = quizExam.loadExamPaperReview(sessionId)
    fun outcomeFor(questionId: Long): QuestionOutcome = quizExam.outcomeFor(questionId)
    fun gradeCurrent(): GradingResult? = quizExam.gradeCurrent()

    // ===== 题库、章节、真题、错题、笔记与 AI 解析 =====

    fun observeAiExplanation(questionId: Long) = aiExplanationRepository.observe(questionId)

    fun requestAiExplanation(questionId: Long, onOpenSettings: () -> Unit) {
        if (_aiExplanationRequests.value[questionId]?.loading == true || aiExplanationJobs[questionId]?.isActive == true) return
        _aiExplanationRequests.value = _aiExplanationRequests.value + (questionId to AiExplanationRequestState(loading = true))
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val result = try {
                    aiExplanationRepository.generate(questionId)
                    AiExplanationRequestState()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AiExplanationException) {
                    AiExplanationRequestState(error = e.reason)
                } catch (e: IOException) {
                    Log.w("AppViewModel", "requestAiExplanation network error", e)
                    AiExplanationRequestState(error = com.xjb.linti.data.explanation.AiExplanationError.NETWORK)
                } catch (e: Exception) {
                    Log.w("AppViewModel", "requestAiExplanation unexpected error", e)
                    AiExplanationRequestState(error = com.xjb.linti.data.explanation.AiExplanationError.SERVER)
                }
                if (aiExplanationJobs[questionId] !== coroutineContext[kotlinx.coroutines.Job]) return@launch
                _aiExplanationRequests.value = _aiExplanationRequests.value + (questionId to result)
                if (result.error?.needsSettings == true) onOpenSettings()
            } finally {
                coroutineContext[kotlinx.coroutines.Job]?.let { aiExplanationJobs.remove(questionId, it) }
            }
        }
        aiExplanationJobs[questionId] = job
        job.start()
    }

    fun cancelAiExplanation(questionId: Long) {
        val job = aiExplanationJobs.remove(questionId)
        job?.cancel()
        val current = _aiExplanationRequests.value[questionId]
        if (current?.loading == true) {
            _aiExplanationRequests.value = _aiExplanationRequests.value - questionId
        }
    }

    fun deleteAiExplanation(questionId: Long) {
        if (_aiExplanationRequests.value[questionId]?.loading == true) return
        viewModelScope.launch {
            aiExplanationRepository.delete(questionId)
            _aiExplanationRequests.value = _aiExplanationRequests.value - questionId
        }
    }

    suspend fun loadQuestionForExplanation(questionId: Long) = repository.getQuestion(questionId)
    fun observeQuestionForExplanation(questionId: Long) = repository.observeQuestion(questionId)

    suspend fun removeWrongItemForUndo(questionId: Long): WrongItemState? =
        repository.markWrongCorrectedWithPrevious(questionId, clock.nowMillis())

    suspend fun restoreWrongItem(state: WrongItemState) =
        repository.restoreWrongItem(state)

    fun pastPapersForBank(bankId: Long) = repository.observePastPapers(bankId)
    fun pastPaperItems(paperId: Long) = repository.observePastPaperItems(paperId)
    suspend fun createPastPaper(bankId: Long, year: Int, name: String, source: PastPaperSource, note: String?) =
        repository.createPastPaper(bankId, year, name, source, note)
    suspend fun updatePastPaper(paperId: Long, year: Int, name: String, source: PastPaperSource, note: String?) =
        repository.updatePastPaper(paperId, year, name, source, note)
    suspend fun deletePastPaper(paperId: Long) = repository.deletePastPaper(paperId)

    suspend fun createBank(name: String, note: String? = null): Long {
        val id = repository.createBank(name, note)
        showMessage("题库「${name.trim()}」已创建")
        return id
    }

    suspend fun updateBank(bankId: Long, name: String, note: String?) {
        repository.updateBank(bankId, name, note)
        showMessage("题库已更新")
    }

    suspend fun deleteBank(bankId: Long) {
        quizExam.clearIfBank(bankId)
        repository.deleteBank(bankId)
        if (container.quizPreferences.activeBankId.value == bankId) {
            container.quizPreferences.setActiveBankId(null)
        }
        if (_questionCollection.value?.bankId == bankId) _questionCollection.value = null
        showMessage("题库已删除")
    }

    suspend fun clearBankQuestions(bankId: Long) {
        quizExam.clearIfBank(bankId)
        repository.deleteQuestionsInBank(bankId)
        if (_questionCollection.value?.bankId == bankId) _questionCollection.value = null
        showMessage("已清空题库内的全部题目")
    }

    suspend fun addQuestionsToPastPaper(paperId: Long, ids: List<Long>) = repository.addQuestionsToPastPaper(paperId, ids)
    suspend fun movePastPaperItem(paperId: Long, questionId: Long, direction: Int) = repository.movePastPaperItem(paperId, questionId, direction)
    suspend fun removePastPaperItem(paperId: Long, questionId: Long) = repository.removePastPaperItem(paperId, questionId)
    suspend fun updatePastPaperNumber(paperId: Long, questionId: Long, number: String) = repository.updatePastPaperNumber(paperId, questionId, number)

    fun chaptersForBank(bankId: Long) = repository.observeChapters(bankId)
    fun questionsForBank(bankId: Long) = repository.observableQuestionsByBank(bankId)
    fun observeBankQuestionSummaries(bankId: Long) = repository.observeBankQuestionSummaries(bankId)
    suspend fun getChapters(bankId: Long) = repository.getChapters(bankId)
    suspend fun createChapter(bankId: Long, name: String) = repository.createChapter(bankId, name)
    suspend fun renameChapter(chapterId: Long, name: String) = repository.renameChapter(chapterId, name)
    suspend fun deleteChapter(chapterId: Long) = repository.deleteChapter(chapterId)
    suspend fun moveChapter(chapterId: Long, direction: Int) = repository.moveChapter(chapterId, direction)
    suspend fun moveQuestions(bankId: Long, ids: Set<Long>, chapterId: Long?) = repository.moveQuestions(bankId, ids, chapterId)

    fun deleteQuestionsBatch(ids: Set<Long>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.deleteQuestions(ids)
                showMessage("已删除 ${ids.size} 道题目")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppViewModel", "deleteQuestionsBatch failed", error)
                showMessage("删除题目失败：${error.message ?: "请重试"}")
            }
        }
    }

    fun moveQuestionsToChapterBatch(ids: Set<Long>, chapterId: Long?) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.moveQuestionsToChapter(ids, chapterId, clock.nowMillis())
                showMessage(
                    if (chapterId == null) {
                        "已将 ${ids.size} 道题目设为未归类"
                    } else {
                        "已归类 ${ids.size} 道题目"
                    }
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppViewModel", "moveQuestionsToChapterBatch failed", error)
                showMessage("归类题目失败：${error.message ?: "请重试"}")
            }
        }
    }

    fun moveQuestionsToBankBatch(ids: Set<Long>, bankId: Long) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                repository.moveQuestionsToBank(ids, bankId)
                showMessage("已将 ${ids.size} 道题目移到其他题库")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppViewModel", "moveQuestionsToBankBatch failed", error)
                showMessage("移动题目失败：${error.message ?: "请重试"}")
            }
        }
    }

    suspend fun moveQuestionsToBank(ids: Set<Long>, bankId: Long) = repository.moveQuestionsToBank(ids, bankId)

    suspend fun questionForEdit(questionId: Long): Question? = withContext(Dispatchers.IO) {
        repository.getQuestion(questionId)
    }

    suspend fun saveQuestionEdit(question: Question): Boolean {
        if (question.stem.isBlank()) return false
        if ((question.type == QuestionType.SINGLE || question.type == QuestionType.MULTI) &&
            question.options.isEmpty()
        ) return false
        val normalized = question.copy(
            answer = AnswerNormalizer.normalizeForStorage(question.type, question.answer),
            updatedAt = clock.nowMillis(),
        )
        return withContext(Dispatchers.IO) {
            repository.saveQuestion(normalized)
            replaceQuestionInSession(normalized)
            true
        }
    }

    suspend fun loadNote(questionId: Long): String =
        repository.getNote(questionId).orEmpty()

    suspend fun saveNote(questionId: Long, content: String): Boolean {
        repository.saveNote(questionId, content, clock.nowMillis())
        showMessage(if (content.isBlank()) "笔记已删除" else "笔记已保存")
        return true
    }

    suspend fun appendAiExplanationToNote(questionId: Long, content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return false
        val existing = repository.getNote(questionId).orEmpty().trim()
        if (existing.contains(trimmed)) {
            showMessage("笔记中已包含该解析")
            return false
        }
        val merged = if (existing.isEmpty()) trimmed else "$existing\n\n$trimmed"
        repository.saveNote(questionId, merged, clock.nowMillis())
        showMessage("已追加到本题笔记")
        return true
    }

    suspend fun loadFlashcards(bankId: Long?) = repository.flashcardSnapshot(bankId)

    suspend fun reviewFlashcardWithUndo(questionId: Long, rating: FlashcardRating, bankId: Long?) =
        repository.reviewFlashcardWithUndo(questionId, rating, clock, flashcardZone, bankId)

    suspend fun undoFlashcardReview(questionId: Long, previous: FlashcardReview?, bankId: Long?) =
        repository.restoreFlashcardReviewAndSnapshot(questionId, previous, bankId)

    fun flashcardQueue(snapshot: LintiRepository.FlashcardSnapshot, limit: Int?, tail: List<Long>) =
        FlashcardSchedule.queue(snapshot.questions, snapshot.reviews, limit, clock, flashcardZone, tail)

    fun flashcardDueText(timestamp: Long): String = java.time.Instant.ofEpochMilli(timestamp)
        .atZone(flashcardZone).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

    suspend fun loadBankQuestionCollection(bankId: Long?) {
        val seq = collectionRequestSeq.incrementAndGet()
        _questionCollection.value = QuestionCollectionState(
            bankId = bankId,
            title = if (bankId == null) "全部题目" else "题库题目",
            loading = true,
        )
        val bank = bankId?.let { repository.getBank(it) }
        val questions = if (bankId == null) repository.getAllQuestions() else repository.getQuestions(bankId)
        if (collectionRequestSeq.get() != seq) return
        _questionCollection.value = QuestionCollectionState(
            bankId = bankId,
            title = bank?.name ?: "全部题目",
            questions = questions,
            loading = false,
        )
    }

    suspend fun searchQuestionCollection(bankId: Long?, query: String) {
        val seq = collectionRequestSeq.incrementAndGet()
        _questionCollection.value = QuestionCollectionState(
            bankId = bankId,
            title = "搜索题目",
            loading = true,
        )
        val bank = bankId?.let { repository.getBank(it) }
        val questions = repository.searchQuestions(bankId, query)
        if (collectionRequestSeq.get() != seq) return
        _questionCollection.value = QuestionCollectionState(
            bankId = bankId,
            title = if (query.isBlank()) bank?.name ?: "全部题目" else "搜索「${query.trim()}」",
            questions = questions,
            loading = false,
        )
    }

    suspend fun studySummary(): StudySummary {
        val zone = flashcardZone
        val today = Instant.ofEpochMilli(clock.nowMillis()).atZone(zone).toLocalDate()
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val aggregate = repository.studyAggregate(todayStart, zone, today)
        val pendingWrong = repository.getWrongRows().count { it.wrongItem.pendingReview }
        val totalQuestions = repository.getAllQuestions().size
        return StudySummary(
            totalAnswered = aggregate.totalAnswered,
            todayAnswered = aggregate.todayAnswered,
            accuracy = aggregate.accuracy,
            pendingWrong = pendingWrong,
            totalQuestions = totalQuestions,
            sessionCount = aggregate.sessionCount,
            streakDays = aggregate.streakDays,
        )
    }

    suspend fun studyStatsSnapshot(bankId: Long? = null): StudyStatsSnapshot {
        val zone = flashcardZone
        val today = Instant.ofEpochMilli(clock.nowMillis()).atZone(zone).toLocalDate()
        val data = repository.studyStatsData(bankId = bankId, today = today, zone = zone)
        return StudyStatsSnapshot(
            bankId = bankId,
            summary = StudySummary(
                totalAnswered = data.aggregate.totalAnswered,
                todayAnswered = data.aggregate.todayAnswered,
                accuracy = data.aggregate.accuracy,
                pendingWrong = data.pendingWrong,
                totalQuestions = data.totalQuestions,
                sessionCount = data.aggregate.sessionCount,
                streakDays = data.aggregate.streakDays,
            ),
            trend14Days = data.trend14Days,
            trend30Days = data.trend30Days,
            heatmap84Days = data.heatmap84Days,
            typeStats = data.typeStats,
            weakTags = data.weakTags,
            weakChapters = data.weakChapters,
        )
    }

    // ===== AI 服务、图片、备份与全局提示 =====

    fun saveAiSettings(
        provider: AiProvider,
        apiKey: String?,
        baseUrl: String,
        model: String,
    ): Boolean {
        val normalizedBase = AiEndpointValidator.normalizeBaseUrl(baseUrl).trimEnd('/')
        if (normalizedBase.isNotBlank() && AiEndpointValidator.parseValidHttpsUrl(normalizedBase) == null) {
            showMessage("接口地址无效：仅支持不含参数与凭据的 HTTPS 地址")
            return false
        }
        val trimmedKey = apiKey?.trim()
        if (!trimmedKey.isNullOrEmpty()) {
            AiEndpointValidator.validateApiKey(trimmedKey)?.let { errorMsg ->
                showMessage(errorMsg)
                return false
            }
        }
        val trimmedModel = model.trim()
        val effectiveKey = trimmedKey?.takeIf { it.isNotEmpty() } ?: container.settingsStore.apiKeyForRequest()
        if (effectiveKey.length >= 8 && (trimmedModel.contains(effectiveKey) || normalizedBase.contains(effectiveKey))) {
            showMessage("接口地址或模型名称不能包含 API Key")
            return false
        }
        container.settingsStore.saveAiConfiguration(
            provider = provider,
            apiKey = trimmedKey?.takeIf { it.isNotEmpty() },
            baseUrl = normalizedBase,
            model = trimmedModel,
        )
        _settings.value = container.settingsStore.snapshot()
        showMessage(
            if (container.settingsStore.apiKeyForRequest().isBlank()) {
                "设置已保存；尚未填写 API Key"
            } else {
                "AI 设置已保存在本机"
            }
        )
        return true
    }

    fun clearApiKey() {
        container.settingsStore.clearApiKey()
        _settings.value = container.settingsStore.snapshot()
        showMessage("API Key 已清除")
    }

    fun resetAiEndpointToDefault() {
        container.settingsStore.saveAiConfiguration(
            provider = AiProvider.DEEPSEEK,
            apiKey = null,
            baseUrl = "",
            model = "",
        )
        _settings.value = container.settingsStore.snapshot()
        showMessage("已恢复默认 DeepSeek 接口与模型")
    }

    fun setAiExplanationReasoningEffort(effort: AiExplanationReasoningEffort) {
        container.settingsStore.setAiExplanationReasoningEffort(effort)
        _settings.value = container.settingsStore.snapshot()
    }

    fun setCallAiOnlyWhenLocalFails(enabled: Boolean) {
        container.settingsStore.setCallAiOnlyWhenLocalFails(enabled)
        _settings.value = container.settingsStore.snapshot()
    }

    fun clearAiConnectionTest() {
        aiConnectionTestJob?.cancel()
        aiConnectionTestJob = null
        _aiConnectionTest.value = AiConnectionTestUiState()
    }

    fun testAiConnection(pendingApiKey: String? = null, pendingBaseUrl: String? = null) {
        aiConnectionTestJob?.cancel()
        val snapshot = container.settingsStore.snapshot()
        val effectiveKey = pendingApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: container.settingsStore.apiKeyForRequest()
        val effectiveBaseUrl = pendingBaseUrl ?: snapshot.baseUrl
        _aiConnectionTest.value = AiConnectionTestUiState(isTesting = true, message = "正在检测连接…")
        aiConnectionTestJob = viewModelScope.launch {
            val result = container.aiConnectionTester.test(
                apiKey = effectiveKey,
                baseUrl = effectiveBaseUrl,
            )
            _aiConnectionTest.value = when (result) {
                is AiConnectionTestResult.Success -> AiConnectionTestUiState(
                    isTesting = false,
                    isSuccess = true,
                    message = result.message,
                )
                is AiConnectionTestResult.Failure -> AiConnectionTestUiState(
                    isTesting = false,
                    isSuccess = false,
                    message = result.message,
                )
            }
        }
    }

    suspend fun importQuestionImage(uri: Uri): QuestionImage = withContext(Dispatchers.IO) {
        val input = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri)) { "无法打开图片" }
        container.imageStore.import(input)
    }

    fun releaseQuestionImages(images: List<QuestionImage>) {
        images.forEach(container.imageStore::release)
        viewModelScope.launch(Dispatchers.IO) { repository.cleanImages() }
    }

    suspend fun exportBackup(uri: Uri) = withContext(Dispatchers.IO) {
        val application = getApplication<Application>()
        val temporary = java.io.File.createTempFile("linti-backup-", ".zip", application.cacheDir)
        try {
            temporary.outputStream().use { repository.exportBackup(it) }
            val output = requireNotNull(application.contentResolver.openOutputStream(uri)) { "无法写入备份" }
            output.use { target ->
                temporary.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        target.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            temporary.delete()
        }
    }

    fun startExportBackup(uri: Uri) {
        if (!_backupBusy.compareAndSet(false, true)) {
            showMessage("正在处理备份，请稍候")
            return
        }
        viewModelScope.launch {
            try {
                exportBackup(uri)
                showMessage("备份已导出")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("导出失败：${error.message ?: "无法写入文件"}")
            } finally {
                _backupBusy.value = false
            }
        }
    }

    suspend fun restoreBackup(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val input = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri)) { "无法读取备份" }
            input.use { repository.restoreBackup(it) }
            showMessage("备份已恢复")
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showMessage("备份恢复失败：${error.message ?: "文件格式不正确"}")
            false
        }
    }

    fun startRestoreBackup(uri: Uri) {
        if (!_backupBusy.compareAndSet(false, true)) {
            showMessage("正在处理备份，请稍候")
            return
        }
        viewModelScope.launch {
            try {
                restoreBackup(uri)
            } finally {
                _backupBusy.value = false
            }
        }
    }

    suspend fun prepareBankShareFile(bankId: Long): java.io.File = withContext(Dispatchers.IO) {
        val bank = requireNotNull(repository.getBank(bankId)) { "题库不存在" }
        val shareDir = java.io.File(getApplication<Application>().cacheDir, "shared_banks").apply { mkdirs() }
        shareDir.listFiles()?.forEach { existing ->
            if (existing.isFile && existing.name.endsWith(".zip")) existing.delete()
        }
        val file = java.io.File(shareDir, com.xjb.linti.data.share.BankShareArchive.suggestedFileName(bank.name))
        file.outputStream().use { repository.exportBankShare(bankId, it) }
        file
    }

    fun startExportBankShare(bankId: Long, uri: Uri) {
        if (!_bankShareBusy.compareAndSet(false, true)) {
            showMessage("正在处理题库分享包，请稍候")
            return
        }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val output = requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri)) { "无法写入分享包" }
                    output.use { repository.exportBankShare(bankId, it) }
                }
                showMessage("已导出「${result.bankName}」（${result.questionCount} 题）")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("导出题库失败：${error.message ?: "无法写入文件"}")
            } finally {
                _bankShareBusy.value = false
            }
        }
    }

    fun startImportBankShare(uri: Uri, onImported: ((Long) -> Unit)? = null) {
        if (!_bankShareBusy.compareAndSet(false, true)) {
            showMessage("正在处理题库分享包，请稍候")
            return
        }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val input = requireNotNull(getApplication<Application>().contentResolver.openInputStream(uri)) { "无法读取分享包" }
                    input.use { repository.importBankShare(it) }
                }
                showMessage("已导入分享题库「${result.bankName}」（${result.questionCount} 题）")
                onImported?.invoke(result.bankId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("导入分享题库失败：${error.message ?: "文件格式不正确"}")
            } finally {
                _bankShareBusy.value = false
            }
        }
    }

    fun loadSampleData() {
        viewModelScope.launch {
            val bankId = repository.loadSampleDataIfMissing()
            showMessage(if (bankId != null) "示例题库已载入" else "示例题库已存在")
        }
    }

    fun showMessage(text: String) {
        showToast(UiToastEvent(message = text))
    }

    fun showToast(event: UiToastEvent) {
        _message.value = event.message
        _toastEvents.trySend(event)
    }

    fun setScratchpadStrokes(
        sessionToken: Long,
        questionId: Long,
        strokes: List<com.xjb.linti.ui.components.StrokePath>,
    ) {
        val current = _scratchpadState.value
        val base = if (current.sessionToken == sessionToken) current.strokesByQuestion else emptyMap()
        val updated = if (strokes.isEmpty()) base - questionId else base + (questionId to strokes)
        _scratchpadState.value = ScratchpadSessionState(
            sessionToken = sessionToken,
            strokesByQuestion = updated,
        )
    }

    fun clearScratchpadWithUndo(sessionToken: Long, questionId: Long) {
        val current = _scratchpadState.value
        if (current.sessionToken != sessionToken) return
        val previous = current.strokesByQuestion[questionId].orEmpty()
        if (previous.isEmpty()) return
        _scratchpadState.value = current.copy(strokesByQuestion = current.strokesByQuestion - questionId)
        showToast(
            UiToastEvent(
                message = "已清空本题草稿",
                actionLabel = "撤销",
                durationMs = 5000L,
                onAction = {
                    val latest = _scratchpadState.value
                    if (latest.sessionToken == sessionToken) {
                        _scratchpadState.value = latest.copy(
                            strokesByQuestion = latest.strokesByQuestion + (questionId to previous),
                        )
                    }
                },
            ),
        )
    }

    internal fun ensureQuestionEditSession(
        questionId: Long,
        newBankId: Long?,
        sessionToken: String,
    ) {
        val key = questionId to newBankId
        val existing = _questionEditSession.value
        if (existing != null && existing.key == key && existing.sessionToken == sessionToken) return
        if (existing != null && !existing.saved && !existing.saving && existing.importedImages.isNotEmpty()) {
            releaseQuestionImages(existing.importedImages)
        }
        val pendingSave = questionEditSaveWaiters[key]
        _questionEditSession.value = QuestionEditSessionState(key = key, sessionToken = sessionToken, loading = true)
        viewModelScope.launch {
            pendingSave?.await()
            val loaded = if (newBankId != null) {
                Question(bankId = newBankId, sourceFileName = "手动新增", createdAt = clock.nowMillis())
            } else {
                questionForEdit(questionId)
            }
            val current = _questionEditSession.value
            if (current?.key != key || current.sessionToken != sessionToken) return@launch
            _questionEditSession.value = current.copy(
                original = loaded,
                draft = loaded?.let { q ->
                    DraftQuestion(
                        sourceNumber = q.sourceNumber,
                        type = q.type,
                        stem = q.stem,
                        options = q.options,
                        answer = q.answer,
                        explanation = q.explanation,
                        tags = q.tags,
                        knowledgePoint = q.knowledgePoint,
                        confidence = q.confidence,
                        needsReview = q.needsReview,
                        reviewReasons = q.reviewReasons,
                        sourceFileName = q.sourceFileName,
                        rawSnippet = q.rawSnippet,
                        acceptedAnswers = q.acceptedAnswers,
                        images = q.images,
                    )
                },
                chapterId = loaded?.chapterId,
                bankId = loaded?.bankId,
                loading = false,
            )
        }
    }

    private fun editableQuestionSession(
        key: Pair<Long, Long?>,
        sessionToken: String,
    ): QuestionEditSessionState? = _questionEditSession.value?.takeIf {
        it.key == key && it.sessionToken == sessionToken && !it.saving && !it.saved
    }

    internal fun updateQuestionEditDraft(
        key: Pair<Long, Long?>,
        sessionToken: String,
        draft: DraftQuestion,
    ) {
        val current = editableQuestionSession(key, sessionToken) ?: return
        _questionEditSession.value = current.copy(draft = draft)
    }

    internal fun updateQuestionEditLocation(
        key: Pair<Long, Long?>,
        sessionToken: String,
        bankId: Long?,
        chapterId: Long?,
    ) {
        val current = editableQuestionSession(key, sessionToken) ?: return
        _questionEditSession.value = current.copy(bankId = bankId, chapterId = chapterId)
    }

    internal fun addQuestionEditImage(
        key: Pair<Long, Long?>,
        sessionToken: String,
        uri: Uri,
        cameraFile: java.io.File? = null,
    ) {
        val current = editableQuestionSession(key, sessionToken)
        if (current == null || current.addingImage || (current.draft?.images?.size ?: 4) >= 4) {
            cameraFile?.delete()
            return
        }
        _questionEditSession.value = current.copy(addingImage = true)
        viewModelScope.launch {
            try {
                val image = importQuestionImage(uri)
                val latest = _questionEditSession.value
                if (latest == null || latest.key != key || latest.sessionToken != sessionToken) {
                    releaseQuestionImages(listOf(image))
                } else {
                    _questionEditSession.value = latest.copy(
                        importedImages = latest.importedImages + image,
                        draft = latest.draft?.let { it.copy(images = it.images + image) },
                        addingImage = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val latest = _questionEditSession.value
                if (latest?.key == key && latest.sessionToken == sessionToken) {
                    _questionEditSession.value = latest.copy(addingImage = false)
                }
                showMessage("添加图片失败：${error.message ?: "无法读取图片"}")
            } finally {
                cameraFile?.delete()
            }
        }
    }

    internal fun saveQuestionEditSession(
        key: Pair<Long, Long?>,
        sessionToken: String,
    ) {
        val current = editableQuestionSession(key, sessionToken) ?: return
        if (current.addingImage) return
        val currentDraft = current.draft ?: return
        val original = current.original ?: return
        if (currentDraft.stem.isBlank()) {
            showMessage("题干不能为空")
            return
        }
        if (currentDraft.type == QuestionType.ESSAY && currentDraft.answer.isBlank()) {
            showMessage("请填写参考答案")
            return
        }
        if (currentDraft.type == QuestionType.FILL && currentDraft.acceptedAnswers.isNotEmpty()) {
            val blanks = Regex("_{2,}|＿{2,}|（\\s*）|\\(\\s*\\)").findAll(currentDraft.stem).count()
            if (blanks != currentDraft.acceptedAnswers.size || currentDraft.acceptedAnswers.any { it.isEmpty() || it.any(String::isBlank) }) {
                showMessage("空数与答案数不一致，或答案为空")
                return
            }
        }
        if ((currentDraft.type == QuestionType.SINGLE || currentDraft.type == QuestionType.MULTI) &&
            currentDraft.options.isEmpty()
        ) {
            showMessage("请至少保留一个选项")
            return
        }
        _questionEditSession.value = current.copy(saving = true)
        val importedImages = current.importedImages
        val saveCompletion = CompletableDeferred<Unit>()
        questionEditSaveWaiters[key] = saveCompletion
        viewModelScope.launch {
            var saved = false
            var errorMessage: String? = null
            try {
                val merged = original.copy(
                    sourceNumber = currentDraft.sourceNumber,
                    type = currentDraft.type,
                    stem = currentDraft.stem,
                    options = if (currentDraft.type == QuestionType.ESSAY) emptyList() else currentDraft.options,
                    answer = currentDraft.answer,
                    explanation = currentDraft.explanation,
                    tags = currentDraft.tags,
                    knowledgePoint = currentDraft.knowledgePoint,
                    confidence = currentDraft.confidence,
                    needsReview = currentDraft.needsReview,
                    reviewReasons = currentDraft.reviewReasons,
                    sourceFileName = currentDraft.sourceFileName,
                    rawSnippet = currentDraft.rawSnippet,
                    acceptedAnswers = if (currentDraft.type == QuestionType.FILL) currentDraft.acceptedAnswers else emptyList(),
                    images = currentDraft.images,
                    chapterId = current.chapterId,
                    bankId = current.bankId ?: original.bankId,
                )
                saved = saveQuestionEdit(merged)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppViewModel", "saveQuestionEditSession failed", error)
                errorMessage = error.message?.takeIf { it.isNotBlank() }
            } finally {
                try {
                    val latest = _questionEditSession.value
                    if (latest?.key == key && latest.sessionToken == sessionToken) {
                        _questionEditSession.value = latest.copy(
                            saving = false,
                            saved = saved || latest.saved,
                            savedEventToken = if (saved) questionEditSavedSeq.incrementAndGet() else latest.savedEventToken,
                        )
                    }
                    val sessionStillOpen = _questionEditSession.value?.let {
                        it.key == key && it.sessionToken == sessionToken
                    } == true
                    if (saved || !sessionStillOpen) {
                        releaseQuestionImages(importedImages)
                    }
                } finally {
                    saveCompletion.complete(Unit)
                    questionEditSaveWaiters.remove(key, saveCompletion)
                }
            }
            if (saved) {
                showMessage("已保存")
            } else {
                showMessage(if (errorMessage != null) "保存失败：$errorMessage" else "保存失败，请重试")
            }
        }
    }

    internal fun consumeQuestionEditSavedEvent(
        key: Pair<Long, Long?>,
        sessionToken: String,
        token: Long,
    ) {
        val current = _questionEditSession.value ?: return
        if (current.key == key && current.sessionToken == sessionToken && current.savedEventToken == token) {
            _questionEditSession.value = current.copy(savedEventToken = 0L)
        }
    }

    internal fun closeQuestionEditSession(
        key: Pair<Long, Long?>,
        sessionToken: String,
    ) {
        val current = _questionEditSession.value ?: return
        if (current.key != key || current.sessionToken != sessionToken) return
        if (!current.saved && !current.saving && current.importedImages.isNotEmpty()) {
            releaseQuestionImages(current.importedImages)
        }
        _questionEditSession.value = null
    }

    /**
     * 从 Composable 启动长耗时任务：生命周期归 ViewModel（viewModelScope），
     * 不随 composition 销毁 / 转屏 / 跳转设置页而取消。
     */
    fun launchTask(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun publishImportBatchNotice(notice: ImportBatchNotice) {
        _importBatchNotice.value = notice.copy(id = ++importBatchNoticeSeq)
    }

    fun consumeImportBatchNotice(id: Long) {
        if (_importBatchNotice.value?.id == id) _importBatchNotice.value = null
    }

    // ===== 局域网 Web 刷题 =====

    fun startLanWebServer() = lanWebCoordinator.startServer()
    fun stopLanWebServer() = lanWebCoordinator.stopServer()
    fun refreshLanWebCredentials() = lanWebCoordinator.refreshCredentials()
    fun selectLanWebAddress(index: Int) = lanWebCoordinator.selectAddress(index)
    fun refreshLanWebAddresses() = lanWebCoordinator.refreshAddresses()
    fun setLanWebNotificationPermissionDenied(denied: Boolean) = lanWebCoordinator.setNotificationPermissionDenied(denied)
    fun dismissLanWebError() = lanWebCoordinator.dismissError()
    fun dismissLanWebIdleNotice() = lanWebCoordinator.dismissIdleNotice()

    override fun onCleared() {
        importOcr.onCleared()
        lanWebCoordinator.onCleared()
        super.onCleared()
    }

    private fun queryDisplayName(uri: Uri): String? {
        val resolver = getApplication<Application>().contentResolver
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                }
        }.getOrNull()
    }

    class Factory(
        private val application: Application,
        private val container: AppContainer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(LintiViewModel::class.java))
            return LintiViewModel(application, container) as T
        }
    }
}
