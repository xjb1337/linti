package com.xjb.linti.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.dp

object LintiRadius {
    val xs = 4.dp
    val sm = 6.dp
    val md = 8.dp
    val lg = 12.dp
    val xl = 16.dp
    val pill = 999.dp
}

object LintiSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
}

object LintiCorners {
    val card = LintiRadius.lg
    val group = LintiRadius.xl
    val sheet = LintiRadius.xl
}

object LintiBorders {
    val hairline = 1.dp
    val selected = 1.5.dp
    val focus = 2.dp
}

object LintiElevation {
    val cardLight = 1.dp
    val heroLight = 6.dp
    val floating = 12.dp
}

object LintiMotion {
    const val PressScale = 0.975f
    const val ButtonPressScale = 0.965f
    const val PressMillis = 120
    const val QuickMillis = 150
    const val TransitionMillis = 220
    const val NavSlideMillis = 280
    const val NavFadeMillis = 180
    const val EmphasisMillis = 360
    const val ScoreRollMillis = 650
    val EaseOut: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
}
