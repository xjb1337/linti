package com.xjb.linti.ui.screens

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.share.BankShareArchive
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.Question
import com.xjb.linti.ui.ImportTaskStatus
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.FeatureTile
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiMenuRow
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LintiPulseSkeleton
import com.xjb.linti.ui.components.LintiSearchField
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.MetricItem
import com.xjb.linti.ui.components.MetricStrip
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatRelativeDay
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LintiPalette
import com.xjb.linti.ui.theme.LintiWindowSize
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalFloatingBottomBarPadding
import com.xjb.linti.ui.theme.isCompact
import com.xjb.linti.ui.theme.isExpanded
import com.xjb.linti.ui.theme.rememberLintiWindowSize
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun BanksScreen(
    viewModel: LintiViewModel,
    onOpenBank: (Long) -> Unit,
    onQuiz: () -> Unit,
    onReview: () -> Unit = {},
    onSplitImport: () -> Unit = {},
    onImageOcr: () -> Unit = {},
    onPdfOcr: () -> Unit = {},
    onPasteImport: () -> Unit = {},
    onAiQuestions: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    activeBankId: Long? = null,
    onSelectActiveBank: (Long) -> Unit = {},
) {
    val context = LocalContext.current
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val pendingReviews by viewModel.pendingImportReviews.collectAsStateWithLifecycle()
    val unrecoverableReviews by viewModel.unrecoverableImportReviews.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val importTasks by viewModel.importTasks.collectAsStateWithLifecycle()
    val shareBusy by viewModel.bankShareBusy.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    val windowSize = rememberLintiWindowSize()
    val horizontalPadding = if (windowSize.isCompact) 16.dp else 24.dp

    var query by rememberSaveable { mutableStateOf("") }
    val pinned by viewModel.pinnedBanks.collectAsStateWithLifecycle()
    var bankMenuId by rememberSaveable { mutableStateOf<Long?>(null) }
    var restartBankId by remember { mutableStateOf<Long?>(null) }
    var showImportSheet by rememberSaveable { mutableStateOf(false) }
    var showImportQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showCreateBankDialog by rememberSaveable { mutableStateOf(false) }
    var showAllPending by rememberSaveable { mutableStateOf(false) }
    var reviewToDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var method by rememberSaveable { mutableStateOf(ImportMethod.LOCAL_ONLY) }
    var pendingKind by rememberSaveable { mutableStateOf(DocumentKind.TXT) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var localActiveBankId by rememberSaveable { mutableStateOf<Long?>(null) }

    val resolvedActiveId = remember(banks, activeBankId, localActiveBankId) {
        resolveActiveBank(banks, activeBankId ?: localActiveBankId)?.id
    }
    val importTilesPerRow = if (LocalConfiguration.current.screenWidthDp < 340 || LocalDensity.current.fontScale >= 1.25f) 2 else 3

    fun handleUri(uri: Uri, kind: DocumentKind) {
        showImportSheet = false
        val needsKey = kind in setOf(DocumentKind.IMAGE, DocumentKind.CAMERA) ||
            (method == ImportMethod.AI_ONLY && kind != DocumentKind.PDF)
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
    val shareImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            showImportSheet = false
            viewModel.startImportBankShare(uri) { bankId -> onOpenBank(bankId) }
        }
    }

    fun openDocument(kind: DocumentKind) {
        if (method == ImportMethod.AI_ONLY && !settings.hasApiKey &&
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

    val filtered = remember(query, banks, pinned) {
        banks.filter {
            it.name.contains(query.trim(), ignoreCase = true) ||
                it.note.orEmpty().contains(query.trim(), ignoreCase = true)
        }.sortedWith(compareByDescending<BankSummary> { it.id in pinned }.thenByDescending { it.lastOpenedAt })
    }
    banks.firstOrNull { it.id == bankMenuId }?.let { bank ->
        LintiSheet(title = bank.name, onDismiss = { bankMenuId = null }) {
            OutlinedActionButton(if (bank.id in pinned) "取消置顶" else "置顶题库", onClick = {
                viewModel.togglePinnedBank(bank.id)
                bankMenuId = null
            }, modifier = Modifier.fillMaxWidth())
            OutlinedActionButton("设为当前题库", onClick = {
                localActiveBankId = bank.id
                onSelectActiveBank(bank.id)
                bankMenuId = null
            }, modifier = Modifier.fillMaxWidth())
            OutlinedActionButton("管理题库", onClick = {
                bankMenuId = null
                onOpenBank(bank.id)
            }, modifier = Modifier.fillMaxWidth())
        }
    }

    val importAction: @Composable RowScope.() -> Unit = {
        TopBarImportPill(
            onClick = { showImportSheet = true },
            modifier = Modifier.testTag("banks-import-trigger"),
        )
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("题库", pageListState, actions = importAction) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("banks-list"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = 24.dp + LocalFloatingBottomBarPadding.current,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "题库", actions = importAction)
            }
            item {
                LintiSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "搜索题库名称或备注",
                )
            }
            if (!showImportSheet && (
                    importTasks.tasks.any { it.status != ImportTaskStatus.FAILED && it.isBackgrounded } ||
                        importTasks.failedTasks.isNotEmpty()
                    )
            ) {
                item(key = "banks-import-progress") {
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
                item(key = "banks-pending-header") {
                    SectionHeader(
                        title = "待校对导入 · ${pendingReviews.size}",
                        trailing = if (pendingReviews.size > 2) {
                            if (showAllPending) "收起" else "展开全部"
                        } else {
                            null
                        },
                        onTrailingClick = if (pendingReviews.size > 2) {
                            { showAllPending = !showAllPending }
                        } else {
                            null
                        },
                    )
                }
                items(
                    items = if (showAllPending) pendingReviews else pendingReviews.take(2),
                    key = { "banks-pending-job-${it.id}" },
                    contentType = { "pending-job" },
                ) { job ->
                    RecentImportCard(
                        job = job,
                        onDelete = { reviewToDeleteId = job.id },
                        onClick = {
                            viewModel.launchTask {
                                if (viewModel.openImportJobForReview(job.id)) onReview()
                            }
                        },
                    )
                }
            }
            if (unrecoverableReviews.isNotEmpty()) {
                item(key = "banks-unrecoverable-header") {
                    SectionHeader(title = "历史待校对任务 · ${unrecoverableReviews.size}")
                }
                items(
                    items = unrecoverableReviews,
                    key = { "banks-unrecoverable-job-${it.id}" },
                    contentType = { "unrecoverable-job" },
                ) { job ->
                    RecentImportCard(
                        job = job,
                        onClick = {},
                        onDelete = { reviewToDeleteId = job.id },
                        unrecoverable = true,
                    )
                }
            }
            item(contentType = "banks-count-header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${filtered.size} 个题库",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                    )
                    Text(
                        text = " · ${filtered.sumOf { it.questionCount }} 题",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { showCreateBankDialog = true },
                        modifier = Modifier.testTag("banks-create-bank"),
                    ) {
                        Text("新建题库")
                    }
                }
            }
            if (filtered.isEmpty()) {
                item(contentType = "empty") {
                    val stackEmptyButtons = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.2f
                    EmptyState(
                        title = if (banks.isEmpty()) "还没有题库" else "没有匹配的题库",
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 28.dp),
                        action = if (banks.isEmpty()) {
                            {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PrimaryActionButton(
                                        text = "导入题库",
                                        icon = Icons.Outlined.Add,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { showImportSheet = true },
                                    )
                                    if (stackEmptyButtons) {
                                        OutlinedActionButton(
                                            text = "粘贴导题",
                                            icon = Icons.Outlined.ContentPaste,
                                            compact = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = onPasteImport,
                                        )
                                        OutlinedActionButton(
                                            text = "载入示例题库",
                                            compact = true,
                                            modifier = Modifier.fillMaxWidth(),
                                            onClick = viewModel::loadSampleData,
                                        )
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            OutlinedActionButton(
                                                text = "粘贴导题",
                                                icon = Icons.Outlined.ContentPaste,
                                                compact = true,
                                                modifier = Modifier.weight(1f),
                                                onClick = onPasteImport,
                                            )
                                            OutlinedActionButton(
                                                text = "载入示例题库",
                                                compact = true,
                                                modifier = Modifier.weight(1f),
                                                onClick = viewModel::loadSampleData,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            {
                                OutlinedActionButton(
                                    text = "清空搜索",
                                    compact = true,
                                    onClick = { query = "" },
                                )
                            }
                        },
                    )
                }
            } else {
                items(filtered, key = { it.id }, contentType = { "bank-card" }) { bank ->
                    val isActive = bank.id == resolvedActiveId
                    BankCard(
                        bank = bank,
                        isActive = isActive,
                        pinned = bank.id in pinned,
                        onLongClick = { bankMenuId = bank.id },
                        onClick = { onOpenBank(bank.id) },
                        onSetActive = {
                            localActiveBankId = bank.id
                            onSelectActiveBank(bank.id)
                        },
                        onContinue = {
                            localActiveBankId = bank.id
                            onSelectActiveBank(bank.id)
                            if (bank.questionCount > 0 && bank.sequenceAnsweredCount >= bank.questionCount) {
                                restartBankId = bank.id
                            } else {
                                viewModel.launchTask {
                                    val result = viewModel.startSequenceQuiz(bank.id)
                                    if (result.started) {
                                        onQuiz()
                                    } else {
                                        viewModel.showMessage(result.message ?: "无法开始练习")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    if (showImportSheet) {
        LintiSheet(
            title = "导入题库",
            onDismiss = { showImportSheet = false },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeImportCard(
                    method = method,
                    onMethodChange = { method = it },
                    importTilesPerRow = importTilesPerRow,
                    hasApiKey = settings.hasApiKey,
                    importTasks = importTasks,
                    onOpenCamera = ::openCamera,
                    onOpenAnyDocument = ::openAnyDocument,
                    onPasteImport = {
                        showImportSheet = false
                        onPasteImport()
                    },
                    onOpenSplitImport = {
                        showImportSheet = false
                        onSplitImport()
                    },
                    onAiQuestions = {
                        showImportSheet = false
                        onAiQuestions()
                    },
                    onManualEntry = {
                        showImportSheet = false
                        viewModel.launchTask {
                            if (viewModel.startManualEntry()) onReview()
                        }
                    },
                    onOpenDocumentKind = ::openDocument,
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
                )
                ThinDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.background)
                        .clickable(enabled = !shareBusy, role = Role.Button) {
                            shareImportLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("import-shared-bank"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Outlined.FileDownload,
                        contentDescription = null,
                        tint = palette.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = if (shareBusy) "正在导入分享包…" else "导入分享包 (.zip)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    if (showCreateBankDialog) {
        BankEditDialog(
            title = "新建题库",
            confirmLabel = "创建",
            onDismiss = { showCreateBankDialog = false },
            onConfirm = { name, note ->
                showCreateBankDialog = false
                viewModel.launchTask {
                    try {
                        viewModel.createBank(name, note)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        viewModel.showMessage(error.message ?: "创建题库失败")
                    }
                }
            },
        )
    }

    val reviewToDelete = (pendingReviews + unrecoverableReviews).firstOrNull { it.id == reviewToDeleteId }
    if (reviewToDelete != null) {
        LintiConfirmationSheet(
            title = if (reviewToDelete in pendingReviews) "删除待校对草稿？" else "删除历史导入记录？",
            message = if (reviewToDelete in pendingReviews) {
                "将删除「${reviewToDelete.fileName}」和这次导入的校对修改。"
            } else {
                "将删除「${reviewToDelete.fileName}」这条旧导入记录，不会影响题库中的题目。"
            },
            confirmLabel = if (reviewToDelete in pendingReviews) "删除草稿" else "删除记录",
            danger = true,
            onDismiss = { reviewToDeleteId = null },
            onConfirm = {
                viewModel.deleteImportJob(reviewToDelete.id)
                reviewToDeleteId = null
            },
        )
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
}

@Composable
private fun BankCard(
    bank: BankSummary,
    isActive: Boolean,
    pinned: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onSetActive: () -> Unit,
    onContinue: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val progress = if (bank.questionCount == 0) {
        0f
    } else {
        (bank.sequenceAnsweredCount.toFloat() / bank.questionCount).coerceIn(0f, 1f)
    }
    val completed = bank.questionCount > 0 && bank.sequenceAnsweredCount >= bank.questionCount
    val (accent, accentSoft) = when ((bank.id % 4L).toInt()) {
        1 -> palette.aiAccent to palette.aiSoft
        2 -> palette.success to palette.successSoft
        3 -> palette.warning to palette.warningSoft
        else -> palette.primary to palette.primaryPale
    }
    LintiCard(
        shapeRadius = 16.dp,
        borderColor = if (isActive) palette.primary.copy(alpha = 0.42f) else Color.Unspecified,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.testTag("bank-card-${bank.id}"),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 42.dp, height = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accentSoft),
                ) {
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .fillMaxHeight()
                            .background(accent),
                    )
                    Icon(
                        Icons.AutoMirrored.Outlined.LibraryBooks,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(19.dp).align(Alignment.Center),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (pinned) "置顶 · " + bank.name else bank.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isActive) {
                            StatusPill(
                                text = "当前学习",
                                color = palette.primary,
                                background = palette.primarySoft,
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${bank.questionCount} 题 · " + if (bank.lastOpenedAt == null) "尚未开始" else "最近 ${formatRelativeDay(bank.lastOpenedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        completed -> "100%"
                        bank.sequenceAnsweredCount > 0 -> "${(progress * 100).toInt()}%"
                        else -> "0%"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (completed) palette.success else accent,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "错题 ${bank.wrongCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (bank.pendingWrongCount > 0) palette.error else palette.textSecondary,
                    maxLines = 1,
                )
                Text(
                    text = "收藏 ${bank.favoriteCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                )
                Text(
                    text = "笔记 ${bank.noteCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            SimpleProgressBar(progress = progress, progressColor = if (completed) palette.success else accent, height = 6.dp)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
            ) {
                if (!isActive) {
                    TextButton(
                        onClick = onSetActive,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("set-active-bank-${bank.id}"),
                    ) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "设为当前",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                OutlinedActionButton(
                    text = when {
                        completed -> "重刷"
                        bank.sequenceAnsweredCount > 0 -> "继续刷题"
                        else -> "刷题"
                    },
                    compact = true,
                    onClick = onContinue,
                )
            }
        }
    }
}

private data class PendingBankShare(
    val file: File,
    val bankName: String,
)

@Composable
fun BankHomeScreen(
    viewModel: LintiViewModel,
    bankId: Long,
    onBack: () -> Unit,
    onOpenHome: () -> Unit,
    onQuiz: () -> Unit,
    onExamSetup: () -> Unit,
    onTopicPractice: () -> Unit,
    onChapters: () -> Unit,
    onPastPapers: () -> Unit,
    onAiQuestions: () -> Unit,
    onAddQuestion: () -> Unit,
    onWrongBook: () -> Unit,
    onFavorites: () -> Unit,
    onNotes: () -> Unit,
    onSearch: () -> Unit,
    onFlashcards: () -> Unit,
    onRecite: () -> Unit,
    batchSectionSlot: (@Composable () -> Unit)? = null,
    batchSection: (LazyListScope.() -> Unit)? = null,
    batchOverlay: (@Composable () -> Unit)? = null,
    importSuccessSlot: (@Composable () -> Unit)? = null,
    selectedQuestionId: Long? = null,
    onOpenQuestion: (Long) -> Unit = {},
    onPracticeQuestion: (Long) -> Unit = {},
    onMarkQuestionReviewed: (Long) -> Unit = {},
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val shareBusy by viewModel.bankShareBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentContext by rememberUpdatedState(context)
    val palette = LocalLintiPalette.current
    val windowSize = rememberLintiWindowSize()
    val horizontalPadding = if (windowSize.isCompact) 16.dp else 24.dp
    var showRestartConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showClearQuestionsConfirm by rememberSaveable { mutableStateOf(false) }
    var showEditBankDialog by rememberSaveable { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var preparingShare by remember { mutableStateOf(false) }
    var pendingBankShare by remember { mutableStateOf<PendingBankShare?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val bank = banks.firstOrNull { it.id == bankId }
    val exportShareLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.startExportBankShare(bankId, uri)
    }

    LaunchedEffect(pendingBankShare) {
        val request = pendingBankShare ?: return@LaunchedEffect
        pendingBankShare = null
        try {
            val uri = FileProvider.getUriForFile(
                currentContext,
                "${currentContext.packageName}.fileprovider",
                request.file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "临题题库分享：${request.bankName}")
                clipData = ClipData.newRawUri(request.file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            currentContext.startActivity(Intent.createChooser(intent, "分享题库「${request.bankName}」"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            viewModel.showMessage("分享失败：${error.message ?: "无法打包题库"}")
        }
    }

    if (deleting) {
        Column(Modifier.fillMaxSize()) {
            LintiPageHeader(
                title = "正在删除题库…",
                modifier = Modifier.padding(horizontal = horizontalPadding),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                repeat(2) {
                    LintiCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            LintiPulseSkeleton(
                                modifier = Modifier.fillMaxWidth(0.45f).height(16.dp),
                                cornerRadius = 8.dp,
                            )
                            LintiPulseSkeleton(
                                modifier = Modifier.fillMaxWidth().height(12.dp),
                                cornerRadius = 6.dp,
                            )
                        }
                    }
                }
            }
        }
        return
    }

    if (bank == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(
                title = "题库",
                onBack = onBack,
                modifier = Modifier.padding(horizontal = horizontalPadding),
            )
            EmptyState(
                title = "题库不存在",
                action = {
                    OutlinedActionButton(text = "返回", compact = true, onClick = onBack)
                },
            )
        }
        return
    }

    val deleteActions: @Composable RowScope.() -> Unit = {
        IconButton(
            onClick = { showShareSheet = true },
            enabled = !deleting && !preparingShare && !shareBusy,
            modifier = Modifier.testTag("share-bank-button"),
        ) {
            Icon(
                Icons.Outlined.Share,
                contentDescription = "分享题库",
                tint = palette.textPrimary,
            )
        }
        Box {
            IconButton(
                onClick = { showMoreMenu = true },
                enabled = !deleting,
                modifier = Modifier.testTag("bank-more-actions"),
            ) {
                Icon(
                    Icons.Outlined.MoreVert,
                    contentDescription = "更多操作",
                    tint = palette.textPrimary,
                )
            }
            DropdownMenu(
                expanded = showMoreMenu,
                onDismissRequest = { showMoreMenu = false },
            ) {
                DropdownMenuItem(
                    text = { Text("编辑题库") },
                    leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                    modifier = Modifier.testTag("edit-bank-button"),
                    onClick = {
                        showMoreMenu = false
                        showEditBankDialog = true
                    },
                )
                DropdownMenuItem(
                    text = { Text("清空题库题目") },
                    leadingIcon = { Icon(Icons.Outlined.DeleteSweep, contentDescription = null) },
                    enabled = bank.questionCount > 0,
                    modifier = Modifier.testTag("clear-bank-questions-button"),
                    onClick = {
                        showMoreMenu = false
                        showClearQuestionsConfirm = true
                    },
                )
                DropdownMenuItem(
                    text = { Text("删除题库", color = palette.error) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Delete, contentDescription = null, tint = palette.error)
                    },
                    onClick = {
                        showMoreMenu = false
                        showDeleteConfirm = true
                    },
                )
            }
        }
    }

    val useTwoPane = windowSize.isExpanded
    val pageListState = rememberLazyListState()
    LintiCollapsingPage(bank.name, pageListState, onBack = onBack, actions = deleteActions) {
        Box(modifier = Modifier.fillMaxSize()) {
        if (useTwoPane) {
            BankHomeTwoPane(
                bank = bank,
                viewModel = viewModel,
                palette = palette,
                horizontalPadding = horizontalPadding,
                pageListState = pageListState,
                selectedQuestionId = selectedQuestionId,
                onBack = onBack,
                deleteActions = deleteActions,
                importSuccessSlot = importSuccessSlot,
                batchSectionSlot = batchSectionSlot,
                batchSection = batchSection,
                onStartSequence = {
                    viewModel.launchTask {
                        val result = viewModel.startSequenceQuiz(bank.id)
                        if (result.started) onQuiz()
                        else viewModel.showMessage(result.message ?: "无法开始练习")
                    }
                },
                onRestartRequest = { showRestartConfirm = true },
                onOpenHome = onOpenHome,
                onAiQuestions = onAiQuestions,
                onAddQuestion = onAddQuestion,
                onExamSetup = onExamSetup,
                onWrongBook = onWrongBook,
                onTopicPractice = onTopicPractice,
                onChapters = onChapters,
                onPastPapers = onPastPapers,
                onSearch = onSearch,
                onFlashcards = onFlashcards,
                onRecite = onRecite,
                onFavorites = onFavorites,
                onNotes = onNotes,
                onOpenQuestion = onOpenQuestion,
                onPracticeQuestion = onPracticeQuestion,
                onMarkQuestionReviewed = onMarkQuestionReviewed,
            )
        } else {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("bank-home-list"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = if (batchOverlay != null) 112.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "bank-header") {
                LintiPageHeader(
                    title = bank.name,
                    subtitle = "${bank.questionCount} 题 · 已练 ${bank.sequenceAnsweredCount} · ${formatRelativeDay(bank.lastOpenedAt)}",
                    onBack = onBack,
                    actions = deleteActions,
                )
            }
            if (importSuccessSlot != null) {
                item(key = "bank-import-success-slot") {
                    importSuccessSlot()
                }
            }
            item(key = "bank-search") {
                SearchEntry(onClick = onSearch)
            }
            item(key = "bank-actions") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedActionButton(text = "AI 出题", onClick = onAiQuestions, modifier = Modifier.weight(1f))
                    OutlinedActionButton(text = "新增题目", onClick = onAddQuestion, modifier = Modifier.weight(1f))
                }
            }
            if (bank.questionCount == 0) {
                item(key = "bank-empty") {
                    EmptyState(
                        title = "题库暂无题目",
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 24.dp),
                        action = {
                            OutlinedActionButton(
                                text = "返回导入",
                                compact = true,
                                onClick = onOpenHome,
                            )
                        },
                    )
                }
            }
            item(key = "bank-sequence-hero") {
                val progress = if (bank.questionCount == 0) {
                    0f
                } else {
                    bank.sequenceAnsweredCount.toFloat() / bank.questionCount
                }
                val roundComplete = bank.questionCount > 0 && bank.sequenceAnsweredCount >= bank.questionCount
                LintiCard(
                    shapeRadius = LintiRadius.xl,
                    containerColor = palette.heroContainer,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "顺序练习",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.heroSecondary,
                                )
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = bank.sequenceAnsweredCount.toString(),
                                        style = MaterialTheme.typography.displaySmall,
                                        color = palette.onHeroContainer,
                                    )
                                    Text(
                                        text = " / ${bank.questionCount}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.heroSecondary,
                                        modifier = Modifier.padding(bottom = 5.dp),
                                    )
                                }
                            }
                            val isDark = palette.background.luminance() < 0.25f
                            val ctaContainer = if (isDark) palette.primary else palette.onHeroContainer
                            val ctaContent = if (isDark) palette.onPrimary else palette.heroContainer
                            val heroCtaInteraction = remember { MutableInteractionSource() }
                            val heroCtaPressed by heroCtaInteraction.collectIsPressedAsState()
                            val heroCtaScale by animateFloatAsState(
                                if (heroCtaPressed) LintiMotion.ButtonPressScale else 1f,
                                tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
                                label = "bank-hero-cta-scale",
                            )
                            Button(
                                onClick = {
                                    if (roundComplete) {
                                        showRestartConfirm = true
                                    } else {
                                        viewModel.launchTask {
                                            val result = viewModel.startSequenceQuiz(bank.id)
                                            if (result.started) onQuiz()
                                            else viewModel.showMessage(result.message ?: "无法开始练习")
                                        }
                                    }
                                },
                                interactionSource = heroCtaInteraction,
                                enabled = bank.questionCount > 0,
                                shape = CircleShape,
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ctaContainer,
                                    contentColor = ctaContent,
                                    disabledContainerColor = palette.onHeroContainer.copy(alpha = 0.16f),
                                    disabledContentColor = palette.heroSecondary,
                                ),
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = heroCtaScale
                                        scaleY = heroCtaScale
                                    }
                                    .heightIn(min = 50.dp),
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = when {
                                        bank.questionCount == 0 -> "暂无题目"
                                        roundComplete -> "重新开始"
                                        bank.sequenceAnsweredCount > 0 -> "继续练习"
                                        else -> "开始练习"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        SimpleProgressBar(
                            progress = progress,
                            trackColor = palette.onHeroContainer.copy(alpha = 0.14f),
                            progressColor = if (roundComplete) palette.success else palette.heroAccent,
                        )
                    }
                }
            }
            item(key = "bank-metrics") {
                MetricStrip(
                    items = listOf(
                        MetricItem("${bank.questionCount}", "题量"),
                        MetricItem("${bank.pendingWrongCount}", "待复习", valueColor = if (bank.pendingWrongCount > 0) palette.error else palette.textPrimary),
                        MetricItem("${bank.favoriteCount}", "收藏"),
                        MetricItem("${bank.noteCount}", "笔记"),
                    ),
                )
            }
            if (batchSectionSlot != null) {
                item(key = "bank-batch-section") {
                    batchSectionSlot()
                }
            }
            batchSection?.invoke(this)
            item(key = "bank-practice-section") {
                SectionHeader(title = "刷题与考试")
            }
            item(key = "bank-practice-actions") {
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs)) {
                            FeatureTile(
                                icon = StudyFeature.EXAM.icon,
                                label = "模拟考试",
                                onClick = onExamSetup,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.EXAM.iconColor(palette),
                                iconBackground = StudyFeature.EXAM.iconBackground(palette),
                            )
                            FeatureTile(
                                icon = StudyFeature.WRONG_BOOK.icon,
                                label = "错题重练",
                                onClick = onWrongBook,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.WRONG_BOOK.iconColor(palette),
                                iconBackground = StudyFeature.WRONG_BOOK.iconBackground(palette),
                                badge = bank.pendingWrongCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                                contentDesc = bank.pendingWrongCount.takeIf { it > 0 }?.let { "错题重练，待复习 $it 题" },
                            )
                            FeatureTile(
                                icon = StudyFeature.TOPIC.icon,
                                label = "专项练习",
                                onClick = onTopicPractice,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.TOPIC.iconColor(palette),
                                iconBackground = StudyFeature.TOPIC.iconBackground(palette),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs)) {
                            FeatureTile(
                                icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                                label = "章节",
                                onClick = onChapters,
                                modifier = Modifier.weight(1f),
                                iconColor = palette.success,
                                iconBackground = palette.successSoft,
                            )
                            FeatureTile(
                                icon = Icons.Outlined.Description,
                                label = "真题",
                                onClick = onPastPapers,
                                modifier = Modifier.weight(1f),
                                iconColor = palette.warning,
                                iconBackground = palette.warningSoft,
                            )
                            FeatureTile(
                                icon = Icons.Outlined.Search,
                                label = "搜索",
                                onClick = onSearch,
                                modifier = Modifier.weight(1f),
                                iconColor = palette.primary,
                                iconBackground = palette.primaryPale,
                            )
                        }
                    }
                }
            }
            item(key = "bank-memory-section") {
                SectionHeader(title = "记忆与整理")
            }
            item(key = "bank-memory-actions") {
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Row(horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs)) {
                        FeatureTile(
                            icon = StudyFeature.FLASHCARDS.icon,
                            label = "闪卡",
                            onClick = onFlashcards,
                            modifier = Modifier.weight(1f),
                            iconColor = StudyFeature.FLASHCARDS.iconColor(palette),
                            iconBackground = StudyFeature.FLASHCARDS.iconBackground(palette),
                        )
                        FeatureTile(
                            icon = StudyFeature.RECITE.icon,
                            label = "背题",
                            onClick = onRecite,
                            modifier = Modifier.weight(1f),
                            iconColor = StudyFeature.RECITE.iconColor(palette),
                            iconBackground = StudyFeature.RECITE.iconBackground(palette),
                        )
                        FeatureTile(
                            icon = StudyFeature.FAVORITES.icon,
                            label = "收藏",
                            onClick = onFavorites,
                            modifier = Modifier.weight(1f),
                            iconColor = StudyFeature.FAVORITES.iconColor(palette),
                            iconBackground = StudyFeature.FAVORITES.iconBackground(palette),
                            badge = bank.favoriteCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                            badgeColor = palette.warning,
                            badgeBackground = palette.warningSoft,
                            contentDesc = bank.favoriteCount.takeIf { it > 0 }?.let { "收藏，共 $it 题" },
                        )
                        FeatureTile(
                            icon = Icons.Outlined.EditNote,
                            label = "笔记",
                            onClick = onNotes,
                            modifier = Modifier.weight(1f),
                            iconColor = palette.aiAccent,
                            iconBackground = palette.aiSoft,
                        )
                    }
                }
            }
            if (bank.note != null) {
                item(key = "bank-note") {
                    LintiCard(containerColor = palette.background, borderColor = palette.line) {
                        Column {
                            Text(
                                text = "题库备注",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = bank.note,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                            )
                        }
                    }
                }
            }
        }
        }
        if (batchOverlay != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = LintiSpacing.sm, vertical = 10.dp),
            ) {
                batchOverlay()
            }
        }
        }
    }

    if (showRestartConfirm) {
        LintiConfirmationSheet(
            title = "重新开始一轮？",
            message = "本轮顺序进度将清零，历史作答记录保留。",
            confirmLabel = "重新开始",
            onDismiss = { showRestartConfirm = false },
            onConfirm = {
                showRestartConfirm = false
                viewModel.launchTask {
                    viewModel.restartSequenceRound(bank.id)
                    val result = viewModel.startSequenceQuiz(bank.id)
                    if (result.started) onQuiz() else viewModel.showMessage(result.message ?: "无法开始练习")
                }
            },
        )
    }

    if (showShareSheet) {
        LintiSheet(
            title = "分享题库「${bank.name}」",
            onDismiss = { showShareSheet = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "包含 ${bank.questionCount} 道题目、章节、真题卷与题图，不含个人记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                LintiCard(shapeRadius = 16.dp, containerColor = palette.background) {
                    Column {
                        LintiMenuRow(
                            icon = Icons.Outlined.Share,
                            title = if (preparingShare) "正在打包题库…" else "系统分享",
                            subtitle = "生成 .zip 分享包并调用系统分享",
                            onClick = {
                                if (!preparingShare && !shareBusy) {
                                    showShareSheet = false
                                    preparingShare = true
                                    val targetBankId = bank.id
                                    val targetBankName = bank.name
                                    viewModel.launchTask {
                                        try {
                                            val file = viewModel.prepareBankShareFile(targetBankId)
                                            pendingBankShare = PendingBankShare(
                                                file = file,
                                                bankName = targetBankName,
                                            )
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            viewModel.showMessage("分享失败：${error.message ?: "无法打包题库"}")
                                        } finally {
                                            preparingShare = false
                                        }
                                    }
                                }
                            },
                        )
                        ThinDivider()
                        LintiMenuRow(
                            icon = Icons.Outlined.SaveAlt,
                            title = "导出分享包到文件",
                            subtitle = BankShareArchive.suggestedFileName(bank.name),
                            onClick = {
                                showShareSheet = false
                                exportShareLauncher.launch(BankShareArchive.suggestedFileName(bank.name))
                            },
                        )
                    }
                }
            }
        }
    }

    if (showEditBankDialog) {
        BankEditDialog(
            title = "编辑题库",
            initialName = bank.name,
            initialNote = bank.note,
            confirmLabel = "保存",
            onDismiss = { showEditBankDialog = false },
            onConfirm = { name, note ->
                showEditBankDialog = false
                viewModel.launchTask {
                    try {
                        viewModel.updateBank(bank.id, name, note)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        viewModel.showMessage(error.message ?: "保存题库失败")
                    }
                }
            },
        )
    }

    if (showClearQuestionsConfirm) {
        LintiConfirmationSheet(
            title = "清空题库「${bank.name}」的全部题目？",
            message = "将删除其中 ${bank.questionCount} 道题目及其错题、收藏、笔记与练习记录，不可撤销。",
            confirmLabel = "清空题目",
            danger = true,
            onDismiss = { showClearQuestionsConfirm = false },
            onConfirm = {
                showClearQuestionsConfirm = false
                viewModel.launchTask { viewModel.clearBankQuestions(bank.id) }
            },
        )
    }

    if (showDeleteConfirm) {
        LintiConfirmationSheet(
            title = "删除题库「${bank.name}」？",
            message = "将删除其中 ${bank.questionCount} 道题及练习进度，不可撤销。",
            confirmLabel = "删除题库",
            danger = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                if (!deleting) {
                    deleting = true
                    viewModel.launchTask {
                        try {
                            viewModel.deleteBank(bank.id)
                            onBack()
                        } finally {
                            deleting = false
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun BankEditDialog(
    title: String,
    initialName: String = "",
    initialNote: String? = null,
    confirmLabel: String = "保存",
    onDismiss: () -> Unit,
    onConfirm: (String, String?) -> Unit,
) {
    var name by rememberSaveable(title, initialName) { mutableStateOf(initialName) }
    var note by rememberSaveable(title, initialNote) { mutableStateOf(initialNote.orEmpty()) }
    LintiSheet(
        title = title,
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth().testTag("bank-edit-name"),
                label = { Text("题库名称") },
                placeholder = { Text("例如：内科学复习题集") },
                singleLine = true,
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth().testTag("bank-edit-note"),
                label = { Text("备注（可选）") },
                minLines = 2,
                maxLines = 4,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedActionButton(
                    text = "取消",
                    compact = true,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                PrimaryActionButton(
                    text = confirmLabel,
                    enabled = name.isNotBlank(),
                    onClick = { onConfirm(name.trim(), note.trim().ifEmpty { null }) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SearchEntry(onClick: () -> Unit) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val borderColor = (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.65f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LintiRadius.md))
            .background(palette.surface)
            .border(LintiBorders.hairline, borderColor, RoundedCornerShape(LintiRadius.md))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = LintiSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text = "搜索题干、知识点或答案",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary,
        )
    }
}

@Composable
private fun BankHomeTwoPane(
    bank: BankSummary,
    viewModel: LintiViewModel,
    palette: LintiPalette,
    horizontalPadding: Dp,
    pageListState: LazyListState,
    selectedQuestionId: Long?,
    onBack: () -> Unit,
    deleteActions: @Composable RowScope.() -> Unit,
    importSuccessSlot: (@Composable () -> Unit)?,
    batchSectionSlot: (@Composable () -> Unit)?,
    batchSection: (LazyListScope.() -> Unit)?,
    onStartSequence: () -> Unit,
    onRestartRequest: () -> Unit,
    onOpenHome: () -> Unit,
    onAiQuestions: () -> Unit,
    onAddQuestion: () -> Unit,
    onExamSetup: () -> Unit,
    onWrongBook: () -> Unit,
    onTopicPractice: () -> Unit,
    onChapters: () -> Unit,
    onPastPapers: () -> Unit,
    onSearch: () -> Unit,
    onFlashcards: () -> Unit,
    onRecite: () -> Unit,
    onFavorites: () -> Unit,
    onNotes: () -> Unit,
    onOpenQuestion: (Long) -> Unit,
    onPracticeQuestion: (Long) -> Unit,
    onMarkQuestionReviewed: (Long) -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier
                .weight(0.46f)
                .fillMaxHeight()
                .testTag("bank-home-list"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = 12.dp,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "bank-header") {
                LintiPageHeader(
                    title = bank.name,
                    subtitle = "${bank.questionCount} 题 · 已练 ${bank.sequenceAnsweredCount} · ${formatRelativeDay(bank.lastOpenedAt)}",
                    onBack = onBack,
                    actions = deleteActions,
                )
            }
            if (importSuccessSlot != null) {
                item(key = "bank-import-success-slot") {
                    importSuccessSlot()
                }
            }
            item(key = "bank-search") {
                SearchEntry(onClick = onSearch)
            }
            if (bank.questionCount == 0) {
                item(key = "bank-empty") {
                    EmptyState(
                        title = "题库暂无题目",
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 20.dp),
                        action = {
                            OutlinedActionButton(
                                text = "返回导入",
                                compact = true,
                                onClick = onOpenHome,
                            )
                        },
                    )
                }
            }
            if (batchSectionSlot != null) {
                item(key = "bank-batch-section") {
                    batchSectionSlot()
                }
            }
            batchSection?.invoke(this)
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(palette.line.copy(alpha = 0.7f)),
        )
        Column(
            modifier = Modifier
                .weight(0.54f)
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 16.dp,
                    end = horizontalPadding,
                    top = LocalEdgeToEdgeTopPadding.current,
                    bottom = 24.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BankSequenceHeroCard(
                bank = bank,
                onStart = onStartSequence,
                onRestartRequest = onRestartRequest,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedActionButton("模拟考试", compact = true, onClick = onExamSetup)
                OutlinedActionButton("错题重练", compact = true, onClick = onWrongBook)
                OutlinedActionButton("专项练习", compact = true, onClick = onTopicPractice)
                OutlinedActionButton("章节", compact = true, onClick = onChapters)
                OutlinedActionButton("真题", compact = true, onClick = onPastPapers)
                OutlinedActionButton("搜索", compact = true, onClick = onSearch)
                OutlinedActionButton("闪卡", compact = true, onClick = onFlashcards)
                OutlinedActionButton("背题", compact = true, onClick = onRecite)
                OutlinedActionButton("收藏", compact = true, onClick = onFavorites)
                OutlinedActionButton("笔记", compact = true, onClick = onNotes)
                OutlinedActionButton("AI 出题", compact = true, onClick = onAiQuestions)
                OutlinedActionButton("新增题目", compact = true, onClick = onAddQuestion)
            }
            MetricStrip(
                items = listOf(
                    MetricItem("${bank.questionCount}", "题量"),
                    MetricItem(
                        "${bank.pendingWrongCount}",
                        "待复习",
                        valueColor = if (bank.pendingWrongCount > 0) palette.error else palette.textPrimary,
                    ),
                    MetricItem("${bank.favoriteCount}", "收藏"),
                    MetricItem("${bank.noteCount}", "笔记"),
                ),
            )
            if (selectedQuestionId == null) {
                EmptyState(
                    title = "从左侧选择题目查看详情",
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 24.dp),
                )
            } else {
                BankQuestionDetailCard(
                    questionId = selectedQuestionId,
                    viewModel = viewModel,
                    onOpenQuestion = onOpenQuestion,
                    onPracticeQuestion = onPracticeQuestion,
                    onMarkQuestionReviewed = onMarkQuestionReviewed,
                )
            }
            bank.note?.takeIf { it.isNotBlank() }?.let { note ->
                LintiCard(containerColor = palette.background, borderColor = palette.line) {
                    Column {
                        Text(
                            text = "题库备注",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BankSequenceHeroCard(
    bank: BankSummary,
    onStart: () -> Unit,
    onRestartRequest: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val progress = if (bank.questionCount == 0) {
        0f
    } else {
        bank.sequenceAnsweredCount.toFloat() / bank.questionCount
    }
    val roundComplete = bank.questionCount > 0 && bank.sequenceAnsweredCount >= bank.questionCount
    LintiCard(
        shapeRadius = LintiRadius.xl,
        containerColor = palette.heroContainer,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "顺序练习",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.heroSecondary,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = bank.sequenceAnsweredCount.toString(),
                            style = MaterialTheme.typography.displaySmall,
                            color = palette.onHeroContainer,
                        )
                        Text(
                            text = " / ${bank.questionCount}",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.heroSecondary,
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                    }
                }
                val isDark = palette.background.luminance() < 0.25f
                val ctaContainer = if (isDark) palette.primary else palette.onHeroContainer
                val ctaContent = if (isDark) palette.onPrimary else palette.heroContainer
                Button(
                    onClick = {
                        if (roundComplete) onRestartRequest() else onStart()
                    },
                    enabled = bank.questionCount > 0,
                    shape = CircleShape,
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ctaContainer,
                        contentColor = ctaContent,
                        disabledContainerColor = palette.onHeroContainer.copy(alpha = 0.16f),
                        disabledContentColor = palette.heroSecondary,
                    ),
                    modifier = Modifier.heightIn(min = 50.dp),
                ) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            bank.questionCount == 0 -> "暂无题目"
                            roundComplete -> "重新开始"
                            bank.sequenceAnsweredCount > 0 -> "继续练习"
                            else -> "开始练习"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SimpleProgressBar(
                progress = progress,
                trackColor = palette.onHeroContainer.copy(alpha = 0.14f),
                progressColor = if (roundComplete) palette.success else palette.heroAccent,
            )
        }
    }
}

@Composable
private fun BankQuestionDetailCard(
    questionId: Long,
    viewModel: LintiViewModel,
    onOpenQuestion: (Long) -> Unit,
    onPracticeQuestion: (Long) -> Unit,
    onMarkQuestionReviewed: (Long) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val question by produceState<Question?>(initialValue = null, questionId, viewModel) {
        value = runCatching { viewModel.questionForEdit(questionId) }.getOrNull() ?: value
    }
    val item = question
    LintiCard(
        shapeRadius = LintiRadius.lg,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bank-question-detail"),
    ) {
        if (item == null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = palette.primary,
                )
                Text(
                    text = "正在加载题目详情…",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = item.sourceNumber.ifBlank { "#${item.id}" },
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                    )
                    StatusPill(item.type.label, color = palette.primary, background = palette.primaryPale)
                    if (item.needsReview) {
                        StatusPill("待复核", color = palette.aiAccent, background = palette.aiSoft)
                    }
                    Spacer(Modifier.weight(1f))
                }
                Text(
                    text = item.stem,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.textPrimary,
                )
                QuestionImages(item.images)
                if (item.options.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.options.forEach { option ->
                            Text(
                                text = "${option.label}. ${option.text}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                            )
                        }
                    }
                }
                Text(
                    text = "答案：${AnswerNormalizer.displayAnswer(item.type, item.answer)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.primary,
                )
                if (item.explanation.isNotBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "解析",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                        )
                        Text(
                            text = item.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrimaryActionButton(
                        text = "从此题刷",
                        onClick = { onPracticeQuestion(item.id) },
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedActionButton(
                        text = "编辑",
                        compact = true,
                        onClick = { onOpenQuestion(item.id) },
                    )
                    if (item.needsReview) {
                        OutlinedActionButton(
                            text = "标记已复核",
                            compact = true,
                            onClick = { onMarkQuestionReviewed(item.id) },
                        )
                    }
                }
            }
        }
    }
}
