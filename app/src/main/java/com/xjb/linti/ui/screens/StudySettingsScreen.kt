package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
fun StudySettingsScreen(viewModel: LintiViewModel, onBack: () -> Unit) {
    val masteryThreshold by viewModel.masteryThreshold.collectAsStateWithLifecycle()
    val dailyNewCards by viewModel.dailyNewCards.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val skipMasteredInPractice by viewModel.skipMasteredInPractice.collectAsStateWithLifecycle()
    val volumeKeyNavigation by viewModel.volumeKeyNavigation.collectAsStateWithLifecycle()

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("练习设置", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = LocalEdgeToEdgeTopPadding.current, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "练习设置", onBack = onBack)
            }
            item {
                LintiCard(shapeRadius = 20.dp) { DailyGoalSettingsContent(dailyStudyGoal, viewModel::setDailyStudyGoal) }
            }
            item {
                LintiCard(shapeRadius = 20.dp) { MasterySettingsContent(masteryThreshold, viewModel::setMasteryThreshold) }
            }
            item {
                LintiCard(shapeRadius = 20.dp) { SkipMasteredSettingsContent(skipMasteredInPractice, viewModel::setSkipMasteredInPractice) }
            }
            item {
                LintiCard(shapeRadius = 20.dp) { VolumeKeySettingsContent(volumeKeyNavigation, viewModel::setVolumeKeyNavigation) }
            }
            item {
                LintiCard(shapeRadius = 20.dp) { DailyNewCardsSettingsContent(dailyNewCards, viewModel::setDailyNewCards) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyGoalSettingsContent(goal: Int?, onGoalChange: (Int?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("每日刷题目标", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            (listOf<Int?>(null) + QuizPreferences.DAILY_STUDY_GOAL_OPTIONS).forEach { value ->
                LintiFilterChip(
                    selected = goal == value,
                    onClick = { onGoalChange(value) },
                    label = value?.let { "${it} 题" } ?: "关闭",
                    modifier = Modifier.testTag("daily-goal-${value ?: 0}"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SkipMasteredSettingsContent(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("自动跳过已斩题", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            LintiFilterChip(
                selected = enabled,
                onClick = { onChange(true) },
                label = "开启",
                modifier = Modifier.testTag("skip-mastered-on"),
            )
            LintiFilterChip(
                selected = !enabled,
                onClick = { onChange(false) },
                label = "关闭",
                modifier = Modifier.testTag("skip-mastered-off"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VolumeKeySettingsContent(enabled: Boolean, onChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("音量键切题", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            LintiFilterChip(
                selected = enabled,
                onClick = { onChange(true) },
                label = "开启",
                modifier = Modifier.testTag("volume-key-nav-on"),
            )
            LintiFilterChip(
                selected = !enabled,
                onClick = { onChange(false) },
                label = "关闭",
                modifier = Modifier.testTag("volume-key-nav-off"),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MasterySettingsContent(threshold: Int?, onThresholdChange: (Int?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("掌握所需连对", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            (listOf<Int?>(null) + (1..5).toList()).forEach { value ->
                LintiFilterChip(
                    selected = threshold == value,
                    onClick = { onThresholdChange(value) },
                    label = value?.let { "${it} 次" } ?: "关闭",
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyNewCardsSettingsContent(limit: Int?, onLimitChange: (Int?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("每日新卡", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf<Int?>(10, 20, 50, null).forEach { value ->
                LintiFilterChip(selected = limit == value, onClick = { onLimitChange(value) }, label = value?.toString() ?: "不限")
            }
        }
    }
}
