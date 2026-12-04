package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.DailyGoalSummaryRow
import com.xjb.linti.ui.components.FeatureTile
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.StudyFeature
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.formatRelativeDay
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.launch

@Composable
fun PracticeHubScreen(
    viewModel: LintiViewModel,
    onOpenBank: (Long) -> Unit,
    onOpenHome: () -> Unit,
    onQuiz: () -> Unit,
    onExamSetup: (Long) -> Unit,
    onTopicPractice: () -> Unit,
    onExamHistory: () -> Unit,
    onWrongBook: () -> Unit,
    onFavorites: () -> Unit,
    onFlashcards: () -> Unit,
    onRecite: () -> Unit,
    onStats: () -> Unit = {},
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val wrongQuestions by viewModel.wrongQuestions.collectAsStateWithLifecycle()
    val lastPractice by viewModel.lastPracticeSession.collectAsStateWithLifecycle()
    val dailyNewCards by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val flashcardReviews by viewModel.flashcardReviews.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<StudySummary?>(null) }
    var flashcardDueCount by remember { mutableIntStateOf(0) }
    var showExamPicker by remember { mutableStateOf(false) }
    val lastBank = remember(banks) {
        banks.maxWithOrNull(
            compareBy<BankSummary> { it.lastOpenedAt ?: Long.MIN_VALUE }
                .thenBy { it.updatedAt },
        )
    }
    var showRestartConfirm by remember { mutableStateOf(false) }
    val roundComplete = lastBank?.let {
        it.questionCount > 0 && it.sequenceAnsweredCount >= it.questionCount
    } ?: false

    LaunchedEffect(
        banks.size,
        wrongQuestions.size,
        banks.sumOf { it.sequenceAnsweredCount },
        dailyNewCards,
        flashcardReviews,
        attemptCount,
    ) {
        summary = viewModel.studySummary()
        val snapshot = viewModel.loadFlashcards(null)
        flashcardDueCount = viewModel.flashcardQueue(snapshot, dailyNewCards, emptyList()).questions.size
    }

    fun continueSequencePractice() {
        val bank = lastBank
        if (bank == null) {
            onOpenHome()
            return
        }
        if (roundComplete) {
            showRestartConfirm = true
            return
        }
        scope.launch {
            val result = viewModel.startSequenceQuiz(bank.id)
            if (result.started) onQuiz()
            else viewModel.showMessage(result.message ?: "无法继续练习")
        }
    }

    val pageListState = rememberLazyListState()
    val palette = LocalLintiPalette.current
    val pendingWrongCount = wrongQuestions.count { it.wrongItem.pendingReview }
    val favoriteTotal = banks.sumOf { it.favoriteCount }
    LintiCollapsingPage("练习", pageListState) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "练习", subtitle = "复习与模考中心")
            }
            item {
                val session = lastPractice
                if (session != null) {
                    val totalCount = if (session.mode == PracticeMode.SEQUENCE) {
                        banks.firstOrNull { it.id == session.bankId }?.questionCount ?: 0
                    } else {
                        session.totalCount
                    }
                    val currentNumber = (session.currentIndex + 1).coerceIn(0, totalCount)
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 20.dp,
                        onClick = session.bankId?.let { id -> { onOpenBank(id) } },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill("继续上次练习", color = palette.primary, background = palette.primarySoft)
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = viewModel::dismissLastPractice,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = "移除继续练习入口",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Text(
                                text = session.bankName,
                                style = MaterialTheme.typography.titleLarge,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (totalCount > 0) {
                                    "${session.mode.label} · 第 $currentNumber/$totalCount 题"
                                } else {
                                    session.mode.label
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (totalCount > 0) {
                                SimpleProgressBar(progress = currentNumber.toFloat() / totalCount)
                            }
                            PrimaryActionButton(
                                text = "继续练习",
                                modifier = Modifier.fillMaxWidth(),
                                icon = Icons.Outlined.PlayArrow,
                                onClick = {
                                    scope.launch {
                                        val result = viewModel.resumeLastPractice()
                                        if (result.started) onQuiz()
                                        else viewModel.showMessage(result.message ?: "无法继续练习")
                                    }
                                },
                            )
                        }
                    }
                } else {
                    LintiCard(
                        containerColor = palette.primaryPale,
                        borderColor = palette.primary.copy(alpha = 0.25f),
                        shapeRadius = 20.dp,
                        onClick = { lastBank?.let { onOpenBank(it.id) } ?: onOpenHome() },
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill("顺序练习", color = palette.primary, background = palette.primarySoft)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = formatRelativeDay(lastBank?.lastOpenedAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary,
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = lastBank?.name ?: "还没有题库",
                                style = MaterialTheme.typography.titleLarge,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "当前进度",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = lastBank?.let {
                                        "${it.sequenceAnsweredCount}/${it.questionCount}"
                                    } ?: "0/0",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = palette.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(Modifier.height(7.dp))
                            SimpleProgressBar(
                                progress = lastBank?.let {
                                    if (it.questionCount == 0) 0f
                                    else it.sequenceAnsweredCount.toFloat() / it.questionCount
                                } ?: 0f,
                            )
                            Spacer(Modifier.height(14.dp))
                            PrimaryActionButton(
                                text = when {
                                    lastBank == null -> "去导入题库"
                                    roundComplete -> "重新开始一轮"
                                    lastBank.sequenceAnsweredCount > 0 -> "继续练习"
                                    else -> "开始练习"
                                },
                                modifier = Modifier.fillMaxWidth(),
                                icon = Icons.Outlined.PlayArrow,
                                onClick = {
                                    if (lastBank == null) onOpenHome() else continueSequencePractice()
                                },
                            )
                        }
                    }
                }
            }
            item {
                LintiCard(shapeRadius = 20.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "今日学习")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SummaryNumber(
                                value = summary?.todayAnswered?.toString() ?: "—",
                                label = "今日已练",
                                color = palette.primary,
                                modifier = Modifier.weight(1f),
                            )
                            SummaryNumber(
                                value = summary?.pendingWrong?.toString() ?: "—",
                                label = "待复习错题",
                                color = palette.error,
                                modifier = Modifier.weight(1f),
                            )
                            SummaryNumber(
                                value = summary?.accuracy?.let(::formatPercent) ?: "—",
                                label = "累计正确率",
                                color = palette.success,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        val goal = dailyStudyGoal
                        if (goal != null) {
                            ThinDivider()
                            DailyGoalSummaryRow(
                                completed = summary?.todayAnswered ?: 0,
                                goal = goal,
                                onClick = onStats,
                                modifier = Modifier.testTag("practice-daily-goal"),
                            )
                        }
                    }
                }
            }
            item {
                LintiCard(shapeRadius = 20.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader(title = "复习与巩固")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FeatureTile(
                                icon = StudyFeature.WRONG_BOOK.icon,
                                label = "错题本",
                                caption = if (pendingWrongCount > 0) "$pendingWrongCount 待复习" else null,
                                onClick = onWrongBook,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.WRONG_BOOK.iconColor(palette),
                                iconBackground = StudyFeature.WRONG_BOOK.iconBackground(palette),
                                badge = pendingWrongCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                            )
                            FeatureTile(
                                icon = StudyFeature.FLASHCARDS.icon,
                                label = "试题闪卡",
                                caption = if (flashcardDueCount > 0) "$flashcardDueCount 待复习" else null,
                                onClick = onFlashcards,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.FLASHCARDS.iconColor(palette),
                                iconBackground = StudyFeature.FLASHCARDS.iconBackground(palette),
                                badge = flashcardDueCount.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                                badgeColor = palette.aiAccent,
                                badgeBackground = palette.aiSoft,
                            )
                            FeatureTile(
                                icon = StudyFeature.RECITE.icon,
                                label = "背题模式",
                                onClick = onRecite,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.RECITE.iconColor(palette),
                                iconBackground = StudyFeature.RECITE.iconBackground(palette),
                            )
                            FeatureTile(
                                icon = StudyFeature.FAVORITES.icon,
                                label = "收藏练习",
                                onClick = onFavorites,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.FAVORITES.iconColor(palette),
                                iconBackground = StudyFeature.FAVORITES.iconBackground(palette),
                                badge = favoriteTotal.takeIf { it > 0 }?.let { if (it > 99) "99+" else it.toString() },
                                badgeColor = palette.warning,
                                badgeBackground = palette.warningSoft,
                            )
                        }
                        SectionHeader(title = "练测与模考")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FeatureTile(
                                icon = StudyFeature.SEQUENCE.icon,
                                label = "顺序练习",
                                caption = lastBank?.let { "${it.sequenceAnsweredCount}/${it.questionCount}" } ?: "选择题库",
                                onClick = ::continueSequencePractice,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.SEQUENCE.iconColor(palette),
                                iconBackground = StudyFeature.SEQUENCE.iconBackground(palette),
                            )
                            FeatureTile(
                                icon = StudyFeature.TOPIC.icon,
                                label = "专项练习",
                                onClick = onTopicPractice,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.TOPIC.iconColor(palette),
                                iconBackground = StudyFeature.TOPIC.iconBackground(palette),
                            )
                            FeatureTile(
                                icon = StudyFeature.EXAM.icon,
                                label = "模拟考试",
                                onClick = {
                                    when {
                                        banks.isEmpty() -> {
                                            viewModel.showMessage("先导入题库，再发起考试")
                                            onOpenHome()
                                        }
                                        banks.size == 1 -> onExamSetup(banks.first().id)
                                        else -> showExamPicker = true
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.EXAM.iconColor(palette),
                                iconBackground = StudyFeature.EXAM.iconBackground(palette),
                            )
                            FeatureTile(
                                icon = StudyFeature.EXAM_HISTORY.icon,
                                label = "模考历史",
                                onClick = onExamHistory,
                                modifier = Modifier.weight(1f),
                                iconColor = StudyFeature.EXAM_HISTORY.iconColor(palette),
                                iconBackground = StudyFeature.EXAM_HISTORY.iconBackground(palette),
                            )
                        }
                    }
                }
            }
            item {
                LintiCard(
                    containerColor = palette.surfaceContainer,
                    borderColor = palette.line.copy(alpha = 0.7f),
                    shapeRadius = 16.dp,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "累计答题 ${summary?.totalAnswered ?: 0} 题 · 已完成 ${summary?.sessionCount ?: 0} 次练习",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill(
                            text = "连续 ${summary?.streakDays ?: 0} 天",
                            color = palette.primary,
                            background = palette.primarySoft,
                        )
                    }
                }
            }
        }
    }

    if (showRestartConfirm) {
        LintiConfirmationSheet("重新开始一轮？", "将从第一题开始，本轮进度清零；历史作答记录不会删除。", "重新开始",
            onDismiss = { showRestartConfirm = false }, onConfirm = {
                showRestartConfirm = false
                val id = lastBank?.id
                if (id != null) scope.launch {
                    viewModel.restartSequenceRound(id)
                    val result = viewModel.startSequenceQuiz(id)
                    if (result.started) onQuiz() else viewModel.showMessage(result.message ?: "无法开始练习")
                }
            })
    }

    if (showExamPicker && banks.isNotEmpty()) {
        LintiChoiceSheet(
            title = "模拟考试",
            values = banks,
            selected = lastBank ?: banks.first(),
            label = { it.name },
            onSelect = {
                showExamPicker = false
                onExamSetup(it.id)
            },
            onDismiss = { showExamPicker = false },
        )
    }
}

@Composable
private fun SummaryNumber(
    value: String,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surfaceContainer)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
            color = color,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

