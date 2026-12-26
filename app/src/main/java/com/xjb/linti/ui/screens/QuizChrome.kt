package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.LintiSegmentPair
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.animateFloatAsState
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
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
    ) {
        val showNoteButton = !timedExam && onOpenNote != null &&
            maxWidth >= if (quiz.canSwitchRecite && fontScale >= 1.35f) 460.dp else 420.dp
        val compactTabs = maxWidth < 360.dp || fontScale >= 1.35f
        val startSlotWidth = 48.dp
        val endSlotWidth = if (showNoteButton) 144.dp else 96.dp
        val innerWidth = maxWidth
        val extraStartPadding = (endSlotWidth - startSlotWidth).coerceAtLeast(0.dp)
        val symmetricCenterWidth = innerWidth - maxOf(startSlotWidth, endSlotWidth) * 2 - 8.dp
        val requiredTabWidth = (if (compactTabs) 116.dp else 136.dp) * fontScale.coerceAtLeast(1f)
        val centerSymmetrically = quiz.canSwitchRecite && symmetricCenterWidth >= requiredTabWidth
        Row(
            modifier = Modifier.fillMaxWidth().align(Alignment.Center),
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
                        start = if (centerSymmetrically) extraStartPadding + 4.dp else 4.dp,
                        end = 4.dp,
                    ),
                contentAlignment = if (quiz.canSwitchRecite) Alignment.Center else Alignment.CenterStart,
            ) {
                if (quiz.canSwitchRecite) {
                    LintiSegmentPair("答题", "背题", quiz.reciting, Modifier.width(requiredTabWidth)) { recite ->
                        if (recite != quiz.reciting) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSetReciting(recite)
                        }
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
                        if (timedExam) viewModel.toggleCurrentFlag() else onToggleBookmark()
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (timedExam) Icons.Outlined.Flag else if (quiz.currentBookmarked || filledIcons) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (timedExam) {
                            if (quiz.currentFlagged) "取消标疑" else "标疑"
                        } else if (quiz.currentBookmarked) "取消收藏" else "收藏",
                        tint = if (!timedExam) bookmarkTint else if (quiz.currentFlagged) palette.warning else palette.textSecondary,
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
    onStudySettings: () -> Unit,
    onAutoNext: (Boolean) -> Unit,
    onAutoNextDelayMs: (Long) -> Unit,
    onShuffleOptions: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    var showFonts by remember { mutableStateOf(false) }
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
        val tools = buildList {
            add(QuizTool("草稿纸", Icons.Outlined.Draw, scratchpadOpen, onToggleScratchpad))
            if (!isExam) add(QuizTool("笔记", Icons.Outlined.EditNote, hasNote, onOpenNote))
            add(QuizTool("标疑", Icons.Outlined.Flag, quiz.currentFlagged, onToggleFlag))
            if (!isExam) {
                add(QuizTool("斩题", Icons.Outlined.TaskAlt, quiz.currentMastered, onToggleMastered))
                add(QuizTool("重练本题", Icons.Outlined.RestartAlt, false, onRetry, committed))
                if (currentId != null) add(QuizTool("编辑题目", Icons.Outlined.Edit, false, { onEditQuestion(currentId) }))
            }
            if (onToggleEyeCarePaper != null) add(QuizTool("护眼模式", Icons.Outlined.Palette, eyeCarePaper, onToggleEyeCarePaper))
            add(QuizTool("字体大小", Icons.Outlined.Style, showFonts, { showFonts = !showFonts }))
        }
        val columns = if (LocalDensity.current.fontScale >= 1.35f) 3 else 4
        tools.chunked(columns).forEach { group ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.forEach { tool ->
                    val ink = when {
                        !tool.enabled -> palette.textTertiary
                        tool.active -> palette.primary
                        else -> palette.textPrimary
                    }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (tool.active) palette.primaryPale else Color.Transparent)
                            .clickable(enabled = tool.enabled, role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                tool.action()
                            }
                            .semantics { if (tool.active) stateDescription = "已启用" }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(tool.icon, contentDescription = null, tint = ink)
                        Text(tool.title, style = MaterialTheme.typography.labelMedium, color = ink)
                    }
                }
                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (showFonts) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FontScale.entries.forEach { value ->
                    LintiFilterChip(selected = fontScale == value, onClick = { onFontScale(value) }, label = value.label)
                }
            }
        }
        if (!isExam) {
            Text("标疑仅限本轮 · 斩题会移出待复习错题", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
            ThinDivider()
        }
        if (!isExam) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("选项乱序", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                    Text("防背选项位置，新开练习时生效", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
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
        if (!isExam) TextButton(onClick = onStudySettings, modifier = Modifier.fillMaxWidth()) { Text("更多练习设置") }
        Spacer(Modifier.height(10.dp))
        OutlinedActionButton(
            text = "完成",
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
    }
}

private data class QuizTool(
    val title: String,
    val icon: ImageVector,
    val active: Boolean,
    val action: () -> Unit,
    val enabled: Boolean = true,
)
