package com.xjb.linti.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiSegmentPair
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.ScratchpadOverlay
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive

internal data class ShortcutHelpItem(
    val keys: List<String>,
    val description: String,
)

internal data class ShortcutHelpGroup(
    val title: String,
    val items: List<ShortcutHelpItem>,
)

internal val quizShortcutHelpGroups = listOf(
    ShortcutHelpGroup(
        title = "作答",
        items = listOf(
            ShortcutHelpItem(listOf("A–F", "1–6"), "选择答案"),
            ShortcutHelpItem(listOf("Shift + A–F"), "排除 / 恢复选项"),
            ShortcutHelpItem(listOf("Enter", "Space"), "提交或下一题"),
        ),
    ),
    ShortcutHelpGroup(
        title = "切题与工具",
        items = listOf(
            ShortcutHelpItem(listOf("J / K", "← / →"), "下一题 / 上一题"),
            ShortcutHelpItem(listOf("S"), "收藏 / 取消收藏"),
            ShortcutHelpItem(listOf("N"), "笔记"),
            ShortcutHelpItem(listOf("X"), "斩题 / 恢复"),
            ShortcutHelpItem(listOf("M"), "展开 / 折叠材料"),
            ShortcutHelpItem(listOf("?"), "快捷键帮助"),
        ),
    ),
)

private val calculationHint = Regex("""(计算|求解|多少|已知|公式|√|∑|∫|×|÷|=|\d+\s*[+\-*/]\s*\d+)""")

internal fun shouldEmphasizeScratchpad(question: QuizQuestion?): Boolean {
    if (question == null) return false
    if (question.type == QuestionType.FILL || question.type == QuestionType.ESSAY) return true
    if (question.isXPairMatch) return true
    return calculationHint.containsMatchIn(question.stem)
}

@Composable
internal fun QuizScratchpadLayer(
    viewModel: LintiViewModel,
    sessionToken: Long,
    questionId: Long,
    onClose: () -> Unit,
) {
    val activeStrokesFlow = remember(viewModel, sessionToken, questionId) {
        viewModel.scratchpadState
            .map { state ->
                if (state.sessionToken == sessionToken) {
                    state.strokesByQuestion[questionId].orEmpty()
                } else {
                    emptyList()
                }
            }
            .distinctUntilChanged()
    }
    val initialStrokes = remember(viewModel, sessionToken, questionId) {
        val state = viewModel.scratchpadState.value
        if (state.sessionToken == sessionToken) state.strokesByQuestion[questionId].orEmpty() else emptyList()
    }
    val activeStrokes by activeStrokesFlow.collectAsStateWithLifecycle(initialValue = initialStrokes)
    ScratchpadOverlay(
        strokes = activeStrokes,
        onStrokesChange = { updated ->
            viewModel.setScratchpadStrokes(sessionToken, questionId, updated)
        },
        onClose = onClose,
        normalizedCoordinates = true,
        onClear = { viewModel.clearScratchpadWithUndo(sessionToken, questionId) },
    )
}

@Composable
internal fun QuizHeader(
    quiz: QuizUiState,
    viewModel: LintiViewModel,
    hasNote: Boolean,
    onBack: () -> Unit,
    onSetReciting: (Boolean) -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenSettings: () -> Unit,
    onWarningChange: (Boolean) -> Unit,
    onOpenNote: (() -> Unit)? = null,
    scratchpadOpen: Boolean = false,
    eyeCarePaper: Boolean = false,
    onOpenScratchpad: () -> Unit = {},
    onToggleMastered: () -> Unit = {},
    onToggleEyeCarePaper: (() -> Unit)? = null,
    onRetryQuestion: (() -> Unit)? = null,
    onEditQuestion: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val filledIcons = LocalLintiFilledIcons.current
    val haptic = LocalHapticFeedback.current
    val timedExam = quiz.mode == PracticeMode.EXAM
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(quiz.sessionToken, timedExam) {
        if (!timedExam) return@LaunchedEffect
        while (isActive) {
            delay(1000L)
            tick++
        }
    }
    val countdown = remember(tick, quiz.sessionToken, quiz.startedAt) { viewModel.countdownState() }
    var warnedFiveMinutes by rememberSaveable(quiz.sessionToken) { mutableStateOf(false) }
    LaunchedEffect(countdown.warning) {
        onWarningChange(countdown.warning)
        if (timedExam && countdown.warning && countdown.remainingMillis > 60_000L && !warnedFiveMinutes) {
            warnedFiveMinutes = true
            viewModel.showMessage("距离交卷还有 5 分钟")
        }
    }
    var warnedMinute by rememberSaveable(quiz.sessionToken) { mutableStateOf(false) }
    LaunchedEffect(countdown.remainingMillis in 1..60_000L) {
        if (timedExam && !countdown.unlimited && !warnedMinute && countdown.remainingMillis in 1..60_000L) {
            warnedMinute = true
            viewModel.showMessage("距离交卷不足 1 分钟，请检查漏答")
        }
    }
    val bookmarkScale = remember { Animatable(1f) }
    var previousBookmarked by remember(quiz.currentQuestion?.questionId) { mutableStateOf(quiz.currentBookmarked) }
    LaunchedEffect(quiz.currentBookmarked, quiz.currentQuestion?.questionId) {
        if (quiz.currentBookmarked && !previousBookmarked) {
            bookmarkScale.snapTo(0.78f)
            bookmarkScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMedium),
            )
        } else {
            bookmarkScale.snapTo(1f)
        }
        previousBookmarked = quiz.currentBookmarked
    }
    val bookmarkTint by animateColorAsState(
        targetValue = if (quiz.currentBookmarked) palette.primary else palette.textSecondary,
        animationSpec = tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut),
        label = "quiz-bookmark-tint",
    )
    val fontScale = LocalDensity.current.fontScale
    Column(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 4.dp),
        ) {
            val requiredTabWidth = (if (maxWidth < 360.dp || fontScale >= 1.35f) 120.dp else 148.dp) * fontScale.coerceAtLeast(1f)
            Row(
                modifier = Modifier.fillMaxWidth().align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Box(
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    contentAlignment = if (quiz.canSwitchRecite) Alignment.Center else Alignment.CenterStart,
                ) {
                    if (quiz.canSwitchRecite) {
                        LintiSegmentPair(
                            first = "答题",
                            second = "背题",
                            secondSelected = quiz.reciting,
                            modifier = Modifier.width(requiredTabWidth.coerceAtMost(220.dp)),
                        ) { recite ->
                            if (recite != quiz.reciting) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSetReciting(recite)
                            }
                        }
                    } else {
                        Text(
                            text = if (timedExam && !countdown.unlimited) countdown.display else quiz.mode.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (timedExam && countdown.warning && !countdown.unlimited) palette.warning else palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleBookmark()
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (quiz.currentBookmarked || filledIcons) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (quiz.currentBookmarked) "取消收藏" else "收藏",
                        tint = bookmarkTint,
                        modifier = Modifier.graphicsLayer {
                            scaleX = bookmarkScale.value
                            scaleY = bookmarkScale.value
                        },
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (filledIcons) Icons.Filled.MoreHoriz else Icons.Outlined.MoreHoriz,
                        contentDescription = "练习偏好",
                        tint = palette.textSecondary,
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val emphasizeScratchpad = shouldEmphasizeScratchpad(quiz.currentQuestion)
            QuizQuickToolChip(
                title = "草稿",
                icon = Icons.Outlined.Draw,
                active = scratchpadOpen,
                emphasized = emphasizeScratchpad,
                onClick = onOpenScratchpad,
                testTag = "quiz-quick-scratchpad",
            )
            if (!timedExam && onOpenNote != null) {
                QuizQuickToolChip(
                    title = "笔记",
                    icon = Icons.Outlined.EditNote,
                    active = hasNote,
                    showIndicator = hasNote,
                    onClick = onOpenNote,
                    testTag = "quiz-quick-note",
                )
            }
            QuizQuickToolChip(
                title = "标疑",
                icon = Icons.Outlined.Flag,
                active = quiz.currentFlagged,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleCurrentFlag()
                },
                testTag = "quiz-quick-flag",
            )
            if (!timedExam) {
                QuizQuickToolChip(
                    title = "斩题",
                    icon = Icons.Outlined.TaskAlt,
                    active = quiz.currentMastered,
                    onClick = onToggleMastered,
                    testTag = "quiz-quick-mastered",
                )
            }
            if (onToggleEyeCarePaper != null) {
                QuizQuickToolChip(
                    title = "护眼",
                    icon = Icons.Outlined.Palette,
                    active = eyeCarePaper,
                    onClick = onToggleEyeCarePaper,
                    testTag = "quiz-quick-eyecare",
                )
            }
            if (!timedExam && onRetryQuestion != null) {
                QuizQuickToolChip(
                    title = "重练",
                    icon = Icons.Outlined.RestartAlt,
                    active = false,
                    onClick = onRetryQuestion,
                    testTag = "quiz-quick-retry",
                )
            }
            if (!timedExam && onEditQuestion != null) {
                QuizQuickToolChip(
                    title = "编辑",
                    icon = Icons.Outlined.Edit,
                    active = false,
                    onClick = onEditQuestion,
                    testTag = "quiz-quick-edit",
                )
            }
        }
    }
}

@Composable
private fun QuizQuickToolChip(
    title: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
    emphasized: Boolean = false,
    showIndicator: Boolean = false,
) {
    val palette = LocalLintiPalette.current
    // TODO(D1): 后续切到 LintiRadius.md / LintiSpacing / LintiPalette.xPairAccent。
    val shape = RoundedCornerShape(8.dp)
    val activeSurface = active || emphasized
    val container = if (activeSurface) palette.primaryPale else palette.surface
    val borderColor = when {
        emphasized -> palette.primary.copy(alpha = 0.6f)
        active -> palette.primary.copy(alpha = 0.42f)
        else -> palette.line.copy(alpha = 0.72f)
    }
    val ink = if (activeSurface) palette.primary else palette.textSecondary
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(container)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
            if (showIndicator) {
                Box(
                    modifier = Modifier
                        .offset(x = 12.dp, y = (-4).dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(palette.aiAccent),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
            color = ink,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuizSettingsSheet(
    quiz: QuizUiState,
    fontScale: FontScale,
    autoNext: Boolean,
    autoNextDelayMs: Long,
    shuffleOptions: Boolean,
    onFontScale: (FontScale) -> Unit,
    onStudySettings: () -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onAutoNextDelayMs: (Long) -> Unit,
    onShuffleOptions: (Boolean) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isExam = quiz.mode == PracticeMode.EXAM
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "字号",
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FontScale.entries.forEach { value ->
                LintiFilterChip(
                    selected = fontScale == value,
                    onClick = { onFontScale(value) },
                    label = value.label,
                )
            }
        }
        if (!isExam) {
            ThinDivider()
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "选项乱序",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = shuffleOptions,
                    onCheckedChange = onShuffleOptions,
                    modifier = Modifier.testTag("quiz-setting-shuffle-options"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "答对自动跳转",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = autoNext, onCheckedChange = onAutoNext)
            }
            if (autoNext) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    QuizPreferences.AUTO_NEXT_DELAY_OPTIONS.forEach { delayMs ->
                        val secondsLabel = when (delayMs) {
                            600L -> "0.6 秒"
                            1200L -> "1.2 秒"
                            else -> "2.0 秒"
                        }
                        LintiFilterChip(
                            modifier = Modifier.testTag("quiz-setting-auto-next-$delayMs"),
                            selected = autoNextDelayMs == delayMs,
                            onClick = { onAutoNextDelayMs(delayMs) },
                            label = secondsLabel,
                        )
                    }
                }
            }
            TextButton(
                onClick = onStudySettings,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("更多练习设置")
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
internal fun QuizShortcutHelpSheet(onDismiss: () -> Unit) {
    LintiSheet(title = "快捷键", onDismiss = onDismiss) {
        QuizShortcutHelpContent()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuizShortcutHelpContent() {
    val palette = LocalLintiPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("quiz-shortcut-help"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        quizShortcutHelpGroups.forEach { group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textSecondary,
                )
                group.items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 36.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            item.keys.forEach { key -> ShortcutKeycap(key) }
                        }
                        Text(
                            text = item.description,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeycap(label: String) {
    val palette = LocalLintiPalette.current
    // TODO(D1): 后续切到 LintiRadius.xs / LintiSpacing / LintiKeycap。
    val shape = RoundedCornerShape(4.dp)
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFeatureSettings = "tnum",
            fontWeight = FontWeight.SemiBold,
        ),
        color = palette.textPrimary,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(palette.surfaceContainer)
            .border(1.dp, palette.line.copy(alpha = 0.85f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
