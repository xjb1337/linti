package com.xjb.linti.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.domain.Chapter
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette

enum class BankQuestionFilter(val label: String) {
    ALL("全部"),
    UNANSWERED("未做"),
    WRONG("错题"),
    FAVORITE("收藏"),
    NEEDS_REVIEW("待复核"),
    MASTERED("已斩"),
}

fun filterBankQuestions(
    questions: List<BankQuestionSummary>,
    filter: BankQuestionFilter,
    masteredIds: Set<Long> = emptySet(),
): List<BankQuestionSummary> = when (filter) {
    BankQuestionFilter.ALL -> questions
    BankQuestionFilter.UNANSWERED -> questions.filter { !it.isAnswered }
    BankQuestionFilter.WRONG -> questions.filter { it.isWrongPending }
    BankQuestionFilter.FAVORITE -> questions.filter { it.isFavorite }
    BankQuestionFilter.NEEDS_REVIEW -> questions.filter { it.needsReview }
    BankQuestionFilter.MASTERED -> questions.filter { it.id in masteredIds }
}

internal fun bankQuestionFilterCounts(
    questions: List<BankQuestionSummary>,
    masteredIds: Set<Long> = emptySet(),
): Map<BankQuestionFilter, Int> = BankQuestionFilter.entries.associateWith { filter ->
    filterBankQuestions(questions, filter, masteredIds).size
}

internal fun expandSelectionToRange(
    orderedIds: List<Long>,
    selectedIds: Set<Long>,
): Set<Long> {
    if (selectedIds.size < 2) return selectedIds
    val selectedIndexes = orderedIds.mapIndexedNotNull { index, id ->
        index.takeIf { id in selectedIds }
    }
    if (selectedIndexes.size < 2) return selectedIds
    val start = selectedIndexes.min()
    val end = selectedIndexes.max()
    return orderedIds.subList(start, end + 1).toSet()
}

@Stable
class BankDetailBatchState {
    var activeFilter by mutableStateOf(BankQuestionFilter.ALL)
    var batchMode by mutableStateOf(false)
    var selectedIds by mutableStateOf<Set<Long>>(emptySet())
    var showMoveSheet by mutableStateOf(false)
    var showMoveBankSheet by mutableStateOf(false)
    var showDeleteConfirm by mutableStateOf(false)

    fun toggleBatchMode() {
        batchMode = !batchMode
        if (!batchMode) selectedIds = emptySet()
    }

    fun toggleSelected(questionId: Long) {
        selectedIds = if (questionId in selectedIds) {
            selectedIds - questionId
        } else {
            selectedIds + questionId
        }
    }

    fun exitBatch() {
        batchMode = false
        selectedIds = emptySet()
    }

    fun pruneVisible(visibleIds: Set<Long>) {
        val next = selectedIds.filterTo(HashSet()) { it in visibleIds }
        if (next != selectedIds) selectedIds = next
        if (visibleIds.isEmpty()) batchMode = false
    }
}

@Composable
fun rememberBankDetailBatchState(): BankDetailBatchState = remember { BankDetailBatchState() }

/**
 * 将题目筛选、虚拟化行与批量动作直接展开进宿主 LazyColumn，避免嵌套滚动与手动分页。
 */
@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.bankDetailBatchItems(
    questions: List<BankQuestionSummary>,
    filtered: List<BankQuestionSummary>,
    counts: Map<BankQuestionFilter, Int>,
    state: BankDetailBatchState,
    selectedQuestionId: Long? = null,
    onPracticeFiltered: (List<Long>) -> Unit,
    onQuestionClick: ((Long) -> Unit)? = null,
    onMarkReviewed: (Set<Long>) -> Unit = {},
) {
    item(key = "bank-batch-header", contentType = "bank-batch-header") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            Text(
                text = "题目管理",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = LocalLintiPalette.current.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (questions.isNotEmpty()) {
                BatchToggleChip(
                    active = state.batchMode,
                    onClick = state::toggleBatchMode,
                )
            }
        }
    }

    if (questions.isNotEmpty()) {
        stickyHeader(key = "bank-batch-filters", contentType = "bank-batch-filters") {
            val palette = LocalLintiPalette.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .padding(vertical = LintiSpacing.xxs),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BankQuestionFilter.entries.forEach { filter ->
                        LintiFilterChip(
                            selected = state.activeFilter == filter,
                            onClick = { state.activeFilter = filter },
                            label = "${filter.label} ${counts[filter] ?: 0}",
                            modifier = Modifier.testTag("bank-filter-${filter.name.lowercase()}"),
                        )
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(LintiBorders.hairline)
                        .background(palette.line.copy(alpha = 0.5f)),
                )
            }
        }
    }

    if (filtered.isNotEmpty()) {
        item(key = "bank-batch-summary", contentType = "bank-batch-summary") {
            val palette = LocalLintiPalette.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                Text(
                    text = "${state.activeFilter.label} · ${filtered.size} 题",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (state.activeFilter == BankQuestionFilter.NEEDS_REVIEW) {
                    CompactActionChip(
                        text = "一键复核 ${filtered.size}",
                        icon = Icons.Outlined.CheckCircle,
                        onClick = { onMarkReviewed(filtered.mapTo(HashSet()) { it.id }) },
                        testTag = "bank-mark-all-reviewed-btn",
                    )
                }
                CompactActionChip(
                    text = "刷当前",
                    icon = Icons.Outlined.PlayArrow,
                    primary = true,
                    onClick = { onPracticeFiltered(filtered.map { it.id }) },
                    testTag = "bank-practice-filtered-btn",
                )
            }
        }
    }

    if (filtered.isEmpty()) {
        item(key = "bank-batch-empty", contentType = "bank-batch-empty") {
            EmptyState(
                title = "当前筛选下暂无题目",
                contentPadding = PaddingValues(vertical = LintiSpacing.lg, horizontal = LintiSpacing.sm),
            )
        }
    } else {
        items(
            items = filtered,
            key = { it.id },
            contentType = { "bank-question-row" },
        ) { item ->
            BankQuestionSwipeRow(
                item = item,
                batchMode = state.batchMode,
                selected = item.id in state.selectedIds,
                highlighted = !state.batchMode && item.id == selectedQuestionId,
                onClick = {
                    if (state.batchMode) {
                        state.toggleSelected(item.id)
                    } else {
                        onQuestionClick?.invoke(item.id)
                    }
                },
                onQuickReview = if (!state.batchMode && item.needsReview) {
                    { onMarkReviewed(setOf(item.id)) }
                } else {
                    null
                },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun BatchToggleChip(
    active: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val pillShape = RoundedCornerShape(LintiRadius.pill)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(pillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("bank-batch-toggle"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(if (active) palette.primary else palette.surface)
                .border(
                    width = LintiBorders.hairline,
                    color = if (active) {
                        palette.primary
                    } else {
                        (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.75f)
                    },
                    shape = pillShape,
                )
                .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        ) {
            Icon(
                imageVector = Icons.Outlined.Checklist,
                contentDescription = null,
                tint = if (active) palette.onPrimary else palette.textPrimary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = if (active) "完成" else "批量",
                style = MaterialTheme.typography.labelSmall,
                color = if (active) palette.onPrimary else palette.textPrimary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactActionChip(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
    testTag: String,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val pillShape = RoundedCornerShape(LintiRadius.pill)
    val tint = if (primary) palette.primary else palette.textPrimary
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(pillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(if (primary) palette.primaryPale else palette.surface)
                .border(
                    LintiBorders.hairline,
                    if (primary) {
                        palette.primary.copy(alpha = 0.35f)
                    } else {
                        (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.75f)
                    },
                    pillShape,
                )
                .padding(horizontal = LintiSpacing.xs, vertical = LintiSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BankQuestionSwipeRow(
    item: BankQuestionSummary,
    batchMode: Boolean,
    selected: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    onQuickReview: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val quickReview by rememberUpdatedState(onQuickReview)
    if (!batchMode && item.needsReview && quickReview != null) {
        val palette = LocalLintiPalette.current
        val dismissState = rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                if (value == SwipeToDismissBoxValue.EndToStart) {
                    quickReview?.invoke()
                }
                false
            },
        )
        SwipeToDismissBox(
            state = dismissState,
            modifier = modifier,
            enableDismissFromStartToEnd = false,
            enableDismissFromEndToStart = true,
            backgroundContent = {
                val active = dismissState.targetValue == SwipeToDismissBoxValue.EndToStart
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(LintiRadius.md))
                        .background(if (active) palette.successSoft else palette.surfaceContainer)
                        .padding(horizontal = LintiSpacing.md),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                    ) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = palette.success,
                            modifier = Modifier.size(16.dp),
                        )
                        if (dismissState.progress > 0.08f) {
                            Text(
                                text = "复核",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.success,
                            )
                        }
                    }
                }
            },
        ) {
            BankQuestionRowCard(
                item = item,
                batchMode = batchMode,
                selected = selected,
                highlighted = highlighted,
                onClick = onClick,
            )
        }
    } else {
        BankQuestionRowCard(
            item = item,
            batchMode = batchMode,
            selected = selected,
            highlighted = highlighted,
            onClick = onClick,
            modifier = modifier,
        )
    }
}

@Composable
private fun BankQuestionRowCard(
    item: BankQuestionSummary,
    batchMode: Boolean,
    selected: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val shape = RoundedCornerShape(LintiRadius.md)
    val container = when {
        batchMode && selected -> palette.primaryPale
        highlighted -> palette.primaryPale.copy(alpha = 0.72f)
        else -> palette.surface
    }
    val borderColor = if ((batchMode && selected) || highlighted) {
        palette.primary.copy(alpha = 0.55f)
    } else {
        (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.7f)
    }
    val secondaryStatus = buildList {
        if (item.isWrongPending) add("错题")
        if (item.isFavorite) add("收藏")
        if (!item.isAnswered) add("未做")
    }.joinToString(" · ")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(container)
            .border(LintiBorders.hairline, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs)
            .testTag("bank-question-item-${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
    ) {
        if (batchMode) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                modifier = Modifier.size(36.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        ) {
            Text(
                text = if (item.sourceNumber.isNotBlank()) "${item.sourceNumber}. ${item.stem}" else item.stem,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                Text(
                    text = item.type.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                )
                if (item.needsReview) {
                    StatusPill(
                        text = "待复核",
                        color = palette.aiAccent,
                        background = palette.aiSoft,
                    )
                }
                if (secondaryStatus.isNotBlank()) {
                    Text(
                        text = secondaryStatus,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = palette.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!batchMode) {
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.textTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
fun BankDetailBatchFloatingBar(
    state: BankDetailBatchState,
    filtered: List<BankQuestionSummary>,
    onMarkReviewed: (Set<Long>) -> Unit,
    onRestoreMastered: (Set<Long>) -> Unit,
    onMoveToChapter: () -> Unit,
    onMoveToBank: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.batchMode) return
    val palette = LocalLintiPalette.current
    val selected = state.selectedIds
    val selectedReviewIds = filtered.asSequence()
        .filter { it.id in selected && it.needsReview }
        .mapTo(HashSet()) { it.id }
    val isDark = palette.background.luminance() < 0.25f
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bank-batch-floating-bar"),
        shape = RoundedCornerShape(LintiRadius.xl),
        color = palette.surface,
        border = BorderStroke(
            LintiBorders.hairline,
            (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.9f),
        ),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 0.dp else 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = LintiSpacing.xs, vertical = LintiSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        ) {
            Text(
                text = "已选 ${selected.size}",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = LintiSpacing.xs),
            )
            if (selected.size >= 2) {
                BatchBarAction(
                    text = "区间全选",
                    testTag = "bank-batch-select-range",
                    onClick = {
                        state.selectedIds = expandSelectionToRange(filtered.map { it.id }, selected)
                    },
                )
            }
            if (selectedReviewIds.isNotEmpty()) {
                BatchBarAction(
                    text = "复核 ${selectedReviewIds.size}",
                    testTag = "bank-batch-mark-reviewed-btn",
                    onClick = { onMarkReviewed(selectedReviewIds) },
                )
            }
            if (state.activeFilter == BankQuestionFilter.MASTERED && selected.isNotEmpty()) {
                BatchBarAction(
                    text = "恢复",
                    testTag = "bank-batch-restore-mastered-btn",
                    onClick = {
                        onRestoreMastered(selected)
                        state.selectedIds = emptySet()
                    },
                )
            }
            BatchBarAction("归类", "bank-batch-move-btn", enabled = selected.isNotEmpty(), onClick = onMoveToChapter)
            BatchBarAction("移库", "bank-batch-move-bank-btn", enabled = selected.isNotEmpty(), onClick = onMoveToBank)
            BatchBarAction(
                text = "删除",
                testTag = "bank-batch-delete-btn",
                enabled = selected.isNotEmpty(),
                tint = palette.error,
                onClick = onDelete,
            )
            if (selected.isEmpty()) {
                BatchBarAction("退出", "bank-batch-exit", onClick = state::exitBatch)
            }
        }
    }
}

@Composable
private fun BatchBarAction(
    text: String,
    testTag: String,
    enabled: Boolean = true,
    tint: Color = LocalLintiPalette.current.textPrimary,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(LintiRadius.md))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = LintiSpacing.xs)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (enabled) tint else palette.textTertiary,
            maxLines = 1,
        )
    }
}

@Composable
fun BankDetailBatchDialogs(
    state: BankDetailBatchState,
    chapters: List<Chapter>,
    availableBanks: List<Pair<Long, String>>,
    currentBankId: Long?,
    onMoveToChapter: (Set<Long>, Long?) -> Unit,
    onDeleteQuestions: (Set<Long>) -> Unit,
    onMoveToBank: (Set<Long>, Long) -> Unit,
) {
    if (state.showMoveSheet) {
        LintiSheet(
            title = "归类章节（已选 ${state.selectedIds.size} 题）",
            onDismiss = { state.showMoveSheet = false },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                ChapterOptionRow(
                    name = "未分类",
                    tag = "bank-chapter-option-none",
                    onClick = {
                        val ids = state.selectedIds
                        state.showMoveSheet = false
                        state.exitBatch()
                        onMoveToChapter(ids, null)
                    },
                )
                chapters.forEach { chapter ->
                    ThinDivider()
                    ChapterOptionRow(
                        name = chapter.name,
                        tag = "bank-chapter-option-${chapter.id}",
                        onClick = {
                            val ids = state.selectedIds
                            state.showMoveSheet = false
                            state.exitBatch()
                            onMoveToChapter(ids, chapter.id)
                        },
                    )
                }
            }
        }
    }

    if (state.showMoveBankSheet) {
        val targets = availableBanks.filter { it.first != currentBankId }
        LintiSheet(
            title = "移到其他题库（已选 ${state.selectedIds.size} 题）",
            onDismiss = { state.showMoveBankSheet = false },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (targets.isEmpty()) {
                    Text(
                        text = "暂无其他题库",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalLintiPalette.current.textSecondary,
                        modifier = Modifier.padding(LintiSpacing.md),
                    )
                }
                targets.forEach { (id, name) ->
                    ChapterOptionRow(
                        name = name,
                        tag = "bank-target-option-$id",
                        onClick = {
                            val ids = state.selectedIds
                            state.showMoveBankSheet = false
                            state.exitBatch()
                            onMoveToBank(ids, id)
                        },
                    )
                }
            }
        }
    }

    if (state.showDeleteConfirm) {
        LintiConfirmationSheet(
            title = "删除所选 ${state.selectedIds.size} 道题目？",
            message = "同时移除作答、错题、收藏与笔记，且不可恢复。",
            confirmLabel = "删除",
            danger = true,
            onConfirm = {
                val ids = state.selectedIds
                state.showDeleteConfirm = false
                state.exitBatch()
                onDeleteQuestions(ids)
            },
            onDismiss = { state.showDeleteConfirm = false },
        )
    }
}

@Composable
private fun ChapterOptionRow(
    name: String,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = false, role = Role.Button, onClick = onClick)
            .padding(horizontal = LintiSpacing.sm)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalLintiPalette.current.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Outlined.Check,
            contentDescription = null,
            tint = LocalLintiPalette.current.textTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BankDetailBatchSection(
    questions: List<BankQuestionSummary>,
    chapters: List<Chapter>,
    onPracticeFiltered: (List<Long>) -> Unit,
    onMoveToChapter: (Set<Long>, Long?) -> Unit,
    onDeleteQuestions: (Set<Long>) -> Unit,
    onQuestionClick: ((Long) -> Unit)? = null,
    onMoveToBank: (Set<Long>, Long) -> Unit = { _, _ -> },
    availableBanks: List<Pair<Long, String>> = emptyList(),
    currentBankId: Long? = null,
    masteredIds: Set<Long> = emptySet(),
    onRestoreMastered: (Set<Long>) -> Unit = {},
    onMarkReviewed: (Set<Long>) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state = rememberBankDetailBatchState()
    val counts = remember(questions, masteredIds) { bankQuestionFilterCounts(questions, masteredIds) }
    val filtered = remember(questions, state.activeFilter, masteredIds) {
        filterBankQuestions(questions, state.activeFilter, masteredIds)
    }
    LaunchedEffect(filtered) {
        state.pruneVisible(filtered.mapTo(HashSet()) { it.id })
    }
    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp, max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
    ) {
        bankDetailBatchItems(
            questions = questions,
            filtered = filtered,
            counts = counts,
            state = state,
            onPracticeFiltered = onPracticeFiltered,
            onQuestionClick = onQuestionClick,
            onMarkReviewed = onMarkReviewed,
        )
    }
    BankDetailBatchFloatingBar(
        state = state,
        filtered = filtered,
        onMarkReviewed = onMarkReviewed,
        onRestoreMastered = onRestoreMastered,
        onMoveToChapter = { state.showMoveSheet = true },
        onMoveToBank = { state.showMoveBankSheet = true },
        onDelete = { state.showDeleteConfirm = true },
        modifier = Modifier.padding(top = LintiSpacing.xs),
    )
    BankDetailBatchDialogs(
        state = state,
        chapters = chapters,
        availableBanks = availableBanks,
        currentBankId = currentBankId,
        onMoveToChapter = onMoveToChapter,
        onDeleteQuestions = onDeleteQuestions,
        onMoveToBank = onMoveToBank,
    )
}
