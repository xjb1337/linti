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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiPalette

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
    onClick: () -> Unit,
) {
    val p = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.PressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "choice press",
    )
    val isEliminatedVisual = eliminated && !reveal
    val contentAlpha by animateFloatAsState(
        targetValue = if (isEliminatedVisual) 0.48f else 1f,
        animationSpec = tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice alpha",
    )
    val isWrongRevealed = reveal && selected && !correct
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

    val highlighted = selected || (reveal && correct)
    val targetBg = when {
        reveal && correct -> p.successSoft
        reveal && selected -> p.errorSoft
        selected -> p.primarySoft
        isEliminatedVisual -> p.surfaceContainer.copy(alpha = 0.7f)
        else -> p.surface
    }
    val targetBorder = when {
        reveal && correct -> p.success.copy(alpha = 0.72f)
        reveal && selected -> p.error.copy(alpha = 0.72f)
        selected -> p.primary.copy(alpha = 0.8f)
        else -> p.line.copy(alpha = 0.42f)
    }
    val ink = when {
        reveal && correct -> p.success
        reveal && selected -> p.error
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
    val badgeBg by animateColorAsState(
        if (highlighted) ink else p.surfaceContainer,
        tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "choice badge bg",
    )
    val badgeText = if (highlighted) {
        if (ink.luminance() > 0.52f) Color(0xFF0B111A) else Color.White
    } else {
        p.textPrimary
    }
    val description = buildString {
        append(label); append("，"); append(text)
        if (reveal && correct) append("，正确选项") else if (reveal && selected) append("，错误选项")
        if (selected) append("，已选")
        if (isEliminatedVisual) append("，已排除")
    }
    val displayTextStyle = if (isEliminatedVisual) {
        textStyle.copy(textDecoration = TextDecoration.LineThrough)
    } else {
        textStyle
    }
    val shape = RoundedCornerShape(18.dp)
    val handleTap = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val showEliminateAction = canEliminate && onToggleEliminate != null && !reveal
    val choiceModifier = if (canEliminate && onToggleEliminate != null) {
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
                this.selected = selected
                if (showEliminateAction) {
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
            .graphicsLayer { translationX = shakeOffset.value }
            .scale(scale)
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(bg)
            .border(
                width = if (highlighted) LintiBorders.selected else LintiBorders.hairline,
                color = border,
                shape = shape,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .then(choiceModifier)
                .alpha(contentAlpha)
                .padding(
                    start = 16.dp,
                    end = if (showEliminateAction) 4.dp else 16.dp,
                    top = 14.dp,
                    bottom = 14.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(if (multiSelect) RoundedCornerShape(10.dp) else CircleShape)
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
            Spacer(Modifier.width(14.dp))
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = displayTextStyle,
                color = if (isEliminatedVisual) p.textSecondary else p.textPrimary,
            )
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
                            if (reveal && selected && !correct) Icons.Outlined.Close else Icons.Outlined.Check,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        if (showEliminateAction) {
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
