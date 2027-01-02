package com.xjb.linti.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLiquidGlassLevel
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.lintiGlass
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal data class BottomDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

internal val topLevelDestinations = listOf(
    BottomDestination(Routes.Home, "学习", Icons.Filled.AutoStories, Icons.Outlined.AutoStories),
    BottomDestination(Routes.Banks, "题库", Icons.AutoMirrored.Filled.LibraryBooks, Icons.AutoMirrored.Outlined.LibraryBooks),
    BottomDestination(Routes.Settings, "我的", Icons.Filled.Person, Icons.Outlined.Person),
)

@Composable
fun LintiBottomBar(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    style: BottomBarStyle = BottomBarStyle.FLOATING,
    filledIcons: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val selectedIndex = topLevelDestinations.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
    when (style) {
        BottomBarStyle.FLOATING -> FloatingBottomBar(selectedIndex, onNavigate, filledIcons, modifier)
        BottomBarStyle.FIXED -> FixedBottomBar(selectedIndex, onNavigate, filledIcons, modifier)
    }
}

@Composable
private fun FloatingBottomBar(
    selectedIndex: Int,
    onNavigate: (String) -> Unit,
    filledIcons: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val glassLevel = LocalLiquidGlassLevel.current
    val indicatorColor by animateColorAsState(
        targetValue = if (isDark) palette.primarySoft else palette.heroContainer,
        animationSpec = tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "floating-nav-pill-color",
    )
    val specularTop = if (isDark) palette.primary.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.18f)
    val specularBottom = if (isDark) palette.primary.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.02f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .heightIn(min = 60.dp)
                .shadow(elevation = if (isDark) 10.dp else 8.dp, shape = CircleShape, clip = false)
                .lintiGlass(
                    shape = CircleShape,
                    level = glassLevel,
                    palette = palette,
                    isDark = isDark,
                ),
        ) {
            ElasticBottomBarTrack(
                selectedIndex = selectedIndex,
                onNavigate = onNavigate,
                filledIcons = filledIcons,
                indicatorColor = indicatorColor,
                specularTop = specularTop,
                specularBottom = specularBottom,
                activeContentColor = if (isDark) palette.primary else palette.onHeroContainer,
                tabShape = CircleShape,
                isPillIndicator = true,
                indicatorCornerRadius = 999.dp,
                indicatorHorizontalInset = 0.dp,
                tabMinHeight = 50.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(5.dp),
            )
        }
    }
}

@Composable
private fun FixedBottomBar(
    selectedIndex: Int,
    onNavigate: (String) -> Unit,
    filledIcons: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val isDark = palette.background.luminance() < 0.25f
    val indicatorColor by animateColorAsState(
        targetValue = if (isDark) palette.primarySoft else palette.primaryPale,
        animationSpec = tween(LintiMotion.TransitionMillis, easing = LintiMotion.EaseOut),
        label = "fixed-nav-pill-color",
    )
    val specularTop = palette.primary.copy(alpha = if (isDark) 0.28f else 0.14f)
    val specularBottom = palette.primary.copy(alpha = 0.02f)

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = palette.surface.copy(alpha = if (isDark) 0.98f else 0.99f),
        tonalElevation = 0.dp,
        shadowElevation = if (isDark) 8.dp else 6.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(palette.line.copy(alpha = 0.8f)),
            )
            ElasticBottomBarTrack(
                selectedIndex = selectedIndex,
                onNavigate = onNavigate,
                filledIcons = filledIcons,
                indicatorColor = indicatorColor,
                specularTop = specularTop,
                specularBottom = specularBottom,
                activeContentColor = palette.primary,
                tabShape = RoundedCornerShape(18.dp),
                isPillIndicator = false,
                indicatorCornerRadius = 18.dp,
                indicatorHorizontalInset = 3.dp,
                tabMinHeight = 52.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 丝滑液态弹性 TabBar 轨道：
 * 1. 双边缘独立弹簧（前进边快、拖尾边略慢）形成自然的果冻液态拉伸与收束，支持随时打断并保留物理速度；
 * 2. 拉伸期伴随轻微体积守恒压扁（squash & stretch）与顶部镜面高光，全程在 Draw 阶段渲染零重排；
 * 3. 文字与图标颜色按胶囊实时重叠度 lerp 插值，彻底消除切换过程中“白字撞白底/黑字撞黑胶囊”的闪烁；
 * 4. 支持按住底栏横向跟手拖动切页（带边界橡皮筋阻尼与跨格轻触觉反馈）。
 */
@Composable
private fun ElasticBottomBarTrack(
    selectedIndex: Int,
    onNavigate: (String) -> Unit,
    filledIcons: Boolean,
    indicatorColor: Color,
    specularTop: Color,
    specularBottom: Color,
    activeContentColor: Color,
    tabShape: Shape,
    isPillIndicator: Boolean,
    indicatorCornerRadius: Dp,
    indicatorHorizontalInset: Dp,
    tabMinHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val count = topLevelDestinations.size
    val countF = count.toFloat()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnNavigate by rememberUpdatedState(onNavigate)

    val leftEdge = remember { Animatable(selectedIndex.toFloat()) }
    val rightEdge = remember { Animatable((selectedIndex + 1).toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var rawDragPos by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var lastHapticIndex by remember { mutableIntStateOf(selectedIndex) }

    val dragScale by animateFloatAsState(
        targetValue = if (isDragging) 1.035f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "nav-pill-drag-scale",
    )

    // 切换目标 Tab 时，用双弹簧相位差产生丝滑果冻拉伸效果
    LaunchedEffect(selectedIndex) {
        if (isDragging) return@LaunchedEffect
        val targetLeft = selectedIndex.toFloat()
        val targetRight = (selectedIndex + 1).toFloat()
        val currentCenter = (leftEdge.value + rightEdge.value) * 0.5f
        val targetCenter = selectedIndex + 0.5f
        val movingRight = targetCenter >= currentCenter

        val leadingSpec = spring<Float>(
            dampingRatio = 0.72f,
            stiffness = 380f,
        )
        val trailingSpec = spring<Float>(
            dampingRatio = 0.78f,
            stiffness = 210f,
        )

        if (movingRight) {
            launch { rightEdge.animateTo(targetRight, animationSpec = leadingSpec) }
            launch { leftEdge.animateTo(targetLeft, animationSpec = trailingSpec) }
        } else {
            launch { leftEdge.animateTo(targetLeft, animationSpec = leadingSpec) }
            launch { rightEdge.animateTo(targetRight, animationSpec = trailingSpec) }
        }
    }

    Box(
        modifier = modifier
            .pointerInput(count) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        rawDragPos = ((leftEdge.value + rightEdge.value) * 0.5f - 0.5f)
                            .coerceIn(0f, countF - 1f)
                        lastHapticIndex = rawDragPos.roundToInt().coerceIn(0, count - 1)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        val segmentWidthPx = size.width / countF
                        if (segmentWidthPx <= 0f) return@detectHorizontalDragGestures
                        change.consume()
                        val deltaIndex = dragAmount / segmentWidthPx
                        rawDragPos += deltaIndex
                        val dampedPos = applyRubberBand(rawDragPos, 0f, countF - 1f)
                        val velocityStretch = (deltaIndex * 0.9f).coerceIn(-0.16f, 0.16f)
                        val newLeft = (dampedPos + if (velocityStretch < 0f) velocityStretch else 0f)
                            .coerceIn(-0.08f, countF - 0.92f)
                        val newRight = (dampedPos + 1f + if (velocityStretch > 0f) velocityStretch else 0f)
                            .coerceIn(0.92f, countF + 0.08f)

                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            leftEdge.snapTo(newLeft)
                            rightEdge.snapTo(newRight)
                        }

                        val hoveredIndex = rawDragPos.roundToInt().coerceIn(0, count - 1)
                        if (hoveredIndex != lastHapticIndex) {
                            lastHapticIndex = hoveredIndex
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDragEnd = {
                        val targetIndex = rawDragPos.roundToInt().coerceIn(0, count - 1)
                        isDragging = false
                        val settleSpec = spring<Float>(dampingRatio = 0.72f, stiffness = 360f)
                        scope.launch { leftEdge.animateTo(targetIndex.toFloat(), settleSpec) }
                        scope.launch { rightEdge.animateTo((targetIndex + 1).toFloat(), settleSpec) }
                        if (targetIndex != currentSelectedIndex) {
                            currentOnNavigate(topLevelDestinations[targetIndex].route)
                        }
                    },
                    onDragCancel = {
                        val fallbackIndex = currentSelectedIndex
                        isDragging = false
                        val settleSpec = spring<Float>(dampingRatio = 0.75f, stiffness = 360f)
                        scope.launch { leftEdge.animateTo(fallbackIndex.toFloat(), settleSpec) }
                        scope.launch { rightEdge.animateTo((fallbackIndex + 1).toFloat(), settleSpec) }
                    },
                )
            }
            .drawBehind {
                if (size.width <= 0f || size.height <= 0f) return@drawBehind
                val safeLeft = leftEdge.value.coerceIn(0f, countF - 0.25f)
                val safeRight = rightEdge.value.coerceIn(safeLeft + 0.25f, countF)
                val segW = size.width / countF
                val insetPx = indicatorHorizontalInset.toPx()

                val stretch = ((safeRight - safeLeft) - 1f).coerceAtLeast(0f)
                val dragExpandPx = ((dragScale - 1f) * 42.dp.toPx()).coerceAtLeast(0f)
                val leftPx = (safeLeft * segW + insetPx - dragExpandPx * 0.6f).coerceAtLeast(-2.dp.toPx())
                val rightPx = (safeRight * segW - insetPx + dragExpandPx * 0.6f).coerceAtMost(size.width + 2.dp.toPx())
                val widthPx = (rightPx - leftPx).coerceAtLeast(0f)

                val squashY = (1f - (stretch * 0.065f).coerceAtMost(0.085f)) * dragScale
                val heightPx = (size.height * squashY).coerceAtMost(size.height + 3.dp.toPx())
                val topPx = (size.height - heightPx) * 0.5f

                val radiusPx = if (isPillIndicator) {
                    heightPx * 0.5f
                } else {
                    indicatorCornerRadius.toPx().coerceAtMost(heightPx * 0.5f)
                }
                val cornerRadius = CornerRadius(radiusPx, radiusPx)
                val pillTopLeft = Offset(leftPx, topPx)
                val pillSize = Size(widthPx, heightPx)

                // 液态胶囊主体
                drawRoundRect(
                    color = indicatorColor,
                    topLeft = pillTopLeft,
                    size = pillSize,
                    cornerRadius = cornerRadius,
                )

                // 顶部柔和镜面高光内描边
                val strokePx = 0.75.dp.toPx()
                val halfStroke = strokePx * 0.5f
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(specularTop, specularBottom),
                        startY = topPx,
                        endY = topPx + heightPx,
                    ),
                    topLeft = Offset(leftPx + halfStroke, topPx + halfStroke),
                    size = Size(
                        (widthPx - strokePx).coerceAtLeast(0f),
                        (heightPx - strokePx).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius(
                        (radiusPx - halfStroke).coerceAtLeast(0f),
                        (radiusPx - halfStroke).coerceAtLeast(0f),
                    ),
                    style = Stroke(width = strokePx),
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = tabMinHeight)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            topLevelDestinations.forEachIndexed { index, destination ->
                BottomBarTab(
                    destination = destination,
                    index = index,
                    count = countF,
                    leftEdgeProvider = { leftEdge.value },
                    rightEdgeProvider = { rightEdge.value },
                    isSelected = index == selectedIndex,
                    filledIcons = filledIcons,
                    activeContentColor = activeContentColor,
                    shape = tabShape,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = tabMinHeight),
                    onNavigate = onNavigate,
                )
            }
        }
    }
}

/**
 * 边界橡皮筋阻尼，拖动超出两端时提供顺滑阻力而非生硬截断。
 */
private fun applyRubberBand(value: Float, min: Float, max: Float): Float {
    return when {
        value < min -> {
            val delta = min - value
            min - (delta / (1f + delta * 3.5f)) * 0.14f
        }
        value > max -> {
            val delta = value - max
            max + (delta / (1f + delta * 3.5f)) * 0.14f
        }
        else -> value
    }
}

@Composable
private fun BottomBarTab(
    destination: BottomDestination,
    index: Int,
    count: Float,
    leftEdgeProvider: () -> Float,
    rightEdgeProvider: () -> Float,
    isSelected: Boolean,
    filledIcons: Boolean,
    activeContentColor: Color,
    shape: Shape,
    modifier: Modifier,
    onNavigate: (String) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "nav-tab-press-scale",
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) LintiMotion.PressAlpha else 1f,
        animationSpec = tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "nav-tab-press-alpha",
    )
    val overlap by remember(index, count) {
        derivedStateOf {
            val left = leftEdgeProvider().coerceIn(0f, count)
            val right = rightEdgeProvider().coerceIn(0f, count)
            (minOf(right, index + 1f) - maxOf(left, index.toFloat())).coerceIn(0f, 1f)
        }
    }

    // 切换选中时图标触发细腻弹簧微弹跳（首次进入不弹）
    val iconPopScale = remember { Animatable(1f) }
    var hasInitialized by remember { mutableStateOf(false) }
    LaunchedEffect(isSelected) {
        if (!hasInitialized) {
            hasInitialized = true
            return@LaunchedEffect
        }
        if (isSelected) {
            iconPopScale.snapTo(0.84f)
            iconPopScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.50f,
                    stiffness = 440f,
                ),
            )
        } else if (abs(iconPopScale.value - 1f) > 0.005f) {
            iconPopScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    // 颜色与图标形态完全跟随胶囊实时覆盖度，消除白字撞白底闪烁
    val contentColor = lerp(palette.textSecondary, activeContentColor, overlap)
    val showFilledIcon = filledIcons || overlap >= 0.5f

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = pressAlpha
            }
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = {
                    if (!isSelected) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    onNavigate(destination.route)
                },
            )
            .semantics(mergeDescendants = true) {
                selected = isSelected
            }
            .testTag("bottom-nav-${destination.route}"),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (showFilledIcon) destination.selectedIcon else destination.unselectedIcon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier
                .size(19.dp)
                .graphicsLayer {
                    val s = iconPopScale.value * (1f + overlap * 0.04f)
                    scaleX = s
                    scaleY = s
                },
        )
        Text(
            text = destination.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (overlap >= 0.5f) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
