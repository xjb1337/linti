package com.xjb.linti.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.repo.ExamDraftSummary
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.TodayReviewSummary
import com.xjb.linti.ui.ImportNavigationTarget
import com.xjb.linti.ui.ImportTaskStatus
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiProgressRing
import com.xjb.linti.ui.components.LintiPulseSkeleton
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.components.ThinDivider
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiPressIndication
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import com.xjb.linti.ui.theme.LocalFloatingBottomBarPadding
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

internal fun resolveActiveBank(
    banks: List<BankSummary>,
    preferredBankId: Long?,
): BankSummary? {
    if (banks.isEmpty()) return null
    preferredBankId?.let { id ->
        banks.firstOrNull { it.id == id }?.let { return it }
    }
    return banks.maxWithOrNull(
        compareBy<BankSummary> { it.lastOpenedAt ?: Long.MIN_VALUE }
            .thenBy { it.updatedAt },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    viewModel: LintiViewModel,
    onReview: () -> Unit,
    onImageOcr: () -> Unit = {},
    onPdfOcr: () -> Unit = {},
    onOpenBank: (Long) -> Unit,
    onAiQuestions: () -> Unit = {},
    onQuiz: () -> Unit = {},
    onSearch: () -> Unit = {},
    onExamSetup: (Long) -> Unit = {},
    onOpenBanks: () -> Unit = {},
    onWrongBook: (Long?) -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onFlashcards: () -> Unit = {},
    onStats: () -> Unit = {},
    activeBankId: Long? = null,
    onSelectActiveBank: (Long) -> Unit = {},
    onPasteImport: () -> Unit = {},
    onChapters: (Long) -> Unit = {},
    onTopicPractice: (Long?) -> Unit = {},
    onRecite: (Long?) -> Unit = {},
    onFavorites: (Long?) -> Unit = {},
    onNotes: (Long?) -> Unit = {},
    onPastPapers: (Long) -> Unit = {},
    onExamHistory: () -> Unit = {},
    onSplitImport: () -> Unit = {},
) {
    val context = LocalContext.current
    val palette = LocalLintiPalette.current

    val pendingReviews by viewModel.pendingImportReviews.collectAsStateWithLifecycle()
    val importTasks by viewModel.importTasks.collectAsStateWithLifecycle()
    val lastPractice by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
    val examDrafts by viewModel.examDrafts.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val dailyNewCards by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val reviewClockTicker = remember {
        kotlinx.coroutines.flow.flow {
            var tick = 0L
            emit(tick)
            while (true) {
                kotlinx.coroutines.delay(60_000L)
                emit(++tick)
            }
        }
    }
    val todayReviewFlow = remember(dailyNewCards) {
        viewModel.observeTodayReviewSummary(dailyNewCards, reviewClockTicker)
    }
    val todayReview by todayReviewFlow.collectAsStateWithLifecycle(initialValue = null)
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var localActiveBankId by rememberSaveable { mutableStateOf<Long?>(null) }
    var importMethod by rememberSaveable { mutableStateOf(ImportMethod.LOCAL_ONLY) }
    val requestedBankId = localActiveBankId ?: activeBankId
    val activeBank = remember(banks, requestedBankId) {
        if (requestedBankId != null) {
            banks.firstOrNull { it.id == requestedBankId }
        } else {
            resolveActiveBank(banks, null)
        }
    }
    LaunchedEffect(banks, localActiveBankId) {
        val selected = localActiveBankId
        if (selected != null && banks.none { it.id == selected }) {
            localActiveBankId = null
        }
    }

    var showBankPicker by rememberSaveable { mutableStateOf(false) }
    var showImportSheet by rememberSaveable { mutableStateOf(false) }
    var showImportQueueSheet by rememberSaveable { mutableStateOf(false) }
    var pendingKind by rememberSaveable { mutableStateOf(DocumentKind.TXT) }
    var restartBankId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val loadedTodayReview = todayReview
    val flashcardDueCount = if (banks.isEmpty() || loadedTodayReview == null) 0 else loadedTodayReview.dueFlashcardIds.size
    var studySummary by remember { mutableStateOf<StudySummary?>(null) }
    val importTilesPerRow = if (LocalConfiguration.current.screenWidthDp < 340 || LocalDensity.current.fontScale >= 1.25f) 2 else 3

    LaunchedEffect(banks.size, attemptCount, dailyStudyGoal) {
        studySummary = if (banks.isNotEmpty()) viewModel.studySummary() else null
    }

    LaunchedEffect(viewModel) {
        viewModel.importNavigation.collect { target ->
            showImportSheet = false
            if (target == ImportNavigationTarget.REVIEW) {
                onReview()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (viewModel.importTasks.value.foregroundTask != null) {
                viewModel.backgroundImport()
            }
        }
    }

    fun handleUri(uri: Uri, kind: DocumentKind) {
        showImportSheet = false
        val needsKey = kind in setOf(DocumentKind.IMAGE, DocumentKind.CAMERA) ||
            (importMethod == ImportMethod.AI_ONLY && kind != DocumentKind.PDF)
        if (needsKey && !settings.hasApiKey) {
            viewModel.showMessage(
                if (kind in setOf(DocumentKind.IMAGE, DocumentKind.CAMERA)) {
                    "请先在「AI 服务」中填写支持识图的模型 API Key"
                } else {
                    "请先在「AI 服务」中填写 API Key"
                },
            )
            onOpenAiSettings()
            return
        }
        when (kind) {
            DocumentKind.IMAGE, DocumentKind.CAMERA -> viewModel.startImageImport(uri, kind)
            else -> viewModel.startImport(uri, kind, importMethod)
        }
    }

    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            handleUri(uri, resolveDocumentKind(context, uri, pendingKind))
        }
    }

    val imageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            showImportSheet = false
            if (!settings.hasApiKey) {
                viewModel.showMessage("请先在「AI 服务」中填写支持识图的模型 API Key")
                onOpenAiSettings()
            } else {
                viewModel.startImageImportBatch(uris, DocumentKind.IMAGE)
            }
        }
    }

    val anyDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            handleUri(uri, resolveDocumentKind(context, uri, DocumentKind.TXT))
        }
    }

    fun openDocumentKind(kind: DocumentKind) {
        if (importMethod == ImportMethod.AI_ONLY && !settings.hasApiKey &&
            kind !in setOf(DocumentKind.PDF, DocumentKind.IMAGE, DocumentKind.CAMERA)
        ) {
            viewModel.showMessage("请先在「AI 服务」中填写 API Key")
            showImportSheet = false
            onOpenAiSettings()
            return
        }
        pendingKind = kind
        documentLauncher.launch(mimeTypesForDocumentKind(kind))
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val photo = cameraPath?.let(::File)
        cameraPath = null
        if (photo != null) {
            val appContext = context.applicationContext
            if (success) {
                showImportSheet = false
                if (!settings.hasApiKey) {
                    viewModel.launchTask { photo.delete() }
                    viewModel.showMessage("请先在「AI 服务」中填写支持识图的模型 API Key")
                    onOpenAiSettings()
                } else {
                    val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", photo)
                    viewModel.startImageImport(uri, DocumentKind.CAMERA, tempFileToDelete = photo)
                }
            } else {
                viewModel.launchTask { photo.delete() }
            }
        }
    }

    fun openAnyDocument() {
        anyDocumentLauncher.launch(ALL_UPLOAD_MIME_TYPES)
    }

    fun openCamera() {
        if (cameraPath != null) return
        try {
            val directory = File(context.cacheDir, "camera").apply { mkdirs() }
            val photo = File.createTempFile("linti_camera_", ".jpg", directory)
            cameraPath = photo.absolutePath
            cameraLauncher.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photo))
        } catch (_: android.content.ActivityNotFoundException) {
            cameraPath?.let { File(it).delete() }
            cameraPath = null
            viewModel.showMessage("没有可用的相机应用，可从文件中选择图片")
        } catch (_: java.io.IOException) {
            viewModel.showMessage("无法创建拍照文件，请检查剩余空间")
        }
    }

    fun startSequenceFor(bank: BankSummary) {
        if (bank.questionCount <= 0) {
            viewModel.showMessage("当前题库暂无题目")
            return
        }
        if (bank.sequenceAnsweredCount >= bank.questionCount) {
            restartBankId = bank.id
            return
        }
        viewModel.launchTask {
            val result = viewModel.startSequenceQuiz(bank.id)
            if (result.started) onQuiz()
            else viewModel.showMessage(result.message ?: "无法开始练习")
        }
    }

    fun startRandomFor(bank: BankSummary) {
        if (bank.questionCount <= 0) {
            viewModel.showMessage("当前题库暂无题目")
            return
        }
        viewModel.launchTask {
            val count = bank.questionCount.coerceIn(1, 20)
            val result = viewModel.startTopicQuiz(
                bankIds = setOf(bank.id),
                types = QuestionType.entries.toSet(),
                count = count,
            )
            if (result.started) onQuiz()
            else viewModel.showMessage(result.message ?: "无法开始随机练习")
        }
    }

    val resumeForActiveBank = remember(lastPractice, activeBank) {
        val session = lastPractice ?: return@remember null
        if (activeBank != null && session.bankId == activeBank.id) session else null
    }
    val activeExamDrafts = examDrafts.orEmpty()
    var canUndoDismiss by remember { mutableStateOf(false) }
    LaunchedEffect(canUndoDismiss, lastPractice) {
        if (canUndoDismiss && lastPractice == null) {
            kotlinx.coroutines.delay(6000)
            canUndoDismiss = false
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home-list"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 24.dp + LocalFloatingBottomBarPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶栏：当前题库切换胶囊 + 搜题 + 统一「+ 导题」入口
        item(key = "home-top-bar") {
            HomeTopBar(
                activeBank = activeBank,
                onSwitchBank = { showBankPicker = true },
                onSearch = onSearch,
                onImport = { showImportSheet = true },
            )
        }
        if (canUndoDismiss && lastPractice == null) {
            item(key = "undo-resume", contentType = "notice") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已移除续练入口", Modifier.weight(1f))
                    OutlinedActionButton("撤销", onClick = {
                        viewModel.undoDismissPractice()
                        canUndoDismiss = false
                    }, compact = true)
                }
            }
        }
        if (lastPractice != null && resumeForActiveBank == null) {
            item(key = "other-bank-resume", contentType = "resume") {
                OutlinedActionButton(
                    "继续上次练习 · " + lastPractice?.bankName.orEmpty(),
                    onClick = {
                        viewModel.launchTask {
                            val result = viewModel.resumeLastPractice()
                            if (result.started) onQuiz() else viewModel.showMessage(result.message ?: "无法继续练习")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (activeExamDrafts.isNotEmpty()) {
            item(key = "home-active-exams") {
                ActiveExamDraftsCard(
                    drafts = activeExamDrafts,
                    banks = banks,
                    onResume = { bankId ->
                        viewModel.launchTask {
                            val result = viewModel.resumeExam(bankId)
                            if (result.started) onQuiz()
                            else viewModel.showMessage(result.message ?: "无法继续考试")
                        }
                    },
                )
            }
        }

        // 条件待处理提醒条：仅在存在后台导入任务 / 失败任务且导入面板关闭时出现
        if (!showImportSheet && (
                importTasks.tasks.any { it.status != ImportTaskStatus.FAILED && it.isBackgrounded } ||
                    importTasks.failedTasks.isNotEmpty()
                )
        ) {
            item(key = "background-import-banner") {
                ImportTasksStatusBlock(
                    importTasks = importTasks,
                    onCancelTask = viewModel::cancelImportTask,
                    onRetryTask = viewModel::retryImportTask,
                    onDismissTask = viewModel::dismissImportTask,
                    onOpenAiSettings = onOpenAiSettings,
                    onOpenQueue = { showImportQueueSheet = true },
                    onReplaceFile = { showImportSheet = true },
                    showOnlyBackgroundOrFailed = true,
                )
            }
        }

        if (pendingReviews.isNotEmpty()) {
            item(key = "pending-reviews-banner") {
                val latest = pendingReviews.first()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.warningSoft)
                        .clickable(role = Role.Button) {
                            viewModel.launchTask {
                                if (viewModel.openImportJobForReview(latest.id)) onReview()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                        .testTag("home-pending-review-banner"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "待校对 ${pendingReviews.size}",
                        color = palette.warning,
                        background = palette.surface.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = latest.fileName,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (activeBank != null) {
            val todayAnswered = studySummary?.todayAnswered ?: 0
            val streakDays = studySummary?.streakDays ?: 0

            // 深墨高对比主焦点卡（进度 + 今日目标/连续天数一体化 + 单主按钮）
            item(key = "home-hero") {
                ActiveBankHeroCard(
                    bank = activeBank,
                    resumeSession = resumeForActiveBank,
                    todayAnswered = todayAnswered,
                    dailyGoal = dailyStudyGoal,
                    streakDays = streakDays,
                    onDismissResume = { viewModel.dismissLastPractice(); canUndoDismiss = true },
                    onPrimaryAction = {
                        if (resumeForActiveBank != null) {
                            viewModel.launchTask {
                                val result = viewModel.resumeLastPractice()
                                if (result.started) onQuiz()
                                else viewModel.showMessage(result.message ?: "无法继续练习")
                            }
                        } else {
                            startSequenceFor(activeBank)
                        }
                    },
                    onOpenStats = onStats,
                    onOpenBankDetail = { onOpenBank(activeBank.id) },
                )
            }

            if (loadedTodayReview != null && loadedTodayReview.distinctTotal > 0) {
                item(key = "home-today-review") {
                    LintiCard(
                        shapeRadius = 16.dp,
                        modifier = Modifier.fillMaxWidth().testTag("home-today-review-card"),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "今日复习 · 全部题库",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                )
                                val overlapHint = if (loadedTodayReview.overlapCount > 0) {
                                    " · 同一题只计一次"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "去重后 ${loadedTodayReview.distinctTotal} 题$overlapHint",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                )
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedActionButton(
                                    text = "错题 ${loadedTodayReview.pendingWrongIds.size} 道",
                                    onClick = {
                                        if (loadedTodayReview.pendingWrongIds.isNotEmpty()) {
                                            viewModel.launchTask {
                                                val result = viewModel.startWrongQuiz(
                                                    questionIds = loadedTodayReview.pendingWrongIds,
                                                )
                                                if (result.started) onQuiz()
                                                else viewModel.showMessage(result.message ?: "暂无可复习错题")
                                            }
                                        }
                                    },
                                    enabled = loadedTodayReview.pendingWrongIds.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                )
                                OutlinedActionButton(
                                    text = "到期闪卡 ${loadedTodayReview.dueFlashcardIds.size} 张",
                                    onClick = onFlashcards,
                                    enabled = loadedTodayReview.dueFlashcardIds.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                            if (loadedTodayReview.overlapCount > 0) {
                                Text(
                                    text = "有 ${loadedTodayReview.overlapCount} 题同时是错题和到期闪卡",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // 核心训练 2×2 卡片（无重复入口：章节 / 模拟考 / 闪卡 / 错题本）
            item(key = "home-practice-grid") {
                CorePracticeBentoGrid(
                    bank = activeBank,
                    flashcardDueCount = flashcardDueCount,
                    onChapters = { onChapters(activeBank.id) },
                    onExam = { onExamSetup(activeBank.id) },
                    onFlashcards = onFlashcards,
                    onWrongBook = { onWrongBook(activeBank.id) },
                )
            }

            // AI 出题专属入口
            item(key = "home-ai-banner") {
                AiStudioEntryCard(onClick = onAiQuestions)
            }

            // 4×2 极简紧凑工具坞（一屏全可达）
            item(key = "home-tools-strip") {
                CompactQuickToolsCard(
                    favoriteCount = activeBank.favoriteCount,
                    noteCount = activeBank.noteCount,
                    onRandom = { startRandomFor(activeBank) },
                    onTopic = { onTopicPractice(activeBank.id) },
                    onRecite = { onRecite(activeBank.id) },
                    onPastPapers = { onPastPapers(activeBank.id) },
                    onFavorites = { onFavorites(activeBank.id) },
                    onNotes = { onNotes(activeBank.id) },
                    onExamHistory = onExamHistory,
                    onBankDetail = { onOpenBank(activeBank.id) },
                )
            }
        } else {
            // 无题库引导态
            item(key = "home-onboarding") {
                EmptyWorkbenchOnboardingCard(
                    onPasteImport = onPasteImport,
                    onFileImport = ::openAnyDocument,
                    onLoadSample = viewModel::loadSampleData,
                    onAiQuestions = onAiQuestions,
                )
            }
        }
    }

    if (showBankPicker) {
        BankSwitcherSheet(
            banks = banks,
            activeBankId = activeBank?.id,
            onSelect = { bank ->
                localActiveBankId = bank.id
                onSelectActiveBank(bank.id)
                showBankPicker = false
            },
            onManageBanks = {
                showBankPicker = false
                onOpenBanks()
            },
            onDismiss = { showBankPicker = false },
        )
    }

    val pendingRestartId = restartBankId
    if (pendingRestartId != null) {
        LintiConfirmationSheet(
            title = "重新开始一轮？",
            message = "本轮顺序进度将清零，历史作答记录保留。",
            confirmLabel = "重新开始",
            onDismiss = { restartBankId = null },
            onConfirm = {
                restartBankId = null
                viewModel.launchTask {
                    viewModel.restartSequenceRound(pendingRestartId)
                    val result = viewModel.startSequenceQuiz(pendingRestartId)
                    if (result.started) onQuiz() else viewModel.showMessage(result.message ?: "无法开始练习")
                }
            },
        )
    }

    if (showImportSheet) {
        LintiSheet(title = "导入题目", onDismiss = { showImportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                HomeImportCard(
                    method = importMethod,
                    onMethodChange = { importMethod = it },
                    importTilesPerRow = importTilesPerRow,
                    hasApiKey = settings.hasApiKey,
                    importTasks = importTasks,
                    onOpenCamera = {
                        showImportSheet = false
                        openCamera()
                    },
                    onOpenAnyDocument = {
                        showImportSheet = false
                        openAnyDocument()
                    },
                    onOpenSplitImport = {
                        showImportSheet = false
                        onSplitImport()
                    },
                    onManualEntry = {
                        showImportSheet = false
                        viewModel.launchTask {
                            if (viewModel.startManualEntry()) onReview()
                        }
                    },
                    onOpenDocumentKind = { kind ->
                        showImportSheet = false
                        openDocumentKind(kind)
                    },
                    onOpenImages = {
                        showImportSheet = false
                        imageLauncher.launch(arrayOf("image/*"))
                    },
                    onOpenAiSettings = {
                        showImportSheet = false
                        onOpenAiSettings()
                    },
                    onOpenOcrSource = {},
                    onCancelActiveImport = viewModel::cancelActiveImport,
                    onClearImportError = viewModel::clearImportProgressError,
                    onRetryFile = viewModel::retryFileImport,
                    onCancelTask = viewModel::cancelImportTask,
                    onRetryTask = viewModel::retryImportTask,
                    onDismissTask = viewModel::dismissImportTask,
                    onOpenQueue = {
                        showImportSheet = false
                        showImportQueueSheet = true
                    },
                    onReplaceFile = { showImportSheet = true },
                    onPasteImport = {
                        showImportSheet = false
                        onPasteImport()
                    },
                    onAiQuestions = {
                        showImportSheet = false
                        onAiQuestions()
                    },
                )
            }
        }
    }

    val foregroundTask = importTasks.foregroundTask
    if (foregroundTask != null) {
        LintiSheet(
            title = "正在导入题目",
            onDismiss = { viewModel.backgroundImportTask(foregroundTask.taskId) },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (foregroundTask.fileName.isNotBlank()) {
                            Text(
                                text = foregroundTask.fileName,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = foregroundTask.progressText.ifBlank {
                                if (foregroundTask.status == ImportTaskStatus.QUEUED) {
                                    if (foregroundTask.queuePosition > 0) {
                                        "排队中（第 ${foregroundTask.queuePosition} 位）…"
                                    } else {
                                        "排队等待中…"
                                    }
                                } else {
                                    "正在处理文件，请稍候…"
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    LintiPulseSkeleton(
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                        cornerRadius = 6.dp,
                    )
                    LintiPulseSkeleton(
                        modifier = Modifier.fillMaxWidth(0.72f).height(10.dp),
                        cornerRadius = 5.dp,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedActionButton(
                        text = "取消导入",
                        onClick = { viewModel.cancelImportTask(foregroundTask.taskId) },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryActionButton(
                        text = "后台继续",
                        onClick = { viewModel.backgroundImportTask(foregroundTask.taskId) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showImportQueueSheet) {
        ImportTasksQueueSheet(
            importTasks = importTasks,
            onCancelTask = viewModel::cancelImportTask,
            onRetryTask = viewModel::retryImportTask,
            onDismissTask = viewModel::dismissImportTask,
            onCancelAll = viewModel::cancelAllImports,
            onClearFailed = {
                importTasks.failedTasks.forEach { viewModel.dismissImportTask(it.taskId) }
            },
            onOpenAiSettings = onOpenAiSettings,
            onReplaceFile = { showImportSheet = true },
            onDismiss = { showImportQueueSheet = false },
        )
    }
}

@Composable
private fun HomeTopBar(
    activeBank: BankSummary?,
    onSwitchBank: () -> Unit,
    onSearch: () -> Unit,
    onImport: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val filledIcons = LocalLintiFilledIcons.current
    val isDark = palette.background.luminance() < 0.25f
    val pillBg = if (isDark) palette.primary else palette.heroContainer
    val pillFg = if (isDark) palette.onPrimary else palette.onHeroContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (activeBank != null) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LintiPressIndication.Button,
                            role = Role.Button,
                            onClick = onSwitchBank,
                        )
                        .padding(end = 8.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("home-bank-switcher"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(palette.primary),
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        text = activeBank.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        if (filledIcons) Icons.Filled.KeyboardArrowDown else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "切换题库",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        } else {
            Text(
                text = "临题",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        val searchInteraction = remember { MutableInteractionSource() }
        IconButton(
            onClick = onSearch,
            interactionSource = searchInteraction,
            modifier = Modifier
                .size(48.dp)
                .indication(searchInteraction, LintiPressIndication.Button)
                .testTag("home-search-button"),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (filledIcons) Icons.Filled.Search else Icons.Outlined.Search,
                    contentDescription = "搜题",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        TopBarImportPill(
            onClick = onImport,
            filled = filledIcons,
            modifier = Modifier.testTag("home-import-trigger"),
        )
    }
}

@Composable
internal fun TopBarImportPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = LocalLintiFilledIcons.current,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val pillBg = if (isDark) palette.primary else palette.heroContainer
    val pillFg = if (isDark) palette.onPrimary else palette.onHeroContainer
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LintiPressIndication.Button,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .clip(CircleShape)
                .background(pillBg)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                if (filled) Icons.Filled.Add else Icons.Outlined.Add,
                contentDescription = null,
                tint = pillFg,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "导题",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = pillFg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ActiveExamDraftsCard(
    drafts: List<ExamDraftSummary>,
    banks: List<BankSummary>,
    onResume: (Long) -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier
            .fillMaxWidth(),
        containerColor = palette.warningSoft,
        borderColor = palette.warning.copy(alpha = 0.35f),
        shapeRadius = 16.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "模拟考试进行中",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            drafts.forEach { draft ->
                val bankName = banks.firstOrNull { it.id == draft.bankId }?.name ?: "题库"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = bankName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "可继续作答或完成自评，限时考试收卷前持续计时",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = LintiPressIndication.Button,
                                role = Role.Button,
                            ) { onResume(draft.bankId) },
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.Surface(
                            shape = CircleShape,
                            color = palette.surface.copy(alpha = 0.85f),
                            border = androidx.compose.foundation.BorderStroke(
                                LintiBorders.hairline,
                                palette.warning.copy(alpha = 0.45f),
                            ),
                        ) {
                            Text(
                                text = "继续考试",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.warning,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveBankHeroCard(
    bank: BankSummary,
    resumeSession: PracticeSessionDescriptor?,
    todayAnswered: Int,
    dailyGoal: Int?,
    streakDays: Int,
    onDismissResume: () -> Unit,
    onPrimaryAction: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenBankDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val isDark = palette.background.luminance() < 0.25f
    val sequenceProgress = if (bank.questionCount > 0) {
        (bank.sequenceAnsweredCount.toFloat() / bank.questionCount).coerceIn(0f, 1f)
    } else {
        0f
    }
    val completed = resumeSession == null &&
        bank.questionCount > 0 &&
        bank.sequenceAnsweredCount >= bank.questionCount
    val resumeTotal = resumeSession?.let { session ->
        if (session.mode == PracticeMode.SEQUENCE) session.versions.size.takeIf { it > 0 } ?: bank.questionCount else session.totalCount
    } ?: 0
    val resumeNumber = resumeSession?.let { session ->
        if (resumeTotal > 0) {
            (session.currentIndex + 1).coerceIn(1, resumeTotal)
        } else {
            session.currentIndex + 1
        }
    } ?: 0
    val resumeHasTotal = resumeSession != null && resumeTotal > 0
    val completedCount = when {
        resumeSession == null -> bank.sequenceAnsweredCount
        resumeSession.versions.isNotEmpty() -> resumeSession.committedIds.size
        resumeSession.mode == PracticeMode.SEQUENCE -> bank.sequenceAnsweredCount
        else -> null
    }
    val progress = if (resumeSession != null) {
        if (resumeTotal > 0) {
            ((completedCount ?: 0).toFloat() / resumeTotal).coerceIn(0f, 1f)
        } else {
            0f
        }
    } else {
        sequenceProgress
    }
    val ringVisible = resumeSession == null
    val primaryLabel = when {
        resumeSession != null -> "继续上次练习"
        completed -> "重新开始一轮"
        bank.sequenceAnsweredCount > 0 -> "继续顺序练习"
        else -> "开始顺序练习"
    }
    val ctaContainer = if (isDark) palette.primary else palette.onHeroContainer
    val ctaContent = if (isDark) palette.onPrimary else palette.heroContainer

    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-hero-card"),
        containerColor = palette.heroContainer,
        shapeRadius = 24.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onOpenBankDetail),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (resumeSession != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = if (resumeHasTotal) {
                                    "${resumeSession.mode.label} · 第 $resumeNumber/$resumeTotal 题"
                                } else {
                                    "${resumeSession.mode.label} · 第 $resumeNumber 题"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.heroAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            val dismissInteraction = remember { MutableInteractionSource() }
                            IconButton(
                                onClick = onDismissResume,
                                interactionSource = dismissInteraction,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .indication(dismissInteraction, LintiPressIndication.Button),
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "忽略上次进度",
                                    tint = palette.heroSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (completed) "顺序练习 · 本轮已完成" else "顺序练习 · 当前题库进度",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (completed) palette.heroSuccess else palette.heroSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = completedCount?.toString() ?: "—",
                            style = MaterialTheme.typography.displaySmall,
                            color = palette.onHeroContainer,
                        )
                        if (resumeSession == null || resumeHasTotal) {
                            Text(
                                text = " / ${if (resumeSession != null) resumeTotal else bank.questionCount} 题已做",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = palette.heroSecondary,
                                modifier = Modifier.padding(bottom = 5.dp),
                            )
                        } else {
                            Text(
                                text = " 题",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = palette.heroSecondary,
                                modifier = Modifier.padding(bottom = 5.dp),
                            )
                        }
                    }
                }
                if (ringVisible) {
                    Spacer(Modifier.width(12.dp))
                    LintiProgressRing(
                        progress = progress,
                        centerText = (progress * 100).toInt().toString() + "%",
                        size = 72.dp,
                        strokeWidth = 6.5.dp,
                        trackColor = palette.onHeroContainer.copy(alpha = 0.14f),
                        progressColor = if (completed) palette.heroSuccess else palette.heroAccent,
                        centerTextColor = palette.onHeroContainer,
                        progressDescription = "当前题库顺序进度 " + (progress * 100).toInt() + "%",
                        animateOnEnter = true,
                        modifier = Modifier.testTag("home-progress-ring"),
                    )
                }
            }

            if (resumeSession != null && completedCount != null) {
                SimpleProgressBar(progress = progress, height = 5.dp, progressColor = palette.heroAccent,
                    trackColor = palette.onHeroContainer.copy(alpha = 0.14f))
            }
            // 今日目标与学习状态整合条（无套娃卡片）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.onHeroContainer.copy(alpha = 0.08f))
                    .clickable(role = Role.Button, onClick = onOpenStats)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
                    .testTag("home-daily-goal-card"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (dailyGoal != null) {
                    val reached = todayAnswered >= dailyGoal
                    Text(
                        text = "今日目标",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.heroSecondary,
                        maxLines = 1,
                    )
                    Text(
                        text = "$todayAnswered / $dailyGoal 题",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onHeroContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (reached) "已达标" else "还差 ${dailyGoal - todayAnswered} 题",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (reached) palette.heroSuccess else palette.heroAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "今日已练 $todayAnswered 题",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.onHeroContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(palette.heroSecondary.copy(alpha = 0.6f)),
                    )
                    Text(
                        text = "待复习错题 ${bank.pendingWrongCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (bank.pendingWrongCount > 0) palette.heroError else palette.heroSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (streakDays > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            Icons.Outlined.LocalFireDepartment,
                            contentDescription = null,
                            tint = palette.heroWarning,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "${streakDays}天",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.onHeroContainer,
                        )
                    }
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = "查看统计",
                    tint = palette.heroSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }

            // 单主 CTA 按钮
            val interaction = remember { MutableInteractionSource() }
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPrimaryAction()
                },
                interactionSource = interaction,
                enabled = bank.questionCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .indication(interaction, LintiPressIndication.Button)
                    .heightIn(min = 50.dp),
                shape = CircleShape,
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ctaContainer,
                    contentColor = ctaContent,
                    disabledContainerColor = palette.onHeroContainer.copy(alpha = 0.16f),
                    disabledContentColor = palette.heroSecondary,
                ),
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = primaryLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CorePracticeBentoGrid(
    bank: BankSummary,
    flashcardDueCount: Int,
    onChapters: () -> Unit,
    onExam: () -> Unit,
    onFlashcards: () -> Unit,
    onWrongBook: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-practice-grid"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CoreBentoCard(
                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                title = "章节练习",
                caption = "共 ${bank.questionCount} 题",
                iconColor = palette.primary,
                iconBackground = palette.primarySoft,
                onClick = onChapters,
                modifier = Modifier.weight(1f),
            )
            CoreBentoCard(
                icon = StudyFeature.EXAM.icon,
                title = "模拟考试",
                caption = "计时交卷判分",
                iconColor = StudyFeature.EXAM.iconColor(palette),
                iconBackground = StudyFeature.EXAM.iconBackground(palette),
                onClick = onExam,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CoreBentoCard(
                icon = StudyFeature.FLASHCARDS.icon,
                title = "智能闪卡",
                caption = if (flashcardDueCount > 0) "$flashcardDueCount 张待复习" else "间隔记忆复习",
                iconColor = StudyFeature.FLASHCARDS.iconColor(palette),
                iconBackground = StudyFeature.FLASHCARDS.iconBackground(palette),
                badge = flashcardDueCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                badgeColor = palette.aiAccent,
                badgeBackground = palette.aiSoft,
                onClick = onFlashcards,
                modifier = Modifier.weight(1f),
            )
            CoreBentoCard(
                icon = StudyFeature.WRONG_BOOK.icon,
                title = "错题本",
                caption = if (bank.pendingWrongCount > 0) "${bank.pendingWrongCount} 题待攻克" else "本库暂无待复习错题",
                iconColor = StudyFeature.WRONG_BOOK.iconColor(palette),
                iconBackground = StudyFeature.WRONG_BOOK.iconBackground(palette),
                badge = bank.pendingWrongCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                badgeColor = palette.error,
                badgeBackground = palette.errorSoft,
                onClick = onWrongBook,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CoreBentoCard(
    icon: ImageVector,
    title: String,
    caption: String,
    iconColor: Color,
    iconBackground: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = LocalLintiPalette.current.error,
    badgeBackground: Color = LocalLintiPalette.current.errorSoft,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = modifier,
        shapeRadius = 20.dp,
        onClick = onClick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(iconBackground),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(20.dp))
                }
                if (badge != null) {
                    StatusPill(text = badge, color = badgeColor, background = badgeBackground)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AiStudioEntryCard(onClick: () -> Unit) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = palette.aiSoft,
        borderColor = Color.Transparent,
        shapeRadius = 20.dp,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.aiAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "AI 出题",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                )
                Text(
                    text = "按知识点或材料自由搭配题型",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.aiAccent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CompactQuickToolsCard(
    favoriteCount: Int,
    noteCount: Int,
    onRandom: () -> Unit,
    onTopic: () -> Unit,
    onRecite: () -> Unit,
    onPastPapers: () -> Unit,
    onFavorites: () -> Unit,
    onNotes: () -> Unit,
    onExamHistory: () -> Unit,
    onBankDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-tools-strip"),
        shapeRadius = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                QuickToolDockItem(
                    icon = Icons.Outlined.Shuffle,
                    label = "随机练习",
                    tint = palette.primary,
                    bg = palette.primaryPale,
                    onClick = onRandom,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = StudyFeature.TOPIC.icon,
                    label = "专项刷题",
                    tint = StudyFeature.TOPIC.iconColor(palette),
                    bg = StudyFeature.TOPIC.iconBackground(palette),
                    onClick = onTopic,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = StudyFeature.RECITE.icon,
                    label = "背题模式",
                    tint = StudyFeature.RECITE.iconColor(palette),
                    bg = StudyFeature.RECITE.iconBackground(palette),
                    onClick = onRecite,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = Icons.Outlined.Description,
                    label = "历年真题",
                    tint = palette.primary,
                    bg = palette.primaryPale,
                    onClick = onPastPapers,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                QuickToolDockItem(
                    icon = Icons.Outlined.BookmarkBorder,
                    label = "收藏",
                    badge = favoriteCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                    tint = palette.warning,
                    bg = palette.warningSoft,
                    onClick = onFavorites,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = Icons.Outlined.EditNote,
                    label = "笔记",
                    badge = noteCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                    tint = palette.aiAccent,
                    bg = palette.aiSoft,
                    onClick = onNotes,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = Icons.Outlined.History,
                    label = "考试记录",
                    tint = palette.textSecondary,
                    bg = palette.surfaceContainer,
                    onClick = onExamHistory,
                    modifier = Modifier.weight(1f),
                )
                QuickToolDockItem(
                    icon = Icons.Outlined.FolderOpen,
                    label = "题库详情",
                    tint = palette.success,
                    bg = palette.successSoft,
                    onClick = onBankDetail,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun QuickToolDockItem(
    icon: ImageVector,
    label: String,
    tint: Color,
    bg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            }
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tint,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.surface)
                        .padding(horizontal = 4.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EmptyWorkbenchOnboardingCard(
    onPasteImport: () -> Unit,
    onFileImport: () -> Unit,
    onLoadSample: () -> Unit,
    onAiQuestions: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-onboarding-card"),
        containerColor = palette.surface,
        shapeRadius = 24.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "导入第一份题库",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                )
                Text(
                    text = "无需配置 AI 即可粘贴或导入可解析文本；扫描图片/PDF 需要识图服务",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
            PrimaryActionButton(
                text = "粘贴导题",
                icon = Icons.Outlined.ContentPaste,
                modifier = Modifier.fillMaxWidth(),
                onClick = onPasteImport,
            )
            val stackOnboardingButtons = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.2f
            if (stackOnboardingButtons) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedActionButton(
                        text = "文件导题",
                        icon = Icons.Outlined.UploadFile,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onFileImport,
                    )
                    OutlinedActionButton(
                        text = "示例题库",
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onLoadSample,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedActionButton(
                        text = "文件导题",
                        icon = Icons.Outlined.UploadFile,
                        compact = true,
                        modifier = Modifier.weight(1f),
                        onClick = onFileImport,
                    )
                    OutlinedActionButton(
                        text = "示例题库",
                        compact = true,
                        modifier = Modifier.weight(1f),
                        onClick = onLoadSample,
                    )
                }
            }
            ThinDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.aiSoft)
                    .clickable(role = Role.Button, onClick = onAiQuestions)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "AI 出题",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.aiAccent,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun BankSwitcherSheet(
    banks: List<BankSummary>,
    activeBankId: Long?,
    onSelect: (BankSummary) -> Unit,
    onManageBanks: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiSheet(title = "切换题库", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                banks.forEach { bank ->
                    val isSelected = bank.id == activeBankId
                    val progress = if (bank.questionCount > 0) {
                        bank.sequenceAnsweredCount.toFloat() / bank.questionCount
                    } else {
                        0f
                    }
                    LintiCard(
                        containerColor = if (isSelected) palette.primaryPale else palette.background,
                        borderColor = if (isSelected) palette.primary.copy(alpha = 0.35f) else palette.line.copy(alpha = 0.6f),
                        shapeRadius = 16.dp,
                        onClick = { onSelect(bank) },
                        modifier = Modifier.testTag("switch-bank-${bank.id}"),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = bank.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${bank.sequenceAnsweredCount}/${bank.questionCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) palette.primary else palette.textSecondary,
                                )
                                if (isSelected) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "当前题库",
                                        tint = palette.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            SimpleProgressBar(
                                progress = progress,
                                progressColor = if (isSelected) palette.primary else palette.textSecondary,
                                height = 5.dp,
                            )
                        }
                    }
                }
            }
            OutlinedActionButton(
                text = "去题库中心管理与导入",
                modifier = Modifier.fillMaxWidth(),
                onClick = onManageBanks,
            )
        }
    }
}
