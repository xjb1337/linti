package com.xjb.linti.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.domain.Chapter
import com.xjb.linti.ui.components.DangerActionButton
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiPressIndication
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

private const val DEFAULT_VISIBLE_PAGE_SIZE = 20

/**
 * 题库详情页的题目筛选与批量管理模块（独立无嵌套 LazyColumn，可直接嵌入 BankHomeScreen）。
 */
@OptIn(ExperimentalLayoutApi::class)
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
    headerTitle: String = "题目管理",
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    var activeFilter by remember { mutableStateOf(BankQuestionFilter.ALL) }
    var batchMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    BackHandler(enabled = batchMode) {
        batchMode = false
        selectedIds = emptySet()
    }
    var visibleLimit by remember(activeFilter) { mutableIntStateOf(DEFAULT_VISIBLE_PAGE_SIZE) }
    var showMoveSheet by remember { mutableStateOf(false) }
    var showMoveBankSheet by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingMarkReviewedIds by remember { mutableStateOf<Set<Long>?>(null) }

    val counts = remember(questions, masteredIds) {
        mapOf(
            BankQuestionFilter.ALL to questions.size,
            BankQuestionFilter.UNANSWERED to questions.count { !it.isAnswered },
            BankQuestionFilter.WRONG to questions.count { it.isWrongPending },
            BankQuestionFilter.FAVORITE to questions.count { it.isFavorite },
            BankQuestionFilter.NEEDS_REVIEW to questions.count { it.needsReview },
            BankQuestionFilter.MASTERED to questions.count { it.id in masteredIds },
        )
    }

    val needsReviewIds = remember(questions) {
        questions.asSequence().filter { it.needsReview }.mapTo(HashSet()) { it.id }
    }

    val filtered = remember(questions, activeFilter, masteredIds) {
        filterBankQuestions(questions, activeFilter, masteredIds)
    }

    LaunchedEffect(filtered) {
        val visibleSet = filtered.mapTo(HashSet()) { it.id }
        selectedIds = selectedIds.filterTo(HashSet()) { it in visibleSet }
        if (filtered.isEmpty()) batchMode = false
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(
                title = headerTitle,
                modifier = Modifier.weight(1f),
            )
            if (questions.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = LintiPressIndication.Button,
                            role = Role.Button,
                        ) {
                            batchMode = !batchMode
                            if (!batchMode) selectedIds = emptySet()
                        }
                        .testTag("bank-batch-toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (batchMode) palette.primary else palette.surface)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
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
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BankQuestionFilter.entries.forEach { filter ->
                val count = counts[filter] ?: 0
                LintiFilterChip(
                    selected = activeFilter == filter,
                    onClick = { activeFilter = filter },
                    label = "${filter.label} $count",
                    modifier = Modifier.testTag("bank-filter-${filter.name.lowercase()}"),
                )
            }
        }

        if (batchMode) {
            LintiCard(
                shapeRadius = 14.dp,
                containerColor = palette.primaryPale,
                borderColor = palette.primary.copy(alpha = 0.25f),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "已选 ${selectedIds.size}/${filtered.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        val allSelected = filtered.isNotEmpty() && selectedIds.size == filtered.size
                        TextButton(
                            onClick = {
                                selectedIds = if (allSelected) {
                                    emptySet()
                                } else {
                                    filtered.mapTo(HashSet()) { it.id }
                                }
                            },
                            modifier = Modifier.testTag("bank-batch-select-all"),
                        ) {
                            Text(if (allSelected) "取消全选" else "全选")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedActionButton(
                            text = "归类章节",
                            icon = Icons.Outlined.FolderOpen,
                            enabled = selectedIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            onClick = { showMoveSheet = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bank-batch-move-btn"),
                        )
                        DangerActionButton(
                            text = if (selectedIds.isEmpty()) "删除" else "删除 (${selectedIds.size})",
                            icon = Icons.Outlined.DeleteOutline,
                            enabled = selectedIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bank-batch-delete-btn"),
                        )
                    }
                    OutlinedActionButton(
                        text = "移到其他题库",
                        icon = Icons.AutoMirrored.Outlined.DriveFileMove,
                        enabled = selectedIds.isNotEmpty(),
                        onClick = { showMoveBankSheet = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bank-batch-move-bank-btn"),
                    )
                    val selectedReviewIds = remember(selectedIds, needsReviewIds) {
                        selectedIds.filterTo(HashSet()) { it in needsReviewIds }
                    }
                    if (selectedReviewIds.isNotEmpty()) {
                        OutlinedActionButton(
                            text = "标记已复核 (${selectedReviewIds.size})",
                            icon = Icons.Outlined.CheckCircle,
                            onClick = { pendingMarkReviewedIds = selectedReviewIds },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bank-batch-mark-reviewed-btn"),
                        )
                    }
                    if (activeFilter == BankQuestionFilter.MASTERED) {
                        OutlinedActionButton(
                            text = "恢复练习 (${selectedIds.size})",
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                onRestoreMastered(selectedIds)
                                selectedIds = emptySet()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bank-batch-restore-mastered-btn"),
                        )
                    }
                }
            }
        } else if (filtered.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "${activeFilter.label} · ${filtered.size} 题",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryActionButton(
                        text = "刷当前 ${filtered.size} 题",
                        icon = Icons.Outlined.PlayArrow,
                        onClick = { onPracticeFiltered(filtered.map { it.id }) },
                        modifier = Modifier.testTag("bank-practice-filtered-btn"),
                    )
                }
                if (activeFilter == BankQuestionFilter.NEEDS_REVIEW) {
                    OutlinedActionButton(
                        text = "一键复核全部 (${filtered.size})",
                        icon = Icons.Outlined.CheckCircle,
                        onClick = { pendingMarkReviewedIds = filtered.mapTo(HashSet()) { it.id } },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bank-mark-all-reviewed-btn"),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            EmptyState(
                title = "当前筛选下暂无题目",
                contentPadding = PaddingValues(vertical = 28.dp, horizontal = 12.dp),
            )
        } else {
            val visibleItems = filtered.take(visibleLimit)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleItems.forEach { item ->
                    val selected = item.id in selectedIds
                    BankQuestionSummaryRowCard(
                        item = item,
                        batchMode = batchMode,
                        selected = selected,
                        onClick = {
                            if (batchMode) {
                                selectedIds = if (selected) selectedIds - item.id else selectedIds + item.id
                            } else {
                                onQuestionClick?.invoke(item.id)
                            }
                        },
                    )
                }
            }
            if (filtered.size > visibleItems.size) {
                OutlinedActionButton(
                    text = "展开更多（剩余 ${filtered.size - visibleItems.size} 题）",
                    onClick = { visibleLimit += DEFAULT_VISIBLE_PAGE_SIZE },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bank-batch-load-more"),
                )
            }
        }
    }

    if (showMoveSheet) {
        LintiSheet(
            title = "归类到章节（已选 ${selectedIds.size} 题）",
            onDismiss = { showMoveSheet = false },
        ) {
            LintiCard(
                shapeRadius = 16.dp,
                containerColor = palette.background,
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
                            val ids = selectedIds
                            showMoveSheet = false
                            selectedIds = emptySet()
                            batchMode = false
                            onMoveToChapter(ids, null)
                        },
                    )
                    chapters.forEach { chapter ->
                        ThinDivider()
                        ChapterOptionRow(
                            name = chapter.name,
                            tag = "bank-chapter-option-${chapter.id}",
                            onClick = {
                                val ids = selectedIds
                                showMoveSheet = false
                                selectedIds = emptySet()
                                batchMode = false
                                onMoveToChapter(ids, chapter.id)
                            },
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        LintiConfirmationSheet(
            title = "删除所选 ${selectedIds.size} 道题目？",
            message = "删除后将同步移除对应的作答、错题、收藏与笔记记录，且不可撤销。",
            confirmLabel = "确认删除",
            danger = true,
            onConfirm = {
                val ids = selectedIds
                showDeleteConfirm = false
                selectedIds = emptySet()
                batchMode = false
                onDeleteQuestions(ids)
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }

    pendingMarkReviewedIds?.let { ids ->
        LintiConfirmationSheet(
            title = "标记 ${ids.size} 道题为已复核？",
            message = "将清除这些题目的「待复核」标签与核对提示，不会修改题干、选项或答案。",
            confirmLabel = "确认已复核",
            onConfirm = {
                pendingMarkReviewedIds = null
                selectedIds = emptySet()
                batchMode = false
                onMarkReviewed(ids)
            },
            onDismiss = { pendingMarkReviewedIds = null },
        )
    }

    if (showMoveBankSheet) {
        val targets = availableBanks.filter { it.first != currentBankId }
        LintiSheet(
            title = "移到其他题库（已选 ${selectedIds.size} 题）",
            onDismiss = { showMoveBankSheet = false },
        ) {
            LintiCard(
                shapeRadius = 16.dp,
                containerColor = palette.background,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (targets.isEmpty()) {
                        Text(
                            text = "暂无其他题库，请先在题库页新建题库。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    targets.forEach { (id, name) ->
                        ChapterOptionRow(
                            name = name,
                            tag = "bank-target-option-$id",
                            onClick = {
                                val ids = selectedIds
                                showMoveBankSheet = false
                                selectedIds = emptySet()
                                batchMode = false
                                onMoveToBank(ids, id)
                            },
                        )
                    }
                }
            }
        }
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
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(10.dp))
            .selectable(selected = false, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = LocalLintiPalette.current.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BankQuestionSummaryRowCard(
    item: BankQuestionSummary,
    batchMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        shapeRadius = 13.dp,
        containerColor = if (batchMode && selected) palette.primaryPale else palette.surface,
        borderColor = if (batchMode && selected) palette.primary.copy(alpha = 0.45f) else palette.line.copy(alpha = 0.65f),
        onClick = onClick,
        modifier = Modifier.testTag("bank-question-item-${item.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (batchMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() },
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (item.sourceNumber.isNotBlank()) "${item.sourceNumber}. ${item.stem}" else item.stem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(
                        text = item.type.label,
                        color = palette.primary,
                        background = palette.primaryPale,
                    )
                    if (!item.chapterName.isNullOrBlank()) {
                        StatusPill(
                            text = item.chapterName,
                            color = palette.textSecondary,
                            background = palette.background,
                        )
                    }
                    if (!item.isAnswered) {
                        StatusPill(
                            text = "未做",
                            color = palette.textSecondary,
                            background = palette.surfaceContainer,
                        )
                    }
                    if (item.isWrongPending) {
                        StatusPill(
                            text = "错题",
                            color = palette.error,
                            background = palette.errorSoft,
                        )
                    }
                    if (item.isFavorite) {
                        StatusPill(
                            text = "收藏",
                            color = palette.warning,
                            background = palette.warningSoft,
                        )
                    }
                    if (item.needsReview) {
                        StatusPill(
                            text = "待复核",
                            color = palette.aiAccent,
                            background = palette.aiSoft,
                        )
                    }
                }
            }
        }
    }
}
