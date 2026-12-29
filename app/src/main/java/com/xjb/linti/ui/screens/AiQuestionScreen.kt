package com.xjb.linti.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.aigeneration.AiDraftFields
import com.xjb.linti.data.aigeneration.AiDraftGroupReference
import com.xjb.linti.data.aigeneration.AiDraftValidator
import com.xjb.linti.data.aigeneration.AiGenerationProgress
import com.xjb.linti.data.aigeneration.AiQuestionBatchPlanner
import com.xjb.linti.data.aigeneration.AiQuestionDraft
import com.xjb.linti.data.aigeneration.AiQuestionDraftIssue
import com.xjb.linti.data.aigeneration.AiQuestionTarget
import com.xjb.linti.data.aigeneration.OpenAiQuestionClient
import com.xjb.linti.data.aigeneration.isSharedOptions
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EditableNumberStepper
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import java.time.LocalDate

internal const val AI_QUESTION_MAX_PER_TYPE = AiQuestionBatchPlanner.MAX_TOTAL_NORMAL
internal const val AI_QUESTION_MAX_TOTAL = AiQuestionBatchPlanner.MAX_TOTAL_NORMAL
internal const val AI_QUESTION_MAX_XPAIR_GROUPS = AiQuestionBatchPlanner.MAX_TOTAL_XPAIR_GROUPS
internal const val AI_QUESTION_MAX_ESTIMATED_TOTAL = OpenAiQuestionClient.MAX_ESTIMATED_QUESTIONS_WITH_XPAIR

internal fun defaultAiQuestionCounts(): Map<QuestionType, Int> =
    QuestionType.entries.associateWith { if (it == QuestionType.SINGLE) 5 else 0 }

private data class AiCountPreset(
    val id: String,
    val label: String,
    val counts: Map<QuestionType, Int>,
    val xPairGroups: Int = 0,
)

private val AI_COUNT_PRESETS = listOf(
    AiCountPreset(
        id = "single5",
        label = "单选 5",
        counts = mapOf(
            QuestionType.SINGLE to 5,
            QuestionType.MULTI to 0,
            QuestionType.JUDGE to 0,
            QuestionType.FILL to 0,
            QuestionType.ESSAY to 0,
        ),
    ),
    AiCountPreset(
        id = "objective5",
        label = "单+多+判",
        counts = mapOf(
            QuestionType.SINGLE to 2,
            QuestionType.MULTI to 2,
            QuestionType.JUDGE to 1,
            QuestionType.FILL to 0,
            QuestionType.ESSAY to 0,
        ),
    ),
    AiCountPreset(
        id = "all5",
        label = "全题型 5",
        counts = mapOf(
            QuestionType.SINGLE to 1,
            QuestionType.MULTI to 1,
            QuestionType.JUDGE to 1,
            QuestionType.FILL to 1,
            QuestionType.ESSAY to 1,
        ),
    ),
    AiCountPreset(
        id = "xpair2",
        label = "配对 2 组",
        counts = mapOf(
            QuestionType.SINGLE to 0,
            QuestionType.MULTI to 0,
            QuestionType.JUDGE to 0,
            QuestionType.FILL to 0,
            QuestionType.ESSAY to 0,
        ),
        xPairGroups = 2,
    ),
)

private val AiCountsSaver: Saver<Map<QuestionType, Int>, List<Int>> = Saver(
    save = { map -> QuestionType.entries.map { map[it] ?: 0 } },
    restore = { list -> QuestionType.entries.mapIndexed { idx, type -> type to (list.getOrNull(idx) ?: 0) }.toMap() },
)

internal fun formatQuestionCountsSummary(counts: Map<QuestionType, Int>, xPairGroups: Int = 0): String =
    buildList {
        QuestionType.entries.forEach { type ->
            val n = counts[type] ?: 0
            if (n > 0) add("${type.label} $n")
        }
        if (xPairGroups > 0) add("X型配对 ${xPairGroups}组")
    }.joinToString(" · ")

@Composable
fun AiQuestionScreen(viewModel: LintiViewModel, bankId: Long?, onBack: () -> Unit, onSettings: () -> Unit) {
    val repository = viewModel.aiQuestionRepository
    val coordinator = viewModel.aiQuestionCoordinator
    val genState by coordinator.generationState.collectAsStateWithLifecycle()
    val materialState by coordinator.materialState.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    var selectedBankId by rememberSaveable(bankId) { mutableStateOf(bankId) }
    var newBankId by rememberSaveable(bankId) { mutableStateOf<Long?>(null) }
    var createdName by rememberSaveable(bankId) { mutableStateOf("") }
    var editedName by rememberSaveable(bankId) { mutableStateOf<String?>(null) }
    val fallbackName = rememberSaveable { "AI 出题 ${LocalDate.now()}" }
    val activeBankId = selectedBankId ?: newBankId
    val questions by remember(activeBankId) { activeBankId?.let(viewModel::questionsForBank) ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val draftState by coordinator.draftState.collectAsStateWithLifecycle()
    LaunchedEffect(activeBankId) { coordinator.observeDrafts(activeBankId) }
    val drafts = draftState.drafts
    var review by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AiQuestionDraft?>(null) }
    var topicMode by rememberSaveable { mutableStateOf(true) }
    var materialMode by rememberSaveable { mutableStateOf(false) }
    var topic by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var counts by rememberSaveable(stateSaver = AiCountsSaver) { mutableStateOf(defaultAiQuestionCounts()) }
    var xPairGroups by rememberSaveable { mutableIntStateOf(0) }
    val loading = genState.loading
    val progress = genState.progress
    val error = genState.error
    val errorDetail = genState.errorDetail
    val pendingCompletion = genState.pendingCompletion
    var confirmLargeBatch by remember { mutableStateOf(false) }
    val defaultName = defaultAiBankName(topic, materialState.material, materialState.fileName, materialMode, fallbackName)
    val requestedName = editedName?.takeIf { it.isNotBlank() } ?: defaultName
    val canReference = selectedBankId != null
    fun destination(): AiQuestionTarget = (selectedBankId ?: newBankId)?.let { AiQuestionTarget.Existing(it) } ?: AiQuestionTarget.New(requestedName)
    fun startGeneration() {
        coordinator.startGeneration(
            target = destination(),
            topic = if (topicMode) topic else null,
            referenceIds = if (topicMode) emptyList() else selected.toList(),
            counts = counts,
            xPairGroupCount = xPairGroups,
        )
    }
    LaunchedEffect(pendingCompletion?.id) {
        val event = pendingCompletion ?: return@LaunchedEffect
        if (bankId == null && event.createdBankId != null) {
            newBankId = event.createdBankId
            createdName = event.createdBankName
        }
        event.message?.let(viewModel::showMessage)
        if (event.openReview) review = true
        coordinator.consumeCompletion(event.id)
        if (event.openSettings) onSettings()
    }
    LaunchedEffect(materialState.createdBankId) {
        val createdId = materialState.createdBankId ?: return@LaunchedEffect
        if (bankId == null && selectedBankId == null && newBankId == null) {
            newBankId = createdId
            createdName = materialState.createdBankName
        }
    }
    val goBack = { if (editing != null) editing = null else if (review) review = false else if (materialMode) materialMode = false else onBack() }
    BackHandler { goBack() }

    if (confirmLargeBatch) {
        val plannedBatches = remember(counts, xPairGroups) {
            runCatching { AiQuestionBatchPlanner.plan(counts, xPairGroups).size }.getOrDefault(0)
        }
        LintiConfirmationSheet(
            title = "分批生成确认",
            message = "将分 $plannedBatches 批生成，已生成的草稿会自动保留。",
            confirmLabel = "开始生成",
            onDismiss = { confirmLargeBatch = false },
            onConfirm = {
                confirmLargeBatch = false
                startGeneration()
            },
        )
    }

    val destinationCard: @Composable () -> Unit = {
        AiDestinationContent(
            bankName = selectedBankId?.let { id -> banks.firstOrNull { it.id == id }?.name ?: "题库" } ?: "新建题库",
            isNew = selectedBankId == null,
            newName = if (newBankId == null) editedName ?: defaultName else createdName,
            editable = bankId == null && newBankId == null,
            locked = bankId != null,
            enabled = !loading && !materialState.loading,
            onName = { editedName = it },
            banks = banks.map { it.id to it.name },
            selectedBankId = selectedBankId,
            onSelect = { id -> selectedBankId = id; selected = emptySet(); if (id == null) topicMode = true },
        )
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = LintiSpacing.md),
            title = if (editing != null) "编辑草稿" else if (review) "待校对" else "AI 出题",
            onBack = goBack,
            actions = {
                if (editing == null) {
                    TextButton(onClick = { review = !review }) {
                        Text(
                            if (review) "出题" else "待校对 (${drafts.size})",
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            },
        )
        when {
            editing != null -> {
                val targetEditing = editing!!
                AiDraftEditContent(targetEditing, onSave = { fields ->
                    viewModel.launchTask {
                        try {
                            repository.update(targetEditing.id, fields)
                            if (editing?.id == targetEditing.id) editing = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            viewModel.showMessage(e.message?.takeIf { it.isNotBlank() } ?: "保存失败")
                        }
                    }
                })
            }
            review -> AiDraftListContent(
                drafts = drafts,
                invalidDrafts = draftState.invalid,
                loading = draftState.loading,
                loadError = draftState.loadError,
                onRetry = coordinator::retryDrafts,
                onDiscardInvalid = { id ->
                    viewModel.launchTask {
                        try {
                            repository.discard(id)
                            viewModel.showMessage("已删除损坏草稿 #$id")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            viewModel.showMessage(e.message?.takeIf { it.isNotBlank() } ?: "删除失败，请重试")
                        }
                    }
                },
                onEdit = { editing = it },
                onApprove = { draft ->
                    viewModel.launchTask {
                        try {
                            repository.approve(draft.id)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            viewModel.showMessage(e.message?.takeIf { it.isNotBlank() } ?: "请先修正草稿问题")
                        }
                    }
                },
                onDiscard = { draft -> viewModel.launchTask { repository.discard(draft.id) } },
                onApproveAll = {
                    val approvableIds = selectApprovableDraftIds(drafts, draftState.invalid)
                    if (approvableIds.isEmpty()) {
                        viewModel.showMessage("当前没有可整组通过的题目（含问题的配对组已拦截）")
                        return@AiDraftListContent
                    }
                    val skippedGroupCount = drafts
                        .filter { it.fields.isSharedOptions && !it.fields.draftGroupKey.isNullOrBlank() && it.problems.isNotEmpty() }
                        .map { it.bankId to it.fields.draftGroupKey!!.trim() }
                        .distinct()
                        .size
                    viewModel.launchTask {
                        try {
                            repository.approveAll(approvableIds)
                            if (skippedGroupCount > 0) {
                                viewModel.showMessage("已跳过 $skippedGroupCount 个含问题的配对组，其余题目已入库")
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            viewModel.showMessage(e.message?.takeIf { it.isNotBlank() } ?: "通过失败，请重试")
                        }
                    }
                },
                onApproveGroup = { groupKey ->
                    val targetBankId = activeBankId ?: return@AiDraftListContent
                    viewModel.launchTask {
                        try {
                            repository.approveGroup(targetBankId, groupKey)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            viewModel.showMessage(e.message?.takeIf { it.isNotBlank() } ?: "请先修正同组草稿问题")
                        }
                    }
                },
            )
            materialMode -> MaterialQuestionScreen(
                viewModel = viewModel,
                onSettings = onSettings,
                onOtherBasis = { materialMode = false },
                resolveTarget = ::destination,
                canReference = canReference,
                onOpenReview = { review = true },
                destinationSlot = destinationCard,
            )
            else -> AiQuestionFormContent(
                topicMode = topicMode,
                topic = topic,
                selected = selected,
                counts = counts,
                questions = questions,
                loading = loading || materialState.loading,
                error = error,
                progress = progress,
                onTopicMode = { topicMode = it },
                onTopic = { topic = it },
                onSelected = { selected = it },
                onCount = { type, value ->
                    val currentTotal = counts.values.sum()
                    val currentValue = counts[type] ?: 0
                    val maxAllowed = (AI_QUESTION_MAX_TOTAL - (currentTotal - currentValue)).coerceAtLeast(0)
                    counts = counts + (type to value.coerceIn(0, maxAllowed))
                },
                onCountClamped = { _, clamped ->
                    viewModel.showMessage("常规题型合计最多 $AI_QUESTION_MAX_TOTAL 题，已调整为 $clamped")
                },
                onApplyCounts = { preset -> counts = preset },
                xPairGroups = xPairGroups,
                onXPairGroups = { next ->
                    xPairGroups = next.coerceIn(0, AI_QUESTION_MAX_XPAIR_GROUPS)
                },
                onXPairClamped = { _, clamped ->
                    viewModel.showMessage("X 型配对最多 $AI_QUESTION_MAX_XPAIR_GROUPS 组，已调整为 $clamped")
                },
                onApplyPreset = { presetCounts, presetGroups ->
                    counts = presetCounts
                    xPairGroups = presetGroups
                },
                onSettings = onSettings,
                onGenerate = {
                    if (AiQuestionBatchPlanner.requiresConfirmation(counts, xPairGroups)) {
                        confirmLargeBatch = true
                    } else {
                        startGeneration()
                    }
                },
                onCancel = if (loading) coordinator::cancelGeneration else if (materialState.loading) coordinator::cancelMaterialTask else null,
                onMaterial = { materialMode = true },
                canReference = canReference,
                referenceLabel = if (bankId == null) "参考已有题目" else "参照题目",
                errorDetail = errorDetail,
                destinationSlot = destinationCard,
            )
        }
    }
}

internal fun defaultAiBankName(topic: String, material: String, fileName: String, materialMode: Boolean, fallback: String): String {
    if (!materialMode) return topic.lineSequence().map { it.trim() }.firstOrNull { it.isNotBlank() }.orEmpty().take(40).ifBlank { fallback }
    if (fileName.isNotBlank()) return fileName.trim()
    val lines = material.lines().map { it.trim() }.filter { it.isNotBlank() }
    val heading = lines.firstOrNull { it.startsWith("#") || it.matches(Regex("^第.{1,12}[章节篇部].*")) }
    return (heading ?: lines.firstOrNull()).orEmpty().removePrefix("#").trimStart('#', ' ').take(40).ifBlank { fallback }
}

@Composable
internal fun AiDestinationContent(
    bankName: String,
    isNew: Boolean,
    newName: String,
    editable: Boolean,
    locked: Boolean,
    enabled: Boolean,
    onName: (String) -> Unit,
    banks: List<Pair<Long, String>>,
    selectedBankId: Long?,
    onSelect: (Long?) -> Unit,
) {
    val palette = LocalLintiPalette.current
    var showSheet by remember { mutableStateOf(false) }
    LintiCard(shapeRadius = LintiRadius.lg, borderColor = palette.hairlineStrong) {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
            ) {
                Text("存到", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                if (locked) {
                    Text(
                        text = bankName,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    OutlinedActionButton(
                        text = bankName,
                        onClick = { showSheet = true },
                        modifier = Modifier.weight(1f).testTag("ai-destination"),
                        enabled = enabled,
                        icon = Icons.Outlined.ExpandMore,
                        contentPadding = PaddingValues(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs),
                    )
                }
            }
            if (isNew) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = onName,
                    modifier = Modifier.fillMaxWidth().testTag("ai-bank-name"),
                    enabled = editable && enabled,
                    label = { Text("题库名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(LintiRadius.lg),
                )
            }
        }
    }
    if (showSheet) {
        LintiChoiceSheet(
            title = "存到",
            values = listOf(null) + banks.map { it.first },
            selected = selectedBankId,
            label = { id -> if (id == null) "新建题库" else banks.firstOrNull { it.first == id }?.second ?: "题库" },
            onSelect = onSelect,
            onDismiss = { showSheet = false },
        )
    }
}

internal fun aiErrorDetail(error: AiExplanationError): String = when (error) {
    AiExplanationError.NOT_CONFIGURED -> "请先在「AI 服务」设置中填写并保存 API Key"
    AiExplanationError.INVALID_CONFIGURATION -> "请检查 AI 接口地址与 API Key 格式是否正确"
    AiExplanationError.HTTPS_REQUIRED -> "AI 接口地址必须使用 HTTPS"
    AiExplanationError.UNAUTHORIZED -> "API Key 无效、已过期或无访问权限，请前往设置核对"
    AiExplanationError.TIMEOUT -> "请求等待超时，可减少单次生成题数或调低思考强度后重试"
    AiExplanationError.NETWORK -> "网络连接失败，请检查网络环境后重试"
    AiExplanationError.RESPONSE -> "AI 未按预期 JSON 格式返回或题数不符，可点击生成重试"
    AiExplanationError.SERVER -> "AI 服务端异常或受限（如余额不足、请求频繁），请稍后重试"
    AiExplanationError.QUESTION_MISSING -> "所选参照题目不存在"
}

@Composable
internal fun AiQuestionCountsGrid(
    counts: Map<QuestionType, Int>,
    maxPerType: Int,
    maxTotal: Int,
    loading: Boolean,
    onCount: (QuestionType, Int) -> Unit,
    onClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
) {
    val totalCount = counts.values.sum()
    val rows = remember { QuestionType.entries.chunked(2) }
    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
        rows.forEach { rowTypes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
            ) {
                rowTypes.forEach { type ->
                    val value = counts[type] ?: 0
                    val remainingForType = minOf(maxPerType, (maxTotal - (totalCount - value)).coerceAtLeast(0))
                    AiQuestionCountCell(
                        type = type,
                        count = value,
                        maxAllowed = remainingForType,
                        enabled = !loading,
                        onCount = { onCount(type, it) },
                        onClamped = onClamped,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowTypes.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AiQuestionCountCell(
    type: QuestionType,
    count: Int,
    maxAllowed: Int,
    enabled: Boolean,
    onCount: (Int) -> Unit,
    onClamped: ((requested: Int, clamped: Int) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val active = count > 0
    val shape = RoundedCornerShape(LintiRadius.lg)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (active) palette.primarySoft.copy(alpha = 0.72f) else palette.surfaceContainer)
            .border(
                LintiBorders.hairline,
                if (active) palette.primary.copy(alpha = 0.35f) else palette.line,
                shape,
            )
            .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = type.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) palette.textPrimary else palette.textSecondary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        EditableNumberStepper(
            value = count,
            min = 0,
            max = maxAllowed,
            enabled = enabled,
            active = active,
            activeColor = palette.primary,
            onValueChange = onCount,
            onClamped = onClamped,
            decrementDescription = "减少${type.label}",
            incrementDescription = "增加${type.label}",
            minusTag = "ai-count-minus-${type.name}",
            valueTag = "ai-count-value-${type.name}",
            plusTag = "ai-count-plus-${type.name}",
            buttonSize = 26.dp,
            minValueWidth = 26.dp,
            maxValueWidth = 42.dp,
        )
    }
}

@Composable
internal fun AiPresetPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val selectedBg = if (isDark) palette.primarySoft else palette.heroContainer
    val selectedFg = if (isDark) palette.primary else palette.onHeroContainer
    val shape = RoundedCornerShape(LintiRadius.pill)
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(if (selected) selectedBg else palette.surfaceContainer)
                .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) selectedFg else palette.textSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AiXPairGroupStepper(
    groupCount: Int,
    loading: Boolean,
    onGroupCount: (Int) -> Unit,
    onClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val (xPairFg, xPairBg) = xPairColors(palette)
    val active = groupCount > 0
    val shape = RoundedCornerShape(LintiRadius.lg)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (active) xPairBg else palette.surfaceContainer)
            .border(LintiBorders.hairline, if (active) palette.xPairBorder else palette.line, shape)
            .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "X型配对（组）",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) xPairFg else palette.textSecondary,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        EditableNumberStepper(
            value = groupCount,
            min = 0,
            max = AI_QUESTION_MAX_XPAIR_GROUPS,
            enabled = !loading,
            active = active,
            activeColor = xPairFg,
            onValueChange = onGroupCount,
            onClamped = onClamped,
            decrementDescription = "减少X型配对组数",
            incrementDescription = "增加X型配对组数",
            minusTag = "ai-xpair-minus",
            valueTag = "ai-xpair-value",
            plusTag = "ai-xpair-plus",
            buttonSize = 26.dp,
            minValueWidth = 26.dp,
            maxValueWidth = 42.dp,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiQuestionFormContent(
    topicMode: Boolean,
    topic: String,
    selected: Set<Long>,
    counts: Map<QuestionType, Int>,
    questions: List<Question>,
    loading: Boolean,
    error: AiExplanationError?,
    onTopicMode: (Boolean) -> Unit,
    onTopic: (String) -> Unit,
    onSelected: (Set<Long>) -> Unit,
    onCount: (QuestionType, Int) -> Unit,
    onApplyCounts: (Map<QuestionType, Int>) -> Unit,
    onSettings: () -> Unit,
    onGenerate: () -> Unit,
    onMaterial: (() -> Unit)? = null,
    canReference: Boolean = true,
    referenceLabel: String = "参照题目",
    errorDetail: String? = null,
    destinationSlot: (@Composable () -> Unit)? = null,
    xPairGroups: Int = 0,
    onXPairGroups: (Int) -> Unit = {},
    onApplyPreset: ((Map<QuestionType, Int>, Int) -> Unit)? = null,
    progress: AiGenerationProgress? = null,
    onCountClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
    onXPairClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val focusManager = LocalFocusManager.current
    var search by remember { mutableStateOf("") }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    val normalCount = counts.values.sum()
    val estimatedTotal = normalCount + xPairGroups * 3
    val hasSelection = normalCount > 0 || xPairGroups > 0
    val withinLimit = normalCount <= AI_QUESTION_MAX_TOTAL && xPairGroups <= AI_QUESTION_MAX_XPAIR_GROUPS
    val batchCount = remember(counts, xPairGroups) {
        if (hasSelection && withinLimit) runCatching { AiQuestionBatchPlanner.plan(counts, xPairGroups).size }.getOrDefault(0) else 0
    }
    val countsSummary = remember(counts, xPairGroups) { formatQuestionCountsSummary(counts, xPairGroups) }

    LaunchedEffect(loading) {
        elapsedSeconds = 0
        while (loading) {
            delay(1_000L)
            elapsedSeconds++
        }
    }

    val filtered = remember(questions, search) {
        questions.filter { search.isBlank() || it.stem.contains(search, ignoreCase = true) }
    }
    val canSubmit = !loading && hasSelection && withinLimit &&
        if (topicMode) topic.isNotBlank() else selected.size in 1..5

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("ai-form"),
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LintiSpacing.xxs,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            if (destinationSlot != null) {
                item(key = "ai-destination-card", contentType = "ai_destination") {
                    Box(Modifier.animateItem()) { destinationSlot.invoke() }
                }
            }
            item(key = "ai-source-card", contentType = "ai_source") {
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                        Text("出题依据", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                        ) {
                            AiPresetPill(
                                label = "知识点 / 主题",
                                selected = topicMode,
                                enabled = !loading,
                                onClick = { onTopicMode(true) },
                            )
                            if (canReference) {
                                AiPresetPill(
                                    label = referenceLabel,
                                    selected = !topicMode,
                                    enabled = !loading,
                                    onClick = { onTopicMode(false) },
                                )
                            }
                            if (onMaterial != null) {
                                AiPresetPill(
                                    label = "从材料出题",
                                    selected = false,
                                    enabled = !loading,
                                    onClick = onMaterial,
                                )
                            }
                        }
                        if (topicMode) {
                            OutlinedTextField(
                                value = topic,
                                onValueChange = onTopic,
                                modifier = Modifier.fillMaxWidth().testTag("ai-topic"),
                                enabled = !loading,
                                label = { Text("知识点 / 主题") },
                                placeholder = { Text("例如：HTTP 与 TCP 核心考点") },
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(LintiRadius.lg),
                            )
                        } else {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !loading,
                                label = { Text("搜索题目") },
                                singleLine = true,
                                shape = RoundedCornerShape(LintiRadius.lg),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "已选 ${selected.size} / 5",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = if (selected.isNotEmpty()) palette.primary else palette.textSecondary,
                                )
                                if (selected.isNotEmpty()) {
                                    TextButton(
                                        onClick = { onSelected(emptySet()) },
                                        enabled = !loading,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("清空")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!topicMode) {
                if (filtered.isEmpty()) {
                    item(key = "ai-ref-empty", contentType = "ai_ref_empty") {
                        Text(
                            text = if (questions.isEmpty()) "当前题库暂无可参照题目" else "未找到匹配的题目",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    items(
                        items = filtered.take(80),
                        key = { "ai-ref-${it.id}" },
                        contentType = { "ai_ref_question" },
                    ) { question ->
                        val checked = question.id in selected
                        val enabled = !loading && (checked || selected.size < 5)
                        val toggle = { onSelected(if (checked) selected - question.id else selected + question.id) }
                        Row(
                            modifier = Modifier
                                .animateItem()
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(LintiRadius.lg))
                                .background(if (checked) palette.primaryPale else palette.surface)
                                .border(
                                    LintiBorders.hairline,
                                    if (checked) palette.primary.copy(alpha = 0.35f) else palette.line.copy(alpha = 0.65f),
                                    RoundedCornerShape(LintiRadius.lg),
                                )
                                .toggleable(
                                    value = checked,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    onValueChange = { toggle() },
                                )
                                .padding(horizontal = LintiSpacing.xs, vertical = LintiSpacing.xxs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                        ) {
                            Checkbox(checked = checked, enabled = enabled, onCheckedChange = null)
                            Text(
                                text = question.stem,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (filtered.size > 80) {
                        item(key = "ai-ref-more", contentType = "ai_ref_more") {
                            Text(
                                text = "仅显示前 80 题 · 共 ${filtered.size} 题",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = palette.textTertiary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
            item(key = "ai-counts-card", contentType = "ai_counts") {
                LintiCard(shapeRadius = LintiRadius.lg) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "题型与数量",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                            )
                            StatusPill(
                                text = when {
                                    xPairGroups > 0 && batchCount > 1 -> "预计 $estimatedTotal 题 · $batchCount 批"
                                    xPairGroups > 0 -> "预计 $estimatedTotal 题"
                                    batchCount > 1 -> "共 $normalCount 题 · $batchCount 批"
                                    else -> "共 $normalCount 题"
                                },
                                color = if (hasSelection && withinLimit) palette.primary else palette.warning,
                                background = if (hasSelection && withinLimit) palette.primaryPale else palette.warningSoft,
                            )
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                        ) {
                            AI_COUNT_PRESETS.forEach { preset ->
                                val isMatched = xPairGroups == preset.xPairGroups &&
                                    QuestionType.entries.all { (counts[it] ?: 0) == (preset.counts[it] ?: 0) }
                                AiPresetPill(
                                    label = preset.label,
                                    selected = isMatched,
                                    enabled = !loading,
                                    onClick = {
                                        if (onApplyPreset != null) {
                                            onApplyPreset(preset.counts, preset.xPairGroups)
                                        } else {
                                            onApplyCounts(preset.counts)
                                            onXPairGroups(preset.xPairGroups)
                                        }
                                    },
                                    modifier = Modifier.testTag("ai-preset-${preset.id}"),
                                )
                            }
                        }
                        AiQuestionCountsGrid(
                            counts = counts,
                            maxPerType = AI_QUESTION_MAX_PER_TYPE,
                            maxTotal = AI_QUESTION_MAX_TOTAL,
                            loading = loading,
                            onCount = onCount,
                            onClamped = onCountClamped,
                        )
                        AiXPairGroupStepper(
                            groupCount = xPairGroups,
                            loading = loading,
                            onGroupCount = onXPairGroups,
                            onClamped = onXPairClamped,
                        )
                    }
                }
            }
        if (loading) {
            item(key = "ai-loading-card", contentType = "ai_loading") {
                LintiCard(
                    modifier = Modifier.animateItem(),
                    containerColor = palette.primaryPale,
                    borderColor = palette.hairlineStrong,
                    shapeRadius = LintiRadius.lg,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            text = if (progress != null && progress.totalBatches > 1) {
                                "正在生成第 ${progress.currentBatch} / ${progress.totalBatches} 批 · 已保存 ${progress.savedCount} 题 · ${elapsedSeconds}s…"
                            } else {
                                "正在生成（$countsSummary）· ${elapsedSeconds}s…"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            color = palette.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (onCancel != null) {
                            TextButton(
                                onClick = onCancel,
                                modifier = Modifier.testTag("ai-cancel"),
                            ) {
                                Text("取消", color = palette.error)
                            }
                        }
                    }
                }
            }
        }
        if (error != null || !errorDetail.isNullOrBlank()) {
            item(key = "ai-error-card", contentType = "ai_error") {
                LintiCard(
                    modifier = Modifier.animateItem(),
                    containerColor = palette.errorSoft,
                    borderColor = palette.error.copy(alpha = 0.25f),
                    shapeRadius = LintiRadius.lg,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (error != null) {
                            Text(
                                text = if (error == AiExplanationError.RESPONSE) "返回格式错误" else error.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        val detail = errorDetail ?: error?.let(::aiErrorDetail)
                        if (!detail.isNullOrBlank()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                        if (error?.needsSettings == true || error == AiExplanationError.UNAUTHORIZED) {
                            TextButton(onClick = onSettings) { Text("前往设置") }
                        }
                    }
                }
            }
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
                        .padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.sm),
                ) {
                    PrimaryActionButton(
                        text = when {
                            loading && progress != null && progress.totalBatches > 1 ->
                                "生成中（${progress.currentBatch}/${progress.totalBatches} 批）…"
                            loading -> "生成中…"
                            !hasSelection -> "请选择至少 1 题"
                            !withinLimit -> "超出上限（常规 ≤$AI_QUESTION_MAX_TOTAL 题 / 配对 ≤$AI_QUESTION_MAX_XPAIR_GROUPS 组）"
                            xPairGroups > 0 && normalCount == 0 -> "生成 $xPairGroups 组配对"
                            xPairGroups > 0 -> "生成 $normalCount 题 + $xPairGroups 组配对"
                            else -> "生成 $normalCount 题"
                        },
                        icon = if (loading) null else Icons.Outlined.AutoAwesome,
                        enabled = canSubmit,
                        onClick = {
                            focusManager.clearFocus(force = true)
                            onGenerate()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("ai-generate"),
                    )
                }
            }
        }
    }
}

internal fun selectApprovableDraftIds(
    drafts: List<AiQuestionDraft>,
    invalid: List<AiQuestionDraftIssue> = emptyList(),
): List<Long> {
    val invalidCachedGroups = invalid
        .filter { it.bankId != 0L }
        .mapNotNull { issue ->
            (issue.groupReference as? AiDraftGroupReference.SharedOptions)?.let { issue.bankId to it.key }
        }
        .toSet()
    val uncertainInvalidBanks = invalid
        .filter { it.groupReference == AiDraftGroupReference.Unknown }
        .map { it.bankId }
        .toSet()
    val invalidGroupKeys = drafts
        .filter { it.fields.isSharedOptions && !it.fields.draftGroupKey.isNullOrBlank() && it.problems.isNotEmpty() }
        .map { it.bankId to it.fields.draftGroupKey!!.trim() }
        .toSet()
    return drafts
        .filter { draft ->
            if (draft.problems.isNotEmpty()) return@filter false
            val key = draft.fields.draftGroupKey?.trim()
            if (
                draft.fields.isSharedOptions && !key.isNullOrEmpty() &&
                ((draft.bankId to key) in invalidGroupKeys ||
                    (draft.bankId to key) in invalidCachedGroups ||
                    draft.bankId in uncertainInvalidBanks)
            ) {
                return@filter false
            }
            true
        }
        .map { it.id }
}

@Composable
internal fun AiDraftListContent(
    drafts: List<AiQuestionDraft>,
    onEdit: (AiQuestionDraft) -> Unit,
    onApprove: (AiQuestionDraft) -> Unit,
    onDiscard: (AiQuestionDraft) -> Unit,
    onApproveAll: () -> Unit,
    onApproveGroup: ((String) -> Unit)? = null,
    invalidDrafts: List<AiQuestionDraftIssue> = emptyList(),
    loading: Boolean = false,
    loadError: String? = null,
    onRetry: (() -> Unit)? = null,
    onDiscardInvalid: ((Long) -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val (xPairFg, xPairBg) = xPairColors(palette)
    var pendingDiscardDraft by remember { mutableStateOf<AiQuestionDraft?>(null) }
    var pendingDiscardInvalidId by remember { mutableStateOf<Long?>(null) }
    val groupMembersByKey = remember(drafts) {
        drafts.filter { it.fields.isSharedOptions && !it.fields.draftGroupKey.isNullOrBlank() }
            .groupBy { it.fields.draftGroupKey!! }
    }
    val hasApprovableDrafts = remember(drafts, invalidDrafts) {
        selectApprovableDraftIds(drafts, invalidDrafts).isNotEmpty()
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("ai-review"),
        contentPadding = PaddingValues(
            start = LintiSpacing.md,
            end = LintiSpacing.md,
            top = LintiSpacing.xs,
            bottom = LintiSpacing.lg,
        ),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        item(key = "ai-draft-header", contentType = "ai_draft_header") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "共 ${drafts.size} 题",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = hasApprovableDrafts, onClick = onApproveAll) { Text("全部通过") }
                }
                if (invalidDrafts.isNotEmpty()) {
                    Text(
                        "已隔离 ${invalidDrafts.size} 条损坏草稿",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = palette.warning,
                    )
                }
            }
        }
        if (loadError != null) {
            item(key = "ai-draft-load-error", contentType = "ai_draft_load_error") {
                LintiCard(
                    modifier = Modifier.animateItem(),
                    containerColor = palette.warningSoft,
                    shapeRadius = LintiRadius.lg,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(loadError, color = palette.warning, modifier = Modifier.weight(1f))
                        if (onRetry != null) TextButton(onClick = onRetry) { Text("重试") }
                    }
                }
            }
        }
        if (loading && drafts.isEmpty() && invalidDrafts.isEmpty()) {
            item(key = "ai-draft-loading", contentType = "ai_draft_loading") {
                Row(
                    modifier = Modifier.animateItem(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text("正在读取草稿…", color = palette.textSecondary)
                }
            }
        } else if (drafts.isEmpty() && invalidDrafts.isEmpty() && loadError == null) {
            item(key = "ai-draft-empty", contentType = "ai_draft_empty") {
                Text("暂无待校对题目", color = palette.textSecondary, modifier = Modifier.animateItem())
            }
        }
        items(invalidDrafts, key = { "invalid-${it.id}" }, contentType = { "ai_draft_invalid" }) { issue ->
            LintiCard(
                modifier = Modifier.animateItem(),
                containerColor = palette.warningSoft,
                shapeRadius = LintiRadius.lg,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("草稿 #${issue.id} 无法显示", fontWeight = FontWeight.Medium, color = palette.warning)
                        Text(issue.category, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                    if (onDiscardInvalid != null) {
                        TextButton(onClick = { pendingDiscardInvalidId = issue.id }) {
                            Text("删除", color = palette.error)
                        }
                    }
                }
            }
        }
        items(drafts, key = { it.id }, contentType = { "ai_draft_card" }) { draft ->
            val isSharedOptions = draft.fields.isSharedOptions
            val isXPair = isSharedOptions && draft.fields.type == QuestionType.MULTI.name
            val typeLabel = when {
                isXPair -> QuestionDisplayType.X_PAIR.shortLabel
                else -> QuestionType.entries.firstOrNull { it.name == draft.fields.type }?.label ?: "题型待修正"
            }
            val groupKey = draft.fields.draftGroupKey?.takeIf { it.isNotBlank() && isSharedOptions }
            val groupMembers = groupKey?.let { groupMembersByKey[it] }.orEmpty()
            val groupPos = if (groupMembers.isNotEmpty()) {
                (groupMembers.indexOfFirst { it.id == draft.id }.coerceAtLeast(0)) + 1
            } else 0
            val groupAllValid = groupMembers.isNotEmpty() && groupMembers.all { it.problems.isEmpty() }
            LintiCard(
                modifier = Modifier.animateItem(),
                shapeRadius = LintiRadius.lg,
                borderColor = if (isXPair) palette.xPairBorder else palette.line,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                        StatusPill(
                            text = typeLabel,
                            color = if (isXPair) xPairFg else palette.primary,
                            background = if (isXPair) xPairBg else palette.primaryPale,
                        )
                        if (groupMembers.isNotEmpty()) {
                            StatusPill(
                                text = "同组 $groupPos/${groupMembers.size}",
                                color = if (isXPair) xPairFg else palette.textSecondary,
                                background = if (isXPair) xPairBg.copy(alpha = 0.7f) else palette.surfaceContainer,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        StatusPill(
                            text = if (draft.problems.isEmpty()) "可通过" else "待修正",
                            color = if (draft.problems.isEmpty()) palette.success else palette.warning,
                            background = if (draft.problems.isEmpty()) palette.successSoft else palette.warningSoft,
                        )
                    }
                    if (isSharedOptions && !draft.fields.sharedStem.isNullOrBlank()) {
                        Text(
                            text = "共用说明：${draft.fields.sharedStem}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                    Text(draft.fields.stem.ifBlank { "（题干为空）" }, style = MaterialTheme.typography.bodyLarge, color = palette.textPrimary)
                    val displayOptions = if (isSharedOptions && draft.fields.options.isEmpty()) {
                        draft.fields.sharedOptions
                    } else {
                        draft.fields.options
                    }
                    displayOptions.forEach { option ->
                        Text("${option.label}. ${option.text}", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                    }
                    val displayAnswer = when (draft.fields.type) {
                        QuestionType.JUDGE.name -> AnswerNormalizer.displayAnswer(QuestionType.JUDGE, draft.fields.answer)
                        QuestionType.FILL.name -> draft.fields.acceptedAnswers
                            .takeIf { it.isNotEmpty() }
                            ?.joinToString("；") { it.firstOrNull().orEmpty() }
                            ?: draft.fields.answer
                        else -> draft.fields.answer
                    }
                    Text("答案：" + displayAnswer.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium, color = if (isXPair) xPairFg else palette.primary)
                    if (draft.fields.explanation.isNotBlank()) {
                        Text("解析：${draft.fields.explanation}", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                    if (draft.fields.material) {
                        Text("出处：${draft.fields.sourceExcerpt.ifBlank { "—" }}", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    }
                    if (draft.problems.isNotEmpty()) {
                        Text(draft.problems.joinToString("；"), color = palette.warning, style = MaterialTheme.typography.bodySmall)
                    }
                    ThinDivider()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onEdit(draft) }) { Text("编辑") }
                        TextButton(onClick = { pendingDiscardDraft = draft }) {
                            Text("丢弃", color = palette.error)
                        }
                        Spacer(Modifier.weight(1f))
                        if (groupKey != null && groupMembers.size > 1 && onApproveGroup != null) {
                            PrimaryActionButton(
                                text = "整组通过",
                                enabled = groupAllValid,
                                onClick = { onApproveGroup(groupKey) },
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("ai-approve-group-$groupKey"),
                            )
                        } else {
                            PrimaryActionButton(
                                text = "通过",
                                enabled = draft.problems.isEmpty(),
                                onClick = { onApprove(draft) },
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDiscardDraft?.let { target ->
        LintiConfirmationSheet(
            title = "丢弃这道草稿？",
            message = "丢弃后不可恢复。",
            confirmLabel = "确认丢弃",
            danger = true,
            onDismiss = { pendingDiscardDraft = null },
            onConfirm = {
                pendingDiscardDraft = null
                onDiscard(target)
            },
        )
    }

    pendingDiscardInvalidId?.let { invalidId ->
        LintiConfirmationSheet(
            title = "删除损坏草稿 #$invalidId？",
            message = "删除后无法恢复。",
            confirmLabel = "确认删除",
            danger = true,
            onDismiss = { pendingDiscardInvalidId = null },
            onConfirm = {
                pendingDiscardInvalidId = null
                onDiscardInvalid?.invoke(invalidId)
            },
        )
    }
}

@Composable
private fun AiDraftEditContent(draft: AiQuestionDraft, onSave: (AiDraftFields) -> Unit) {
    val palette = LocalLintiPalette.current
    var fields by remember(draft.id) { mutableStateOf(draft.fields) }
    var acceptedText by remember(draft.id) { mutableStateOf(fields.acceptedAnswers.joinToString("\n") { it.joinToString(" | ") }) }
    val problems = AiDraftValidator.validate(fields)
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(LintiSpacing.md),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        if (problems.isNotEmpty()) {
            LintiCard(
                containerColor = palette.warningSoft,
                borderColor = palette.warning.copy(alpha = 0.25f),
                shapeRadius = LintiRadius.lg,
            ) {
                Text(problems.joinToString("；"), color = palette.warning, style = MaterialTheme.typography.bodySmall)
            }
        }
        val isShared = fields.isSharedOptions
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
            if (isShared) {
                LintiFilterChip(
                    selected = fields.type == QuestionType.SINGLE.name,
                    onClick = { fields = fields.copy(type = QuestionType.SINGLE.name, expectedType = "") },
                    label = "单选（B型配伍）",
                )
                LintiFilterChip(
                    selected = fields.type == QuestionType.MULTI.name,
                    onClick = { fields = fields.copy(type = QuestionType.MULTI.name, expectedType = "") },
                    label = "多选（X型配对）",
                )
            } else {
                QuestionType.entries.forEach { type ->
                    LintiFilterChip(
                        selected = fields.type == type.name,
                        onClick = { fields = fields.copy(type = type.name, expectedType = "") },
                        label = type.label,
                    )
                }
            }
        }
        OutlinedTextField(
            value = fields.stem,
            onValueChange = { fields = fields.copy(stem = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("题干") },
            minLines = 2,
            shape = RoundedCornerShape(LintiRadius.lg),
        )
        if (fields.type == QuestionType.JUDGE.name) {
            if (fields.options.isNotEmpty() || fields.invalidOptions) {
                TextButton(onClick = { fields = fields.copy(options = emptyList(), invalidOptions = false) }) { Text("清除判断题选项") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                listOf("true" to "正确", "false" to "错误").forEach { (value, label) ->
                    LintiFilterChip(
                        selected = com.xjb.linti.data.import.SplitFileMatcher.strictJudge(fields.answer) == value,
                        onClick = { fields = fields.copy(answer = value) },
                        label = label,
                    )
                }
            }
        } else if (fields.type == QuestionType.SINGLE.name || fields.type == QuestionType.MULTI.name) {
            val editingSharedOptions = fields.isSharedOptions && fields.options.isEmpty()
            val optionList = if (editingSharedOptions) fields.sharedOptions else fields.options
            fun updateOptionList(updated: List<QuestionOption>) {
                fields = if (editingSharedOptions) {
                    fields.copy(sharedOptions = updated, invalidOptions = false)
                } else {
                    fields.copy(options = updated, invalidOptions = false)
                }
            }
            if (editingSharedOptions) {
                Text("共用备选答案", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
            }
            optionList.forEachIndexed { index, option ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs)) {
                    OutlinedTextField(
                        value = option.label,
                        onValueChange = { value -> updateOptionList(optionList.toMutableList().also { it[index] = option.copy(label = value) }) },
                        modifier = Modifier.width(74.dp),
                        label = { Text("标签") },
                        singleLine = true,
                        shape = RoundedCornerShape(LintiRadius.lg),
                    )
                    OutlinedTextField(
                        value = option.text,
                        onValueChange = { value -> updateOptionList(optionList.toMutableList().also { it[index] = option.copy(text = value) }) },
                        modifier = Modifier.weight(1f),
                        label = { Text("选项") },
                        shape = RoundedCornerShape(LintiRadius.lg),
                    )
                    TextButton(onClick = { updateOptionList(optionList.filterIndexed { i, _ -> i != index }) }) { Text("删除") }
                }
            }
            TextButton(onClick = { updateOptionList(optionList + QuestionOption("", "")) }) { Text("添加选项") }
            OutlinedTextField(
                value = fields.answer,
                onValueChange = { fields = fields.copy(answer = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("答案") },
                shape = RoundedCornerShape(LintiRadius.lg),
            )
        }
        if (fields.type in listOf(QuestionType.FILL.name, QuestionType.ESSAY.name) && (fields.options.isNotEmpty() || fields.invalidOptions)) {
            TextButton(onClick = { fields = fields.copy(options = emptyList(), invalidOptions = false) }) { Text("清除选项") }
        }
        if (fields.type == QuestionType.FILL.name) {
            OutlinedTextField(
                value = acceptedText,
                onValueChange = { value ->
                    acceptedText = value
                    val answers = value.lines().filter { it.isNotBlank() }.map { it.split("|").map(String::trim) }
                    fields = fields.copy(acceptedAnswers = answers, answer = answers.joinToString("；") { it.firstOrNull().orEmpty() })
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("每空一行，同义写法用 | 分隔") },
                minLines = 2,
                shape = RoundedCornerShape(LintiRadius.lg),
            )
        } else if (fields.type == QuestionType.ESSAY.name) {
            OutlinedTextField(
                value = fields.answer,
                onValueChange = { fields = fields.copy(answer = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("参考答案") },
                minLines = 2,
                shape = RoundedCornerShape(LintiRadius.lg),
            )
        }
        if (fields.material) {
            OutlinedTextField(
                value = fields.sourceExcerpt,
                onValueChange = { fields = fields.copy(sourceExcerpt = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("出处") },
                minLines = 2,
                shape = RoundedCornerShape(LintiRadius.lg),
            )
            Text("材料原文：${fields.materialText}", style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
        }
        if (fields.generationProblem.isNotBlank()) {
            TextButton(onClick = { fields = fields.copy(generationProblem = "") }) { Text("已核对数量问题") }
        }
        OutlinedTextField(
            value = fields.explanation,
            onValueChange = { fields = fields.copy(explanation = it) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("解析") },
            minLines = 2,
            shape = RoundedCornerShape(LintiRadius.lg),
        )
        PrimaryActionButton(
            text = "保存修改",
            onClick = { onSave(fields) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
