package com.xjb.linti.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiPalette

/**
 * Compact numeric stepper with an inline editable number field.
 * Allows temporary empty text while typing; on blur/IME Done/step tap, empty values
 * fall back to [min] and out-of-range values clamp to [min]..[max] via [onClamped].
 */
@Composable
fun EditableNumberStepper(
    value: Int,
    min: Int,
    max: Int,
    step: Int = 1,
    suffix: String = "",
    enabled: Boolean = true,
    active: Boolean = value > min,
    activeColor: Color? = null,
    onValueChange: (Int) -> Unit,
    onClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
    decrementDescription: String = "减少",
    incrementDescription: String = "增加",
    minusTag: String? = null,
    valueTag: String? = null,
    plusTag: String? = null,
    buttonSize: Dp = 26.dp,
    minValueWidth: Dp = 28.dp,
    maxValueWidth: Dp = 52.dp,
    framed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val effectiveActiveColor = activeColor ?: palette.primary
    val maxDigits = remember(max) { (max.toString().length + 1).coerceIn(2, 5) }

    var isFocused by remember { mutableStateOf(false) }
    var dirtyWhileFocused by remember { mutableStateOf(false) }
    var lastCommittedValue by remember { mutableIntStateOf(value) }
    var pendingClearFocus by remember { mutableStateOf(false) }
    var textState by remember { mutableStateOf(TextFieldValue(value.toString(), TextRange(value.toString().length))) }

    LaunchedEffect(value, isFocused) {
        val formatted = value.toString()
        if (value != lastCommittedValue) {
            lastCommittedValue = value
            dirtyWhileFocused = false
            if (textState.text != formatted) {
                textState = TextFieldValue(formatted, TextRange(formatted.length))
            }
        } else if (!isFocused && (dirtyWhileFocused || textState.text != formatted)) {
            dirtyWhileFocused = false
            textState = TextFieldValue(formatted, TextRange(formatted.length))
        }
    }

    LaunchedEffect(pendingClearFocus) {
        if (pendingClearFocus) {
            pendingClearFocus = false
            focusManager.clearFocus()
        }
    }

    fun commitText(raw: String, notifyClamp: Boolean): Int {
        val parsed = raw.toIntOrNull()
        val target = if (parsed == null) {
            min
        } else {
            val clamped = parsed.coerceIn(min, max)
            if (notifyClamp && clamped != parsed) {
                onClamped?.invoke(parsed, clamped)
            }
            clamped
        }
        val formatted = target.toString()
        dirtyWhileFocused = false
        lastCommittedValue = target
        textState = TextFieldValue(formatted, TextRange(formatted.length))
        if (target != value) {
            onValueChange(target)
        }
        return target
    }

    val currentEffective = textState.text.toIntOrNull() ?: value
    val canDecrement = enabled && currentEffective > min
    val canIncrement = enabled && currentEffective < max

    val containerModifier = if (framed) {
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(palette.background)
            .border(1.dp, palette.line, RoundedCornerShape(10.dp))
            .padding(horizontal = 2.dp)
    } else {
        modifier
    }

    Row(
        modifier = containerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        StepperIconButton(
            enabled = canDecrement,
            size = buttonSize,
            description = decrementDescription,
            tag = minusTag,
            onClick = {
                val base = commitText(textState.text, notifyClamp = false)
                val next = (base - step).coerceIn(min, max)
                lastCommittedValue = next
                dirtyWhileFocused = false
                textState = TextFieldValue(next.toString(), TextRange(next.toString().length))
                onValueChange(next)
            },
        ) {
            Icon(
                imageVector = Icons.Outlined.Remove,
                contentDescription = null,
                tint = if (canDecrement) palette.textPrimary else palette.textTertiary,
                modifier = Modifier.size(14.dp),
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .widthIn(min = minValueWidth, max = maxValueWidth + if (suffix.isNotEmpty()) 36.dp else 0.dp)
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (isFocused) palette.background else Color.Transparent)
                .then(
                    if (isFocused) {
                        Modifier.border(1.dp, effectiveActiveColor.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 3.dp, vertical = 2.dp),
        ) {
            val textStyle = (if (framed) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge).copy(
                fontWeight = if (active || isFocused) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    !enabled -> palette.textTertiary
                    active || isFocused -> if (framed) palette.textPrimary else effectiveActiveColor
                    else -> palette.textTertiary
                },
                textAlign = TextAlign.Center,
            )
            BasicTextField(
                value = textState,
                onValueChange = { next ->
                    val filtered = next.text.filter { it.isDigit() }.take(maxDigits)
                    val cursor = next.selection.end.coerceIn(0, filtered.length)
                    textState = TextFieldValue(filtered, TextRange(cursor))
                    val parsed = filtered.toIntOrNull()
                    if (parsed != null && parsed in min..max) {
                        dirtyWhileFocused = false
                        lastCommittedValue = parsed
                        if (parsed != value) {
                            onValueChange(parsed)
                        }
                    } else {
                        dirtyWhileFocused = true
                    }
                },
                enabled = enabled,
                singleLine = true,
                textStyle = textStyle,
                cursorBrush = SolidColor(effectiveActiveColor),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        commitText(textState.text, notifyClamp = true)
                        keyboardController?.hide()
                        pendingClearFocus = true
                    },
                ),
                modifier = Modifier
                    .widthIn(min = minValueWidth, max = maxValueWidth)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            isFocused = true
                            dirtyWhileFocused = false
                            if (textState.text.isNotEmpty()) {
                                textState = textState.copy(selection = TextRange(0, textState.text.length))
                            }
                        } else if (isFocused) {
                            isFocused = false
                            if (dirtyWhileFocused || textState.text != value.toString()) {
                                commitText(textState.text, notifyClamp = true)
                            }
                        }
                    }
                    .then(if (valueTag != null) Modifier.testTag(valueTag) else Modifier),
            )
            if (suffix.isNotEmpty()) {
                Text(
                    text = suffix,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        StepperIconButton(
            enabled = canIncrement,
            size = buttonSize,
            description = incrementDescription,
            tag = plusTag,
            onClick = {
                val base = commitText(textState.text, notifyClamp = false)
                val next = (base + step).coerceIn(min, max)
                lastCommittedValue = next
                dirtyWhileFocused = false
                textState = TextFieldValue(next.toString(), TextRange(next.toString().length))
                onValueChange(next)
            },
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null,
                tint = if (canIncrement) effectiveActiveColor else palette.textTertiary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun StepperIconButton(
    enabled: Boolean,
    size: Dp,
    description: String,
    tag: String?,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) LintiMotion.ButtonPressScale else 1f,
        animationSpec = tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "stepper press",
    )
    val touchSize = maxOf(size, 48.dp)
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(touchSize)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interaction,
                indication = ripple(bounded = false, radius = 20.dp),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = description }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(shape)
                .background(if (enabled) palette.background else palette.background.copy(alpha = 0.55f))
                .border(
                    0.75.dp,
                    if (enabled) palette.line.copy(alpha = 0.9f) else palette.line.copy(alpha = 0.4f),
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}
