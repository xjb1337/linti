package com.xjb.linti.ui.screens

import android.util.Log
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.aigeneration.MaterialBatch
import com.xjb.linti.data.aigeneration.MaterialChunks
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.MaterialFileResult
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.CancellationException

data class MaterialBatchStatus(val batch: MaterialBatch, val state: String = "待发送", val error: AiExplanationError? = null)

internal class MaterialQuestionState {
    val material = mutableStateOf("")
    val fileName = mutableStateOf("")
    val counts = mutableStateOf(QuestionType.entries.associateWith { if (it == QuestionType.SINGLE) 5 else 0 })
    val loading = mutableStateOf(false)
    val loadingText = mutableStateOf("")
    val fileError = mutableStateOf<MaterialFileResult.Failed?>(null)
    val ocrConfirm = mutableStateOf<MaterialFileResult.NeedsOcr?>(null)
    val confirm = mutableStateOf(false)
    val host = mutableStateOf("")
    val batches = mutableStateOf<List<MaterialBatchStatus>>(emptyList())
    val config = mutableStateOf<AiExplanationConfig?>(null)
    val generationError = mutableStateOf<AiExplanationError?>(null)
}

@Composable
internal fun MaterialQuestionScreen(
    viewModel: LintiViewModel,
    state: MaterialQuestionState,
    onSettings: () -> Unit,
    onOtherBasis: () -> Unit,
    onGenerateBatch: suspend (MaterialBatch, AiExplanationConfig) -> Unit,
    canReference: Boolean,
    onOpenReview: () -> Unit = {},
    destinationSlot: (@Composable () -> Unit)? = null,
) {
    var material by state.material
    var counts by state.counts
    var loading by state.loading
    var loadingText by state.loadingText
    var fileError by state.fileError
    var ocrConfirm by state.ocrConfirm
    var confirm by state.confirm
    var host by state.host
    var batches by state.batches
    var config by state.config
    var generationError by state.generationError
    val repository = viewModel.aiQuestionRepository
    fun accept(result: MaterialFileResult) {
        when (result) {
            is MaterialFileResult.Text -> { material = result.text; state.fileName.value = result.fileName; batches = emptyList(); config = null; fileError = null; ocrConfirm = null }
            is MaterialFileResult.NeedsOcr -> { material = ""; state.fileName.value = ""; batches = emptyList(); config = null; ocrConfirm = result; fileError = null }
            is MaterialFileResult.Failed -> { material = ""; state.fileName.value = ""; batches = emptyList(); config = null; fileError = result; ocrConfirm = null }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.launchTask {
            loading = true
            loadingText = "正在读取并提取文件文字…"
            try { accept(viewModel.readMaterial(uri)) } finally { loading = false; loadingText = "" }
        }
    }
    fun runBatches(indices: List<Int>) {
        val requestConfig = config ?: return
        if (loading) return
        loading = true
        viewModel.launchTask {
            try {
                for (index in indices) {
                    loadingText = "正在生成第 ${batches[index].batch.index} / ${batches.size} 批题目…"
                    batches = batches.toMutableList().also { it[index] = it[index].copy(state = "生成中", error = null) }
                    try {
                        onGenerateBatch(batches[index].batch, requestConfig)
                        batches = batches.toMutableList().also { it[index] = it[index].copy(state = "已完成") }
                    } catch (e: CancellationException) { throw e }
                    catch (e: AiExplanationException) {
                        batches = batches.toMutableList().also { it[index] = it[index].copy(state = "失败", error = e.reason) }
                    } catch (e: Exception) {
                        Log.w("MaterialQuestionScreen", "Material batch generation failed", e)
                        batches = batches.toMutableList().also { it[index] = it[index].copy(state = "失败", error = AiExplanationError.SERVER) }
                    }
                }
            } finally {
                loading = false
                loadingText = ""
            }
        }
    }
    MaterialQuestionFormContent(
        material = material,
        counts = counts,
        loading = loading,
        batches = batches,
        fileError = fileError?.message,
        error = generationError,
        onMaterial = { material = it; state.fileName.value = ""; batches = emptyList(); config = null },
        onCount = { type, value ->
            val currentTotal = counts.values.sum()
            val currentValue = counts[type] ?: 0
            val maxAllowed = (AI_QUESTION_MAX_TOTAL - (currentTotal - currentValue)).coerceAtLeast(0)
            counts = counts + (type to value.coerceIn(0, maxAllowed))
            batches = emptyList()
            config = null
        },
        onCountClamped = { _, clamped ->
            viewModel.showMessage("常规题型合计最多 $AI_QUESTION_MAX_TOTAL 题，已调整为 $clamped")
        },
        onPick = { launcher.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "application/csv")) },
        onOtherBasis = onOtherBasis,
        onSettings = onSettings,
        onRetry = { index -> runBatches(listOf(index)) },
        onGenerate = {
            try {
                val prepared = repository.materialConfig()
                host = repository.serviceHost(prepared)
                config = prepared
                batches = MaterialChunks.plan(material, counts).map { MaterialBatchStatus(it) }
                generationError = null
                confirm = true
            } catch (e: AiExplanationException) {
                generationError = e.reason
                viewModel.showMessage(e.reason.message)
                if (e.reason == AiExplanationError.NOT_CONFIGURED) onSettings()
            }
        },
        canReference = canReference,
        loadingText = loadingText,
        onOpenReview = onOpenReview,
        destinationSlot = destinationSlot,
    )
    val failedFile = fileError
    if (failedFile?.needsSettings == true) LintiConfirmationSheet(
        "尚未配置 AI 服务", failedFile.message, "前往设置",
        onConfirm = onSettings, onDismiss = { fileError = null },
    )
    if (ocrConfirm != null) LintiConfirmationSheet(
        "使用 AI 识别扫描 PDF？",
        "扫描页将发送至当前配置的 AI 模型提取文字（需支持视觉多模态）；已有文字层页面保留本地提取结果。请求可能产生 Token 费用。", "同意并识别",
        onDismiss = { ocrConfirm = null; viewModel.clearMaterialFile() }, onConfirm = {
            ocrConfirm = null
            viewModel.launchTask {
                loading = true
                loadingText = "正在使用 AI 多模态提取扫描 PDF 文字…"
                try { accept(viewModel.recognizeMaterialPdf()) } finally { loading = false; loadingText = "" }
            }
        },
    )
    if (confirm) MaterialSendConfirmation(
        material.length, batches.size, host, onDismiss = { confirm = false },
        onConfirm = { confirm = false; runBatches(batches.indices.toList()) },
    )
}

@Composable
internal fun MaterialSendConfirmation(chars: Int, batches: Int, host: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    LintiConfirmationSheet(
        "确认发送材料", "约 $chars 字\n$batches 批\n服务地址：$host", "确认生成",
        onConfirm = onConfirm, onDismiss = onDismiss,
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
) {
    val palette = LocalLintiPalette.current
    val total = counts.values.sum()
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("material-form"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "material-form-body") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                destinationSlot?.invoke()
                LintiCard(shapeRadius = 18.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("出题依据", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            shape = RoundedCornerShape(12.dp),
                        )
                        if (fileError != null) {
                            Text(fileError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                LintiCard(shapeRadius = 18.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 16.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = loadingText.ifBlank { "正在处理中，请稍候…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.primary,
                            )
                        }
                    }
                }
                if (error != null) {
                    LintiCard(
                        containerColor = palette.errorSoft,
                        borderColor = palette.error.copy(alpha = 0.25f),
                        shapeRadius = 16.dp,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (error == AiExplanationError.RESPONSE) "返回格式错误" else error.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                            Text(aiErrorDetail(error), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                            if (error.needsSettings || error == AiExplanationError.UNAUTHORIZED) TextButton(onClick = onSettings) { Text("前往设置") }
                        }
                    }
                }
                PrimaryActionButton(
                    text = if (loading) "处理中…" else "生成 $total 题",
                    icon = if (loading) null else Icons.Outlined.AutoAwesome,
                    enabled = !loading && material.isNotBlank() && total in 1..50,
                    onClick = onGenerate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("material-generate"),
                )
            }
        }
        if (batches.isNotEmpty()) {
            item(key = "material-batches-summary") {
                val doneCount = batches.count { it.state == "已完成" }
                LintiCard(containerColor = palette.background, shapeRadius = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "批次进度：$doneCount / ${batches.size} 批已完成",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.textPrimary,
                        )
                        SimpleProgressBar(
                            progress = doneCount.toFloat() / batches.size,
                            progressColor = palette.primary,
                        )
                        if (!loading && doneCount == batches.size && onOpenReview != null) {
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
        items(batches.indices.toList(), key = { batches[it].batch.index }) { index ->
            val batch = batches[index]
            LintiCard(shapeRadius = 14.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("第 ${batch.batch.index} 批：${batch.state}", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                    batch.error?.let { reason ->
                        Text(if (reason == AiExplanationError.RESPONSE) "返回格式错误" else reason.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Text(aiErrorDetail(reason), style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
