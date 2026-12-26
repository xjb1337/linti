package com.xjb.linti.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.HighlightColor
import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.HighlightSpans
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
fun HighlightableStemText(
    stem: String,
    spans: List<HighlightSpan>,
    style: TextStyle,
    onAddHighlight: (Int, Int, HighlightColor) -> Unit,
    onClearHighlights: () -> Unit,
    onClearSheetVisibilityChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    showToolbar: Boolean = true,
    highlightMode: Boolean? = null,
    onHighlightModeChange: ((Boolean) -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    var internalHighlightMode by remember { mutableStateOf(false) }
    val resolvedHighlightMode = highlightMode ?: internalHighlightMode
    val updateHighlightMode: (Boolean) -> Unit = { next ->
        if (highlightMode == null) internalHighlightMode = next
        onHighlightModeChange?.invoke(next)
    }
    var selectedColor by remember { mutableStateOf(HighlightColor.YELLOW) }
    var activeStart by remember { mutableStateOf<Int?>(null) }
    var activeEnd by remember { mutableStateOf<Int?>(null) }
    var showClearSheet by remember { mutableStateOf(false) }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    LaunchedEffect(showClearSheet) {
        onClearSheetVisibilityChange(showClearSheet)
    }
    LaunchedEffect(resolvedHighlightMode) {
        if (!resolvedHighlightMode) {
            activeStart = null
            activeEnd = null
        }
    }
    DisposableEffect(Unit) {
        onDispose { onClearSheetVisibilityChange(false) }
    }

    val safeSpans = remember(spans, stem.length) { HighlightSpans.trimToLength(spans, stem.length) }
    val previewSpan = remember(activeStart, activeEnd, stem.length, selectedColor) {
        val s = activeStart
        val e = activeEnd
        if (s != null && e != null && s != e) {
            HighlightSpan(minOf(s, e).coerceIn(0, stem.length), maxOf(s, e).coerceIn(0, stem.length), selectedColor)
        } else {
            null
        }
    }
    val annotated = remember(stem, safeSpans, previewSpan, palette) {
        val displaySpans = if (previewSpan != null) HighlightSpans.merge(safeSpans, previewSpan, stem.length) else safeSpans
        buildAnnotatedString {
            append(stem)
            displaySpans.forEach { span ->
                val bg = when (span.color) {
                    HighlightColor.YELLOW -> palette.warning.copy(alpha = 0.35f)
                    HighlightColor.GREEN -> palette.success.copy(alpha = 0.30f)
                    HighlightColor.BLUE -> palette.primary.copy(alpha = 0.25f)
                }
                addStyle(SpanStyle(background = bg), span.start, span.end)
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (showToolbar || resolvedHighlightMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (resolvedHighlightMode) {
                    Text(
                        text = "拖动标记重点",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.warning,
                        modifier = Modifier.weight(1f),
                    )
                    HighlightColor.entries.forEach { colorOption ->
                        val swatch = when (colorOption) {
                            HighlightColor.YELLOW -> palette.warning
                            HighlightColor.GREEN -> palette.success
                            HighlightColor.BLUE -> palette.primary
                        }
                        val chosen = selectedColor == colorOption
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { selectedColor = colorOption }
                                .semantics {
                                    contentDescription = "高亮颜色 ${colorOption.name}"
                                    role = Role.Button
                                }
                                .testTag("quiz-highlight-color-${colorOption.name.lowercase()}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (chosen) 20.dp else 14.dp)
                                    .clip(CircleShape)
                                    .background(swatch.copy(alpha = if (chosen) 0.9f else 0.45f)),
                            )
                        }
                    }
                }
                if (showToolbar) {
                    IconButton(
                        onClick = { updateHighlightMode(!resolvedHighlightMode) },
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = if (resolvedHighlightMode) "退出标重点模式" else "标重点"
                            }
                            .testTag("quiz-highlight-toggle"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BorderColor,
                            contentDescription = null,
                            tint = if (resolvedHighlightMode) palette.warning else palette.textSecondary,
                        )
                    }
                }
            }
        }
        val textModifier = if (resolvedHighlightMode) {
            Modifier
                .fillMaxWidth()
                .pointerInput(stem, selectedColor) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val idx = layoutResult?.getOffsetForPosition(offset) ?: return@detectDragGestures
                            activeStart = idx
                            activeEnd = idx
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val idx = layoutResult?.getOffsetForPosition(change.position) ?: return@detectDragGestures
                            activeEnd = idx
                        },
                        onDragEnd = {
                            val s = activeStart
                            val e = activeEnd
                            activeStart = null
                            activeEnd = null
                            if (s != null && e != null && s != e) {
                                onAddHighlight(minOf(s, e), maxOf(s, e), selectedColor)
                            }
                        },
                        onDragCancel = {
                            activeStart = null
                            activeEnd = null
                        },
                    )
                }
        } else {
            Modifier
                .fillMaxWidth()
                .pointerInput(safeSpans) {
                    detectTapGestures { offset ->
                        if (safeSpans.isEmpty()) return@detectTapGestures
                        val idx = layoutResult?.getOffsetForPosition(offset) ?: return@detectTapGestures
                        if (safeSpans.any { idx in it.start until it.end }) {
                            showClearSheet = true
                        }
                    }
                }
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            if (resolvedHighlightMode) {
                Text(
                    text = annotated,
                    style = style,
                    color = palette.textPrimary,
                    onTextLayout = { layoutResult = it },
                    modifier = textModifier.testTag("quiz-highlight-stem"),
                )
            } else {
                SelectionContainer {
                    Text(
                        text = annotated,
                        style = style,
                        color = palette.textPrimary,
                        onTextLayout = { layoutResult = it },
                        modifier = textModifier.testTag("quiz-highlight-stem"),
                    )
                }
            }
        }
    }

    if (showClearSheet) {
        LintiConfirmationSheet(
            title = "清除高亮？",
            message = "将清除本题题干上的所有划词标记。",
            confirmLabel = "清除高亮",
            onConfirm = {
                showClearSheet = false
                onClearHighlights()
            },
            onDismiss = { showClearSheet = false },
        )
    }
}
