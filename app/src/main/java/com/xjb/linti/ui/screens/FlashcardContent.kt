package com.xjb.linti.ui.screens

import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.FlashcardAnswer
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.effectiveOptions
import com.xjb.linti.domain.resolveFlashcardAnswer
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiMarkdownText
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun FlashcardContent(
    questions: List<Question>,
    index: Int,
    showAnswer: Boolean,
    onToggleAnswer: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    rememberedDays: Int = 1,
    reviewing: Boolean = false,
    answerExtra: @Composable (Question) -> Unit = {},
    fuzzyDays: Int = 1,
    onRate: ((FlashcardRating) -> Unit)? = null,
    fontScale: FontScale = FontScale.STANDARD,
    rateResetKey: Int = 0,
) {
    val question = questions.getOrNull(index) ?: return
    val answer = remember(question) { resolveFlashcardAnswer(question) }
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val canRate = showAnswer && onRate != null
    val dragOffsetX = remember(question.id) { Animatable(0f) }
    val revealPulse = remember(question.id) { Animatable(1f) }
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val swipeThresholdPx = with(density) { 104.dp.toPx() }
    val hintThresholdPx = with(density) { 18.dp.toPx() }

    val showSwipeHint by remember(question.id, canRate, hintThresholdPx) {
        derivedStateOf { canRate && abs(dragOffsetX.value) > hintThresholdPx }
    }
    val isSwipeForgot by remember(question.id) {
        derivedStateOf { dragOffsetX.value < 0f }
    }

    LaunchedEffect(question.id) {
        dragOffsetX.snapTo(0f)
        revealPulse.snapTo(1f)
    }

    LaunchedEffect(showAnswer) {
        if (showAnswer) {
            revealPulse.snapTo(0.985f)
            revealPulse.animateTo(
                1f,
                spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
            )
        }
    }

    fun dispatchRating(rating: FlashcardRating) {
        onRate?.invoke(rating)
    }

    val remainingBehind = (questions.size - 1).coerceAtMost(2)
    val depth2BaseOffsetPx = with(density) { 18.dp.toPx() }
    val depth2DeltaOffsetPx = with(density) { 8.dp.toPx() }
    val depth1BaseOffsetPx = with(density) { 10.dp.toPx() }
    val cardCornerPx = with(density) { 24.dp.toPx() }
    val cardBorderStrokePx = with(density) { 1.5.dp.toPx() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        var isFlyingOut by remember(question.id) { mutableStateOf(false) }

        LaunchedEffect(question.id, rateResetKey) {
            if (isFlyingOut) {
                isFlyingOut = false
                dragOffsetX.animateTo(
                    0f,
                    spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                )
            }
        }

        LaunchedEffect(question.id, canRate) {
            if (!canRate && (isFlyingOut || dragOffsetX.value != 0f)) {
                isFlyingOut = false
                dragOffsetX.snapTo(0f)
            }
        }

        LaunchedEffect(question.id, isFlyingOut, reviewing) {
            if (isFlyingOut && !reviewing) {
                kotlinx.coroutines.delay(450L)
                if (isFlyingOut) {
                    isFlyingOut = false
                    dragOffsetX.animateTo(
                        0f,
                        spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = if (remainingBehind > 0) 10.dp else 0.dp)
                .pointerInput(question.id, canRate, reviewing) {
                    if (!canRate || reviewing) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (isFlyingOut || reviewing) return@detectHorizontalDragGestures
                            val currentOffset = dragOffsetX.value
                            when {
                                currentOffset <= -swipeThresholdPx -> {
                                    isFlyingOut = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        dragOffsetX.animateTo(
                                            targetValue = -screenWidthPx * 1.15f,
                                            animationSpec = tween(LintiMotion.NavFadeMillis, easing = LintiMotion.EaseOut),
                                        )
                                        dispatchRating(FlashcardRating.FORGOT)
                                    }
                                }
                                currentOffset >= swipeThresholdPx -> {
                                    isFlyingOut = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch {
                                        dragOffsetX.animateTo(
                                            targetValue = screenWidthPx * 1.15f,
                                            animationSpec = tween(LintiMotion.NavFadeMillis, easing = LintiMotion.EaseOut),
                                        )
                                        dispatchRating(FlashcardRating.REMEMBERED)
                                    }
                                }
                                else -> {
                                    scope.launch {
                                        dragOffsetX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            if (isFlyingOut) return@detectHorizontalDragGestures
                            scope.launch {
                                dragOffsetX.animateTo(
                                    0f,
                                    spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (isFlyingOut) return@detectHorizontalDragGestures
                            change.consume()
                            scope.launch {
                                dragOffsetX.snapTo(
                                    (dragOffsetX.value + dragAmount).coerceIn(
                                        -swipeThresholdPx * 1.55f,
                                        swipeThresholdPx * 1.55f,
                                    ),
                                )
                            }
                        },
                    )
                },
        ) {
            // 物理叠牌景深层：全在 Draw/Layer 阶段读取 dragOffsetX，拖拽零重组
            if (remainingBehind >= 2) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val dragProgress = (abs(dragOffsetX.value) / swipeThresholdPx).coerceIn(0f, 1f)
                            val depth2Scale = 0.92f + 0.04f * dragProgress
                            scaleX = depth2Scale
                            scaleY = depth2Scale
                            translationY = depth2BaseOffsetPx - depth2DeltaOffsetPx * dragProgress
                            alpha = 0.45f + 0.25f * dragProgress
                        },
                    shape = RoundedCornerShape(24.dp),
                    color = palette.surfaceLow,
                    border = BorderStroke(0.75.dp, palette.line.copy(alpha = 0.45f)),
                ) {}
            }
            if (remainingBehind >= 1) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val dragProgress = (abs(dragOffsetX.value) / swipeThresholdPx).coerceIn(0f, 1f)
                            val depth1Scale = 0.96f + 0.04f * dragProgress
                            scaleX = depth1Scale
                            scaleY = depth1Scale
                            translationY = depth1BaseOffsetPx * (1f - dragProgress)
                            alpha = 0.78f + 0.22f * dragProgress
                        },
                    shape = RoundedCornerShape(24.dp),
                    color = palette.surface,
                    border = BorderStroke(0.75.dp, palette.line.copy(alpha = 0.55f)),
                ) {}
            }

            LintiCard(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = dragOffsetX.value
                        val combinedScale = revealPulse.value
                        scaleX = combinedScale
                        scaleY = combinedScale
                        translationX = offset * 0.85f
                        rotationZ = (offset / 42f).coerceIn(-12f, 12f)
                        alpha = 1f - ((abs(offset) - swipeThresholdPx) / (screenWidthPx * 0.6f)).coerceIn(0f, 1f)
                    }
                    .let { mod ->
                        if (canRate) {
                            mod.drawWithContent {
                                drawContent()
                                val offset = dragOffsetX.value
                                val absOffset = abs(offset)
                                if (absOffset > hintThresholdPx) {
                                    val progress = (absOffset / swipeThresholdPx).coerceIn(0f, 1f)
                                    val tint = if (offset < 0f) {
                                        lerp(palette.line, palette.error, progress * 0.75f)
                                    } else {
                                        lerp(palette.line, palette.success, progress * 0.75f)
                                    }
                                    drawRoundRect(
                                        color = tint,
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cardCornerPx, cardCornerPx),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = cardBorderStrokePx),
                                    )
                                }
                            }
                        } else {
                            mod
                        }
                    }
                    .testTag("flashcard-card"),
                containerColor = palette.surface,
                shapeRadius = 24.dp,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleAnswer()
                },
            ) {
                FlashcardCardBody(
                    question = question,
                    answer = answer,
                    showAnswer = showAnswer,
                    fontScale = fontScale,
                    answerExtra = answerExtra,
                )
            }
            if (showSwipeHint) {
                StatusPill(
                    text = if (isSwipeForgot) "忘记 · 10 分钟后" else "记得 · $rememberedDays 天后",
                    color = if (isSwipeForgot) palette.error else palette.success,
                    background = if (isSwipeForgot) palette.errorSoft else palette.successSoft,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .graphicsLayer {
                            val progress = ((abs(dragOffsetX.value) - hintThresholdPx) / (swipeThresholdPx - hintThresholdPx))
                                .coerceIn(0f, 1f)
                            alpha = 0.55f + 0.45f * progress
                            val scale = 0.92f + 0.08f * progress
                            scaleX = scale
                            scaleY = scale
                        }
                        .testTag("flashcard-swipe-hint"),
                )
            }
        }
        val navButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showNavigation) OutlinedActionButton(
                text = "上一题",
                contentPadding = navButtonPadding,
                modifier = Modifier
                    .weight(1f)
                    .testTag("flashcard-previous"),
                enabled = index > 0,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPrevious()
                },
            )
            if (canRate) {
                OutlinedActionButton(
                    text = "看题面",
                    contentPadding = navButtonPadding,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-flip-button"),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleAnswer()
                    },
                )
            } else {
                PrimaryActionButton(
                    text = if (showAnswer) "看题面" else "看答案",
                    contentPadding = navButtonPadding,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-flip-button"),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleAnswer()
                    },
                )
            }
            if (showNavigation) OutlinedActionButton(
                text = "下一题",
                contentPadding = navButtonPadding,
                modifier = Modifier
                    .weight(1f)
                    .testTag("flashcard-next"),
                enabled = index < questions.lastIndex,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onNext()
                },
            )
        }
        AnimatedVisibility(
            visible = showAnswer && onRate != null,
            enter = fadeIn(tween(LintiMotion.QuickMillis)) + expandVertically(
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(120)),
        ) {
            if (onRate != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlashcardRatingButton(
                        title = "忘记",
                        subtitle = "10 分钟后",
                        containerColor = palette.errorSoft,
                        contentColor = palette.error,
                        enabled = !reviewing,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRate(FlashcardRating.FORGOT)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("flashcard-forgot"),
                    )
                    FlashcardRatingButton(
                        title = "模糊",
                        subtitle = "$fuzzyDays 天后",
                        containerColor = palette.warningSoft,
                        contentColor = palette.warning,
                        enabled = !reviewing,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRate(FlashcardRating.FUZZY)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("flashcard-fuzzy"),
                    )
                    FlashcardRatingButton(
                        title = "记得",
                        subtitle = "$rememberedDays 天后",
                        containerColor = palette.successSoft,
                        contentColor = palette.success,
                        enabled = !reviewing,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRate(FlashcardRating.REMEMBERED)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("flashcard-remembered"),
                    )
                }
            }
        }
    }
}

@Composable
private fun FlashcardRatingButton(
    title: String,
    subtitle: String,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val resolvedContainer = if (enabled) containerColor else palette.surfaceContainer
    val resolvedContent = if (enabled) contentColor else palette.textTertiary
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) LintiMotion.ButtonPressScale else 1f,
        animationSpec = tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "flashcard-rating-press",
    )
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.material3.ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(14.dp),
        color = resolvedContainer,
        border = if (enabled) null else BorderStroke(1.dp, palette.line),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = resolvedContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = resolvedContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FlashcardCardBody(
    question: Question,
    answer: FlashcardAnswer,
    showAnswer: Boolean,
    fontScale: FontScale,
    answerExtra: @Composable (Question) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val scrollState = rememberScrollState()
    val correctLabels = (answer as? FlashcardAnswer.Resolved)?.highlightedLabels.orEmpty()

    val answerMargin = with(LocalDensity.current) { 64.dp.roundToPx() }
    var answerY by remember(question.id) { mutableIntStateOf(0) }
    LaunchedEffect(question.id, showAnswer) {
        if (!showAnswer) scrollState.scrollTo(0)
        else {
            androidx.compose.runtime.withFrameNanos { }
            if (answerY > scrollState.value + scrollState.viewportSize - answerMargin) {
                scrollState.animateScrollTo(answerY.coerceAtMost(scrollState.maxValue))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusPill(
                text = question.type.label,
                color = palette.primary,
                background = palette.primaryPale,
            )
            if (question.origin == QuestionOrigin.AI_GENERATED) {
                StatusPill("AI 出题", color = palette.aiAccent, background = palette.aiSoft)
            }
        }
        Spacer(Modifier.height(18.dp))
        val sharedStem = question.sharedStem?.trim()?.takeIf { it.isNotEmpty() }
        if (sharedStem != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.surfaceContainer)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("flashcard-shared-stem"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "共用题干",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
                SelectionContainer {
                    Text(
                        text = sharedStem,
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                        color = palette.textPrimary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        SelectionContainer {
            Text(
                text = question.stem,
                style = scaledTextStyle(if (question.stem.length > 60) MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp) else MaterialTheme.typography.headlineMedium, fontScale.factor),
                color = palette.textPrimary,
            )
        }
        QuestionImages(question.images)
        val displayOptions = question.effectiveOptions()
        if (displayOptions.isNotEmpty() && question.type != QuestionType.ESSAY) {
            Spacer(Modifier.height(18.dp))
            displayOptions.forEach { option ->
                val highlighted = showAnswer && normalizeOptionLabel(option.label) in correctLabels
                FlashcardOptionRow(
                    option = option,
                    highlighted = highlighted,
                    fontScale = fontScale,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        Spacer(Modifier.height(1.dp).onGloballyPositioned { answerY = it.positionInParent().y.toInt() })
        AnimatedVisibility(
            visible = showAnswer,
            enter = fadeIn(tween(LintiMotion.QuickMillis)) + expandVertically(
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(120)),
        ) {
            Column {
                when (answer) {
                    is FlashcardAnswer.Resolved -> {
                        val displayAnswer = answer.displayAnswer
                        if (displayAnswer != null) {
                            Spacer(Modifier.height(6.dp))
                            SelectionContainer {
                                Text(
                                    text = "${if (question.type == QuestionType.ESSAY) "参考答案" else "答案"}：$displayAnswer",
                                    style = scaledTextStyle(MaterialTheme.typography.titleMedium, fontScale.factor),
                                    color = palette.success,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.successSoft)
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("flashcard-display-answer"),
                                )
                            }
                        }
                    }
                    is FlashcardAnswer.Unresolvable -> {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (answer.raw.isBlank()) {
                                "答案无法对应"
                            } else {
                                "答案无法对应：${answer.raw}"
                            },
                            style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                            color = palette.warning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.warningSoft)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("flashcard-unresolvable"),
                        )
                    }
                }
                val explanation = answer.explanation
                if (explanation != null) {
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.background)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("flashcard-explanation"),
                    ) {
                        Text(
                            text = "解析",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                        )
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            LintiMarkdownText(
                                markdown = explanation,
                                style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                                color = palette.textPrimary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                answerExtra(question)
            }
        }
    }
}

internal fun normalizeOptionLabel(label: String): String =
    Normalizer.normalize(label, Normalizer.Form.NFKC)
        .trim()
        .uppercase(Locale.ROOT)

@Composable
private fun FlashcardOptionRow(
    option: QuestionOption,
    highlighted: Boolean,
    fontScale: FontScale,
) {
    val palette = LocalLintiPalette.current
    val backgroundColor by animateColorAsState(
        targetValue = if (highlighted) palette.successSoft else palette.surface,
        animationSpec = tween(180),
        label = "flashcardOptionBg",
    )
    val textColor by animateColorAsState(
        targetValue = if (highlighted) palette.success else palette.textPrimary,
        animationSpec = tween(180),
        label = "flashcardOptionText",
    )
    val highlightScale = remember { Animatable(1f) }
    LaunchedEffect(highlighted) {
        if (highlighted) {
            highlightScale.snapTo(0.98f)
            highlightScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
            )
        } else {
            highlightScale.snapTo(1f)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = highlightScale.value
                scaleY = highlightScale.value
            }
            .testTag("flashcard-option-${option.label}")
            .semantics {
                selected = highlighted
                stateDescription = if (highlighted) "正确选项" else "选项"
            }
            .clip(RoundedCornerShape(10.dp))
            .background(backgroundColor)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "${option.label}. ${option.text}",
            style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
            color = textColor,
            modifier = Modifier.weight(1f),
        )
        if (highlighted) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = "正确选项",
                tint = palette.success,
                modifier = Modifier
                    .size(20.dp)
                    .testTag("flashcard-highlight-${option.label}"),
            )
        }
    }
}
