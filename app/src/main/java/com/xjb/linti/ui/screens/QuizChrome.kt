package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.ScratchpadOverlay
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLintiFilledIcons
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import com.xjb.linti.ui.theme.LintiMotion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.domain.FontScale
import com.xjb.linti.ui.QuizUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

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
    )
}

@Composable
private fun QuizModeTab(
    label: String,
    selected: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val activeBg = if (isDark) palette.primary else palette.heroContainer
    val activeFg = if (isDark) palette.onPrimary else palette.onHeroContainer
    val bg by animateColorAsState(
        if (selected) activeBg else Color.Transparent,
        tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut),
        label = "quiz-mode-bg",
    )
    val fg by animateColorAsState(
        if (selected) activeFg else palette.textSecondary,
        tween(LintiMotion.QuickMillis, easing = LintiMotion.EaseOut),
        label = "quiz-mode-fg",
    )
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(bg)
                .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
        if (timedExam && countdown.warning && !warnedFiveMinutes) {
            warnedFiveMinutes = true
            viewModel.showMessage("距离交卷还有 5 分钟")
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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
    ) {
        val showNoteButton = onOpenNote != null &&
            maxWidth >= if (quiz.canSwitchRecite && fontScale >= 1.35f) 460.dp else 420.dp
        val compactTabs = maxWidth < 360.dp || fontScale >= 1.35f
        val startSlotWidth = 48.dp
        val endSlotWidth = if (showNoteButton) 144.dp else 96.dp
        val innerWidth = (maxWidth - 8.dp).coerceAtLeast(0.dp)
        val extraStartPadding = (endSlotWidth - startSlotWidth).coerceAtLeast(0.dp)
        val symmetricCenterWidth = innerWidth - maxOf(startSlotWidth, endSlotWidth) * 2
        val requiredTabWidth = (if (compactTabs) 116.dp else 132.dp) * fontScale.coerceAtLeast(1f)
        val centerSymmetrically = quiz.canSwitchRecite && symmetricCenterWidth >= requiredTabWidth
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(startSlotWidth),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = if (centerSymmetrically) extraStartPadding else 4.dp,
                        end = 4.dp,
                    ),
                contentAlignment = if (quiz.canSwitchRecite) Alignment.Center else Alignment.CenterStart,
            ) {
                if (quiz.canSwitchRecite) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.surfaceContainer)
                            .border(0.75.dp, palette.line.copy(alpha = 0.7f), CircleShape)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        QuizModeTab(
                            label = "答题",
                            selected = !quiz.reciting,
                            compact = compactTabs,
                            modifier = Modifier.weight(1f, fill = false),
                            onClick = {
                                if (quiz.reciting) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSetReciting(false)
                            },
                        )
                        QuizModeTab(
                            label = "背题",
                            selected = quiz.reciting,
                            compact = compactTabs,
                            modifier = Modifier.weight(1f, fill = false),
                            onClick = {
                                if (!quiz.reciting) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSetReciting(true)
                            },
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (timedExam && !countdown.unlimited) countdown.display else quiz.mode.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (timedExam && countdown.warning && !countdown.unlimited) palette.warning else palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (quiz.bankName.isNotBlank()) {
                            Text(
                                text = quiz.bankName,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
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
                if (showNoteButton) {
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenNote()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                if (hasNote) stateDescription = "当前题目有笔记"
                            },
                    ) {
                        Icon(
                            imageVector = if (filledIcons) Icons.Filled.EditNote else Icons.Outlined.EditNote,
                            contentDescription = if (hasNote) "编辑笔记" else "添加笔记",
                            tint = if (hasNote) palette.aiAccent else palette.textSecondary,
                        )
                    }
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            if (hasNote) stateDescription = "当前题目有笔记"
                        },
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Icon(
                            imageVector = if (filledIcons) Icons.Filled.MoreHoriz else Icons.Outlined.MoreHoriz,
                            contentDescription = "更多设置",
                            tint = if (hasNote) palette.textPrimary else palette.textSecondary,
                        )
                        if (hasNote) {
                            Box(
                                modifier = Modifier
                                    .offset(x = 2.dp, y = (-1).dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(palette.aiAccent)
                                    .testTag("quiz-note-indicator"),
                            )
                        }
                    }
                }
            }
        }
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
    eyeCarePaper: Boolean,
    hasNote: Boolean = false,
    scratchpadOpen: Boolean = false,
    onToggleScratchpad: () -> Unit = {},
    onOpenNote: () -> Unit = {},
    onToggleEyeCarePaper: (() -> Unit)?,
    onEditQuestion: (Long) -> Unit,
    onRetry: () -> Unit,
    onToggleMastered: () -> Unit = {},
    onToggleFlag: () -> Unit,
    onFontScale: (FontScale) -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onAutoNextDelayMs: (Long) -> Unit,
    onShuffleOptions: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val filledIcons = LocalLintiFilledIcons.current
    val haptic = LocalHapticFeedback.current
    val isExam = quiz.mode == PracticeMode.EXAM
    val currentId = quiz.currentQuestion?.questionId
    val committed = currentId != null && currentId in quiz.committedIds
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (currentId != null) {
            Text(
                text = "本题工具",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleScratchpad()
                    }
                    .padding(horizontal = 4.dp)
                    .testTag("quiz-scratchpad-toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Draw,
                    contentDescription = null,
                    tint = if (scratchpadOpen) palette.primary else palette.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "草稿纸",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (scratchpadOpen) "关闭" else "打开",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.primary,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenNote()
                    }
                    .padding(horizontal = 4.dp)
                    .semantics {
                        if (hasNote) stateDescription = "已有内容"
                    }
                    .testTag("quiz-note-toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (filledIcons) Icons.Filled.EditNote else Icons.Outlined.EditNote,
                    contentDescription = null,
                    tint = if (hasNote) palette.aiAccent else palette.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "笔记",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (hasNote) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(palette.aiAccent),
                    )
                }
                Text(
                    text = if (hasNote) "编辑" else "添加",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (hasNote) palette.aiAccent else palette.primary,
                )
            }
            if (!isExam) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("斩题", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                        Text(
                            text = if (quiz.currentMastered) "已标记掌握" else "标记已掌握，移出待复习错题",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                        )
                    }
                    Switch(
                        checked = quiz.currentMastered,
                        onCheckedChange = { onToggleMastered() },
                        modifier = Modifier
                            .semantics { contentDescription = "斩题" }
                            .testTag("quiz-mastered-toggle"),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("标记本题", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = quiz.currentFlagged,
                    onCheckedChange = { onToggleFlag() },
                )
            }
            ThinDivider()
        }
        if (!isExam && currentId != null) {
            Text(
                text = "题目操作",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("试题编辑", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { onEditQuestion(currentId) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("编辑本题") }
            }
        }
        if (!isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "重练本题",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (committed) palette.textPrimary else palette.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = committed,
                    onClick = onRetry,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("重练") }
            }
            ThinDivider()
        }
        if (!isExam || onToggleEyeCarePaper != null) {
            Text(
                text = "练习偏好",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        if (onToggleEyeCarePaper != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("护眼纸张", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = eyeCarePaper,
                    onCheckedChange = { onToggleEyeCarePaper() },
                    modifier = Modifier.testTag("quiz-setting-eye-care"),
                )
            }
        }
        if (!isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("选项乱序", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                    Text("防背选项位置，下次进入练习生效", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                }
                Switch(
                    checked = shuffleOptions,
                    onCheckedChange = onShuffleOptions,
                    modifier = Modifier.testTag("quiz-setting-shuffle-options"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("答对自动跳转下一题", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = autoNext, onCheckedChange = onAutoNext)
            }
            if (autoNext) {
                Text("跳转延迟", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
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
        }
        ThinDivider()
        Text("字体大小", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FontScale.entries.forEach { value ->
                LintiFilterChip(
                    selected = fontScale == value,
                    onClick = { onFontScale(value) },
                    label = value.label,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedActionButton(
            text = "完成",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
    }
}


