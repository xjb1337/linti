package com.xjb.linti.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import com.xjb.linti.domain.resolveFlashcardAnswer
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.StatusPill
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
    onReview: ((Boolean) -> Unit)? = null,
    reviewing: Boolean = false,
    answerExtra: @Composable (Question) -> Unit = {},
    fuzzyDays: Int = 1,
    onRate: ((FlashcardRating) -> Unit)? = null,
    fontScale: FontScale = FontScale.STANDARD,
) {
    val question = questions.getOrNull(index) ?: return
    val answer = remember(question) { resolveFlashcardAnswer(question) }
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val canRate = showAnswer && (onRate != null || onReview != null)
    val dragOffsetX = remember(question.id) { Animatable(0f) }
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 104.dp.toPx() }
    val hintThresholdPx = with(density) { 18.dp.toPx() }

    LaunchedEffect(question.id, showAnswer) {
        dragOffsetX.snapTo(0f)
    }

    fun dispatchRating(rating: FlashcardRating) {
        when {
            onRate != null -> onRate(rating)
            onReview != null && rating == FlashcardRating.FORGOT -> onReview(false)
            onReview != null && rating == FlashcardRating.REMEMBERED -> onReview(true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(question.id, canRate, reviewing) {
                    if (!canRate || reviewing) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val currentOffset = dragOffsetX.value
                            when {
                                currentOffset <= -swipeThresholdPx -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch { dragOffsetX.snapTo(0f) }
                                    dispatchRating(FlashcardRating.FORGOT)
                                }
                                currentOffset >= swipeThresholdPx -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    scope.launch { dragOffsetX.snapTo(0f) }
                                    dispatchRating(FlashcardRating.REMEMBERED)
                                }
                                else -> {
                                    scope.launch { dragOffsetX.animateTo(0f, spring()) }
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { dragOffsetX.animateTo(0f, spring()) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                dragOffsetX.snapTo(
                                    (dragOffsetX.value + dragAmount).coerceIn(
                                        -swipeThresholdPx * 1.4f,
                                        swipeThresholdPx * 1.4f,
                                    ),
                                )
                            }
                        },
                    )
                },
        ) {
            LintiCard(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = dragOffsetX.value * 0.42f
                        rotationZ = (dragOffsetX.value / 110f).coerceIn(-4f, 4f)
                    }
                    .testTag("flashcard-card"),
                containerColor = palette.surface,
                borderColor = palette.primarySoft,
                onClick = onToggleAnswer,
            ) {
                FlashcardCardBody(
                    question = question,
                    answer = answer,
                    showAnswer = showAnswer,
                    fontScale = fontScale,
                    answerExtra = answerExtra,
                )
            }
            if (canRate && abs(dragOffsetX.value) > hintThresholdPx) {
                val isForgot = dragOffsetX.value < 0f
                StatusPill(
                    text = if (isForgot) "忘记 · 10 分钟后" else "记得 · $rememberedDays 天后",
                    color = if (isForgot) palette.error else palette.success,
                    background = if (isForgot) palette.errorSoft else palette.successSoft,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .testTag("flashcard-swipe-hint"),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showNavigation) OutlinedActionButton(
                text = "上一题",
                modifier = Modifier
                    .weight(1f)
                    .testTag("flashcard-previous"),
                enabled = index > 0,
                onClick = onPrevious,
            )
            PrimaryActionButton(
                text = if (showAnswer) "看题面" else "看答案",
                modifier = Modifier
                    .weight(1f)
                    .testTag("flashcard-flip-button"),
                onClick = onToggleAnswer,
            )
            if (showNavigation) OutlinedActionButton(
                text = "下一题",
                modifier = Modifier
                    .weight(1f)
                    .testTag("flashcard-next"),
                enabled = index < questions.lastIndex,
                onClick = onNext,
            )
        }
        if (showAnswer && onRate != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlashcardRatingButton(
                    title = "忘记",
                    subtitle = "10 分钟后",
                    containerColor = palette.errorSoft,
                    contentColor = palette.error,
                    borderColor = palette.error.copy(alpha = 0.25f),
                    enabled = !reviewing,
                    onClick = { onRate(FlashcardRating.FORGOT) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-forgot"),
                )
                FlashcardRatingButton(
                    title = "模糊",
                    subtitle = "$fuzzyDays 天后",
                    containerColor = palette.warningSoft,
                    contentColor = palette.warning,
                    borderColor = palette.warning.copy(alpha = 0.28f),
                    enabled = !reviewing,
                    onClick = { onRate(FlashcardRating.FUZZY) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-fuzzy"),
                )
                FlashcardRatingButton(
                    title = "记得",
                    subtitle = "$rememberedDays 天后",
                    containerColor = palette.primary,
                    contentColor = palette.onPrimary,
                    borderColor = Color.Transparent,
                    enabled = !reviewing,
                    onClick = { onRate(FlashcardRating.REMEMBERED) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-remembered"),
                )
            }
        } else if (showAnswer && onReview != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedActionButton(
                    text = "忘记 · 10 分钟后",
                    onClick = { onReview(false) },
                    enabled = !reviewing,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-forgot"),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                )
                PrimaryActionButton(
                    text = "记得 · $rememberedDays 天后",
                    onClick = { onReview(true) },
                    enabled = !reviewing,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("flashcard-remembered"),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                )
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
    borderColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val resolvedContainer = if (enabled) containerColor else palette.surfaceContainer
    val resolvedContent = if (enabled) contentColor else palette.textTertiary
    val resolvedBorder = if (enabled) borderColor else palette.line
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = resolvedContainer,
        border = BorderStroke(1.dp, resolvedBorder),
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
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = resolvedContent.copy(alpha = 0.85f),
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

    LaunchedEffect(question.id, showAnswer) {
        scrollState.scrollTo(0)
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
        SelectionContainer {
            Text(
                text = question.stem,
                style = scaledTextStyle(MaterialTheme.typography.headlineMedium, fontScale.factor),
                color = palette.textPrimary,
            )
        }
        QuestionImages(question.images)
        if (question.options.isNotEmpty() && question.type != QuestionType.ESSAY) {
            Spacer(Modifier.height(18.dp))
            question.options.forEach { option ->
                val highlighted = showAnswer && normalizeOptionLabel(option.label) in correctLabels
                FlashcardOptionRow(
                    option = option,
                    highlighted = highlighted,
                    fontScale = fontScale,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        AnimatedVisibility(
            visible = showAnswer,
            enter = fadeIn(tween(180)) + expandVertically(tween(180)),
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
                            Text(
                                text = explanation,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
