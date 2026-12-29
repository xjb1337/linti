package com.xjb.linti.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.repo.ExamDraftSummary
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.ui.ImportTaskStatus
import com.xjb.linti.ui.ImportTasksUiState
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.resolveImportProgressPresentation
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
internal fun HomeSmartActionStrip(
    lastPractice: PracticeSessionDescriptor?,
    onResumePractice: () -> Unit,
    onDismissResume: () -> Unit,
    examDrafts: List<ExamDraftSummary>,
    banks: List<BankSummary>,
    onResumeExam: (Long) -> Unit,
    importTasks: ImportTasksUiState,
    onOpenImportQueue: () -> Unit,
    pendingReviews: List<ImportJob>,
    onOpenReview: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (
        lastPractice == null &&
        examDrafts.isEmpty() &&
        importTasks.tasks.isEmpty() &&
        pendingReviews.isEmpty()
    ) {
        return
    }
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    var dividerNeeded = false
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home-smart-action-strip"),
        shape = RoundedCornerShape(LintiRadius.lg),
        color = palette.surface,
        border = BorderStroke(
            LintiBorders.hairline,
            (if (isDark) palette.hairlineStrong else palette.line).copy(alpha = 0.82f),
        ),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 0.dp else 1.dp,
    ) {
        Column {
            if (lastPractice != null) {
                ResumeStripRow(
                    session = lastPractice,
                    onResume = onResumePractice,
                    onDismiss = onDismissResume,
                )
                dividerNeeded = true
            }
            if (examDrafts.isNotEmpty()) {
                if (dividerNeeded) ThinDivider()
                val draft = examDrafts.first()
                val bankName = banks.firstOrNull { it.id == draft.bankId }?.name ?: "模拟考试"
                StripRow(
                    onClick = { onResumeExam(draft.bankId) },
                    modifier = Modifier.testTag("home-smart-exam"),
                ) {
                    Icon(
                        Icons.Outlined.Quiz,
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "模拟考试进行中",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = if (examDrafts.size > 1) "$bankName 等 ${examDrafts.size} 场" else bankName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = "继续考试",
                        tint = palette.textTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                dividerNeeded = true
            }
            if (importTasks.tasks.isNotEmpty()) {
                if (dividerNeeded) ThinDivider()
                ImportStripRow(
                    importTasks = importTasks,
                    onOpenQueue = onOpenImportQueue,
                )
                dividerNeeded = true
            }
            if (pendingReviews.isNotEmpty()) {
                if (dividerNeeded) ThinDivider()
                val latest = pendingReviews.first()
                StripRow(
                    onClick = { onOpenReview(latest.id) },
                    modifier = Modifier.testTag("home-smart-review"),
                ) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "待校对 ${pendingReviews.size}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = latest.fileName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "校对",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.warning,
                        maxLines = 1,
                    )
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = palette.warning,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ResumeStripRow(
    session: PracticeSessionDescriptor,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val total = session.totalCount.coerceAtLeast(1)
    val current = (session.currentIndex + 1).coerceIn(1, total)
    StripRow(
        onClick = onResume,
        modifier = Modifier.testTag("home-smart-resume"),
    ) {
        Icon(
            Icons.Outlined.PlayArrow,
            contentDescription = null,
            tint = palette.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = "${session.mode.label} · ${session.bankName}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "第 $current/$total 题",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = palette.textSecondary,
                maxLines = 1,
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .size(48.dp)
                .testTag("home-dismiss-resume"),
        ) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = "移除续练入口",
                tint = palette.textSecondary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun ImportStripRow(
    importTasks: ImportTasksUiState,
    onOpenQueue: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val task = importTasks.runningTasks.firstOrNull()
        ?: importTasks.queuedTasks.firstOrNull()
        ?: importTasks.failedTasks.firstOrNull()
        ?: importTasks.tasks.first()
    val presentation = remember(task.taskId, task.progressText, task.status, task.queuePosition) {
        resolveImportProgressPresentation(task.progressText, task.status, task.queuePosition)
    }
    val title = when {
        importTasks.inFlightCount > 1 -> "导入 ${importTasks.inFlightCount} 项"
        task.fileName.isNotBlank() -> task.fileName
        else -> "导入任务"
    }
    val detail = listOfNotNull(
        presentation.label,
        presentation.detail,
    ).joinToString(" · ").ifBlank {
        task.error?.takeIf { it.isNotBlank() } ?: "正在处理"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpenQueue)
            .padding(
                start = LintiSpacing.sm,
                end = LintiSpacing.xxs,
                top = LintiSpacing.xs,
                bottom = LintiSpacing.xs,
            )
            .testTag("home-smart-import"),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        ) {
            Icon(
                Icons.Outlined.FileDownload,
                contentDescription = null,
                tint = if (task.status == ImportTaskStatus.FAILED) palette.error else palette.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = if (task.status == ImportTaskStatus.FAILED) palette.error else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onOpenQueue,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = "队列",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                )
            }
        }
        if (task.status == ImportTaskStatus.RUNNING) {
            val progress = presentation.progress
            val progressModifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(LintiRadius.pill))
            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = progressModifier,
                    color = palette.primary,
                    trackColor = palette.surfaceHigh,
                )
            } else {
                LinearProgressIndicator(
                    modifier = progressModifier,
                    color = palette.primary,
                    trackColor = palette.surfaceHigh,
                )
            }
        }
    }
}

@Composable
private fun StripRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
        content = content,
    )
}
