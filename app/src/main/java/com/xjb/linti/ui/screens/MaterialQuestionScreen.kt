package com.xjb.linti.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.aigeneration.AiQuestionTarget
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette

typealias MaterialBatchStatus = com.xjb.linti.ui.MaterialBatchStatus

@Composable
internal fun MaterialQuestionScreen(
    viewModel: LintiViewModel,
    onSettings: () -> Unit,
    onOtherBasis: () -> Unit,
    resolveTarget: () -> AiQuestionTarget,
    canReference: Boolean,
    onOpenReview: () -> Unit = {},
    destinationSlot: (@Composable () -> Unit)? = null,
) {
    val coordinator = viewModel.aiQuestionCoordinator
    val state by coordinator.materialState.collectAsStateWithLifecycle()
    val normalGenState by coordinator.generationState.collectAsStateWithLifecycle()
    val busy = state.loading || normalGenState.loading
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) coordinator.pickMaterialFile(uri)
    }
    MaterialQuestionFormContent(
        material = state.material,
        counts = state.counts,
        loading = busy,
        batches = state.batches,
        fileError = state.fileError?.message,
        error = state.generationError,
        onMaterial = coordinator::updateMaterialText,
        onCount = { type, value -> coordinator.updateMaterialCount(type, value, AI_QUESTION_MAX_TOTAL) },
        onCountClamped = { _, clamped ->
            viewModel.showMessage("常规题型合计最多 $AI_QUESTION_MAX_TOTAL 题，已调整为 $clamped")
        },
        onPick = {
            launcher.launch(
                arrayOf(
                    "application/pdf",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "text/plain",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "text/csv",
                    "application/csv",
                ),
            )
        },
        onOtherBasis = onOtherBasis,
        onSettings = onSettings,
        onRetry = { index ->
            val target = state.activeTarget ?: resolveTarget()
            coordinator.startMaterialBatches(target, listOf(index))
        },
        onGenerate = {
            if (!coordinator.prepareMaterialGeneration(resolveTarget())) {
                onSettings()
            }
        },
        onCancel = if (state.loading) coordinator::cancelMaterialTask else null,
        canReference = canReference,
        loadingText = state.loadingText,
        onOpenReview = onOpenReview,
        destinationSlot = destinationSlot,
    )
    val failedFile = state.fileError
    if (failedFile?.needsSettings == true) LintiConfirmationSheet(
        "尚未配置 AI 服务",
        failedFile.message,
        "前往设置",
        onConfirm = onSettings,
        onDismiss = coordinator::dismissMaterialFileError,
    )
    if (state.ocrConfirm != null) LintiConfirmationSheet(
        "使用 AI 识别扫描 PDF？",
        "扫描页将发送至当前 AI 模型识别（可能产生 Token 费用），文字层页面保留本地提取。",
        "同意并识别",
        onDismiss = coordinator::dismissMaterialOcrConfirm,
        onConfirm = coordinator::confirmMaterialPdfOcr,
    )
    if (state.confirmVisible) MaterialSendConfirmation(
        state.material.length,
        state.batches.size,
        state.host,
        onDismiss = coordinator::dismissMaterialConfirm,
        onConfirm = {
            val target = state.activeTarget ?: resolveTarget()
            coordinator.startMaterialBatches(target, state.batches.indices.toList())
        },
    )
}

@Composable
internal fun MaterialSendConfirmation(chars: Int, batches: Int, host: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    LintiConfirmationSheet(
        "确认发送材料",
        "约 $chars 字\n$batches 批\n服务地址：$host",
        "确认生成",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MaterialQuestionFormContent(
    material: String,
    counts: Map<QuestionType, Int>,
    loading: Boolean,
    batches: List<MaterialBatchStatus>,
    fileError: String?,
    error: AiExplanationError?,
    onMaterial: (String) -> Unit,
    onCount: (QuestionType, Int) -> Unit,
    onPick: () -> Unit,
    onOtherBasis: () -> Unit,
    onSettings: () -> Unit,
    onRetry: (Int) -> Unit,
    onGenerate: () -> Unit,
    canReference: Boolean = true,
    loadingText: String = "",
    onOpenReview: (() -> Unit)? = null,
    destinationSlot: (@Composable () -> Unit)? = null,
    onCountClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val focusManager = LocalFocusManager.current
    val total = counts.values.sum()
    val doneCount = batches.count { it.state == "已完成" }
    val allBatchesDone = !loading && batches.isNotEmpty() && doneCount == batches.size && onOpenReview != null
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("material-form"),
        contentPadding = PaddingValues(
            start = LintiSpacing.md,
            end = LintiSpacing.md,
            top = LintiSpacing.xxs,
            bottom = LintiSpacing.lg,
        ),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        item(key = "material-form-body", contentType = "material_form_body") {
            Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                destinationSlot?.invoke()
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        Text("出题依据", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                        ) {
                            AiPresetPill(
                                label = if (canReference) "主题 / 参照题" else "知识点 / 主题",
                                selected = false,
                                enabled = !loading,
                                onClick = onOtherBasis,
                            )
                            AiPresetPill(
                                label = "从材料出题",
                                selected = true,
                                enabled = !loading,
                                onClick = {},
                            )
                        }
                        OutlinedActionButton(
                            text = "选择文件",
                            icon = Icons.Outlined.UploadFile,
                            onClick = onPick,
                            enabled = !loading,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = material,
                            onValueChange = onMaterial,
                            modifier = Modifier.fillMaxWidth().testTag("material-text"),
                            enabled = !loading,
                            label = { Text("材料文字") },
                            minLines = 3,
                            maxLines = 6,
                            shape = RoundedCornerShape(LintiRadius.lg),
                        )
                        if (fileError != null) {
                            Text(fileError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("题型与数量", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                            StatusPill(
                                text = "共 $total 题",
                                color = if (total > 0) palette.primary else palette.warning,
                                background = if (total > 0) palette.primaryPale else palette.warningSoft,
                            )
                        }
                        AiQuestionCountsGrid(
                            counts = counts,
                            maxPerType = AI_QUESTION_MAX_PER_TYPE,
                            maxTotal = AI_QUESTION_MAX_TOTAL,
                            loading = loading,
                            onCount = onCount,
                            onClamped = onCountClamped,
                        )
                    }
                }
                if (loading) {
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.hairlineStrong,
                        shapeRadius = LintiRadius.lg,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = loadingText.ifBlank { "正在处理中，请稍候…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.primary,
                                modifier = Modifier.weight(1f),
                            )
                            if (onCancel != null) {
                                TextButton(
                                    onClick = onCancel,
                                    modifier = Modifier.testTag("material-cancel"),
                                ) {
                                    Text("取消", color = palette.error)
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    LintiCard(
                        containerColor = palette.errorSoft,
                        borderColor = palette.error.copy(alpha = 0.25f),
                        shapeRadius = LintiRadius.lg,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (error == AiExplanationError.RESPONSE) "返回格式错误" else error.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                            Text(aiErrorDetail(error), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                            if (error.needsSettings || error == AiExplanationError.UNAUTHORIZED) TextButton(onClick = onSettings) { Text("前往设置") }
                        }
                    }
                }
                val canGenerate = !loading && material.isNotBlank() && total in 1..AI_QUESTION_MAX_TOTAL
                if (allBatchesDone) {
                    OutlinedActionButton(
                        text = "重新生成 $total 题",
                        icon = Icons.Outlined.AutoAwesome,
                        enabled = canGenerate,
                        onClick = {
                            focusManager.clearFocus(force = true)
                            onGenerate()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("material-generate"),
                    )
                } else {
                    PrimaryActionButton(
                        text = if (loading) "处理中…" else "生成 $total 题",
                        icon = if (loading) null else Icons.Outlined.AutoAwesome,
                        enabled = canGenerate,
                        onClick = {
                            focusManager.clearFocus(force = true)
                            onGenerate()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("material-generate"),
                    )
                }
            }
        }
        if (batches.isNotEmpty()) {
            item(key = "material-batches-summary", contentType = "material_batches_summary") {
                LintiCard(
                    modifier = Modifier.animateItem(),
                    containerColor = palette.surfaceLow,
                    shapeRadius = LintiRadius.lg,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                        Text(
                            text = "批次进度：$doneCount / ${batches.size} 批已完成",
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = palette.textPrimary,
                        )
                        SimpleProgressBar(
                            progress = doneCount.toFloat() / batches.size,
                            progressColor = palette.primary,
                        )
                        if (allBatchesDone) {
                            PrimaryActionButton(
                                text = "查看待校对题目",
                                onClick = onOpenReview,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        itemsIndexed(
            batches,
            key = { _, batch -> batch.batch.index },
            contentType = { _, _ -> "material_batch_item" },
        ) { index, batch ->
            LintiCard(modifier = Modifier.animateItem(), shapeRadius = LintiRadius.lg) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "第 ${batch.batch.index} 批：${batch.state}",
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        color = palette.textPrimary,
                    )
                    batch.error?.let { reason ->
                        Text(if (reason == AiExplanationError.RESPONSE) "返回格式错误" else reason.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Text(aiErrorDetail(reason), style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                            if (reason.needsSettings || reason == AiExplanationError.UNAUTHORIZED) {
                                TextButton(onClick = onSettings) { Text("前往设置") }
                            }
                            TextButton(enabled = !loading, onClick = { onRetry(index) }) { Text("重试第 ${batch.batch.index} 批") }
                        }
                    }
                }
            }
        }
    }
}
