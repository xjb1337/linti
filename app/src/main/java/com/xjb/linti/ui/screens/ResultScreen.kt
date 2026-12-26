package com.xjb.linti.ui.screens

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

@Composable
fun ResultScreen(
    viewModel: LintiViewModel,
    onClose: () -> Unit,
    onOpenBank: (Long) -> Unit,
    onReviewPaper: (sessionId: Long, wrongOnly: Boolean) -> Unit = { _, _ -> },
    onReviewUnanswered: (sessionId: Long) -> Unit = {},
    onRetryExam: (Long) -> Unit,
) {
    val result by viewModel.lastResult.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val data = result

    if (data == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(modifier = Modifier.padding(horizontal = 16.dp), title = "成绩报告", onBack = onClose)
            EmptyState(
                title = "没有可显示的成绩",
                modifier = Modifier.padding(20.dp),
                action = {
                    OutlinedActionButton(text = "返回", onClick = onClose)
                },
            )
        }
        return
    }
    val availableBankId = data.bankId?.takeIf { id -> banks.any { it.id == id } }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("成绩报告", pageListState, onBack = onClose) {
        LazyColumn(
        state = pageListState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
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
                item {
                    WarningNote(message = "已到时自动交卷")
                }
            }
            item {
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
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = palette.heroContainer,
                    shapeRadius = 24.dp,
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
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${data.bankName} · ${data.mode.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.heroSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = formatScore(animatedScore.toDouble()),
                                        style = MaterialTheme.typography.displaySmall.copy(
                                            fontSize = scoreFontSize,
                                            lineHeight = scoreLineHeight,
                                        ),
                                        fontWeight = FontWeight.Bold,
                                        color = passTint,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    Text(
                                        text = " / ${formatScore(data.grading.maxScore)} 分",
                                        style = MaterialTheme.typography.titleMedium,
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
                            verticalArrangement = Arrangement.spacedBy(14.dp),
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
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    scoreSummary(Modifier.weight(1f))
                                    accuracyRing()
                                }
                            }
                            Text(
                                text = "用时 ${formatDuration(data.durationSeconds)} · 共 ${data.questions.size} 题 · 限时 ${data.config.durationMinutes} 分钟",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.heroSecondary,
                            )
                        }
                    }
                }
            }
            item {
                val wrong = data.grading.wrongCount
                val unanswered = data.grading.unansweredCount
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (wrong > 0 || unanswered > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (wrong > 0) {
                                OutlinedActionButton(
                                    text = "错 $wrong 道",
                                    onClick = { onReviewPaper(data.sessionId, true) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (unanswered > 0) {
                                OutlinedActionButton(
                                    text = "漏答 $unanswered 道",
                                    onClick = { onReviewUnanswered(data.sessionId) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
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
                }
            }
            item {
                MetricStrip(
                    items = listOf(
                        MetricItem("${data.grading.correctCount}", "正确", LocalLintiPalette.current.success),
                        MetricItem("${data.grading.wrongCount}", "错误", LocalLintiPalette.current.error),
                        MetricItem("${data.grading.unansweredCount}", "未做", LocalLintiPalette.current.textSecondary),
                        MetricItem(formatPercent(data.grading.accuracy), "正确率", LocalLintiPalette.current.primary),
                    ),
                )
            }
            item {
                SectionHeader(title = "分题型统计", trailing = "完全答对 / 题数")
            }
            item {
                LintiCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        data.grading.typeStats.filter { it.total > 0 }.forEach { stats ->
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
            item {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (availableBankId != null) {
                        OutlinedActionButton(
                            text = "再考一次",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onRetryExam(availableBankId) },
                        )
                    }
                    // 模考走本场原卷回看，不再跳题库错题本：
                    // 全部试题恒可看，零错题也有入口；有错题才加「本场错题」
                    OutlinedActionButton(
                        text = "全部试题",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onReviewPaper(data.sessionId, false) },
                    )
                    if (data.grading.wrongCount > 0) {
                        OutlinedActionButton(
                            text = "本场错题",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onReviewPaper(data.sessionId, true) },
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
                style = MaterialTheme.typography.labelMedium,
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
            style = MaterialTheme.typography.labelSmall,
            color = LocalLintiPalette.current.textSecondary,
        )
    }
}
