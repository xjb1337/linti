package com.xjb.linti.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChevronRight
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalFloatingBottomBarPadding
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.io.File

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
    val pinnedBanks by viewModel.pinnedBanks.collectAsStateWithLifecycle()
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
    val flashcardDueCount = if (banks.isEmpty() || todayReview == null) 0 else todayReview?.dueFlashcardIds?.size ?: 0
    var studySummary by remember { mutableStateOf<StudySummary?>(null) }
    val importTilesPerRow = if (LocalConfiguration.current.screenWidthDp < 340 || LocalDensity.current.fontScale >= 1.25f) 2 else 3
    val horizontalPadding = if (LocalConfiguration.current.screenWidthDp >= 600) 24.dp else 16.dp

    LaunchedEffect(banks.size, attemptCount, dailyStudyGoal) {
        studySummary = if (banks.isNotEmpty()) viewModel.studySummary() else null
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
    val hasSmartActions = lastPractice != null ||
        activeExamDrafts.isNotEmpty() ||
        (!showImportSheet && importTasks.tasks.isNotEmpty()) ||
        pendingReviews.isNotEmpty()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home-list"),
        contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = LintiSpacing.xs,
            bottom = LintiSpacing.lg + LocalFloatingBottomBarPadding.current,
        ),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        item(key = "home-top-bar", contentType = "home-top-bar") {
            HomeTopBar(
                activeBank = activeBank,
                onSwitchBank = { showBankPicker = true },
                onSearch = onSearch,
                onImport = { showImportSheet = true },
            )
        }
        if (hasSmartActions) {
            item(key = "home-action-strip", contentType = "home-action-strip") {
                HomeSmartActionStrip(
                    lastPractice = lastPractice,
                    onResumePractice = {
                        viewModel.launchTask {
                            val result = viewModel.resumeLastPractice()
                            if (result.started) onQuiz()
                            else viewModel.showMessage(result.message ?: "无法继续练习")
                        }
                    },
                    onDismissResume = viewModel::dismissLastPracticeWithUndo,
                    examDrafts = activeExamDrafts,
                    banks = banks,
                    onResumeExam = { bankId ->
                        viewModel.launchTask {
                            val result = viewModel.resumeExam(bankId)
                            if (result.started) onQuiz()
                            else viewModel.showMessage(result.message ?: "无法继续考试")
                        }
                    },
                    importTasks = importTasks,
                    onOpenImportQueue = { showImportQueueSheet = true },
                    pendingReviews = pendingReviews,
                    onOpenReview = { jobId ->
                        viewModel.launchTask {
                            if (viewModel.openImportJobForReview(jobId)) onReview()
                        }
                    },
                )
            }
        }
        if (activeBank != null) {
            val todayAnswered = studySummary?.todayAnswered ?: 0
            val streakDays = studySummary?.streakDays ?: 0
            item(key = "home-hero", contentType = "home-hero") {
                ActiveBankHeroCard(
                    bank = activeBank,
                    resumeSession = resumeForActiveBank,
                    todayAnswered = todayAnswered,
                    dailyGoal = dailyStudyGoal,
                    streakDays = streakDays,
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
            item(key = "home-training", contentType = "home-training") {
                CorePracticeBentoGrid(
                    bank = activeBank,
                    flashcardDueCount = flashcardDueCount,
                    todayReviewCount = todayReview?.distinctTotal ?: 0,
                    onChapters = { onChapters(activeBank.id) },
                    onExam = { onExamSetup(activeBank.id) },
                    onFlashcards = onFlashcards,
                    onWrongBook = { onWrongBook(activeBank.id) },
                    onRandom = { startRandomFor(activeBank) },
                    onTopic = { onTopicPractice(activeBank.id) },
                    onRecite = { onRecite(activeBank.id) },
                    onPastPapers = { onPastPapers(activeBank.id) },
                    onFavorites = { onFavorites(activeBank.id) },
                    onNotes = { onNotes(activeBank.id) },
                    onExamHistory = onExamHistory,
                    onAiQuestions = onAiQuestions,
                    onBankDetail = { onOpenBank(activeBank.id) },
                )
            }
        } else {
            item(key = "home-onboarding", contentType = "home-onboarding") {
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
            pinnedIds = pinnedBanks,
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
            message = "本轮进度清零，历史作答保留。",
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
    val borderColor = (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.8f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = LintiSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
    ) {
        if (activeBank != null) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("home-bank-switcher"),
                shape = RoundedCornerShape(LintiRadius.pill),
                color = palette.surface,
                border = BorderStroke(LintiBorders.hairline, borderColor),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onSwitchBank)
                        .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(palette.primary),
                    )
                    Text(
                        text = activeBank.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        if (filledIcons) Icons.Filled.KeyboardArrowDown else Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "切换题库",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            Text(
                text = "临题",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(palette.surface)
                .border(LintiBorders.hairline, borderColor, CircleShape)
                .clickable(role = Role.Button, onClick = onSearch)
                .testTag("home-search-button"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (filledIcons) Icons.Filled.Search else Icons.Outlined.Search,
                contentDescription = "搜题",
                tint = palette.textPrimary,
                modifier = Modifier.size(19.dp),
            )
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
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(LintiRadius.pill))
                .background(pillBg)
                .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        ) {
            Icon(
                if (filled) Icons.Filled.Add else Icons.Outlined.Add,
                contentDescription = null,
                tint = pillFg,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "导题",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = pillFg,
                maxLines = 1,
            )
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
    onPrimaryAction: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenBankDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val sequenceProgress = if (bank.questionCount > 0) {
        (bank.sequenceAnsweredCount.toFloat() / bank.questionCount).coerceIn(0f, 1f)
    } else {
        0f
    }
    val completed = resumeSession == null &&
        bank.questionCount > 0 &&
        bank.sequenceAnsweredCount >= bank.questionCount
    val resumeTotal = resumeSession?.totalCount?.takeIf { it > 0 } ?: 0
    val resumeIndex = resumeSession?.let { (it.currentIndex + 1).coerceIn(1, resumeTotal.coerceAtLeast(1)) } ?: 0
    val progress = if (resumeSession != null && resumeTotal > 0) {
        (resumeSession.committedIds.size.toFloat() / resumeTotal).coerceIn(0f, 1f)
    } else {
        sequenceProgress
    }
    val primaryLabel = when {
        resumeSession != null -> "继续 · ${resumeSession.mode.label}"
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
        shapeRadius = LintiRadius.xl,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClick = onOpenBankDetail),
                    verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                ) {
                    Text(
                        text = bank.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onHeroContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            resumeSession != null -> "${resumeSession.mode.label} · 第 $resumeIndex/${resumeTotal.coerceAtLeast(1)} 题"
                            completed -> "顺序练习 · 本轮完成"
                            else -> "顺序练习 · ${bank.sequenceAnsweredCount}/${bank.questionCount} 题"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = if (completed) palette.heroSuccess else palette.heroSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    color = palette.onHeroContainer,
                    maxLines = 1,
                )
            }
            SimpleProgressBar(
                progress = progress,
                height = 4.dp,
                trackColor = palette.onHeroContainer.copy(alpha = 0.14f),
                progressColor = if (completed) palette.heroSuccess else palette.heroAccent,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LintiRadius.md))
                    .clickable(role = Role.Button, onClick = onOpenStats)
                    .padding(vertical = LintiSpacing.xxs)
                    .testTag("home-daily-goal-card"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                Text(
                    text = if (dailyGoal != null) "今日 $todayAnswered/$dailyGoal" else "今日已练 $todayAnswered",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.heroSecondary,
                    maxLines = 1,
                )
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.heroSecondary,
                )
                Text(
                    text = "错题 ${bank.pendingWrongCount}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (bank.pendingWrongCount > 0) palette.heroError else palette.heroSecondary,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                if (streakDays > 0) {
                    Icon(
                        Icons.Outlined.LocalFireDepartment,
                        contentDescription = null,
                        tint = palette.heroWarning,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "${streakDays}天",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = palette.onHeroContainer,
                        maxLines = 1,
                    )
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = "查看统计",
                    tint = palette.heroSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Button(
                onClick = onPrimaryAction,
                enabled = bank.questionCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(LintiRadius.md),
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ctaContainer,
                    contentColor = ctaContent,
                    disabledContainerColor = palette.onHeroContainer.copy(alpha = 0.16f),
                    disabledContentColor = palette.heroSecondary,
                ),
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (bank.questionCount == 0) "暂无题目" else primaryLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CorePracticeBentoGrid(
    bank: BankSummary,
    flashcardDueCount: Int,
    todayReviewCount: Int,
    onChapters: () -> Unit,
    onExam: () -> Unit,
    onFlashcards: () -> Unit,
    onWrongBook: () -> Unit,
    onRandom: () -> Unit,
    onTopic: () -> Unit,
    onRecite: () -> Unit,
    onPastPapers: () -> Unit,
    onFavorites: () -> Unit,
    onNotes: () -> Unit,
    onExamHistory: () -> Unit,
    onAiQuestions: () -> Unit,
    onBankDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-practice-grid"),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            Text(
                text = "训练",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            Spacer(Modifier.weight(1f))
            if (todayReviewCount > 0) {
                Text(
                    text = "今日复习 $todayReviewCount 题",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.textSecondary,
                    maxLines = 1,
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            CompactPracticeTile(
                icon = Icons.Outlined.Description,
                title = "模拟考试",
                caption = "计时交卷",
                iconColor = StudyFeature.EXAM.iconColor(palette),
                iconBackground = StudyFeature.EXAM.iconBackground(palette),
                onClick = onExam,
                modifier = Modifier.weight(1f).testTag("home-tile-exam"),
            )
            CompactPracticeTile(
                icon = StudyFeature.WRONG_BOOK.icon,
                title = "错题本",
                caption = if (bank.pendingWrongCount > 0) "${bank.pendingWrongCount} 题待复习" else "暂无待复习",
                iconColor = StudyFeature.WRONG_BOOK.iconColor(palette),
                iconBackground = StudyFeature.WRONG_BOOK.iconBackground(palette),
                badge = bank.pendingWrongCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                badgeColor = palette.error,
                badgeBackground = palette.errorSoft,
                onClick = onWrongBook,
                modifier = Modifier.weight(1f).testTag("home-tile-wrong"),
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            CompactPracticeTile(
                icon = StudyFeature.FLASHCARDS.icon,
                title = "闪卡",
                caption = if (flashcardDueCount > 0) "$flashcardDueCount 张到期" else "间隔记忆",
                iconColor = StudyFeature.FLASHCARDS.iconColor(palette),
                iconBackground = StudyFeature.FLASHCARDS.iconBackground(palette),
                badge = flashcardDueCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                badgeColor = palette.aiAccent,
                badgeBackground = palette.aiSoft,
                onClick = onFlashcards,
                modifier = Modifier.weight(1f).testTag("home-tile-flashcards"),
            )
            CompactPracticeTile(
                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                title = "章节",
                caption = "${bank.questionCount} 题",
                iconColor = palette.primary,
                iconBackground = palette.primaryPale,
                onClick = onChapters,
                modifier = Modifier.weight(1f).testTag("home-tile-chapters"),
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            HomeSecondaryPracticeGridCard(
                bookmarkCount = bank.favoriteCount,
                noteCount = bank.noteCount,
                onRandom = onRandom,
                onTopic = onTopic,
                onRecite = onRecite,
                onPastPapers = onPastPapers,
                onFavorites = onFavorites,
                onNotes = onNotes,
                onExamHistory = onExamHistory,
                onBankDetail = onBankDetail,
            )
            HomeCompactAiEntryCard(onClick = onAiQuestions)
        }
    }
}

@Composable
private fun CompactPracticeTile(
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
    val isDark = palette.background.luminance() < 0.25f
    val borderColor = (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.78f)
    Surface(
        modifier = modifier
            .heightIn(min = 68.dp)
            .clip(RoundedCornerShape(LintiRadius.lg))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(LintiRadius.lg),
        color = palette.surface,
        border = BorderStroke(LintiBorders.hairline, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(LintiRadius.md))
                    .background(iconBackground),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                )
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (badge != null) {
                StatusPill(text = badge, color = badgeColor, background = badgeBackground)
            }
        }
    }
}

internal fun formatGridCountBadge(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

@Composable
private fun HomeSecondaryPracticeGridCard(
    bookmarkCount: Int,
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
    val isDark = palette.background.luminance() < 0.25f
    val borderColor = (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.78f)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-secondary-grid"),
        shape = RoundedCornerShape(LintiRadius.lg),
        color = palette.surface,
        border = BorderStroke(LintiBorders.hairline, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LintiSpacing.xxs, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                HomeGridActionCell(
                    label = "随机",
                    icon = Icons.Outlined.Shuffle,
                    iconColor = palette.primary,
                    iconBackground = palette.primaryPale,
                    onClick = onRandom,
                    modifier = Modifier.weight(1f).testTag("home-grid-random"),
                )
                HomeGridActionCell(
                    label = "专项",
                    icon = StudyFeature.TOPIC.icon,
                    iconColor = StudyFeature.TOPIC.iconColor(palette),
                    iconBackground = StudyFeature.TOPIC.iconBackground(palette),
                    onClick = onTopic,
                    modifier = Modifier.weight(1f).testTag("home-grid-topic"),
                )
                HomeGridActionCell(
                    label = "背题",
                    icon = StudyFeature.RECITE.icon,
                    iconColor = StudyFeature.RECITE.iconColor(palette),
                    iconBackground = StudyFeature.RECITE.iconBackground(palette),
                    onClick = onRecite,
                    modifier = Modifier.weight(1f).testTag("home-grid-recite"),
                )
                HomeGridActionCell(
                    label = "真题",
                    icon = Icons.Outlined.Description,
                    iconColor = palette.textPrimary,
                    iconBackground = palette.surfaceContainer,
                    onClick = onPastPapers,
                    modifier = Modifier.weight(1f).testTag("home-grid-past-papers"),
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                HomeGridActionCell(
                    label = "收藏",
                    icon = Icons.Outlined.BookmarkBorder,
                    iconColor = StudyFeature.FAVORITES.iconColor(palette),
                    iconBackground = StudyFeature.FAVORITES.iconBackground(palette),
                    badge = formatGridCountBadge(bookmarkCount),
                    badgeColor = palette.warning,
                    badgeBackground = palette.warningSoft,
                    onClick = onFavorites,
                    modifier = Modifier.weight(1f).testTag("home-grid-favorites"),
                )
                HomeGridActionCell(
                    label = "笔记",
                    icon = Icons.Outlined.EditNote,
                    iconColor = palette.aiAccent,
                    iconBackground = palette.aiSoft,
                    badge = formatGridCountBadge(noteCount),
                    badgeColor = palette.aiAccent,
                    badgeBackground = palette.aiSoft,
                    onClick = onNotes,
                    modifier = Modifier.weight(1f).testTag("home-grid-notes"),
                )
                HomeGridActionCell(
                    label = "考试记录",
                    icon = StudyFeature.EXAM_HISTORY.icon,
                    iconColor = StudyFeature.EXAM_HISTORY.iconColor(palette),
                    iconBackground = StudyFeature.EXAM_HISTORY.iconBackground(palette),
                    onClick = onExamHistory,
                    modifier = Modifier.weight(1f).testTag("home-grid-exam-history"),
                )
                HomeGridActionCell(
                    label = "题库详情",
                    icon = Icons.Outlined.FolderOpen,
                    iconColor = palette.textSecondary,
                    iconBackground = palette.surfaceContainer,
                    onClick = onBankDetail,
                    modifier = Modifier.weight(1f).testTag("home-grid-bank-detail"),
                )
            }
        }
    }
}

@Composable
private fun HomeGridActionCell(
    label: String,
    icon: ImageVector,
    iconColor: Color,
    iconBackground: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = LocalLintiPalette.current.primary,
    badgeBackground: Color = LocalLintiPalette.current.primaryPale,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(LintiRadius.md))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(LintiRadius.md))
                    .background(iconBackground),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(18.dp))
            }
            if (badge != null) {
                val badgeShape = RoundedCornerShape(LintiRadius.pill)
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 7.dp, y = (-5).dp)
                        .clip(badgeShape)
                        .background(badgeBackground)
                        .border(LintiBorders.hairline, palette.surface, badgeShape)
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
            fontWeight = FontWeight.Medium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeCompactAiEntryCard(
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val borderColor = (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.78f)
    val shape = RoundedCornerShape(LintiRadius.lg)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("home-ai-entry"),
        shape = shape,
        color = palette.surface,
        border = BorderStroke(LintiBorders.hairline, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LintiSpacing.sm, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(LintiRadius.md))
                    .background(palette.aiSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "AI 出题",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                )
                Text(
                    text = "知识点 / 材料智能出题",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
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
        shapeRadius = LintiRadius.xl,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs)) {
                Text(
                    text = "导入第一份题库",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                )
                Text(
                    text = "粘贴、文件或 AI 出题",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
            PrimaryActionButton(
                text = "粘贴导题",
                icon = Icons.Outlined.UploadFile,
                modifier = Modifier.fillMaxWidth(),
                onClick = onPasteImport,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                OutlinedActionButton(
                    text = "文件",
                    icon = Icons.Outlined.UploadFile,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = onFileImport,
                )
                OutlinedActionButton(
                    text = "示例",
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = onLoadSample,
                )
                OutlinedActionButton(
                    text = "AI 出题",
                    icon = Icons.Outlined.AutoAwesome,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = onAiQuestions,
                )
            }
        }
    }
}
