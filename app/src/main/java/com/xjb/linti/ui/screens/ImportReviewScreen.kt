package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.saveable.listSaver
import android.util.Log
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.images.ImageBitmaps
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.DuplicateDetectionResult
import com.xjb.linti.domain.DuplicateMatch
import com.xjb.linti.domain.DuplicateReason
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionDeduplicator
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.ui.DraftLocalIdTracker
import com.xjb.linti.ui.ImportUiState
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.adaptDraftToType
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LocalImageDecodeContext
import com.xjb.linti.ui.components.MetricItem
import com.xjb.linti.ui.components.MetricStrip
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionDraftEditor
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.findActivity
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.data.import.PdfPageRenderer
import com.xjb.linti.data.import.PdfPageSubsetExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun ImportReviewScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onImported: (Long) -> Unit,
    loadExistingStems: suspend (Long) -> List<String> = viewModel::questionStemsForBank,
    onBatchDeleteDrafts: (Set<Int>) -> Unit = viewModel::batchDeleteDrafts,
    onBatchChangeDraftType: (Set<Int>, QuestionType) -> Unit = viewModel::batchChangeDraftType,
) {
    val state by viewModel.importState.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val palette = LocalLintiPalette.current

    val intSetSaver = remember { listSaver<Set<Int>, Int>(save = { it.toList() }, restore = { it.toSet() }) }
    var expandedConfirmed by rememberSaveable(state.jobId, state.fileName, stateSaver = intSetSaver) {
        mutableStateOf<Set<Int>>(emptySet())
    }
    var confirmedExpanded by rememberSaveable(state.jobId, state.fileName) { mutableStateOf(true) }
    var viewingSourceIndex by rememberSaveable(state.jobId, state.fileName) { mutableStateOf<Int?>(null) }

    // 批量管理状态
    var batchMode by rememberSaveable(state.jobId, state.fileName) { mutableStateOf(false) }
    var selectedIndices by rememberSaveable(state.jobId, state.fileName, stateSaver = intSetSaver) {
        mutableStateOf<Set<Int>>(emptySet())
    }
    BackHandler(enabled = batchMode) {
        batchMode = false
        selectedIndices = emptySet()
    }
    var showBatchTypeSheet by rememberSaveable { mutableStateOf(false) }
    var showBatchDeleteConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.drafts.size) {
        val validRange = state.drafts.indices
        selectedIndices = selectedIndices.filterTo(HashSet()) { it in validRange }
        expandedConfirmed = expandedConfirmed.filterTo(HashSet()) { it in validRange }
        if (state.drafts.isEmpty()) {
            batchMode = false
        }
    }

    val targetBankId = state.targetBankId
    var targetChapters by remember(targetBankId) { mutableStateOf<List<Chapter>>(emptyList()) }
    LaunchedEffect(targetBankId) {
        targetChapters = if (targetBankId == null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                try {
                    viewModel.getChapters(targetBankId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("ImportReviewScreen", "Failed to load review metadata", e)
                    emptyList()
                }
            }
        }
    }
    var existingStems by remember(targetBankId, loadExistingStems) {
        mutableStateOf<List<String>>(emptyList())
    }
    LaunchedEffect(targetBankId, loadExistingStems) {
        if (targetBankId == null) {
            existingStems = emptyList()
        } else {
            existingStems = withContext(Dispatchers.IO) {
                try {
                    loadExistingStems(targetBankId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("ImportReviewScreen", "Failed to load review metadata", e)
                    emptyList()
                }
            }
        }
    }

    var duplicateResult by remember { mutableStateOf(DuplicateDetectionResult()) }
    var lastDedupContext by remember { mutableStateOf<Triple<Long?, Long?, Int>?>(null) }
    LaunchedEffect(state.drafts, existingStems, state.jobId, targetBankId) {
        val contextKey = Triple(state.jobId, targetBankId, existingStems.size)
        if (state.drafts.isEmpty()) {
            duplicateResult = DuplicateDetectionResult()
            lastDedupContext = contextKey
            return@LaunchedEffect
        }
        val isInitialOrBankSwitch = lastDedupContext != contextKey
        if (!isInitialOrBankSwitch) {
            delay(DEDUP_DEBOUNCE_MS)
        }
        val computed = withContext(Dispatchers.Default) {
            QuestionDeduplicator.findDuplicates(state.drafts, existingStems)
        }
        duplicateResult = computed
        lastDedupContext = contextKey
    }
    val localIdTracker = remember(state.jobId, state.fileName) { DraftLocalIdTracker() }
    val draftLocalIds = remember(localIdTracker, state.drafts.size) {
        localIdTracker.syncToSize(state.drafts.size)
    }

    fun performBatchDelete(indices: Set<Int>) {
        val valid = indices.filterTo(HashSet()) { it in state.drafts.indices }
        if (valid.isEmpty()) return
        selectedIndices = selectedIndices - valid
        expandedConfirmed = emptySet()
        localIdTracker.removeIndices(valid)
        onBatchDeleteDrafts(valid)
        viewModel.showMessage("已移除 ${valid.size} 道题目")
    }

    fun performBatchChangeType(indices: Set<Int>, targetType: QuestionType) {
        val valid = indices.filterTo(HashSet()) { it in state.drafts.indices }
        if (valid.isEmpty()) return
        onBatchChangeDraftType(valid, targetType)
        viewModel.showMessage("已将 ${valid.size} 题修改为${targetType.label}")
    }

    // 返回首页时保留待校对草稿和 OCR 对照文件，便于稍后继续；释放内存中的 PDF 原页缓存。
    val currentPdfPath by rememberUpdatedState(state.pdfPreviewPath)
    DisposableEffect(Unit) {
        onDispose {
            if (context.findActivity()?.isChangingConfigurations != true) {
                currentPdfPath?.let { PdfPageRenderer.clearCache(it) }
                viewModel.onReviewScreenLeft()
            }
        }
    }

    if (state.drafts.isEmpty()) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(
                modifier = Modifier.padding(horizontal = 16.dp),
                title = "校对并入库",
                subtitle = state.fileName.ifBlank { null },
                onBack = onBack,
            )
            LintiCard(
                modifier = Modifier.padding(20.dp),
                containerColor = palette.primaryPale,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    EmptyState(
                        title = "暂无可校对题目",
                        action = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedActionButton(text = "返回", onClick = onBack)
                                OutlinedActionButton(
                                    text = "手动录入",
                                    onClick = {
        viewModel.launchTask {
                                            viewModel.startManualEntry()
                                        }
                                    },
                                )
                            }
                        },
                    )
                    if (state.error != null) {
                        WarningNote(message = state.error.orEmpty())
                    }
                    if (state.warnings.isNotEmpty()) {
                        state.warnings.filter { it != state.error }.forEach { warning ->
                            WarningNote(message = warning)
                        }
                    }
                }
            }
        }
        return
    }

    val confirmed = state.drafts.indices.mapNotNull { index ->
        val draft = state.drafts[index]
        if (!draft.needsReview) index to draft else null
    }
    val pending = state.drafts.indices.mapNotNull { index ->
        val draft = state.drafts[index]
        if (draft.needsReview) index to draft else null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "校对并入库",
            subtitle = if (state.isSplitFile) {
                "试题 ${state.fileName} · 答案 ${state.answerFileName}"
            } else {
                state.fileName
            },
            onBack = onBack,
            actions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (batchMode) palette.primary else palette.surface)
                            .clickable {
                                batchMode = !batchMode
                                if (!batchMode) selectedIndices = emptySet()
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("review-batch-toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = null,
                            tint = if (batchMode) palette.onPrimary else palette.textPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (batchMode) "完成" else "批量管理",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (batchMode) palette.onPrimary else palette.textPrimary,
                        )
                    }
                    val ocrSource = state.ocrSource
                    StatusPill(
                        text = when {
                            state.isSplitFile -> "分文件匹配"
                            ocrSource != null -> ocrSource.label
                            state.method == ImportMethod.AI_ONLY -> "AI 识别"
                            else -> "本地优先"
                        },
                        color = if (state.isSplitFile ||
                            ocrSource != null ||
                            state.method != ImportMethod.AI_ONLY
                        ) {
                            palette.primary
                        } else {
                            palette.aiAccent
                        },
                        background = if (state.isSplitFile ||
                            ocrSource != null ||
                            state.method != ImportMethod.AI_ONLY
                        ) {
                            palette.primaryPale
                        } else {
                            palette.aiSoft
                        },
                    )
                }
            },
        )

        if (batchMode) {
            BatchSelectionStrip(
                selectedCount = selectedIndices.size,
                totalCount = state.drafts.size,
                pendingCount = pending.size,
                allSelected = selectedIndices.size == state.drafts.size && state.drafts.isNotEmpty(),
                onToggleSelectAll = {
                    selectedIndices = if (selectedIndices.size == state.drafts.size) {
                        emptySet()
                    } else {
                        state.drafts.indices.toSet()
                    }
                },
                onSelectPendingOnly = {
                    selectedIndices = pending.mapTo(HashSet()) { it.first }
                },
                onCancel = {
                    batchMode = false
                    selectedIndices = emptySet()
                },
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            item(key = "review-target-bank") {
                TargetBankSection(
                    selectedBankId = state.targetBankId,
                    newBankName = state.newBankName,
                    banks = banks.map { it.id to it.name },
                    chapters = targetChapters,
                    selectedChapterId = state.targetChapterId,
                    onSelectBank = viewModel::updateImportTargetBank,
                    onNewBankNameChange = viewModel::updateImportNewBankName,
                    onSelectChapter = viewModel::updateImportTargetChapter,
                )
            }
            item {
                MetricStrip(
                    items = listOf(
                        MetricItem(state.drafts.size.toString(), "识别"),
                        MetricItem(
                            confirmed.size.toString(),
                            "已确认",
                            palette.success,
                        ),
                        MetricItem(
                            pending.size.toString(),
                            "待确认",
                            palette.warning,
                        ),
                        MetricItem(state.failedCount.toString(), "失败"),
                    ),
                )
            }
            if (duplicateResult.hasDuplicates) {
                item {
                    DuplicateAlertBanner(
                        result = duplicateResult,
                        onSkipDuplicates = {
                            performBatchDelete(duplicateResult.duplicateIndices)
                        },
                    )
                }
            }
            if (state.warnings.isNotEmpty()) {
                item {
                    WarningNote(
                        message = state.warnings.joinToString("；"),
                    )
                }
            }
            if (state.error != null) {
                item {
                    WarningNote(message = state.error.orEmpty())
                }
            }

            if (confirmed.isNotEmpty()) {
                item(contentType = "section_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "已确认 ${confirmed.size} 题",
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { confirmedExpanded = !confirmedExpanded },
                        ) {
                            Text(
                                if (confirmedExpanded) "收起" else "展开",
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
                if (confirmedExpanded) {
                    items(
                        confirmed,
                        key = { "confirmed-${draftLocalIds.getOrNull(it.first) ?: it.first}" },
                        contentType = { "confirmed_draft" },
                    ) { pair ->
                        val index = pair.first
                        val draft = state.drafts[index]
                        val expanded = !batchMode && index in expandedConfirmed
                        val dupMatch = duplicateResult.matches[index]
                        ConfirmedDraftRow(
                            draft = draft,
                            expanded = expanded,
                            duplicateMatch = dupMatch,
                            batchMode = batchMode,
                            selected = index in selectedIndices,
                            onSelectToggle = {
                                selectedIndices = if (index in selectedIndices) {
                                    selectedIndices - index
                                } else {
                                    selectedIndices + index
                                }
                            },
                            onToggle = {
                                expandedConfirmed = if (expanded) {
                                    expandedConfirmed - index
                                } else {
                                    expandedConfirmed + index
                                }
                            },
                        )
                        if (expanded) {
                            QuestionDraftEditor(
                                draft = draft,
                                index = index,
                                onChange = { viewModel.updateImportDraft(index, it) },
                            )
                            if (state.ocrSource != null) {
                                OcrSourceRow(
                                    source = state.ocrSource ?: return@items,
                                    page = state.sourcePages[index],
                                    snippet = draft.rawSnippet,
                                    hasOriginal = state.hasOcrOriginal(index),
                                    onView = { viewingSourceIndex = index },
                                )
                            }
                        }
                    }
                }
            }

            if (pending.isNotEmpty()) {
                item(contentType = "section_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = "待确认 ${pending.size} 题",
                            modifier = Modifier.weight(1f),
                        )
                        if (!batchMode) {
                            TextButton(
                                onClick = {
                                    val count = viewModel.confirmAllValidImportDrafts()
                                    val remaining = viewModel.importState.value.pendingCount
                                    viewModel.showMessage(
                                        when {
                                            count > 0 && remaining == 0 -> "已确认全部 $count 道题"
                                            count > 0 -> "已确认 $count 题，仍有 $remaining 题需补充或修正"
                                            else -> "待确认题目缺少答案或存在格式问题，请逐条完善后再确认"
                                        },
                                    )
                                },
                            ) {
                                Text("全部确认")
                            }
                        }
                    }
                }
                items(
                    pending,
                    key = { "pending-${draftLocalIds.getOrNull(it.first) ?: it.first}" },
                    contentType = { "pending_draft" },
                ) { pair ->
                    val index = pair.first
                    val draft = state.drafts[index]
                    val dupMatch = duplicateResult.matches[index]
                    if (batchMode) {
                        BatchDraftSelectRow(
                            index = index,
                            draft = draft,
                            duplicateMatch = dupMatch,
                            selected = index in selectedIndices,
                            onSelectToggle = {
                                selectedIndices = if (index in selectedIndices) {
                                    selectedIndices - index
                                } else {
                                    selectedIndices + index
                                }
                            },
                        )
                    } else {
                        if (dupMatch != null) {
                            DuplicateDraftTagRow(match = dupMatch)
                        }
                        QuestionDraftEditor(
                            draft = draft,
                            index = index,
                            onChange = { viewModel.updateImportDraft(index, it) },
                        )
                        if (state.ocrSource != null) {
                            OcrSourceRow(
                                source = state.ocrSource ?: return@items,
                                page = state.sourcePages[index],
                                snippet = draft.rawSnippet,
                                hasOriginal = state.hasOcrOriginal(index),
                                onView = { viewingSourceIndex = index },
                            )
                        }
                        val problem = state.splitProblems[index]
                        if (problem is SplitDraftProblem.Conflict) {
                            SplitConflictActions(
                                problem = problem,
                                onUseExternal = { viewModel.resolveSplitConflict(index, useExternalAnswer = true) },
                                onKeepInline = { viewModel.resolveSplitConflict(index, useExternalAnswer = false) },
                            )
                        }
                    }
                }
            }

        }

        if (batchMode) {
            Surface(
                color = palette.surface,
                shadowElevation = 8.dp,
            ) {
                Column {
                    ThinDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedActionButton(
                            text = "修改题型",
                            icon = Icons.Outlined.SwapHoriz,
                            enabled = selectedIndices.isNotEmpty(),
                            onClick = { showBatchTypeSheet = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("review-batch-type-btn"),
                        )
                        Button(
                            onClick = { showBatchDeleteConfirm = true },
                            enabled = selectedIndices.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("review-batch-delete-btn"),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.error,
                                contentColor = palette.onError,
                                disabledContainerColor = palette.surfaceContainer,
                                disabledContentColor = palette.textTertiary,
                            ),
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (selectedIndices.isEmpty()) "删除所选" else "删除 (${selectedIndices.size})",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        } else {
            Surface(
                color = palette.surface,
                shadowElevation = 8.dp,
            ) {
                Column {
                    ThinDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onBack,
                            modifier = Modifier.height(48.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.background,
                                contentColor = palette.textPrimary,
                            ),
                        ) {
                            Text("返回修改")
                        }
                        val ocrBlocked = state.saveBlocked
                        PrimaryActionButton(
                            text = when {
                                state.isConfirming -> "正在入库…"
                                ocrBlocked -> "先处理 ${state.blockingDraftCount} 道题"
                                state.targetBankId != null -> "追加 ${state.drafts.size} 题"
                                else -> "创建并入库 ${state.drafts.size} 题"
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !state.isConfirming &&
                                state.drafts.isNotEmpty() &&
                                !ocrBlocked &&
                                (state.targetBankId != null || state.newBankName.isNotBlank()),
                            onClick = {
                                viewModel.launchTask {
                                    when (val result = viewModel.confirmImport()) {
                                        is ConfirmImportResult.Success -> {
                                            onImported(result.value.bankId)
                                        }
                                        is ConfirmImportResult.Failure -> Unit
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showBatchTypeSheet) {
        val currentSelectedType = selectedIndices
            .mapNotNull { state.drafts.getOrNull(it)?.type }
            .distinct()
            .singleOrNull() ?: QuestionType.SINGLE
        LintiChoiceSheet(
            title = "批量修改题型（已选 ${selectedIndices.size} 题）",
            values = QuestionType.entries,
            selected = currentSelectedType,
            label = { it.label },
            onSelect = { newType ->
                performBatchChangeType(selectedIndices, newType)
                showBatchTypeSheet = false
            },
            onDismiss = { showBatchTypeSheet = false },
        )
    }

    if (showBatchDeleteConfirm) {
        LintiConfirmationSheet(
            title = "删除所选 ${selectedIndices.size} 道题目？",
            message = "将从本次待入库草稿中移除这些题目。",
            confirmLabel = "确认删除",
            danger = true,
            onConfirm = {
                val toDelete = selectedIndices
                showBatchDeleteConfirm = false
                performBatchDelete(toDelete)
            },
            onDismiss = { showBatchDeleteConfirm = false },
        )
    }

    viewingSourceIndex?.let { index ->
        OcrSourceViewer(
            state = state,
            index = index,
            onDismiss = { viewingSourceIndex = null },
        )
    }
}

@Composable
private fun DuplicateAlertBanner(
    result: DuplicateDetectionResult,
    onSkipDuplicates: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val detailParts = buildList {
        if (result.existingInBankCount > 0) add("题库已有 ${result.existingInBankCount} 道")
        if (result.inBatchCount > 0) add("批次重复 ${result.inBatchCount} 道")
    }
    LintiCard(
        shapeRadius = 14.dp,
        containerColor = palette.warningSoft,
        borderColor = palette.warning.copy(alpha = 0.35f),
        modifier = Modifier.testTag("review-duplicate-banner"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = null,
                tint = palette.warning,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "发现 ${result.duplicateCount} 道重复题",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (detailParts.isNotEmpty()) {
                    Text(
                        text = detailParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                    )
                }
            }
            TextButton(
                onClick = onSkipDuplicates,
                modifier = Modifier.testTag("review-skip-duplicates-btn"),
            ) {
                Text(
                    text = "跳过重复题",
                    color = palette.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun DuplicateDraftTagRow(match: DuplicateMatch) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusPill(
            text = "重复题",
            color = palette.error,
            background = palette.errorSoft,
        )
        Text(
            text = match.reason.label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
        )
    }
}

@Composable
private fun BatchSelectionStrip(
    selectedCount: Int,
    totalCount: Int,
    pendingCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onSelectPendingOnly: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "已选 $selectedCount/$totalCount",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textPrimary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onToggleSelectAll,
            modifier = Modifier.testTag("review-batch-select-all"),
        ) {
            Text(if (allSelected) "取消全选" else "全选")
        }
        if (pendingCount > 0) {
            TextButton(
                onClick = onSelectPendingOnly,
                modifier = Modifier.testTag("review-batch-select-pending"),
            ) {
                Text("仅选待核对")
            }
        }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.testTag("review-batch-cancel"),
        ) {
            Text("取消", color = palette.textSecondary)
        }
    }
}

@Composable
private fun BatchDraftSelectRow(
    index: Int,
    draft: DraftQuestion,
    duplicateMatch: DuplicateMatch?,
    selected: Boolean,
    onSelectToggle: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        shapeRadius = 12.dp,
        containerColor = if (selected) palette.primaryPale else palette.surface,
        borderColor = if (selected) palette.primary.copy(alpha = 0.45f) else palette.line.copy(alpha = 0.65f),
        onClick = onSelectToggle,
        modifier = Modifier.testTag("review-batch-item-$index"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onSelectToggle() },
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = draft.stem.ifBlank { "（空题干）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (draft.isXPairMatch) {
                        val (xFg, xBg) = xPairColors(palette)
                        StatusPill(
                            text = draft.displayType.shortLabel,
                            color = xFg,
                            background = xBg,
                        )
                    }
                    Text(
                        text = if (draft.isXPairMatch) {
                            "答案 ${draft.answer.ifBlank { "—" }}"
                        } else {
                            "${draft.type.label} · 答案 ${draft.answer.ifBlank { "—" }}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    if (draft.needsReview) {
                        StatusPill("待核对", color = palette.warning, background = palette.warningSoft)
                    } else {
                        StatusPill("已确认", color = palette.success, background = palette.successSoft)
                    }
                    if (duplicateMatch != null) {
                        StatusPill("重复题", color = palette.error, background = palette.errorSoft)
                    }
                }
            }
        }
    }
}

// 分文件冲突的逐题解决：明确选择采用答案文件的值还是保留题内答案
@Composable
private fun SplitConflictActions(
    problem: SplitDraftProblem.Conflict,
    onUseExternal: () -> Unit,
    onKeepInline: () -> Unit,
) {
    LintiCard(
        shapeRadius = 12.dp,
        containerColor = LocalLintiPalette.current.warningSoft,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "题内 ${problem.inlineAnswer} · 答案文件 ${problem.externalAnswer}",
                style = MaterialTheme.typography.labelSmall,
                color = LocalLintiPalette.current.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUseExternal) {
                Text("采用外部", color = LocalLintiPalette.current.primary)
            }
            TextButton(onClick = onKeepInline) {
                Text("保留题内", color = LocalLintiPalette.current.primary)
            }
        }
    }
}

@Composable
private fun ConfirmedDraftRow(
    draft: DraftQuestion,
    expanded: Boolean,
    duplicateMatch: DuplicateMatch?,
    batchMode: Boolean,
    selected: Boolean,
    onSelectToggle: () -> Unit,
    onToggle: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        shapeRadius = 12.dp,
        containerColor = if (batchMode && selected) palette.primaryPale else palette.surface,
        borderColor = if (batchMode && selected) palette.primary.copy(alpha = 0.45f) else palette.line.copy(alpha = 0.65f),
        onClick = if (batchMode) onSelectToggle else onToggle,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (batchMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onSelectToggle() },
                )
            } else {
                Text(
                    text = draft.sourceNumber.ifBlank { "—" },
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = draft.stem.ifBlank { "（空题干）" },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                QuestionImages(draft.images)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (draft.isXPairMatch) {
                        val (xFg, xBg) = xPairColors(palette)
                        StatusPill(
                            text = draft.displayType.shortLabel,
                            color = xFg,
                            background = xBg,
                        )
                    }
                    Text(
                        text = if (draft.isXPairMatch) {
                            "答案 ${formatReviewAnswer(draft.type, draft.answer)}"
                        } else {
                            "${draft.type.label} · 答案 ${formatReviewAnswer(draft.type, draft.answer)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                }
            }
            if (duplicateMatch != null) {
                StatusPill(
                    text = "重复题",
                    color = palette.error,
                    background = palette.errorSoft,
                )
                Spacer(Modifier.width(4.dp))
            }
            StatusPill("已确认", color = palette.success, background = palette.successSoft)
            if (!batchMode) {
                Spacer(Modifier.width(3.dp))
                Icon(
                    imageVector = if (expanded) {
                        Icons.Outlined.ExpandLess
                    } else {
                        Icons.Outlined.ExpandMore
                    },
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
    }
}

@Composable
private fun TargetBankSection(
    selectedBankId: Long?,
    newBankName: String,
    banks: List<Pair<Long, String>>,
    chapters: List<Chapter>,
    selectedChapterId: Long?,
    onSelectBank: (Long?) -> Unit,
    onNewBankNameChange: (String) -> Unit,
    onSelectChapter: (Long?) -> Unit,
) {
    val palette = LocalLintiPalette.current
    var showBankSheet by remember { mutableStateOf(false) }
    var showChapterSheet by remember { mutableStateOf(false) }
    val selectedBankName = selectedBankId?.let { id -> banks.firstOrNull { it.first == id }?.second } ?: "新建题库"
    val selectedChapterName = selectedChapterId?.let { id -> chapters.firstOrNull { it.id == id }?.name } ?: "未分类"

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title = "入库到")
        LintiCard(shapeRadius = 18.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("目标题库", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    OutlinedActionButton(
                        text = selectedBankName,
                        onClick = { showBankSheet = true },
                        modifier = Modifier.weight(1f).testTag("review-target-bank-trigger"),
                        icon = Icons.Outlined.ExpandMore,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                if (selectedBankId == null) {
                    OutlinedTextField(
                        value = newBankName,
                        onValueChange = onNewBankNameChange,
                        modifier = Modifier.fillMaxWidth().testTag("review-new-bank-name"),
                        label = { Text("新题库名称") },
                        placeholder = { Text("例如：内科学复习题集") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Text(
                        text = "将新建「${newBankName.trim().ifBlank { "新题库" }}」并存入本次题目，不会追加到已有题库。",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                } else {
                    Text(
                        text = "将追加到已有题库「$selectedBankName」的现有题目中。",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("目标章节", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
                        OutlinedActionButton(
                            text = selectedChapterName,
                            onClick = { showChapterSheet = true },
                            modifier = Modifier.weight(1f).testTag("review-target-chapter-trigger"),
                            icon = Icons.Outlined.ExpandMore,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    if (showBankSheet) {
        LintiChoiceSheet(
            title = "选择目标题库",
            values = listOf<Long?>(null) + banks.map { it.first },
            selected = selectedBankId,
            label = { id ->
                if (id == null) "新建题库" else banks.firstOrNull { it.first == id }?.second ?: "题库"
            },
            onSelect = onSelectBank,
            onDismiss = { showBankSheet = false },
        )
    }
    if (showChapterSheet) {
        LintiChoiceSheet(
            title = "选择目标章节",
            values = listOf<Long?>(null) + chapters.map { it.id },
            selected = selectedChapterId,
            label = { id ->
                if (id == null) "未分类" else chapters.firstOrNull { it.id == id }?.name ?: "章节"
            },
            onSelect = onSelectChapter,
            onDismiss = { showChapterSheet = false },
        )
    }
}

internal fun ImportUiState.hasOcrOriginal(index: Int): Boolean = when (ocrSource) {
    OcrImportSource.IMAGE -> ocrPreviewImages(index).isNotEmpty()
    OcrImportSource.PDF -> pdfPreviewPath != null
    null -> false
}

internal fun ImportUiState.ocrPreviewImages(index: Int): List<String> {
    if (sourcePages[index] != null) {
        return listOfNotNull(originalImagePreviewPathFor(index))
    }
    return originalPreviewPaths.ifEmpty { listOfNotNull(originalPreviewPath) }
}

@Composable
private fun OcrSourceRow(
    source: OcrImportSource,
    page: Int?,
    snippet: String?,
    hasOriginal: Boolean,
    onView: () -> Unit,
) {
    LintiCard(shapeRadius = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ocrSourceLabel(source, page),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalLintiPalette.current.textSecondary,
                )
                if (!snippet.isNullOrBlank()) {
                    Text(
                        text = snippet.trim().replace("\n", " ").take(80),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalLintiPalette.current.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val action = when {
                hasOriginal && source == OcrImportSource.IMAGE -> "查看原图"
                hasOriginal -> "查看原页"
                !snippet.isNullOrBlank() -> "查看识别文字"
                else -> null
            }
            if (action != null) {
                TextButton(onClick = onView) { Text(action) }
            }
        }
    }
}

internal fun ocrSourceLabel(source: OcrImportSource, page: Int?): String = when (source) {
    OcrImportSource.IMAGE -> when {
        page == null -> "来源：未定位原图"
        page > 1 -> "来源：第 $page 张图"
        else -> "来源：原图"
    }
    OcrImportSource.PDF -> page?.let { "来源：第 $it 页" } ?: "来源：未定位原页"
}

// 原文对照查看：图片显示上传副本，PDF 用系统 PdfRenderer 渲染指定页（临时文件，不入库）
// Kotlin 2.0 lint 误报：value 已在 producer 内赋值
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun OcrSourceViewer(
    state: ImportUiState,
    index: Int,
    onDismiss: () -> Unit,
) {
    val draft = state.drafts.getOrNull(index) ?: return
    val page = state.sourcePages[index]
    val ocrSource = state.ocrSource
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (!state.hasOcrOriginal(index)) "识别文字 · 第 ${index + 1} 条" else when (ocrSource) {
                    null -> "原文对照"
                    OcrImportSource.IMAGE -> if (state.originalPreviewPaths.size > 1 && page != null) {
                        "原图对照 · 第 ${index + 1} 条（第 $page 张）"
                    } else {
                        "原图对照 · 第 ${index + 1} 条"
                    }
                    OcrImportSource.PDF -> page?.let { "原页对照 · 第 ${index + 1} 条（第 $it 页）" }
                        ?: "原页对照 · 第 ${index + 1} 条（未定位原页）"
                },
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (ocrSource) {
                    OcrImportSource.IMAGE -> {
                        val previewPaths = remember(
                            state.originalPreviewPaths,
                            state.originalPreviewPath,
                            page,
                            index,
                        ) { state.ocrPreviewImages(index) }
                        if (previewPaths.isNotEmpty()) {
                            var viewerImage by remember(index, page, previewPaths.size) { mutableStateOf(0) }
                            val selectedImage = viewerImage.coerceIn(0, previewPaths.lastIndex)
                            val path = previewPaths[selectedImage]
                            val decodeContext = LocalImageDecodeContext.current
                            val cached = remember(path) { ImageBitmaps.peek(path, ImageBitmaps.DIALOG_MAX_EDGE) }
                            var loading by remember(path) { mutableStateOf(cached == null) }
                            val bitmap by produceState<android.graphics.Bitmap?>(cached, path) {
                                if (value == null) {
                                    value = withContext(decodeContext) { ImageBitmaps.decode(path, ImageBitmaps.DIALOG_MAX_EDGE) }
                                }
                                loading = false
                            }
                            val loaded = bitmap
                            when {
                                loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(24.dp))
                                }
                                loaded != null -> Image(
                                    bitmap = loaded.asImageBitmap(),
                                    contentDescription = "对照原图",
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                else -> Text("原图临时文件已清理，无法显示")
                            }
                            if (previewPaths.size > 1) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        onClick = { viewerImage = (selectedImage - 1).coerceAtLeast(0) },
                                        enabled = selectedImage > 0,
                                    ) { Text("上一张") }
                                    Text(
                                        text = "未定位原图 · 第 ${selectedImage + 1} / 共 ${previewPaths.size} 张",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = LocalLintiPalette.current.textSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { viewerImage = (selectedImage + 1).coerceAtMost(previewPaths.lastIndex) },
                                        enabled = selectedImage < previewPaths.lastIndex,
                                    ) { Text("下一张") }
                                }
                            }
                        }
                    }
                    OcrImportSource.PDF -> state.pdfPreviewPath?.let { path ->
                        var pageCountResolved by remember(path, page) { mutableStateOf(page != null) }
                        val pageCount by produceState<Int?>(null, path, page) {
                            if (page == null) {
                                value = try {
                                    withContext(Dispatchers.IO) {
                                        PdfPageSubsetExtractor.pageCount(java.io.File(path))
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    null
                                }
                                pageCountResolved = true
                            }
                        }
                        var viewerPage by remember(path, index, page) { mutableStateOf(page ?: 1) }
                        val pageIdx = (viewerPage - 1).coerceAtLeast(0)
                        val decodeContext = LocalImageDecodeContext.current
                        val cached = remember(path, pageIdx) { PdfPageRenderer.peek(path, pageIdx) }
                        var loading by remember(path, pageIdx) { mutableStateOf(cached == null) }
                        val bitmap by produceState<android.graphics.Bitmap?>(cached, path, pageIdx) {
                            if (value == null) {
                                value = withContext(decodeContext) {
                                    PdfPageRenderer.renderPage(path, pageIdx)
                                }
                            }
                            loading = false
                        }
                        val loaded = bitmap
                        when {
                            loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp))
                            }
                            loaded != null -> Image(
                                bitmap = loaded.asImageBitmap(),
                                contentDescription = "对照原页",
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            else -> Text("原页渲染失败，文件可能已清理或损坏")
                        }
                        if (page == null) {
                            val totalPages = pageCount
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    onClick = { if (viewerPage > 1) viewerPage -= 1 },
                                    enabled = viewerPage > 1,
                                ) { Text("上一页") }
                                Text(
                                    text = "未定位原页 · 第 $viewerPage 页" + (pageCount?.let { " / 共 $it 页" } ?: ""),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LocalLintiPalette.current.textSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = {
                                        if (pageCountResolved && totalPages != null && viewerPage < totalPages) {
                                            viewerPage += 1
                                        }
                                    },
                                    enabled = pageCountResolved && totalPages != null && viewerPage < totalPages,
                                ) { Text("下一页") }
                            }
                        }
                    }
                    else -> Unit
                }
                if (!draft.rawSnippet.isNullOrBlank()) {
                    Surface(
                        color = LocalLintiPalette.current.background,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = draft.rawSnippet.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalLintiPalette.current.textPrimary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

internal fun formatReviewAnswer(type: QuestionType, answer: String): String {
    val trimmed = answer.trim()
    if (trimmed.isBlank()) return "—"
    if (type == QuestionType.JUDGE) {
        return when (trimmed.lowercase()) {
            "true", "t", "yes", "y", "1", "对", "正确", "√" -> "正确"
            "false", "f", "no", "n", "0", "错", "错误", "×" -> "错误"
            else -> trimmed
        }
    }
    return trimmed
}

private const val DEDUP_DEBOUNCE_MS = 250L
