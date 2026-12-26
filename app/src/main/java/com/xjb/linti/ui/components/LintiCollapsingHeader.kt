package com.xjb.linti.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.LiquidGlassLevel
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalHazeState
import com.xjb.linti.ui.theme.LocalLintiHeaderScroll
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.LocalLiquidGlassLevel
import com.xjb.linti.ui.theme.LocalRootHazeActive
import com.xjb.linti.ui.theme.LocalUnconsumedTopInset
import com.xjb.linti.ui.theme.isRobolectricEnvironment
import com.xjb.linti.ui.theme.lintiTopBarGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

/** The expanded header is part of the list; a compact title appears as it leaves the viewport. */
@Composable
fun LintiCollapsingPage(
    title: String,
    state: LazyListState,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val glassLevel = LocalLiquidGlassLevel.current
    val rootHazeActive = LocalRootHazeActive.current
    val isDark = palette.background.luminance() < 0.25f
    val topInset = LocalEdgeToEdgeTopPadding.current
    val density = LocalDensity.current
    val collapseThresholdPx = with(density) { 36.dp.roundToPx() }
    val statusVeilRangePx = with(density) { 24.dp.toPx().coerceAtLeast(1f) }
    val collapsed by remember(state, collapseThresholdPx) {
        derivedStateOf {
            state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > collapseThresholdPx
        }
    }
    val preCollapseVeilFactor by animateFloatAsState(
        targetValue = if (collapsed) 0f else 1f,
        animationSpec = tween(LintiMotion.TransitionMillis),
        label = "status-veil-crossfade",
    )
    val veilBrush = remember(palette.backgroundTop) {
        Brush.verticalGradient(
            0f to palette.backgroundTop.copy(alpha = 0.94f),
            0.65f to palette.backgroundTop.copy(alpha = 0.62f),
            1f to Color.Transparent,
        )
    }
    val pageHazeState = remember { HazeState() }
    val pageHazeEnabled = !rootHazeActive &&
        glassLevel != LiquidGlassLevel.NONE &&
        !isRobolectricEnvironment() &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val activePageHaze = pageHazeEnabled && (collapsed || preCollapseVeilFactor < 1f)
    // rootHazeState 挂在祖先 Scaffold 上，内部节点严禁作为其 hazeChild，避免 GraphicsLayer 自引用循环闪退
    val topBarHazeState = if (rootHazeActive) null else pageHazeState
    val hairlineAlpha = when {
        glassLevel == LiquidGlassLevel.NONE -> 0.65f
        isDark -> 0.36f
        else -> 0.45f
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (activePageHaze) Modifier.haze(pageHazeState) else Modifier),
        ) {
            CompositionLocalProvider(
                LocalLintiHeaderScroll provides null,
                LocalUnconsumedTopInset provides 0.dp,
            ) {
                content()
            }
        }
        if (topInset > 0.dp) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(topInset + 14.dp)
                    .graphicsLayer {
                        val scrollAlpha = if (state.firstVisibleItemIndex > 0) 1f
                        else (state.firstVisibleItemScrollOffset / statusVeilRangePx).coerceIn(0f, 1f)
                        alpha = scrollAlpha * preCollapseVeilFactor
                    }
                    .background(veilBrush),
            )
        }
        CompositionLocalProvider(LocalHazeState provides topBarHazeState) {
            AnimatedVisibility(
                visible = collapsed,
                enter = fadeIn(tween(LintiMotion.TransitionMillis)),
                exit = fadeOut(tween(LintiMotion.TransitionMillis)),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .testTag("linti-collapsing-top-bar")
                        .lintiTopBarGlass(level = glassLevel, palette = palette, isDark = isDark),
                ) {
                    if (topInset > 0.dp) {
                        Spacer(Modifier.height(topInset))
                    }
                    LintiCompactHeader(title, onBack, actions = actions)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(LintiBorders.hairline)
                            .background(palette.line.copy(alpha = hairlineAlpha)),
                    )
                }
            }
        }
    }
}

/** Centers the title when symmetrical room allows, otherwise yields safely to wider actions. */
@Composable
internal fun LintiCompactHeader(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titleColor: Color = Color.Unspecified,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    val density = LocalDensity.current
    var leftWidth by remember { mutableIntStateOf(0) }
    var rightWidth by remember { mutableIntStateOf(0) }
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        val leftDp = with(density) { leftWidth.toDp() }
        val rightDp = with(density) { rightWidth.toDp() }
        val startSafe = if (leftWidth > 0) leftDp + 8.dp else 16.dp
        val endSafe = if (rightWidth > 0) rightDp + 8.dp else 16.dp
        val symmetricInset = maxOf(startSafe, endSafe)
        val canCenterSymmetrically = maxWidth - symmetricInset * 2 >= 120.dp
        Text(
            text = title,
            modifier = if (canCenterSymmetrically) {
                Modifier.align(Alignment.Center).padding(horizontal = symmetricInset)
            } else {
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.CenterStart)
                    .padding(start = startSafe, end = endSafe)
            },
            textAlign = if (canCenterSymmetrically) TextAlign.Center else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium,
            color = if (titleColor == Color.Unspecified) palette.textPrimary else titleColor,
        )
        Row(
            Modifier.align(Alignment.CenterStart).padding(start = 4.dp).onSizeChanged { leftWidth = it.width },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(palette.surfaceContainer.copy(alpha = 0.8f)),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回", tint = palette.textPrimary)
                }
            }
        }
        Row(
            Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).onSizeChanged { rightWidth = it.width },
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}
