package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.BuildConfig
import com.xjb.linti.data.ocr.OcrKeyResolver
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiMenuRow
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.nav.Routes
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
fun SettingsScreen(viewModel: LintiViewModel, onNavigate: (String) -> Unit = {}) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val appearanceMode by viewModel.appearanceMode.collectAsStateWithLifecycle()
    val colorTheme by viewModel.colorTheme.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    var summary by remember { mutableStateOf<StudySummary?>(null) }

    LaunchedEffect(banks.size, banks.sumOf { it.sequenceAnsweredCount }, attemptCount) {
        summary = viewModel.studySummary()
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("我的", pageListState) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("settings-list"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                LintiPageHeader(title = "我的")
            }
            item {
                LintiCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings-stats-card"),
                    containerColor = palette.surface,
                    borderColor = palette.line.copy(alpha = 0.75f),
                    shapeRadius = 20.dp,
                    onClick = { onNavigate(Routes.SettingsStats) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.QueryStats,
                                contentDescription = null,
                                tint = palette.primary,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "学习数据看板",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DashboardStatCell(
                                value = "${summary?.totalAnswered ?: 0}",
                                label = "累计答题",
                                color = palette.primary,
                                modifier = Modifier.weight(1f),
                            )
                            StatVerticalDivider()
                            DashboardStatCell(
                                value = summary?.accuracy?.let(::formatPercent) ?: "0%",
                                label = "正确率",
                                color = palette.success,
                                modifier = Modifier.weight(1f),
                            )
                            StatVerticalDivider()
                            DashboardStatCell(
                                value = "${summary?.streakDays ?: 0} 天",
                                label = "连续天数",
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(title = "偏好设置")
                    LintiCard(shapeRadius = 20.dp) {
                        Column {
                            LintiMenuRow(
                                icon = Icons.Outlined.Palette,
                                title = "外观",
                                subtitle = "${appearanceMode.label} · ${colorTheme.label} · ${fontScale.label}字号",
                                onClick = { onNavigate(Routes.SettingsAppearance) },
                            )
                            ThinDivider()
                            LintiMenuRow(
                                icon = Icons.Outlined.TaskAlt,
                                title = "练习设置",
                                subtitle = dailyStudyGoal?.let { "掌握判定 · 每日新卡 · 目标 ${it} 题" } ?: "掌握判定 · 每日新卡 · 目标关闭",
                                onClick = { onNavigate(Routes.SettingsStudy) },
                            )
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(title = "智能服务")
                    LintiCard(shapeRadius = 20.dp) {
                        Column {
                            LintiMenuRow(
                                icon = Icons.Outlined.AutoAwesome,
                                title = "AI 服务",
                                subtitle = formatAiServiceSubtitle(settings),
                                onClick = { onNavigate(Routes.SettingsAi) },
                            )
                            if (settings.hasOcrApiKey) {
                                ThinDivider()
                                LintiMenuRow(
                                    icon = Icons.Outlined.PhotoCamera,
                                    title = "OCR 独立密钥（旧版）",
                                    subtitle = settings.ocrApiKeyHint,
                                    onClick = { onNavigate(Routes.SettingsOcr) },
                                )
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(title = "数据与关于")
                    LintiCard(shapeRadius = 20.dp) {
                        Column {
                            LintiMenuRow(
                                icon = Icons.Outlined.Storage,
                                title = "数据备份",
                                subtitle = "导出 · 恢复 · 示例题库",
                                onClick = { onNavigate(Routes.SettingsData) },
                            )
                            ThinDivider()
                            LintiMenuRow(
                                icon = Icons.Outlined.Info,
                                title = "关于与更新",
                                subtitle = "v${BuildConfig.VERSION_NAME}",
                                onClick = { onNavigate(Routes.SettingsAbout) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatVerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(30.dp)
            .background(LocalLintiPalette.current.line.copy(alpha = 0.7f)),
    )
}

@Composable
private fun DashboardStatCell(
    value: String,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
        )
    }
}

internal fun formatAiServiceSubtitle(settings: SettingsSnapshot): String {
    if (!settings.hasApiKey) return "未配置"
    val model = settings.model.trim()
    val isOfficialDeepSeek = settings.provider == AiProvider.DEEPSEEK &&
        OcrKeyResolver.isOfficialDeepSeekBaseUrl(settings.baseUrl)
    return if (isOfficialDeepSeek) {
        val activeModel = model.ifBlank { "deepseek-flash" }
        "DeepSeek · $activeModel + OCR"
    } else {
        val activeModel = model.ifBlank { "gpt-4o-mini" }
        "${settings.provider.label} · $activeModel"
    }
}
