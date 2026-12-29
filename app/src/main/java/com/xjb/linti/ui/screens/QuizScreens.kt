package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.QuizAnswerSheetModal
import com.xjb.linti.ui.components.QuizNoteSheet
import com.xjb.linti.ui.VolumeKeyDispatcher
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LintiPalette
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiMotion
import kotlinx.coroutines.delay

internal val QuizWideScreenBreakpoint = 840.dp
internal val QuizSinglePaneMaxWidth = 760.dp

internal fun shouldUseQuizWideLayout(width: androidx.compose.ui.unit.Dp): Boolean =
    width >= QuizWideScreenBreakpoint

internal fun xPairColors(palette: LintiPalette): Pair<Color, Color> =
    palette.xPairAccent to palette.xPairSoft

internal fun xPairBorderColor(palette: LintiPalette): Color = palette.xPairBorder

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
    onStudySettings: () -> Unit = {},
) {
    val quiz by viewModel.quizState.collectAsStateWithLifecycle()
    if (quiz.active && quiz.lockedAt != null) {
        LockedEssayReview(quiz, viewModel, onBack)
        return
    }
    val eliminatedByQuestion by viewModel.eliminatedOptions.collectAsStateWithLifecycle()
    val submittingToken by viewModel.submittingExamToken.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val autoNext by viewModel.autoNextOnCorrect.collectAsStateWithLifecycle()
    val autoNextDelayMs by viewModel.autoNextDelayMs.collectAsStateWithLifecycle()
    val shuffleOptions by viewModel.shufflePracticeOptions.collectAsStateWithLifecycle()
    val volumeKeyNavigation by viewModel.volumeKeyNavigation.collectAsStateWithLifecycle()
    val pagerJump by viewModel.pagerJump.collectAsStateWithLifecycle()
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
    var noteText by remember { mutableStateOf("") }
    var noteOriginal by remember { mutableStateOf("") }
    var loadedNoteKey by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var showNoteDiscardConfirm by rememberSaveable { mutableStateOf(false) }
    var showScratchpad by rememberSaveable { mutableStateOf(false) }
    var showShortcutHelp by rememberSaveable { mutableStateOf(false) }
    var materialExpanded by rememberSaveable(quiz.sessionToken, quiz.currentQuestion?.questionId) {
        mutableStateOf(
            quiz.currentQuestion?.let { question ->
                !question.isXPairMatch && !question.sharedStem.isNullOrBlank()
            } == true,
        )
    }
    var showRoundSummary by rememberSaveable(quiz.sessionToken) { mutableStateOf(false) }
    var replayStarting by remember(quiz.sessionToken) { mutableStateOf(false) }
    var completionNotified by rememberSaveable(quiz.sessionToken) { mutableStateOf(false) }
    var highlightClearSheetOpen by remember { mutableStateOf(false) }
    var highlightModeQuestionId by rememberSaveable(quiz.sessionToken) { mutableStateOf<Long?>(null) }
    var hasInputFocus by remember { mutableStateOf(false) }
    var hasFollowUpFocus by remember { mutableStateOf(false) }
    var noteRefresh by remember { mutableIntStateOf(0) }
    var pendingJump by remember(quiz.sessionToken) { mutableStateOf<Int?>(null) }
    var autoNextCancelToken by remember(quiz.sessionToken) { mutableIntStateOf(0) }
    val isSubmitting = submittingToken == quiz.sessionToken
    LaunchedEffect(quiz.sessionToken, quiz.currentQuestion?.type) {
        if (quiz.active && quiz.mode != PracticeMode.EXAM && quiz.currentQuestion?.options?.isNotEmpty() == true) {
            viewModel.showEliminationHintOnce()
        }
    }
    var isLeaving by remember { mutableStateOf(false) }
    var isRestoring by remember { mutableStateOf(false) }
    val hasOpenOverlay = showSettings || showAnswerSheet || showSubmitConfirm ||
        showExitConfirm || showRetryConfirm || noteDialogFor != null ||
        showNoteDiscardConfirm || showScratchpad || highlightClearSheetOpen ||
        showRoundSummary || showShortcutHelp || hasInputFocus || hasFollowUpFocus
    val latestReciting by rememberUpdatedState(quiz.reciting)
    val latestHasOverlay by rememberUpdatedState(hasOpenOverlay || highlightModeQuestionId != null)
    val volumeNavEnabled = quiz.active && quiz.currentQuestion != null && volumeKeyNavigation && !hasOpenOverlay
    val keyboardNavEnabled = quiz.active && quiz.currentQuestion != null && !hasOpenOverlay
    LaunchedEffect(quiz.currentIndex, quiz.sessionToken) {
        hasInputFocus = false
        hasFollowUpFocus = false
        val activeQid = quiz.currentQuestion?.questionId
        if (highlightModeQuestionId != activeQid) {
            highlightModeQuestionId = null
        }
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
            } else if (question.type == QuestionType.ESSAY && !quiz.strictExam) {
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
    val eliminateByIndex: (Int) -> Boolean = { index ->
        val question = quiz.currentQuestion
        if (question == null || (quiz.reciting && quiz.canSwitchRecite) || quiz.revealed(question.questionId)) {
            false
        } else {
            val optionKey = when (question.type) {
                QuestionType.SINGLE, QuestionType.MULTI -> question.options.getOrNull(index)?.label
                QuestionType.JUDGE -> when (index) {
                    0 -> "true"
                    1 -> "false"
                    else -> null
                }
                QuestionType.FILL, QuestionType.ESSAY -> null
            }
            if (optionKey != null) {
                viewModel.toggleEliminated(question.questionId, optionKey)
                true
            } else {
                false
            }
        }
    }
    val onEliminateByIndex by rememberUpdatedState(eliminateByIndex)
    val favoriteAction: () -> Boolean = {
        if (quiz.currentQuestion == null) {
            false
        } else {
            viewModel.toggleCurrentBookmark()
            true
        }
    }
    val onFavoriteAction by rememberUpdatedState(favoriteAction)
    val noteAction: () -> Boolean = {
        val questionId = quiz.currentQuestion?.questionId
        if (quiz.mode != PracticeMode.EXAM && questionId != null) {
            autoNextCancelToken++
            noteDialogFor = questionId
            true
        } else {
            false
        }
    }
    val onNoteAction by rememberUpdatedState(noteAction)
    val masteredAction: () -> Boolean = {
        val questionId = quiz.currentQuestion?.questionId
        if (quiz.mode != PracticeMode.EXAM && questionId != null) {
            viewModel.toggleMastered(questionId)
            true
        } else {
            false
        }
    }
    val onMasteredAction by rememberUpdatedState(masteredAction)
    val materialAction: () -> Boolean = {
        val question = quiz.currentQuestion
        if (question != null && !question.sharedStem.isNullOrBlank()) {
            materialExpanded = !materialExpanded
            true
        } else {
            false
        }
    }
    val onMaterialAction by rememberUpdatedState(materialAction)
    val helpAction: () -> Boolean = {
        showShortcutHelp = true
        true
    }
    val onHelpAction by rememberUpdatedState(helpAction)
    val flagAction: () -> Boolean = {
        if (quiz.mode == PracticeMode.EXAM && quiz.currentQuestion != null) {
            viewModel.toggleCurrentFlag()
            true
        } else {
            false
        }
    }
    val onFlagAction by rememberUpdatedState(flagAction)
    val volumeRegistration = remember {
        VolumeKeyDispatcher.register(
            enabled = volumeNavEnabled,
            onNext = { onNextQuestion() },
            onPrev = { onPrevQuestion() },
            keyboardEnabled = keyboardNavEnabled,
            onSelectOption = { index -> onSelectOptionByIndex(index) },
            onConfirmOrNext = { onConfirmOrNextAction() },
            onToggleEliminate = { index -> onEliminateByIndex(index) },
            onFavorite = { onFavoriteAction() },
            onNote = { onNoteAction() },
            onMastered = { onMasteredAction() },
            onToggleMaterial = { onMaterialAction() },
            onToggleHelp = { onHelpAction() },
            onToggleFlag = { onFlagAction() },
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
        if (showShortcutHelp) {
            showShortcutHelp = false
            return
        }
        if (showScratchpad) {
            showScratchpad = false
            return
        }
        if (highlightModeQuestionId != null) {
            highlightModeQuestionId = null
            return
        }
        if (showRoundSummary) {
            showRoundSummary = false
            return
        }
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
        if (questionId == null) {
            noteText = ""
            noteOriginal = ""
            loadedNoteKey = null
        } else {
            val key = questionId to noteRefresh
            if (loadedNoteKey != key) {
                val loaded = viewModel.loadNote(questionId)
                val draft = viewModel.getNoteDraft(questionId)
                noteOriginal = loaded
                noteText = draft ?: loaded
                loadedNoteKey = key
            }
        }
    }
    fun requestCloseNote() {
        if (noteText != noteOriginal) {
            showNoteDiscardConfirm = true
        } else {
            noteDialogFor?.let(viewModel::clearNoteDraft)
            noteDialogFor = null
        }
    }

    if (!quiz.active || quiz.currentQuestion == null) {
        val activeExamDraft = examDrafts?.firstOrNull()
        val activeExamBankName = activeExamDraft?.let { draft ->
            banks.firstOrNull { it.id == draft.bankId }?.name
        }
        val resumablePractice = lastPracticeSession
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(modifier = Modifier.padding(horizontal = 16.dp), title = "答题", onBack = onBack)
            EmptyState(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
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
        return
    }

    val questions = quiz.questions
    val pagerState = key(quiz.sessionToken) {
        rememberPagerState(initialPage = quiz.currentIndex) { questions.size }
    }
    val scrollGuard = remember(quiz.sessionToken) { PagerScrollGuard() }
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
    LaunchedEffect(pagerState, pagerJump, quiz.sessionToken) {
        val target = quiz.currentIndex
        if (pagerState.settledPage != target) {
            try {
                pagerState.animateScrollToPage(target)
            } finally {
                if (scrollGuard.target == target) scrollGuard.target = null
            }
        } else {
            if (scrollGuard.target == target) scrollGuard.target = null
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
                        val isMilestone = consecutiveCorrect == 3 || (consecutiveCorrect >= 5 && consecutiveCorrect % 5 == 0)
                        haptic.performHapticFeedback(
                            if (isMilestone) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
                        )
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
                    pendingJump = cancelBefore
                    try {
                        delay(autoNextDelayMs)
                    } finally {
                        pendingJump = null
                    }
                    if (autoNextCancelToken == cancelBefore &&
                        pagerState.settledPage == indexAtCommit &&
                        !pagerState.isScrollInProgress &&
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
        currentHasNote = if (quiz.mode == PracticeMode.EXAM || questionId == null) false else viewModel.loadNote(questionId).isNotBlank()
    }

    val roundSummary = remember(
        quiz.questions,
        quiz.committedIds,
        quiz.answerViewedIds,
        quiz.outcomesByQuestionId,
    ) {
        buildQuizRoundSummary(
            questions = quiz.questions,
            committedIds = quiz.committedIds,
            answerViewedIds = quiz.answerViewedIds,
            outcomes = quiz.outcomesByQuestionId,
        )
    }
    val summaryEligible = quiz.mode != PracticeMode.EXAM &&
        quiz.mode != PracticeMode.RECITE &&
        quiz.mode != PracticeMode.FLASHCARD &&
        !quiz.reciting
    val primaryNavigation = remember(
        quiz.questions,
        quiz.committedIds,
        quiz.currentIndex,
        quiz.mode,
        quiz.reciting,
    ) {
        resolveQuizPrimaryNavigation(
            questions = quiz.questions,
            committedIds = quiz.committedIds,
            currentIndex = quiz.currentIndex,
            mode = quiz.mode,
            reciting = quiz.reciting,
        )
    }
    LaunchedEffect(quiz.sessionToken, summaryEligible, roundSummary.completed) {
        if (!summaryEligible) {
            showRoundSummary = false
        } else if (roundSummary.completed && !completionNotified) {
            completionNotified = true
            viewModel.showMessage("本轮已完成，可查看总结")
        }
    }
    fun replayRoundWrongs() {
        val wrongIds = roundSummary.wrongQuestionIds
        if (replayStarting || wrongIds.isEmpty()) return
        val token = quiz.sessionToken
        val bankId = quiz.bankId
        val bankName = quiz.bankName
        replayStarting = true
        viewModel.launchTask {
            try {
                val result = viewModel.startWrongQuestionIdsQuiz(
                    bankId = bankId,
                    bankName = bankName,
                    questionIds = wrongIds,
                )
                if (result.started) {
                    showRoundSummary = false
                    result.message?.takeIf { it.isNotBlank() }?.let(viewModel::showMessage)
                } else {
                    viewModel.showMessage(result.message ?: "无法开始本轮错题重练")
                }
            } finally {
                if (viewModel.quizState.value.sessionToken == token) {
                    replayStarting = false
                }
            }
        }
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
            onBack = { handleBack() },
            onSetReciting = { reciting ->
                autoNextCancelToken++
                viewModel.setReciting(reciting)
            },
            onToggleBookmark = {
                autoNextCancelToken++
                viewModel.toggleCurrentBookmark()
            },
            onOpenSettings = {
                autoNextCancelToken++
                showSettings = true
            },
            onWarningChange = { countdownWarning = it },
        )
        val doneCount = remember(quiz.questions, quiz.answers, quiz.mode, quiz.committedIds) {
            if (quiz.mode == PracticeMode.EXAM) quiz.answeredCount else quiz.committedIds.size
        }
        SimpleProgressBar(
            progress = doneCount.toFloat() / questions.size,
            height = 2.5.dp,
            trackColor = palette.surfaceHigh.copy(alpha = 0.65f),
            progressColor = if (quiz.mode == PracticeMode.EXAM && countdownWarning) {
                palette.warning
            } else {
                palette.primary
            },
            progressDescription = "已完成 $doneCount/${questions.size}",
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
            val showSharedStem = currentVisible != null &&
                !currentVisible.isXPairMatch &&
                !currentVisible.sharedStem.isNullOrBlank() &&
                materialExpanded
            val clampedSplit = splitFraction.coerceIn(0.20f, 0.65f)
            val clampedWideSplit = wideSplitFraction.coerceIn(0.28f, 0.60f)
            val sharedStemPane: @Composable (Modifier, QuizQuestion) -> Unit = { paneModifier, question ->
                val groupMembersWithIndex = remember(groupMembersByGroupId, question.groupId) {
                    val gid = question.groupId ?: return@remember emptyList<Pair<Int, QuizQuestion>>()
                    groupMembersByGroupId[gid].orEmpty()
                }
                val groupPosition = remember(groupMembersWithIndex, question.questionId) {
                    val idx = groupMembersWithIndex.indexOfFirst { it.second.questionId == question.questionId }
                    if (idx >= 0) "${idx + 1}/${groupMembersWithIndex.size}" else null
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
                val activeHighlightMode = highlightModeQuestionId != null &&
                    highlightModeQuestionId == currentVisible?.questionId
                key(quiz.sessionToken) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !activeHighlightMode,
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
                        val essayShown = !quiz.strictExam && question.type == QuestionType.ESSAY &&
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
                            strictExam = quiz.strictExam,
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
                            highlightMode = highlightModeQuestionId == qid,
                            onHighlightModeChange = { enabled ->
                                highlightModeQuestionId = when {
                                    enabled -> qid
                                    highlightModeQuestionId == qid -> null
                                    else -> highlightModeQuestionId
                                }
                            },
                            materialExpanded = materialExpanded,
                            onMaterialExpandedChange = { materialExpanded = it },
                            hasNote = if (page == pagerState.currentPage) currentHasNote else false,
                            scratchpadOpen = showScratchpad,
                            onOpenScratchpad = {
                                autoNextCancelToken++
                                showScratchpad = !showScratchpad
                            },
                            onOpenQuickNote = if (quiz.mode != PracticeMode.EXAM) {
                                {
                                    autoNextCancelToken++
                                    noteDialogFor = qid
                                }
                            } else {
                                null
                            },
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
                                    .width(48.dp)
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
            if (pendingJump == autoNextCancelToken) {
                val remaining = remember(pendingJump) { androidx.compose.animation.core.Animatable(1f) }
                LaunchedEffect(pendingJump) {
                    remaining.animateTo(0f, tween(autoNextDelayMs.toInt()))
                }
                androidx.compose.material3.FilledTonalButton(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp),
                    onClick = { autoNextCancelToken++ },
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        progress = { remaining.value }, modifier = Modifier.size(16.dp), strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("即将跳题 · 取消")
                }
            }
            val currentQid = quiz.currentQuestion?.questionId
            if (showScratchpad && currentQid != null) {
                key(quiz.sessionToken, currentQid) {
                    QuizScratchpadLayer(
                        viewModel = viewModel,
                        sessionToken = quiz.sessionToken,
                        questionId = currentQid,
                        onClose = { showScratchpad = false },
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = summaryEligible && roundSummary.completed && showRoundSummary,
            enter = fadeIn(tween(LintiMotion.QuickMillis)) + expandVertically(tween(LintiMotion.QuickMillis)),
            exit = fadeOut(tween(LintiMotion.QuickMillis)) + shrinkVertically(tween(LintiMotion.QuickMillis)),
        ) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PracticeRoundSummaryPanel(
                    summary = roundSummary,
                    replaying = replayStarting,
                    onReplayWrong = ::replayRoundWrongs,
                    onComplete = {
                        showRoundSummary = false
                        handleBack()
                    },
                    onClose = { showRoundSummary = false },
                    onWrongBook = { onWrongBook(quiz.bankId) },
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
                AnimatedVisibility(
                    visible = showBottomConfirm,
                    enter = fadeIn(tween(LintiMotion.QuickMillis)) + expandVertically(tween(LintiMotion.QuickMillis)),
                    exit = fadeOut(tween(LintiMotion.QuickMillis)) + shrinkVertically(tween(LintiMotion.QuickMillis)),
                ) {
                    if (activeQuestion != null) {
                        val confirmLabel = if (activeQuestion.type == QuestionType.MULTI) {
                            val selectedCount = AnswerNormalizer.lettersIn(quiz.answers[activeQuestion.questionId]).size
                            if (selectedCount > 0) "确认答案 · 已选 $selectedCount 项" else "确认答案"
                        } else if (activeQuestion.acceptedAnswers.size > 1) {
                            val filled = AnswerNormalizer.fillParts(quiz.answers[activeQuestion.questionId].orEmpty()).count { it.isNotBlank() }
                            "确认答案 · 已填 $filled/" + activeQuestion.acceptedAnswers.size
                        } else {
                            "确认答案"
                        }
                        Column {
                            ThinDivider()
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                PrimaryActionButton(
                                    text = confirmLabel,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.commitAnswer(activeQuestion.questionId)
                                    },
                                    enabled = viewModel.canCommit(activeQuestion.questionId),
                                    modifier = Modifier.fillMaxWidth().testTag("quiz-bottom-confirm"),
                                )
                            }
                        }
                    }
                }
                ThinDivider()
                val fontScaleFactor = LocalDensity.current.fontScale
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val compactNavLabels = maxWidth < 318.dp || fontScaleFactor >= 1.35f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (quiz.mode == PracticeMode.EXAM) 8.dp else 4.dp),
                    ) {
                        if (quiz.mode == PracticeMode.EXAM) {
                            OutlinedActionButton(
                                text = "答题卡 $doneCount/${questions.size}",
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    autoNextCancelToken++
                                    showAnswerSheet = true
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics {
                                        contentDescription = "答题卡，已答 $doneCount/${questions.size}"
                                    }
                                    .testTag("quiz-answer-sheet-button"),
                            )
                            PrimaryActionButton(
                                text = "交卷",
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showSubmitConfirm = true
                                },
                                enabled = !isSubmitting,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            val hasPrev = quiz.currentIndex > 0
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .widthIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = hasPrev) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.goToQuestion(quiz.currentIndex - 1)
                                    }
                                    .padding(horizontal = if (compactNavLabels) 12.dp else 6.dp)
                                    .semantics {
                                        contentDescription = "上一题"
                                        role = Role.Button
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.ChevronLeft,
                                    contentDescription = null,
                                    tint = if (hasPrev) palette.textPrimary else palette.textTertiary,
                                    modifier = Modifier.size(18.dp),
                                )
                                if (!compactNavLabels) {
                                    Text(
                                        text = "上一题",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (hasPrev) palette.textPrimary else palette.textTertiary,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        autoNextCancelToken++
                                        showAnswerSheet = true
                                    }
                                    .padding(horizontal = 8.dp)
                                    .testTag("quiz-answer-sheet-button")
                                    .semantics {
                                        contentDescription = "答题卡，已做 ${quiz.committedIds.size}/${questions.size} 题"
                                        role = Role.Button
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.GridView,
                                    contentDescription = null,
                                    tint = palette.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "${quiz.committedIds.size}/${questions.size}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = palette.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val primaryAction = primaryNavigation
                            val primaryEnabled = primaryAction != QuizPrimaryNavigationAction.Disabled
                            val primaryLabel = when (primaryAction) {
                                is QuizPrimaryNavigationAction.CatchUp ->
                                    if (compactNavLabels) "补做 ${primaryAction.remaining}" else "补做剩余 ${primaryAction.remaining} 题"
                                QuizPrimaryNavigationAction.Summary -> "本轮总结"
                                QuizPrimaryNavigationAction.Next,
                                QuizPrimaryNavigationAction.Disabled -> "下一题"
                            }
                            val showPrimaryLabel = !compactNavLabels ||
                                primaryAction !is QuizPrimaryNavigationAction.Next
                            val nextFg = if (primaryEnabled) palette.primary else palette.textTertiary
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .widthIn(min = 48.dp, max = if (compactNavLabels) 128.dp else 180.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = primaryEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        when (primaryAction) {
                                            is QuizPrimaryNavigationAction.CatchUp ->
                                                viewModel.goToQuestion(primaryAction.targetIndex)
                                            QuizPrimaryNavigationAction.Summary -> {
                                                autoNextCancelToken++
                                                showRoundSummary = true
                                            }
                                            QuizPrimaryNavigationAction.Next ->
                                                viewModel.goToQuestion(quiz.currentIndex + 1)
                                            QuizPrimaryNavigationAction.Disabled -> Unit
                                        }
                                    }
                                    .padding(
                                        start = if (compactNavLabels) 12.dp else 6.dp,
                                        end = if (compactNavLabels) 12.dp else 6.dp,
                                    )
                                    .semantics {
                                        contentDescription = primaryLabel
                                        role = Role.Button
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                if (showPrimaryLabel) {
                                    Text(
                                        text = primaryLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = nextFg,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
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
        val currentId = quiz.currentQuestion?.questionId
        val currentCommitted = currentId != null && currentId in quiz.committedIds
        LintiSheet(
            title = "答题工具",
            onDismiss = { showSettings = false },
        ) {
            QuizSettingsSheet(
                quiz = quiz,
                fontScale = fontScale,
                autoNext = autoNext,
                autoNextDelayMs = autoNextDelayMs,
                shuffleOptions = shuffleOptions,
                onFontScale = viewModel::setFontScale,
                onStudySettings = { showSettings = false; onStudySettings() },
                onAutoNext = viewModel::setAutoNextOnCorrect,
                onAutoNextDelayMs = viewModel::setAutoNextDelayMs,
                onShuffleOptions = viewModel::setShufflePracticeOptions,
                hasNote = currentHasNote,
                scratchpadOpen = showScratchpad,
                eyeCarePaper = eyeCarePaper,
                currentCommitted = currentCommitted,
                onOpenScratchpad = {
                    showSettings = false
                    autoNextCancelToken++
                    showScratchpad = !showScratchpad
                },
                onOpenNote = if (quiz.mode != PracticeMode.EXAM && currentId != null) {
                    {
                        showSettings = false
                        autoNextCancelToken++
                        noteDialogFor = currentId
                    }
                } else {
                    null
                },
                onToggleFlag = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleCurrentFlag()
                },
                onToggleMastered = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    autoNextCancelToken++
                    viewModel.toggleCurrentMastered()
                },
                onRetryQuestion = if (quiz.mode != PracticeMode.EXAM) {
                    {
                        showSettings = false
                        autoNextCancelToken++
                        showRetryConfirm = true
                    }
                } else {
                    null
                },
                onEditQuestion = if (quiz.mode != PracticeMode.EXAM && currentId != null) {
                    {
                        showSettings = false
                        autoNextCancelToken++
                        onEditQuestion(currentId)
                    }
                } else {
                    null
                },
                onToggleEyeCarePaper = onToggleEyeCarePaper,
                onOpenShortcutHelp = {
                    showSettings = false
                    showShortcutHelp = true
                },
            )
        }
    }

    if (showShortcutHelp) {
        QuizShortcutHelpSheet(onDismiss = { showShortcutHelp = false })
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
        val pending = quiz.pendingEssays.size
        val partialFills = questions.count { q ->
            val answer = quiz.answers[q.questionId].orEmpty()
            q.type == QuestionType.FILL && answer.isNotBlank() && q.acceptedAnswers.size > 1 &&
                AnswerNormalizer.fillParts(answer).count { it.isNotBlank() } < q.acceptedAnswers.size
        }
        val warning = buildString {
            if (partialFills > 0) append("有 $partialFills 道填空题未填完整。")
            if (pending > 0) append("收卷后还有 $pending 道简答题需要自评。")
        }
        LintiConfirmationSheet("确认交卷？", "已答 ${quiz.answeredCount} / ${questions.size} 题，未答 ${questions.size - quiz.answeredCount} 题。交卷后不可修改。$warning",
            if (isSubmitting) "正在判分…" else "确认交卷", confirmEnabled = !isSubmitting, dismissLabel = "继续作答",
            onConfirm = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showSubmitConfirm = false
                viewModel.submitQuiz(quiz.sessionToken)
            },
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
            onTextChange = {
                noteText = it
                viewModel.updateNoteDraft(targetNoteId, it)
            },
            onSave = {
                val contentToSave = noteText
                viewModel.launchTask {
                    if (viewModel.saveNote(targetNoteId, contentToSave)) {
                        viewModel.clearNoteDraft(targetNoteId)
                        noteRefresh++
                        noteDialogFor = null
                    }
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
                targetNoteId?.let(viewModel::clearNoteDraft)
                showNoteDiscardConfirm = false
                noteDialogFor = null
            },
            onDismiss = { showNoteDiscardConfirm = false },
        )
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

@Composable
private fun LockedEssayReview(quiz: QuizUiState, viewModel: LintiViewModel, onBack: () -> Unit) {
    val essays = quiz.pendingEssays
    val question = essays.firstOrNull()
    val token by viewModel.submittingExamToken.collectAsStateWithLifecycle()
    var leaving by remember { mutableStateOf(false) }
    val enabled = token == null && !leaving
    fun leave() {
        if (!enabled) return
        leaving = true
        viewModel.launchTask {
            if (viewModel.leaveExam()) onBack() else leaving = false
        }
    }
    BackHandler { leave() }
    val palette = LocalLintiPalette.current
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (quiz.autoSubmitted) "已到时收卷" else "已收卷", style = MaterialTheme.typography.titleLarge)
        Text("作答已锁定 · 待自评 " + essays.size + " 道 · 自评不计时", color = palette.textSecondary)
        key(question?.questionId) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (question != null) {
                    question.sharedStem?.let { Text(it) }
                    Text(question.stem, style = MaterialTheme.typography.bodyLarge)
                    QuestionImages(question.images)
                    Text("你的答案", color = palette.primary)
                    Text(EssayAnswer.text(quiz.answers[question.questionId].orEmpty()))
                    Text("参考答案", color = palette.success)
                    Text(question.correctAnswer)
                    Text("请对照要点评分，选择后进入下一题。", color = palette.textSecondary)
                } else Text("自评已完成，可以生成成绩报告。")
            }
        }
        if (question == null) {
            PrimaryActionButton("生成成绩报告", onClick = { viewModel.submitQuiz(quiz.sessionToken) }, enabled = enabled, modifier = Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedActionButton("没答对", onClick = { viewModel.assessEssay(question.questionId, false) }, enabled = enabled, modifier = Modifier.weight(1f))
                PrimaryActionButton("答对", onClick = { viewModel.assessEssay(question.questionId, true) }, enabled = enabled, modifier = Modifier.weight(1f))
            }
        }
        OutlinedActionButton("保存并稍后继续", onClick = ::leave, enabled = enabled, modifier = Modifier.fillMaxWidth())
    }
}
