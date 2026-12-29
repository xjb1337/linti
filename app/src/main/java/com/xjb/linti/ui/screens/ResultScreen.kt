package com.xjb.linti.ui.screens

import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.parseKnowledgeTags
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.TypeStats
import com.xjb.linti.ui.LintiViewModel
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.xjb.linti.ui.components.LintiProgressRing
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.MetricItem
import com.xjb.linti.ui.components.MetricStrip
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.formatDuration
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.formatScore
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing

@Composable
fun ResultScreen(
    viewModel: LintiViewModel,
    onClose: () -> Unit,
    onOpenBank: (Long) -> Unit,
    onReviewPaper: (sessionId: Long, wrongOnly: Boolean) -> Unit = { _, _ -> },
    onReviewUnanswered: (sessionId: Long) -> Unit = {},
    onRetryExam: (Long) -> Unit,
    onPractice: () -> Unit = {},
) {
    val result by viewModel.lastResult.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val data = result

    if (data == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(modifier = Modifier.padding(horizontal = LintiSpacing.md), title = "成绩报告", onBack = onClose)
            EmptyState(
                title = "没有可显示的成绩",
                modifier = Modifier.padding(LintiSpacing.md),
                action = {
                    OutlinedActionButton(text = "返回", onClick = onClose)
                },
            )
        }
        return
    }
    val availableBankId = data.bankId?.takeIf { id -> banks.any { it.id == id } }

    val focusTags = remember(data) {
        data.questions.filter { q -> data.grading.outcomes[q.questionId]?.let { it.score < it.maxScore } == true }
            .flatMap { parseKnowledgeTags(null, it.tags) }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4)
    }
    var replaying by remember(data.sessionId) { mutableStateOf(false) }
    val pageListState = rememberLazyListState()
    LintiCollapsingPage("成绩报告", pageListState, onBack = onClose) {
        LazyColumn(
        state = pageListState,
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item(key = "result-header") {
                LintiPageHeader(
                    title = "成绩报告",
                    subtitle = "${data.bankName} · ${data.mode.label}",
                    onBack = onClose,
                    actions = {
                        StatusPill("已完成", color = LocalLintiPalette.current.success, background = LocalLintiPalette.current.successSoft)
                    },
                )
            }
            if (data.autoSubmitted) {
                item(key = "result-auto-submitted") {
                    WarningNote(message = "已到时自动交卷", modifier = Modifier.animateItem())
                }
            }
            item(key = "result-hero") {
                val palette = LocalLintiPalette.current
                val passTint = if (data.grading.passed) palette.heroSuccess else palette.heroError
                var entered by remember(data.sessionId) { mutableStateOf(false) }
                LaunchedEffect(data.sessionId) { entered = true }
                val animatedScore by animateFloatAsState(
                    targetValue = if (entered) data.grading.totalScore.toFloat() else 0f,
                    animationSpec = tween(LintiMotion.ScoreRollMillis, easing = LintiMotion.EaseOut),
                    label = "result-score-roll",
                )
                val fontScale = LocalDensity.current.fontScale
                LintiCard(
                    modifier = Modifier.fillMaxWidth().animateItem(),
                    containerColor = palette.heroContainer,
                    shapeRadius = LintiRadius.xl,
                ) {
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val stackRing = maxWidth < 310.dp || fontScale >= 1.3f
                        val scoreFontSize = when {
                            maxWidth < 290.dp || fontScale >= 1.5f -> 38.sp
                            maxWidth < 330.dp || fontScale >= 1.3f -> 44.sp
                            else -> 54.sp
                        }
                        val scoreLineHeight = scoreFontSize * 1.05f
                        val scoreSummary: @Composable (Modifier) -> Unit = { summaryModifier ->
                            Column(
                                modifier = summaryModifier,
                                verticalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
                            ) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = formatScore(animatedScore.toDouble()),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontSize = scoreFontSize,
                                            lineHeight = scoreLineHeight,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = passTint,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = " / ${formatScore(data.grading.maxScore)} 分",
                                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                                        color = palette.heroSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                                StatusPill(
                                    text = if (data.grading.passed) {
                                        "及格 · 及格线 ${formatScore(data.config.passScore)} 分"
                                    } else {
                                        "未达及格线 ${formatScore(data.config.passScore)} 分"
                                    },
                                    color = passTint,
                                    background = passTint.copy(alpha = 0.16f),
                                )
                            }
                        }
                        val accuracyRing: @Composable () -> Unit = {
                            LintiProgressRing(
                                progress = data.grading.accuracy.toFloat(),
                                centerText = formatPercent(data.grading.accuracy),
                                centerSubtext = "正确率",
                                size = 84.dp,
                                strokeWidth = 7.dp,
                                trackColor = palette.onHeroContainer.copy(alpha = 0.14f),
                                progressColor = passTint,
                                centerTextColor = palette.onHeroContainer,
                                centerSubtextColor = palette.heroSecondary,
                                animateOnEnter = true,
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                        ) {
                            if (stackRing) {
                                scoreSummary(Modifier.fillMaxWidth())
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    accuracyRing()
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
                                ) {
                                    scoreSummary(Modifier.weight(1f))
                                    accuracyRing()
                                }
                            }
                            Text(
                                text = "用时 ${formatDuration(data.durationSeconds)} · 共 ${data.questions.size} 题 · 限时 ${data.config.durationMinutes} 分钟",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = palette.heroSecondary,
                            )
                        }
                    }
                }
            }
            item(key = "result-actions") {
                val wrong = data.grading.wrongCount
                val unanswered = data.grading.unansweredCount
                Column(
                    modifier = Modifier.animateItem(),
                    verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                ) {
                    PrimaryActionButton(
                        text = when {
                            wrong > 0 -> "回看错题 $wrong 道"
                            unanswered > 0 -> "回看漏答 $unanswered 道"
                            else -> "查看原卷"
                        },
                        onClick = {
                            when {
                                wrong > 0 -> onReviewPaper(data.sessionId, true)
                                unanswered > 0 -> onReviewUnanswered(data.sessionId)
                                else -> onReviewPaper(data.sessionId, false)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (wrong > 0 && availableBankId != null) {
                        OutlinedActionButton(
                            text = if (replaying) "正在准备…" else "用当前题库重练本场错题",
                            enabled = !replaying,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                replaying = true
                                viewModel.launchTask {
                                    try {
                                        val ids = data.questions.map { it.questionId }.filter {
                                            data.grading.outcomes[it]?.outcome == QuestionOutcome.WRONG
                                        }
                                        val result = viewModel.startWrongQuestionIdsQuiz(availableBankId, data.bankName, ids)
                                        result.message?.let(viewModel::showMessage)
                                        if (result.started) onPractice()
                                    } finally {
                                        replaying = false
                                    }
                                }
                            },
                        )
                    }
                    if (wrong > 0 && unanswered > 0) {
                        OutlinedActionButton(
                            text = "回看漏答 $unanswered 道",
                            onClick = { onReviewUnanswered(data.sessionId) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            item(key = "result-metrics") {
                MetricStrip(
                    modifier = Modifier.animateItem(),
                    items = listOf(
                        MetricItem("${data.grading.correctCount}", "正确", LocalLintiPalette.current.success),
                        MetricItem("${data.grading.wrongCount}", "错误", LocalLintiPalette.current.error),
                        MetricItem("${data.grading.unansweredCount}", "未做", LocalLintiPalette.current.textSecondary),
                        MetricItem(formatPercent(data.grading.accuracy), "正确率", LocalLintiPalette.current.primary),
                    ),
                )
            }
            if (focusTags.isNotEmpty()) {
                item(key = "review-tags", contentType = "review-tags") {
                    Column(modifier = Modifier.animateItem()) {
                        SectionHeader(title = "失分题目涉及的标签")
                        Text(
                            focusTags.joinToString("  ·  ") { it.key + " " + it.value + " 题" },
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            item(key = "result-type-stats-header") {
                SectionHeader(title = "分题型统计", trailing = "答对 / 总数")
            }
            item(key = "result-type-stats") {
                LintiCard(modifier = Modifier.animateItem()) {
                    Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
                        data.grading.typeStats.filter { it.total > 0 }.sortedByDescending { it.maxScore - it.score }.forEach { stats ->
                            TypeStatsRow(stats)
                        }
                        if (data.grading.typeStats.all { it.total == 0 }) {
                            Text(
                                text = "本次没有分题型数据。",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                        }
                    }
                }
            }
            item(key = "result-bottom-actions") {
                val hasSubFilter = data.grading.wrongCount > 0 || data.grading.unansweredCount > 0
                Column(
                    modifier = Modifier.animateItem(),
                    verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                ) {
                    if (availableBankId != null) {
                        OutlinedActionButton(
                            text = "再考一次",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onRetryExam(availableBankId) },
                        )
                    }
                    // 模考走本场原卷回看：有错题/漏答时保留「全部试题」次级入口；全对无漏答时主按钮已直达原卷
                    if (hasSubFilter) {
                        OutlinedActionButton(
                            text = "全部试题",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onReviewPaper(data.sessionId, false) },
                        )
                    }
                    if (availableBankId != null) {
                        OutlinedActionButton(
                            text = "返回题库",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenBank(availableBankId) },
                        )
                    } else {
                        OutlinedActionButton(
                            text = "返回首页",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onClose,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TypeStatsRow(stats: TypeStats) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stats.effectiveDisplayType.shortLabel,
                style = MaterialTheme.typography.titleMedium,
                color = LocalLintiPalette.current.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${stats.correct} / ${stats.total} · ${formatPercent(stats.accuracy)}",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (stats.accuracy >= 0.6) LocalLintiPalette.current.success else LocalLintiPalette.current.error,
            )
        }
        Spacer(Modifier.height(5.dp))
        SimpleProgressBar(
            progress = stats.accuracy.toFloat(),
            progressColor = if (stats.accuracy >= 0.6) LocalLintiPalette.current.success else LocalLintiPalette.current.error,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "得分 ${formatScore(stats.score)} / ${formatScore(stats.maxScore)} · " +
                "错误 ${stats.wrong} · 未做 ${stats.unanswered}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = LocalLintiPalette.current.textSecondary,
        )
    }
}
