package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import com.xjb.linti.ui.components.HighlightableStemText
import com.xjb.linti.ui.components.LintiChoiceCard
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.LintiMarkdownText
import com.xjb.linti.ui.normalizeEliminationKey
import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.formatScore
import com.xjb.linti.ui.theme.LintiMotion

internal data class QuizPageSlice(
    val mode: PracticeMode,
    val recitingActive: Boolean,
    val reveal: Boolean,
    val canEliminate: Boolean,
    val currentAnswer: String,
    val committed: Boolean,
    val essayShown: Boolean,
    val feedbackVisible: Boolean,
    val outcome: QuestionOutcome,
    val mastered: Boolean,
    val recentHistory: List<Boolean>,
    val mistakeReason: MistakeReason?,
    val groupMembersWithIndex: List<Pair<Int, QuizQuestion>>,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuizQuestionPage(
    question: QuizQuestion,
    pageNumber: Int,
    totalQuestions: Int,
    isCurrentPage: Boolean,
    consecutiveCorrect: Int,
    pageState: QuizPageSlice,
    xPairQuiz: QuizUiState?,
    viewModel: LintiViewModel,
    fontScale: Float,
    noteRefresh: Int,
    eliminatedKeys: Set<String>,
    onSelectOption: (String) -> Unit,
    onToggleEliminate: (String) -> Unit,
    onOpenNote: () -> Unit,
    onNoteSaved: () -> Unit,
    onHighlightClearSheetChange: (Boolean) -> Unit,
    onInputFocusChanged: (Boolean) -> Unit,
    onFollowUpFocusChanged: (Boolean) -> Unit = {},
    allCommitted: Boolean,
    isLast: Boolean,
    correctCount: Int,
    wrongCount: Int,
    totalCount: Int,
    onWrongBook: () -> Unit,
    onBackToBank: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val reveal = pageState.reveal
    val canEliminate = pageState.canEliminate
    val currentAnswer = pageState.currentAnswer
    val essayShown = pageState.essayShown
    val feedbackVisible = pageState.feedbackVisible
    val outcome = pageState.outcome
    val groupMembersWithIndex = pageState.groupMembersWithIndex
    val groupPosition = remember(groupMembersWithIndex, question.questionId) {
        val idx = groupMembersWithIndex.indexOfFirst { it.second.questionId == question.questionId }
        if (idx >= 0) "${idx + 1}/${groupMembersWithIndex.size}" else null
    }
    val isXPair = question.isXPairMatch
    val (xPairFg, xPairBg) = xPairColors(palette)
    val streakPulse = remember { Animatable(1f) }
    LaunchedEffect(consecutiveCorrect) {
        if (consecutiveCorrect >= 3) {
            streakPulse.snapTo(0.88f)
            streakPulse.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isXPair && xPairQuiz != null) {
            XPairGroupHeader(
                currentQuestion = question,
                groupMembers = groupMembersWithIndex,
                quiz = xPairQuiz,
                outcomeProvider = viewModel::outcomeFor,
                fontScale = fontScale,
                onJumpToIndex = { targetIndex -> viewModel.goToQuestion(targetIndex) },
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                modifier = Modifier.align(Alignment.CenterVertically),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatusPill(
                    text = if (isXPair) question.displayType.shortLabel else question.type.label,
                    color = if (isXPair) xPairFg else palette.primary,
                    background = if (isXPair) xPairBg else palette.primaryPale,
                )
                if (!isXPair && question.groupType == QuestionGroupType.SHARED_OPTIONS && question.sharedStem.isNullOrBlank()) {
                    StatusPill(
                        text = if (groupPosition != null) "共用备选答案 $groupPosition" else "共用备选答案",
                        color = palette.primary,
                        background = palette.primaryPale,
                    )
                }
                if (question.origin == com.xjb.linti.domain.QuestionOrigin.AI_GENERATED) {
                    StatusPill("AI 出题", color = palette.aiAccent, background = palette.aiSoft)
                }
                if (pageState.mode == PracticeMode.EXAM) {
                    StatusPill(
                        text = "${formatScore(question.points)} 分",
                        color = palette.warning,
                        background = palette.warningSoft,
                    )
                }
            }
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedVisibility(
                    visible = consecutiveCorrect >= 3,
                    enter = fadeIn(tween(LintiMotion.QuickMillis)) + scaleIn(
                        initialScale = 0.85f,
                        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
                    ),
                    exit = fadeOut(tween(LintiMotion.QuickMillis)) + scaleOut(targetScale = 0.9f),
                ) {
                    Row(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = streakPulse.value
                                scaleY = streakPulse.value
                            }
                            .clip(CircleShape)
                            .background(palette.successSoft)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("quiz-streak-pill"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            Icons.Outlined.LocalFireDepartment,
                            contentDescription = null,
                            tint = palette.success,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "连对 ×$consecutiveCorrect",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.success,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = "$pageNumber / $totalQuestions",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1,
                )
                RecentHistoryDots(pageState.recentHistory)
                if (pageState.mode != PracticeMode.EXAM) {
                    val mastered = pageState.mastered
                    TextButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.toggleMastered(question.questionId)
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("quiz-mastered-toggle"),
                    ) {
                        Text(
                            text = if (mastered) "已斩" else "斩题",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (mastered) palette.warning else palette.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        val highlightsFlow = remember(question.questionId) {
            viewModel.observeQuestionHighlights(question.questionId)
        }
        val stemHighlights by highlightsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
        HighlightableStemText(
            stem = question.stem,
            spans = stemHighlights,
            style = scaledTextStyle(MaterialTheme.typography.bodyLarge, fontScale),
            onAddHighlight = { start, end, color ->
                viewModel.addQuestionHighlight(question.questionId, question.stem.length, start, end, color)
            },
            onClearHighlights = { viewModel.clearQuestionHighlights(question.questionId) },
            onClearSheetVisibilityChange = onHighlightClearSheetChange,
        )
        QuestionImages(question.images)
        when (question.type) {
            QuestionType.SINGLE, QuestionType.MULTI -> {
                val selectedLetters = remember(currentAnswer) { AnswerNormalizer.lettersIn(currentAnswer) }
                val correctLetters = remember(question.correctAnswer) { AnswerNormalizer.lettersIn(question.correctAnswer) }
                question.options.forEach { option ->
                    val optionKey = normalizeEliminationKey(option.label)
                    val upperLabel = option.label.uppercase()
                    QuizChoiceRow(
                        badge = option.label,
                        text = option.text,
                        selected = upperLabel in selectedLetters,
                        multiSelect = question.type == QuestionType.MULTI,
                        reveal = reveal,
                        correct = upperLabel in correctLetters,
                        fontScale = fontScale,
                        onClick = { onSelectOption(option.label) },
                        eliminated = optionKey in eliminatedKeys,
                        canEliminate = canEliminate,
                        onToggleEliminate = { onToggleEliminate(option.label) },
                        shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                    )
                }
            }

            QuestionType.JUDGE -> {
                val correctIsTrue = AnswerNormalizer.normalizeJudge(question.correctAnswer) == "true"
                QuizChoiceRow(
                    badge = "A",
                    text = "正确",
                    selected = currentAnswer == "true",
                    reveal = reveal,
                    correct = correctIsTrue,
                    fontScale = fontScale,
                    onClick = { onSelectOption("true") },
                    eliminated = "true" in eliminatedKeys,
                    canEliminate = canEliminate,
                    onToggleEliminate = { onToggleEliminate("true") },
                    shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                )
                QuizChoiceRow(
                    badge = "B",
                    text = "错误",
                    selected = currentAnswer == "false",
                    reveal = reveal,
                    correct = !correctIsTrue,
                    fontScale = fontScale,
                    onClick = { onSelectOption("false") },
                    eliminated = "false" in eliminatedKeys,
                    canEliminate = canEliminate,
                    onToggleEliminate = { onToggleEliminate("false") },
                    shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                )
            }

            QuestionType.FILL -> {
                OutlinedTextField(
                    value = currentAnswer,
                    onValueChange = { viewModel.setFillAnswer(question.questionId, it) },
                    label = { Text(if (question.acceptedAnswers.size > 1) "填写答案（每空用分号分隔）" else "填写答案") },
                    minLines = 1,
                    maxLines = 4,
                    readOnly = reveal,
                    enabled = !reveal,
                    textStyle = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!reveal && viewModel.canCommit(question.questionId)) {
                                viewModel.commitAnswer(question.questionId)
                            }
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onInputFocusChanged(it.isFocused) },
                )
            }
            QuestionType.ESSAY -> {
                val assessed = com.xjb.linti.domain.EssayAnswer.isAssessed(currentAnswer)
                EssayAnswerContent(
                    answer = com.xjb.linti.domain.EssayAnswer.text(currentAnswer),
                    reference = question.correctAnswer,
                    shown = essayShown,
                    assessed = assessed,
                    correct = assessed && com.xjb.linti.domain.EssayAnswer.isCorrect(currentAnswer),
                    reciting = pageState.recitingActive,
                    fontScale = fontScale,
                    onAnswer = { viewModel.setFillAnswer(question.questionId, it) },
                    onReveal = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.revealEssay(question.questionId)
                    },
                    onAssess = { isCorrect ->
                        haptic.performHapticFeedback(
                            if (isCorrect) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress,
                        )
                        viewModel.assessEssay(question.questionId, isCorrect)
                    },
                    onInputFocusChanged = onInputFocusChanged,
                )
            }
        }
        AnimatedVisibility(
            visible = feedbackVisible,
            enter = fadeIn(tween(LintiMotion.TransitionMillis)) + expandVertically(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = ExitTransition.None,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AnswerFeedback(
                    question = question,
                    outcome = outcome,
                    userAnswer = currentAnswer,
                    viewModel = viewModel,
                    fontScale = fontScale,
                    noteRefresh = noteRefresh,
                    showAnswerSummary = question.type != QuestionType.ESSAY,
                    reciting = pageState.recitingActive,
                    mistakeReason = pageState.mistakeReason,
                    onSelectMistakeReason = { reason ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.setMistakeReason(question.questionId, reason)
                    },
                    showRelatedQuizButton = pageState.mode != PracticeMode.EXAM && isCurrentPage,
                    onOpenNote = onOpenNote,
                )
                if (pageState.mode != PracticeMode.EXAM) {
                    Box(
                        modifier = Modifier.onFocusChanged { focusState ->
                            if (isCurrentPage) onFollowUpFocusChanged(focusState.hasFocus)
                        },
                    ) {
                        AiExplanationSection(
                            questionId = question.questionId,
                            viewModel = viewModel,
                            onSavedToNote = onNoteSaved,
                        )
                    }
                }
            }
        }
        if (pageState.mode != PracticeMode.EXAM && allCommitted && isLast) {
            RoundCompleteCard(
                correct = correctCount,
                wrong = wrongCount,
                total = totalCount,
                onWrongBook = onWrongBook,
                onBackToBank = onBackToBank,
            )
        }
    }
}

@Composable
internal fun XPairGroupHeader(
    currentQuestion: QuizQuestion,
    groupMembers: List<Pair<Int, QuizQuestion>>,
    quiz: QuizUiState,
    outcomeProvider: (Long) -> QuestionOutcome,
    fontScale: Float,
    onJumpToIndex: (Int) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val (xPairFg, xPairBg) = xPairColors(palette)
    val members = groupMembers.ifEmpty {
        val fallbackIdx = quiz.questions.indexOfFirst { it.questionId == currentQuestion.questionId }.coerceAtLeast(0)
        listOf(fallbackIdx to currentQuestion)
    }
    val currentPos = members.indexOfFirst { it.second.questionId == currentQuestion.questionId }.coerceAtLeast(0) + 1
    var stemExpanded by rememberSaveable(quiz.sessionToken, currentQuestion.groupId ?: currentQuestion.questionId) {
        mutableStateOf(false)
    }
    val sharedStem = currentQuestion.sharedStem?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(xPairBg.copy(alpha = if (palette.background.luminance() < 0.25f) 0.72f else 0.8f))
            .border(1.dp, xPairFg.copy(alpha = 0.24f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("quiz-xpair-header"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "X型配对 · 共用备选答案",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = xPairFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "第 $currentPos / ${members.size} 小题",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = palette.textSecondary,
                maxLines = 1,
            )
        }
        if (members.size > 1) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val revealCorrectness = quiz.mode != PracticeMode.EXAM || quiz.config.showAnswerAfterAnswer
                members.forEachIndexed { idx, (sessionIndex, member) ->
                    val isCurrent = member.questionId == currentQuestion.questionId
                    val isCommitted = member.questionId in quiz.committedIds && quiz.revealed(member.questionId)
                    val outcome = if (isCommitted && revealCorrectness) outcomeProvider(member.questionId) else QuestionOutcome.UNANSWERED
                    val dotColor = when {
                        outcome == QuestionOutcome.CORRECT -> palette.success
                        outcome == QuestionOutcome.WRONG -> palette.error
                        isCurrent -> xPairFg
                        else -> Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onJumpToIndex(sessionIndex)
                            }
                            .testTag("quiz-xpair-sibling-${idx + 1}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isCurrent) xPairFg else palette.surface.copy(alpha = 0.9f))
                                .border(
                                    width = 1.dp,
                                    color = if (isCurrent) xPairFg else xPairFg.copy(alpha = 0.25f),
                                    shape = CircleShape,
                                )
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (dotColor != Color.Transparent && !isCurrent) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                            Text(
                                text = "${idx + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCurrent) palette.onPrimary else palette.textPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (sharedStem != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        stemExpanded = !stemExpanded
                    }
                    .padding(horizontal = 4.dp)
                    .testTag("quiz-xpair-stem-toggle"),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (stemExpanded) "收起共用说明" else "展开共用说明",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = xPairFg,
                )
            }
            AnimatedVisibility(visible = stemExpanded) {
                SelectionContainer {
                    Text(
                        text = sharedStem,
                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
                        color = palette.textPrimary,
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .testTag("quiz-xpair-shared-stem"),
                    )
                }
            }
        }
    }
}

@Composable
internal fun EssayAnswerContent(
    answer: String, reference: String, shown: Boolean, assessed: Boolean, reciting: Boolean, correct: Boolean = false,
    fontScale: Float = 1f,
    onAnswer: (String) -> Unit, onReveal: () -> Unit, onAssess: (Boolean) -> Unit,
    onInputFocusChanged: (Boolean) -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    if (!reciting) {
        OutlinedTextField(
            value = answer,
            onValueChange = onAnswer,
            label = { Text("你的答案（可不填）") },
            readOnly = shown,
            minLines = 2,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onInputFocusChanged(it.isFocused) },
            textStyle = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
        )
    }
    if (!shown) {
        PrimaryActionButton(text = "看参考答案", onClick = onReveal, modifier = Modifier.fillMaxWidth())
    } else {
        LintiCard(
            containerColor = palette.surfaceLow,
            shapeRadius = 16.dp,
        ) {
            SelectionContainer {
                Text(
                    text = "参考答案：$reference",
                    style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                    color = palette.textPrimary,
                )
            }
        }
        if (!assessed && !reciting) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedActionButton(
                    text = "没答对",
                    onClick = { onAssess(false) },
                    modifier = Modifier.weight(1f),
                )
                PrimaryActionButton(
                    text = "答对",
                    onClick = { onAssess(true) },
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (assessed) {
            StatusPill(
                text = if (correct) "已自评：答对" else "已自评：没答对",
                color = if (correct) palette.success else palette.error,
                background = if (correct) palette.successSoft else palette.errorSoft,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun QuizChoiceRow(
    badge: String,
    text: String,
    selected: Boolean,
    multiSelect: Boolean = false,
    reveal: Boolean,
    correct: Boolean,
    fontScale: Float,
    onClick: () -> Unit,
    eliminated: Boolean = false,
    canEliminate: Boolean = false,
    onToggleEliminate: (() -> Unit)? = null,
    shakeOnWrong: Boolean = false,
) {
    LintiChoiceCard(
        label = badge,
        text = text,
        selected = selected,
        multiSelect = multiSelect,
        reveal = reveal,
        correct = correct,
        textStyle = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
        modifier = Modifier.testTag("quiz-option-$badge"),
        eliminated = eliminated,
        canEliminate = canEliminate,
        onToggleEliminate = onToggleEliminate,
        shakeOnWrong = shakeOnWrong,
        onClick = onClick,
    )
}

// Kotlin 2.0 lint 误报：value 已在 producer 内赋值（含 collect 回调）
@Composable
private fun RecentHistoryDots(history: List<Boolean>) {
    if (history.isEmpty()) return
    val dots = history.takeLast(5)
    val correctCount = dots.count { it }
    val wrongCount = dots.size - correctCount
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier
            .semantics {
                contentDescription = "历史最近 ${dots.size} 次：对 $correctCount 错 $wrongCount"
            }
            .testTag("quiz-recent-history-dots"),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dots.forEach { isCorrect ->
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (isCorrect) palette.success else palette.error),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun AnswerFeedback(
    question: QuizQuestion,
    outcome: QuestionOutcome,
    userAnswer: String,
    viewModel: LintiViewModel,
    fontScale: Float,
    noteRefresh: Int,
    showAnswerSummary: Boolean = true,
    reciting: Boolean = false,
    mistakeReason: MistakeReason? = null,
    onSelectMistakeReason: (MistakeReason?) -> Unit = {},
    showRelatedQuizButton: Boolean = false,
    onOpenNote: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val stats = viewModel.attemptStatsFor(question.questionId)
    val note by produceState(
        initialValue = "",
        key1 = question.questionId,
        key2 = noteRefresh,
    ) {
        value = viewModel.loadNote(question.questionId)
    }
    val relatedIds by produceState(
        initialValue = emptyList<Long>(),
        key1 = question.questionId,
        key2 = showRelatedQuizButton,
    ) {
        value = if (showRelatedQuizButton) viewModel.findRelatedQuestionIds(question.questionId) else emptyList()
    }
    val accent = when (outcome) {
        QuestionOutcome.CORRECT -> palette.success
        QuestionOutcome.WRONG -> palette.error
        else -> if (reciting) palette.primary else palette.textSecondary
    }
    val headerBg = when (outcome) {
        QuestionOutcome.CORRECT -> palette.successSoft
        QuestionOutcome.WRONG -> palette.errorSoft
        else -> if (reciting) palette.primaryPale else palette.surfaceContainer
    }
    LintiCard(
        containerColor = palette.surface,
        borderColor = accent.copy(alpha = 0.28f),
        shapeRadius = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 顶部清晰语义判分条，窄屏/大字号自动换行不挤压标题
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(headerBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (showAnswerSummary || outcome != QuestionOutcome.UNANSWERED) {
                    Text(
                        text = when (outcome) {
                            QuestionOutcome.CORRECT -> "回答正确"
                            QuestionOutcome.WRONG -> "回答错误"
                            else -> if (reciting) "背题参考" else "尚未作答"
                        },
                        style = scaledTextStyle(MaterialTheme.typography.titleMedium, fontScale),
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .padding(end = 8.dp),
                    )
                }
                Text(
                    text = "本人作答 ${stats.total} 次 · 正确率 ${formatPercent(stats.accuracy)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            if (outcome == QuestionOutcome.WRONG) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("quiz-mistake-reason-row"),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    MistakeReason.entries.forEach { reason ->
                        val selected = mistakeReason == reason
                        LintiFilterChip(
                            selected = selected,
                            onClick = { onSelectMistakeReason(if (selected) null else reason) },
                            label = reason.label,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quiz-mistake-reason-${reason.name.lowercase()}"),
                        )
                    }
                }
            }
            if (showAnswerSummary) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "正确答案：" + AnswerNormalizer.displayAnswer(question.type, question.correctAnswer),
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.success,
                    )
                    if (userAnswer.isNotBlank()) {
                        Text(
                            text = "你的答案：" + AnswerNormalizer.displayAnswer(question.type, userAnswer),
                            style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                            color = when (outcome) {
                                QuestionOutcome.CORRECT -> palette.success
                                QuestionOutcome.WRONG -> palette.error
                                QuestionOutcome.UNANSWERED -> palette.textSecondary
                            },
                        )
                    }
                }
            }
            ThinDivider()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "解析",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                SelectionContainer {
                    LintiMarkdownText(
                        markdown = if (question.explanation.isBlank()) "暂无解析" else question.explanation,
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                        color = palette.textPrimary,
                    )
                }
            }
            ThinDivider()
            val noteLines = note.lines().filter { it.isNotBlank() }
            val notePreview = noteLines.take(4).joinToString("\n")
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "笔记",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onOpenNote,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(if (notePreview.isBlank()) "添加" else "编辑")
                    }
                }
                if (notePreview.isNotBlank()) {
                    LintiMarkdownText(
                        markdown = if (noteLines.size > 4) "$notePreview\n…" else notePreview,
                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
                        color = palette.textPrimary,
                    )
                }
            }
            if (showRelatedQuizButton && relatedIds.isNotEmpty()) {
                OutlinedActionButton(
                    text = "刷相似题 (${relatedIds.size})",
                    onClick = { viewModel.startRelatedQuiz(question.bankId, relatedIds) },
                    modifier = Modifier.fillMaxWidth().testTag("quiz-related-button"),
                )
            }
        }
    }
}

@Composable
private fun RoundCompleteCard(
    correct: Int,
    wrong: Int,
    total: Int,
    onWrongBook: () -> Unit,
    onBackToBank: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val accuracy = if (total == 0) 0.0 else correct.toDouble() / total
    val badgeColor = when {
        total == 0 -> palette.heroSecondary
        accuracy >= 0.8 -> palette.heroSuccess
        accuracy >= 0.6 -> palette.heroWarning
        else -> palette.heroError
    }
    val entryScale = remember { Animatable(0.94f) }
    val entryAlpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        entryAlpha.animateTo(1f, tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut))
    }
    LaunchedEffect(Unit) {
        entryScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        )
    }
    LintiCard(
        modifier = Modifier.graphicsLayer {
            scaleX = entryScale.value
            scaleY = entryScale.value
            alpha = entryAlpha.value
        },
        containerColor = palette.heroContainer,
        shapeRadius = 22.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "本轮完成",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onHeroContainer,
                    )
                    Text(
                        text = "对 $correct · 错 $wrong · 正确率 ${formatPercent(accuracy)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.heroSecondary,
                    )
                }
                StatusPill(
                    text = formatPercent(accuracy),
                    color = badgeColor,
                    background = badgeColor.copy(alpha = 0.18f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (wrong > 0) {
                    PrimaryActionButton(
                        text = "查看错题",
                        onClick = onWrongBook,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedActionButton(
                    text = "返回题库",
                    onClick = onBackToBank,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
