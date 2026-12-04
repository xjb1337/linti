package com.xjb.linti.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.ui.ImportNavigationTarget
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.DailyGoalSummaryRow
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.io.File
import kotlinx.coroutines.launch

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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recentImports by viewModel.recentImports.collectAsStateWithLifecycle()
    val pendingReviews by viewModel.pendingImportReviews.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val lastPractice by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val dailyNewCards by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val flashcardReviews by viewModel.flashcardReviews.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val pendingWrongTotal = banks.sumOf { it.pendingWrongCount }
    var flashcardDueCount by remember { mutableStateOf(0) }
    var todayAnswered by remember { mutableStateOf(0) }
    LaunchedEffect(banks.size, banks.sumOf { it.questionCount }, dailyNewCards, flashcardReviews) {
        val snapshot = viewModel.loadFlashcards(null)
        flashcardDueCount = viewModel.flashcardQueue(snapshot, dailyNewCards, emptyList()).questions.size
    }
    LaunchedEffect(banks.size, attemptCount, dailyStudyGoal) {
        todayAnswered = if (dailyStudyGoal != null && banks.isNotEmpty()) {
            viewModel.studySummary().todayAnswered
        } else {
            0
        }
    }
    var showExamPicker by rememberSaveable { mutableStateOf(false) }
    var showAllPending by rememberSaveable { mutableStateOf(false) }
    var showCompletedImports by rememberSaveable { mutableStateOf(false) }
    var reviewToDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var method by rememberSaveable { mutableStateOf(ImportMethod.LOCAL_ONLY) }
    var pendingKind by rememberSaveable { mutableStateOf(DocumentKind.TXT) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val palette = LocalLintiPalette.current
    val importTilesPerRow = if (LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.2f) 2 else 4

    fun canStartImport(): Boolean {
        val progress = viewModel.importProgress.value
        if (progress.awaitingPdfDecision) viewModel.showMessage("请先处理或放弃首页待确认的 PDF")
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

    // 入口分流：图片/拍照 → DeepSeek 在线 OCR 预览页；含扫描页的 PDF → 确认页；
    // 其余沿用既有本地/AI 导入（运行在 viewModelScope，可切至后台）。选档/拍照本身不触发任何网络请求。
    fun handleUri(uri: Uri, kind: DocumentKind) {
        if (!canStartImport()) return
        when (kind) {
            DocumentKind.IMAGE, DocumentKind.CAMERA -> {
                scope.launch {
                    if (viewModel.prepareImageOcr(uri, kind, method)) onImageOcr()
                }
            }
            else -> viewModel.startImport(uri, kind, method)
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
        if (uris.isNotEmpty() && canStartImport()) {
            scope.launch {
                if (viewModel.prepareImageOcrBatch(uris, DocumentKind.IMAGE, method)) onImageOcr()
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
                        if (viewModel.prepareImageOcr(uri, DocumentKind.CAMERA, method)) onImageOcr()
                    }
                } finally {
                    photo.delete()
                }
            }
        }
    }

    fun openDocument(kind: DocumentKind) {
        if (!canStartImport()) return
        if (method == ImportMethod.AI_ONLY && !settings.hasApiKey &&
            kind !in setOf(DocumentKind.PDF, DocumentKind.IMAGE, DocumentKind.CAMERA)
        ) {
            viewModel.showMessage("请先在「AI 服务」中填写 API Key")
            onOpenAiSettings()
            return
        }
        pendingKind = kind
        val mimeTypes = when (kind) {
            DocumentKind.PDF -> arrayOf("application/pdf")
            DocumentKind.DOCX -> arrayOf(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/msword",
            )
            DocumentKind.XLSX -> arrayOf(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel",
                "text/csv",
                "text/comma-separated-values",
            )
            DocumentKind.CSV -> arrayOf("text/csv", "text/comma-separated-values", "text/plain")
            DocumentKind.TXT -> arrayOf("text/plain")
            DocumentKind.IMAGE -> arrayOf("image/*")
            DocumentKind.CAMERA -> arrayOf("image/*")
        }
        documentLauncher.launch(mimeTypes)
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

    val pageListState = rememberLazyListState()
    val allUploadMimeTypes = remember {
        arrayOf(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/plain",
            "text/csv",
            "image/*",
        )
    }

    fun openAnyDocument() {
        if (!canStartImport()) return
        anyDocumentLauncher.launch(allUploadMimeTypes)
    }
    val featuredBank = remember(banks) {
        banks.maxWithOrNull(
            compareBy<BankSummary> { it.lastOpenedAt ?: Long.MIN_VALUE }
                .thenBy { it.updatedAt },
        )
    }
    LintiCollapsingPage("临题", pageListState) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.fillMaxWidth().testTag("home-list"),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(
                    title = "临题",
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.line.copy(alpha = 0.7f), RoundedCornerShape(15.dp))
                        .padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = onSearch)
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "搜索题干、答案、解析或知识点",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    IconButton(onClick = ::openCamera, modifier = Modifier.size(48.dp)) {
                        Icon(
                            Icons.Outlined.PhotoCamera,
                            contentDescription = "快速拍照导题",
                            tint = palette.primary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
            if (importProgress.awaitingPdfDecision) {
                item(key = "pending-pdf") {
                    LintiCard(containerColor = palette.primaryPale) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("PDF 待确认", style = MaterialTheme.typography.titleMedium)
                            Text(importProgress.fileName, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryActionButton(
                                    text = "继续处理",
                                    modifier = Modifier.weight(1f),
                                    onClick = viewModel::openPendingPdf,
                                )
                                OutlinedActionButton(
                                    text = "放弃",
                                    onClick = viewModel::dismissPendingPdf,
                                )
                            }
                        }
                    }
                }
            }
            val session = lastPractice
            if (session != null) {
                item(key = "resume-practice") {
                    val totalCount = if (session.mode == PracticeMode.SEQUENCE) {
                        banks.firstOrNull { it.id == session.bankId }?.questionCount ?: 0
                    } else {
                        session.totalCount
                    }
                    val currentNumber = (session.currentIndex + 1).coerceIn(0, totalCount)
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 20.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill("继续上次练习", color = palette.primary, background = palette.primarySoft)
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = viewModel::dismissLastPractice,
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "移除继续练习入口",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = session.bankName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = if (totalCount > 0) {
                                            "${session.mode.label} · 第 $currentNumber/$totalCount 题"
                                        } else {
                                            session.mode.label
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                PrimaryActionButton(
                                    text = "继续",
                                    icon = Icons.Outlined.PlayArrow,
                                    onClick = {
                                        scope.launch {
                                            val result = viewModel.resumeLastPractice()
                                            if (result.started) onQuiz()
                                            else viewModel.showMessage(result.message ?: "无法继续练习")
                                        }
                                    },
                                )
                            }
                            if (totalCount > 0) {
                                SimpleProgressBar(progress = currentNumber.toFloat() / totalCount)
                            }
                        }
                    }
                }
            } else if (featuredBank != null) {
                item(key = "featured-bank") {
                    val progress = if (featuredBank.questionCount > 0) {
                        featuredBank.sequenceAnsweredCount.toFloat() / featuredBank.questionCount
                    } else {
                        0f
                    }
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 20.dp,
                        onClick = { onOpenBank(featuredBank.id) },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill("今日主推", color = palette.primary, background = palette.primarySoft)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = "${featuredBank.sequenceAnsweredCount}/${featuredBank.questionCount} 题",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = palette.primary,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = featuredBank.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "顺序练习 · 错题 ${featuredBank.pendingWrongCount} · 收藏 ${featuredBank.favoriteCount}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = palette.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                PrimaryActionButton(
                                    text = if (featuredBank.sequenceAnsweredCount > 0) "继续" else "开始练习",
                                    icon = Icons.Outlined.PlayArrow,
                                    onClick = {
                                        scope.launch {
                                            val result = viewModel.startSequenceQuiz(featuredBank.id)
                                            if (result.started) onQuiz()
                                            else viewModel.showMessage(result.message ?: "无法开始练习")
                                        }
                                    },
                                )
                            }
                            SimpleProgressBar(progress = progress)
                        }
                    }
                }
            } else {
                item(key = "home-onboarding") {
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 20.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatusPill("开始第一份题库", color = palette.primary, background = palette.primarySoft)
                            Text(
                                text = "导入文档、拍照识题或让 AI 自动生成题库",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                PrimaryActionButton(
                                    text = "导入文件",
                                    icon = Icons.Outlined.UploadFile,
                                    modifier = Modifier.weight(1f),
                                    onClick = ::openAnyDocument,
                                )
                                OutlinedActionButton(
                                    text = "体验示例题库",
                                    modifier = Modifier.weight(1f),
                                    onClick = viewModel::loadSampleData,
                                )
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LintiCard(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        containerColor = if (pendingWrongTotal > 0) palette.errorSoft else palette.surface,
                        borderColor = if (pendingWrongTotal > 0) palette.error.copy(alpha = 0.28f) else palette.line.copy(alpha = 0.65f),
                        shapeRadius = 18.dp,
                        onClick = onWrongBook,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxHeight(),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (pendingWrongTotal > 0) palette.surface.copy(alpha = 0.7f)
                                            else StudyFeature.WRONG_BOOK.iconBackground(palette),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        StudyFeature.WRONG_BOOK.icon,
                                        contentDescription = null,
                                        tint = StudyFeature.WRONG_BOOK.iconColor(palette),
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.height(10.dp))
                            Column {
                                Text(
                                    text = pendingWrongTotal.toString(),
                                    style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                                    color = if (pendingWrongTotal > 0) palette.error else palette.textPrimary,
                                )
                                Text(
                                    text = "错题本",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary,
                                )
                                Text(
                                    text = if (pendingWrongTotal > 0) "待复习 $pendingWrongTotal 题" else "暂无待复习错题",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LintiCard(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            containerColor = palette.aiSoft,
                            borderColor = palette.aiAccent.copy(alpha = 0.25f),
                            shapeRadius = 18.dp,
                            onClick = onAiQuestions,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(palette.surface.copy(alpha = 0.7f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        StudyFeature.AI_QUESTIONS.icon,
                                        contentDescription = null,
                                        tint = StudyFeature.AI_QUESTIONS.iconColor(palette),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("AI 出题", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                    Text("主题 / 材料", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                                }
                            }
                        }
                        LintiCard(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            shapeRadius = 18.dp,
                            onClick = {
                                when {
                                    banks.isEmpty() -> viewModel.showMessage("先导入题库，再发起考试")
                                    banks.size == 1 -> onExamSetup(banks.first().id)
                                    else -> showExamPicker = true
                                }
                            },
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(StudyFeature.EXAM.iconBackground(palette)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        StudyFeature.EXAM.icon,
                                        contentDescription = null,
                                        tint = StudyFeature.EXAM.iconColor(palette),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("发起考试", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                                    Text("限时全真模拟", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
            val goal = dailyStudyGoal
            if (goal != null && banks.isNotEmpty()) {
                item(key = "home-daily-goal") {
                    LintiCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home-daily-goal-card"),
                        shapeRadius = 16.dp,
                        onClick = onStats,
                    ) {
                        DailyGoalSummaryRow(
                            completed = todayAnswered,
                            goal = goal,
                        )
                    }
                }
            }
            if (flashcardDueCount > 0) {
                item(key = "home-flashcard-due") {
                    LintiCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home-flashcard-due-banner"),
                        shapeRadius = 16.dp,
                        onClick = onFlashcards,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StudyFeature.FLASHCARDS.iconBackground(palette)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    StudyFeature.FLASHCARDS.icon,
                                    contentDescription = null,
                                    tint = StudyFeature.FLASHCARDS.iconColor(palette),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "试题闪卡 · 今日待复习",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            StatusPill(
                                text = "$flashcardDueCount 题",
                                color = palette.aiAccent,
                                background = palette.aiSoft,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            item {
                HomeImportCard(
                    method = method,
                    onMethodChange = { method = it },
                    importTilesPerRow = importTilesPerRow,
                    hasApiKey = settings.hasApiKey,
                    importProgress = importProgress,
                    onOpenCamera = ::openCamera,
                    onOpenAnyDocument = ::openAnyDocument,
                    onOpenSplitImport = { if (canStartImport()) onSplitImport() },
                    onManualEntry = {
                        if (canStartImport()) {
                            scope.launch {
                                viewModel.startManualEntry()
                                onReview()
                            }
                        }
                    },
                    onOpenDocumentKind = ::openDocument,
                    onOpenImages = {
                        if (canStartImport()) imageLauncher.launch(arrayOf("image/*"))
                    },
                    onOpenAiSettings = onOpenAiSettings,
                    onOpenOcrSource = { source ->
                        when (source) {
                            OcrImportSource.IMAGE -> onImageOcr()
                            OcrImportSource.PDF -> onPdfOcr()
                        }
                    },
                    onCancelActiveImport = viewModel::cancelActiveImport,
                    onClearImportError = viewModel::clearImportProgressError,
                )
            }
            val recentBanks = banks.filter { it.lastOpenedAt != null }
                .sortedByDescending { it.lastOpenedAt }
                .take(3)
            if (recentBanks.isNotEmpty()) {
                item {
                    SectionHeader(title = "最近练习", trailing = "更多", onTrailingClick = onOpenBanks)
                }
                item {
                    LintiCard(shapeRadius = 20.dp) {
                        Column {
                            recentBanks.forEachIndexed { index, bank ->
                                if (index > 0) ThinDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenBank(bank.id) }
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = bank.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = "已练 ${bank.sequenceAnsweredCount}/${bank.questionCount} · 待复习错题 ${bank.pendingWrongCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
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
                }
            }
            if (pendingReviews.isNotEmpty()) {
                item(key = "pending-imports") {
                    SectionHeader(title = "待校对导入 · ${pendingReviews.size}")
                }
                items(if (showAllPending) pendingReviews else pendingReviews.take(3), key = { "pending-job-${it.id}" }) { job ->
                    RecentImportCard(
                        job = job,
                        onDelete = { reviewToDeleteId = job.id },
                        onClick = {
                            scope.launch {
                                if (viewModel.openImportJobForReview(job.id)) onReview()
                            }
                        },
                    )
                }
                if (pendingReviews.size > 3) {
                    item(key = "toggle-pending-imports") {
                        OutlinedActionButton(
                            text = if (showAllPending) "收起待校对记录" else "查看全部 ${pendingReviews.size} 条待校对记录",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { showAllPending = !showAllPending },
                        )
                    }
                }
            }
            val completedImports = recentImports.filter { it.status != ImportStatus.REVIEW }
            if (completedImports.isNotEmpty()) {
                item(key = "recent-imports-toggle") {
                    LintiCard(
                        shapeRadius = 16.dp,
                        onClick = { showCompletedImports = !showCompletedImports },
                        modifier = Modifier.testTag("toggle-recent-imports"),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "最近导入",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${completedImports.size} 条记录",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = if (showCompletedImports) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = if (showCompletedImports) "收起最近导入" else "展开最近导入",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (showCompletedImports) {
                    items(completedImports.take(3), key = { "job-${it.id}" }) { job ->
                        RecentImportCard(
                            job = job,
                            onClick = {
                                when {
                                    job.targetBankId != null -> onOpenBank(job.targetBankId)
                                    job.status == ImportStatus.CONFIRMED -> {
                                        viewModel.showMessage("关联的题库已被删除")
                                    }
                                    else -> {
                                        viewModel.showMessage(job.warnings.firstOrNull() ?: "该导入尚未关联题库")
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val reviewToDelete = pendingReviews.firstOrNull { it.id == reviewToDeleteId }
    if (reviewToDelete != null) {
        AlertDialog(
            onDismissRequest = { reviewToDeleteId = null },
            title = { Text("删除待校对草稿？") },
            text = { Text("将删除「${reviewToDelete.fileName}」和这次导入的校对修改。") },
            dismissButton = { TextButton(onClick = { reviewToDeleteId = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteImportJob(reviewToDelete.id)
                    reviewToDeleteId = null
                }) { Text("删除草稿") }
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

    if (showExamPicker && banks.isNotEmpty()) {
        LintiChoiceSheet(
            title = "发起考试",
            values = banks,
            selected = banks.first(),
            label = { it.name },
            onSelect = {
                showExamPicker = false
                onExamSetup(it.id)
            },
            onDismiss = { showExamPicker = false },
        )
    }
}

private fun resolveDocumentKind(
    context: android.content.Context,
    uri: Uri,
    requested: DocumentKind,
): DocumentKind {
    if (requested == DocumentKind.CAMERA) return requested
    val displayName = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull()
    return displayName?.let(DocumentKind::fromFileName) ?: requested
}
