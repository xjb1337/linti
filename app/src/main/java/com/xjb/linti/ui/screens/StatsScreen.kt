package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.StudyStatsSnapshot
import com.xjb.linti.ui.components.AccuracyDistributionRow
import com.xjb.linti.ui.components.DailyTrendBarChart
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.MetricItem
import com.xjb.linti.ui.components.MetricStrip
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StudyHeatmapChart
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.launch

@Composable
fun StatsScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onQuiz: () -> Unit = {},
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val wrongQuestions by viewModel.wrongQuestions.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedBankId by rememberSaveable { mutableStateOf<Long?>(null) }
    var trendDays by rememberSaveable { mutableIntStateOf(14) }
    val activeBankId = selectedBankId?.takeIf { id -> banks.any { it.id == id } }
    var snapshot by remember { mutableStateOf<StudyStatsSnapshot?>(null) }

    LaunchedEffect(
        activeBankId,
        banks.size,
        banks.sumOf { it.sequenceAnsweredCount },
        attemptCount,
        wrongQuestions.size,
    ) {
        snapshot = viewModel.studyStatsSnapshot(activeBankId)
    }

    val summary = snapshot?.summary
    val eligibleWeakChapters = remember(snapshot?.weakChapters) {
        snapshot?.weakChapters.orEmpty().filter { it.answered >= 1 && it.attemptCount > 0 }
    }
    val visibleBanks = remember(banks, activeBankId) {
        activeBankId?.let { id -> banks.filter { it.id == id } } ?: banks
    }
    val palette = LocalLintiPalette.current
    val pageListState = rememberLazyListState()
    LintiCollapsingPage("学习统计", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("stats-list"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = LocalEdgeToEdgeTopPadding.current, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "学习统计", onBack = onBack)
            }
            if (banks.isNotEmpty()) {
                item(key = "stats-bank-filter") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 4.dp),
                    ) {
                        item(key = "bank-all", contentType = "bank_chip") {
                            LintiFilterChip(
                                selected = activeBankId == null,
                                onClick = { selectedBankId = null },
                                label = "全部题库",
                                modifier = Modifier.testTag("stats-bank-all"),
                            )
                        }
                        items(banks, key = { it.id }, contentType = { "bank_chip" }) { bank ->
                            LintiFilterChip(
                                selected = activeBankId == bank.id,
                                onClick = { selectedBankId = bank.id },
                                label = bank.name,
                                modifier = Modifier.testTag("stats-bank-${bank.id}"),
                            )
                        }
                    }
                }
            }
            item {
                MetricStrip(
                    items = listOf(
                        MetricItem("${summary?.totalAnswered ?: 0}", "累计答题"),
                        MetricItem(summary?.accuracy?.let(::formatPercent) ?: "0%", "练习正确率"),
                        MetricItem("${summary?.streakDays ?: 0}", "连续学习 / 天"),
                    ),
                )
            }
            item(key = "stats-trend-card") {
                LintiCard(
                    modifier = Modifier.testTag("stats-trend-card"),
                    shapeRadius = 20.dp,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "学习趋势",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            val isDark = palette.background.luminance() < 0.25f
                            val activeBg = if (isDark) palette.primary else palette.heroContainer
                            val activeFg = if (isDark) palette.onPrimary else palette.onHeroContainer
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.surfaceContainer)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                listOf(14 to "stats-range-14", 30 to "stats-range-30").forEach { (days, tag) ->
                                    val selected = trendDays == days
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) activeBg else Color.Transparent)
                                            .selectable(selected = selected, role = Role.Tab) { trendDays = days }
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                            .testTag(tag),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "$days 天",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) activeFg else palette.textSecondary,
                                        )
                                    }
                                }
                            }
                        }
                        val points = if (trendDays == 30) {
                            snapshot?.trend30Days.orEmpty()
                        } else {
                            snapshot?.trend14Days.orEmpty()
                        }
                        DailyTrendBarChart(points = points)
                    }
                }
            }
            item(key = "stats-type-card") {
                val typeStats = snapshot?.typeStats.orEmpty()
                LintiCard(
                    modifier = Modifier.fillMaxWidth().testTag("stats-type-card"),
                    shapeRadius = 20.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "题型掌握度",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        Text(
                            text = "按全部历史答题记录统计；仅对已作答项提供专项练习入口",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                        if (typeStats.isEmpty()) {
                            Text(
                                text = "暂无答题记录",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        } else {
                            typeStats.forEachIndexed { index, stat ->
                                if (index > 0) ThinDivider()
                                AccuracyDistributionRow(
                                    title = stat.type.label,
                                    detailText = "答 ${stat.answeredCount} 次",
                                    accuracy = stat.accuracy,
                                    modifier = Modifier.testTag("stats-type-row-${stat.type.name}"),
                                    onClick = if (stat.answeredCount >= 1) {
                                        {
                                            scope.launch {
                                                val result = viewModel.startWeakPointQuiz(
                                                    bankId = activeBankId,
                                                    type = stat.type,
                                                )
                                                if (result.started) onQuiz()
                                                else viewModel.showMessage(result.message ?: "无法发起专项练习")
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (activeBankId != null && eligibleWeakChapters.isNotEmpty()) {
                item(key = "stats-weak-chapters-card") {
                    LintiCard(
                        modifier = Modifier.fillMaxWidth().testTag("stats-weak-chapters-card"),
                        shapeRadius = 20.dp,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "薄弱章节",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                            )
                            eligibleWeakChapters.forEachIndexed { index, metric ->
                                if (index > 0) ThinDivider()
                                Row(
                                    modifier = Modifier.fillMaxWidth().testTag("stats-weak-chapter-${metric.chapterId}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = metric.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (metric.attemptCount == 0) {
                                                "尚未作答 · 已练 ${metric.answered}/${metric.total}"
                                            } else {
                                                "正确率 ${(metric.accuracy * 100).toInt()}% · 已练 ${metric.answered}/${metric.total}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.textSecondary,
                                        )
                                    }
                                    OutlinedActionButton(
                                        text = "突击 15 题",
                                        onClick = {
                                            viewModel.launchChapterDrill(
                                                bankId = activeBankId,
                                                chapterId = metric.chapterId,
                                                count = 15,
                                                onStarted = onQuiz,
                                            )
                                        },
                                        modifier = Modifier.testTag("stats-chapter-drill-${metric.chapterId}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item(key = "stats-weak-tags-card") {
                val weakTags = snapshot?.weakTags.orEmpty()
                LintiCard(
                    modifier = Modifier.fillMaxWidth().testTag("stats-weak-tags-card"),
                    shapeRadius = 20.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "薄弱知识点",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        if (weakTags.isEmpty()) {
                            Text(
                                text = if ((summary?.totalAnswered ?: 0) == 0) {
                                    "完成答题后自动统计薄弱知识点"
                                } else {
                                    "暂无明显薄弱知识点"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        } else {
                            weakTags.forEachIndexed { index, stat ->
                                if (index > 0) ThinDivider()
                                AccuracyDistributionRow(
                                    title = stat.tag,
                                    detailText = "错 ${stat.wrongCount} / 答 ${stat.answeredCount}",
                                    accuracy = stat.accuracy,
                                    modifier = Modifier.testTag("stats-weak-tag-${stat.tag}"),
                                    onClick = {
                                        scope.launch {
                                            val result = viewModel.startWeakPointQuiz(
                                                bankId = activeBankId,
                                                tag = stat.tag,
                                            )
                                            if (result.started) onQuiz()
                                            else viewModel.showMessage(result.message ?: "无法发起专项练习")
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            item(key = "stats-heatmap-card", contentType = "chart-card") {
                LintiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stats-heatmap-card"),
                    shapeRadius = 20.dp,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "近 12 周坚持热力图",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.textPrimary,
                        )
                        StudyHeatmapChart(points = snapshot?.heatmap84Days.orEmpty())
                    }
                }
            }
            item(contentType = "summary-card") {
                LintiCard(shapeRadius = 20.dp) {
                    Column {
                        StatsRow("今日答题", "${summary?.todayAnswered ?: 0} 次")
                        ThinDivider()
                        StatsRow("待复习错题", "${summary?.pendingWrong ?: 0} 题")
                        ThinDivider()
                        StatsRow("题库总题量", "${summary?.totalQuestions ?: 0} 题")
                        ThinDivider()
                        StatsRow("练习场次", "${summary?.sessionCount ?: 0} 场")
                    }
                }
            }
            item(contentType = "section-header") {
                SectionHeader(title = "题库顺序练习进度")
            }
            if (visibleBanks.isEmpty()) {
                item(contentType = "empty") {
                    LintiCard {
                        Text(
                            text = "还没有题库，导入后这里会显示各题库的练习进度。",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                        )
                    }
                }
            } else {
                items(visibleBanks, key = { it.id }, contentType = { "bank-progress" }) { bank ->
                    LintiCard {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = bank.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${bank.sequenceAnsweredCount}/${bank.questionCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.primary,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            SimpleProgressBar(
                                progress = if (bank.questionCount == 0) 0f else bank.sequenceAnsweredCount.toFloat() / bank.questionCount,
                                progressDescription = "${bank.name} 顺序练习进度 ${bank.sequenceAnsweredCount}/${bank.questionCount}",
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "待复习错题 ${bank.pendingWrongCount} · 收藏 ${bank.favoriteCount} · 笔记 ${bank.noteCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatsRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalLintiPalette.current.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = LocalLintiPalette.current.primary,
        )
    }
}
