package com.xjb.linti.ui.components

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import com.xjb.linti.ui.theme.LintiPressIndication
import com.xjb.linti.ui.theme.LocalLintiPalette

enum class AnswerSheetFilter(val label: String) {
    ALL("全部"),
    UNANSWERED("未做"),
    WRONG("错题"),
    PENDING("待确认"),
    FLAGGED("标疑"),
    BOOKMARKED("收藏"),
    EXAM_UNANSWERED("未答"),
    EXAM_ANSWERED("已答"),
    EXAM_FLAGGED("标疑"),
}

enum class AnswerSheetCellState {
    PENDING,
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
)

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
            AnswerSheetFilter.PENDING,
            AnswerSheetFilter.WRONG,
            AnswerSheetFilter.FLAGGED,
            AnswerSheetFilter.BOOKMARKED,
        )
    }

fun buildAnswerSheetEntries(
    quiz: QuizUiState,
    outcomeProvider: (Long) -> QuestionOutcome,
): List<AnswerSheetEntry> {
    val revealCorrectness = quiz.mode != PracticeMode.EXAM || quiz.config.showAnswerAfterAnswer
    return quiz.questions.mapIndexed { index, question ->
        val questionId = question.questionId
        val answered = quiz.hasResponse(question)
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
            quiz.mode != PracticeMode.EXAM && questionId !in quiz.committedIds &&
                (answered || questionId in quiz.essayRevealedIds) -> AnswerSheetCellState.PENDING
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
        entries.filter { it.flagged }
    AnswerSheetFilter.BOOKMARKED -> entries.filter { it.bookmarked }
    AnswerSheetFilter.PENDING -> entries.filter { it.state == AnswerSheetCellState.PENDING }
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
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = LocalConfiguration.current.screenHeightDp < 660 ||
            androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f,
    )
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
    val answeredTotal = if (isExam) quiz.answeredCount else quiz.committedIds.size
    val grid = rememberLazyGridState()
    var jumping by remember { mutableStateOf(false) }
    var number by remember { mutableStateOf("") }
    val destination = number.toIntOrNull()?.takeIf { it in 1..entries.size }
    val nextMissing = entries.firstOrNull { it.index > quiz.currentIndex && it.state == AnswerSheetCellState.UNANSWERED }
        ?: entries.firstOrNull { it.state == AnswerSheetCellState.UNANSWERED }
    LaunchedEffect(selectedFilter, quiz.currentIndex) {
        var item = 0
        for (section in sections) {
            val index = section.entries.indexOfFirst { it.current }
            if (index >= 0) {
                grid.scrollToItem(if (index == 0) item else item + 1 + index)
                return@LaunchedEffect
            }
            item += section.entries.size + 1
        }
        if (filteredEntries.isNotEmpty()) grid.scrollToItem(0)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp)
            .testTag("quiz-answer-sheet-modal"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "答题卡 · 第 " + (quiz.currentIndex + 1) + " 题",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                )
                Text(
                    text = if (isExam) {
                        "已答 $answeredTotal / ${entries.size}"
                    } else {
                        "已做 $answeredTotal / " + entries.size + " · 对 $correctCount · 错 $wrongCount"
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
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (jumping) {
                OutlinedTextField(
                    number, { number = it.filter(Char::isDigit).take(7) },
                    label = { Text("1–" + entries.size) }, singleLine = true,
                    modifier = Modifier.width(112.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                TextButton(enabled = destination != null, onClick = { destination?.let { onSelectQuestion(it - 1) } }) {
                    Text("跳转")
                }
                TextButton(onClick = { jumping = false }) { Text("取消") }
            } else {
                TextButton(onClick = { jumping = true }) { Text("跳转题号") }
                TextButton(enabled = nextMissing != null, onClick = { nextMissing?.let { onSelectQuestion(it.index) } }) {
                    Text("下一道未做 →")
                }
                if (isExam) {
                    TextButton(enabled = !isSubmitting, onClick = onSubmitExam) { Text("交卷") }
                }
            }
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
            val sheetMaxGridHeight = (LocalConfiguration.current.screenHeightDp * 0.62f).dp.coerceIn(220.dp, 600.dp)
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(minSize = 48.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = sheetMaxGridHeight)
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
                            showDot = entry.flagged,
                            onClick = { onSelectQuestion(entry.index) },
                        )
                    }
                }
            }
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
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = LintiPressIndication.Button,
                        onClick = { onSelectFilter(filter) },
                    )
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
        palette.xPairAccent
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
private fun ModalAnswerCell(
    entry: AnswerSheetEntry,
    showDot: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val background = when (entry.state) {
        AnswerSheetCellState.PENDING -> palette.warning.copy(alpha = 0.13f)
        AnswerSheetCellState.CORRECT -> palette.successSoft
        AnswerSheetCellState.WRONG -> palette.errorSoft
        AnswerSheetCellState.ANSWERED -> palette.primarySoft
        AnswerSheetCellState.UNANSWERED -> palette.surfaceContainer
    }
    val textColor = when (entry.state) {
        AnswerSheetCellState.PENDING -> palette.warning
        AnswerSheetCellState.CORRECT -> palette.success
        AnswerSheetCellState.WRONG -> palette.error
        AnswerSheetCellState.ANSWERED -> palette.primary
        AnswerSheetCellState.UNANSWERED -> palette.textSecondary
    }
    val borderColor = when {
        entry.current -> palette.primary
        entry.state == AnswerSheetCellState.CORRECT -> palette.success.copy(alpha = 0.45f)
        entry.state == AnswerSheetCellState.WRONG -> palette.error.copy(alpha = 0.45f)
        else -> palette.line.copy(alpha = 0.5f)
    }
    val number = entry.index + 1
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LintiPressIndication.Button,
                onClick = onClick,
            )
            .testTag("answer-sheet-cell-$number")
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = buildString {
                    append("第"); append(number); append("题")
                    append(
                        when (entry.state) {
                            AnswerSheetCellState.PENDING -> "，待确认"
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
                .border(
                    width = if (entry.current) 2.dp else 1.dp,
                    color = borderColor,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = when {
                    entry.current -> FontWeight.Bold
                    entry.state == AnswerSheetCellState.CORRECT || entry.state == AnswerSheetCellState.WRONG -> FontWeight.SemiBold
                    else -> FontWeight.Medium
                },
                color = textColor,
            )
        }
        if (entry.state == AnswerSheetCellState.PENDING) {
            Text("…", Modifier.align(Alignment.BottomCenter), color = textColor, style = MaterialTheme.typography.labelSmall)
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
