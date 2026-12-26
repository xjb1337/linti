package com.xjb.linti.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.bestOnColor

enum class LintiChoiceCardStyle {
    Standard,
    Quiz,
}

enum class LintiChoiceResult {
    None,
    CorrectSelected,
    WrongSelected,
    MissedCorrect,
    Reference,
}

internal fun defaultLintiChoiceResult(
    selected: Boolean,
    reveal: Boolean,
    correct: Boolean,
): LintiChoiceResult = when {
    reveal && selected && correct -> LintiChoiceResult.CorrectSelected
    reveal && selected -> LintiChoiceResult.WrongSelected
    reveal && correct -> LintiChoiceResult.Reference
    else -> LintiChoiceResult.None
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LintiChoiceCard(
    label: String,
    text: String,
    selected: Boolean,
    multiSelect: Boolean,
    reveal: Boolean,
    correct: Boolean,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    modifier: Modifier = Modifier,
    eliminated: Boolean = false,
    canEliminate: Boolean = false,
    onToggleEliminate: (() -> Unit)? = null,
    shakeOnWrong: Boolean = false,
    style: LintiChoiceCardStyle = LintiChoiceCardStyle.Standard,
    result: LintiChoiceResult = defaultLintiChoiceResult(selected, reveal, correct),
    onClick: () -> Unit,
) {
    val p = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val isQuizStyle = style == LintiChoiceCardStyle.Quiz
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.PressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "choice press",
    )
    val isEliminatedVisual = eliminated && !reveal
    val contentAlpha by animateFloatAsState(
        targetValue = if (isEliminatedVisual) 0.85f else 1f,
        animationSpec = tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice alpha",
    )
    val isWrongRevealed = result == LintiChoiceResult.WrongSelected
    var wasWrongRevealed by remember { mutableStateOf(isWrongRevealed) }
    val shakeOffset = remember { Animatable(0f) }
    LaunchedEffect(isWrongRevealed, shakeOnWrong) {
        if (shakeOnWrong && isWrongRevealed && !wasWrongRevealed) {
            for (target in listOf(7f, -6f, 4f, -2f, 0f)) {
                shakeOffset.animateTo(target, tween(45))
            }
        } else if (!isWrongRevealed) {
            shakeOffset.snapTo(0f)
        }
        wasWrongRevealed = isWrongRevealed
    }

    val highlighted = selected || result != LintiChoiceResult.None
    val targetBg = if (isQuizStyle) {
        when {
            result == LintiChoiceResult.WrongSelected -> p.errorSoft
            result == LintiChoiceResult.CorrectSelected -> p.successSoft
            result == LintiChoiceResult.MissedCorrect -> p.successSoft.copy(alpha = 0.55f)
            result == LintiChoiceResult.Reference -> p.successSoft.copy(alpha = 0.7f)
            selected -> p.primarySoft
            isEliminatedVisual -> Color.Transparent
            else -> Color.Transparent
        }
    } else {
        when {
            result == LintiChoiceResult.CorrectSelected || result == LintiChoiceResult.Reference -> p.successSoft
            result == LintiChoiceResult.MissedCorrect -> p.successSoft.copy(alpha = 0.65f)
            result == LintiChoiceResult.WrongSelected -> p.errorSoft
            selected -> p.primarySoft
            isEliminatedVisual -> p.surfaceContainer.copy(alpha = 0.7f)
            else -> p.surface
        }
    }
    val targetBorder = when {
        result == LintiChoiceResult.CorrectSelected || result == LintiChoiceResult.Reference ->
            p.success.copy(alpha = 0.72f)
        result == LintiChoiceResult.MissedCorrect -> p.success.copy(alpha = 0.72f)
        result == LintiChoiceResult.WrongSelected -> p.error.copy(alpha = 0.72f)
        selected -> p.primary.copy(alpha = 0.8f)
        else -> p.line.copy(alpha = 0.42f)
    }
    val ink = when {
        result == LintiChoiceResult.CorrectSelected ||
            result == LintiChoiceResult.MissedCorrect ||
            result == LintiChoiceResult.Reference -> p.success
        result == LintiChoiceResult.WrongSelected -> p.error
        selected -> p.primary
        else -> p.textSecondary
    }
    val bg by animateColorAsState(
        targetBg,
        tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice bg",
    )
    val border by animateColorAsState(
        targetBorder,
        tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice border",
    )
    val targetBadgeBg = if (isQuizStyle) {
        when {
            result == LintiChoiceResult.CorrectSelected -> p.success
            result == LintiChoiceResult.WrongSelected -> p.error
            result == LintiChoiceResult.MissedCorrect || result == LintiChoiceResult.Reference -> Color.Transparent
            selected -> p.primary
            else -> p.surface
        }
    } else {
        if (highlighted) ink else p.surfaceContainer
    }
    val badgeBg by animateColorAsState(
        targetBadgeBg,
        tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice badge bg",
    )
    val effectiveRowBg = if (bg.alpha > 0.5f) bg else p.background
    val badgeText = if (targetBadgeBg == Color.Transparent && badgeBg.alpha < 0.25f) {
        ink
    } else {
        val visibleBadgeBg = if (badgeBg.alpha >= 0.99f) {
            badgeBg
        } else {
            lerp(effectiveRowBg, badgeBg, badgeBg.alpha)
        }
        bestOnColor(visibleBadgeBg)
    }
    val description = buildString {
        append(label); append("，"); append(text)
        when (result) {
            LintiChoiceResult.CorrectSelected -> append("，已选，正确")
            LintiChoiceResult.WrongSelected -> append("，已选，错选")
            LintiChoiceResult.MissedCorrect -> append("，漏选")
            LintiChoiceResult.Reference -> append("，正确")
            LintiChoiceResult.None -> if (selected) append("，已选")
        }
        if (isEliminatedVisual) append("，已排除")
    }
    val displayTextStyle = if (isEliminatedVisual) {
        textStyle.copy(textDecoration = TextDecoration.LineThrough)
    } else {
        textStyle
    }
    val shape = RoundedCornerShape(if (isQuizStyle) 8.dp else 18.dp)
    val handleTap = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val showEliminateAction = canEliminate && onToggleEliminate != null && !reveal
    val choiceModifier = if (showEliminateAction) {
        Modifier
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(),
                onClick = handleTap,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggleEliminate()
                },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = if (multiSelect) Role.Checkbox else Role.RadioButton
                if (multiSelect) {
                    this.toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                } else {
                    this.selected = selected
                }
                customActions = listOf(
                    CustomAccessibilityAction(
                        label = if (eliminated) "恢复选项 $label" else "排除选项 $label",
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggleEliminate()
                        true
                    },
                )
            }
    } else if (multiSelect) {
        Modifier
            .toggleable(
                value = selected,
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Checkbox,
                onValueChange = { handleTap() },
            )
            .semantics { contentDescription = description }
    } else {
        Modifier
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = ripple(),
                role = Role.RadioButton,
                onClick = handleTap,
            )
            .semantics { contentDescription = description }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationX = shakeOffset.value
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = if (isQuizStyle) 56.dp else 60.dp)
            .clip(shape)
            .background(bg)
            .then(
                if (isQuizStyle) {
                    Modifier
                } else {
                    Modifier.border(
                        width = if (highlighted) LintiBorders.selected else LintiBorders.hairline,
                        color = border,
                        shape = shape,
                    )
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .then(choiceModifier)
                .graphicsLayer { alpha = contentAlpha }
                .padding(
                    start = if (isQuizStyle) 8.dp else 16.dp,
                    end = if (isQuizStyle) 6.dp else if (showEliminateAction) 4.dp else 16.dp,
                    top = if (isQuizStyle) 12.dp else 14.dp,
                    bottom = if (isQuizStyle) 12.dp else 14.dp,
                ),
            verticalAlignment = if (isQuizStyle) Alignment.Top else Alignment.CenterVertically,
        ) {
            val badgeShape = if (multiSelect) RoundedCornerShape(if (isQuizStyle) 6.dp else 10.dp) else CircleShape
            val badgeOutline = isQuizStyle && (
                result == LintiChoiceResult.MissedCorrect ||
                    result == LintiChoiceResult.Reference ||
                    (!highlighted && !isEliminatedVisual)
                )
            Box(
                Modifier
                    .size(if (isQuizStyle) 30.dp else 32.dp)
                    .clip(badgeShape)
                    .then(
                        if (badgeOutline) {
                            Modifier.border(
                                width = LintiBorders.hairline,
                                color = if (result == LintiChoiceResult.MissedCorrect ||
                                    result == LintiChoiceResult.Reference
                                ) {
                                    p.success
                                } else {
                                    p.line.copy(alpha = 0.72f)
                                },
                                shape = badgeShape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = badgeText,
                )
            }
            Spacer(Modifier.width(if (isQuizStyle) 10.dp else 14.dp))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = displayTextStyle,
                color = when {
                    isEliminatedVisual -> p.textSecondary
                    isQuizStyle && result == LintiChoiceResult.WrongSelected -> p.error
                    isQuizStyle && result == LintiChoiceResult.CorrectSelected -> p.success
                    isQuizStyle && result == LintiChoiceResult.MissedCorrect -> p.success
                    else -> p.textPrimary
                },
            )
            if (!isQuizStyle) {
                AnimatedVisibility(
                    visible = highlighted,
                    enter = fadeIn(tween(LintiMotion.QuickMillis)) + scaleIn(
                        initialScale = 0.65f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                    ),
                    exit = fadeOut(tween(LintiMotion.QuickMillis)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(ink.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (result == LintiChoiceResult.WrongSelected) Icons.Outlined.Close else Icons.Outlined.Check,
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
        if (isQuizStyle) {
            Box(
                modifier = Modifier
                    .width(52.dp)
                    .heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    showEliminateAction -> IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleEliminate()
                        },
                    ) {
                        Icon(
                            imageVector = if (eliminated) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                            contentDescription = if (eliminated) "恢复选项 $label" else "排除选项 $label",
                            tint = if (eliminated) p.primary else p.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    result != LintiChoiceResult.None -> QuizChoiceResultLabel(result, ink)
                }
            }
        } else if (showEliminateAction) {
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleEliminate()
                },
            ) {
                Icon(
                    imageVector = if (eliminated) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                    contentDescription = if (eliminated) "恢复选项 $label" else "排除选项 $label",
                    tint = if (eliminated) p.primary else p.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun QuizChoiceResultLabel(
    result: LintiChoiceResult,
    tint: androidx.compose.ui.graphics.Color,
) {
    val label = when (result) {
        LintiChoiceResult.CorrectSelected -> "选对"
        LintiChoiceResult.WrongSelected -> "错选"
        LintiChoiceResult.MissedCorrect -> "漏选"
        LintiChoiceResult.Reference -> "正确"
        LintiChoiceResult.None -> return
    }
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
    ) {
        when (result) {
            LintiChoiceResult.CorrectSelected, LintiChoiceResult.Reference -> Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            LintiChoiceResult.WrongSelected -> Icon(
                Icons.Outlined.Close,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            LintiChoiceResult.MissedCorrect -> Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(10.dp)
                    .border(1.5.dp, tint, CircleShape),
            )
            LintiChoiceResult.None -> Unit
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 2,
        )
    }
}
