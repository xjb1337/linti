package com.xjb.linti.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.displayType
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.theme.LocalLintiPalette

enum class AnswerSheetFilter(val label: String) {
    ALL("全部"),
    UNANSWERED("未做"),
    WRONG("错题"),
    FLAGGED("已标星"),
    EXAM_UNANSWERED("未答"),
    EXAM_ANSWERED("已答"),
    EXAM_FLAGGED("标记"),
}

enum class AnswerSheetCellState {
    CORRECT,
    WRONG,
    ANSWERED,
    UNANSWERED,
}

data class AnswerSheetEntry(
    val index: Int,
    val questionId: Long,
    val state: AnswerSheetCellState,
    val current: Boolean,
    val flagged: Boolean,
    val bookmarked: Boolean,
    val type: QuestionType = QuestionType.SINGLE,
    val displayType: QuestionDisplayType = QuestionDisplayType.fromBase(type),
) {
    val marked: Boolean get() = flagged || bookmarked
}

data class AnswerSheetTypeSection(
    val type: QuestionType,
    val title: String,
    val entries: List<AnswerSheetEntry>,
    val displayType: QuestionDisplayType = QuestionDisplayType.fromBase(type),
)

fun questionTypeSectionTitle(type: QuestionType): String =
    QuestionDisplayType.fromBase(type).label

fun questionDisplayTypeSectionTitle(displayType: QuestionDisplayType): String =
    displayType.label

fun groupAnswerSheetEntriesByType(
    entries: List<AnswerSheetEntry>,
): List<AnswerSheetTypeSection> {
    if (entries.isEmpty()) return emptyList()
    val grouped = entries.groupBy { it.displayType }
    return QuestionDisplayType.entries.mapNotNull { displayType ->
        val items = grouped[displayType]?.sortedBy { it.index }.orEmpty()
        if (items.isEmpty()) {
            null
        } else {
            AnswerSheetTypeSection(
                type = displayType.baseType,
                title = questionDisplayTypeSectionTitle(displayType),
                entries = items,
                displayType = displayType,
            )
        }
    }
}

fun availableAnswerSheetFilters(isExam: Boolean): List<AnswerSheetFilter> =
    if (isExam) {
        listOf(
            AnswerSheetFilter.ALL,
            AnswerSheetFilter.EXAM_UNANSWERED,
            AnswerSheetFilter.EXAM_ANSWERED,
            AnswerSheetFilter.EXAM_FLAGGED,
        )
    } else {
        listOf(
            AnswerSheetFilter.ALL,
            AnswerSheetFilter.UNANSWERED,
            AnswerSheetFilter.WRONG,
            AnswerSheetFilter.FLAGGED,
        )
    }

fun buildAnswerSheetEntries(
    quiz: QuizUiState,
    outcomeProvider: (Long) -> QuestionOutcome,
): List<AnswerSheetEntry> {
    val revealCorrectness = quiz.mode != PracticeMode.EXAM || quiz.config.showAnswerAfterAnswer
    return quiz.questions.mapIndexed { index, question ->
        val questionId = question.questionId
        val rawAnswer = quiz.answers[questionId].orEmpty()
        val answered = rawAnswer.isNotBlank() &&
            (question.type != QuestionType.ESSAY || EssayAnswer.isAssessed(rawAnswer))
        val revealed = questionId in quiz.committedIds && quiz.revealed(questionId)
        val cellState = when {
            revealed && revealCorrectness -> when (outcomeProvider(questionId)) {
                QuestionOutcome.CORRECT -> if (questionId in quiz.answerViewedIds) {
                    AnswerSheetCellState.ANSWERED
                } else {
                    AnswerSheetCellState.CORRECT
                }
                QuestionOutcome.WRONG -> AnswerSheetCellState.WRONG
                QuestionOutcome.UNANSWERED -> if (answered) AnswerSheetCellState.ANSWERED else AnswerSheetCellState.UNANSWERED
            }
            answered -> AnswerSheetCellState.ANSWERED
            else -> AnswerSheetCellState.UNANSWERED
        }
        AnswerSheetEntry(
            index = index,
            questionId = questionId,
            state = cellState,
            current = index == quiz.currentIndex,
            flagged = questionId in quiz.flaggedIds,
            bookmarked = questionId in quiz.bookmarkedIds,
            type = question.type,
            displayType = question.displayType,
        )
    }
}

fun filterAnswerSheetEntries(
    entries: List<AnswerSheetEntry>,
    filter: AnswerSheetFilter,
): List<AnswerSheetEntry> = when (filter) {
    AnswerSheetFilter.ALL -> entries
    AnswerSheetFilter.UNANSWERED, AnswerSheetFilter.EXAM_UNANSWERED ->
        entries.filter { it.state == AnswerSheetCellState.UNANSWERED }
    AnswerSheetFilter.WRONG ->
        entries.filter { it.state == AnswerSheetCellState.WRONG }
    AnswerSheetFilter.FLAGGED ->
        entries.filter { it.marked }
    AnswerSheetFilter.EXAM_ANSWERED ->
        entries.filter { it.state != AnswerSheetCellState.UNANSWERED }
    AnswerSheetFilter.EXAM_FLAGGED ->
        entries.filter { it.flagged }
}

fun countAnswerSheetFilter(
    entries: List<AnswerSheetEntry>,
    filter: AnswerSheetFilter,
): Int = filterAnswerSheetEntries(entries, filter).size

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuizAnswerSheetModal(
    quiz: QuizUiState,
    outcomeProvider: (Long) -> QuestionOutcome,
    isSubmitting: Boolean,
    onSelectQuestion: (Int) -> Unit,
    onSubmitExam: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = LocalLintiPalette.current.surface,
        contentColor = LocalLintiPalette.current.textPrimary,
    ) {
        QuizAnswerSheetModalContent(
            quiz = quiz,
            outcomeProvider = outcomeProvider,
            isSubmitting = isSubmitting,
            onSelectQuestion = { index ->
                onSelectQuestion(index)
                onDismiss()
            },
            onSubmitExam = {
                onDismiss()
                onSubmitExam()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun QuizAnswerSheetModalContent(
    quiz: QuizUiState,
    outcomeProvider: (Long) -> QuestionOutcome,
    isSubmitting: Boolean,
    onSelectQuestion: (Int) -> Unit,
    onSubmitExam: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isExam = quiz.mode == PracticeMode.EXAM
    val filters = remember(isExam) { availableAnswerSheetFilters(isExam) }
    var selectedFilter by remember(quiz.sessionToken, isExam) { mutableStateOf(AnswerSheetFilter.ALL) }
    val entries = remember(quiz, outcomeProvider) { buildAnswerSheetEntries(quiz, outcomeProvider) }
    val filteredEntries = remember(entries, selectedFilter) { filterAnswerSheetEntries(entries, selectedFilter) }
    val sections = remember(filteredEntries) { groupAnswerSheetEntriesByType(filteredEntries) }
    val correctCount = entries.count { it.state == AnswerSheetCellState.CORRECT }
    val wrongCount = entries.count { it.state == AnswerSheetCellState.WRONG }
    val answeredTotal = entries.count { it.state != AnswerSheetCellState.UNANSWERED }
    val revealCorrectness = !isExam || quiz.config.showAnswerAfterAnswer

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .testTag("quiz-answer-sheet-modal"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "答题卡",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                )
                Text(
                    text = if (isExam) {
                        "已答 $answeredTotal / ${entries.size}"
                    } else {
                        "对 $correctCount · 错 $wrongCount · 未做 ${entries.size - answeredTotal}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭答题卡", tint = palette.textSecondary)
            }
        }

        AnswerSheetFilterRow(
            filters = filters,
            entries = entries,
            selectedFilter = selectedFilter,
            onSelectFilter = { selectedFilter = it },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModalLegendDot(label = "当前", color = palette.primary, outlined = true)
            if (revealCorrectness) {
                ModalLegendDot(label = "对", color = palette.success)
                ModalLegendDot(label = "错", color = palette.error)
            } else {
                ModalLegendDot(label = "已答", color = palette.primary)
            }
            ModalLegendDot(label = "未做", color = palette.textTertiary)
            ModalLegendDot(label = "标记", color = palette.warning)
        }

        if (filteredEntries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .testTag("answer-sheet-empty"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无${selectedFilter.label}题目",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                )
            }
        } else {
            val sheetMaxGridHeight = (LocalConfiguration.current.screenHeightDp * 0.52f).dp.coerceIn(220.dp, 520.dp)
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 48.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = sheetMaxGridHeight)
                    .testTag("answer-sheet-grid"),
                contentPadding = PaddingValues(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                sections.forEachIndexed { sectionIndex, section ->
                    item(
                        key = "section-${section.displayType.name}",
                        contentType = "answer_sheet_section",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        AnswerSheetSectionHeader(
                            section = section,
                            isFirst = sectionIndex == 0,
                        )
                    }
                    items(section.entries, key = { it.questionId }, contentType = { "answer_sheet_cell" }) { entry ->
                        ModalAnswerCell(
                            entry = entry,
                            showDot = if (isExam) entry.flagged else entry.marked,
                            onClick = { onSelectQuestion(entry.index) },
                        )
                    }
                }
            }
        }

        if (isExam) {
            ThinDivider()
            PrimaryActionButton(
                text = if (isSubmitting) "正在判分…" else "立即交卷",
                enabled = !isSubmitting,
                onClick = onSubmitExam,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("answer-sheet-submit-exam"),
            )
        }
    }
}

@Composable
internal fun AnswerSheetFilterRow(
    filters: List<AnswerSheetFilter>,
    entries: List<AnswerSheetEntry>,
    selectedFilter: AnswerSheetFilter,
    onSelectFilter: (AnswerSheetFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        filters.forEach { filter ->
            val count = countAnswerSheetFilter(entries, filter)
            val active = selectedFilter == filter
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .clickable { onSelectFilter(filter) }
                    .semantics {
                        role = Role.Tab
                        selected = active
                    }
                    .testTag("answer-sheet-filter-${filter.name}"),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (active) palette.primary else palette.surfaceContainer,
                    border = if (active) null else BorderStroke(1.dp, palette.line.copy(alpha = 0.7f)),
                ) {
                    Text(
                        text = "${filter.label} $count",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) palette.onPrimary else palette.textSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AnswerSheetSectionHeader(
    section: AnswerSheetTypeSection,
    isFirst: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val accent = if (section.displayType == QuestionDisplayType.X_PAIR) {
        if (palette.background.luminance() < 0.25f) Color(0xFF5EEAD4) else Color(0xFF0F766E)
    } else {
        palette.primary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (isFirst) 2.dp else 10.dp)
            .semantics { heading() }
            .testTag("answer-sheet-section-${section.displayType.name}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = section.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = palette.textPrimary,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = "${section.entries.size} 题",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
        )
    }
}

@Composable
private fun ModalLegendDot(
    label: String,
    color: Color,
    outlined: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .then(
                    if (outlined) {
                        Modifier.border(1.5.dp, color, CircleShape)
                    } else {
                        Modifier.background(color)
                    },
                ),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = LocalLintiPalette.current.textSecondary,
        )
    }
}

@Composable
private fun ModalAnswerCell(
    entry: AnswerSheetEntry,
    showDot: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val background = when (entry.state) {
        AnswerSheetCellState.CORRECT -> palette.successSoft
        AnswerSheetCellState.WRONG -> palette.errorSoft
        AnswerSheetCellState.ANSWERED -> palette.primarySoft
        AnswerSheetCellState.UNANSWERED -> palette.surfaceContainer
    }
    val textColor = when (entry.state) {
        AnswerSheetCellState.CORRECT -> palette.success
        AnswerSheetCellState.WRONG -> palette.error
        AnswerSheetCellState.ANSWERED -> palette.primary
        AnswerSheetCellState.UNANSWERED -> palette.textSecondary
    }
    val borderColor = if (entry.current) palette.primary else Color.Transparent
    val number = entry.index + 1
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag("answer-sheet-cell-$number")
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = buildString {
                    append("第"); append(number); append("题")
                    append(
                        when (entry.state) {
                            AnswerSheetCellState.CORRECT -> "，答对"
                            AnswerSheetCellState.WRONG -> "，答错"
                            AnswerSheetCellState.ANSWERED -> "，已答"
                            AnswerSheetCellState.UNANSWERED -> "，未做"
                        },
                    )
                    if (entry.current) append("，当前题")
                    if (showDot) append("，已标记")
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(background)
                .then(
                    if (entry.current) {
                        Modifier.border(2.dp, borderColor, CircleShape)
                    } else {
                        Modifier.border(1.dp, palette.line.copy(alpha = 0.5f), CircleShape)
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (entry.current) FontWeight.Bold else FontWeight.Medium,
                color = textColor,
            )
        }
        if (showDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(palette.warning)
                    .border(1.dp, palette.surface, CircleShape)
                    .testTag("answer-sheet-mark-$number"),
            )
        }
    }
}
