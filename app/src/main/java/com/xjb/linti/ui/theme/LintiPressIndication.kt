package com.xjb.linti.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Global zero-ripple press feedback built on [IndicationNodeFactory]:
 * subtly scales down and softens alpha on press without drawing any overlay shape.
 */
object LintiPressIndication {
    val Card: IndicationNodeFactory = ScaleAlphaIndication(
        pressedScale = LintiMotion.PressScale,
        pressedAlpha = LintiMotion.PressAlpha,
        durationMillis = LintiMotion.PressMillis,
    )

    val Button: IndicationNodeFactory = ScaleAlphaIndication(
        pressedScale = LintiMotion.ButtonPressScale,
        pressedAlpha = LintiMotion.PressAlpha,
        durationMillis = LintiMotion.PressMillis,
    )
}

private data class ScaleAlphaIndication(
    val pressedScale: Float,
    val pressedAlpha: Float,
    val durationMillis: Int,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        ScaleAlphaIndicationNode(
            interactionSource = interactionSource,
            pressedScale = pressedScale,
            pressedAlpha = pressedAlpha,
            durationMillis = durationMillis,
        )
}

private class ScaleAlphaIndicationNode(
    private val interactionSource: InteractionSource,
    private val pressedScale: Float,
    private val pressedAlpha: Float,
    private val durationMillis: Int,
) : Modifier.Node(), LayoutModifierNode {
    private val pressScale = Animatable(1f)
    private val pressAlpha = Animatable(1f)
    private val activePresses = mutableListOf<PressInteraction.Press>()
    private var collectJob: Job? = null
    private var animationJob: Job? = null

    override fun onAttach() {
        activePresses.clear()
        collectJob = coroutineScope.launch {
            if (pressScale.value != 1f) pressScale.snapTo(1f)
            if (pressAlpha.value != 1f) pressAlpha.snapTo(1f)
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        val wasPressed = activePresses.isNotEmpty()
                        activePresses.add(interaction)
                        if (!wasPressed) animateTo(pressed = true)
                    }
                    is PressInteraction.Release -> {
                        val wasPressed = activePresses.isNotEmpty()
                        activePresses.remove(interaction.press)
                        if (wasPressed && activePresses.isEmpty()) animateTo(pressed = false)
                    }
                    is PressInteraction.Cancel -> {
                        val wasPressed = activePresses.isNotEmpty()
                        activePresses.remove(interaction.press)
                        if (wasPressed && activePresses.isEmpty()) animateTo(pressed = false)
                    }
                }
            }
        }
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animationJob?.cancel()
        animationJob = null
        activePresses.clear()
    }

    private fun animateTo(pressed: Boolean) {
        if (!isAttached) return
        val targetScale = if (pressed) pressedScale else 1f
        val targetAlpha = if (pressed) pressedAlpha else 1f
        animationJob?.cancel()
        animationJob = coroutineScope.launch {
            val spec = tween<Float>(
                durationMillis = durationMillis,
                easing = LintiMotion.EaseOut,
            )
            launch { pressScale.animateTo(targetScale, spec) }
            launch { pressAlpha.animateTo(targetAlpha, spec) }
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val scale = pressScale.value
                scaleX = scale
                scaleY = scale
                alpha = pressAlpha.value
            }
        }
    }
}
