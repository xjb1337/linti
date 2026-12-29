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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.BuildConfig
import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.ColorTheme
import com.xjb.linti.domain.ThemeColorSource
import com.xjb.linti.domain.ThemeSeedPresets
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.LanWebUiState
import com.xjb.linti.ui.StudySummary
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiMenuRow
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.nav.Routes
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalFloatingBottomBarPadding
import com.xjb.linti.ui.theme.isExpanded
import com.xjb.linti.ui.theme.rememberLintiWindowSize

@Composable
fun SettingsScreen(viewModel: LintiViewModel, onNavigate: (String) -> Unit = {}) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val appearanceMode by viewModel.appearanceMode.collectAsStateWithLifecycle()
    val colorTheme by viewModel.colorTheme.collectAsStateWithLifecycle()
    val appearanceConfig by viewModel.appearanceConfig.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val dailyStudyGoal by viewModel.dailyStudyGoal.collectAsStateWithLifecycle()
    val attemptCount by viewModel.attemptCount.collectAsStateWithLifecycle()
    val lanWebState by viewModel.lanWebState.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    val filledIcons = LocalLintiFilledIcons.current
    val windowSize = rememberLintiWindowSize()
    val colorSummary = appearanceColorSummary(appearanceConfig)
    var summary by remember { mutableStateOf<StudySummary?>(null) }

    LaunchedEffect(banks.size, banks.sumOf { it.sequenceAnsweredCount }, attemptCount) {
        summary = viewModel.studySummary()
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("我的", pageListState) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("settings-list"),
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg + LocalFloatingBottomBarPadding.current,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.md),
        ) {
            item {
                LintiPageHeader(title = "我的")
            }
            item {
                LintiCard(
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .testTag("settings-stats-card"),
                    containerColor = palette.heroContainer,
                    shapeRadius = LintiRadius.xl,
                    onClick = { onNavigate(Routes.SettingsStats) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (filledIcons) Icons.Filled.QueryStats else Icons.Outlined.QueryStats,
                                contentDescription = null,
                                tint = palette.heroAccent,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "学习数据看板",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onHeroContainer,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = palette.heroSecondary,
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
                                color = palette.onHeroContainer,
                                labelColor = palette.heroSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            StatVerticalDivider(color = palette.onHeroContainer.copy(alpha = 0.14f))
                            DashboardStatCell(
                                value = summary?.accuracy?.let(::formatPercent) ?: "0%",
                                label = "正确率",
                                color = palette.heroSuccess,
                                labelColor = palette.heroSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            StatVerticalDivider(color = palette.onHeroContainer.copy(alpha = 0.14f))
                            DashboardStatCell(
                                value = "${summary?.streakDays ?: 0} 天",
                                label = "连续天数",
                                color = palette.heroAccent,
                                labelColor = palette.heroSecondary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            if (windowSize.isExpanded) {
                item(key = "settings-expanded-groups") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.md),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.md),
                        ) {
                            SettingsLearningAndAiGroups(
                                appearanceLabel = "${appearanceMode.label} · $colorSummary · ${fontScale.label}",
                                dailyStudyGoal = dailyStudyGoal,
                                aiSubtitle = formatAiServiceSubtitle(settings),
                                filledIcons = filledIcons,
                                onNavigate = onNavigate,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LintiSpacing.md),
                        ) {
                            SettingsDataGroups(
                                lanWebState = lanWebState,
                                filledIcons = filledIcons,
                                onNavigate = onNavigate,
                            )
                        }
                    }
                }
            } else {
                item(key = "settings-learning-ai") {
                    SettingsLearningAndAiGroups(
                        appearanceLabel = "${appearanceMode.label} · $colorSummary · ${fontScale.label}",
                        dailyStudyGoal = dailyStudyGoal,
                        aiSubtitle = formatAiServiceSubtitle(settings),
                        filledIcons = filledIcons,
                        onNavigate = onNavigate,
                        modifier = Modifier.animateItem(),
                    )
                }
                item(key = "settings-data") {
                    SettingsDataGroups(
                        lanWebState = lanWebState,
                        filledIcons = filledIcons,
                        onNavigate = onNavigate,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsLearningAndAiGroups(
    appearanceLabel: String,
    dailyStudyGoal: Int?,
    aiSubtitle: String,
    filledIcons: Boolean,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader(title = "学习与外观")
        LintiCard(shapeRadius = LintiRadius.lg) {
            Column {
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.Palette else Icons.Outlined.Palette,
                    title = "外观",
                    subtitle = appearanceLabel,
                    onClick = { onNavigate(Routes.SettingsAppearance) },
                )
                ThinDivider()
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.TaskAlt else Icons.Outlined.TaskAlt,
                    title = "练习设置",
                    subtitle = dailyStudyGoal?.let { "每日新卡目标 $it 题" } ?: "每日新卡目标关闭",
                    onClick = { onNavigate(Routes.SettingsStudy) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        SectionHeader(title = "AI 与识题")
        LintiCard(shapeRadius = LintiRadius.lg) {
            Column {
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.AutoAwesome else Icons.Outlined.AutoAwesome,
                    title = "AI 服务",
                    subtitle = aiSubtitle,
                    onClick = { onNavigate(Routes.SettingsAi) },
                )
            }
        }
    }
}

@Composable
private fun SettingsDataGroups(
    lanWebState: LanWebUiState,
    filledIcons: Boolean,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader(title = "数据、连接与关于")
        LintiCard(shapeRadius = LintiRadius.lg) {
            Column {
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.Devices else Icons.Outlined.Devices,
                    title = "电脑 / 平板刷题",
                    subtitle = if (lanWebState.running) {
                        val endpoint = lanWebState.primaryAddress?.let { "${it.ip}:${lanWebState.port}" }
                            ?: "端口 ${lanWebState.port}"
                        "运行中 · $endpoint"
                    } else {
                        "未开启"
                    },
                    onClick = { onNavigate(Routes.SettingsLanWeb) },
                )
                ThinDivider()
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.Storage else Icons.Outlined.Storage,
                    title = "数据备份",
                    subtitle = "导出 · 恢复 · 示例题库",
                    onClick = { onNavigate(Routes.SettingsData) },
                )
                ThinDivider()
                LintiMenuRow(
                    icon = if (filledIcons) Icons.Filled.Info else Icons.Outlined.Info,
                    title = "关于与更新",
                    subtitle = "v${BuildConfig.VERSION_NAME}",
                    onClick = { onNavigate(Routes.SettingsAbout) },
                )
            }
        }
    }
}

internal fun appearanceColorSummary(config: AppearanceConfig): String = when (config.colorSource) {
    ThemeColorSource.DYNAMIC -> "动态取色"
    ThemeColorSource.CUSTOM -> "自定义"
    ThemeColorSource.PRESET -> {
        val preset = ThemeSeedPresets.all.firstOrNull { it.argb == config.customSeedArgb }
        when {
            preset == null -> config.colorTheme.label
            preset.legacyTheme == ColorTheme.DEFAULT -> "默认"
            else -> preset.label
        }
    }
}

@Composable
private fun StatVerticalDivider(color: Color) {
    Box(
        modifier = Modifier
            .width(LintiBorders.hairline)
            .height(30.dp)
            .background(color),
    )
}

@Composable
private fun DashboardStatCell(
    value: String,
    label: String,
    color: Color,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.heightIn(min = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = color,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
        )
    }
}

internal fun formatAiServiceSubtitle(settings: SettingsSnapshot): String {
    if (!settings.hasApiKey) return "未配置"
    val model = settings.model.trim()
    val isOfficialDeepSeek = settings.provider == AiProvider.DEEPSEEK &&
        AiEndpointValidator.isOfficialDeepSeekBaseUrl(settings.baseUrl)
    return if (isOfficialDeepSeek) {
        val activeModel = model.ifBlank { "deepseek-flash" }
        "DeepSeek · $activeModel"
    } else {
        val activeModel = model.ifBlank { "gpt-4o-mini" }
        "${settings.provider.label} · $activeModel"
    }
}
