package com.xjb.linti.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.util.Locale

@Composable
fun UpdateDialog(viewModel: LintiViewModel) {
    val state by viewModel.updateState.collectAsStateWithLifecycle()
    if (!state.dialogVisible) return
    val release = state.release
    val palette = LocalLintiPalette.current
    val title = if (release != null) {
        "发现新版本 v${release.version}"
    } else {
        "检查更新"
    }
    LintiSheet(
        title = title,
        onDismiss = {
            if (!state.downloading) viewModel.dismissUpdateDialog()
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (release != null) {
                    Text(
                        text = release.notes.ifBlank { "无更新说明" },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary,
                    )
                }
                state.message?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.messageIsError) palette.error else palette.textPrimary,
                    )
                }
                if (state.downloading) {
                    val total = state.totalBytes
                    if (total > 0L) {
                        val fraction = (state.downloadedBytes.toFloat() / total).coerceIn(0f, 1f)
                        SimpleProgressBar(
                            progress = fraction,
                            modifier = Modifier.fillMaxWidth(),
                            progressDescription = "下载进度 ${(fraction * 100).toInt()}%",
                        )
                        Text(
                            text = "下载中 ${(fraction * 100).toInt()}% · " +
                                "${formatBytes(state.downloadedBytes)} / ${formatBytes(total)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = palette.primary,
                            trackColor = palette.surfaceHigh,
                        )
                        Text(
                            text = "下载中 ${formatBytes(state.downloadedBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                }
                if (state.permissionRequired) {
                    Text(
                        text = "需要允许安装未知应用",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.warning,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    state.downloading -> OutlinedActionButton(
                        text = "取消下载",
                        onClick = viewModel::cancelUpdateDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.permissionRequired -> {
                        PrimaryActionButton(
                            text = "前往设置",
                            onClick = viewModel::openInstallPermissionSettings,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedActionButton(
                            text = "稍后",
                            onClick = viewModel::dismissUpdateDialog,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    release != null -> {
                        PrimaryActionButton(
                            text = if (state.message == null) "下载并安装" else "重试",
                            onClick = viewModel::downloadAndInstallUpdate,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedActionButton(
                            text = "稍后",
                            onClick = viewModel::dismissUpdateDialog,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    else -> PrimaryActionButton(
                        text = "知道了",
                        onClick = viewModel::dismissUpdateDialog,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val megabytes = bytes / (1024.0 * 1024.0)
    return String.format(Locale.ROOT, "%.1f MB", megabytes)
}
