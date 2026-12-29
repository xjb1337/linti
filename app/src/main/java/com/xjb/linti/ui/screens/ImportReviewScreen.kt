package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import android.util.Log
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.images.ImageBitmaps
import com.xjb.linti.data.import.AiParseFailure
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
import com.xjb.linti.ui.analyzeImportBlocking
import com.xjb.linti.ui.importBlockingFocusTarget
import com.xjb.linti.ui.ImportUiState
import com.xjb.linti.ui.ImportBatchNotice
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.adaptDraftToType
import com.xjb.linti.ui.components.DangerActionButton
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.DraftEditorFocusTarget
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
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
import com.xjb.linti.ui.theme.isExpanded
import com.xjb.linti.ui.theme.rememberLintiWindowSize
import com.xjb.linti.data.import.PdfPageRenderer
import com.xjb.linti.data.import.PdfPageSubsetExtractor
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    val uiScope = rememberCoroutineScope()
    val windowSize = rememberLintiWindowSize()
    val isExpanded = windowSize.isExpanded

    val longSetSaver = remember { listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() }) }
    val localIdTracker = remember(state.jobId, state.fileName) { DraftLocalIdTracker() }
    var draftLocalIds by remember(state.jobId, state.fileName) {
        mutableStateOf(localIdTracker.syncToSize(state.drafts.size))
    }
    var expandedConfirmedLocalIds by rememberSaveable(
        state.jobId,
        state.fileName,
        stateSaver = longSetSaver,
    ) { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmedExpanded by rememberSaveable(state.jobId, state.fileName) { mutableStateOf(false) }
    var confirmedExpansionInitialized by rememberSaveable(state.jobId, state.fileName) {
        mutableStateOf(false)
    }
    var selectedDraftIndex by rememberSaveable(state.jobId, state.fileName) { mutableIntStateOf(0) }
    var leftPaneFraction by rememberSaveable(state.jobId, state.fileName) { mutableFloatStateOf(0.42f) }
    var reviewPaneTab by rememberSaveable(state.jobId, state.fileName) { mutableStateOf(true) }
    var viewingSourceIndex by rememberSaveable(state.jobId, state.fileName) { mutableStateOf<Int?>(null) }
    var reviewFilter by rememberSaveable(state.jobId, state.fileName) {
        mutableStateOf(ReviewFilter.ALL)
    }
    var focusedDraftLocalId by rememberSaveable(state.jobId, state.fileName) {
        mutableStateOf<Long?>(null)
    }
    var focusedBlockingReason by rememberSaveable(state.jobId, state.fileName) {
        mutableStateOf<String?>(null)
    }
    var draftFocusTarget by remember { mutableStateOf(DraftEditorFocusTarget.NONE) }
    var draftFocusRequestId by remember { mutableIntStateOf(0) }
    var targetFocusRequestId by remember { mutableIntStateOf(0) }
    var skippedDuplicateCount by rememberSaveable(state.jobId, state.fileName) {
        mutableStateOf(0)
    }
    val listState = rememberLazyListState()

    // 批量管理状态
    var batchMode by rememberSaveable(state.jobId, state.fileName) { mutableStateOf(false) }
    var selectedDraftLocalIds by rememberSaveable(
        state.jobId,
        state.fileName,
        stateSaver = longSetSaver,
    ) {
        mutableStateOf<Set<Long>>(emptySet())
    }
    val selectedIndices = remember(selectedDraftLocalIds, draftLocalIds, state.drafts.size) {
        val validIds = draftLocalIds.take(state.drafts.size)
        selectedDraftLocalIds.mapNotNull { id -> validIds.indexOf(id).takeIf { it >= 0 } }.toSet()
    }
    BackHandler(enabled = batchMode) {
        batchMode = false
        selectedDraftLocalIds = emptySet()
    }
    var showBatchTypeSheet by rememberSaveable { mutableStateOf(false) }
    var showBatchDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showSkipDuplicatesConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.jobId, state.fileName, state.drafts.size) {
        draftLocalIds = localIdTracker.syncToSize(state.drafts.size)
        val validLocalIds = draftLocalIds.take(state.drafts.size).toSet()
        selectedDraftLocalIds = selectedDraftLocalIds.intersect(validLocalIds)
        expandedConfirmedLocalIds = expandedConfirmedLocalIds.intersect(validLocalIds)
        if (focusedDraftLocalId != null && focusedDraftLocalId !in validLocalIds) {
            focusedDraftLocalId = null
            focusedBlockingReason = null
        }
        if (state.drafts.isEmpty()) {
            batchMode = false
            reviewFilter = ReviewFilter.ALL
            focusedDraftLocalId = null
            focusedBlockingReason = null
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
    var lastDedupContext by remember { mutableStateOf<Triple<Long?, Long?, List<String>>?>(null) }
    LaunchedEffect(state.drafts, existingStems, state.jobId, targetBankId) {
        val contextKey = Triple(state.jobId, targetBankId, existingStems)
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
    fun performBatchDelete(indices: Set<Int>): Int {
        val valid = indices.filterTo(HashSet()) { it in state.drafts.indices }
        if (valid.isEmpty()) return 0
        val beforeSize = state.drafts.size
        val removedIds = valid.mapNotNull { draftLocalIds.getOrNull(it) }.toSet()
        onBatchDeleteDrafts(valid)
        val afterSize = viewModel.importState.value.drafts.size
        val removedCount = (beforeSize - afterSize).coerceAtLeast(0)
        if (afterSize < beforeSize) {
            draftLocalIds = localIdTracker.removeIndices(valid)
            selectedDraftLocalIds = selectedDraftLocalIds - removedIds
            expandedConfirmedLocalIds = expandedConfirmedLocalIds - removedIds
            if (focusedDraftLocalId in removedIds) {
                focusedDraftLocalId = null
                focusedBlockingReason = null
            }
        }
        if (removedCount > 0) {
            viewModel.showMessage("已移除 $removedCount 道题目")
        }
        return removedCount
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EmptyState(
                    title = "暂无可校对题目",
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 28.dp),
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedActionButton(text = "返回", onClick = onBack, compact = true)
                            OutlinedActionButton(
                                text = "手动录入",
                                compact = true,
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
        return
    }

    val blockingAnalysis = remember(
        state.drafts,
        state.splitProblems,
        state.isSplitFile,
        state.requiresValidAnswers,
    ) {
        analyzeImportBlocking(
            drafts = state.drafts,
            splitProblems = state.splitProblems,
            isSplitFile = state.isSplitFile,
            requiresValidAnswers = state.requiresValidAnswers,
        )
    }
    val blockingIssuesByIndex = remember(blockingAnalysis) {
        blockingAnalysis.issues.associateBy { it.index }
    }
    val confirmed = state.drafts.indices.mapNotNull { index ->
        val draft = state.drafts[index]
        if (!draft.needsReview) index to draft else null
    }
    val pending = state.drafts.indices.mapNotNull { index ->
        val draft = state.drafts[index]
        if (draft.needsReview) index to draft else null
    }
    val filteredDraftIndices = when (reviewFilter) {
        ReviewFilter.ALL -> emptyList()
        ReviewFilter.BLOCKING -> blockingAnalysis.issues.map { it.index }
        ReviewFilter.PENDING -> pending.map { it.first }
        ReviewFilter.DUPLICATE -> duplicateResult.matches.keys.sorted()
    }
    val focusedDraftIndex = focusedDraftLocalId
        ?.let(draftLocalIds::indexOf)
        ?.takeIf { it in state.drafts.indices }
    val failedPages = state.aiFailures.mapNotNull { it.pageNumber }.distinct()
    val failedLabel = if (state.aiFailures.isNotEmpty() && state.aiFailures.all { it.pageNumber != null }) {
        "失败页"
    } else {
        "失败"
    }
    val failedMetric = if (failedLabel == "失败页") failedPages.size else state.failedCount
    val hasNoticeSummary = duplicateResult.hasDuplicates ||
        state.warnings.isNotEmpty() ||
        state.error != null ||
        state.aiFailures.isNotEmpty()
    val headerItemsBeforeFocus = 3 + (if (hasNoticeSummary) 1 else 0)

    LaunchedEffect(focusedDraftLocalId, draftFocusRequestId, headerItemsBeforeFocus) {
        if (focusedDraftLocalId != null && focusedDraftIndex != null) {
            listState.animateScrollToItem(headerItemsBeforeFocus)
        }
    }

    LaunchedEffect(state.jobId, state.fileName, blockingAnalysis.count, pending.size) {
        if (!confirmedExpansionInitialized) {
            confirmedExpanded = blockingAnalysis.count == 0 && pending.isEmpty()
            confirmedExpansionInitialized = true
        }
    }

    LaunchedEffect(state.drafts.size) {
        selectedDraftIndex = if (state.drafts.isEmpty()) {
            0
        } else {
            selectedDraftIndex.coerceIn(0, state.drafts.lastIndex)
        }
    }

    LaunchedEffect(focusedDraftIndex) {
        if (focusedDraftIndex != null) {
            selectedDraftIndex = focusedDraftIndex
            reviewPaneTab = true
        }
    }

    fun orderedReviewDraftIndices(): List<Int> {
        val order = buildList {
            addAll(blockingAnalysis.issues.map { it.index })
            addAll(pending.map { it.first })
            addAll(confirmed.map { it.first })
            addAll(state.drafts.indices)
        }
        return order.distinct().filter { it in state.drafts.indices }
    }

    fun selectRelativeDraft(step: Int) {
        val order = orderedReviewDraftIndices()
        if (order.isEmpty()) return
        val currentPos = order.indexOf(selectedDraftIndex).let { if (it < 0) 0 else it }
        selectedDraftIndex = order[(currentPos + step + order.size) % order.size]
        reviewPaneTab = true
    }

    fun saveSelectedDraftAndAdvance(advance: Boolean = true) {
        val index = selectedDraftIndex.takeIf { it in state.drafts.indices } ?: return
        val saved = viewModel.saveImportDraft(index)
        if (!saved) {
            val latest = viewModel.importState.value
            val reason = latest.blockingAnalysis.issues.firstOrNull { it.index == index }?.reason
                ?: "本题仍有问题，请继续检查"
            draftFocusTarget = importBlockingFocusTarget(reason)
            draftFocusRequestId++
            viewModel.showMessage("仍需处理：$reason")
            return
        }
        viewModel.showMessage("已确认本题")
        if (advance) {
            val nextBlocking = viewModel.importState.value.blockingAnalysis.issues
                .firstOrNull { it.index != index }
            if (nextBlocking != null) {
                selectedDraftIndex = nextBlocking.index
                draftFocusTarget = importBlockingFocusTarget(nextBlocking.reason)
                draftFocusRequestId++
            } else {
                selectRelativeDraft(1)
            }
        }
    }

    fun focusBlockingDraft(index: Int, reason: String) {
        val localId = draftLocalIds.getOrNull(index) ?: return
        reviewFilter = ReviewFilter.BLOCKING
        focusedDraftLocalId = localId
        focusedBlockingReason = reason
        draftFocusTarget = importBlockingFocusTarget(reason)
        draftFocusRequestId++
    }

    fun selectReviewFilter(filter: ReviewFilter) {
        batchMode = false
        selectedDraftLocalIds = emptySet()
        reviewFilter = filter
        focusedDraftLocalId = null
        focusedBlockingReason = null
    }

    fun saveFocusedDraftAndNext() {
        val localId = focusedDraftLocalId ?: return
        val index = draftLocalIds.indexOf(localId).takeIf { it in state.drafts.indices } ?: return
        val saved = viewModel.saveImportDraft(index)
        val latest = viewModel.importState.value
        if (!saved) {
            val reason = latest.blockingAnalysis.issues
                .firstOrNull { it.index == index }
                ?.reason
                ?: "本题仍有问题，请继续检查"
            focusedBlockingReason = reason
            draftFocusTarget = importBlockingFocusTarget(reason)
            draftFocusRequestId++
            viewModel.showMessage("仍需处理：$reason")
            return
        }
        val next = latest.blockingAnalysis.issues.firstOrNull()
        if (next != null) {
            focusedDraftLocalId = draftLocalIds.getOrNull(next.index)
            focusedBlockingReason = next.reason
            reviewFilter = ReviewFilter.BLOCKING
            draftFocusTarget = importBlockingFocusTarget(next.reason)
            draftFocusRequestId++
            viewModel.showMessage("已保存，继续处理下一题")
        } else {
            focusedDraftLocalId = null
            focusedBlockingReason = null
            reviewFilter = ReviewFilter.ALL
            viewModel.showMessage("已处理全部阻断题")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (keyEvent.isCtrlPressed || keyEvent.isMetaPressed || keyEvent.isAltPressed) {
                    return@onPreviewKeyEvent false
                }
                when (keyEvent.key) {
                    Key.N -> {
                        if (isExpanded) {
                            saveSelectedDraftAndAdvance(advance = true)
                            true
                        } else {
                            false
                        }
                    }
                    Key.P -> {
                        if (isExpanded) {
                            selectRelativeDraft(-1)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            },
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
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                batchMode = !batchMode
                                if (batchMode) {
                                    reviewFilter = ReviewFilter.ALL
                                    focusedDraftLocalId = null
                                    focusedBlockingReason = null
                                } else {
                                    selectedDraftLocalIds = emptySet()
                                }
                            }
                            .testTag("review-batch-toggle"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (batchMode) palette.primary else palette.surface)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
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
                    selectedDraftLocalIds = if (selectedIndices.size == state.drafts.size) {
                        emptySet()
                    } else {
                        draftLocalIds.take(state.drafts.size).toSet()
                    }
                },
                onSelectPendingOnly = {
                    selectedDraftLocalIds = pending.mapNotNull { (index, _) ->
                        draftLocalIds.getOrNull(index)
                    }.toSet()
                },
                onCancel = {
                    batchMode = false
                    selectedDraftLocalIds = emptySet()
                },
            )
        }

        if (isExpanded) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                val widthPx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)
                val fraction = leftPaneFraction.coerceIn(0.28f, 0.62f)
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .weight(fraction)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (hasNoticeSummary) {
                            ReviewNoticeSummary(
                                duplicateResult = duplicateResult,
                                warnings = state.warnings,
                                error = state.error,
                                aiFailures = state.aiFailures,
                                failedCount = state.failedCount,
                                failedLabel = failedLabel,
                                onSkipDuplicates = { showSkipDuplicatesConfirm = true },
                            )
                        }
                        ReviewSourcePane(
                            state = state,
                            draftIndex = selectedDraftIndex,
                            onOpenFull = { viewingSourceIndex = selectedDraftIndex },
                        )
                        TargetBankSection(
                            selectedBankId = state.targetBankId,
                            newBankName = state.newBankName,
                            banks = banks.map { it.id to it.name },
                            chapters = targetChapters,
                            selectedChapterId = state.targetChapterId,
                            onSelectBank = viewModel::updateImportTargetBank,
                            onNewBankNameChange = viewModel::updateImportNewBankName,
                            onSelectChapter = viewModel::updateImportTargetChapter,
                            focusNewBankNameRequest = targetFocusRequestId,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .fillMaxHeight()
                            .pointerInput(widthPx) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    leftPaneFraction = (leftPaneFraction + dragAmount.x / widthPx)
                                        .coerceIn(0.28f, 0.62f)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight(0.72f)
                                .clip(CircleShape)
                                .background(palette.line),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f - fraction)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ReviewEditorModeSwitch(
                                formSelected = reviewPaneTab,
                                onSelectForm = { reviewPaneTab = true },
                                onSelectList = { reviewPaneTab = false },
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "需修正 ${blockingAnalysis.count} · 待确认 ${pending.size} · 已确认 ${confirmed.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                            )
                        }
                        if (reviewPaneTab) {
                            val draft = state.drafts.getOrNull(selectedDraftIndex)
                            if (draft == null) {
                                EmptyState(title = "当前没有可校对题目")
                            } else {
                                val localId = draftLocalIds.getOrNull(selectedDraftIndex) ?: selectedDraftIndex.toLong()
                                val focusHere = focusedDraftIndex == selectedDraftIndex
                                val blockingReason = if (focusHere) {
                                    focusedBlockingReason
                                } else {
                                    blockingIssuesByIndex[selectedDraftIndex]?.reason
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ReviewDraftSwitcher(
                                        currentIndex = selectedDraftIndex,
                                        totalCount = state.drafts.size,
                                        sourceNumber = draft.sourceNumber,
                                        onPrevious = { selectRelativeDraft(-1) },
                                        onNext = { selectRelativeDraft(1) },
                                        onSave = { saveSelectedDraftAndAdvance(advance = true) },
                                        saveLabel = if (blockingAnalysis.issues.none { it.index != selectedDraftIndex }) {
                                            "确认并完成"
                                        } else {
                                            "确认并下一题"
                                        },
                                    )
                                    val dupMatch = duplicateResult.matches[selectedDraftIndex]
                                    ReviewDraftFormCard(
                                        draft = draft,
                                        index = selectedDraftIndex,
                                        state = state,
                                        duplicateMatch = dupMatch,
                                        blockingReason = blockingReason,
                                        editorKey = localId,
                                        focusTarget = if (focusHere) draftFocusTarget else DraftEditorFocusTarget.NONE,
                                        focusRequestId = if (focusHere) draftFocusRequestId else 0,
                                        onUpdate = { viewModel.updateImportDraft(selectedDraftIndex, it) },
                                        onViewSource = { viewingSourceIndex = selectedDraftIndex },
                                        onResolveConflict = { useExternal ->
                                            viewModel.resolveSplitConflict(selectedDraftIndex, useExternal)
                                        },
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedActionButton(
                                            text = "跳过此题",
                                            compact = true,
                                            onClick = { performBatchDelete(setOf(selectedDraftIndex)) },
                                        )
                                        if (dupMatch != null) {
                                            OutlinedActionButton(
                                                text = "确认重复并跳过",
                                                compact = true,
                                                onClick = {
                                                    val removed = performBatchDelete(setOf(selectedDraftIndex))
                                                    skippedDuplicateCount += removed
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                item(key = "expanded-filter-chips") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        LintiFilterChip(
                                            reviewFilter == ReviewFilter.BLOCKING,
                                            { selectReviewFilter(ReviewFilter.BLOCKING) },
                                            "需修正 ${blockingAnalysis.count}",
                                        )
                                        LintiFilterChip(
                                            reviewFilter == ReviewFilter.PENDING,
                                            { selectReviewFilter(ReviewFilter.PENDING) },
                                            "待确认 ${pending.size}",
                                        )
                                        LintiFilterChip(
                                            reviewFilter == ReviewFilter.DUPLICATE,
                                            { selectReviewFilter(ReviewFilter.DUPLICATE) },
                                            "重复 ${duplicateResult.duplicateCount}",
                                        )
                                        LintiFilterChip(
                                            reviewFilter == ReviewFilter.ALL,
                                            { selectReviewFilter(ReviewFilter.ALL) },
                                            "全部 ${state.drafts.size}",
                                        )
                                    }
                                }
                                val listIndices = if (reviewFilter == ReviewFilter.ALL) {
                                    orderedReviewDraftIndices()
                                } else {
                                    filteredDraftIndices
                                }
                                items(
                                    listIndices,
                                    key = { "expanded-draft-${draftLocalIds.getOrNull(it) ?: it}" },
                                ) { index ->
                                    val itemDraft = state.drafts.getOrNull(index) ?: return@items
                                    val isFocused = index == selectedDraftIndex
                                    LintiCard(
                                        shapeRadius = 12.dp,
                                        containerColor = if (isFocused) palette.primaryPale else palette.surface,
                                        borderColor = if (isFocused) {
                                            palette.primary.copy(alpha = 0.5f)
                                        } else {
                                            palette.line.copy(alpha = 0.65f)
                                        },
                                        onClick = {
                                            selectedDraftIndex = index
                                            reviewPaneTab = true
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = itemDraft.stem.ifBlank { "（空题干）" },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = palette.textPrimary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = buildList {
                                                        add("#${itemDraft.sourceNumber.ifBlank { (index + 1).toString() }}")
                                                        add(itemDraft.type.label)
                                                        blockingIssuesByIndex[index]?.let { add("需修正") }
                                                        if (itemDraft.needsReview) add("待确认") else add("已确认")
                                                        if (duplicateResult.matches[index] != null) add("重复")
                                                    }.joinToString(" · "),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.textSecondary,
                                                    maxLines = 1,
                                                )
                                            }
                                            StatusPill(
                                                text = if (itemDraft.needsReview) "待确认" else "已确认",
                                                color = if (itemDraft.needsReview) palette.warning else palette.success,
                                                background = if (itemDraft.needsReview) palette.warningSoft else palette.successSoft,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            item(key = "review-target-bank") {
                ReviewTargetBar(
                    selectedBankId = state.targetBankId,
                    newBankName = state.newBankName,
                    banks = banks.map { it.id to it.name },
                    chapters = targetChapters,
                    selectedChapterId = state.targetChapterId,
                    onSelectBank = viewModel::updateImportTargetBank,
                    onNewBankNameChange = viewModel::updateImportNewBankName,
                    onSelectChapter = viewModel::updateImportTargetChapter,
                    focusNewBankNameRequest = targetFocusRequestId,
                )
            }
            item(key = "review-metrics") {
                MetricStrip(
                    items = listOf(
                        MetricItem(state.drafts.size.toString(), "识别"),
                        MetricItem(
                            blockingAnalysis.count.toString(),
                            "需修正",
                            if (blockingAnalysis.count > 0) palette.error else palette.textPrimary,
                        ),
                        MetricItem(
                            duplicateResult.duplicateCount.toString(),
                            "重复",
                            if (duplicateResult.duplicateCount > 0) palette.warning else palette.textPrimary,
                        ),
                        MetricItem(
                            failedMetric.toString(),
                            failedLabel,
                            if (failedMetric > 0) palette.error else palette.textPrimary,
                        ),
                    ),
                )
            }
            item(key = "review-filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    LintiFilterChip(
                        selected = reviewFilter == ReviewFilter.BLOCKING,
                        onClick = { selectReviewFilter(ReviewFilter.BLOCKING) },
                        label = "需修正 ${blockingAnalysis.count}",
                    )
                    LintiFilterChip(
                        selected = reviewFilter == ReviewFilter.PENDING,
                        onClick = { selectReviewFilter(ReviewFilter.PENDING) },
                        label = "待确认 ${pending.size}",
                    )
                    LintiFilterChip(
                        selected = reviewFilter == ReviewFilter.DUPLICATE,
                        onClick = { selectReviewFilter(ReviewFilter.DUPLICATE) },
                        label = "重复 ${duplicateResult.duplicateCount}",
                    )
                    LintiFilterChip(
                        selected = reviewFilter == ReviewFilter.ALL,
                        onClick = { selectReviewFilter(ReviewFilter.ALL) },
                        label = "全部 ${state.drafts.size}",
                    )
                }
            }
            if (hasNoticeSummary) {
                item(key = "review-notice-summary") {
                    ReviewNoticeSummary(
                        duplicateResult = duplicateResult,
                        warnings = state.warnings,
                        error = state.error,
                        aiFailures = state.aiFailures,
                        failedCount = state.failedCount,
                        failedLabel = failedLabel,
                        onSkipDuplicates = { showSkipDuplicatesConfirm = true },
                    )
                }
            }

            val firstPendingIndex = blockingAnalysis.issues.firstOrNull()?.index
                ?: pending.firstOrNull()?.first
            if (reviewFilter == ReviewFilter.ALL &&
                firstPendingIndex != null &&
                firstPendingIndex != focusedDraftIndex
            ) {
                val firstDraft = state.drafts[firstPendingIndex]
                val firstLocalId = draftLocalIds.getOrNull(firstPendingIndex) ?: firstPendingIndex.toLong()
                val firstIssue = blockingIssuesByIndex[firstPendingIndex]
                item(
                    key = "review-first-pending-$firstLocalId",
                    contentType = "review_first_pending",
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(palette.primaryPale.copy(alpha = 0.72f))
                            .border(
                                1.dp,
                                palette.primary.copy(alpha = 0.38f),
                                RoundedCornerShape(16.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "首道待处理 · 第 ${firstDraft.sourceNumber.ifBlank { (firstPendingIndex + 1).toString() }} 题",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                )
                                firstIssue?.let { issue ->
                                    Text(
                                        text = issue.reason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.error,
                                    )
                                }
                            }
                            if (firstIssue != null) {
                                OutlinedActionButton(
                                    text = "定位修正",
                                    compact = true,
                                    onClick = { focusBlockingDraft(firstPendingIndex, firstIssue.reason) },
                                )
                            }
                        }
                        duplicateResult.matches[firstPendingIndex]?.let { DuplicateDraftTagRow(it) }
                        QuestionDraftEditor(
                            draft = firstDraft,
                            index = firstPendingIndex,
                            onChange = { viewModel.updateImportDraft(firstPendingIndex, it) },
                            showConfirmActions = false,
                            editorKey = firstLocalId,
                        )
                        state.ocrSource?.let { source ->
                            OcrSourceRow(
                                source = source,
                                page = state.sourcePages[firstPendingIndex],
                                snippet = firstDraft.rawSnippet,
                                hasOriginal = state.hasOcrOriginal(firstPendingIndex),
                                flat = true,
                                onView = { viewingSourceIndex = firstPendingIndex },
                            )
                        }
                        val firstProblem = state.splitProblems[firstPendingIndex]
                        if (firstProblem is SplitDraftProblem.Conflict) {
                            SplitConflictActions(
                                problem = firstProblem,
                                onUseExternal = {
                                    viewModel.resolveSplitConflict(firstPendingIndex, useExternalAnswer = true)
                                },
                                onKeepInline = {
                                    viewModel.resolveSplitConflict(firstPendingIndex, useExternalAnswer = false)
                                },
                            )
                        }
                        if (firstDraft.needsReview) {
                            PrimaryActionButton(
                                text = "确认此题",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val saved = viewModel.saveImportDraft(firstPendingIndex)
                                    if (saved) {
                                        viewModel.showMessage("已确认此题")
                                    } else {
                                        val reason = viewModel.importState.value.blockingAnalysis.issues
                                            .firstOrNull { it.index == firstPendingIndex }
                                            ?.reason
                                            ?: "本题仍有问题，请继续检查"
                                        focusBlockingDraft(firstPendingIndex, reason)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            focusedDraftIndex?.let { index ->
                val draft = state.drafts.getOrNull(index) ?: return@let
                val localId = draftLocalIds.getOrNull(index) ?: index.toLong()
                item(
                    key = "review-focus-$localId",
                    contentType = "review_focus",
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.primaryPale)
                            .border(1.dp, palette.primary.copy(alpha = 0.42f), RoundedCornerShape(18.dp))
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "处理第 ${draft.sourceNumber.ifBlank { (index + 1).toString() }} 题",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                )
                                Text("尚有 " + blockingAnalysis.issues.size + " 题需修正 · 共 " + state.drafts.size + " 题",
                                    style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                                focusedBlockingReason?.takeIf { it.isNotBlank() }?.let { reason ->
                                    Text(
                                        text = reason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.error,
                                    )
                                }
                            }
                        }
                        val dupMatch = duplicateResult.matches[index]
                        if (dupMatch != null) {
                            DuplicateDraftTagRow(match = dupMatch)
                        }
                        QuestionDraftEditor(
                            draft = draft,
                            index = index,
                            onChange = { viewModel.updateImportDraft(index, it) },
                            focusTarget = draftFocusTarget,
                            focusRequestId = draftFocusRequestId,
                            showConfirmActions = false,
                            editorKey = localId,
                        )
                        state.ocrSource?.let { source ->
                            OcrSourceRow(
                                source = source,
                                page = state.sourcePages[index],
                                snippet = draft.rawSnippet,
                                hasOriginal = state.hasOcrOriginal(index),
                                flat = true,
                                onView = { viewingSourceIndex = index },
                            )
                        }
                        val problem = state.splitProblems[index]
                        if (problem is SplitDraftProblem.Conflict) {
                            SplitConflictActions(
                                problem = problem,
                                onUseExternal = {
                                    viewModel.resolveSplitConflict(index, useExternalAnswer = true)
                                },
                                onKeepInline = {
                                    viewModel.resolveSplitConflict(index, useExternalAnswer = false)
                                },
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedActionButton(
                                text = "稍后处理",
                                compact = true,
                                onClick = {
                                    focusedDraftLocalId = null
                                    focusedBlockingReason = null
                                    reviewFilter = ReviewFilter.BLOCKING
                                },
                            )
                            PrimaryActionButton(
                                text = if (blockingAnalysis.issues.none { it.index != index }) "保存并完成校对" else "保存并处理下一题",
                                onClick = ::saveFocusedDraftAndNext,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (reviewFilter != ReviewFilter.ALL) {
                item(key = "review-filter-header", contentType = "section_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionHeader(
                            title = when (reviewFilter) {
                                ReviewFilter.BLOCKING -> "需修正 ${blockingAnalysis.count} 题"
                                ReviewFilter.PENDING -> "待确认 ${pending.size} 题"
                                ReviewFilter.DUPLICATE -> "重复 ${duplicateResult.duplicateCount} 题"
                                ReviewFilter.ALL -> ""
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (reviewFilter == ReviewFilter.PENDING && pending.isNotEmpty() && !batchMode) {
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
                val filteredWithoutFocus = filteredDraftIndices.filterNot { it == focusedDraftIndex }
                if (filteredWithoutFocus.isEmpty()) {
                    item(key = "review-filter-empty") {
                        LintiCard(
                            modifier = Modifier
                                .fillMaxWidth(),
                            containerColor = palette.surfaceLow,
                        ) {
                            Text(
                                text = "当前筛选没有题目",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                            )
                        }
                    }
                } else {
                    items(
                        filteredWithoutFocus,
                        key = { "filtered-${draftLocalIds.getOrNull(it) ?: it}" },
                        contentType = { "filtered_draft" },
                    ) { index ->
                        val draft = state.drafts.getOrNull(index) ?: return@items
                        val dupMatch = duplicateResult.matches[index]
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
                        blockingIssuesByIndex[index]?.let { issue ->
                            OutlinedActionButton(
                                text = "处理此题",
                                onClick = { focusBlockingDraft(index, issue.reason) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            if (reviewFilter == ReviewFilter.ALL && confirmed.isNotEmpty()) {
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
                        confirmed.filterNot { it.first == firstPendingIndex },
                        key = { "confirmed-${draftLocalIds.getOrNull(it.first) ?: it.first}" },
                        contentType = { "confirmed_draft" },
                    ) { pair ->
                        val index = pair.first
                        val draft = state.drafts[index]
                        val localId = draftLocalIds.getOrNull(index) ?: index.toLong()
                        if (focusedDraftLocalId == localId) return@items
                        val expanded = !batchMode && localId in expandedConfirmedLocalIds
                        val dupMatch = duplicateResult.matches[index]
                        ConfirmedDraftRow(
                            draft = draft,
                            expanded = expanded,
                            duplicateMatch = dupMatch,
                            batchMode = batchMode,
                            selected = index in selectedIndices,
                            onSelectToggle = {
                                selectedDraftLocalIds = if (localId in selectedDraftLocalIds) {
                                    selectedDraftLocalIds - localId
                                } else {
                                    selectedDraftLocalIds + localId
                                }
                            },
                            onToggle = {
                                expandedConfirmedLocalIds = if (expanded) {
                                    expandedConfirmedLocalIds - localId
                                } else {
                                    expandedConfirmedLocalIds + localId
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

            if (reviewFilter == ReviewFilter.ALL && pending.isNotEmpty()) {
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
                    pending.filterNot { it.first == firstPendingIndex },
                    key = { "pending-${draftLocalIds.getOrNull(it.first) ?: it.first}" },
                    contentType = { "pending_draft" },
                ) { pair ->
                    val index = pair.first
                    val draft = state.drafts[index]
                    val localId = draftLocalIds.getOrNull(index) ?: index.toLong()
                    if (focusedDraftLocalId == localId) return@items
                    val dupMatch = duplicateResult.matches[index]
                    if (batchMode) {
                        BatchDraftSelectRow(
                            index = index,
                            draft = draft,
                            duplicateMatch = dupMatch,
                            selected = index in selectedIndices,
                            onSelectToggle = {
                                selectedDraftLocalIds = if (localId in selectedDraftLocalIds) {
                                    selectedDraftLocalIds - localId
                                } else {
                                    selectedDraftLocalIds + localId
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
                        blockingIssuesByIndex[index]?.let { issue ->
                            OutlinedActionButton(
                                text = "处理此题",
                                onClick = { focusBlockingDraft(index, issue.reason) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

        }
        }

        if (batchMode) {
            Surface(
                color = palette.surface,
                shadowElevation = 0.dp,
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
                        DangerActionButton(
                            text = if (selectedIndices.isEmpty()) "删除所选" else "删除 (${selectedIndices.size})",
                            icon = Icons.Outlined.DeleteOutline,
                            enabled = selectedIndices.isNotEmpty(),
                            onClick = { showBatchDeleteConfirm = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("review-batch-delete-btn"),
                        )
                    }
                }
            }
        } else {
            Surface(
                color = palette.surface,
                shadowElevation = 0.dp,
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
                            text = "返回修改",
                            onClick = onBack,
                        )
                        val targetReady = state.targetBankId != null || state.newBankName.isNotBlank()
                        val firstBlocking = blockingAnalysis.issues.firstOrNull()
                        PrimaryActionButton(
                            text = when {
                                state.isConfirming -> "正在入库…"
                                !targetReady -> "选择或填写目标题库"
                                firstBlocking != null -> "处理第 1 处问题"
                                state.targetBankId != null -> "追加 ${state.drafts.size} 题"
                                else -> "创建并入库 ${state.drafts.size} 题"
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !state.isConfirming &&
                                state.drafts.isNotEmpty(),
                            onClick = {
                                when {
                                    !targetReady -> {
                                        uiScope.launch { listState.animateScrollToItem(0) }
                                        targetFocusRequestId++
                                        viewModel.showMessage("请选择目标题库或填写新题库名称")
                                    }
                                    firstBlocking != null -> {
                                        focusBlockingDraft(firstBlocking.index, firstBlocking.reason)
                                    }
                                    else -> viewModel.launchTask {
                                        when (val result = viewModel.confirmImport()) {
                                            is ConfirmImportResult.Success -> {
                                                val confirmed = result.value
                                                if (confirmed.questionIds.isEmpty()) {
                                                    viewModel.showMessage("没有新增题目，请返回校对草稿")
                                                    return@launchTask
                                                }
                                                val wasNewBank = state.targetBankId == null
                                                val bankName = state.newBankName.trim()
                                                    .takeIf { it.isNotBlank() }
                                                    ?: banks.firstOrNull { it.id == confirmed.bankId }?.name
                                                    ?: "新题库"
                                                viewModel.publishImportBatchNotice(
                                                    ImportBatchNotice(
                                                        bankId = confirmed.bankId,
                                                        bankName = bankName,
                                                        questionIds = confirmed.questionIds,
                                                        skippedDuplicates = skippedDuplicateCount,
                                                        pendingCount = confirmed.pendingCount,
                                                        createdBank = wasNewBank,
                                                    ),
                                                )
                                                onImported(confirmed.bankId)
                                            }
                                            is ConfirmImportResult.Failure -> Unit
                                        }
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

    if (showSkipDuplicatesConfirm) {
        val duplicateIndices = duplicateResult.duplicateIndices
        LintiConfirmationSheet(
            title = "跳过 ${duplicateIndices.size} 道重复题？",
            message = "将从本次待入库草稿中移除检测到的重复题目。",
            confirmLabel = "确认跳过",
            danger = true,
            onConfirm = {
                showSkipDuplicatesConfirm = false
                val removed = performBatchDelete(duplicateIndices)
                skippedDuplicateCount += removed
            },
            onDismiss = { showSkipDuplicatesConfirm = false },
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
    val palette = LocalLintiPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.warningSoft)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "题内 ${problem.inlineAnswer} · 答案文件 ${problem.externalAnswer}",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onKeepInline,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("保留题内", color = palette.primary)
            }
            TextButton(
                onClick = onUseExternal,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("采用外部", color = palette.primary)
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
    focusNewBankNameRequest: Int = 0,
) {
    val palette = LocalLintiPalette.current
    val newBankNameFocusRequester = remember { FocusRequester() }
    var showBankSheet by remember { mutableStateOf(false) }
    var showChapterSheet by remember { mutableStateOf(false) }
    val selectedBankName = selectedBankId?.let { id -> banks.firstOrNull { it.first == id }?.second } ?: "新建题库"
    val selectedChapterName = selectedChapterId?.let { id -> chapters.firstOrNull { it.id == id }?.name } ?: "未分类"
    LaunchedEffect(focusNewBankNameRequest, selectedBankId) {
        if (focusNewBankNameRequest > 0 && selectedBankId == null) {
            newBankNameFocusRequester.requestFocus()
        }
    }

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
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(newBankNameFocusRequester)
                            .testTag("review-new-bank-name"),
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

@Composable
private fun OcrSourceRow(
    source: OcrImportSource,
    page: Int?,
    snippet: String?,
    hasOriginal: Boolean,
    onView: () -> Unit,
    flat: Boolean = false,
) {
    val palette = LocalLintiPalette.current
    val rowContent: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ocrSourceLabel(source, page),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                if (!snippet.isNullOrBlank()) {
                    Text(
                        text = snippet.trim().replace("\n", " ").take(80),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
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
                TextButton(
                    onClick = onView,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(action) }
            }
        }
    }
    if (flat) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surface.copy(alpha = 0.85f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            rowContent()
        }
    } else {
        LintiCard(shapeRadius = 12.dp) {
            rowContent()
        }
    }
}

// 原文对照查看：全屏可缩放/平移/翻页查看原图或 PDF 原页（临时文件，不入库）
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
    val allImagePaths = remember(state.originalPreviewPaths, state.originalPreviewPath) {
        state.originalPreviewPaths.ifEmpty { listOfNotNull(state.originalPreviewPath) }
    }
    var viewerImageIndex by remember(index, page, allImagePaths.size) {
        mutableIntStateOf(
            if (allImagePaths.isEmpty()) 0 else ((page ?: 1) - 1).coerceIn(0, allImagePaths.lastIndex),
        )
    }
    val pdfPath = state.pdfPreviewPath
    val pdfPageCount by produceState<Int?>(null, pdfPath) {
        value = if (pdfPath != null) {
            try {
                withContext(Dispatchers.IO) {
                    PdfPageSubsetExtractor.pageCount(java.io.File(pdfPath))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }
    var viewerPdfPage by remember(pdfPath, index, page) { mutableIntStateOf(page ?: 1) }

    val resetKey = when (ocrSource) {
        OcrImportSource.IMAGE -> "img-$viewerImageIndex"
        OcrImportSource.PDF -> "pdf-$viewerPdfPage"
        null -> "text-$index"
    }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember(resetKey) { mutableFloatStateOf(1f) }
    var offsetX by remember(resetKey) { mutableFloatStateOf(0f) }
    var offsetY by remember(resetKey) { mutableFloatStateOf(0f) }

    val titleText = when {
        !state.hasOcrOriginal(index) -> "识别文字 · 第 ${index + 1} 条"
        ocrSource == OcrImportSource.IMAGE -> if (allImagePaths.size > 1) {
            "原图对照 · 第 ${index + 1} 条（${viewerImageIndex + 1}/${allImagePaths.size}）"
        } else {
            "原图对照 · 第 ${index + 1} 条"
        }
        ocrSource == OcrImportSource.PDF -> {
            val suffix = pdfPageCount?.let { " / $it" }.orEmpty()
            "原页对照 · 第 ${index + 1} 条（第 $viewerPdfPage 页$suffix）"
        }
        else -> "原文对照"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭原文对照",
                        tint = Color.White,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { containerSize = it }
                    .semantics { stateDescription = "缩放 ${(scale * 100).roundToInt()}%" }
                    .pointerInput(resetKey, containerSize) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var transforming = scale > 1f
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) transforming = true
                                if (transforming) {
                                    val pan = event.calculatePan()
                                    scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                                    if (scale == 1f) {
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        val maxOffsetX = (containerSize.width * (scale - 1f)) / 2f
                                        val maxOffsetY = (containerSize.height * (scale - 1f)) / 2f
                                        offsetX = (offsetX + pan.x).coerceIn(-maxOffsetX, maxOffsetX)
                                        offsetY = (offsetY + pan.y).coerceIn(-maxOffsetY, maxOffsetY)
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(resetKey) {
                        detectTapGestures(
                            onDoubleTap = {
                                scale = if (scale > 1f) 1f else 2.5f
                                offsetX = 0f
                                offsetY = 0f
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (ocrSource) {
                    OcrImportSource.IMAGE -> {
                        if (allImagePaths.isNotEmpty()) {
                            val selectedImage = viewerImageIndex.coerceIn(0, allImagePaths.lastIndex)
                            val path = allImagePaths[selectedImage]
                            val decodeContext = LocalImageDecodeContext.current
                            val cached = remember(path) { ImageBitmaps.peek(path, ImageBitmaps.FULL_MAX_EDGE) }
                            var loading by remember(path) { mutableStateOf(cached == null) }
                            val bitmap by produceState<android.graphics.Bitmap?>(cached, path) {
                                if (value == null) {
                                    value = withContext(decodeContext) { ImageBitmaps.decode(path, ImageBitmaps.FULL_MAX_EDGE) }
                                }
                                loading = false
                            }
                            val loaded = bitmap
                            when {
                                loading -> CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                                loaded != null -> Image(
                                    bitmap = loaded.asImageBitmap(),
                                    contentDescription = "对照原图",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = offsetX
                                            translationY = offsetY
                                        },
                                )
                                else -> Text("原图临时文件已清理，无法显示", color = Color.White)
                            }
                        } else {
                            Text("暂无原图可预览", color = Color.White)
                        }
                    }
                    OcrImportSource.PDF -> {
                        if (pdfPath != null) {
                            val pageIdx = (viewerPdfPage - 1).coerceAtLeast(0)
                            val decodeContext = LocalImageDecodeContext.current
                            val cached = remember(pdfPath, pageIdx) { PdfPageRenderer.peek(pdfPath, pageIdx) }
                            var loading by remember(pdfPath, pageIdx) { mutableStateOf(cached == null) }
                            val bitmap by produceState<android.graphics.Bitmap?>(cached, pdfPath, pageIdx) {
                                if (value == null) {
                                    value = withContext(decodeContext) {
                                        PdfPageRenderer.renderPage(pdfPath, pageIdx)
                                    }
                                }
                                loading = false
                            }
                            val loaded = bitmap
                            when {
                                loading -> CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                                loaded != null -> Image(
                                    bitmap = loaded.asImageBitmap(),
                                    contentDescription = "对照原页",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                            translationX = offsetX
                                            translationY = offsetY
                                        },
                                )
                                else -> Text("原页渲染失败，文件可能已清理或损坏", color = Color.White)
                            }
                        } else {
                            Text("暂无原页可预览", color = Color.White)
                        }
                    }
                    null -> Text("暂无原图/原页", color = Color.White)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!draft.rawSnippet.isNullOrBlank()) {
                    Text(
                        text = draft.rawSnippet.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .verticalScroll(rememberScrollState())
                            .heightIn(max = 96.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                val showImagePager = ocrSource == OcrImportSource.IMAGE && allImagePaths.size > 1
                val showPdfPager = ocrSource == OcrImportSource.PDF && pdfPath != null && (pdfPageCount ?: 1) > 1
                if (showImagePager || showPdfPager) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (showImagePager) {
                            val selected = viewerImageIndex.coerceIn(0, allImagePaths.lastIndex)
                            TextButton(
                                onClick = { viewerImageIndex = (selected - 1).coerceAtLeast(0) },
                                enabled = selected > 0,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("上一张", color = if (selected > 0) Color.White else Color.White.copy(alpha = 0.35f))
                            }
                            Text(
                                text = "${if (page == null) "未定位 · " else ""}${selected + 1} / ${allImagePaths.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                            TextButton(
                                onClick = { viewerImageIndex = (selected + 1).coerceAtMost(allImagePaths.lastIndex) },
                                enabled = selected < allImagePaths.lastIndex,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("下一张", color = if (selected < allImagePaths.lastIndex) Color.White else Color.White.copy(alpha = 0.35f))
                            }
                        } else {
                            val totalPages = pdfPageCount ?: 1
                            TextButton(
                                onClick = { if (viewerPdfPage > 1) viewerPdfPage -= 1 },
                                enabled = viewerPdfPage > 1,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("上一页", color = if (viewerPdfPage > 1) Color.White else Color.White.copy(alpha = 0.35f))
                            }
                            Text(
                                text = "${if (page == null) "未定位 · " else ""}第 $viewerPdfPage / $totalPages 页",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.85f),
                            )
                            TextButton(
                                onClick = { if (viewerPdfPage < totalPages) viewerPdfPage += 1 },
                                enabled = viewerPdfPage < totalPages,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("下一页", color = if (viewerPdfPage < totalPages) Color.White else Color.White.copy(alpha = 0.35f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class ReviewFilter {
    ALL,
    BLOCKING,
    PENDING,
    DUPLICATE,
}

@Composable
private fun ImportFailuresCard(
    failures: List<AiParseFailure>,
    retainedCount: Int,
) {
    val palette = LocalLintiPalette.current
    val pages = failures.mapNotNull { it.pageNumber }.distinct()
    val summary = if (failures.isNotEmpty() && failures.all { it.pageNumber != null }) {
        "已保留 $retainedCount 题 · 失败页 ${pages.size}"
    } else {
        "已保留 $retainedCount 题 · 失败 ${failures.size} 项"
    }
    LintiCard(
        modifier = Modifier
            .fillMaxWidth(),
        containerColor = palette.warningSoft,
        borderColor = palette.warning.copy(alpha = 0.35f),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = summary,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
            failures.take(20).forEach { failure ->
                val location = listOfNotNull(
                    failure.pageNumber?.let { "第 $it 页" },
                    failure.itemNumber?.let { "第 $it 题" },
                    failure.batchNumber?.let { "第 $it 批" },
                ).joinToString(" · ")
                Text(
                    text = if (location.isBlank()) failure.reason else "$location · ${failure.reason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            if (failures.size > 20) {
                Text(
                    text = "另有 ${failures.size - 20} 项失败未展开",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
        }
    }
}

private const val DEDUP_DEBOUNCE_MS = 250L
