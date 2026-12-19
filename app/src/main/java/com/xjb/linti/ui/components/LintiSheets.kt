package com.xjb.linti.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LintiCorners
import com.xjb.linti.ui.theme.LocalBackdropBlurController
import com.xjb.linti.ui.theme.LocalLiquidGlassLevel
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.lintiGlass

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LintiSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val palette = LocalLintiPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = RoundedCornerShape(topStart = LintiCorners.sheet, topEnd = LintiCorners.sheet)
    val glassLevel = LocalLiquidGlassLevel.current
    val isDark = palette.background.luminance() < 0.25f
    val backdropBlurController = LocalBackdropBlurController.current
    DisposableEffect(Unit) {
        backdropBlurController.acquire()
        onDispose { backdropBlurController.release() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = Color.Transparent,
        contentColor = palette.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.34f),
        dragHandle = null,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .lintiGlass(shape = sheetShape, level = glassLevel, palette = palette, isDark = isDark, useHaze = false),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(palette.line),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 26.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = onDismiss) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(palette.surfaceContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "关闭",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    content()
                }
            }
        }
    }
}

@Composable
fun <T> LintiChoiceSheet(
    title: String,
    values: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiSheet(title, onDismiss) {
        LintiCard(shapeRadius = LintiCorners.group, containerColor = palette.background) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                values.forEachIndexed { index, value ->
                    val isSelected = value == selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelect(value); onDismiss() },
                            )
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label(value),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) palette.primary else palette.textPrimary,
                        )
                        if (isSelected) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = "已选择",
                                tint = palette.primary,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                    if (index != values.lastIndex) {
                        ThinDivider()
                    }
                }
            }
        }
    }
}

@Composable
fun LintiConfirmationSheet(
    title: String,
    message: String?,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissLabel: String = "取消",
) {
    val palette = LocalLintiPalette.current
    LintiSheet(title, onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!message.isNullOrBlank()) {
                Text(message, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                Spacer(Modifier.height(4.dp))
            }
            if (danger) {
                Button(
                    onClick = onConfirm,
                    enabled = confirmEnabled,
                    shape = CircleShape,
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.error,
                        contentColor = palette.onPrimary,
                    ),
                ) {
                    Text(confirmLabel, style = MaterialTheme.typography.labelLarge)
                }
            } else {
                PrimaryActionButton(confirmLabel, onConfirm, Modifier.fillMaxWidth(), enabled = confirmEnabled)
            }
            OutlinedActionButton(dismissLabel, onDismiss, Modifier.fillMaxWidth())
        }
    }
}
