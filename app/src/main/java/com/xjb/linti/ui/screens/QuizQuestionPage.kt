package com.xjb.linti.ui.screens

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import android.annotation.SuppressLint
import com.xjb.linti.ui.components.HighlightableStemText
import com.xjb.linti.ui.components.LintiChoiceCard
import com.xjb.linti.ui.components.LintiChoiceCardStyle
import com.xjb.linti.ui.components.LintiChoiceResult
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.LintiMarkdownText
import com.xjb.linti.ui.components.defaultLintiChoiceResult
import com.xjb.linti.ui.normalizeEliminationKey
import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.bestOnColor
import kotlinx.coroutines.launch

internal data class QuizPageSlice(
    val mode: PracticeMode,
    val recitingActive: Boolean,
    val reveal: Boolean,
    val canEliminate: Boolean,
    val currentAnswer: String,
    val committed: Boolean,
    val strictExam: Boolean,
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
    highlightMode: Boolean? = null,
    onHighlightModeChange: ((Boolean) -> Unit)? = null,
    materialExpanded: Boolean? = null,
    onMaterialExpandedChange: ((Boolean) -> Unit)? = null,
    hasNote: Boolean = false,
    scratchpadOpen: Boolean = false,
    onOpenScratchpad: (() -> Unit)? = null,
    onOpenQuickNote: (() -> Unit)? = null,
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
    var localHighlightMode by rememberSaveable(question.questionId) { mutableStateOf(false) }
    val resolvedHighlightMode = highlightMode ?: localHighlightMode
    val updateHighlightMode: (Boolean) -> Unit = { next ->
        if (highlightMode == null) localHighlightMode = next
        onHighlightModeChange?.invoke(next)
    }
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val scrolling by scrollState.interactionSource.collectIsDraggedAsState()
    val ai = com.xjb.linti.ui.components.LocalAiFollowUpCoordinator.current
    // 只跟随已经读到底部的用户，向上翻阅时保留阅读位置。
    LaunchedEffect(question.questionId, isCurrentPage, feedbackVisible) {
        if (isCurrentPage && feedbackVisible) {
            var lastMax = scrollState.maxValue
            snapshotFlow { scrollState.maxValue }.collectLatest { end ->
                val wasAtEnd = lastMax in 1 until Int.MAX_VALUE && scrollState.value >= lastMax - 2
                lastMax = end
                if (wasAtEnd && end > scrollState.value && !scrolling && !scrollState.isScrollInProgress &&
                    ai?.stateFor(question.questionId)?.loading == true
                ) {
                    scrollState.scrollTo(end)
                }
            }
        }
    }
    var viewportTop by remember { mutableStateOf(0f) }
    var viewportBottom by remember { mutableStateOf(0f) }
    var feedbackTop by remember { mutableStateOf<Float?>(null) }
    val hasUserAnswer = currentAnswer.isNotBlank()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val isResultOutOfView = feedbackTop?.let { top ->
        top > viewportBottom - with(density) { 48.dp.toPx() }
    } == true
    LaunchedEffect(feedbackVisible, question.questionId) {
        if (!feedbackVisible) feedbackTop = null
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                viewportTop = position.y
                viewportBottom = position.y + coordinates.size.height
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = if (feedbackVisible) 76.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isXPair && xPairQuiz != null) {
                XPairGroupHeader(
                    currentQuestion = question,
                    groupMembers = groupMembersWithIndex,
                    quiz = xPairQuiz,
                    outcomeProvider = viewModel::outcomeFor,
                    fontScale = fontScale,
                    onJumpToIndex = { targetIndex -> viewModel.goToQuestion(targetIndex) },
                    materialExpanded = materialExpanded,
                    onMaterialExpandedChange = onMaterialExpandedChange,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isXPair) {
                    QuizTypeBadge(
                        text = question.type.label,
                        color = palette.primary,
                        background = palette.primaryPale,
                    )
                }
                Text(
                    text = if (shouldShowQuizQuestionNumber(question.stem)) "第 $pageNumber / $totalQuestions 题"
                        else "本轮 $pageNumber / $totalQuestions",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1,
                    modifier = Modifier
                        .semantics {
                            contentDescription = "第 $pageNumber 题，共 $totalQuestions 题"
                        },
                )
                if (!isXPair &&
                    question.groupType == QuestionGroupType.SHARED_OPTIONS &&
                    question.sharedStem.isNullOrBlank()
                ) {
                    Text(
                        text = if (groupPosition != null) "共用备选答案 $groupPosition" else "共用备选答案",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.primary,
                        maxLines = 1,
                    )
                }
                if (pageState.mode == PracticeMode.EXAM) {
                    Text(
                        text = "${formatScore(question.points)} 分",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onOpenScratchpad != null) {
                        val emphasizeScratchpad = shouldEmphasizeScratchpad(question)
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenScratchpad()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = if (scratchpadOpen) "关闭草稿纸" else "草稿纸"
                                }
                                .testTag("quiz-quick-scratchpad"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Draw,
                                contentDescription = null,
                                tint = when {
                                    scratchpadOpen -> palette.primary
                                    emphasizeScratchpad -> palette.primary.copy(alpha = 0.85f)
                                    else -> palette.textSecondary
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (pageState.mode != PracticeMode.EXAM && onOpenQuickNote != null) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenQuickNote()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = if (hasNote) "查看笔记" else "笔记"
                                }
                                .testTag("quiz-quick-note"),
                        ) {
                            Box(
                                modifier = Modifier.size(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.EditNote,
                                    contentDescription = null,
                                    tint = if (hasNote) palette.primary else palette.textSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                                if (hasNote) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(palette.aiAccent),
                                    )
                                }
                            }
                        }
                    }
                    if (pageState.mode != PracticeMode.EXAM) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                updateHighlightMode(!resolvedHighlightMode)
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .semantics {
                                    contentDescription = if (resolvedHighlightMode) "退出标重点模式" else "标重点"
                                }
                                .testTag("quiz-highlight-toggle"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.BorderColor,
                                contentDescription = null,
                                tint = if (resolvedHighlightMode) palette.warning else palette.textSecondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        val highlightsFlow = remember(question.questionId) {
            viewModel.observeQuestionHighlights(question.questionId)
        }
        val savedHighlights by highlightsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
        val stemHighlights = if (pageState.mode == PracticeMode.EXAM) emptyList() else savedHighlights
        val multiBlank = question.type == QuestionType.FILL && question.acceptedAnswers.size > 1
        val segments = remember(question.stem, question.acceptedAnswers.size) {
            if (multiBlank) question.stem.split(Regex("[_＿]{2,}|[（(] *[)）]"))
                .takeIf { it.size == question.acceptedAnswers.size + 1 && question.stem.length <= 160 }
            else null
        }
        val inline = segments != null && !resolvedHighlightMode && stemHighlights.isEmpty() &&
            LocalDensity.current.fontScale < 1.35f && !reveal && question.images.isEmpty()
        if (!inline) HighlightableStemText(
            stem = question.stem,
            spans = stemHighlights,
            style = scaledTextStyle(
                MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph),
                fontScale,
            ),
            onAddHighlight = { start, end, color ->
                viewModel.addQuestionHighlight(question.questionId, question.stem.length, start, end, color)
            },
            onClearHighlights = { viewModel.clearQuestionHighlights(question.questionId) },
            onClearSheetVisibilityChange = onHighlightClearSheetChange,
            showToolbar = false,
            highlightMode = resolvedHighlightMode,
            onHighlightModeChange = updateHighlightMode,
        )
        QuestionImages(question.images)
        when (question.type) {
            QuestionType.SINGLE, QuestionType.MULTI -> {
                val selectedLetters = remember(currentAnswer) { AnswerNormalizer.lettersIn(currentAnswer) }
                val correctLetters = remember(question.correctAnswer) { AnswerNormalizer.lettersIn(question.correctAnswer) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    question.options.forEach { option ->
                        val optionKey = normalizeEliminationKey(option.label)
                        val upperLabel = option.label.uppercase()
                        val selected = upperLabel in selectedLetters
                        val correct = upperLabel in correctLetters
                        val optionMark = quizOptionMark(
                            selected = selected,
                            correct = correct,
                            reveal = reveal,
                            hasUserAnswer = hasUserAnswer,
                            reciting = pageState.recitingActive,
                        )
                        QuizChoiceRow(
                            badge = option.label,
                            text = option.text,
                            selected = selected,
                            multiSelect = question.type == QuestionType.MULTI,
                            reveal = reveal,
                            correct = correct,
                            fontScale = fontScale,
                            onClick = { onSelectOption(option.label) },
                            eliminated = optionKey in eliminatedKeys,
                            canEliminate = canEliminate,
                            onToggleEliminate = { onToggleEliminate(option.label) },
                            shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                            quizStyle = true,
                            optionMark = optionMark,
                        )
                    }
                }
            }

            QuestionType.JUDGE -> {
                val correctIsTrue = AnswerNormalizer.normalizeJudge(question.correctAnswer) == "true"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val trueSelected = currentAnswer == "true"
                    val trueMark = quizOptionMark(
                        selected = trueSelected,
                        correct = correctIsTrue,
                        reveal = reveal,
                        hasUserAnswer = hasUserAnswer,
                        reciting = pageState.recitingActive,
                    )
                    QuizChoiceRow(
                        badge = "A",
                        text = "正确",
                        selected = trueSelected,
                        reveal = reveal,
                        correct = correctIsTrue,
                        fontScale = fontScale,
                        onClick = { onSelectOption("true") },
                        eliminated = "true" in eliminatedKeys,
                        canEliminate = canEliminate,
                        onToggleEliminate = { onToggleEliminate("true") },
                        shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                        quizStyle = true,
                        optionMark = trueMark,
                    )
                    val falseSelected = currentAnswer == "false"
                    val falseMark = quizOptionMark(
                        selected = falseSelected,
                        correct = !correctIsTrue,
                        reveal = reveal,
                        hasUserAnswer = hasUserAnswer,
                        reciting = pageState.recitingActive,
                    )
                    QuizChoiceRow(
                        badge = "B",
                        text = "错误",
                        selected = falseSelected,
                        reveal = reveal,
                        correct = !correctIsTrue,
                        fontScale = fontScale,
                        onClick = { onSelectOption("false") },
                        eliminated = "false" in eliminatedKeys,
                        canEliminate = canEliminate,
                        onToggleEliminate = { onToggleEliminate("false") },
                        shakeOnWrong = pageState.mode != PracticeMode.EXAM,
                        quizStyle = true,
                        optionMark = falseMark,
                    )
                }
            }

            QuestionType.FILL -> {
                if (multiBlank) {
                    FillFields(
                        question, currentAnswer, if (inline) segments else null, reveal, fontScale,
                        onInputFocusChanged,
                        onChange = { viewModel.setFillAnswer(question.questionId, it) },
                        onDone = {
                            if (viewModel.canCommit(question.questionId)) viewModel.commitAnswer(question.questionId)
                        },
                    )
                } else OutlinedTextField(
                    value = currentAnswer,
                    onValueChange = { viewModel.setFillAnswer(question.questionId, it) },
                    label = { Text("填写答案") },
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
                    allowReveal = !pageState.strictExam,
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
            Column(
                modifier = Modifier
                    .onGloballyPositioned { feedbackTop = it.positionInRoot().y },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AnswerFeedback(
                    question = question,
                    outcome = outcome,
                    userAnswer = currentAnswer,
                    reciting = pageState.recitingActive,
                    consecutiveCorrect = consecutiveCorrect,
                    recentHistory = pageState.recentHistory,
                    viewModel = viewModel,
                    fontScale = fontScale,
                    noteRefresh = noteRefresh,
                    showAnswerSummary = question.type != QuestionType.ESSAY && !multiBlank,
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
        }
        if (isCurrentPage && feedbackVisible && isResultOutOfView) {
            OutlinedActionButton(
                text = "查看结果",
                onClick = {
                    feedbackTop?.let { top ->
                        val delta = top - viewportTop - with(density) { 16.dp.toPx() }
                        val target = (scrollState.value + delta.toInt()).coerceIn(0, scrollState.maxValue)
                        coroutineScope.launch { scrollState.animateScrollTo(target) }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp),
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
    materialExpanded: Boolean? = null,
    onMaterialExpandedChange: ((Boolean) -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val xPairFg = palette.xPairAccent
    val xPairBg = palette.xPairSoft
    val xPairBorder = palette.xPairBorder
    val onXPairFg = bestOnColor(xPairFg)
    val members = groupMembers.ifEmpty {
        val fallbackIdx = quiz.questions.indexOfFirst { it.questionId == currentQuestion.questionId }.coerceAtLeast(0)
        listOf(fallbackIdx to currentQuestion)
    }
    val currentPos = members.indexOfFirst { it.second.questionId == currentQuestion.questionId }.coerceAtLeast(0) + 1
    var localStemExpanded by rememberSaveable(quiz.sessionToken, currentQuestion.groupId ?: currentQuestion.questionId) {
        mutableStateOf(false)
    }
    val stemExpanded = materialExpanded ?: localStemExpanded
    val updateStemExpanded: (Boolean) -> Unit = { next ->
        if (materialExpanded == null) localStemExpanded = next
        onMaterialExpandedChange?.invoke(next)
    }
    val sharedStem = currentQuestion.sharedStem?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LintiRadius.lg))
            .background(xPairBg)
            .border(LintiBorders.hairline, xPairBorder, RoundedCornerShape(LintiRadius.lg))
            .padding(horizontal = LintiSpacing.sm, vertical = 6.dp)
            .testTag("quiz-xpair-header"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = LintiSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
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
                                    width = LintiBorders.hairline,
                                    color = if (isCurrent) xPairFg else xPairBorder,
                                    shape = CircleShape,
                                )
                                .padding(horizontal = LintiSpacing.sm, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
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
                                color = if (isCurrent) onXPairFg else palette.textPrimary,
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
                    .clip(RoundedCornerShape(LintiRadius.md))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        updateStemExpanded(!stemExpanded)
                    }
                    .padding(horizontal = LintiSpacing.xxs)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FillFields(
    question: QuizQuestion,
    answer: String,
    segments: List<String>?,
    reveal: Boolean,
    fontScale: Float,
    onFocus: (Boolean) -> Unit,
    onChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    val count = question.acceptedAnswers.size
    val parts = AnswerNormalizer.fillParts(answer)
    val fields = List(count) { parts.getOrNull(it).orEmpty() }
    val focus = remember(question.questionId, count) { List(count) { FocusRequester() } }
    val manager = LocalFocusManager.current
    val palette = LocalLintiPalette.current
    var pasteError by remember { mutableStateOf(false) }
    val stemStyle = scaledTextStyle(MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph), fontScale)
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        fields.forEachIndexed { i, part ->
            if (segments != null && segments[i].isNotEmpty()) {
                Text(segments[i], style = stemStyle, color = palette.textPrimary, modifier = Modifier.align(Alignment.CenterVertically))
            }
            val alternatives = question.acceptedAnswers[i]
            if (reveal) {
                val right = AnswerNormalizer.fillMatches(part, "", listOf(alternatives))
                val prefix = if (part.isBlank()) "未填" else part
                Text(
                    "第 " + (i + 1) + " 空  " + prefix + if (right) "  ✓" else "  ·  参考 " + alternatives.joinToString(" / "),
                    color = if (right) palette.success else if (answer.isBlank()) palette.textPrimary else palette.error,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val last = i == count - 1
                OutlinedTextField(
                    value = part,
                    onValueChange = { text ->
                        val incoming = AnswerNormalizer.fillParts(text.replace("\r\n", "\n"))
                        pasteError = incoming.size > count - i
                        if (!pasteError) {
                            val copy = fields.toMutableList()
                            incoming.forEachIndexed { offset, value -> copy[i + offset] = value }
                            onChange(if (copy.all { it.isBlank() }) "" else copy.joinToString(";"))
                        }
                    },
                    modifier = (if (segments == null) Modifier.fillMaxWidth() else Modifier.width(132.dp))
                        .focusRequester(focus[i]).onFocusChanged { onFocus(it.isFocused) },
                    label = { Text("第 " + (i + 1) + " 空") },
                    singleLine = true,
                    textStyle = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                    keyboardOptions = KeyboardOptions(imeAction = if (last) ImeAction.Done else ImeAction.Next),
                    keyboardActions = KeyboardActions(
                        onNext = { focus.getOrNull(i + 1)?.requestFocus() },
                        onDone = {
                            val empty = fields.indexOfFirst { it.isBlank() }
                            if (empty >= 0) focus[empty].requestFocus() else {
                                manager.clearFocus()
                                onDone()
                            }
                        },
                    ),
                )
            }
        }
        if (segments != null) Text(segments.last(), style = stemStyle, color = palette.textPrimary, modifier = Modifier.align(Alignment.CenterVertically))
    }
    if (pasteError) Text("粘贴内容超过剩余空数，请核对分号或换行。", color = palette.error)
}

@Composable
internal fun EssayAnswerContent(
    answer: String, reference: String, shown: Boolean, assessed: Boolean, reciting: Boolean, correct: Boolean = false,
    fontScale: Float = 1f,
    onAnswer: (String) -> Unit, onReveal: () -> Unit, onAssess: (Boolean) -> Unit,
    allowReveal: Boolean = true,
    onInputFocusChanged: (Boolean) -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    if (!reciting) {
        OutlinedTextField(
            value = answer,
            onValueChange = onAnswer,
            label = { Text(if (allowReveal) "你的答案（可不填）" else "你的答案") },
            readOnly = shown,
            minLines = 2,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onInputFocusChanged(it.isFocused) },
            textStyle = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
        )
    }
    if (!allowReveal) {
        Text("收卷后对照参考答案自评，留空按未答处理。", color = palette.textSecondary, style = MaterialTheme.typography.labelMedium)
    } else if (!shown) {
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
    quizStyle: Boolean = false,
    optionMark: QuizOptionMark? = null,
) {
    val cardResult = when (optionMark) {
        QuizOptionMark.CORRECT -> LintiChoiceResult.CorrectSelected
        QuizOptionMark.WRONG -> LintiChoiceResult.WrongSelected
        QuizOptionMark.MISSED -> LintiChoiceResult.MissedCorrect
        QuizOptionMark.REFERENCE -> LintiChoiceResult.Reference
        QuizOptionMark.NONE, QuizOptionMark.SELECTED, null -> defaultLintiChoiceResult(selected, reveal, correct)
    }
    LintiChoiceCard(
        label = badge,
        text = text,
        selected = selected,
        multiSelect = multiSelect,
        reveal = reveal,
        correct = correct,
        textStyle = scaledTextStyle(
            if (quizStyle) {
                MaterialTheme.typography.bodyMedium.copy(fontSize = 17.sp, lineHeight = 26.sp, lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph)
            } else {
                MaterialTheme.typography.bodyMedium
            },
            fontScale,
        ),
        modifier = Modifier.testTag("quiz-option-$badge"),
        eliminated = eliminated,
        canEliminate = canEliminate,
        onToggleEliminate = onToggleEliminate,
        shakeOnWrong = shakeOnWrong,
        style = if (quizStyle) LintiChoiceCardStyle.Quiz else LintiChoiceCardStyle.Standard,
        result = cardResult,
        onClick = onClick,
    )
}

@Composable
private fun QuizTypeBadge(
    text: String,
    color: Color,
    background: Color,
) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 7.dp, vertical = 3.dp),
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
    consecutiveCorrect: Int = 0,
    recentHistory: List<Boolean> = emptyList(),
    mistakeReason: MistakeReason? = null,
    onSelectMistakeReason: (MistakeReason?) -> Unit = {},
    showRelatedQuizButton: Boolean = false,
    onOpenNote: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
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
    val comparison = remember(question, userAnswer, reciting) {
        buildQuizAnswerComparison(question, userAnswer, reciting)
    }
    var reasonExpanded by rememberSaveable(question.questionId) { mutableStateOf(false) }
    val noteLines = note.lines().filter { it.isNotBlank() }
    val notePreview = noteLines.take(4).joinToString("\n")
    val difference = buildList {
        if (comparison.missedLabels.isNotEmpty()) add("漏选 ${comparison.missedLabels.joinToString("")}")
        if (comparison.wrongLabels.isNotEmpty()) add("错选 ${comparison.wrongLabels.joinToString("")}")
    }.joinToString(" · ")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ThinDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                QuizOutcomeLabel(outcome = outcome, reciting = reciting, fontScale = fontScale)
                if (showAnswerSummary) {
                    Text(
                        text = "正确答案：${comparison.correctText}",
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.success,
                    )
                    if (comparison.showUserAnswer && comparison.userText != null) {
                        Text(
                            text = "你的选择：${comparison.userText}",
                            style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                            fontWeight = FontWeight.SemiBold,
                            color = when (outcome) {
                                QuestionOutcome.CORRECT -> palette.success
                                QuestionOutcome.WRONG -> palette.error
                                QuestionOutcome.UNANSWERED -> palette.textSecondary
                            },
                        )
                    }
                }
            }
            if (difference.isNotBlank()) {
                Text(
                    text = difference,
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.error,
                )
            }
            if (stats.total > 0 ||
                recentHistory.isNotEmpty() ||
                outcome == QuestionOutcome.CORRECT && consecutiveCorrect >= 3
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (stats.total > 0) {
                        Text(
                            text = "本题累计作答 ${stats.total} 次 · 正确率 ${formatPercent(stats.accuracy)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    RecentHistoryDots(recentHistory)
                    if (outcome == QuestionOutcome.CORRECT && consecutiveCorrect >= 3) {
                        Row(
                            modifier = Modifier.testTag("quiz-streak-pill"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                Icons.Outlined.LocalFireDepartment,
                                contentDescription = null,
                                tint = palette.success,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "连对 ×$consecutiveCorrect",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.success,
                            )
                        }
                    }
                }
            }
        }
        ThinDivider()
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "试题解析",
                    style = scaledTextStyle(
                        MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 24.sp),
                        fontScale,
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                )
                if (question.origin == com.xjb.linti.domain.QuestionOrigin.AI_GENERATED) {
                    Text(
                        text = "AI 生成",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.aiAccent,
                    )
                }
            }
            SelectionContainer {
                LintiMarkdownText(
                    markdown = if (question.explanation.isBlank()) "暂无原题解析" else question.explanation,
                    style = scaledTextStyle(MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 26.sp), fontScale),
                    color = palette.textPrimary,
                )
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (outcome == QuestionOutcome.WRONG) {
                    TextButton(
                        onClick = { reasonExpanded = !reasonExpanded },
                        modifier = Modifier
                            .heightIn(min = 48.dp),
                    ) {
                        Text(if (mistakeReason == null) "记错因" else "错因：${mistakeReason.label}")
                    }
                }
                TextButton(
                    onClick = onOpenNote,
                    modifier = Modifier
                        .heightIn(min = 48.dp),
                ) {
                    Text(if (notePreview.isBlank()) "写笔记" else "编辑笔记")
                }
                if (showRelatedQuizButton && relatedIds.isNotEmpty()) {
                    TextButton(
                        onClick = { viewModel.startRelatedQuiz(question.bankId, relatedIds) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("quiz-related-button"),
                    ) {
                        Text("相似题 (${relatedIds.size})")
                    }
                }
            }
            if (outcome == QuestionOutcome.WRONG && reasonExpanded) {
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
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectMistakeReason(if (selected) null else reason)
                            },
                            label = reason.label,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quiz-mistake-reason-${reason.name.lowercase()}"),
                        )
                    }
                }
            }
            if (notePreview.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "我的笔记",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    LintiMarkdownText(
                        markdown = if (noteLines.size > 4) "$notePreview\n…" else notePreview,
                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
                        color = palette.textPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuizOutcomeLabel(
    outcome: QuestionOutcome,
    reciting: Boolean,
    fontScale: Float,
) {
    val palette = LocalLintiPalette.current
    val label = when (outcome) {
        QuestionOutcome.CORRECT -> "回答正确"
        QuestionOutcome.WRONG -> "回答错误"
        QuestionOutcome.UNANSWERED -> if (reciting) "背题参考" else "尚未作答"
    }
    val tint = when (outcome) {
        QuestionOutcome.CORRECT -> palette.success
        QuestionOutcome.WRONG -> palette.error
        QuestionOutcome.UNANSWERED -> if (reciting) palette.primary else palette.textSecondary
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = when (outcome) {
                QuestionOutcome.CORRECT -> Icons.Outlined.Check
                QuestionOutcome.WRONG -> Icons.Outlined.Close
                QuestionOutcome.UNANSWERED -> Icons.Outlined.Visibility
            },
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = scaledTextStyle(MaterialTheme.typography.labelLarge, fontScale),
            fontWeight = FontWeight.SemiBold,
            color = tint,
        )
    }
}
