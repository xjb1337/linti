package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.QuestionBank
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.TopicPractice
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.TopicSetupData
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LintiPulseSkeleton
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.CancellationException

@Composable
fun TopicPracticeSetupScreen(
    viewModel: LintiViewModel,
    initialBankId: Long?,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    var data by remember { mutableStateOf<TopicSetupData?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(initialBankId, loadAttempt) {
        loadFailed = false
        data = try {
            viewModel.topicSetupData()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            loadFailed = true
            null
        }
    }

    val setup = data
    if (setup == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(
                title = "专项练习",
                onBack = onBack,
                modifier = Modifier.padding(horizontal = LintiSpacing.md),
            )
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (loadFailed) {
                    EmptyState(
                        title = "无法读取题库",
                        modifier = Modifier.testTag("topic-load-failed"),
                        action = {
                            OutlinedActionButton(text = "重试", onClick = { loadAttempt++ })
                        },
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                    ) {
                        repeat(3) {
                            LintiCard(modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    LintiPulseSkeleton(
                                        modifier = Modifier.fillMaxWidth(0.36f).height(16.dp),
                                        cornerRadius = LintiRadius.md,
                                    )
                                    LintiPulseSkeleton(
                                        modifier = Modifier.fillMaxWidth().height(36.dp),
                                        cornerRadius = LintiRadius.xl,
                                    )
                                    LintiPulseSkeleton(
                                        modifier = Modifier.fillMaxWidth(0.68f).height(12.dp),
                                        cornerRadius = LintiRadius.sm,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    TopicPracticeSetupContent(
        banks = setup.banks,
        questions = setup.questions,
        chapters = setup.chapters,
        initialBankId = initialBankId,
        onBack = onBack,
        onStart = { bankIds, types, count, chapterIds ->
            viewModel.launchTask {
                val result = viewModel.startTopicQuiz(bankIds, types, count, chapterIds = chapterIds)
                if (result.started) onQuiz()
                else viewModel.showMessage(result.message ?: "无法开始专项练习")
            }
        },
        onStartByDisplayType = { bankIds, displayTypes, count, chapterIds ->
            viewModel.launchTask {
                val result = viewModel.startTopicQuizByDisplayType(bankIds, displayTypes, count, chapterIds = chapterIds)
                if (result.started) onQuiz()
                else viewModel.showMessage(result.message ?: "无法开始专项练习")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TopicPracticeSetupContent(
    banks: List<QuestionBank>,
    questions: List<Question>,
    initialBankId: Long?,
    onBack: () -> Unit,
    onStart: (bankIds: Set<Long>, types: Set<QuestionType>, count: Int, chapterIds: Set<Long?>?) -> Unit,
    modifier: Modifier = Modifier,
    chapters: List<Chapter> = emptyList(),
    onStartByDisplayType: ((bankIds: Set<Long>, displayTypes: Set<QuestionDisplayType>, count: Int, chapterIds: Set<Long?>?) -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val defaultBankIds = remember(banks, questions, initialBankId) {
        if (initialBankId != null) {
            setOf(initialBankId).filter { id -> banks.any { it.id == id } }.toSet()
        } else {
            banks
                .filter { bank -> questions.any { it.bankId == bank.id } }
                .map { it.id }
                .toSet()
        }
    }
    var selectedBankIds by remember(banks, questions, initialBankId) {
        mutableStateOf(defaultBankIds)
    }
    var selectedDisplayTypes by remember { mutableStateOf(QuestionDisplayType.entries.toSet()) }
    var selectedCount by remember { mutableStateOf<Int?>(null) }

    val singleBankId = selectedBankIds.singleOrNull()
    val enabledBankIds = remember(questions) {
        questions.mapTo(mutableSetOf()) { it.bankId }
    }
    val bankChapters = remember(chapters, singleBankId) {
        chapters.filter { it.bankId == singleBankId }.sortedWith(compareBy(Chapter::sortOrder, Chapter::id))
    }
    var selectedChapterIds by remember(selectedBankIds, chapters) {
        mutableStateOf<Set<Long?>>(bankChapters.map { it.id }.toSet() + setOf(null))
    }
    val chapterEntries = remember(bankChapters) {
        bankChapters.map { it.id to it.name } + listOf(null to "未分类")
    }
    val chapterCounts = remember(questions, selectedBankIds, selectedDisplayTypes, chapterEntries, singleBankId) {
        if (singleBankId == null) emptyMap()
        else chapterEntries.associate { (chapterId, _) ->
            chapterId to TopicPractice.eligibleQuestionsByDisplayType(
                allQuestions = questions,
                bankIds = selectedBankIds,
                displayTypes = selectedDisplayTypes,
                chapterIds = setOf(chapterId),
            ).size
        }
    }
    val chapterFilter = if (singleBankId != null) selectedChapterIds else null
    val countsByDisplayType = remember(questions, selectedBankIds, chapterFilter) {
        TopicPractice.countsByDisplayType(questions, selectedBankIds, chapterFilter)
    }
    val availableCount = selectedDisplayTypes.sumOf { countsByDisplayType[it] ?: 0 }
    val countOptions = remember(availableCount) {
        TopicPractice.countOptions(availableCount)
    }
    LaunchedEffect(countOptions) {
        if (selectedCount !in countOptions.filter { it.enabled }.map { it.count }) {
            selectedCount = TopicPractice.defaultCount(availableCount)
        }
    }

    val pageListState = rememberLazyListState()
    val hasAnyQuestions = banks.isNotEmpty() && questions.isNotEmpty()
    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            LintiCollapsingPage("专项练习", pageListState, onBack = onBack) {
                LazyColumn(
                    state = pageListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = LintiSpacing.md,
                        end = LintiSpacing.md,
                        top = LocalEdgeToEdgeTopPadding.current,
                        bottom = LintiSpacing.lg,
                    ),
                    verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                ) {
                    item(key = "topic-header") {
                        LintiPageHeader(
                            title = "专项练习",
                            onBack = onBack,
                        )
                    }
                    if (!hasAnyQuestions) {
                        item(key = "topic-empty", contentType = "empty") {
                            EmptyState(
                                modifier = Modifier.animateItem(),
                                title = "暂无可练题目",
                                message = "请先导入或新增题目",
                                action = {
                                    OutlinedActionButton(text = "返回", compact = true, onClick = onBack)
                                },
                            )
                        }
                    } else {
                        item(key = "topic-banks-header") {
                            SectionHeader(title = "题库", modifier = Modifier.animateItem())
                        }
                        item(key = "topic-banks-chips") {
                            FlowRow(
                                modifier = Modifier.animateItem(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                banks.forEach { bank ->
                                    val selected = bank.id in selectedBankIds
                                    LintiFilterChip(
                                        selected = selected,
                                        onClick = {
                                            selectedBankIds = if (selected) {
                                                selectedBankIds - bank.id
                                            } else {
                                                selectedBankIds + bank.id
                                            }
                                        },
                                        enabled = bank.id in enabledBankIds || selected,
                                        label = bank.name,
                                        modifier = Modifier.testTag("topic-bank-${bank.id}"),
                                    )
                                }
                            }
                        }
                        if (singleBankId != null) {
                            item(key = "topic-chapters-header") {
                                SectionHeader(title = "章节", modifier = Modifier.animateItem())
                            }
                            item(key = "topic-chapters-chips") {
                                FlowRow(
                                    modifier = Modifier.animateItem(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    chapterEntries.forEach { (chapterId, name) ->
                                        val count = chapterCounts[chapterId] ?: 0
                                        val selected = chapterId in selectedChapterIds
                                        LintiFilterChip(
                                            selected = selected,
                                            onClick = {
                                                selectedChapterIds = if (selected) {
                                                    selectedChapterIds - chapterId
                                                } else {
                                                    selectedChapterIds + chapterId
                                                }
                                            },
                                            enabled = count > 0 || selected,
                                            label = "$name $count",
                                            modifier = Modifier.testTag("topic-chapter-${chapterId ?: "uncategorized"}"),
                                        )
                                    }
                                }
                            }
                        }
                        item(key = "topic-types-header") {
                            SectionHeader(title = "题型", modifier = Modifier.animateItem())
                        }
                        item(key = "topic-types-chips") {
                            FlowRow(
                                modifier = Modifier.animateItem(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                QuestionDisplayType.entries.forEach { displayType ->
                                    val count = countsByDisplayType[displayType] ?: 0
                                    val selected = displayType in selectedDisplayTypes
                                    LintiFilterChip(
                                        selected = selected && count > 0,
                                        onClick = {
                                            selectedDisplayTypes = if (selected) {
                                                selectedDisplayTypes - displayType
                                            } else {
                                                selectedDisplayTypes + displayType
                                            }
                                        },
                                        enabled = count > 0 || selected,
                                        label = "${displayType.shortLabel} $count",
                                        modifier = Modifier.testTag("topic-type-${displayType.name}"),
                                    )
                                }
                            }
                        }
                        item(key = "topic-counts-header") {
                            SectionHeader(title = "题量", modifier = Modifier.animateItem())
                        }
                        item(key = "topic-counts-chips") {
                            FlowRow(
                                modifier = Modifier.animateItem(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                countOptions.forEach { option ->
                                    LintiFilterChip(
                                        selected = selectedCount == option.count,
                                        onClick = { selectedCount = option.count },
                                        enabled = option.enabled,
                                        label = if (option.isAll) {
                                            "全部 ${option.count} 题"
                                        } else {
                                            "${option.count} 题"
                                        },
                                        modifier = Modifier.testTag("topic-count-${option.count}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (hasAnyQuestions) {
            Surface(color = palette.surface) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    ThinDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "可练 $availableCount 题",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (availableCount > 0) palette.primary else palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("topic-total"),
                            )
                        }
                        PrimaryActionButton(
                            text = "开始练习",
                            onClick = {
                                val count = selectedCount ?: return@PrimaryActionButton
                                if (availableCount <= 0) return@PrimaryActionButton
                                val displayTypes = selectedDisplayTypes
                                    .filterTo(linkedSetOf()) { (countsByDisplayType[it] ?: 0) > 0 }
                                if (onStartByDisplayType != null) {
                                    onStartByDisplayType(selectedBankIds, displayTypes, count, chapterFilter)
                                } else {
                                    onStart(
                                        selectedBankIds,
                                        displayTypes.mapTo(linkedSetOf()) { it.baseType },
                                        count,
                                        chapterFilter,
                                    )
                                }
                            },
                            enabled = availableCount > 0 && selectedCount != null,
                            modifier = Modifier.testTag("topic-start"),
                        )
                    }
                }
            }
        }
    }
}
