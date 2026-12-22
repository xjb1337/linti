package com.xjb.linti.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiMenuRow
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.ThinDivider
import java.time.LocalDate

@Composable
fun DataSettingsScreen(viewModel: LintiViewModel, onBack: () -> Unit) {
    val backupBusy by viewModel.backupBusy.collectAsStateWithLifecycle()
    val shareBusy by viewModel.bankShareBusy.collectAsStateWithLifecycle()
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
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = LocalEdgeToEdgeTopPadding.current, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "数据备份", onBack = onBack)
            }
            item {
                LintiCard(shapeRadius = 20.dp) {
                    Column {
                        LintiMenuRow(
                            icon = Icons.Outlined.Upload,
                            title = "导出备份",
                            subtitle = if (backupBusy) "正在处理备份，请稍候…" else "包含题库、学习记录、待校对草稿及其题图",
                            onClick = {
                                if (!backupBusy) exportLauncher.launch("linti-backup-${LocalDate.now()}.zip")
                            },
                        )
                        ThinDivider()
                        LintiMenuRow(
                            icon = Icons.Outlined.Restore,
                            title = "恢复备份",
                            subtitle = if (backupBusy) "正在处理备份，请稍候…" else "替换本机数据，不可撤销；建议先导出",
                            onClick = {
                                if (!backupBusy) restoreLauncher.launch(
                                    arrayOf("application/zip", "application/json", "text/plain", "application/octet-stream"),
                                )
                            },
                        )
                        ThinDivider()
                        LintiMenuRow(
                            icon = Icons.Outlined.FileDownload,
                            title = "导入分享题库包",
                            subtitle = if (shareBusy) "正在导入分享题库…" else "导入好友分享的单题库 .zip，新增为独立题库，不覆盖本机数据",
                            onClick = {
                                if (!shareBusy) shareImportLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                        )
                        ThinDivider()
                        LintiMenuRow(
                            icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                            title = "载入示例题库",
                            subtitle = "10 题 · 虚构教材",
                            onClick = viewModel::loadSampleData,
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
            "这会替换当前题库、学习记录和待校对草稿，并清空未入库的 AI 出题草稿。旧版备份可能缺少草稿。该操作不可撤销，建议先导出当前数据。",
            "确认恢复",
            danger = true,
            onDismiss = { pendingRestoreUri = null },
            onConfirm = {
                pendingRestoreUri = null
                viewModel.startRestoreBackup(restoreUri)
            },
        )
    }
}
