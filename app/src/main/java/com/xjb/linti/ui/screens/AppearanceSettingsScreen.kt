package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.LintiSegmentPair
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.AppFontFamily
import com.xjb.linti.domain.AppearanceConfig
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.domain.PaletteStyle
import com.xjb.linti.domain.TabTransitionStyle
import com.xjb.linti.domain.TextScaleMode
import com.xjb.linti.domain.ThemeColorSource
import com.xjb.linti.domain.ThemeSeedPreset
import com.xjb.linti.domain.ThemeSeedPresets
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.DangerActionButton
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiChoiceSheet
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiGroupRow
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SettingSwitchRow
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiCorners
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.bestOnColor
import com.xjb.linti.ui.theme.derivePaletteFromSeed
import com.xjb.linti.ui.theme.rememberAppearancePalette
import com.xjb.linti.ui.theme.rememberAppearanceSeedColor
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
) {
    val appearanceConfig by viewModel.appearanceConfig.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (appearanceConfig.appearanceMode) {
        AppearanceMode.SYSTEM -> systemDark
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }
    val previewPalette = rememberAppearancePalette(appearanceConfig)
    val currentSeedColor = rememberAppearanceSeedColor(appearanceConfig)
    val context = LocalContext.current
    val fontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCustomFont(uri)
    }
    var showAppearance by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showCustomColor by remember { mutableStateOf(false) }
    var showFontSheet by remember { mutableStateOf(false) }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage(
        "外观",
        pageListState,
        onBack = onBack,
        actions = { ResetAppearanceButton(onClick = { showResetConfirm = true }) },
    ) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("appearance-list"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = LocalEdgeToEdgeTopPadding.current, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "appearance-header") {
                LintiPageHeader(
                    title = "外观",
                    onBack = onBack,
                    actions = { ResetAppearanceButton(onClick = { showResetConfirm = true }) },
                )
            }
            item(key = "appearance-preview") {
                CompositionLocalProvider(LocalLintiPalette provides previewPalette) {
                    AppearancePreviewCard(
                        appearanceConfig = appearanceConfig,
                        fontScale = fontScale,
                        paperActive = !isDark && appearanceConfig.eyeCarePaper,
                    )
                }
            }
            item(key = "appearance-display") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Tune, "显示")
                    LintiCard(shapeRadius = LintiCorners.group) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            LintiGroupRow(
                                title = "显示模式",
                                icon = Icons.Outlined.Palette,
                                onClick = { showAppearance = true },
                                trailing = {
                                    Text(
                                        appearanceConfig.appearanceMode.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalLintiPalette.current.textSecondary,
                                    )
                                    Icon(
                                        Icons.Outlined.ChevronRight,
                                        contentDescription = null,
                                        tint = LocalLintiPalette.current.textSecondary,
                                    )
                                },
                            )
                            ThinDivider()
                            SettingSwitchRow(
                                title = "护眼纸张模式",
                                subtitle = if (isDark) "深色模式下暂不生效" else "暖调纸感",
                                checked = appearanceConfig.eyeCarePaper,
                                onCheckedChange = viewModel::setEyeCarePaperMode,
                                modifier = Modifier.testTag("appearance-eye-care-switch"),
                            )
                            ThinDivider()
                            Text(
                                text = "答题字号",
                                style = MaterialTheme.typography.labelMedium,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                FontScale.entries.forEach { value ->
                                    LintiFilterChip(
                                        modifier = Modifier.testTag("appearance-font-${value.name.lowercase()}"),
                                        selected = fontScale == value,
                                        onClick = { viewModel.setFontScale(value) },
                                        label = value.label,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item(key = "appearance-font") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Palette, "字体")
                    LintiCard(
                        modifier = Modifier.fillMaxWidth().testTag("appearance-font-family"),
                        shapeRadius = LintiCorners.group,
                        onClick = { showFontSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Aa",
                                style = MaterialTheme.typography.headlineSmall,
                                color = LocalLintiPalette.current.primary,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "字体",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalLintiPalette.current.textSecondary,
                                )
                                Text(
                                    appearanceFontLabel(appearanceConfig),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LocalLintiPalette.current.textPrimary,
                                )
                            }
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = LocalLintiPalette.current.textSecondary,
                            )
                        }
                    }
                }
            }
            item(key = "appearance-text-scale") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Tune, "文本缩放")
                    TextScaleSection(
                        config = appearanceConfig,
                        onSelectMode = viewModel::setTextScaleMode,
                        onScaleChange = viewModel::setCustomTextScale,
                    )
                }
            }
            item(key = "appearance-theme-color") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Palette, "主题色彩")
                    LintiCard(shapeRadius = LintiCorners.group) {
                        ThemeColorSection(
                            config = appearanceConfig,
                            isDark = isDark,
                            seedColor = currentSeedColor,
                            onDynamic = { viewModel.setThemeColorSource(ThemeColorSource.DYNAMIC) },
                            onPreset = viewModel::selectThemePreset,
                            onCustom = { showCustomColor = true },
                            onPaletteStyle = viewModel::setPaletteStyle,
                        )
                    }
                }
            }
            item(key = "appearance-bottom-bar") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Tune, "底栏")
                    BottomBarStyleSection(
                        selected = appearanceConfig.bottomBarStyle,
                        onSelect = viewModel::setBottomBarStyle,
                    )
                }
            }
            item(key = "appearance-tab-transition") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Tune, "选项卡动画")
                    TabTransitionSection(
                        selected = appearanceConfig.tabTransitionStyle,
                        onSelect = viewModel::setTabTransitionStyle,
                    )
                }
            }
            item(key = "appearance-liquid-glass") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Palette, "液态玻璃")
                    LiquidGlassSection(
                        selected = appearanceConfig.liquidGlassLevel,
                        onSelect = viewModel::setLiquidGlassLevel,
                    )
                }
            }
            item(key = "appearance-sheet-blur") {
                LintiCard(shapeRadius = LintiCorners.group) {
                    val blurSupported = isSheetBackdropBlurSupported()
                    SettingSwitchRow(
                        title = "抽屉背景模糊",
                        subtitle = if (blurSupported) "抽屉与弹窗弹出时虚化背后页面" else "需 Android 12+",
                        checked = appearanceConfig.sheetBackdropBlur,
                        onCheckedChange = viewModel::setSheetBackdropBlur,
                        modifier = Modifier.testTag("appearance-sheet-blur-switch"),
                        enabled = blurSupported,
                    )
                }
            }
            item(key = "appearance-filled-icons") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(Icons.Outlined.Palette, "列表图标")
                    LintiCard(shapeRadius = LintiCorners.group) {
                        SettingSwitchRow(
                            title = "填充图标",
                            subtitle = "使用实心图标显示列表与导航",
                            checked = appearanceConfig.filledIcons,
                            onCheckedChange = viewModel::setFilledIcons,
                            modifier = Modifier.testTag("appearance-filled-icons-switch"),
                        )
                    }
                }
            }
        }
    }

    if (showAppearance) {
        LintiChoiceSheet(
            "外观",
            AppearanceMode.entries,
            appearanceConfig.appearanceMode,
            { it.label },
            onSelect = viewModel::setAppearanceMode,
            onDismiss = { showAppearance = false },
        )
    }

    if (showResetConfirm) {
        LintiConfirmationSheet(
            title = "恢复默认外观？",
            message = "将恢复默认的显示模式、主题色彩、底栏与图标设置。",
            confirmLabel = "恢复默认",
            onConfirm = {
                viewModel.resetAppearanceDefaults()
                showResetConfirm = false
            },
            onDismiss = { showResetConfirm = false },
        )
    }

    if (showCustomColor) {
        CustomColorSheet(
            initialArgb = appearanceConfig.customSeedArgb,
            onDismiss = { showCustomColor = false },
            onColorChange = viewModel::setCustomSeedArgb,
        )
    }

    if (showFontSheet) {
        FontFamilySheet(
            config = appearanceConfig,
            onSelect = {
                viewModel.setAppFontFamily(it)
                showFontSheet = false
            },
            onDeleteCustom = viewModel::removeCustomFont,
            onImport = {
                fontLauncher.launch(
                    arrayOf(
                        "font/ttf",
                        "font/otf",
                        "application/x-font-ttf",
                        "application/octet-stream",
                    ),
                )
            },
            onDismiss = { showFontSheet = false },
        )
    }
}

@Composable
private fun ResetAppearanceButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag("appearance-reset-button"),
    ) {
        Icon(
            Icons.Outlined.RestartAlt,
            contentDescription = "恢复默认外观",
            tint = LocalLintiPalette.current.textSecondary,
        )
    }
}

@Composable
private fun SectionLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = palette.textSecondary)
    }
}

@Composable
private fun AppearancePreviewCard(
    appearanceConfig: AppearanceConfig,
    fontScale: FontScale,
    paperActive: Boolean,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = Modifier.fillMaxWidth().testTag("appearance-preview-card"),
        containerColor = palette.surface,
        borderColor = palette.line.copy(alpha = 0.85f),
        shapeRadius = LintiCorners.card,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = if (paperActive) "护眼纸张" else "实时预览",
                    color = palette.primary,
                    background = palette.primaryPale,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "单选题",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            Text(
                text = "以下哪项最适合作为临题的日常刷题体验？",
                style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            PreviewOptionRow(
                badge = "A",
                text = "温润纸感护眼，排版清晰",
                selected = true,
                fontScale = fontScale.factor,
            )
            PreviewOptionRow(
                badge = "B",
                text = "深石墨低眩光，夜间舒适",
                selected = false,
                fontScale = fontScale.factor,
            )
            MiniBottomBarPreview(style = appearanceConfig.bottomBarStyle)
        }
    }
}

@Composable
private fun PreviewOptionRow(
    badge: String,
    text: String,
    selected: Boolean,
    fontScale: Float,
) {
    val palette = LocalLintiPalette.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) palette.successSoft else palette.surfaceContainer)
            .border(
                width = LintiBorders.hairline,
                color = if (selected) palette.success.copy(alpha = 0.7f) else palette.line.copy(alpha = 0.8f),
                shape = shape,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (selected) palette.success else palette.surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) palette.surfaceLowest else palette.textSecondary,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = palette.success,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun MiniBottomBarPreview(style: BottomBarStyle) {
    val palette = LocalLintiPalette.current
    if (style == BottomBarStyle.FLOATING) {
        Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .width(190.dp)
                    .height(22.dp)
                    .clip(CircleShape)
                    .background(palette.surfaceContainer)
                    .border(LintiBorders.hairline, palette.line, CircleShape)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { index ->
                    Box(
                        Modifier
                            .width(if (index == 1) 28.dp else 22.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(if (index == 1) palette.primary else palette.textTertiary.copy(alpha = 0.45f)),
                    )
                }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth().height(24.dp), verticalArrangement = Arrangement.Bottom) {
            Box(Modifier.fillMaxWidth().height(LintiBorders.hairline).background(palette.line))
            Row(
                modifier = Modifier.fillMaxWidth().height(20.dp).background(palette.surfaceContainer),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(3) { index ->
                    Box(
                        Modifier
                            .width(20.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (index == 1) palette.primary else palette.textTertiary.copy(alpha = 0.45f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeColorSection(
    config: AppearanceConfig,
    isDark: Boolean,
    seedColor: Color,
    onDynamic: () -> Unit,
    onPreset: (String) -> Unit,
    onCustom: () -> Unit,
    onPaletteStyle: (PaletteStyle) -> Unit,
) {
    val palette = LocalLintiPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("appearance-color-palette"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DynamicColorSwatch(selected = config.colorSource == ThemeColorSource.DYNAMIC, onClick = onDynamic)
            ThemeSeedPresets.all.forEach { preset ->
                PresetColorSwatch(
                    preset = preset,
                    selected = config.colorSource == ThemeColorSource.PRESET && config.customSeedArgb == preset.argb,
                    onClick = { onPreset(preset.id) },
                )
            }
            CustomColorSwatch(
                selected = config.colorSource == ThemeColorSource.CUSTOM,
                colorArgb = config.customSeedArgb,
                onClick = onCustom,
            )
        }
        Text(
            text = "配色风格",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
        )
        PaletteStyleChooser(
            selected = config.paletteStyle,
            isDark = isDark,
            eyeCarePaper = config.eyeCarePaper,
            seedColor = seedColor,
            onSelect = onPaletteStyle,
        )
    }
}

@Composable
private fun DynamicColorSwatch(selected: Boolean, onClick: () -> Unit) {
    val palette = LocalLintiPalette.current
    val ring = if (selected) palette.primary else palette.line
    Column(
        modifier = Modifier
            .width(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("appearance-color-dynamic")
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFF3B82F6), Color(0xFF8B5CF6), Color(0xFFEC4899),
                            Color(0xFFF59E0B), Color(0xFF10B981), Color(0xFF3B82F6),
                        ),
                    ),
                )
                .border(if (selected) 2.dp else LintiBorders.hairline, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.size(20.dp).clip(CircleShape).background(palette.surface.copy(alpha = 0.9f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Colorize, contentDescription = null, tint = palette.primary, modifier = Modifier.size(14.dp))
            }
            if (selected) {
                Box(Modifier.size(44.dp).border(2.dp, palette.primary, CircleShape))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("动态", style = MaterialTheme.typography.labelSmall, color = if (selected) palette.primary else palette.textSecondary)
    }
}

@Composable
private fun PresetColorSwatch(preset: ThemeSeedPreset, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = Modifier
            .width(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("appearance-color-${preset.id}")
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color(preset.argb))
                .border(if (selected) 2.dp else LintiBorders.hairline, if (selected) palette.primary else palette.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = bestOnColor(Color(preset.argb)),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(preset.label, style = MaterialTheme.typography.labelSmall, color = if (selected) palette.primary else palette.textSecondary)
    }
}

@Composable
private fun CustomColorSwatch(selected: Boolean, colorArgb: Int, onClick: () -> Unit) {
    val palette = LocalLintiPalette.current
    val selectedColor = Color(colorArgb)
    Column(
        modifier = Modifier
            .width(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("appearance-color-custom")
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (selected) selectedColor else Color.Transparent)
                .border(
                    if (selected) 2.dp else LintiBorders.hairline,
                    if (selected) palette.primary else palette.line,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = bestOnColor(selectedColor),
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text("+", style = MaterialTheme.typography.headlineSmall, color = palette.textSecondary)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("自定义", style = MaterialTheme.typography.labelSmall, color = if (selected) palette.primary else palette.textSecondary)
    }
}

@Composable
private fun PaletteStyleChooser(
    selected: PaletteStyle,
    isDark: Boolean,
    eyeCarePaper: Boolean,
    seedColor: Color,
    onSelect: (PaletteStyle) -> Unit,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().testTag("appearance-palette-style"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PaletteStyle.entries.forEach { style ->
            val sample = derivePaletteFromSeed(seedColor, isDark, eyeCarePaper, style)
            val active = style == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (active) palette.primaryPale else palette.surfaceContainer)
                    .border(if (active) 1.5.dp else LintiBorders.hairline, if (active) palette.primary else palette.line, RoundedCornerShape(14.dp))
                    .selectable(selected = active, role = Role.RadioButton) { onSelect(style) }
                    .testTag("appearance-palette-style-${style.name.lowercase()}")
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(sample.primary))
                    Box(Modifier.size(10.dp).clip(CircleShape).background(sample.primarySoft))
                    Box(Modifier.size(10.dp).clip(CircleShape).background(sample.background))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    style.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (active) palette.primary else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun BottomBarStyleSection(selected: BottomBarStyle, onSelect: (BottomBarStyle) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BottomBarStyle.entries.forEach { style ->
            val tag = when (style) {
                BottomBarStyle.FLOATING -> "appearance-bottom-bar-floating"
                BottomBarStyle.FIXED -> "appearance-bottom-bar-fixed"
            }
            val active = style == selected
            LintiCard(
                modifier = Modifier.weight(1f).testTag(tag),
                containerColor = if (active) LocalLintiPalette.current.primaryPale else LocalLintiPalette.current.surface,
                borderColor = if (active) LocalLintiPalette.current.primary else Color.Unspecified,
                shapeRadius = LintiCorners.card,
                onClick = { onSelect(style) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BottomBarStyleGlyph(style)
                    Column(Modifier.weight(1f)) {
                        Text(style.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = LocalLintiPalette.current.textPrimary)
                        Text(
                            if (style == BottomBarStyle.FLOATING) "悬浮胶囊" else "贴底通栏",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalLintiPalette.current.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomBarStyleGlyph(style: BottomBarStyle) {
    val palette = LocalLintiPalette.current
    Canvas(modifier = Modifier.size(46.dp, 32.dp)) {
        val w = size.width
        val h = size.height
        val corner = CornerRadius(5.dp.toPx())
        drawRoundRect(
            color = palette.textTertiary,
            topLeft = Offset(0f, 0f),
            size = Size(w, h),
            cornerRadius = corner,
            style = Stroke(width = 1.5.dp.toPx()),
        )
        if (style == BottomBarStyle.FLOATING) {
            drawRoundRect(
                color = palette.primary,
                topLeft = Offset(w * 0.18f, h * 0.68f),
                size = Size(w * 0.64f, h * 0.18f),
                cornerRadius = CornerRadius(h * 0.09f),
            )
        } else {
            drawRect(
                color = palette.primary,
                topLeft = Offset(w * 0.04f, h * 0.76f),
                size = Size(w * 0.92f, h * 0.20f),
            )
        }
        listOf(0.30f, 0.50f, 0.70f).forEach { frac ->
            drawCircle(color = palette.textSecondary.copy(alpha = 0.45f), radius = 1.2.dp.toPx(), center = Offset(w * frac, h * 0.34f))
        }
    }
}

@Composable
private fun TabTransitionSection(selected: TabTransitionStyle, onSelect: (TabTransitionStyle) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TabTransitionStyle.entries.forEach { style ->
            val tag = when (style) {
                TabTransitionStyle.SLIDE -> "appearance-tab-anim-slide"
                TabTransitionStyle.FADE -> "appearance-tab-anim-fade"
                TabTransitionStyle.NONE -> "appearance-tab-anim-none"
            }
            val active = style == selected
            LintiCard(
                modifier = Modifier.weight(1f).testTag(tag),
                containerColor = if (active) LocalLintiPalette.current.primaryPale else LocalLintiPalette.current.surface,
                borderColor = if (active) LocalLintiPalette.current.primary else Color.Unspecified,
                shapeRadius = LintiCorners.card,
                onClick = { onSelect(style) },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TabTransitionGlyph(style)
                    Spacer(Modifier.height(5.dp))
                    Text(style.label, style = MaterialTheme.typography.labelSmall, color = if (active) LocalLintiPalette.current.primary else LocalLintiPalette.current.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun TabTransitionGlyph(style: TabTransitionStyle) {
    val palette = LocalLintiPalette.current
    Canvas(modifier = Modifier.size(36.dp, 22.dp)) {
        val w = size.width
        val h = size.height
        when (style) {
            TabTransitionStyle.SLIDE -> {
                drawRoundRect(palette.textTertiary.copy(alpha = 0.35f), Offset(0f, h * 0.1f), Size(w * 0.42f, h * 0.8f), CornerRadius(3.dp.toPx()))
                drawRoundRect(palette.primary, Offset(w * 0.55f, h * 0.1f), Size(w * 0.42f, h * 0.8f), CornerRadius(3.dp.toPx()))
                drawLine(palette.primary, Offset(w * 0.30f, h * 0.5f), Offset(w * 0.56f, h * 0.5f), strokeWidth = 1.5.dp.toPx())
                drawCircle(palette.primary, 1.5.dp.toPx(), Offset(w * 0.56f, h * 0.5f))
            }
            TabTransitionStyle.FADE -> {
                drawRoundRect(palette.primary.copy(alpha = 0.20f), Offset(w * 0.05f, h * 0.1f), Size(w * 0.42f, h * 0.8f), CornerRadius(3.dp.toPx()))
                drawRoundRect(palette.primary.copy(alpha = 0.45f), Offset(w * 0.28f, h * 0.1f), Size(w * 0.42f, h * 0.8f), CornerRadius(3.dp.toPx()))
                drawRoundRect(palette.primary.copy(alpha = 0.90f), Offset(w * 0.52f, h * 0.1f), Size(w * 0.42f, h * 0.8f), CornerRadius(3.dp.toPx()))
            }
            TabTransitionStyle.NONE -> {
                drawRoundRect(palette.primary, Offset(w * 0.05f, h * 0.1f), Size(w * 0.9f, h * 0.8f), CornerRadius(3.dp.toPx()))
            }
        }
    }
}

@Composable
private fun LiquidGlassSection(selected: LiquidGlassLevel, onSelect: (LiquidGlassLevel) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LiquidGlassLevel.entries.forEach { level ->
            val tag = when (level) {
                LiquidGlassLevel.NONE -> "appearance-glass-none"
                LiquidGlassLevel.STANDARD -> "appearance-glass-standard"
                LiquidGlassLevel.EXTREME -> "appearance-glass-extreme"
            }
            val active = level == selected
            LintiCard(
                modifier = Modifier.weight(1f).testTag(tag),
                containerColor = if (active) LocalLintiPalette.current.primaryPale else LocalLintiPalette.current.surface,
                borderColor = if (active) LocalLintiPalette.current.primary else Color.Unspecified,
                shapeRadius = LintiCorners.card,
                onClick = { onSelect(level) },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LiquidGlassGlyph(level)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        level.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (active) LocalLintiPalette.current.primary else LocalLintiPalette.current.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassGlyph(level: LiquidGlassLevel) {
    val palette = LocalLintiPalette.current
    Canvas(modifier = Modifier.size(46.dp, 32.dp)) {
        val w = size.width
        val h = size.height
        val corner = CornerRadius(8.dp.toPx())
        when (level) {
            LiquidGlassLevel.NONE -> {
                drawRoundRect(palette.surface, Offset(0f, 0f), Size(w, h), corner)
                drawRoundRect(palette.line, Offset(0f, 0f), Size(w, h), corner, style = Stroke(width = 1.dp.toPx()))
            }
            LiquidGlassLevel.STANDARD -> {
                drawRoundRect(
                    brush = Brush.linearGradient(listOf(palette.surface.copy(alpha = 0.92f), palette.primary.copy(alpha = 0.16f))),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = palette.surface,
                    topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
                    size = Size(w - 4.dp.toPx(), h - 4.dp.toPx()),
                    cornerRadius = corner,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            LiquidGlassLevel.EXTREME -> {
                drawRoundRect(
                    brush = Brush.linearGradient(listOf(palette.primary.copy(alpha = 0.26f), palette.surface.copy(alpha = 0.72f), palette.primary.copy(alpha = 0.22f))),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, h),
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                    size = Size(w - 2.dp.toPx(), h - 2.dp.toPx()),
                    cornerRadius = corner,
                    style = Stroke(width = 1.25.dp.toPx()),
                )
                drawRoundRect(
                    color = palette.primary.copy(alpha = 0.45f),
                    topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                    size = Size(w - 6.dp.toPx(), h - 6.dp.toPx()),
                    cornerRadius = corner,
                    style = Stroke(width = 0.75.dp.toPx()),
                )
            }
        }
    }
}

internal fun appearanceFontLabel(config: AppearanceConfig): String = when (config.fontFamily) {
    AppFontFamily.SYSTEM -> "默认"
    AppFontFamily.SERIF -> "书卷衬线"
    AppFontFamily.MONOSPACE -> "清晰等宽"
    AppFontFamily.CUSTOM -> config.customFontName?.takeIf { it.isNotBlank() } ?: "自定义字体"
}

@Composable
private fun FontFamilySheet(
    config: AppearanceConfig,
    onSelect: (AppFontFamily) -> Unit,
    onDeleteCustom: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    LintiSheet(title = "字体", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppFontFamily.entries.filter { it != AppFontFamily.CUSTOM }.forEach { family ->
                FontFamilyOptionRow(
                    label = family.label,
                    selected = config.fontFamily == family,
                    onClick = { onSelect(family) },
                    modifier = Modifier.testTag("appearance-font-option-${family.name.lowercase()}"),
                )
            }
            if (!config.customFontFileName.isNullOrBlank()) {
                val customSelected = config.fontFamily == AppFontFamily.CUSTOM
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(LintiRadius.lg))
                        .selectable(selected = customSelected, role = Role.RadioButton) {
                            onSelect(AppFontFamily.CUSTOM)
                        }
                        .testTag("appearance-font-option-custom")
                        .padding(start = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        config.customFontName?.takeIf { it.isNotBlank() } ?: "自定义字体",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (customSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (customSelected) palette.primary else palette.textPrimary,
                    )
                    if (customSelected) {
                        Icon(Icons.Outlined.Check, contentDescription = "已选择", tint = palette.primary)
                    }
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.size(48.dp).testTag("appearance-custom-font-delete"),
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除自定义字体", tint = palette.error)
                    }
                }
                if (showDeleteConfirm) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(LintiRadius.md))
                            .background(palette.surfaceContainer)
                            .padding(LintiSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                    ) {
                        Text(
                            text = "删除后将恢复默认字体，可随时重新导入。",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedActionButton(
                                text = "取消",
                                compact = true,
                                onClick = { showDeleteConfirm = false },
                                modifier = Modifier.weight(1f),
                            )
                            DangerActionButton(
                                text = "确认删除",
                                onClick = {
                                    showDeleteConfirm = false
                                    onDeleteCustom()
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                ThinDivider()
            }
            OutlinedActionButton(
                text = "导入本地字体（.ttf / .otf）",
                onClick = onImport,
                modifier = Modifier.fillMaxWidth().testTag("appearance-font-import-button"),
            )
        }
    }
}

@Composable
private fun FontFamilyOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(LintiRadius.lg))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.primary else palette.textPrimary,
        )
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = "已选择", tint = palette.primary, modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
private fun TextScaleSection(
    config: AppearanceConfig,
    onSelectMode: (TextScaleMode) -> Unit,
    onScaleChange: (Float) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val baseDensity = LocalDensity.current
    val previewScale = if (config.textScaleMode == TextScaleMode.CUSTOM) {
        config.customTextScale.coerceIn(0.85f, 1.35f)
    } else {
        baseDensity.fontScale
    }
    val percent = (previewScale * 100f).roundToInt().coerceIn(0, 999)
    val haptic = LocalHapticFeedback.current
    val isCustom = config.textScaleMode == TextScaleMode.CUSTOM
    var lastTick by remember(config.textScaleMode) {
        mutableIntStateOf((((config.customTextScale - 0.85f) / 0.05f).roundToInt()).coerceIn(0, 10))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LintiSegmentPair(
            TextScaleMode.SYSTEM.label, TextScaleMode.CUSTOM.label, isCustom, Modifier.fillMaxWidth(),
            firstTag = "appearance-text-scale-system", secondTag = "appearance-text-scale-custom",
        ) { custom -> onSelectMode(if (custom) TextScaleMode.CUSTOM else TextScaleMode.SYSTEM) }

        CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1f)) {
            LintiCard(
                modifier = Modifier.fillMaxWidth().testTag("appearance-text-scale-preview"),
                shapeRadius = LintiCorners.group,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Aa",
                            style = MaterialTheme.typography.headlineMedium.copy(fontSize = (28 * previewScale).sp, lineHeight = (34 * previewScale).sp),
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.primaryPale)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "$percent%",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.primary,
                            )
                        }
                    }
                    Text(
                        text = "应用内的文字将以这个大小显示",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = (16 * previewScale).sp, lineHeight = (24 * previewScale).sp),
                        color = palette.textPrimary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("A", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                        Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                            Slider(
                                value = if (isCustom) config.customTextScale.coerceIn(0.85f, 1.35f) else 1.0f,
                                onValueChange = { raw ->
                                    val tick = ((raw - 0.85f) / 0.05f).roundToInt().coerceIn(0, 10)
                                    if (tick != lastTick) {
                                        lastTick = tick
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onScaleChange(0.85f + tick * 0.05f)
                                    }
                                },
                                valueRange = 0.85f..1.35f,
                                steps = 9,
                                enabled = isCustom,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isCustom) 1f else 0.45f)
                                    .testTag("appearance-text-scale-slider"),
                            )
                            Canvas(Modifier.fillMaxWidth().height(8.dp).padding(horizontal = 10.dp)) {
                                repeat(11) { index ->
                                    drawCircle(
                                        color = if (isCustom) palette.primary.copy(alpha = 0.5f) else palette.textTertiary.copy(alpha = 0.3f),
                                        radius = 1.5.dp.toPx(),
                                        center = Offset(size.width * index / 10f, size.height / 2f),
                                    )
                                }
                            }
                        }
                        Text("A", style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp), color = palette.textPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomColorSheet(
    initialArgb: Int,
    onDismiss: () -> Unit,
    onColorChange: (Int) -> Unit,
) {
    val initialHsv = remember(initialArgb) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialArgb or OPAQUE_ALPHA, it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hexText by remember { mutableStateOf(formatHex(initialArgb)) }

    fun applyHsv() {
        val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))
        hexText = formatHex(argb)
        onColorChange(argb)
    }

    LintiSheet(title = "自定义取色", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))))
                    .border(LintiBorders.hairline, LocalLintiPalette.current.line, RoundedCornerShape(16.dp))
                    .testTag("appearance-color-preview"),
            )
            Text("色相 ${hue.toInt()}°", style = MaterialTheme.typography.labelMedium, color = LocalLintiPalette.current.textSecondary)
            Slider(
                value = hue,
                onValueChange = { hue = it; applyHsv() },
                valueRange = 0f..360f,
                modifier = Modifier.fillMaxWidth().testTag("appearance-color-hue-slider"),
            )
            Text("饱和度 ${(saturation * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = LocalLintiPalette.current.textSecondary)
            Slider(
                value = saturation,
                onValueChange = { saturation = it; applyHsv() },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth().testTag("appearance-color-saturation-slider"),
            )
            Text("明度 ${(value * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = LocalLintiPalette.current.textSecondary)
            Slider(
                value = value,
                onValueChange = { value = it; applyHsv() },
                valueRange = 0f..1f,
                modifier = Modifier.fillMaxWidth().testTag("appearance-color-brightness-slider"),
            )
            OutlinedTextField(
                value = hexText,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6).uppercase()
                    hexText = filtered
                    if (filtered.length == 6) {
                        filtered.toIntOrNull(16)?.let { argb ->
                            val parsedHsv = FloatArray(3)
                            android.graphics.Color.colorToHSV(argb or OPAQUE_ALPHA, parsedHsv)
                            hue = parsedHsv[0]; saturation = parsedHsv[1]; value = parsedHsv[2]
                            onColorChange(argb or OPAQUE_ALPHA)
                        }
                    }
                },
                label = { Text("Hex") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("appearance-color-hex-input"),
            )
            PrimaryActionButton(
                text = "完成",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatHex(argb: Int): String = "%06X".format(argb and 0x00FFFFFF)

private const val OPAQUE_ALPHA = 0xFF000000.toInt()

internal fun isSheetBackdropBlurSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
    sdkInt >= Build.VERSION_CODES.S
