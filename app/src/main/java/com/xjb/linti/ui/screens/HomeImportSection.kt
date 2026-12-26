package com.xjb.linti.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.TextSnippet
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.FeatureTile
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.formatDateTime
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
    importProgress: ImportProgressUiState,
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
    onPasteImport: () -> Unit = {},
    onAiQuestions: (() -> Unit)? = null,
) {
    UnifiedImportPanelContent(
        method = method,
        onMethodChange = onMethodChange,
        importTilesPerRow = importTilesPerRow,
        hasApiKey = hasApiKey,
        importProgress = importProgress,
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
                .clip(RoundedCornerShape(10.dp))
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
                    .clip(RoundedCornerShape(10.dp))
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
        ImportProgressStatusBlock(
            importProgress = importProgress,
            onOpenOcrSource = onOpenOcrSource,
            onCancelActiveImport = onCancelActiveImport,
            onOpenAiSettings = onOpenAiSettings,
            onClearImportError = onClearImportError,
        )
    }
}

@Composable
internal fun ImportProgressStatusBlock(
    importProgress: ImportProgressUiState,
    onOpenOcrSource: (OcrImportSource) -> Unit,
    onCancelActiveImport: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onClearImportError: () -> Unit,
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
                if (importProgress.failureType == ImportFailureType.AI_SETTINGS) {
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
internal fun RecognitionSegment(
    method: ImportMethod,
    onMethodChange: (ImportMethod) -> Unit,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceContainer)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RecognitionOption(
            text = "本地识别",
            selected = method == ImportMethod.LOCAL_ONLY,
            modifier = Modifier.weight(1f),
            onClick = { onMethodChange(ImportMethod.LOCAL_ONLY) },
        )
        RecognitionOption(
            text = "AI 识别",
            selected = method == ImportMethod.AI_ONLY,
            modifier = Modifier.weight(1f),
            onClick = { onMethodChange(ImportMethod.AI_ONLY) },
        )
    }
}

@Composable
private fun RecognitionOption(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(9.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) palette.surface else Color.Transparent)
                .border(
                    width = if (selected) com.xjb.linti.ui.theme.LintiBorders.hairline else 0.dp,
                    color = if (selected) palette.line else Color.Transparent,
                    shape = RoundedCornerShape(9.dp),
                )
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) palette.primary else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
                        .clip(RoundedCornerShape(10.dp))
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
