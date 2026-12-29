package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.import.AiParseFailure
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.DuplicateDetectionResult
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.theme.LocalLintiPalette

/**
 * 顶部校对提示合并为单行摘要，默认折叠；展开后同时呈现重复、警告、错误与 AI 失败明细。
 */
@Composable
internal fun ReviewNoticeSummary(
    duplicateResult: DuplicateDetectionResult,
    warnings: List<String>,
    error: String?,
    aiFailures: List<AiParseFailure>,
    failedCount: Int,
    failedLabel: String,
    onSkipDuplicates: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val failedPages = aiFailures.mapNotNull { it.pageNumber }.distinct()
    val failedMetric = if (failedLabel == "失败页") failedPages.size else failedCount
    val parts = buildList {
        if (duplicateResult.hasDuplicates) add("重复 ${duplicateResult.duplicateCount}")
        if (warnings.isNotEmpty()) add("警告 ${warnings.size}")
        if (!error.isNullOrBlank()) add("错误")
        if (aiFailures.isNotEmpty()) add("$failedLabel $failedMetric")
    }
    if (parts.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val hasSevere = !error.isNullOrBlank() || aiFailures.isNotEmpty()
    LintiCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("review-notice-summary"),
        shapeRadius = 12.dp,
        containerColor = if (hasSevere) palette.warningSoft else palette.surfaceLow,
        borderColor = if (hasSevere) palette.warning.copy(alpha = 0.35f) else palette.line.copy(alpha = 0.65f),
        onClick = { expanded = !expanded },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = if (hasSevere) palette.warning else palette.textSecondary,
                modifier = Modifier.padding(start = 4.dp).then(Modifier),
            )
            Text(
                text = parts.joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Text(
                text = if (expanded) "收起" else "展开",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "收起提醒" else "展开提醒",
                tint = palette.textSecondary,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (duplicateResult.hasDuplicates) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val detailParts = buildList {
                            if (duplicateResult.existingInBankCount > 0) add("题库已有 ${duplicateResult.existingInBankCount} 道")
                            if (duplicateResult.inBatchCount > 0) add("批次重复 ${duplicateResult.inBatchCount} 道")
                        }
                        Text(
                            text = "发现 ${duplicateResult.duplicateCount} 道重复题" +
                                if (detailParts.isEmpty()) "" else "（${detailParts.joinToString(" · ")}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = onSkipDuplicates,
                            modifier = Modifier.testTag("review-skip-duplicates-btn"),
                        ) {
                            Text("跳过重复题", color = palette.primary)
                        }
                    }
                }
                if (!error.isNullOrBlank()) {
                    Text(
                        text = "错误：$error",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.error,
                    )
                }
                warnings.forEach { warning ->
                    if (warning != error) {
                        Text(
                            text = "警告：$warning",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                }
                if (aiFailures.isNotEmpty()) {
                    Text(
                        text = "AI 识别异常 · $failedLabel $failedMetric",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.warning,
                    )
                    aiFailures.take(8).forEach { failure ->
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
                    if (aiFailures.size > 8) {
                        Text(
                            text = "另有 ${aiFailures.size - 8} 项失败未展开",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 手机首屏使用的紧凑目标题库条：一行完成目标题库 / 章节 / 新题库名选择，把首道待处理题顶进首屏。
 */
@Composable
internal fun ReviewTargetBar(
    selectedBankId: Long?,
    newBankName: String,
    banks: List<Pair<Long, String>>,
    chapters: List<Chapter>,
    selectedChapterId: Long?,
    onSelectBank: (Long?) -> Unit,
    onNewBankNameChange: (String) -> Unit,
    onSelectChapter: (Long?) -> Unit,
    modifier: Modifier = Modifier,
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
            runCatching { newBankNameFocusRequester.requestFocus() }
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (selectedBankId == null) {
            OutlinedTextField(
                value = newBankName,
                onValueChange = onNewBankNameChange,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(newBankNameFocusRequester)
                    .testTag("review-new-bank-name"),
                label = { Text("新题库名称", style = MaterialTheme.typography.labelSmall) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp),
            )
            OutlinedActionButton(
                text = selectedBankName,
                onClick = { showBankSheet = true },
                compact = true,
                icon = Icons.Outlined.ExpandMore,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.testTag("review-target-bank-trigger"),
            )
        } else {
            OutlinedActionButton(
                text = "题库：$selectedBankName",
                onClick = { showBankSheet = true },
                compact = true,
                icon = Icons.Outlined.ExpandMore,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).testTag("review-target-bank-trigger"),
            )
            OutlinedActionButton(
                text = "章节：$selectedChapterName",
                onClick = { showChapterSheet = true },
                compact = true,
                icon = Icons.Outlined.ExpandMore,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.testTag("review-target-chapter-trigger"),
            )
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
