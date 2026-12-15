package com.xjb.linti.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.ImportNavigationTarget
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.DailyGoalSummaryRow
import com.xjb.linti.ui.components.FeatureTile
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.io.File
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
    onSplitImport: () -> Unit,
    onImageOcr: () -> Unit,
    onPdfOcr: () -> Unit,
    onOpenBank: (Long) -> Unit,
    onAiQuestions: () -> Unit = {},
    onQuiz: () -> Unit = {},
    onSearch: () -> Unit = {},
    onExamSetup: (Long) -> Unit = {},
    onOpenBanks: () -> Unit = {},
    onWrongBook: () -> Unit = {},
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalLintiPalette.current

    val pendingReviews by viewModel.pendingImportReviews.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val lastPractice by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val dailyNewCards by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val flashcardReviews by viewModel.flashcardReviews.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()

    var localActiveBankId by rememberSaveable { mutableStateOf<Long?>(null) }
    val activeBank = remember(banks, activeBankId, localActiveBankId) {
        resolveActiveBank(banks, activeBankId ?: localActiveBankId)
    }

    var showBankPicker by rememberSaveable { mutableStateOf(false) }
    var restartBankId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var flashcardDueCount by remember { mutableStateOf(0) }
    var studySummary by remember { mutableStateOf<StudySummary?>(null) }

    LaunchedEffect(activeBank?.id, activeBank?.questionCount, dailyNewCards, flashcardReviews) {
        if (banks.isEmpty()) {
            flashcardDueCount = 0
        } else {
            val snapshot = viewModel.loadFlashcards(activeBank?.id)
            flashcardDueCount = viewModel.flashcardQueue(snapshot, dailyNewCards, emptyList()).questions.size
        }
    }

    LaunchedEffect(banks.size, attemptCount, dailyStudyGoal) {
        studySummary = if (banks.isNotEmpty()) viewModel.studySummary() else null
    }

    fun canStartImport(): Boolean {
        val progress = viewModel.importProgress.value
        if (progress.awaitingPdfDecision) viewModel.showMessage("请先处理待确认的 PDF")
        return !progress.isImporting && !progress.awaitingPdfDecision
    }

    LaunchedEffect(viewModel) {
        viewModel.importNavigation.collect { target ->
            when (target) {
                ImportNavigationTarget.REVIEW -> onReview()
                ImportNavigationTarget.PDF_OCR -> onPdfOcr()
                ImportNavigationTarget.IMAGE_OCR -> onImageOcr()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (viewModel.importProgress.value.isImporting && !viewModel.importProgress.value.isBackgrounded) {
                viewModel.backgroundImport()
            }
        }
    }

    fun handleUri(uri: Uri, kind: DocumentKind) {
        if (!canStartImport()) return
        when (kind) {
            DocumentKind.IMAGE, DocumentKind.CAMERA -> {
                scope.launch {
                    if (viewModel.prepareImageOcr(uri, kind, ImportMethod.LOCAL_ONLY)) onImageOcr()
                }
            }
            else -> viewModel.startImport(uri, kind, ImportMethod.LOCAL_ONLY)
        }
    }

    val anyDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            handleUri(uri, resolveDocumentKind(context, uri, DocumentKind.TXT))
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val photo = cameraPath?.let(::File)
        cameraPath = null
        if (photo != null) {
            scope.launch {
                try {
                    if (success && canStartImport()) {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photo)
                        if (viewModel.prepareImageOcr(uri, DocumentKind.CAMERA, ImportMethod.LOCAL_ONLY)) onImageOcr()
                    }
                } finally {
                    photo.delete()
                }
            }
        }
    }

    fun openAnyDocument() {
        if (!canStartImport()) return
        anyDocumentLauncher.launch(ALL_UPLOAD_MIME_TYPES)
    }

    fun openCamera() {
        if (!canStartImport() || cameraPath != null) return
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
        scope.launch {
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
        scope.launch {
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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("home-list"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶栏：当前题库切换胶囊 + 搜题 + 拍照导题
        item(key = "home-top-bar") {
            HomeTopBar(
                activeBank = activeBank,
                onSwitchBank = { showBankPicker = true },
                onSearch = onSearch,
                onCamera = ::openCamera,
            )
        }

        // 条件待处理提醒条：仅在存在待确认 PDF / 导入中 / 待校对草稿时出现
        if (importProgress.awaitingPdfDecision) {
            item(key = "pending-pdf") {
                LintiCard(
                    containerColor = palette.primaryPale,
                    borderColor = palette.primary.copy(alpha = 0.25f),
                    shapeRadius = 16.dp,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "PDF 待确认",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                            )
                            Text(
                                text = importProgress.fileName,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = viewModel::dismissPendingPdf) {
                            Text("放弃", color = palette.textSecondary)
                        }
                        PrimaryActionButton(
                            text = "继续",
                            onClick = viewModel::openPendingPdf,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        if (importProgress.isImporting && importProgress.isBackgrounded) {
            item(key = "background-import-banner") {
                ImportProgressStatusBlock(
                    importProgress = importProgress,
                    onOpenOcrSource = { source ->
                        when (source) {
                            OcrImportSource.IMAGE -> onImageOcr()
                            OcrImportSource.PDF -> onPdfOcr()
                        }
                    },
                    onCancelActiveImport = viewModel::cancelActiveImport,
                    onOpenAiSettings = onOpenAiSettings,
                    onClearImportError = viewModel::clearImportProgressError,
                )
            }
        }

        if (pendingReviews.isNotEmpty()) {
            item(key = "pending-reviews-banner") {
                val latest = pendingReviews.first()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.warningSoft)
                        .border(1.dp, palette.warning.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) {
                            scope.launch {
                                if (viewModel.openImportJobForReview(latest.id)) onReview()
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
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
            // 聚焦学习主卡 (Hero Card)
            item(key = "home-hero") {
                ActiveBankHeroCard(
                    bank = activeBank,
                    resumeSession = resumeForActiveBank,
                    onDismissResume = viewModel::dismissLastPractice,
                    onPrimaryAction = {
                        if (resumeForActiveBank != null) {
                            scope.launch {
                                val result = viewModel.resumeLastPractice()
                                if (result.started) onQuiz()
                                else viewModel.showMessage(result.message ?: "无法继续练习")
                            }
                        } else {
                            startSequenceFor(activeBank)
                        }
                    },
                    onRandomPractice = { startRandomFor(activeBank) },
                    onOpenBankDetail = { onOpenBank(activeBank.id) },
                )
            }

            // 考试宝核心刷题宫格 (2行 × 4列)
            item(key = "home-practice-grid") {
                CorePracticeGrid(
                    bank = activeBank,
                    flashcardDueCount = flashcardDueCount,
                    onSequence = { startSequenceFor(activeBank) },
                    onRandom = { startRandomFor(activeBank) },
                    onChapters = { onChapters(activeBank.id) },
                    onTopic = { onTopicPractice(activeBank.id) },
                    onExam = { onExamSetup(activeBank.id) },
                    onRecite = { onRecite(activeBank.id) },
                    onFlashcards = onFlashcards,
                    onWrongBook = onWrongBook,
                )
            }

            // 精选工具条
            item(key = "home-tools-strip") {
                WorkbenchToolsStrip(
                    favoriteCount = activeBank.favoriteCount,
                    noteCount = activeBank.noteCount,
                    onFavorites = { onFavorites(activeBank.id) },
                    onNotes = { onNotes(activeBank.id) },
                    onPastPapers = { onPastPapers(activeBank.id) },
                    onExamHistory = onExamHistory,
                    onAiQuestions = onAiQuestions,
                )
            }

            // 今日学习概览条
            item(key = "home-daily-goal") {
                val goal = dailyStudyGoal
                val todayAnswered = studySummary?.todayAnswered ?: 0
                val streakDays = studySummary?.streakDays ?: 0
                LintiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home-daily-goal-card"),
                    shapeRadius = 18.dp,
                    onClick = onStats,
                ) {
                    if (goal != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DailyGoalSummaryRow(
                                completed = todayAnswered,
                                goal = goal,
                            )
                            if (streakDays > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Icon(
                                        Icons.Outlined.LocalFireDepartment,
                                        contentDescription = null,
                                        tint = palette.warning,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = "已连续学习 $streakDays 天",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = palette.textSecondary,
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "今日已练 $todayAnswered 题",
                                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                    color = palette.textPrimary,
                                )
                                Text(
                                    text = "连续 $streakDays 天",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = palette.textSecondary,
                                )
                            }
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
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
                scope.launch {
                    viewModel.restartSequenceRound(pendingRestartId)
                    val result = viewModel.startSequenceQuiz(pendingRestartId)
                    if (result.started) onQuiz() else viewModel.showMessage(result.message ?: "无法开始练习")
                }
            },
        )
    }

    if (importProgress.isImporting && !importProgress.isBackgrounded) {
        AlertDialog(
            onDismissRequest = { viewModel.backgroundImport() },
            title = { Text("正在导入题目") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (importProgress.fileName.isNotBlank()) {
                            Text(
                                text = importProgress.fileName,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = importProgress.progressText.ifBlank { "正在处理文件，请稍候…" },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.cancelActiveImport() }) {
                    Text("取消导入", color = palette.textSecondary)
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.backgroundImport() }) {
                    Text("后台导入")
                }
            },
        )
    }
}

@Composable
private fun HomeTopBar(
    activeBank: BankSummary?,
    onSwitchBank: () -> Unit,
    onSearch: () -> Unit,
    onCamera: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (activeBank != null) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(palette.surface)
                    .border(1.dp, palette.line.copy(alpha = 0.75f), CircleShape)
                    .clickable(role = Role.Button, onClick = onSwitchBank)
                    .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
                    .testTag("home-bank-switcher"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(palette.primary),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = activeBank.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = "切换题库",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.weight(1f))
        } else {
            Text(
                text = "临题",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }

        IconButton(
            onClick = onSearch,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(palette.surface)
                .border(1.dp, palette.line.copy(alpha = 0.7f), CircleShape)
                .testTag("home-search-button"),
        ) {
            Icon(
                Icons.Outlined.Search,
                contentDescription = "搜题",
                tint = palette.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(
            onClick = onCamera,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(palette.primaryPale)
                .border(1.dp, palette.primary.copy(alpha = 0.18f), CircleShape)
                .testTag("home-camera-button"),
        ) {
            Icon(
                Icons.Outlined.PhotoCamera,
                contentDescription = "拍照导题",
                tint = palette.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ActiveBankHeroCard(
    bank: BankSummary,
    resumeSession: PracticeSessionDescriptor?,
    onDismissResume: () -> Unit,
    onPrimaryAction: () -> Unit,
    onRandomPractice: () -> Unit,
    onOpenBankDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val progress = if (bank.questionCount > 0) {
        (bank.sequenceAnsweredCount.toFloat() / bank.questionCount).coerceIn(0f, 1f)
    } else {
        0f
    }
    val completed = bank.questionCount > 0 && bank.sequenceAnsweredCount >= bank.questionCount
    val primaryLabel = when {
        resumeSession != null -> "继续上次练习"
        completed -> "重新开始一轮"
        bank.sequenceAnsweredCount > 0 -> "继续顺序练习"
        else -> "开始顺序练习"
    }

    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-hero-card"),
        containerColor = palette.surface,
        borderColor = palette.line.copy(alpha = 0.75f),
        shapeRadius = 22.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenBankDetail),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (resumeSession != null) {
                        val total = if (resumeSession.mode == PracticeMode.SEQUENCE) bank.questionCount else resumeSession.totalCount
                        val number = (resumeSession.currentIndex + 1).coerceIn(0, total)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            StatusPill(
                                text = if (total > 0) "${resumeSession.mode.label} · 第 $number/$total 题" else resumeSession.mode.label,
                                color = palette.primary,
                                background = palette.primaryPale,
                            )
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "忽略上次进度",
                                tint = palette.textTertiary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable(onClick = onDismissResume),
                            )
                        }
                    } else {
                        Text(
                            text = if (completed) "本轮已完成" else "当前题库进度",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (completed) palette.success else palette.textSecondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = bank.sequenceAnsweredCount.toString(),
                            style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                        )
                        Text(
                            text = " / ${bank.questionCount} 题",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = palette.textSecondary,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "待复习错题 ${bank.pendingWrongCount}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = if (bank.pendingWrongCount > 0) palette.error else palette.textSecondary,
                        )
                        Text(
                            text = "收藏 ${bank.favoriteCount}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = palette.textSecondary,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                StudyProgressRing(
                    progress = progress,
                    completed = completed,
                    size = 64.dp,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryActionButton(
                    text = primaryLabel,
                    icon = Icons.Outlined.PlayArrow,
                    modifier = Modifier.weight(1.35f),
                    enabled = bank.questionCount > 0,
                    onClick = onPrimaryAction,
                )
                OutlinedActionButton(
                    text = "随机刷题",
                    icon = Icons.Outlined.Shuffle,
                    modifier = Modifier.weight(1f),
                    enabled = bank.questionCount > 0,
                    onClick = onRandomPractice,
                )
            }
        }
    }
}

@Composable
private fun StudyProgressRing(
    progress: Float,
    completed: Boolean,
    size: Dp,
) {
    val palette = LocalLintiPalette.current
    val animated by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(420),
        label = "bank-progress-ring",
    )
    val arcColor = if (completed) palette.success else palette.primary
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(
                (this.size.width - strokePx).coerceAtLeast(1f),
                (this.size.height - strokePx).coerceAtLeast(1f),
            )
            drawArc(
                color = palette.surfaceHigh,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (animated > 0f) {
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Text(
            text = "${(progress * 100).toInt()}%",
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = if (completed) palette.success else palette.textPrimary,
        )
    }
}

@Composable
private fun CorePracticeGrid(
    bank: BankSummary,
    flashcardDueCount: Int,
    onSequence: () -> Unit,
    onRandom: () -> Unit,
    onChapters: () -> Unit,
    onTopic: () -> Unit,
    onExam: () -> Unit,
    onRecite: () -> Unit,
    onFlashcards: () -> Unit,
    onWrongBook: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-practice-grid"),
        shapeRadius = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FeatureTile(
                    icon = StudyFeature.SEQUENCE.icon,
                    label = "顺序练习",
                    onClick = onSequence,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.SEQUENCE.iconColor(palette),
                    iconBackground = StudyFeature.SEQUENCE.iconBackground(palette),
                )
                FeatureTile(
                    icon = Icons.Outlined.Shuffle,
                    label = "随机练习",
                    onClick = onRandom,
                    modifier = Modifier.weight(1f),
                    iconColor = palette.primary,
                    iconBackground = palette.primaryPale,
                )
                FeatureTile(
                    icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                    label = "章节练习",
                    onClick = onChapters,
                    modifier = Modifier.weight(1f),
                    iconColor = palette.success,
                    iconBackground = palette.successSoft,
                )
                FeatureTile(
                    icon = StudyFeature.TOPIC.icon,
                    label = "专项刷题",
                    onClick = onTopic,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.TOPIC.iconColor(palette),
                    iconBackground = StudyFeature.TOPIC.iconBackground(palette),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FeatureTile(
                    icon = StudyFeature.EXAM.icon,
                    label = "模拟考试",
                    onClick = onExam,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.EXAM.iconColor(palette),
                    iconBackground = StudyFeature.EXAM.iconBackground(palette),
                )
                FeatureTile(
                    icon = StudyFeature.RECITE.icon,
                    label = "背题模式",
                    onClick = onRecite,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.RECITE.iconColor(palette),
                    iconBackground = StudyFeature.RECITE.iconBackground(palette),
                )
                FeatureTile(
                    icon = StudyFeature.FLASHCARDS.icon,
                    label = "智能闪卡",
                    onClick = onFlashcards,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.FLASHCARDS.iconColor(palette),
                    iconBackground = StudyFeature.FLASHCARDS.iconBackground(palette),
                    badge = flashcardDueCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                    badgeColor = palette.aiAccent,
                    badgeBackground = palette.aiSoft,
                )
                FeatureTile(
                    icon = StudyFeature.WRONG_BOOK.icon,
                    label = "错题本",
                    onClick = onWrongBook,
                    modifier = Modifier.weight(1f),
                    iconColor = StudyFeature.WRONG_BOOK.iconColor(palette),
                    iconBackground = StudyFeature.WRONG_BOOK.iconBackground(palette),
                    badge = bank.pendingWrongCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                    badgeColor = palette.error,
                    badgeBackground = palette.errorSoft,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkbenchToolsStrip(
    favoriteCount: Int,
    noteCount: Int,
    onFavorites: () -> Unit,
    onNotes: () -> Unit,
    onPastPapers: () -> Unit,
    onExamHistory: () -> Unit,
    onAiQuestions: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home-tools-strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WorkbenchToolCapsule(
            icon = Icons.Outlined.BookmarkBorder,
            label = if (favoriteCount > 0) "收藏 $favoriteCount" else "收藏",
            tint = palette.warning,
            onClick = onFavorites,
        )
        WorkbenchToolCapsule(
            icon = Icons.Outlined.EditNote,
            label = if (noteCount > 0) "笔记 $noteCount" else "笔记",
            tint = palette.aiAccent,
            onClick = onNotes,
        )
        WorkbenchToolCapsule(
            icon = Icons.Outlined.Description,
            label = "历年真题",
            tint = palette.primary,
            onClick = onPastPapers,
        )
        WorkbenchToolCapsule(
            icon = Icons.Outlined.History,
            label = "考试记录",
            tint = palette.textSecondary,
            onClick = onExamHistory,
        )
        WorkbenchToolCapsule(
            icon = Icons.Outlined.AutoAwesome,
            label = "AI 出题",
            tint = palette.aiAccent,
            containerColor = palette.aiSoft,
            borderColor = palette.aiAccent.copy(alpha = 0.22f),
            onClick = onAiQuestions,
        )
    }
}

@Composable
private fun WorkbenchToolCapsule(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    containerColor: Color = LocalLintiPalette.current.surface,
    borderColor: Color = LocalLintiPalette.current.line.copy(alpha = 0.7f),
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .background(containerColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textPrimary,
            maxLines = 1,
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
        borderColor = palette.line.copy(alpha = 0.75f),
        shapeRadius = 22.dp,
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
                    text = "粘贴文本、上传文档或一键体验示例",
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedActionButton(
                    text = "文件导题",
                    icon = Icons.Outlined.UploadFile,
                    modifier = Modifier.weight(1f),
                    onClick = onFileImport,
                )
                OutlinedActionButton(
                    text = "体验示例题库",
                    modifier = Modifier.weight(1f),
                    onClick = onLoadSample,
                )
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
                        (bank.sequenceAnsweredCount.toFloat() / bank.questionCount).coerceIn(0f, 1f)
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
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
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
