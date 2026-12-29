package com.xjb.linti.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.time.LocalDate

@Composable
fun DataSettingsScreen(viewModel: LintiViewModel, onBack: () -> Unit) {
    val backupBusy by viewModel.backupBusy.collectAsStateWithLifecycle()
    val shareBusy by viewModel.bankShareBusy.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    var pendingRestoreUri by remember { mutableStateOf<android.net.Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.startExportBackup(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> pendingRestoreUri = uri }
    val shareImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.startImportBankShare(uri)
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("数据备份", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item {
                LintiPageHeader(title = "数据备份", onBack = onBack)
            }
            item {
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column {
                        DataActionRow(
                            icon = Icons.Outlined.Upload,
                            title = "导出备份",
                            subtitle = if (backupBusy) "正在处理备份，请稍候…" else "题库、学习记录、草稿与题图",
                            enabled = !backupBusy,
                            busy = backupBusy,
                            onClick = { exportLauncher.launch("linti-backup-${LocalDate.now()}.zip") },
                        )
                        ThinDivider()
                        DataActionRow(
                            icon = Icons.Outlined.FileDownload,
                            title = "导入分享题库包",
                            subtitle = if (shareBusy) "正在导入分享题库…" else "新增独立题库，不覆盖本机",
                            enabled = !shareBusy,
                            busy = shareBusy,
                            onClick = { shareImportLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                        )
                        ThinDivider()
                        DataActionRow(
                            icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            title = "载入示例题库",
                            subtitle = "10 题 · 虚构教材",
                            enabled = !backupBusy && !shareBusy,
                            onClick = viewModel::loadSampleData,
                        )
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(title = "危险操作", trailingColor = palette.error)
                    LintiCard(
                        shapeRadius = LintiRadius.lg,
                        borderColor = palette.error.copy(alpha = 0.45f),
                    ) {
                        DataActionRow(
                            icon = Icons.Outlined.Restore,
                            title = "恢复备份",
                            subtitle = if (backupBusy) "正在处理备份，请稍候…" else "替换本机数据，建议先备份",
                            enabled = !backupBusy,
                            busy = backupBusy,
                            danger = true,
                            onClick = {
                                restoreLauncher.launch(
                                    arrayOf("application/zip", "application/json", "text/plain", "application/octet-stream"),
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    val restoreUri = pendingRestoreUri
    if (restoreUri != null) {
        LintiConfirmationSheet(
            "恢复本机数据？",
            "• 覆盖当前题库、学习记录与待校对草稿\n• 清空未入库的 AI 出题草稿\n• 操作不可撤销，建议先导出当前数据",
            "恢复备份",
            danger = true,
            onDismiss = { pendingRestoreUri = null },
            onConfirm = {
                pendingRestoreUri = null
                viewModel.startRestoreBackup(restoreUri)
            },
        )
    }
}

@Composable
private fun DataActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    busy: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val accent = if (danger) palette.error else palette.primary
    val accentBg = if (danger) palette.errorSoft else palette.primaryPale
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(LintiRadius.lg))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled || busy) 1f else 0.5f)
            .padding(vertical = LintiSpacing.xs, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(LintiRadius.md))
                .background(accentBg),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = accent,
                )
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        Spacer(Modifier.width(LintiSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (danger) palette.error else palette.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
        }
        if (!busy) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
