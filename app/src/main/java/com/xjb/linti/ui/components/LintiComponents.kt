package com.xjb.linti.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiCorners
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiHeaderScroll
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalUnconsumedTopInset

@Composable
fun LintiPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    titleColor: Color = Color.Unspecified,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    val collapsed = LocalLintiHeaderScroll.current?.collapsed == true
    val unconsumedTopInset = LocalUnconsumedTopInset.current
    AnimatedContent(
        targetState = collapsed,
        modifier = modifier.fillMaxWidth().padding(top = unconsumedTopInset),
        transitionSpec = { fadeIn(tween(LintiMotion.TransitionMillis)) togetherWith fadeOut(tween(LintiMotion.TransitionMillis)) },
        label = "page header",
    ) { compact ->
        if (compact) {
            LintiCompactHeader(title, onBack, modifier = Modifier.testTag("linti-header-compact"), titleColor = titleColor, actions = actions)
        } else {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
                if (onBack != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(palette.surface),
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = palette.textPrimary)
                        }
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                    }
                    Spacer(Modifier.height(14.dp))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (titleColor == Color.Unspecified) palette.textPrimary else titleColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (subtitle != null) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onBack == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
                    }
                }
            }
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingColor: Color = LocalLintiPalette.current.primary,
    onTrailingClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = LocalLintiPalette.current.textSecondary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = if (onTrailingClick != null) {
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onTrailingClick)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                } else {
                    Modifier
                },
            ) {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.labelMedium,
                    color = trailingColor,
                )
                if (onTrailingClick != null) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = trailingColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LintiCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalLintiPalette.current.surface,
    borderColor: Color = Color.Unspecified,
    shapeRadius: Dp = LintiCorners.card,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.PressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "card press",
    )
    val clickModifier = if (onClick != null && onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interaction, indication = ripple(), onClick = onClick,
            onLongClick = onLongClick, onLongClickLabel = "更多操作",
        )
    } else if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
    } else {
        Modifier
    }
    val shape = RoundedCornerShape(shapeRadius)
    val isHero = containerColor == palette.heroContainer
    val resolvedBorder = when {
        borderColor == Color.Transparent -> null
        borderColor != Color.Unspecified -> BorderStroke(LintiBorders.hairline, borderColor)
        isHero -> BorderStroke(LintiBorders.hairline, palette.onHeroContainer.copy(alpha = 0.14f))
        else -> BorderStroke(LintiBorders.hairline, palette.line)
    }
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .then(clickModifier),
        color = containerColor,
        shape = shape,
        border = resolvedBorder,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(Modifier.padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.sm)) {
            content()
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalLintiPalette.current.primary,
    background: Color = LocalLintiPalette.current.primaryPale,
) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(background)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

data class MetricItem(
    val value: String,
    val label: String,
    val valueColor: Color = Color.Unspecified,
)

@Composable
fun MetricStrip(
    items: List<MetricItem>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    LintiCard(modifier = modifier, shapeRadius = LintiCorners.card) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = item.value,
                        style = MaterialTheme.typography.titleLarge,
                        color = if (item.valueColor == Color.Unspecified) {
                            palette.textPrimary
                        } else {
                            item.valueColor
                        },
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                }
                if (index != items.lastIndex) {
                    Box(
                        Modifier
                            .width(LintiBorders.hairline)
                            .height(30.dp)
                            .background(palette.line),
                    )
                }
            }
        }
    }
}

@Composable
fun PrimaryActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.ButtonPressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "button press",
    )
    Button(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(LintiRadius.md),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        contentPadding = contentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.primary,
            contentColor = palette.onPrimary,
            disabledContainerColor = lerp(palette.background, palette.line, 0.55f),
            disabledContentColor = palette.textTertiary,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val DefaultOutlinedActionPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
private val CompactOutlinedActionPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

@Composable
fun OutlinedActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = DefaultOutlinedActionPadding,
    compact: Boolean = false,
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.ButtonPressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "button press",
    )
    val resolvedPadding = if (compact && contentPadding === DefaultOutlinedActionPadding) {
        CompactOutlinedActionPadding
    } else {
        contentPadding
    }
    OutlinedButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = if (compact) 48.dp else 50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(LintiRadius.md),
        border = BorderStroke(
            width = LintiBorders.hairline,
            color = if (enabled) {
                palette.line
            } else {
                palette.line.copy(alpha = 0.55f)
            },
        ),
        contentPadding = resolvedPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = palette.textPrimary,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = palette.textTertiary,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
            Spacer(Modifier.width(if (compact) 5.dp else 6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun DangerActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.ButtonPressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "danger button press",
    )
    Button(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(LintiRadius.md),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        contentPadding = contentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.error,
            contentColor = palette.onError,
            disabledContainerColor = lerp(palette.background, palette.line, 0.55f),
            disabledContentColor = palette.textTertiary,
        ),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FeatureTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
    iconColor: Color = LocalLintiPalette.current.textSecondary,
    iconBackground: Color = LocalLintiPalette.current.background,
    badge: String? = null,
    badgeColor: Color = LocalLintiPalette.current.error,
    badgeBackground: Color = LocalLintiPalette.current.errorSoft,
    contentDesc: String? = null,
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.PressScale else 1f,
        tween(LintiMotion.PressMillis),
        label = "tile press",
    )
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(LintiRadius.lg))
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDesc ?: label
                role = Role.Button
            }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(LintiRadius.lg))
                    .background(iconBackground)
                    .align(Alignment.Center),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
            }
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(CircleShape)
                        .background(badgeBackground)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (caption != null) {
            Text(
                text = caption,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LintiSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = palette.textTertiary) },
        leadingIcon = {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(20.dp))
        },
        singleLine = true,
        shape = RoundedCornerShape(LintiRadius.md),
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = palette.primary,
            unfocusedBorderColor = palette.line,
            focusedContainerColor = palette.surface,
            unfocusedContainerColor = palette.surfaceLow,
            focusedTextColor = palette.textPrimary,
            unfocusedTextColor = palette.textPrimary,
            cursorColor = palette.primary,
        ),
    )
}

@Composable
fun SimpleProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    trackColor: Color = LocalLintiPalette.current.surfaceHigh,
    progressColor: Color = LocalLintiPalette.current.primary,
    height: Dp = 7.dp,
    progressDescription: String? = null,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(LintiMotion.EmphasisMillis, easing = LintiMotion.EaseOut),
        label = "progress",
    )
    val semanticsModifier = if (progressDescription != null) {
        Modifier.semantics { contentDescription = progressDescription }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
            .then(semanticsModifier),
    ) {
        if (animatedProgress > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(animatedProgress)
                    .height(height)
                    .clip(CircleShape)
                    .background(progressColor),
            )
        }
    }
}

@Composable
fun LintiProgressRing(
    progress: Float,
    centerText: String,
    modifier: Modifier = Modifier,
    centerSubtext: String? = null,
    size: Dp = 84.dp,
    strokeWidth: Dp = 7.dp,
    trackColor: Color = LocalLintiPalette.current.surfaceHigh,
    progressColor: Color = LocalLintiPalette.current.primary,
    centerTextColor: Color = LocalLintiPalette.current.textPrimary,
    centerSubtextColor: Color = LocalLintiPalette.current.textSecondary,
    progressDescription: String? = null,
    animateOnEnter: Boolean = false,
) {
    var entered by remember { mutableStateOf(!animateOnEnter) }
    LaunchedEffect(Unit) {
        if (!entered) entered = true
    }
    val animatedProgress by animateFloatAsState(
        targetValue = if (entered) progress.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(
            durationMillis = if (animateOnEnter) LintiMotion.ScoreRollMillis else LintiMotion.EmphasisMillis,
            easing = LintiMotion.EaseOut,
        ),
        label = "progress ring",
    )
    val semanticsModifier = if (progressDescription != null) {
        Modifier.semantics(mergeDescendants = true) { contentDescription = progressDescription }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(size)
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            val topLeft = Offset(inset, inset)
            val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = stroke,
            )
            if (animatedProgress > 0f) {
                drawArc(
                    color = progressColor,
                    startAngle = -90f,
                    sweepAngle = maxOf(animatedProgress * 360f, 0.5f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = stroke,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = strokeWidth + 4.dp),
        ) {
            Text(
                text = centerText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = centerTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (centerSubtext != null) {
                Text(
                    text = centerSubtext,
                    style = MaterialTheme.typography.labelSmall,
                    color = centerSubtextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun LintiPulseSkeleton(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = LintiRadius.md,
) {
    val palette = LocalLintiPalette.current
    val transition = rememberInfiniteTransition(label = "skeleton-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LintiMotion.EaseOut),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton-alpha",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .drawBehind {
                drawRect(color = palette.surfaceHigh, alpha = alpha)
            },
    )
}

@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = LintiSpacing.md, vertical = LintiSpacing.lg),
    action: (@Composable () -> Unit)? = null,
    icon: ImageVector? = Icons.Outlined.Inbox,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(LintiRadius.lg))
                    .background(palette.surfaceContainer)
                    .border(LintiBorders.hairline, palette.line, RoundedCornerShape(LintiRadius.lg)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(LintiSpacing.sm))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = palette.textPrimary,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            Spacer(Modifier.height(LintiSpacing.xxs))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                textAlign = TextAlign.Center,
            )
        }
        if (primaryActionLabel != null || secondaryActionLabel != null) {
            Spacer(Modifier.height(LintiSpacing.sm))
            Row(
                horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(LintiRadius.md),
                        border = BorderStroke(LintiBorders.hairline, palette.line),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = palette.textPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = secondaryActionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (primaryActionLabel != null && onPrimaryAction != null) {
                    Button(
                        onClick = onPrimaryAction,
                        shape = RoundedCornerShape(LintiRadius.md),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 0.dp,
                            pressedElevation = 0.dp,
                            focusedElevation = 0.dp,
                            hoveredElevation = 0.dp,
                            disabledElevation = 0.dp,
                        ),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primary,
                            contentColor = palette.onPrimary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = primaryActionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else if (action != null) {
            Spacer(Modifier.height(LintiSpacing.sm))
            action()
        }
    }
}

@Composable
fun LintiKeycap(
    keys: List<String>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val dark = palette.background.luminance() < 0.25f
    val keycapColor = if (dark) palette.surfaceHigh else palette.surfaceContainer
    val borderColor = if (dark) palette.hairlineStrong.copy(alpha = 0.85f) else palette.line
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(LintiSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        keys.forEach { key ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(LintiRadius.xs))
                    .background(keycapColor)
                    .border(LintiBorders.hairline, borderColor, RoundedCornerShape(LintiRadius.xs))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = key,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.sp,
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun WarningNote(
    message: String,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    Text(
        text = message,
        style = MaterialTheme.typography.labelSmall,
        color = palette.warning,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LintiRadius.md))
            .background(palette.warningSoft)
            .border(LintiBorders.hairline, palette.warning.copy(alpha = 0.35f), RoundedCornerShape(LintiRadius.md))
            .padding(horizontal = LintiSpacing.sm, vertical = LintiSpacing.xs),
    )
}

@Composable
fun ThinDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(LintiBorders.hairline)
            .background(LocalLintiPalette.current.line.copy(alpha = 0.6f)),
    )
}

@Composable
fun LintiMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.PressScale else 1f,
        tween(LintiMotion.PressMillis),
        label = "menu row press",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(LintiRadius.lg))
            .clickable(interactionSource = interaction, indication = ripple(), onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(LintiRadius.md))
                .background(palette.primaryPale),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = palette.primary,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(LintiSpacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = palette.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 36dp 轨道与 30dp 滑块独立绘制，点击目标至少 48dp 高。 */
@Composable
internal fun LintiSegmentPair(
    first: String,
    second: String,
    secondSelected: Boolean,
    modifier: Modifier = Modifier,
    firstTag: String? = null,
    secondTag: String? = null,
    onSelect: (Boolean) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val dark = palette.background.luminance() < 0.25f
    val activeBg = if (dark) palette.primary else palette.heroContainer
    val activeFg = if (dark) palette.onPrimary else palette.onHeroContainer
    val slide by animateFloatAsState(
        if (secondSelected) 1f else 0f, tween(160, easing = LintiMotion.EaseOut), label = "segment-slide",
    )
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val trackHeight = maxOf(36.dp, 22.dp * LocalDensity.current.fontScale + 10.dp)
    Box(modifier.selectableGroup(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(trackHeight).clip(CircleShape)
                .background(palette.surfaceContainer).padding(3.dp),
        ) {
            Box(
                Modifier.fillMaxWidth(0.5f).fillMaxHeight()
                    .graphicsLayer { translationX = direction * size.width * slide }
                    .background(activeBg, CircleShape),
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            repeat(2) { index ->
                val right = index == 1
                val selected = secondSelected == right
                val tag = if (right) secondTag else firstTag
                val ink by animateColorAsState(
                    if (selected) activeFg else palette.textSecondary, tween(LintiMotion.QuickMillis),
                    label = "segment-ink",
                )
                Box(
                    Modifier.weight(1f).heightIn(min = maxOf(48.dp, trackHeight))
                        .clip(CircleShape)
                        .selectable(selected, role = Role.Tab, onClick = { onSelect(right) })
                        .then(if (tag == null) Modifier else Modifier.testTag(tag)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (right) second else first, style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun LintiFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val selectedBg = if (isDark) palette.primarySoft else palette.heroContainer
    val selectedFg = if (isDark) palette.primary else palette.onHeroContainer
    val resolvedIcon = leadingIcon ?: if (selected) Icons.Outlined.Check else null
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = CircleShape,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) },
        leadingIcon = if (resolvedIcon != null) {
            { Icon(resolvedIcon, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else null,
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            borderColor = palette.line,
            selectedBorderColor = Color.Transparent,
            borderWidth = LintiBorders.hairline,
            selectedBorderWidth = 0.dp,
        ),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surface,
            labelColor = palette.textSecondary,
            selectedContainerColor = selectedBg,
            selectedLabelColor = selectedFg,
            selectedLeadingIconColor = selectedFg,
        ),
    )
}

@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(LintiRadius.lg))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onPrimary,
                checkedTrackColor = palette.primary,
                uncheckedThumbColor = palette.surfaceLowest,
                uncheckedTrackColor = palette.surfaceHigh,
                uncheckedBorderColor = palette.line,
            ),
        )
    }
}
