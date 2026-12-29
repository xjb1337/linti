package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.heightIn
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.LintiSheet
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.WrongQuestionItem
import com.xjb.linti.domain.parseKnowledgeTags
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.formatDateTime
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.isExpanded
import com.xjb.linti.ui.theme.rememberLintiWindowSize
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch

private enum class WrongTimeFilter(val label: String) {
    ALL("全部时间"),
    WEEK("近七天"),
}

internal enum class WrongSortOrder(val label: String) {
    RECENT("最近答错"),
    HIGH_FREQUENCY("高频错题"),
}

@Composable
fun WrongBookScreen(
    viewModel: LintiViewModel,
    initialBankId: Long?,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    val wrongQuestions by viewModel.wrongQuestions.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val threshold by viewModel.masteryThreshold.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var detailQuestionId by rememberSaveable { mutableStateOf<Long?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        WrongBookContent(
            wrongQuestions = wrongQuestions,
            banks = banks,
            initialBankId = initialBankId,
            threshold = threshold,
            onBack = onBack,
            onPractice = { ids ->
                viewModel.launchTask {
                    val result = viewModel.startWrongQuiz(questionIds = ids)
                    if (result.started) onQuiz()
                    else viewModel.showMessage(result.message ?: "无法开始错题练习")
                }
            },
            onRemove = { questionId ->
                viewModel.launchTask {
                    val previous = viewModel.removeWrongItemForUndo(questionId)
                    if (previous != null) {
                        scope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val result = snackbarHostState.showSnackbar(
                                message = "已移出待复习",
                                actionLabel = "撤销",
                                duration = SnackbarDuration.Short,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                viewModel.launchTask {
                                    viewModel.restoreWrongItem(previous)
                                }
                            }
                        }
                    }
                }
            },
            onDetail = { detailQuestionId = it },
            onSetMistakeReason = { questionId, reason ->
                viewModel.setMistakeReason(questionId, reason)
            },
            loadQuestion = { questionId -> viewModel.loadQuestionForExplanation(questionId) },
        )
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
        )
    }
    detailQuestionId?.let { id -> QuestionExplanationDetail(id, viewModel) { detailQuestionId = null } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrongBookContent(
    wrongQuestions: List<WrongQuestionItem>,
    banks: List<BankSummary>,
    initialBankId: Long?,
    threshold: Int?,
    onBack: () -> Unit,
    onPractice: (Set<Long>) -> Unit,
    onRemove: (Long) -> Unit,
    now: Long = System.currentTimeMillis(),
    onDetail: (Long) -> Unit = {},
    onSetMistakeReason: (Long, MistakeReason?) -> Unit = { _, _ -> },
    loadQuestion: (suspend (Long) -> Question?)? = null,
) {
    val palette = LocalLintiPalette.current
    var bankFilter by rememberSaveable(initialBankId) { mutableStateOf(initialBankId) }
    var timeFilter by rememberSaveable { mutableStateOf(WrongTimeFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(WrongSortOrder.RECENT) }
    var typeFilter by rememberSaveable { mutableStateOf<QuestionType?>(null) }
    var tagFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var mistakeReasonFilter by rememberSaveable { mutableStateOf<MistakeReason?>(null) }
    var showMastered by rememberSaveable { mutableStateOf(false) }

    val weekStart = now - TimeUnit.DAYS.toMillis(7)
    val baseScope = remember(wrongQuestions, bankFilter, timeFilter, weekStart) {
        wrongQuestions.filter { item ->
            (bankFilter == null || item.wrongItem.bankId == bankFilter) &&
                (timeFilter == WrongTimeFilter.ALL || item.wrongItem.lastWrongAt >= weekStart)
        }
    }
    val availableTypes = remember(baseScope) {
        val present = baseScope.map { it.type }.toSet()
        QuestionType.entries.filter { it in present }
    }
    LaunchedEffect(availableTypes) {
        if (typeFilter != null && typeFilter !in availableTypes) {
            typeFilter = null
        }
    }
    val typeScoped = remember(baseScope, typeFilter) {
        if (typeFilter == null) baseScope else baseScope.filter { it.type == typeFilter }
    }
    val availableTags = remember(typeScoped) {
        typeScoped
            .flatMap { parseKnowledgeTags(it.knowledgePoint, it.tags) }
            .distinct()
    }
    LaunchedEffect(availableTags) {
        if (tagFilter != null && tagFilter !in availableTags) {
            tagFilter = null
        }
    }
    val availableReasons = remember(baseScope) {
        val present = baseScope.mapNotNull { it.wrongItem.mistakeReason }.toSet()
        MistakeReason.entries.filter { it in present }
    }
    LaunchedEffect(availableReasons) {
        if (mistakeReasonFilter != null && mistakeReasonFilter !in availableReasons) {
            mistakeReasonFilter = null
        }
    }
    val inScope = remember(typeScoped, tagFilter, mistakeReasonFilter) {
        val selectedTag = tagFilter
        val tagFiltered = if (selectedTag == null) {
            typeScoped
        } else {
            typeScoped.filter { selectedTag in parseKnowledgeTags(it.knowledgePoint, it.tags) }
        }
        val selectedReason = mistakeReasonFilter
        if (selectedReason == null) tagFiltered else tagFiltered.filter { it.wrongItem.mistakeReason == selectedReason }
    }
    val filtered = remember(inScope, showMastered, sortOrder) {
        val statusFiltered = inScope.filter { it.wrongItem.pendingReview != showMastered }
        when (sortOrder) {
            WrongSortOrder.RECENT -> statusFiltered.sortedWith(
                compareByDescending<WrongQuestionItem> { it.wrongItem.lastWrongAt }
                    .thenByDescending { it.wrongItem.questionId },
            )
            WrongSortOrder.HIGH_FREQUENCY -> statusFiltered.sortedWith(
                compareByDescending<WrongQuestionItem> { it.wrongItem.wrongCount }
                    .thenByDescending { it.wrongItem.lastWrongAt },
            )
        }
    }
    val selectedBankName = banks.firstOrNull { it.id == bankFilter }?.name

    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val hasFilter = bankFilter != null || timeFilter != WrongTimeFilter.ALL ||
        typeFilter != null || tagFilter != null || mistakeReasonFilter != null
    fun clearFilters() {
        bankFilter = null
        timeFilter = WrongTimeFilter.ALL
        typeFilter = null
        tagFilter = null
        mistakeReasonFilter = null
        sortOrder = WrongSortOrder.RECENT
    }
    if (filtersOpen) {
        LintiSheet("筛选错题", onDismiss = { filtersOpen = false }) {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (banks.isNotEmpty()) {
                    item(contentType = "filter") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            LintiFilterChip(selected = bankFilter == null, onClick = { bankFilter = null }, label = "全部题库")
                            banks.forEach { bank ->
                                LintiFilterChip(
                                    selected = bankFilter == bank.id,
                                    onClick = { bankFilter = bank.id },
                                    label = bank.name,
                                )
                            }
                        }
                    }
                }
                item(contentType = "filter") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        WrongTimeFilter.entries.forEach { filter ->
                            LintiFilterChip(
                                selected = timeFilter == filter,
                                onClick = { timeFilter = filter },
                                label = filter.label,
                            )
                        }
                        WrongSortOrder.entries.forEach { order ->
                            LintiFilterChip(
                                selected = sortOrder == order,
                                onClick = { sortOrder = order },
                                label = order.label,
                                modifier = Modifier.testTag(
                                    when (order) {
                                        WrongSortOrder.RECENT -> "wrong-sort-recent"
                                        WrongSortOrder.HIGH_FREQUENCY -> "wrong-sort-frequency"
                                    },
                                ),
                            )
                        }
                    }
                }
                if (availableTypes.size > 1) {
                    item(contentType = "filter") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            LintiFilterChip(
                                selected = typeFilter == null,
                                onClick = { typeFilter = null },
                                label = "全部题型",
                                modifier = Modifier.testTag("wrong-type-all"),
                            )
                            availableTypes.forEach { type ->
                                LintiFilterChip(
                                    selected = typeFilter == type,
                                    onClick = { typeFilter = type },
                                    label = type.label,
                                    modifier = Modifier.testTag("wrong-type-${type.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }
                if (availableTags.isNotEmpty()) {
                    item(contentType = "filter") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            LintiFilterChip(
                                selected = tagFilter == null,
                                onClick = { tagFilter = null },
                                label = "全部知识点",
                                modifier = Modifier.testTag("wrong-tag-all"),
                            )
                            availableTags.forEach { tag ->
                                LintiFilterChip(
                                    selected = tagFilter == tag,
                                    onClick = { tagFilter = tag },
                                    label = tag,
                                    modifier = Modifier.testTag("wrong-tag-$tag"),
                                )
                            }
                        }
                    }
                }
                if (availableReasons.isNotEmpty()) {
                    item(contentType = "filter") {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            LintiFilterChip(
                                selected = mistakeReasonFilter == null,
                                onClick = { mistakeReasonFilter = null },
                                label = "全部错因",
                                modifier = Modifier.testTag("wrong-reason-all"),
                            )
                            availableReasons.forEach { reason ->
                                LintiFilterChip(
                                    selected = mistakeReasonFilter == reason,
                                    onClick = { mistakeReasonFilter = reason },
                                    label = reason.label,
                                    modifier = Modifier.testTag("wrong-reason-${reason.name.lowercase()}"),
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedActionButton("清空筛选", onClick = ::clearFilters, modifier = Modifier.weight(1f))
                PrimaryActionButton("查看 " + filtered.size + " 题", onClick = { filtersOpen = false }, modifier = Modifier.weight(1f))
            }
        }
    }
    val windowSize = rememberLintiWindowSize()
    val useTwoPane = windowSize.isExpanded
    var selectedWrongQuestionId by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(useTwoPane, filtered) {
        if (useTwoPane) {
            if (selectedWrongQuestionId == null ||
                filtered.none { it.wrongItem.questionId == selectedWrongQuestionId }
            ) {
                selectedWrongQuestionId = filtered.firstOrNull()?.wrongItem?.questionId
            }
        } else {
            selectedWrongQuestionId = null
        }
    }
    val pageListState = rememberLazyListState()
    LintiCollapsingPage("错题本", pageListState, onBack = onBack) {
        Box(Modifier.fillMaxSize()) {
            if (useTwoPane) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(0.44f).fillMaxHeight()) {
                        LazyColumn(
                            modifier = Modifier.weight(1f).testTag("wrong-list"),
                            state = pageListState,
                            contentPadding = PaddingValues(
                                start = LintiSpacing.md,
                                end = 12.dp,
                                top = LocalEdgeToEdgeTopPadding.current,
                                bottom = LintiSpacing.md,
                            ),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                        ) {
                            item { LintiPageHeader(title = "错题本", subtitle = selectedBankName ?: "全部题库", onBack = onBack) }
                            item(key = "wrong-filter-summary", contentType = "controls") {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedActionButton("筛选 · " + sortOrder.label, onClick = { filtersOpen = true }, compact = true)
                                    fun removeLabel(text: String) = "$text ×"
                                    selectedBankName?.let { LintiFilterChip(true, { bankFilter = null }, removeLabel(it)) }
                                    if (timeFilter != WrongTimeFilter.ALL) LintiFilterChip(true, { timeFilter = WrongTimeFilter.ALL }, removeLabel(timeFilter.label))
                                    typeFilter?.let { LintiFilterChip(true, { typeFilter = null }, removeLabel(it.label)) }
                                    tagFilter?.let { LintiFilterChip(true, { tagFilter = null }, removeLabel(it)) }
                                    mistakeReasonFilter?.let { LintiFilterChip(true, { mistakeReasonFilter = null }, removeLabel(it.label)) }
                                }
                            }
                            item {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    LintiFilterChip(
                                        selected = !showMastered,
                                        onClick = { showMastered = false },
                                        label = "待复习 ${inScope.count { it.wrongItem.pendingReview }}",
                                    )
                                    LintiFilterChip(
                                        selected = showMastered,
                                        onClick = { showMastered = true },
                                        label = "已掌握 ${inScope.count { !it.wrongItem.pendingReview }}",
                                    )
                                }
                            }
                            if (filtered.isEmpty()) {
                                item(contentType = "empty") {
                                    EmptyState(
                                        modifier = Modifier.animateItem(),
                                        title = if (hasFilter) "当前筛选没有匹配题目" else if (showMastered) "暂无已掌握题目" else "暂无待复习题目",
                                        action = {
                                            if (hasFilter) OutlinedActionButton("清空筛选", onClick = ::clearFilters, compact = true)
                                            else OutlinedActionButton("返回练习", compact = true, onClick = onBack)
                                        },
                                    )
                                }
                            } else {
                                items(filtered, key = { it.wrongItem.questionId }, contentType = { "wrong-row" }) { item ->
                                    WrongRow(
                                        modifier = Modifier.animateItem(),
                                        item = item,
                                        threshold = threshold,
                                        highlighted = item.wrongItem.questionId == selectedWrongQuestionId,
                                        onClick = { selectedWrongQuestionId = item.wrongItem.questionId },
                                        onPractice = { onPractice(setOf(item.wrongItem.questionId)) },
                                        onRemove = { onRemove(item.wrongItem.questionId) },
                                        onDetail = { onDetail(item.wrongItem.questionId) },
                                    )
                                }
                            }
                        }
                        if (!showMastered && filtered.isNotEmpty()) {
                            PrimaryActionButton(
                                "重练当前 " + filtered.size + " 道题",
                                onClick = { onPractice(filtered.map { it.wrongItem.questionId }.toSet()) },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.xs),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(palette.line.copy(alpha = 0.7f)),
                    )
                    val selectedWrong = filtered.firstOrNull {
                        it.wrongItem.questionId == selectedWrongQuestionId
                    }
                    Box(modifier = Modifier.weight(0.56f).fillMaxHeight()) {
                        if (selectedWrong == null) {
                            EmptyState(
                                modifier = Modifier.align(Alignment.Center),
                                title = "从左侧选择错题查看预览",
                            )
                        } else {
                            WrongDetailPane(
                                item = selectedWrong,
                                threshold = threshold,
                                loadQuestion = loadQuestion,
                                onSetMistakeReason = onSetMistakeReason,
                                onPractice = { onPractice(setOf(selectedWrong.wrongItem.questionId)) },
                                onRemove = { onRemove(selectedWrong.wrongItem.questionId) },
                                onDetail = { onDetail(selectedWrong.wrongItem.questionId) },
                            )
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        state = pageListState,
                        contentPadding = PaddingValues(
                            start = LintiSpacing.md,
                            end = LintiSpacing.md,
                            top = LocalEdgeToEdgeTopPadding.current,
                            bottom = LintiSpacing.lg,
                        ),
                        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                    ) {
                        item { LintiPageHeader(title = "错题本", subtitle = selectedBankName ?: "全部题库", onBack = onBack) }
                        item(key = "wrong-filter-summary", contentType = "controls") {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedActionButton("筛选 · " + sortOrder.label, onClick = { filtersOpen = true }, compact = true)
                                fun removeLabel(text: String) = "$text ×"
                                selectedBankName?.let { LintiFilterChip(true, { bankFilter = null }, removeLabel(it)) }
                                if (timeFilter != WrongTimeFilter.ALL) LintiFilterChip(true, { timeFilter = WrongTimeFilter.ALL }, removeLabel(timeFilter.label))
                                typeFilter?.let { LintiFilterChip(true, { typeFilter = null }, removeLabel(it.label)) }
                                tagFilter?.let { LintiFilterChip(true, { tagFilter = null }, removeLabel(it)) }
                                mistakeReasonFilter?.let { LintiFilterChip(true, { mistakeReasonFilter = null }, removeLabel(it.label)) }
                            }
                        }
                        item {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                LintiFilterChip(
                                    selected = !showMastered,
                                    onClick = { showMastered = false },
                                    label = "待复习 ${inScope.count { it.wrongItem.pendingReview }}",
                                )
                                LintiFilterChip(
                                    selected = showMastered,
                                    onClick = { showMastered = true },
                                    label = "已掌握 ${inScope.count { !it.wrongItem.pendingReview }}",
                                )
                            }
                        }
                        if (filtered.isEmpty()) {
                            item(contentType = "empty") {
                                EmptyState(
                                    modifier = Modifier.animateItem(),
                                    title = if (hasFilter) "当前筛选没有匹配题目" else if (showMastered) "暂无已掌握题目" else "暂无待复习题目",
                                    action = {
                                        if (hasFilter) OutlinedActionButton("清空筛选", onClick = ::clearFilters, compact = true)
                                        else OutlinedActionButton("返回练习", compact = true, onClick = onBack)
                                    },
                                )
                            }
                        } else {
                            items(filtered, key = { it.wrongItem.questionId }, contentType = { "wrong-row" }) { item ->
                                WrongRow(
                                    modifier = Modifier.animateItem(),
                                    item = item,
                                    threshold = threshold,
                                    onPractice = { onPractice(setOf(item.wrongItem.questionId)) },
                                    onRemove = { onRemove(item.wrongItem.questionId) },
                                    onDetail = { onDetail(item.wrongItem.questionId) },
                                )
                            }
                        }
                    }
                    if (!showMastered && filtered.isNotEmpty()) {
                        PrimaryActionButton(
                            "重练当前 " + filtered.size + " 道题",
                            onClick = { onPractice(filtered.map { it.wrongItem.questionId }.toSet()) },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.xs),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WrongRow(
    modifier: Modifier = Modifier,
    item: WrongQuestionItem,
    threshold: Int?,
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    onPractice: () -> Unit,
    onRemove: () -> Unit,
    onDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val pending = item.wrongItem.pendingReview
    val rowTags = remember(item.knowledgePoint, item.tags) {
        parseKnowledgeTags(item.knowledgePoint, item.tags).take(2)
    }
    LintiCard(
        modifier = modifier,
        shapeRadius = LintiRadius.lg,
        containerColor = if (highlighted) palette.primaryPale else palette.surface,
        borderColor = if (highlighted) palette.primary.copy(alpha = 0.5f) else palette.line,
        onClick = onClick ?: if (pending) onPractice else null,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(item.type.label, color = palette.primary, background = palette.primaryPale)
                item.wrongItem.mistakeReason?.let { reason ->
                    StatusPill(reason.label, color = palette.error, background = palette.errorSoft)
                }
                rowTags.forEach { tag ->
                    StatusPill(tag, color = palette.textSecondary, background = palette.surfaceContainer)
                }
                Text(
                    text = item.bankName,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = item.sourceNumber.ifBlank { "—" } + ". " + item.stem,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            QuestionImages(item.images)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "答错 ${item.wrongItem.wrongCount} 次 · 上次 ${formatDateTime(item.wrongItem.lastWrongAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "连对 ${item.wrongItem.correctStreak}" + (threshold?.let { "/$it" } ?: ""),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDetail) { Text("详情") }
                if (pending) TextButton(onClick = onRemove) { Text("移出") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WrongDetailPane(
    item: WrongQuestionItem,
    threshold: Int?,
    loadQuestion: (suspend (Long) -> Question?)?,
    onSetMistakeReason: (Long, MistakeReason?) -> Unit,
    onPractice: () -> Unit,
    onRemove: () -> Unit,
    onDetail: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val question by produceState<Question?>(initialValue = null, item.wrongItem.questionId, loadQuestion) {
        val loader = loadQuestion
        if (loader != null) {
            value = runCatching { loader(item.wrongItem.questionId) }.getOrNull() ?: value
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
    ) {
        LintiCard(
            shapeRadius = LintiRadius.lg,
            modifier = Modifier.fillMaxWidth().testTag("wrong-detail-preview"),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusPill(item.type.label, color = palette.primary, background = palette.primaryPale)
                    item.wrongItem.mistakeReason?.let { reason ->
                        StatusPill(reason.label, color = palette.error, background = palette.errorSoft)
                    }
                    Text(
                        text = item.bankName,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val loaded = question
                if (loaded == null) {
                    if (loadQuestion == null) {
                        Text(
                            text = item.stem,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.primary,
                            )
                            Text(
                                text = item.stem,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                            )
                        }
                    }
                } else {
                    Text(
                        text = loaded.stem,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                    )
                    QuestionImages(loaded.images)
                    if (loaded.options.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            loaded.options.forEach { option ->
                                Text(
                                    text = "${option.label}. ${option.text}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary,
                                )
                            }
                        }
                    }
                    Text(
                        text = "答案：${AnswerNormalizer.displayAnswer(loaded.type, loaded.answer)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.primary,
                    )
                    if (loaded.explanation.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "解析",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                            )
                            Text(
                                text = loaded.explanation,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
                Text(
                    text = "答错 ${item.wrongItem.wrongCount} 次 · 连对 ${item.wrongItem.correctStreak}" +
                        (threshold?.let { "/$it" } ?: "") +
                        " · 上次 ${formatDateTime(item.wrongItem.lastWrongAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
        }
        LintiCard(shapeRadius = LintiRadius.lg, modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "错因标记",
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.textPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    MistakeReason.entries.forEach { reason ->
                        val selected = item.wrongItem.mistakeReason == reason
                        LintiFilterChip(
                            selected = selected,
                            onClick = {
                                onSetMistakeReason(
                                    item.wrongItem.questionId,
                                    if (selected) null else reason,
                                )
                            },
                            label = reason.label,
                            modifier = Modifier.testTag("wrong-detail-reason-${reason.name.lowercase()}"),
                        )
                    }
                }
                if (item.wrongItem.mistakeReason != null) {
                    TextButton(
                        onClick = { onSetMistakeReason(item.wrongItem.questionId, null) },
                    ) {
                        Text("清除错因标记", color = palette.textSecondary)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PrimaryActionButton(
                text = "重练此题",
                onClick = onPractice,
                modifier = Modifier.weight(1f),
            )
            OutlinedActionButton(
                text = "详情",
                compact = true,
                onClick = onDetail,
            )
            if (item.wrongItem.pendingReview) {
                OutlinedActionButton(
                    text = "移出待复习",
                    compact = true,
                    onClick = onRemove,
                )
            }
        }
    }
}
