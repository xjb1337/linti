package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.DuplicateMatch
import com.xjb.linti.ui.ImportUiState
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.DraftEditorFocusTarget
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionDraftEditor
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
internal fun ReviewDraftSwitcher(
    currentIndex: Int,
    totalCount: Int,
    sourceNumber: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSave: (() -> Unit)? = null,
    saveLabel: String = "保存并下一题",
    saveEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("review-draft-switcher"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedActionButton(
            text = "上一题",
            compact = true,
            enabled = currentIndex > 0,
            icon = Icons.AutoMirrored.Outlined.ArrowBack,
            onClick = onPrevious,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "第 ${sourceNumber.ifBlank { (currentIndex + 1).toString() }} 题 · ${currentIndex + 1}/$totalCount",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
            )
            Text(
                text = "快捷键 N 跳下一题",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
            )
        }
        if (onSave != null) {
            PrimaryActionButton(
                text = saveLabel,
                enabled = saveEnabled,
                onClick = onSave,
                modifier = Modifier.testTag("review-save-next"),
            )
        }
        OutlinedActionButton(
            text = "下一题",
            compact = true,
            enabled = currentIndex < totalCount - 1,
            icon = Icons.AutoMirrored.Outlined.ArrowForward,
            onClick = onNext,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
internal fun ReviewDraftFormCard(
    draft: DraftQuestion,
    index: Int,
    state: ImportUiState,
    duplicateMatch: DuplicateMatch?,
    blockingReason: String?,
    editorKey: Long,
    focusTarget: DraftEditorFocusTarget,
    focusRequestId: Int,
    onUpdate: (DraftQuestion) -> Unit,
    onViewSource: () -> Unit,
    onResolveConflict: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (duplicateMatch != null) {
                StatusPill("重复题", color = palette.error, background = palette.errorSoft)
                Text(
                    text = duplicateMatch.reason.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            if (draft.needsReview) {
                StatusPill("待确认", color = palette.warning, background = palette.warningSoft)
            } else {
                StatusPill("已确认", color = palette.success, background = palette.successSoft)
            }
            if (blockingReason != null) {
                Text(
                    text = blockingReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.error,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                )
            }
        }
        QuestionDraftEditor(
            draft = draft,
            index = index,
            onChange = onUpdate,
            focusTarget = focusTarget,
            focusRequestId = focusRequestId,
            showConfirmActions = false,
            editorKey = editorKey,
        )
        if (state.ocrSource != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surfaceLow)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val source = state.ocrSource
                Text(
                    text = if (source == OcrImportSource.IMAGE) {
                        ocrSourceLabel(source, state.sourcePages[index])
                    } else {
                        ocrSourceLabel(source, state.sourcePages[index])
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (state.hasOcrOriginal(index)) {
                    TextButton(onClick = onViewSource) {
                        Text(if (source == OcrImportSource.IMAGE) "查看原图" else "查看原页")
                    }
                }
            }
        }
        val problem = state.splitProblems[index]
        if (problem is SplitDraftProblem.Conflict) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.warningSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "题内 ${problem.inlineAnswer} · 答案文件 ${problem.externalAnswer}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textPrimary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = { onResolveConflict(false) }) {
                        Text("保留题内", color = palette.primary)
                    }
                    TextButton(onClick = { onResolveConflict(true) }) {
                        Text("采用外部", color = palette.primary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReviewEditorModeSwitch(
    formSelected: Boolean,
    onSelectForm: () -> Unit,
    onSelectList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(palette.surfaceContainer)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(true to "题目表单", false to "草稿列表").forEach { (form, label) ->
            val selected = formSelected == form
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) palette.surface else palette.surfaceContainer)
                    .border(
                        1.dp,
                        if (selected) palette.primary.copy(alpha = 0.45f) else androidx.compose.ui.graphics.Color.Transparent,
                        RoundedCornerShape(8.dp),
                    )
                    .then(
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ),
            ) {
                TextButton(
                    onClick = if (form) onSelectForm else onSelectList,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.testTag(if (form) "review-pane-form" else "review-pane-list"),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) palette.primary else palette.textSecondary,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
