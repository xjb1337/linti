package com.xjb.linti.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FlashcardReview
import com.xjb.linti.domain.FlashcardSchedule
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.Question
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private fun millisUntilNextLocalMidnight(zone: ZoneId = ZoneId.systemDefault()): Long {
    val now = Instant.now()
    val nextMidnight = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
    return (nextMidnight.toEpochMilli() - now.toEpochMilli()).coerceAtLeast(1_000L)
}

private data class FlashcardUndoState(
    val questionId: Long,
    val previousReview: FlashcardReview?,
    val previousTail: List<Long>,
    val previousIndex: Int,
    val previousAll: Boolean,
)

@Composable
fun FlashcardsScreen(
    viewModel: LintiViewModel,
    bankId: Long?,
    onBack: () -> Unit,
) {
    val limit by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val skipMastered by viewModel.skipMasteredInPractice.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var selectedBankId by rememberSaveable(bankId) { mutableStateOf<Long?>(null) }
    val effectiveBankId = bankId ?: selectedBankId
    val lock = remember(effectiveBankId) { Mutex() }
    var snapshot by remember(effectiveBankId) { mutableStateOf<LintiRepository.FlashcardSnapshot?>(null) }
    var tail by rememberSaveable(
        effectiveBankId,
        stateSaver = listSaver(save = { it }, restore = { it }),
    ) { mutableStateOf<List<Long>>(emptyList()) }
    var lastUndo by remember(effectiveBankId) { mutableStateOf<FlashcardUndoState?>(null) }
    var all by rememberSaveable(effectiveBankId) { mutableStateOf(false) }
    var index by rememberSaveable(effectiveBankId) { mutableIntStateOf(0) }
    var showAnswer by rememberSaveable(effectiveBankId) { mutableStateOf(false) }
    var saving by remember(effectiveBankId) { mutableStateOf(false) }
    var rateResetKey by remember(effectiveBankId) { mutableIntStateOf(0) }
    var tick by remember(effectiveBankId) { mutableIntStateOf(0) }

    LaunchedEffect(effectiveBankId, skipMastered, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                viewModel.syncRevision.collect {
                    lock.withLock { snapshot = viewModel.loadFlashcards(effectiveBankId) }
                    tick++
                }
            }
            launch {
                while (true) {
                    delay(millisUntilNextLocalMidnight())
                    lock.withLock { snapshot = viewModel.loadFlashcards(effectiveBankId) }
                    tick++
                }
            }
        }
    }
    // tick 使本地日期变化后，即使数据未变也会重新计算队列。
    val queue = remember(snapshot, limit, tail, tick) {
        snapshot?.let { viewModel.flashcardQueue(it, limit, tail) }
    }
    val visible = if (all) snapshot?.questions.orEmpty() else queue?.questions.orEmpty()
    val safeIndex = index.coerceIn(0, (visible.size - 1).coerceAtLeast(0))
    val current = visible.getOrNull(safeIndex)
    val previousStep = snapshot?.reviews?.firstOrNull { it.questionId == current?.id }?.step ?: 0
    LaunchedEffect(current?.id, all) { showAnswer = false }

    FlashcardStudyContent(
        questions = visible,
        index = safeIndex,
        dueCount = queue?.questions?.size ?: 0,
        all = all,
        loading = snapshot == null,
        nextDueText = queue?.nextDueAt?.let(viewModel::flashcardDueText),
        showAnswer = showAnswer,
        fuzzyDays = FlashcardSchedule.fuzzyDays(previousStep),
        rememberedDays = FlashcardSchedule.rememberedDays(previousStep),
        saving = saving,
        banks = if (bankId == null && banks.size > 1) banks else emptyList(),
        selectedBankId = selectedBankId,
        onBankFilterChange = { nextBankId ->
            if (!saving) {
                selectedBankId = nextBankId
            }
        },
        canUndo = lastUndo != null,
        onUndo = {
            val undo = lastUndo
            if (!saving && undo != null) {
                saving = true
                viewModel.launchTask {
                    try {
                        lock.withLock {
                            snapshot = viewModel.undoFlashcardReview(
                                questionId = undo.questionId,
                                previous = undo.previousReview,
                                bankId = effectiveBankId,
                            )
                            tail = undo.previousTail
                            all = undo.previousAll
                        }
                        index = undo.previousIndex
                        showAnswer = false
                        lastUndo = null
                    } finally {
                        saving = false
                    }
                }
            }
        },
        fontScale = fontScale,
        onBack = onBack,
        onModeChange = { selectedAll -> all = selectedAll; index = 0; showAnswer = false },
        onToggleAnswer = { if (!saving) showAnswer = !showAnswer },
        onPrevious = { if (!saving && safeIndex > 0) { index = safeIndex - 1; showAnswer = false } },
        onNext = { if (!saving && safeIndex < visible.lastIndex) { index = safeIndex + 1; showAnswer = false } },
        onRate = { rating ->
            if (!saving && current != null) {
                saving = true
                val ratedId = current.id
                val prevIndex = safeIndex
                val prevAll = all
                val prevTail = tail
                val nextIndex = if (all && visible.isNotEmpty()) (safeIndex + 1) % visible.size else 0
                viewModel.launchTask {
                    try {
                        lock.withLock {
                            val result = viewModel.reviewFlashcardWithUndo(ratedId, rating, effectiveBankId)
                            tail = tail.filterNot { it == ratedId } +
                                if (rating == FlashcardRating.FORGOT) listOf(ratedId) else emptyList()
                            snapshot = result.snapshot
                            lastUndo = FlashcardUndoState(
                                questionId = ratedId,
                                previousReview = result.previous,
                                previousTail = prevTail,
                                previousIndex = prevIndex,
                                previousAll = prevAll,
                            )
                        }
                        index = nextIndex
                        showAnswer = false
                    } finally {
                        saving = false
                        rateResetKey++
                    }
                }
            } else {
                rateResetKey++
            }
        },
        answerExtra = { question -> AiExplanationSection(question.id, viewModel) },
        rateResetKey = rateResetKey,
    )
}

@Composable
internal fun FlashcardStudyContent(
    questions: List<Question>,
    index: Int,
    dueCount: Int,
    all: Boolean,
    loading: Boolean,
    nextDueText: String?,
    showAnswer: Boolean,
    fuzzyDays: Int,
    rememberedDays: Int,
    saving: Boolean,
    banks: List<BankSummary>,
    selectedBankId: Long?,
    onBankFilterChange: (Long?) -> Unit,
    canUndo: Boolean,
    onUndo: () -> Unit,
    fontScale: FontScale,
    onBack: () -> Unit,
    onModeChange: (Boolean) -> Unit,
    onToggleAnswer: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onRate: ((FlashcardRating) -> Unit)? = null,
    answerExtra: @Composable (Question) -> Unit = {},
    rateResetKey: Int = 0,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "试题闪卡",
            subtitle = if (questions.isEmpty()) null else "${index + 1} / ${questions.size}",
            onBack = onBack,
        )
        if (banks.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LintiFilterChip(
                    selected = selectedBankId == null,
                    onClick = { onBankFilterChange(null) },
                    label = "全部题库",
                    enabled = !saving,
                    modifier = Modifier.testTag("flashcard-bank-all"),
                )
                banks.forEach { bank ->
                    LintiFilterChip(
                        selected = selectedBankId == bank.id,
                        onClick = { onBankFilterChange(bank.id) },
                        label = bank.name,
                        enabled = !saving,
                        modifier = Modifier.testTag("flashcard-bank-${bank.id}"),
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LintiFilterChip(
                    selected = !all,
                    onClick = { onModeChange(false) },
                    label = "待复习 $dueCount",
                    enabled = !saving,
                )
                LintiFilterChip(
                    selected = all,
                    onClick = { onModeChange(true) },
                    label = "全部",
                    enabled = !saving,
                )
            }
            if (canUndo) {
                TextButton(
                    onClick = onUndo,
                    enabled = !saving,
                    modifier = Modifier.testTag("flashcard-undo"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("撤销")
                }
            }
        }
        if (questions.isNotEmpty()) {
            SimpleProgressBar(
                progress = (index + 1f) / questions.size,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            FlashcardContent(
                questions = questions,
                index = index,
                showAnswer = showAnswer,
                onToggleAnswer = onToggleAnswer,
                onPrevious = onPrevious,
                onNext = onNext,
                showNavigation = all,
                rememberedDays = rememberedDays,
                reviewing = saving,
                modifier = Modifier.weight(1f),
                answerExtra = answerExtra,
                fuzzyDays = fuzzyDays,
                onRate = onRate,
                fontScale = fontScale,
                rateResetKey = rateResetKey,
            )
        } else {
            EmptyState(
                title = if (loading) "正在载入" else if (all) "暂无可翻看的题目" else "今天复习完了",
                message = if (!loading && !all) nextDueText?.let { "下次到期：$it" } else null,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}
