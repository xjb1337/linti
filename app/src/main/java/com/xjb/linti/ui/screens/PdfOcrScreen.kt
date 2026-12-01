package com.xjb.linti.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.PdfOcrMergeMode
import com.xjb.linti.data.ocr.OcrKeySource
import com.xjb.linti.data.ocr.OcrRecognitionMode
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.ui.ImportNavigationTarget
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrPhase
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.theme.LocalLintiPalette

/**
 * 扫描 PDF 在线识别确认页：本地逐页检查后由用户选择合并与版面模式再上传；
 * 离开去设置或旋转屏幕不丢失文件；识别运行中返回自动转入后台，明确点「取消识别」才中止。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfOcrScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onRecognized: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.pdfOcrState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val keyState = remember(settings) { viewModel.ocrKeyState() }

    val handleBack: () -> Unit = {
        if (state.isRunning) {
            viewModel.backgroundPdfOcr()
        } else {
            viewModel.onPdfOcrScreenLeft()
        }
        onBack()
    }
    BackHandler(onBack = handleBack)

    LaunchedEffect(viewModel) {
        viewModel.importNavigation.collect { target ->
            if (target == ImportNavigationTarget.REVIEW) onRecognized()
        }
    }

    var pendingMode by remember { mutableStateOf<PdfOcrMergeMode?>(null) }
    var showBillingConfirm by remember { mutableStateOf(false) }

    fun submit(mode: PdfOcrMergeMode, billingConfirmed: Boolean = false) {
        viewModel.startPdfOcr(mode, billingConfirmed)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "扫描页在线识别",
            subtitle = state.fileName.ifBlank { null },
            onBack = handleBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            LintiCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        StatusPill(
                            text = "共 ${state.pageCount} 页",
                            color = LocalLintiPalette.current.primary,
                            background = LocalLintiPalette.current.primaryPale,
                        )
                        StatusPill(
                            text = "文字页 ${state.usablePageCount}",
                            color = LocalLintiPalette.current.success,
                            background = LocalLintiPalette.current.successSoft,
                        )
                        if (state.scanPages.isNotEmpty()) {
                            StatusPill(
                                text = "扫描页 ${state.scanPages.size}",
                                color = LocalLintiPalette.current.warning,
                                background = LocalLintiPalette.current.warningSoft,
                            )
                        }
                        if (state.hasCachedOcrText) {
                            StatusPill(
                                text = "已缓存原文",
                                color = LocalLintiPalette.current.success,
                                background = LocalLintiPalette.current.successSoft,
                            )
                        }
                    }
                    Text(
                        text = if (state.scanPages.isNotEmpty()) {
                            "需识别页：" + state.scanPages.joinToString("、") { "第 ${it + 1} 页" }
                        } else {
                            "本地未能解析出文字层，可尝试整份在线识别"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalLintiPalette.current.textSecondary,
                    )
                    ThinDivider()
                    Text(
                        text = "整份 PDF 将上传至 DeepSeek 官方 OCR（上限 100 MB / 1000 页，按页计费）",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalLintiPalette.current.textSecondary,
                    )
                }
            }
            if (state.loadErrorMessage != null) {
                WarningNote(
                    message = state.loadErrorMessage.orEmpty() +
                        "；可尝试整份在线识别，但服务端可能无法解析加密文件",
                )
            }
            LintiCard {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    SectionHeader(title = "识别与整理")
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LintiFilterChip(
                            selected = state.importMethod == ImportMethod.LOCAL_ONLY,
                            onClick = { if (!state.isRunning) viewModel.setPdfOcrImportMethod(ImportMethod.LOCAL_ONLY) },
                            label = "本地规则整理",
                        )
                        LintiFilterChip(
                            selected = state.importMethod == ImportMethod.AI_ONLY,
                            onClick = { if (!state.isRunning) viewModel.setPdfOcrImportMethod(ImportMethod.AI_ONLY) },
                            label = "AI 智能整理",
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OcrRecognitionMode.entries.forEach { mode ->
                            LintiFilterChip(
                                selected = state.recognitionMode == mode,
                                onClick = { if (!state.isRunning) viewModel.setPdfOcrRecognitionMode(mode) },
                                label = mode.label,
                            )
                        }
                    }
                    ThinDivider()
                    if (state.scanPages.isNotEmpty()) {
                        PrimaryActionButton(
                            text = if (state.canRetryAiOnly) "重试合并与整理（不重复计费）" else "识别扫描页并合并原文",
                            enabled = !state.isRunning && (state.canRetryAiOnly || keyState != OcrKeySource.None),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (!state.canRetryAiOnly && state.pendingBillingConfirm) {
                                    pendingMode = PdfOcrMergeMode.SCANS_ONLY
                                    showBillingConfirm = true
                                } else {
                                    submit(PdfOcrMergeMode.SCANS_ONLY)
                                }
                            },
                        )
                    }
                    OutlinedActionButton(
                        text = "整份使用 OCR 结果",
                        enabled = !state.isRunning &&
                            (state.canRetryAiOnly || keyState != OcrKeySource.None) &&
                            (state.scanPages.isNotEmpty() || state.loadErrorMessage != null),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (!state.canRetryAiOnly && state.pendingBillingConfirm) {
                                pendingMode = PdfOcrMergeMode.FULL_OCR
                                showBillingConfirm = true
                            } else {
                                submit(PdfOcrMergeMode.FULL_OCR)
                            }
                        },
                    )
                    when (keyState) {
                        OcrKeySource.Dedicated, OcrKeySource.ReuseAi -> Text(
                            text = "已就绪 · DeepSeek 官方 OCR",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalLintiPalette.current.success,
                        )
                        OcrKeySource.None -> Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "尚未配置 DeepSeek Key",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalLintiPalette.current.warning,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedActionButton(
                                text = "去设置",
                                enabled = !state.isRunning,
                                onClick = onOpenSettings,
                            )
                        }
                    }
                    state.error?.let { error ->
                        WarningNote(message = error)
                    }
                    if (state.isRunning && state.statusText.isNotEmpty()) {
                        Text(
                            text = state.statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = LocalLintiPalette.current.primary,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
        Surface(color = LocalLintiPalette.current.surface) {
            Column {
                ThinDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isRunning) {
                        OutlinedActionButton(
                            text = "取消识别",
                            modifier = Modifier.weight(1f),
                            onClick = { viewModel.cancelOcr() },
                        )
                    } else {
                        OutlinedActionButton(
                            text = "返回",
                            modifier = Modifier.weight(1f),
                            onClick = handleBack,
                        )
                    }
                    PrimaryActionButton(
                        text = when {
                            state.phase == OcrPhase.RUNNING -> "上传识别中…"
                            state.canRetryAiOnly -> "重试整理（不重复计费）"
                            state.phase == OcrPhase.FAILED && state.pendingBillingConfirm ->
                                "重试（可能重复计费）"
                            else -> "上传并识别"
                        },
                        modifier = Modifier.weight(1.6f),
                        enabled = !state.isRunning &&
                            (state.canRetryAiOnly || keyState != OcrKeySource.None) &&
                            (state.scanPages.isNotEmpty() || state.loadErrorMessage != null),
                        onClick = {
                            val mode = if (state.scanPages.isNotEmpty()) {
                                PdfOcrMergeMode.SCANS_ONLY
                            } else {
                                PdfOcrMergeMode.FULL_OCR
                            }
                            if (!state.canRetryAiOnly && state.pendingBillingConfirm) {
                                pendingMode = mode
                                showBillingConfirm = true
                            } else {
                                submit(mode)
                            }
                        },
                    )
                }
            }
        }
    }

    if (showBillingConfirm) {
        val mode = pendingMode ?: PdfOcrMergeMode.SCANS_ONLY
        LintiConfirmationSheet(
            "确认重试？",
            "上次请求可能仍在处理。重试可能对同一文件重复计费。",
            "仍要重试",
            onDismiss = { showBillingConfirm = false },
            onConfirm = {
                showBillingConfirm = false
                submit(mode, billingConfirmed = true)
            },
        )
    }
}
