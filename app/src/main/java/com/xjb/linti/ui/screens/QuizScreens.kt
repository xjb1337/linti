package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import com.xjb.linti.ui.components.HighlightableStemText
import com.xjb.linti.ui.components.LintiChoiceCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.QuizAnswerSheetModal
import com.xjb.linti.ui.components.LintiMarkdownText
import com.xjb.linti.ui.components.QuizNoteSheet
import com.xjb.linti.ui.components.ScratchpadOverlay
import com.xjb.linti.ui.VolumeKeyDispatcher
import com.xjb.linti.ui.normalizeEliminationKey
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import com.xjb.linti.ui.theme.LintiPalette
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.ui.theme.LintiMotion
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.formatScore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextStyle
import com.xjb.linti.domain.FontScale
import com.xjb.linti.ui.QuizUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal val QuizWideScreenBreakpoint = 840.dp
internal val QuizSinglePaneMaxWidth = 760.dp

internal fun shouldUseQuizWideLayout(width: androidx.compose.ui.unit.Dp): Boolean =
    width >= QuizWideScreenBreakpoint

internal fun xPairColors(palette: LintiPalette): Pair<Color, Color> =
    if (palette.background.luminance() < 0.25f) {
        Color(0xFF5EEAD4) to Color(0xFF133330)
    } else {
        Color(0xFF0F766E) to Color(0xFFE6F4F2)
    }

private class PagerScrollGuard {
    var target: Int? = null
    var seenJump: Long = -1L
    var seenSession: Long = -1L
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun QuizScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onWrongBook: (Long?) -> Unit = {},
    onEditQuestion: (Long) -> Unit = {},
    eyeCarePaper: Boolean = false,
    onToggleEyeCarePaper: (() -> Unit)? = null,
) {
    val quiz by viewModel.quizState.collectAsStateWithLifecycle()
    val eliminatedByQuestion by viewModel.eliminatedOptions.collectAsStateWithLifecycle()
    val submittingToken by viewModel.submittingExamToken.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val autoNext by viewModel.autoNextOnCorrect.collectAsStateWithLifecycle()
    val autoNextDelayMs by viewModel.autoNextDelayMs.collectAsStateWithLifecycle()
    val shuffleOptions by viewModel.shufflePracticeOptions.collectAsStateWithLifecycle()
    val volumeKeyNavigation by viewModel.volumeKeyNavigation.collectAsStateWithLifecycle()
    val pagerJump by viewModel.pagerJump.collectAsStateWithLifecycle()
    val scratchpadState by viewModel.scratchpadState.collectAsStateWithLifecycle()
    val lastPracticeSession by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
    val examDrafts by viewModel.examDrafts.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showAnswerSheet by rememberSaveable { mutableStateOf(false) }
    var showSubmitConfirm by rememberSaveable { mutableStateOf(false) }
    var showExitConfirm by rememberSaveable { mutableStateOf(false) }
    var showRetryConfirm by rememberSaveable { mutableStateOf(false) }
    var noteDialogFor by rememberSaveable { mutableStateOf<Long?>(null) }
    var noteText by rememberSaveable { mutableStateOf("") }
    var noteOriginal by rememberSaveable { mutableStateOf("") }
    var showNoteDiscardConfirm by rememberSaveable { mutableStateOf(false) }
    var showScratchpad by rememberSaveable { mutableStateOf(false) }
    var highlightClearSheetOpen by remember { mutableStateOf(false) }
    var hasInputFocus by remember { mutableStateOf(false) }
    var hasFollowUpFocus by remember { mutableStateOf(false) }
    var noteRefresh by remember { mutableIntStateOf(0) }
    var autoNextCancelToken by remember(quiz.sessionToken) { mutableIntStateOf(0) }
    val isSubmitting = submittingToken == quiz.sessionToken
    var isLeaving by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    val hasOpenOverlay = showSettings || showAnswerSheet || showSubmitConfirm ||
        showExitConfirm || showRetryConfirm || noteDialogFor != null ||
        showNoteDiscardConfirm || showScratchpad || highlightClearSheetOpen ||
        hasInputFocus || hasFollowUpFocus
    val latestReciting by rememberUpdatedState(quiz.reciting)
    val latestHasOverlay by rememberUpdatedState(
        showSettings || showAnswerSheet || showSubmitConfirm ||
            showExitConfirm || showRetryConfirm || noteDialogFor != null ||
            showNoteDiscardConfirm || showScratchpad || highlightClearSheetOpen,
    )
    val volumeNavEnabled = quiz.active && quiz.currentQuestion != null && volumeKeyNavigation && !hasOpenOverlay
    val keyboardNavEnabled = quiz.active && quiz.currentQuestion != null && !hasOpenOverlay
    LaunchedEffect(quiz.currentIndex, quiz.sessionToken) {
        hasInputFocus = false
        hasFollowUpFocus = false
    }
    val onNextQuestion by rememberUpdatedState(viewModel::nextQuestion)
    val onPrevQuestion by rememberUpdatedState(viewModel::previousQuestion)
    val selectOptionByIndex: (Int) -> Boolean = { index ->
        val question = quiz.currentQuestion
        if (question == null || (quiz.reciting && quiz.canSwitchRecite) || quiz.revealed(question.questionId)) {
            false
        } else {
            val qid = question.questionId
            when (question.type) {
                QuestionType.SINGLE, QuestionType.MULTI -> {
                    val option = question.options.getOrNull(index)
                    if (option != null) {
                        viewModel.selectAnswer(qid, option.label)
                        true
                    } else {
                        false
                    }
                }
                QuestionType.JUDGE -> when (index) {
                    0 -> {
                        viewModel.selectAnswer(qid, "true")
                        true
                    }
                    1 -> {
                        viewModel.selectAnswer(qid, "false")
                        true
                    }
                    else -> false
                }
                QuestionType.FILL, QuestionType.ESSAY -> false
            }
        }
    }
    val onSelectOptionByIndex by rememberUpdatedState(selectOptionByIndex)
    val confirmOrNext: () -> Boolean = {
        val question = quiz.currentQuestion
        if (question == null) {
            false
        } else {
            val qid = question.questionId
            if (quiz.reciting && quiz.canSwitchRecite) {
                if (quiz.currentIndex < quiz.questions.lastIndex) {
                    viewModel.nextQuestion()
                    true
                } else {
                    false
                }
            } else if (question.type == QuestionType.ESSAY) {
                val currentAnswer = quiz.answers[qid].orEmpty()
                val essayShown = qid in quiz.essayRevealedIds ||
                    com.xjb.linti.domain.EssayAnswer.isAssessed(currentAnswer)
                if (!essayShown) {
                    viewModel.revealEssay(qid)
                    true
                } else if (quiz.currentIndex < quiz.questions.lastIndex) {
                    viewModel.nextQuestion()
                    true
                } else {
                    false
                }
            } else if (!quiz.revealed(qid) && viewModel.needsConfirm(qid)) {
                if (viewModel.canCommit(qid)) {
                    viewModel.commitAnswer(qid)
                }
                true
            } else if (quiz.currentIndex < quiz.questions.lastIndex) {
                viewModel.nextQuestion()
                true
            } else {
                false
            }
        }
    }
    val onConfirmOrNextAction by rememberUpdatedState(confirmOrNext)
    val volumeRegistration = remember {
        VolumeKeyDispatcher.register(
            enabled = volumeNavEnabled,
            onNext = { onNextQuestion() },
            onPrev = { onPrevQuestion() },
            keyboardEnabled = keyboardNavEnabled,
            onSelectOption = { index -> onSelectOptionByIndex(index) },
            onConfirmOrNext = { onConfirmOrNextAction() },
        )
    }
    SideEffect {
        VolumeKeyDispatcher.updateEnabled(volumeRegistration, volumeNavEnabled)
        VolumeKeyDispatcher.updateKeyboardEnabled(volumeRegistration, keyboardNavEnabled)
    }
    DisposableEffect(volumeRegistration) {
        onDispose { VolumeKeyDispatcher.unregister(volumeRegistration) }
    }

    fun handleBack() {
        autoNextCancelToken++
        if (quiz.mode == PracticeMode.EXAM) {
            showExitConfirm = true
        } else {
            viewModel.leaveQuiz()
            onBack()
        }
    }
    BackHandler(onBack = { handleBack() })

    val haptic = LocalHapticFeedback.current
    // 每秒 tick 只留在 QuizHeader 内部重组，避免整屏（含 Pager）每秒重组
    var countdownWarning by remember(quiz.sessionToken) { mutableStateOf(false) }
    LaunchedEffect(noteDialogFor, noteRefresh) {
        val questionId = noteDialogFor
        noteText = if (questionId == null) "" else viewModel.loadNote(questionId)
        noteOriginal = noteText
    }
    fun requestCloseNote() {
        if (noteText != noteOriginal) showNoteDiscardConfirm = true else noteDialogFor = null
    }

    if (!quiz.active || quiz.currentQuestion == null) {
        val activeExamDraft = examDrafts?.firstOrNull()
        val activeExamBankName = activeExamDraft?.let { draft ->
            banks.firstOrNull { it.id == draft.bankId }?.name
        }
        val resumablePractice = lastPracticeSession
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(modifier = Modifier.padding(horizontal = 16.dp), title = "答题", onBack = onBack)
            LintiCard(
                modifier = Modifier.padding(20.dp),
                containerColor = palette.primaryPale,
            ) {
                EmptyState(
                    title = "当前没有进行中的答题",
                    message = when {
                        activeExamDraft != null -> if (activeExamBankName != null) {
                            "检测到未完成的模拟考试「$activeExamBankName」"
                        } else {
                            "检测到未完成的模拟考试"
                        }
                        resumablePractice != null -> "检测到上次未完成的练习「${resumablePractice.bankName}」"
                        else -> null
                    },
                    action = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (activeExamDraft != null) {
                                PrimaryActionButton(
                                    text = if (isRestoring) "正在恢复…" else "继续未完成的考试",
                                    enabled = !isRestoring,
                                    modifier = Modifier.fillMaxWidth().testTag("quiz-restore-exam"),
                                    onClick = {
                                        viewModel.launchTask {
                                            isRestoring = true
                                            try {
                                                val result = viewModel.resumeExam(activeExamDraft.bankId)
                                                if (!result.started) {
                                                    viewModel.showMessage(result.message ?: "无法继续考试")
                                                }
                                            } finally {
                                                isRestoring = false
                                            }
                                        }
                                    },
                                )
                            } else if (resumablePractice != null) {
                                PrimaryActionButton(
                                    text = if (isRestoring) "正在恢复…" else "继续上次练习",
                                    enabled = !isRestoring,
                                    modifier = Modifier.fillMaxWidth().testTag("quiz-restore-practice"),
                                    onClick = {
                                        viewModel.launchTask {
                                            isRestoring = true
                                            try {
                                                val result = viewModel.resumeLastPractice()
                                                if (!result.started) {
                                                    viewModel.showMessage(result.message ?: "无法继续练习")
                                                }
                                            } finally {
                                                isRestoring = false
                                            }
                                        }
                                    },
                                )
                            }
                            OutlinedActionButton(
                                text = "返回",
                                onClick = onBack,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                )
            }
        }
        return
    }

    val questions = quiz.questions
    val pagerState = rememberPagerState(initialPage = quiz.currentIndex) { questions.size }
    val scrollGuard = remember { PagerScrollGuard() }
    if (pagerJump != scrollGuard.seenJump || quiz.sessionToken != scrollGuard.seenSession) {
        scrollGuard.seenJump = pagerJump
        scrollGuard.seenSession = quiz.sessionToken
        scrollGuard.target = quiz.currentIndex
    }
    val currentIndexState = rememberUpdatedState(quiz.currentIndex)
    LaunchedEffect(pagerState, quiz.sessionToken) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val pending = scrollGuard.target
            if (pending != null) {
                if (page == pending) scrollGuard.target = null
            } else if (page != currentIndexState.value) {
                viewModel.goToQuestion(page, fromPager = true)
            }
        }
    }
    LaunchedEffect(pagerJump, quiz.sessionToken) {
        val target = quiz.currentIndex
        if (pagerState.settledPage != target) {
            try {
                pagerState.animateScrollToPage(target)
            } finally {
                if (scrollGuard.target == target) scrollGuard.target = null
            }
        }
    }
    var lastCommittedCount by remember(quiz.sessionToken) {
        mutableIntStateOf(quiz.committedIds.size)
    }
    var consecutiveCorrect by rememberSaveable(quiz.sessionToken) {
        mutableIntStateOf(0)
    }
    LaunchedEffect(quiz.sessionToken, quiz.committedIds.size) {
        val count = quiz.committedIds.size
        val indexAtCommit = quiz.currentIndex
        if (count > lastCommittedCount && quiz.mode != PracticeMode.EXAM) {
            val current = quiz.currentQuestion
            if (current != null && current.questionId in quiz.committedIds) {
                val outcome = viewModel.outcomeFor(current.questionId)
                when (outcome) {
                    QuestionOutcome.CORRECT -> {
                        consecutiveCorrect = if (current.questionId !in quiz.answerViewedIds) {
                            consecutiveCorrect + 1
                        } else {
                            0
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    QuestionOutcome.WRONG -> {
                        consecutiveCorrect = 0
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    else -> Unit
                }
                if (autoNext &&
                    outcome == QuestionOutcome.CORRECT &&
                    indexAtCommit < questions.lastIndex
                ) {
                    val cancelBefore = autoNextCancelToken
                    delay(autoNextDelayMs)
                    if (autoNextCancelToken == cancelBefore &&
                        pagerState.settledPage == indexAtCommit &&
                        !latestReciting &&
                        !latestHasOverlay
                    ) {
                        viewModel.goToQuestion(indexAtCommit + 1)
                    }
                }
            }
        }
        lastCommittedCount = count
    }

    var currentHasNote by remember(quiz.currentQuestion?.questionId) { mutableStateOf(false) }
    LaunchedEffect(quiz.currentQuestion?.questionId, noteRefresh) {
        val questionId = quiz.currentQuestion?.questionId
        currentHasNote = if (questionId == null) false else viewModel.loadNote(questionId).isNotBlank()
    }

    val (correctCount, wrongCount) = remember(
        quiz.committedIds,
        quiz.outcomesByQuestionId,
        quiz.answerViewedIds,
        quiz.questionById,
        quiz.questions,
        quiz.answers,
        quiz.config.multiSelectRule,
    ) {
        var c = 0
        var w = 0
        val byId = quiz.questionById.ifEmpty { quiz.questions.associateBy { it.questionId } }
        quiz.committedIds.forEach { id ->
            val outcome = quiz.outcomesByQuestionId[id] ?: run {
                val q = byId[id] ?: return@forEach
                com.xjb.linti.domain.Grader.gradeQuestion(
                    question = q,
                    answer = quiz.answers[id],
                    multiSelectRule = quiz.config.multiSelectRule,
                ).outcome
            }
            if (outcome == QuestionOutcome.CORRECT && id !in quiz.answerViewedIds) c++
            else if (outcome == QuestionOutcome.WRONG) w++
        }
        c to w
    }
    val groupMembersByGroupId = remember(quiz.questions) {
        quiz.questions.mapIndexedNotNull { idx, q ->
            val gid = q.groupId ?: return@mapIndexedNotNull null
            gid to (idx to q)
        }.groupBy({ it.first }, { it.second })
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        QuizHeader(
            quiz = quiz,
            viewModel = viewModel,
            hasNote = currentHasNote,
            onBack = { handleBack() },
            onSetReciting = { reciting ->
                autoNextCancelToken++
                viewModel.setReciting(reciting)
            },
            onToggleBookmark = {
                autoNextCancelToken++
                viewModel.toggleCurrentBookmark()
            },
            onToggleScratchpad = {
                autoNextCancelToken++
                showScratchpad = !showScratchpad
            },
            scratchpadOpen = showScratchpad,
            onOpenNote = {
                autoNextCancelToken++
                noteDialogFor = quiz.currentQuestion?.questionId
            },
            onOpenSettings = {
                autoNextCancelToken++
                showSettings = true
            },
            onWarningChange = { countdownWarning = it },
        )
        SimpleProgressBar(
            progress = (quiz.currentIndex + 1f) / questions.size,
            height = 2.5.dp,
            trackColor = palette.surfaceHigh.copy(alpha = 0.65f),
            progressColor = if (quiz.mode == PracticeMode.EXAM && countdownWarning) {
                palette.warning
            } else {
                palette.primary
            },
            progressDescription = "答题进度 ${quiz.currentIndex + 1}/${questions.size}",
        )
        Box(modifier = Modifier.weight(1f)) {
            val visibleQuestion by remember(questions, pagerState, quiz.currentQuestion) {
                derivedStateOf { questions.getOrNull(pagerState.currentPage) ?: quiz.currentQuestion }
            }
            val currentVisible = visibleQuestion
            val sharedGroupKey = currentVisible?.groupId ?: currentVisible?.questionId ?: 0L
            var splitFraction by rememberSaveable(quiz.sessionToken, sharedGroupKey) {
                mutableFloatStateOf(0.36f)
            }
            var wideSplitFraction by rememberSaveable(quiz.sessionToken, sharedGroupKey) {
                mutableFloatStateOf(0.42f)
            }
            val showSharedStem = currentVisible != null && !currentVisible.isXPairMatch && !currentVisible.sharedStem.isNullOrBlank()
            val clampedSplit = splitFraction.coerceIn(0.20f, 0.65f)
            val clampedWideSplit = wideSplitFraction.coerceIn(0.28f, 0.60f)
            val sharedStemPane: @Composable (Modifier, QuizQuestion) -> Unit = { paneModifier, question ->
                val groupMembers = remember(questions, question.groupId) {
                    val gid = question.groupId ?: return@remember emptyList<QuizQuestion>()
                    questions.filter { it.groupId == gid }
                }
                val groupPosition = remember(groupMembers, question.questionId) {
                    val idx = groupMembers.indexOfFirst { it.questionId == question.questionId }
                    if (idx >= 0) "${idx + 1}/${groupMembers.size}" else null
                }
                key(quiz.sessionToken, sharedGroupKey) {
                    Column(
                        modifier = paneModifier
                            .background(palette.surfaceContainer.copy(alpha = 0.65f))
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag("quiz-shared-stem-pane"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val badge = if (question.groupType == QuestionGroupType.SHARED_OPTIONS) "共用备选答案" else "共用题干"
                            StatusPill(
                                text = if (groupPosition != null) "$badge $groupPosition" else badge,
                                color = palette.primary,
                                background = palette.primaryPale,
                            )
                        }
                        SelectionContainer {
                            Text(
                                text = question.sharedStem.orEmpty(),
                                style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                                color = palette.textPrimary,
                            )
                        }
                        if (question.groupType == QuestionGroupType.SHARED_OPTIONS &&
                            question.sharedOptions.isNotEmpty() &&
                            question.type != QuestionType.SINGLE &&
                            question.type != QuestionType.MULTI
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                question.sharedOptions.forEach { opt ->
                                    Text(
                                        text = "${opt.label}. ${opt.text}",
                                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale.factor),
                                        color = palette.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val pagerBlock: @Composable (Modifier) -> Unit = { pagerMod ->
                key(quiz.sessionToken) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = pagerMod
                            .pointerInput(quiz.sessionToken) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.any { it.pressed }) {
                                            autoNextCancelToken++
                                        }
                                    }
                                }
                            },
                        key = { idx -> questions.getOrNull(idx)?.questionId ?: (-idx.toLong() - 1L) },
                        beyondViewportPageCount = 1,
                    ) { page ->
                        val question = questions.getOrNull(page) ?: return@HorizontalPager
                        val qid = question.questionId
                        val reveal = quiz.revealed(qid)
                        val recitingActive = quiz.reciting && quiz.canSwitchRecite
                        val committed = qid in quiz.committedIds
                        val currentAnswer = quiz.answers[qid].orEmpty()
                        val essayShown = question.type == QuestionType.ESSAY &&
                            (qid in quiz.essayRevealedIds ||
                                com.xjb.linti.domain.EssayAnswer.isAssessed(currentAnswer) ||
                                recitingActive)
                        val feedbackVisible = if (question.type == QuestionType.ESSAY) essayShown else reveal
                        val outcome = if (feedbackVisible && committed) {
                            quiz.outcomesByQuestionId[qid] ?: viewModel.outcomeFor(qid)
                        } else {
                            QuestionOutcome.UNANSWERED
                        }
                        val groupMembersWithIndex = question.groupId?.let { groupMembersByGroupId[it] }.orEmpty()
                        val pageState = QuizPageSlice(
                            mode = quiz.mode,
                            recitingActive = recitingActive,
                            reveal = reveal,
                            canEliminate = !reveal && !recitingActive,
                            currentAnswer = currentAnswer,
                            committed = committed,
                            essayShown = essayShown,
                            feedbackVisible = feedbackVisible,
                            outcome = outcome,
                            mastered = qid in quiz.masteredIds,
                            recentHistory = quiz.recentHistory[qid].orEmpty(),
                            mistakeReason = quiz.mistakeReasons[qid],
                            groupMembersWithIndex = groupMembersWithIndex,
                        )
                        QuizQuestionPage(
                            question = question,
                            pageNumber = page + 1,
                            totalQuestions = questions.size,
                            isCurrentPage = page == pagerState.currentPage,
                            consecutiveCorrect = if (quiz.mode != PracticeMode.EXAM) consecutiveCorrect else 0,
                            pageState = pageState,
                            xPairQuiz = if (question.isXPairMatch) quiz else null,
                            viewModel = viewModel,
                            fontScale = fontScale.factor,
                            noteRefresh = noteRefresh,
                            eliminatedKeys = eliminatedByQuestion[qid].orEmpty(),
                            onSelectOption = { optionKey ->
                                viewModel.selectAnswer(qid, optionKey)
                            },
                            onToggleEliminate = { optionKey ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.toggleEliminated(qid, optionKey)
                            },
                            onOpenNote = { noteDialogFor = qid },
                            onNoteSaved = {
                                autoNextCancelToken++
                                noteRefresh++
                            },
                            onHighlightClearSheetChange = { open -> highlightClearSheetOpen = open },
                            onInputFocusChanged = { focused -> hasInputFocus = focused },
                            onFollowUpFocusChanged = { focused -> hasFollowUpFocus = focused },
                            allCommitted = quiz.committedIds.size == questions.size,
                            isLast = page == questions.lastIndex,
                            correctCount = correctCount,
                            wrongCount = wrongCount,
                            totalCount = quiz.committedIds.size,
                            onWrongBook = { onWrongBook(quiz.bankId) },
                            onBackToBank = { handleBack() },
                        )
                    }
                }
            }
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isWideScreen = shouldUseQuizWideLayout(maxWidth)
                val totalHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val totalWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                if (isWideScreen) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(if (showSharedStem) "quiz-two-pane-layout" else "quiz-centered-layout"),
                    ) {
                        if (showSharedStem) {
                            sharedStemPane(
                                Modifier
                                    .fillMaxHeight()
                                    .weight(clampedWideSplit),
                                currentVisible,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(24.dp)
                                    .pointerInput(totalWidthPx) {
                                        detectHorizontalDragGestures { _, dragAmount ->
                                            wideSplitFraction = (wideSplitFraction + dragAmount / totalWidthPx).coerceIn(0.28f, 0.60f)
                                        }
                                    }
                                    .semantics { contentDescription = "调整题干区宽度" }
                                    .testTag("quiz-shared-stem-divider"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(1.dp)
                                        .background(palette.line.copy(alpha = 0.6f)),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(4.dp)
                                        .height(42.dp)
                                        .clip(CircleShape)
                                        .background(palette.line),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .weight(if (showSharedStem) 1f - clampedWideSplit else 1f)
                                .then(if (showSharedStem) Modifier.testTag("quiz-answer-pane") else Modifier),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            pagerBlock(
                                if (showSharedStem) {
                                    Modifier.fillMaxSize()
                                } else {
                                    Modifier
                                        .widthIn(max = QuizSinglePaneMaxWidth)
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                },
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (showSharedStem) {
                            sharedStemPane(
                                Modifier
                                    .fillMaxWidth()
                                    .weight(clampedSplit),
                                currentVisible,
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .pointerInput(totalHeightPx) {
                                        detectVerticalDragGestures { _, dragAmount ->
                                            splitFraction = (splitFraction + dragAmount / totalHeightPx).coerceIn(0.20f, 0.65f)
                                        }
                                    }
                                    .semantics { contentDescription = "调整题干区大小" }
                                    .testTag("quiz-shared-stem-divider"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(42.dp)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(palette.line),
                                )
                            }
                        }
                        pagerBlock(
                            Modifier
                                .fillMaxWidth()
                                .weight(if (showSharedStem) 1f - clampedSplit else 1f),
                        )
                    }
                }
            }
            val currentQid = quiz.currentQuestion?.questionId
            if (showScratchpad && currentQid != null) {
                val activeStrokes = if (scratchpadState.sessionToken == quiz.sessionToken) {
                    scratchpadState.strokesByQuestion[currentQid].orEmpty()
                } else {
                    emptyList()
                }
                ScratchpadOverlay(
                    strokes = activeStrokes,
                    onStrokesChange = { updated ->
                        viewModel.setScratchpadStrokes(quiz.sessionToken, currentQid, updated)
                    },
                    onClose = { showScratchpad = false },
                    normalizedCoordinates = true,
                )
            }
        }
        val activeQuestion = quiz.currentQuestion
        val showBottomConfirm = (quiz.mode != PracticeMode.EXAM || quiz.config.showAnswerAfterAnswer) &&
            activeQuestion != null &&
            !quiz.revealed(activeQuestion.questionId) &&
            viewModel.needsConfirm(activeQuestion.questionId)
        Surface(color = palette.surface, shadowElevation = 0.dp) {
            Column {
                if (showBottomConfirm) {
                    ThinDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        PrimaryActionButton(
                            text = "确认答案",
                            onClick = { viewModel.commitAnswer(activeQuestion.questionId) },
                            enabled = viewModel.canCommit(activeQuestion.questionId),
                            modifier = Modifier.fillMaxWidth().testTag("quiz-bottom-confirm"),
                        )
                    }
                }
                ThinDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (quiz.mode == PracticeMode.EXAM) {
                        OutlinedActionButton(
                            text = "答题卡 已答 ${quiz.answeredCount}/${questions.size}",
                            onClick = { showAnswerSheet = true },
                            modifier = Modifier.weight(1f).testTag("quiz-answer-sheet-button"),
                        )
                        PrimaryActionButton(
                            text = "交卷",
                            onClick = { showSubmitConfirm = true },
                            enabled = !isSubmitting,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        val hasPrev = quiz.currentIndex > 0
                        val hasNext = quiz.currentIndex < questions.lastIndex
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .clickable(enabled = hasPrev) { viewModel.goToQuestion(quiz.currentIndex - 1) }
                                .padding(horizontal = 10.dp)
                                .semantics {
                                    contentDescription = "上一题"
                                    role = Role.Button
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.ChevronLeft,
                                contentDescription = null,
                                tint = if (hasPrev) palette.textPrimary else palette.textTertiary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "上一题",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (hasPrev) palette.textPrimary else palette.textTertiary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, tint = palette.success, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "对 $correctCount",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.success,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(10.dp))
                            Icon(Icons.Outlined.Close, contentDescription = null, tint = palette.error, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "错 $wrongCount",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.error,
                                maxLines = 1,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .background(palette.surfaceContainer)
                                .clickable { showAnswerSheet = true }
                                .padding(horizontal = 10.dp)
                                .testTag("quiz-answer-sheet-button")
                                .semantics {
                                    contentDescription = "答题卡，已做 ${quiz.committedIds.size}/${questions.size}"
                                    role = Role.Button
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.GridView, contentDescription = null, tint = palette.primary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "${quiz.committedIds.size}/${questions.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.primary,
                                maxLines = 1,
                            )
                        }
                        val isDark = palette.background.luminance() < 0.25f
                        val nextBg = when {
                            !hasNext -> palette.surfaceContainer
                            isDark -> palette.primarySoft
                            else -> palette.heroContainer
                        }
                        val nextFg = when {
                            !hasNext -> palette.textTertiary
                            isDark -> palette.primary
                            else -> palette.onHeroContainer
                        }
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .background(nextBg)
                                .clickable(enabled = hasNext) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.goToQuestion(quiz.currentIndex + 1)
                                }
                                .padding(start = 14.dp, end = 10.dp)
                                .semantics {
                                    contentDescription = "下一题"
                                    role = Role.Button
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "下一题",
                                style = MaterialTheme.typography.labelLarge,
                                color = nextFg,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = nextFg,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAnswerSheet) {
        QuizAnswerSheetModal(
            quiz = quiz,
            outcomeProvider = viewModel::outcomeFor,
            isSubmitting = isSubmitting,
            onSelectQuestion = { index -> viewModel.goToQuestion(index) },
            onSubmitExam = { showSubmitConfirm = true },
            onDismiss = { showAnswerSheet = false },
        )
    }

    if (showSettings) {
        LintiSheet(
            title = "答题设置",
            onDismiss = { showSettings = false },
        ) {
            QuizSettingsSheet(
                quiz = quiz,
                fontScale = fontScale,
                autoNext = autoNext,
                autoNextDelayMs = autoNextDelayMs,
                shuffleOptions = shuffleOptions,
                eyeCarePaper = eyeCarePaper,
                onToggleEyeCarePaper = onToggleEyeCarePaper,
                onEditQuestion = { questionId ->
                    showSettings = false
                    onEditQuestion(questionId)
                },
                onRetry = {
                    showSettings = false
                    showRetryConfirm = true
                },
                onToggleFlag = viewModel::toggleCurrentFlag,
                onFontScale = viewModel::setFontScale,
                onAutoNext = viewModel::setAutoNextOnCorrect,
                onAutoNextDelayMs = viewModel::setAutoNextDelayMs,
                onShuffleOptions = viewModel::setShufflePracticeOptions,
                onDismiss = { showSettings = false },
            )
        }
    }

    if (showRetryConfirm) {
        LintiConfirmationSheet("重练本题？", "将清除本题本次作答与提交状态，历史作答记录不会删除。", "重练",
            onConfirm = {
                quiz.currentQuestion?.questionId?.let { id ->
                    viewModel.retryQuestion(id)
                }
                showRetryConfirm = false
            }, onDismiss = { showRetryConfirm = false })
    }
    if (showSubmitConfirm) {
        LintiConfirmationSheet("确认交卷？", "已答 ${quiz.answeredCount} / ${questions.size} 题，未答 ${questions.size - quiz.answeredCount} 题。交卷后不可修改。",
            if (isSubmitting) "正在判分…" else "确认交卷", confirmEnabled = !isSubmitting, dismissLabel = "继续作答",
            onConfirm = { showSubmitConfirm = false; viewModel.submitQuiz(quiz.sessionToken) },
            onDismiss = { showSubmitConfirm = false })
    }
    if (showExitConfirm) {
        LintiConfirmationSheet("退出考试？", "退出后保留进度，考试继续计时。", "退出", confirmEnabled = !isLeaving && !isSubmitting,
            dismissLabel = "继续作答", onDismiss = { showExitConfirm = false }, onConfirm = {
                viewModel.launchTask {
                    isLeaving = true
                    try {
                        if (viewModel.leaveExam()) { showExitConfirm = false; onBack() }
                    } finally { isLeaving = false }
                }
            })
    }

    val targetNoteId = noteDialogFor
    if (targetNoteId != null) {
        QuizNoteSheet(
            text = noteText,
            onTextChange = { noteText = it },
            onSave = {
                val contentToSave = noteText
                viewModel.launchTask {
                    viewModel.saveNote(targetNoteId, contentToSave)
                    noteRefresh++
                    noteDialogFor = null
                }
            },
            onRequestClose = { requestCloseNote() },
        )
    }

    if (showNoteDiscardConfirm) {
        LintiConfirmationSheet(
            title = "放弃笔记修改？",
            message = "编辑的内容尚未保存，放弃后将丢失。",
            confirmLabel = "放弃",
            danger = true,
            dismissLabel = "继续编辑",
            onConfirm = {
                showNoteDiscardConfirm = false
                noteDialogFor = null
            },
            onDismiss = { showNoteDiscardConfirm = false },
        )
    }
}

@Composable
private fun QuizModeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val activeBg = if (isDark) palette.primary else palette.heroContainer
    val activeFg = if (isDark) palette.onPrimary else palette.onHeroContainer
    val bg by animateColorAsState(
        if (selected) activeBg else Color.Transparent,
        tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut),
        label = "quiz-mode-bg",
    )
    val fg by animateColorAsState(
        if (selected) activeFg else palette.textSecondary,
        tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut),
        label = "quiz-mode-fg",
    )
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun QuizHeader(
    quiz: QuizUiState,
    viewModel: LintiViewModel,
    hasNote: Boolean,
    onBack: () -> Unit,
    onSetReciting: (Boolean) -> Unit,
    onToggleBookmark: () -> Unit,
    onToggleScratchpad: () -> Unit = {},
    scratchpadOpen: Boolean = false,
    onOpenNote: () -> Unit,
    onOpenSettings: () -> Unit,
    onWarningChange: (Boolean) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val filledIcons = LocalLintiFilledIcons.current
    val timedExam = quiz.mode == PracticeMode.EXAM
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(quiz.sessionToken, timedExam) {
        if (!timedExam) return@LaunchedEffect
        while (isActive) {
            delay(1000L)
            tick++
        }
    }
    val countdown = remember(tick, quiz.sessionToken, quiz.startedAt) { viewModel.countdownState() }
    var warnedFiveMinutes by remember(quiz.sessionToken) { mutableStateOf(false) }
    LaunchedEffect(countdown.warning) {
        onWarningChange(countdown.warning)
        if (timedExam && countdown.warning && !warnedFiveMinutes) {
            warnedFiveMinutes = true
            viewModel.showMessage("距离交卷还有 5 分钟")
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.size(48.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = palette.textPrimary, modifier = Modifier.size(19.dp))
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (quiz.canSwitchRecite) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.surfaceContainer)
                        .border(0.75.dp, palette.line.copy(alpha = 0.7f), CircleShape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    QuizModeTab(
                        label = "答题",
                        selected = !quiz.reciting,
                        onClick = { onSetReciting(false) },
                    )
                    QuizModeTab(
                        label = "背题",
                        selected = quiz.reciting,
                        onClick = { onSetReciting(true) },
                    )
                }
            } else {
                Column {
                    Text(
                        text = if (timedExam && !countdown.unlimited) countdown.display else quiz.mode.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (timedExam && countdown.warning && !countdown.unlimited) palette.warning else palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (quiz.bankName.isNotBlank()) {
                        Text(
                            text = quiz.bankName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        IconButton(
            onClick = onToggleScratchpad,
            modifier = Modifier.size(48.dp).testTag("quiz-scratchpad-toggle"),
        ) {
            Icon(
                imageVector = Icons.Outlined.Draw,
                contentDescription = if (scratchpadOpen) "关闭草稿纸" else "草稿纸",
                tint = if (scratchpadOpen) palette.primary else palette.textSecondary,
            )
        }
        IconButton(onClick = onToggleBookmark) {
            Icon(
                imageVector = if (quiz.currentBookmarked || filledIcons) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                contentDescription = if (quiz.currentBookmarked) "取消收藏" else "收藏",
                tint = if (quiz.currentBookmarked) palette.primary else palette.textSecondary,
            )
        }
        IconButton(onClick = onOpenNote) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    imageVector = if (filledIcons) Icons.Filled.EditNote else Icons.Outlined.EditNote,
                    contentDescription = if (hasNote) "笔记（已有内容）" else "笔记",
                    tint = if (hasNote) palette.aiAccent else palette.textSecondary,
                )
                if (hasNote) {
                    Box(
                        modifier = Modifier
                            .offset(x = 2.dp, y = (-2).dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(palette.aiAccent)
                            .testTag("quiz-note-indicator"),
                    )
                }
            }
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = if (filledIcons) Icons.Filled.MoreHoriz else Icons.Outlined.MoreHoriz,
                contentDescription = "更多设置",
                tint = palette.textSecondary,
            )
        }
    }
}

private data class QuizPageSlice(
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

@Composable
private fun QuizQuestionPage(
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            Spacer(Modifier.weight(1f))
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
                        viewModel.toggleCurrentMastered()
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
                question.options.forEach { option ->
                    val optionKey = normalizeEliminationKey(option.label)
                    QuizChoiceRow(
                        badge = option.label,
                        text = option.text,
                        selected = option.label.uppercase() in AnswerNormalizer.lettersIn(currentAnswer),
                        multiSelect = question.type == QuestionType.MULTI,
                        reveal = reveal,
                        correct = option.label.uppercase() in AnswerNormalizer.lettersIn(question.correctAnswer),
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
                    onReveal = { viewModel.revealEssay(question.questionId) },
                    onAssess = { viewModel.assessEssay(question.questionId, it) },
                    onInputFocusChanged = onInputFocusChanged,
                )
            }
        }
        AnimatedVisibility(
            visible = feedbackVisible,
            enter = fadeIn(tween(LintiMotion.TransitionMillis)) + expandVertically(tween(LintiMotion.TransitionMillis)),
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
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("quiz-xpair-header"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isCurrent) xPairFg else palette.surface.copy(alpha = 0.9f))
                            .border(
                                width = 1.dp,
                                color = if (isCurrent) xPairFg else xPairFg.copy(alpha = 0.25f),
                                shape = CircleShape,
                            )
                            .clickable { onJumpToIndex(sessionIndex) }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("quiz-xpair-sibling-${idx + 1}"),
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
        if (sharedStem != null) {
            Text(
                text = if (stemExpanded) "收起共用说明" else "展开共用说明",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = xPairFg,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { stemExpanded = !stemExpanded }
                    .padding(vertical = 2.dp)
                    .testTag("quiz-xpair-stem-toggle"),
            )
            AnimatedVisibility(visible = stemExpanded) {
                SelectionContainer {
                    Text(
                        text = sharedStem,
                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
                        color = palette.textPrimary,
                        modifier = Modifier.testTag("quiz-xpair-shared-stem"),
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
            // 顶部清晰语义判分条，正文回归高对比纯净阅读底色
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(headerBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "本人作答 ${stats.total} 次 · 正确率 ${formatPercent(stats.accuracy)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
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
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectMistakeReason(if (selected) null else reason) },
                            label = { Text(reason.label, maxLines = 1) },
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
                    TextButton(onClick = onOpenNote) {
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
    val accuracy = if (total == 0) 0.0 else correct.toDouble() / total
    LintiCard(
        containerColor = palette.heroContainer,
        shapeRadius = 22.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                    color = palette.success,
                    background = palette.success.copy(alpha = 0.16f),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuizSettingsSheet(
    quiz: QuizUiState,
    fontScale: FontScale,
    autoNext: Boolean,
    autoNextDelayMs: Long,
    shuffleOptions: Boolean,
    eyeCarePaper: Boolean,
    onToggleEyeCarePaper: (() -> Unit)?,
    onEditQuestion: (Long) -> Unit,
    onRetry: () -> Unit,
    onToggleFlag: () -> Unit,
    onFontScale: (FontScale) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onAutoNextDelayMs: (Long) -> Unit,
    onShuffleOptions: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isExam = quiz.mode == PracticeMode.EXAM
    val currentId = quiz.currentQuestion?.questionId
    val committed = currentId != null && currentId in quiz.committedIds
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!isExam && currentId != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("试题编辑", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { onEditQuestion(currentId) }) { Text("编辑本题") }
            }
        }
        if (!isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "重练本题",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (committed) palette.textPrimary else palette.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(enabled = committed, onClick = onRetry) { Text("重练") }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("标记本题", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(
                checked = quiz.currentFlagged,
                onCheckedChange = { onToggleFlag() },
            )
        }
        if (onToggleEyeCarePaper != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("护眼纸张", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = eyeCarePaper,
                    onCheckedChange = { onToggleEyeCarePaper() },
                    modifier = Modifier.testTag("quiz-setting-eye-care"),
                )
            }
        }
        if (!isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("选项乱序", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                    Text("防背选项位置，下次进入练习生效", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                }
                Switch(
                    checked = shuffleOptions,
                    onCheckedChange = onShuffleOptions,
                    modifier = Modifier.testTag("quiz-setting-shuffle-options"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("答对自动跳转下一题", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = autoNext, onCheckedChange = onAutoNext)
            }
            if (autoNext) {
                Text("跳转延迟", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuizPreferences.AUTO_NEXT_DELAY_OPTIONS.forEach { delayMs ->
                        val secondsLabel = when (delayMs) {
                            600L -> "0.6 秒"
                            1200L -> "1.2 秒"
                            else -> "2.0 秒"
                        }
                        LintiFilterChip(
                            modifier = Modifier.testTag("quiz-setting-auto-next-$delayMs"),
                            selected = autoNextDelayMs == delayMs,
                            onClick = { onAutoNextDelayMs(delayMs) },
                            label = secondsLabel,
                        )
                    }
                }
            }
        }
        ThinDivider()
        Text("字体大小", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FontScale.entries.forEach { value ->
                LintiFilterChip(
                    selected = fontScale == value,
                    onClick = { onFontScale(value) },
                    label = value.label,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedActionButton(
            text = "完成",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
    }
}

internal fun scaledTextStyle(style: TextStyle, factor: Float): TextStyle =
    if (factor == 1f) {
        style
    } else {
        style.copy(
            fontSize = if (style.fontSize.isSpecified) style.fontSize * factor else style.fontSize,
            lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * factor else style.lineHeight,
        )
    }
