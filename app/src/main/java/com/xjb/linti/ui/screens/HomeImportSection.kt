package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.LintiSegmentPair
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.ui.ImportFailureType
import com.xjb.linti.ui.ImportProgressUiState
import com.xjb.linti.ui.ImportTaskStatus
import com.xjb.linti.ui.ImportTaskUiState
import com.xjb.linti.ui.ImportTasksUiState
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.FeatureTile
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.formatDateTime
import com.xjb.linti.ui.resolveImportProgressPresentation
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LocalLintiPalette

internal val ALL_UPLOAD_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "text/plain",
    "text/csv",
    "image/*",
)

internal fun mimeTypesForDocumentKind(kind: DocumentKind): Array<String> = when (kind) {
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
    DocumentKind.IMAGE, DocumentKind.CAMERA -> arrayOf("image/*")
}

internal fun resolveDocumentKind(
    context: Context,
    uri: Uri,
    requested: DocumentKind,
): DocumentKind {
    if (requested == DocumentKind.CAMERA) return requested
    val displayName = try {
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
    } catch (e: Exception) {
        Log.w("HomeImportSection", "Failed to query display name for $uri", e)
        null
    }
    return displayName?.let(DocumentKind::fromFileName) ?: requested
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeImportCard(
    method: ImportMethod,
    onMethodChange: (ImportMethod) -> Unit,
    importTilesPerRow: Int,
    hasApiKey: Boolean,
    importProgress: ImportProgressUiState = ImportProgressUiState(),
    onOpenCamera: () -> Unit,
    onOpenAnyDocument: () -> Unit,
    onOpenSplitImport: () -> Unit,
    onManualEntry: () -> Unit,
    onOpenDocumentKind: (DocumentKind) -> Unit,
    onOpenImages: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenOcrSource: (OcrImportSource) -> Unit,
    onCancelActiveImport: () -> Unit,
    onClearImportError: () -> Unit,
    onRetryFile: (() -> Unit)? = null,
    onPasteImport: () -> Unit = {},
    onAiQuestions: (() -> Unit)? = null,
    importTasks: ImportTasksUiState? = null,
    onCancelTask: ((Long) -> Unit)? = null,
    onRetryTask: ((Long) -> Unit)? = null,
    onDismissTask: ((Long) -> Unit)? = null,
    onOpenQueue: (() -> Unit)? = null,
    onReplaceFile: (() -> Unit)? = null,
) {
    UnifiedImportPanelContent(
        method = method,
        onMethodChange = onMethodChange,
        importTilesPerRow = importTilesPerRow,
        hasApiKey = hasApiKey,
        importProgress = importProgress,
        importTasks = importTasks,
        onOpenCamera = onOpenCamera,
        onOpenAnyDocument = onOpenAnyDocument,
        onPasteImport = onPasteImport,
        onOpenSplitImport = onOpenSplitImport,
        onAiQuestions = onAiQuestions,
        onManualEntry = onManualEntry,
        onOpenDocumentKind = onOpenDocumentKind,
        onOpenImages = onOpenImages,
        onOpenAiSettings = onOpenAiSettings,
        onOpenOcrSource = onOpenOcrSource,
        onCancelActiveImport = onCancelActiveImport,
        onClearImportError = onClearImportError,
        onRetryFile = onRetryFile,
        onCancelTask = onCancelTask,
        onRetryTask = onRetryTask,
        onDismissTask = onDismissTask,
        onOpenQueue = onOpenQueue,
        onReplaceFile = onReplaceFile,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnifiedImportPanelContent(
    method: ImportMethod,
    onMethodChange: (ImportMethod) -> Unit,
    importTilesPerRow: Int,
    hasApiKey: Boolean,
    importProgress: ImportProgressUiState,
    importTasks: ImportTasksUiState? = null,
    onOpenCamera: () -> Unit,
    onOpenAnyDocument: () -> Unit,
    onPasteImport: () -> Unit,
    onOpenSplitImport: () -> Unit,
    onAiQuestions: (() -> Unit)?,
    onManualEntry: () -> Unit,
    onOpenDocumentKind: (DocumentKind) -> Unit,
    onOpenImages: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenOcrSource: (OcrImportSource) -> Unit,
    onCancelActiveImport: () -> Unit,
    onClearImportError: () -> Unit,
    onRetryFile: (() -> Unit)? = null,
    onCancelTask: ((Long) -> Unit)? = null,
    onRetryTask: ((Long) -> Unit)? = null,
    onDismissTask: ((Long) -> Unit)? = null,
    onOpenQueue: (() -> Unit)? = null,
    onReplaceFile: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    var showFormatPills by rememberSaveable { mutableStateOf(false) }
    val columns = importTilesPerRow

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RecognitionSegment(
            method = method,
            onMethodChange = onMethodChange,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = columns,
        ) {
            FeatureTile(
                icon = Icons.Outlined.PhotoCamera,
                label = "拍照导题",
                onClick = onOpenCamera,
                modifier = Modifier.weight(1f),
                iconColor = palette.primary,
                iconBackground = palette.primaryPale,
            )
            FeatureTile(
                icon = Icons.Outlined.UploadFile,
                label = "上传文件",
                onClick = onOpenAnyDocument,
                modifier = Modifier.weight(1f),
                iconColor = palette.primary,
                iconBackground = palette.primaryPale,
            )
            FeatureTile(
                icon = Icons.Outlined.ContentPaste,
                label = "粘贴导题",
                onClick = onPasteImport,
                modifier = Modifier.weight(1f),
                iconColor = palette.primary,
                iconBackground = palette.primarySoft,
            )
            FeatureTile(
                icon = Icons.AutoMirrored.Outlined.CallSplit,
                label = "分文件导入",
                onClick = onOpenSplitImport,
                modifier = Modifier.weight(1f),
                iconColor = palette.aiAccent,
                iconBackground = palette.aiSoft,
            )
            if (onAiQuestions != null) {
                FeatureTile(
                    icon = Icons.Outlined.AutoAwesome,
                    label = "AI 出题",
                    onClick = onAiQuestions,
                    modifier = Modifier.weight(1f),
                    iconColor = palette.aiAccent,
                    iconBackground = palette.aiSoft,
                )
            }
            FeatureTile(
                icon = Icons.Outlined.Edit,
                label = "手动录入",
                onClick = onManualEntry,
                modifier = Modifier.weight(1f),
                iconColor = palette.success,
                iconBackground = palette.successSoft,
            )
        }
        ThinDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button) { showFormatPills = !showFormatPills }
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .testTag("toggle-format-pills"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "按指定格式选择",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (showFormatPills) "收起" else "PDF · Word · Excel · 图片",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (showFormatPills) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (showFormatPills) "收起格式选择" else "展开格式选择",
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(
            visible = showFormatPills,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FormatQuickPill(Icons.Outlined.PictureAsPdf, "PDF") { onOpenDocumentKind(DocumentKind.PDF) }
                FormatQuickPill(Icons.Outlined.Description, "Word") { onOpenDocumentKind(DocumentKind.DOCX) }
                FormatQuickPill(Icons.Outlined.TableChart, "Excel") { onOpenDocumentKind(DocumentKind.XLSX) }
                FormatQuickPill(Icons.AutoMirrored.Outlined.TextSnippet, "TXT") { onOpenDocumentKind(DocumentKind.TXT) }
                FormatQuickPill(Icons.Outlined.TableChart, "CSV") { onOpenDocumentKind(DocumentKind.CSV) }
                FormatQuickPill(Icons.Outlined.Image, "图片", onClick = onOpenImages)
            }
        }
        if (method == ImportMethod.AI_ONLY && !hasApiKey) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.warningSoft)
                    .clickable(role = Role.Button, onClick = onOpenAiSettings)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "未配置 AI 服务",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.warning,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "去设置",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (importTasks != null) {
            ImportTasksStatusBlock(
                importTasks = importTasks,
                onCancelTask = onCancelTask ?: { onCancelActiveImport() },
                onRetryTask = onRetryTask ?: { if (onRetryFile != null) onRetryFile() },
                onDismissTask = onDismissTask ?: { onClearImportError() },
                onOpenAiSettings = onOpenAiSettings,
                onOpenQueue = onOpenQueue ?: {},
                onReplaceFile = onReplaceFile,
            )
        } else {
            ImportProgressStatusBlock(
                importProgress = importProgress,
                onOpenOcrSource = onOpenOcrSource,
                onCancelActiveImport = onCancelActiveImport,
                onOpenAiSettings = onOpenAiSettings,
                onClearImportError = onClearImportError,
                onRetryFile = onRetryFile,
                onReplaceFile = onReplaceFile,
            )
        }
    }
}

@Composable
internal fun ImportTasksStatusBlock(
    importTasks: ImportTasksUiState,
    onCancelTask: (Long) -> Unit,
    onRetryTask: (Long) -> Unit,
    onDismissTask: (Long) -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenQueue: () -> Unit,
    onReplaceFile: (() -> Unit)? = null,
    showOnlyBackgroundOrFailed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val visibleTasks = if (showOnlyBackgroundOrFailed) {
        importTasks.tasks.filter { it.status == ImportTaskStatus.FAILED || it.isBackgrounded }
    } else {
        importTasks.tasks
    }
    if (visibleTasks.isEmpty()) return

    if (visibleTasks.size == 1) {
        val task = visibleTasks.first()
        when (task.status) {
            ImportTaskStatus.RUNNING, ImportTaskStatus.QUEUED -> {
                val titleText = when {
                    task.status == ImportTaskStatus.QUEUED -> {
                        val pos = if (task.queuePosition > 0) " #${task.queuePosition}" else ""
                        if (task.fileName.isNotBlank()) "排队中$pos · ${task.fileName}" else "排队中$pos"
                    }
                    task.fileName.isNotBlank() && task.isBackgrounded -> "后台导入中 · ${task.fileName}"
                    task.fileName.isNotBlank() -> task.fileName
                    else -> ""
                }
                val detailText = task.progressText.ifBlank {
                    if (task.status == ImportTaskStatus.QUEUED) "等待前序任务完成…" else "正在导入题目…"
                }
                Row(
                    modifier = modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.primaryPale)
                        .clickable(role = Role.Button, onClick = onOpenQueue)
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("import-tasks-single-bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = palette.primary,
                    )
                    Column(Modifier.weight(1f)) {
                        if (titleText.isNotBlank()) {
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = detailText,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = { onCancelTask(task.taskId) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("取消", color = palette.textSecondary)
                    }
                }
            }
            ImportTaskStatus.FAILED -> {
                val rawError = task.error.orEmpty().ifBlank { "导入失败" }
                val errorMsg = if (task.fileName.isNotBlank() && !rawError.contains(task.fileName)) {
                    "${task.fileName}：$rawError"
                } else {
                    rawError
                }
                Column(
                    modifier = modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WarningNote(message = errorMsg)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        if (task.canRetryFile) {
                            TextButton(
                                onClick = { onRetryTask(task.taskId) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("重试导入")
                            }
                        } else if (task.failureType == ImportFailureType.AI_SETTINGS) {
                            TextButton(
                                onClick = onOpenAiSettings,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("前往 AI 设置")
                            }
                        } else if (
                            task.failureType == ImportFailureType.EMPTY_CONTENT &&
                            onReplaceFile != null
                        ) {
                            TextButton(
                                onClick = onReplaceFile,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("换一个文件")
                            }
                        }
                        TextButton(
                            onClick = { onDismissTask(task.taskId) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("知道了", color = palette.textSecondary)
                        }
                    }
                }
            }
        }
    } else {
        val aggregate = ImportTasksUiState(visibleTasks)
        val hasInFlight = aggregate.hasInFlight
        val containerBg = if (hasInFlight) palette.primaryPale else palette.warningSoft
        val accentColor = if (hasInFlight) palette.primary else palette.warning
        val previewTask = aggregate.runningTasks.firstOrNull()
            ?: aggregate.queuedTasks.firstOrNull()
            ?: aggregate.failedTasks.firstOrNull()
        val subtitle = previewTask?.fileName?.takeIf { it.isNotBlank() }?.let {
            "$it 等 ${visibleTasks.size} 个任务"
        } ?: "共 ${visibleTasks.size} 个任务"

        Row(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(containerBg)
                .then(
                    if (hasInFlight) {
                        Modifier
                    } else {
                        Modifier.border(
                            LintiBorders.hairline,
                            palette.warning.copy(alpha = 0.22f),
                            RoundedCornerShape(12.dp),
                        )
                    },
                )
                .clickable(role = Role.Button, onClick = onOpenQueue)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("import-tasks-summary-bar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (hasInFlight) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = accentColor,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = aggregate.summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "查看队列",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun ImportTasksQueueSheet(
    importTasks: ImportTasksUiState,
    onCancelTask: (Long) -> Unit,
    onRetryTask: (Long) -> Unit,
    onDismissTask: (Long) -> Unit,
    onCancelAll: () -> Unit,
    onClearFailed: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onReplaceFile: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiSheet(title = "导入队列", onDismiss = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (importTasks.tasks.isEmpty()) {
                Text(
                    text = "当前没有导入任务",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                OutlinedActionButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(
                    text = importTasks.summaryText,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .testTag("import-queue-list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = importTasks.tasks,
                        key = { it.taskId },
                        contentType = { it.status },
                    ) { task ->
                        ImportTaskQueueRow(
                            task = task,
                            onCancel = { onCancelTask(task.taskId) },
                            onRetry = { onRetryTask(task.taskId) },
                            onDismissTask = { onDismissTask(task.taskId) },
                            onOpenAiSettings = {
                                onDismiss()
                                onOpenAiSettings()
                            },
                            onReplaceFile = onReplaceFile?.let { replace ->
                                {
                                    onDismiss()
                                    replace()
                                }
                            },
                        )
                    }
                }
                if (importTasks.inFlightCount > 0 || importTasks.failedTasks.isNotEmpty()) {
                    ThinDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (importTasks.failedTasks.isNotEmpty()) {
                            OutlinedActionButton(
                                text = "清除失败",
                                onClick = {
                                    onClearFailed()
                                    if (importTasks.inFlightCount == 0) onDismiss()
                                },
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (importTasks.inFlightCount > 0) {
                            OutlinedButton(
                                onClick = {
                                    onCancelAll()
                                    if (importTasks.failedTasks.isEmpty()) onDismiss()
                                },
                                shape = CircleShape,
                                border = BorderStroke(1.dp, palette.error.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.errorSoft.copy(alpha = 0.5f),
                                    contentColor = palette.error,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("import-queue-cancel-all"),
                            ) {
                                Text(
                                    text = "取消全部",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportTaskQueueRow(
    task: ImportTaskUiState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDismissTask: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onReplaceFile: (() -> Unit)?,
) {
    val palette = LocalLintiPalette.current
    val (badgeText, badgeColor, badgeBg) = when (task.status) {
        ImportTaskStatus.RUNNING -> Triple("进行中", palette.primary, palette.primaryPale)
        ImportTaskStatus.QUEUED -> Triple(
            if (task.queuePosition > 0) "排队中 #${task.queuePosition}" else "排队中",
            palette.textSecondary,
            palette.background,
        )
        ImportTaskStatus.FAILED -> Triple("失败", palette.error, palette.errorSoft)
    }
    val borderColor = if (task.status == ImportTaskStatus.FAILED) {
        palette.error.copy(alpha = 0.25f)
    } else {
        palette.line.copy(alpha = 0.6f)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceContainer)
            .border(LintiBorders.hairline, borderColor, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)
            .testTag("import-queue-item-${task.taskId}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = task.fileName.ifBlank { "未命名任务" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusPill(
                text = badgeText,
                color = badgeColor,
                background = badgeBg,
            )
        }
        when (task.status) {
            ImportTaskStatus.RUNNING -> {
                val presentation = resolveImportProgressPresentation(
                    progressText = task.progressText,
                    status = task.status,
                    queuePosition = task.queuePosition,
                )
                val detail = listOfNotNull(presentation.label, presentation.detail)
                    .joinToString(" · ")
                    .ifBlank { "正在导入题目…" }
                Column(
                    modifier = Modifier.padding(end = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val progressModifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(999.dp))
                    val progress = presentation.progress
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
            ImportTaskStatus.QUEUED -> {
                Text(
                    text = task.progressText.ifBlank { "等待前序任务完成…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            ImportTaskStatus.FAILED -> {
                Text(
                    text = task.error?.takeIf { it.isNotBlank() } ?: "导入失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (task.status) {
                ImportTaskStatus.RUNNING, ImportTaskStatus.QUEUED -> {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("取消", color = palette.error)
                    }
                }
                ImportTaskStatus.FAILED -> {
                    if (task.canRetryFile) {
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("重试", color = palette.primary)
                        }
                    } else if (task.failureType == ImportFailureType.AI_SETTINGS) {
                        TextButton(
                            onClick = onOpenAiSettings,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("AI 设置", color = palette.primary)
                        }
                    } else if (
                        task.failureType == ImportFailureType.EMPTY_CONTENT &&
                        onReplaceFile != null
                    ) {
                        TextButton(
                            onClick = onReplaceFile,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text("换文件", color = palette.primary)
                        }
                    }
                    TextButton(
                        onClick = onDismissTask,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("关闭", color = palette.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ImportProgressStatusBlock(
    importProgress: ImportProgressUiState,
    onOpenOcrSource: (OcrImportSource) -> Unit,
    onCancelActiveImport: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onClearImportError: () -> Unit,
    onRetryFile: (() -> Unit)? = null,
    onReplaceFile: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    if (importProgress.isImporting) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.primaryPale)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = palette.primary,
            )
            Column(Modifier.weight(1f)) {
                if (importProgress.fileName.isNotBlank()) {
                    Text(
                        text = if (importProgress.isBackgrounded) {
                            "后台导入中 · ${importProgress.fileName}"
                        } else {
                            importProgress.fileName
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = importProgress.progressText.ifBlank { "正在导入题目…" },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.primary,
                )
            }
            TextButton(onClick = onCancelActiveImport) {
                Text("取消", color = palette.textSecondary)
            }
        }
    } else if (importProgress.error != null) {
        val errorMsg = importProgress.error.orEmpty()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WarningNote(message = errorMsg)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (importProgress.canRetryFile && onRetryFile != null) {
                    TextButton(onClick = onRetryFile) { Text("重试导入") }
                } else if (importProgress.failureType == ImportFailureType.AI_SETTINGS) {
                    TextButton(onClick = onOpenAiSettings) {
                        Text("前往 AI 设置")
                    }
                } else if (
                    importProgress.failureType == ImportFailureType.EMPTY_CONTENT &&
                    onReplaceFile != null
                ) {
                    TextButton(onClick = onReplaceFile) {
                        Text("换一个文件")
                    }
                }
                TextButton(onClick = onClearImportError) {
                    Text("知道了", color = palette.textSecondary)
                }
            }
        }
    }
}

@Composable
internal fun ForegroundImportProgressPill(
    task: ImportTaskUiState,
    onOpenQueue: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val presentation = resolveImportProgressPresentation(
        progressText = task.progressText,
        status = task.status,
        queuePosition = task.queuePosition,
    )
    val title = task.fileName.ifBlank { "导入任务" }
    val detail = listOfNotNull(presentation.label, presentation.detail)
        .joinToString(" · ")
        .ifBlank { "正在处理" }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("foreground-import-pill"),
        shape = RoundedCornerShape(16.dp),
        color = palette.surface.copy(alpha = 0.98f),
        border = BorderStroke(1.dp, palette.line.copy(alpha = 0.9f)),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 0.dp else 3.dp,
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClick = onOpenQueue),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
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
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("foreground-import-open-queue"),
                ) {
                    Text("队列", style = MaterialTheme.typography.labelSmall, color = palette.primary)
                }
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("foreground-import-cancel"),
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "取消导入",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val progressModifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
            val progress = presentation.progress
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
internal fun RecognitionSegment(
    method: ImportMethod,
    onMethodChange: (ImportMethod) -> Unit,
) {
    LintiSegmentPair("本地识别", "AI 识别", method == ImportMethod.AI_ONLY, Modifier.fillMaxWidth()) { ai ->
        onMethodChange(if (ai) ImportMethod.AI_ONLY else ImportMethod.LOCAL_ONLY)
    }
}

@Composable
private fun FormatQuickPill(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(palette.surfaceContainer)
                .border(
                    com.xjb.linti.ui.theme.LintiBorders.hairline,
                    palette.line.copy(alpha = 0.65f),
                    CircleShape,
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(15.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = palette.textPrimary, maxLines = 1)
        }
    }
}

@Composable
internal fun RecentImportCard(
    job: ImportJob,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
    unrecoverable: Boolean = false,
) {
    val palette = LocalLintiPalette.current
    val kindColor = when (job.kind) {
        "pdf" -> palette.error to palette.errorSoft
        "docx" -> palette.primary to palette.primaryPale
        "xlsx", "csv" -> palette.success to palette.successSoft
        "image", "camera" -> palette.aiAccent to palette.aiSoft
        else -> palette.textSecondary to palette.background
    }
    val statusColor = when (job.status) {
        ImportStatus.REVIEW -> palette.warning
        ImportStatus.CONFIRMED -> palette.success
        ImportStatus.FAILED -> palette.error
    }
    val statusBackground = when (job.status) {
        ImportStatus.REVIEW -> palette.warningSoft
        ImportStatus.CONFIRMED -> palette.successSoft
        ImportStatus.FAILED -> palette.errorSoft
    }
    LintiCard(shapeRadius = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(enabled = !unrecoverable, role = Role.Button, onClick = onClick),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(kindColor.second),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when (job.kind) {
                            "pdf" -> Icons.Outlined.PictureAsPdf
                            "docx" -> Icons.Outlined.Description
                            "xlsx", "csv" -> Icons.Outlined.TableChart
                            else -> Icons.Outlined.UploadFile
                        },
                        contentDescription = null,
                        tint = kindColor.first,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = job.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusPill(
                            text = if (unrecoverable) "缺少校对内容" else job.status.label,
                            color = statusColor,
                            background = statusBackground,
                        )
                        Text(
                            text = "${job.method.label} · ${formatDateTime(job.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "识别 ${job.recognizedCount} · 待确认 ${job.pendingCount} · 失败 ${job.failedCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    if (unrecoverable) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "旧任务缺少校对内容，请重新导入",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.warning,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (job.status == ImportStatus.FAILED && job.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = job.warnings.first(),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onDelete == null && !unrecoverable) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = palette.textSecondary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除 ${job.fileName} 的草稿")
                }
            }
        }
    }
}
