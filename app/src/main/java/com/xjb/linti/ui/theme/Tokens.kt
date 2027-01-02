package com.xjb.linti.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.dp

object LintiCorners {
    val card = 18.dp
    val group = 22.dp
    val sheet = 28.dp
}

object LintiBorders {
    val hairline = 0.75.dp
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
    const val PressAlpha = 0.85f
    const val PressMillis = 120
    const val QuickMillis = 150
    const val TransitionMillis = 220
    const val NavSlideMillis = 280
    const val NavFadeMillis = 180
    const val EmphasisMillis = 360
    const val ScoreRollMillis = 650
    val EaseOut: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
}
