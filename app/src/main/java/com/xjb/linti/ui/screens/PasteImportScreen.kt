package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.ui.ImportFailureType
import com.xjb.linti.ui.ImportTaskStatus
import com.xjb.linti.ui.ImportTaskUiState
import com.xjb.linti.ui.ImportTasksUiState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiPressIndication
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal class PasteImportDraftHolder : ViewModel() {
    var rawText by mutableStateOf("")
}

data class PasteTemplateExample(
    val title: String,
    val badge: String,
    val content: String,
)

object PasteImportTemplates {
    val examples: List<PasteTemplateExample> = listOf(
        PasteTemplateExample(
            title = "单选题",
            badge = "单选",
            content = """
                1. 下列关于 HTTP 状态码的说法中，表示「未找到资源」的是？
                A. 200
                B. 302
                C. 404
                D. 500
                答案：C
                解析：404 Not Found 表示服务器找不到请求的资源。
            """.trimIndent(),
        ),
        PasteTemplateExample(
            title = "多选题",
            badge = "多选",
            content = """
                2. （多选题）以下哪些属于面向对象编程的基本特征？
                A. 封装
                B. 继承
                C. 多态
                D. 汇编
                答案：ABC
                解析：面向对象三大基本特征为封装、继承与多态。
            """.trimIndent(),
        ),
        PasteTemplateExample(
            title = "判断题",
            badge = "判断",
            content = """
                3. （判断题）TCP 协议提供面向连接的、可靠的数据传输服务。
                答案：正确
                解析：TCP 通过三次握手建立连接，并提供确认与重传机制。
            """.trimIndent(),
        ),
        PasteTemplateExample(
            title = "填空题",
            badge = "填空",
            content = """
                4. （填空题）我国宪法规定的根本政治制度是______。
                答案：人民代表大会制度
                解析：人民代表大会制度是我国的根本政治制度。
            """.trimIndent(),
        ),
        PasteTemplateExample(
            title = "X型配对题",
            badge = "X型配对",
            content = """
                （5~6题共用备选答案，多选）
                A. 高血压
                B. 糖尿病
                C. 高血脂
                D. 痛风
                E. 肥胖

                5. 以下属于代谢综合征核心组分的有？
                答案：ABCE
                解析：代谢综合征的核心组分包括高血压、高血糖、血脂异常及肥胖。

                6. 与胰岛素抵抗密切相关的疾病包括？
                答案：ABCDE
                解析：以上五种均与胰岛素抵抗密切相关。
            """.trimIndent(),
        ),
    )

    val fullSampleText: String = examples.joinToString("\n\n") { it.content }
}

private val QUESTION_START_LINE_REGEX = Regex(
    """^\s*(?:第\s*[0-9０-９]+\s*题|[(\[（【]\s*[0-9０-９]+\s*[)\]）】]|[0-9０-９]+\s*[.、)）:：])\s*\S+""",
)

fun estimateQuestionCount(rawText: String): Int {
    if (rawText.isBlank()) return 0
    return rawText.lineSequence().count { line ->
        QUESTION_START_LINE_REGEX.containsMatchIn(line)
    }
}

private const val PASTE_ESTIMATE_SYNC_THRESHOLD = 8_000
private const val PASTE_ESTIMATE_DEBOUNCE_MS = 200L

@Composable
fun PasteImportScreen(
    onBack: () -> Unit,
    onStartPasteImport: (String, ImportMethod) -> Unit,
    hasApiKey: Boolean,
    onOpenAiSettings: () -> Unit,
    @Suppress("UNUSED_PARAMETER") isImporting: Boolean = false,
    importTasks: ImportTasksUiState = ImportTasksUiState(),
    onBackgroundTask: (Long) -> Unit = {},
    onCancelTask: (Long) -> Unit = {},
    onRetryTask: (Long) -> Unit = {},
    onDismissTask: (Long) -> Unit = {},
    onCancelAllTasks: () -> Unit = {},
    onClearFailed: () -> Unit = {},
    onOpenQueue: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val clipboard = LocalClipboardManager.current
    // 存入 ViewModel 而非 rememberSaveable Bundle，防止粘贴 >500KB 大文本时旋转/切后台触发 TransactionTooLargeException。
    val draftHolder: PasteImportDraftHolder = viewModel()
    val rawText = draftHolder.rawText
    var method by rememberSaveable { mutableStateOf(ImportMethod.LOCAL_ONLY) }
    var showTemplates by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var clipboardNotice by remember { mutableStateOf<String?>(null) }

    val hasTaskBanner = importTasks.hasInFlight || importTasks.failedTasks.isNotEmpty()
    LaunchedEffect(hasTaskBanner) {
        if (!hasTaskBanner) {
            showQueueSheet = false
        }
    }

    val charCount = rawText.length
    var estimatedCount by remember { mutableIntStateOf(if (rawText.length <= PASTE_ESTIMATE_SYNC_THRESHOLD) estimateQuestionCount(rawText) else 0) }
    LaunchedEffect(rawText) {
        if (rawText.length <= PASTE_ESTIMATE_SYNC_THRESHOLD) {
            estimatedCount = estimateQuestionCount(rawText)
        } else {
            delay(PASTE_ESTIMATE_DEBOUNCE_MS)
            estimatedCount = withContext(Dispatchers.Default) { estimateQuestionCount(rawText) }
        }
    }
    val aiUnavailable = method == ImportMethod.AI_ONLY && !hasApiKey

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "文本粘贴导题",
            onBack = onBack,
            actions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeaderActionPill(
                        label = "粘贴剪贴板",
                        icon = Icons.Outlined.ContentPaste,
                        highlighted = true,
                        modifier = Modifier.testTag("paste-clipboard-btn"),
                        onClick = {
                            val clipText = clipboard.getText()?.text.orEmpty()
                            if (clipText.isBlank()) {
                                clipboardNotice = "剪贴板为空"
                            } else {
                                draftHolder.rawText = clipText
                                clipboardNotice = null
                            }
                        },
                    )
                    HeaderActionPill(
                        label = "格式模板",
                        icon = Icons.Outlined.Description,
                        highlighted = false,
                        modifier = Modifier.testTag("paste-template-btn"),
                        onClick = { showTemplates = true },
                    )
                }
            },
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val topChromeEstimate = 68.dp +
                (if (hasTaskBanner) 84.dp else 0.dp) +
                (if (aiUnavailable) 68.dp else 0.dp)
            val fieldHeight = (maxHeight - topChromeEstimate - 36.dp).coerceAtLeast(180.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasTaskBanner) {
                    PasteImportTasksBanner(
                        importTasks = importTasks,
                        onBackgroundTask = onBackgroundTask,
                        onCancelTask = onCancelTask,
                        onRetryTask = onRetryTask,
                        onDismissTask = onDismissTask,
                        onOpenAiSettings = onOpenAiSettings,
                        onOpenQueue = onOpenQueue ?: { showQueueSheet = true },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LintiFilterChip(
                        selected = method == ImportMethod.LOCAL_ONLY,
                        onClick = { method = ImportMethod.LOCAL_ONLY },
                        label = "本地解析",
                        modifier = Modifier.testTag("paste-method-local"),
                    )
                    LintiFilterChip(
                        selected = method == ImportMethod.AI_ONLY,
                        onClick = { method = ImportMethod.AI_ONLY },
                        label = "AI 解析",
                        modifier = Modifier.testTag("paste-method-ai"),
                    )
                    Spacer(Modifier.weight(1f))
                    if (rawText.isNotEmpty()) {
                        TextButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("paste-clear-btn"),
                        ) {
                            Icon(
                                Icons.Outlined.Clear,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = palette.textSecondary,
                            )
                            Spacer(Modifier.width(2.dp))
                            Text("清空", color = palette.textSecondary)
                        }
                    }
                }

                if (aiUnavailable) {
                    LintiCard(
                        shapeRadius = 12.dp,
                        containerColor = palette.aiSoft,
                        borderColor = palette.aiAccent.copy(alpha = 0.28f),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = palette.aiAccent,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "尚未配置 AI Key",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = onOpenAiSettings,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("paste-open-ai-settings-btn"),
                            ) {
                                Text("去配置", color = palette.aiAccent)
                            }
                        }
                    }
                }
                if (clipboardNotice != null) {
                    Text(
                        text = clipboardNotice.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                    )
                }

                OutlinedTextField(
                    value = rawText,
                    onValueChange = {
                        draftHolder.rawText = it
                        if (clipboardNotice != null) clipboardNotice = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fieldHeight)
                        .testTag("paste-input"),
                    placeholder = {
                        Text(
                            text = "1. 题干内容…\nA. 选项一\nB. 选项二\n答案：A\n解析：可选",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textTertiary,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = palette.surface,
                        unfocusedContainerColor = palette.surface,
                        focusedBorderColor = palette.primary,
                        unfocusedBorderColor = palette.line,
                        cursorColor = palette.primary,
                    ),
                )
                Spacer(Modifier.height(4.dp))
            }
        }

        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
        ) {
            Column {
                ThinDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "$charCount 字",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = if (estimatedCount > 0) "预估约 $estimatedCount 题" else "待识别题号",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (estimatedCount > 0) palette.primary else palette.textTertiary,
                            fontWeight = if (estimatedCount > 0) FontWeight.Medium else FontWeight.Normal,
                            modifier = Modifier.testTag("paste-estimate-label"),
                        )
                        Spacer(Modifier.weight(1f))
                        Icon(
                            imageVector = if (method == ImportMethod.AI_ONLY) Icons.Outlined.AutoAwesome else Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = if (method == ImportMethod.AI_ONLY) palette.aiAccent else palette.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (method == ImportMethod.AI_ONLY) "AI 解析" else "本地规则",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (method == ImportMethod.AI_ONLY) palette.aiAccent else palette.textSecondary,
                        )
                    }
                    if (importTasks.hasInFlight) {
                        Text(
                            text = "后台任务不会中断，新提交将加入导入队列并行处理",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    PrimaryActionButton(
                        text = if (importTasks.hasInFlight) "加入导入队列" else "开始解析",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("paste-submit-btn"),
                        enabled = rawText.isNotBlank() && !aiUnavailable,
                        onClick = { onStartPasteImport(rawText, method) },
                    )
                }
            }
        }
    }

    if (confirmClear) {
        LintiConfirmationSheet(
            title = "清空已粘贴文本？",
            message = "将清空当前输入的 $charCount 字，清空后无法撤销。",
            confirmLabel = "确认清空",
            danger = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                draftHolder.rawText = ""
                clipboardNotice = null
                confirmClear = false
            },
        )
    }

    if (showTemplates) {
        LintiSheet(
            title = "标准格式模板",
            onDismiss = { showTemplates = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PasteImportTemplates.examples.forEach { example ->
                        LintiCard(
                            shapeRadius = 14.dp,
                            containerColor = palette.background,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = example.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = palette.textPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val (badgeFg, badgeBg) = if (example.badge == "X型配对") {
                                        xPairColors(palette)
                                    } else {
                                        palette.primary to palette.primarySoft
                                    }
                                    StatusPill(
                                        text = example.badge,
                                        color = badgeFg,
                                        background = badgeBg,
                                    )
                                }
                                Text(
                                    text = example.content,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = palette.textSecondary,
                                )
                            }
                        }
                    }
                }
                PrimaryActionButton(
                    text = "填入示例体验",
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("paste-fill-sample-btn"),
                    onClick = {
                        draftHolder.rawText = PasteImportTemplates.fullSampleText
                        clipboardNotice = null
                        showTemplates = false
                    },
                )
            }
        }
    }

    if (showQueueSheet && hasTaskBanner) {
        ImportTasksQueueSheet(
            importTasks = importTasks,
            onCancelTask = onCancelTask,
            onRetryTask = onRetryTask,
            onDismissTask = onDismissTask,
            onCancelAll = onCancelAllTasks,
            onClearFailed = onClearFailed,
            onOpenAiSettings = onOpenAiSettings,
            onDismiss = { showQueueSheet = false },
        )
    }
}

@Composable
private fun PasteImportTasksBanner(
    importTasks: ImportTasksUiState,
    onBackgroundTask: (Long) -> Unit,
    onCancelTask: (Long) -> Unit,
    onRetryTask: (Long) -> Unit,
    onDismissTask: (Long) -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val errorOnly = !importTasks.hasInFlight && importTasks.failedTasks.isNotEmpty()
    val accent = if (errorOnly) palette.error else palette.primary
    val container = if (errorOnly) palette.errorSoft else palette.primarySoft
    val foregroundTask = importTasks.foregroundTask
    val singleTask = importTasks.tasks.singleOrNull()
    val singleInFlight = if (importTasks.inFlightCount == 1 && importTasks.failedTasks.isEmpty()) {
        importTasks.tasks.firstOrNull()
    } else {
        null
    }
    val singleFailed = if (errorOnly) importTasks.failedTasks.singleOrNull() else null
    val subtitle = when {
        foregroundTask != null -> "${foregroundTask.fileName} · ${importTaskSubtitle(foregroundTask)}"
        singleTask != null -> "${singleTask.fileName} · ${importTaskSubtitle(singleTask)}"
        else -> null
    }
    val compactBtnPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)

    LintiCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("paste-tasks-banner"),
        shapeRadius = 14.dp,
        containerColor = container,
        borderColor = accent.copy(alpha = 0.28f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (errorOnly) {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = accent,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = importTasks.summaryText.ifBlank { "导入任务" },
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                when {
                    importTasks.tasks.size > 1 -> {
                        TextButton(
                            onClick = onOpenQueue,
                            contentPadding = compactBtnPadding,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("paste-open-queue-btn"),
                        ) {
                            Text("查看队列", color = accent, maxLines = 1)
                        }
                    }
                    singleInFlight != null && foregroundTask == null -> {
                        TextButton(
                            onClick = { onCancelTask(singleInFlight.taskId) },
                            contentPadding = compactBtnPadding,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("paste-cancel-task-btn"),
                        ) {
                            Text("取消", color = palette.error, maxLines = 1)
                        }
                    }
                }
            }
            if (singleFailed != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (singleFailed.failureType == ImportFailureType.AI_SETTINGS) {
                        TextButton(
                            onClick = onOpenAiSettings,
                            contentPadding = compactBtnPadding,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("paste-banner-ai-settings-btn"),
                        ) {
                            Text("前往 AI 设置", color = palette.aiAccent, maxLines = 1)
                        }
                    } else if (singleFailed.canRetryFile) {
                        TextButton(
                            onClick = { onRetryTask(singleFailed.taskId) },
                            contentPadding = compactBtnPadding,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("paste-retry-task-btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = null,
                                tint = palette.primary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(2.dp))
                            Text("重试", color = palette.primary, maxLines = 1)
                        }
                    }
                    TextButton(
                        onClick = { onDismissTask(singleFailed.taskId) },
                        contentPadding = compactBtnPadding,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("paste-dismiss-task-btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else if (foregroundTask != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { onBackgroundTask(foregroundTask.taskId) },
                        contentPadding = compactBtnPadding,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("paste-bg-task-btn"),
                    ) {
                        Text("后台继续", color = palette.primary, maxLines = 1)
                    }
                    TextButton(
                        onClick = { onCancelTask(foregroundTask.taskId) },
                        contentPadding = compactBtnPadding,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("paste-cancel-task-btn"),
                    ) {
                        Text("取消", color = palette.error, maxLines = 1)
                    }
                }
            }
        }
    }
}

private fun importTaskSubtitle(task: ImportTaskUiState): String = when (task.status) {
    ImportTaskStatus.FAILED -> task.error?.takeIf { it.isNotBlank() } ?: "导入失败"
    ImportTaskStatus.QUEUED -> task.progressText.ifBlank {
        if (task.queuePosition > 0) "排队中（第 ${task.queuePosition} 位）" else "排队等待中…"
    }
    ImportTaskStatus.RUNNING -> task.progressText.ifBlank { "正在解析…" }
}

@Composable
private fun HeaderActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LintiPressIndication.Button,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (highlighted) palette.primarySoft else palette.surface)
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) palette.primary else palette.textPrimary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (highlighted) palette.primary else palette.textPrimary,
                maxLines = 1,
            )
        }
    }
}
