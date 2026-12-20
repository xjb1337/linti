package com.xjb.linti.ui.theme

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.LiquidGlassLevel
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }
val LocalLiquidGlassLevel = staticCompositionLocalOf { LiquidGlassLevel.STANDARD }
val LocalFloatingBottomBarPadding = staticCompositionLocalOf { 0.dp }
val LocalEdgeToEdgeTopPadding = staticCompositionLocalOf { 0.dp }
val LocalUnconsumedTopInset = staticCompositionLocalOf { 0.dp }

class BackdropBlurController {
    private var count by mutableIntStateOf(0)
    val activeOverlayCount: Int get() = count

    fun acquire() {
        count += 1
    }

    fun release() {
        count = (count - 1).coerceAtLeast(0)
    }
}

val LocalBackdropBlurController = staticCompositionLocalOf { BackdropBlurController() }

private val IS_ROBOLECTRIC: Boolean by lazy {
    if (Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true) {
        true
    } else {
        try {
            Class.forName("org.robolectric.Robolectric", false, Thread.currentThread().contextClassLoader) != null
        } catch (_: ClassNotFoundException) {
            false
        } catch (_: LinkageError) {
            false
        }
    }
}

internal fun isRobolectricEnvironment(): Boolean = IS_ROBOLECTRIC

private fun topSpecularBrush(isDark: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (isDark) 0.30f else 0.68f),
    0.35f to Color.White.copy(alpha = if (isDark) 0.08f else 0.18f),
    1f to Color.Transparent,
)

private fun secondarySpecularBrush(isDark: Boolean): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (isDark) 0.16f else 0.32f),
    0.22f to Color.White.copy(alpha = if (isDark) 0.04f else 0.08f),
    1f to Color.Transparent,
)

private fun Modifier.specularBorder(shape: Shape, isDark: Boolean, double: Boolean): Modifier {
    val first = this.border(1.dp, topSpecularBrush(isDark), shape)
    return if (double) first.border(0.75.dp, secondarySpecularBrush(isDark), shape) else first
}

/**
 * FlClash 风格液态玻璃材质。
 *
 * NONE 使用实色表面；STANDARD 使用浅层 Haze 背景模糊；EXTREME 在此之上增加 Android 13+
 * AGSL 边缘折射高光。Android 8–11 与 Robolectric 自动降级为半透明层，绝不抛出异常。
 */
@Composable
fun Modifier.lintiGlass(
    shape: Shape,
    level: LiquidGlassLevel,
    palette: LintiPalette,
    isDark: Boolean,
    useHaze: Boolean = true,
): Modifier {
    val hazeState = LocalHazeState.current
    val hazeUsable = useHaze &&
        hazeState != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !isRobolectricEnvironment()
    val clipped = this.clip(shape)

    return when (level) {
        LiquidGlassLevel.NONE -> clipped
            .background(palette.surface, shape)
            .border(0.75.dp, palette.line, shape)

        LiquidGlassLevel.STANDARD -> if (hazeUsable) {
            clipped
                .hazeChild(
                    hazeState,
                    HazeStyle(
                        backgroundColor = palette.surface.copy(alpha = if (isDark) 0.60f else 0.72f),
                        tints = listOf(HazeTint(palette.surface.copy(alpha = if (isDark) 0.06f else 0.08f))),
                        blurRadius = 14.dp,
                        noiseFactor = 0.04f,
                        fallbackTint = HazeTint(palette.surface.copy(alpha = if (isDark) 0.86f else 0.90f)),
                    ),
                )
                .specularBorder(shape, isDark, double = false)
        } else {
            clipped
                .background(palette.surface.copy(alpha = if (isDark) 0.86f else 0.90f), shape)
                .specularBorder(shape, isDark, double = false)
        }

        LiquidGlassLevel.EXTREME -> {
            var glass = if (hazeUsable) {
                clipped.hazeChild(
                    hazeState,
                    HazeStyle(
                        backgroundColor = palette.surface.copy(alpha = if (isDark) 0.50f else 0.55f),
                        tints = listOf(HazeTint(palette.surface.copy(alpha = if (isDark) 0.05f else 0.08f))),
                        blurRadius = 22.dp,
                        noiseFactor = 0.06f,
                        fallbackTint = HazeTint(palette.surface.copy(alpha = if (isDark) 0.70f else 0.78f)),
                    ),
                )
            } else {
                clipped.background(palette.surface.copy(alpha = if (isDark) 0.70f else 0.78f), shape)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                glass = glass.agslEdgeRefraction(shape, isDark)
            }
            glass.specularBorder(shape, isDark, double = true)
        }
    }
}

/**
 * 贯通状态栏的折叠顶栏专用渐进雾化材质：
 * 相比悬浮胶囊的 `lintiGlass`，去掉四周高光描边与 AGSL 折射，并提高模糊半径与前景色遮盖，
 * 同时叠加顶部向下渐弱的渐变面纱，避免状态栏边缘深色卡片穿帮或底层标题透字重影。
 */
@Composable
fun Modifier.lintiTopBarGlass(
    level: LiquidGlassLevel,
    palette: LintiPalette,
    isDark: Boolean,
    useHaze: Boolean = true,
): Modifier {
    val hazeState = LocalHazeState.current
    val hazeUsable = useHaze &&
        hazeState != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !isRobolectricEnvironment()
    val barBase = lerp(palette.backgroundTop, palette.surface, if (isDark) 0.38f else 0.52f)
    val topScrim = Brush.verticalGradient(
        0f to palette.backgroundTop.copy(alpha = if (level == LiquidGlassLevel.EXTREME) 0.46f else 0.54f),
        0.52f to barBase.copy(alpha = if (level == LiquidGlassLevel.EXTREME) 0.12f else 0.16f),
        1f to Color.Transparent,
    )

    return when (level) {
        LiquidGlassLevel.NONE -> this.background(barBase.copy(alpha = 0.98f))

        LiquidGlassLevel.STANDARD -> if (hazeUsable) {
            this
                .hazeChild(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = barBase,
                        tints = listOf(HazeTint(barBase.copy(alpha = if (isDark) 0.74f else 0.78f))),
                        blurRadius = 26.dp,
                        noiseFactor = 0.03f,
                        fallbackTint = HazeTint(barBase.copy(alpha = if (isDark) 0.92f else 0.94f)),
                    ),
                ) {
                    progressive = HazeProgressive.verticalGradient(
                        startIntensity = 1f,
                        endIntensity = 0.78f,
                        preferPerformance = true,
                    )
                }
                .background(topScrim)
        } else {
            this.background(
                Brush.verticalGradient(
                    0f to palette.backgroundTop.copy(alpha = 0.97f),
                    1f to barBase.copy(alpha = if (isDark) 0.91f else 0.93f),
                ),
            )
        }

        LiquidGlassLevel.EXTREME -> if (hazeUsable) {
            this
                .hazeChild(
                    state = hazeState,
                    style = HazeStyle(
                        backgroundColor = barBase,
                        tints = listOf(HazeTint(barBase.copy(alpha = if (isDark) 0.64f else 0.68f))),
                        blurRadius = 32.dp,
                        noiseFactor = 0.04f,
                        fallbackTint = HazeTint(barBase.copy(alpha = if (isDark) 0.88f else 0.90f)),
                    ),
                ) {
                    progressive = HazeProgressive.verticalGradient(
                        startIntensity = 1f,
                        endIntensity = 0.70f,
                        preferPerformance = true,
                    )
                }
                .background(topScrim)
        } else {
            this.background(
                Brush.verticalGradient(
                    0f to palette.backgroundTop.copy(alpha = 0.95f),
                    1f to barBase.copy(alpha = if (isDark) 0.86f else 0.88f),
                ),
            )
        }
    }
}

private const val EDGE_REFRACTION_AGSL = """
uniform float2 uSize;
uniform float uRadius;
uniform float uEdge;
uniform float uWarmth;

half4 main(float2 coord) {
    float2 halfSize = uSize * 0.5;
    float2 p = abs(coord - halfSize) - (halfSize - float2(uRadius, uRadius));
    float dist = length(max(p, 0.0)) + min(max(p.x, p.y), 0.0) - uRadius;
    float band = 1.0 - smoothstep(0.0, uEdge, abs(dist));
    float fresnel = band * band;
    float warm = clamp(coord.y / max(uSize.y, 1.0), 0.0, 1.0) * uWarmth;
    float3 cold = float3(0.72, 0.86, 1.0);
    float3 hot = float3(1.0, 0.91, 0.78);
    float3 tint = mix(cold, hot, warm);
    float alpha = fresnel * 0.35;
    return half4(tint * alpha, alpha);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.agslEdgeRefraction(shape: Shape, isDark: Boolean): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || isRobolectricEnvironment()) return this
    return drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val cornerRadius = when (outline) {
            is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
            else -> 0f
        }
        val shaderAndBrush: Pair<RuntimeShader, ShaderBrush>? = try {
            val shader = RuntimeShader(EDGE_REFRACTION_AGSL)
            shader.setFloatUniform("uSize", floatArrayOf(size.width, size.height))
            shader.setFloatUniform("uRadius", cornerRadius)
            shader.setFloatUniform("uEdge", 4.dp.toPx())
            shader.setFloatUniform("uWarmth", if (isDark) 0.65f else 0.45f)
            shader to ShaderBrush(shader)
        } catch (_: RuntimeException) {
            null
        }
        if (shaderAndBrush == null) {
            onDrawWithContent { drawContent() }
        } else {
            val (_, brush) = shaderAndBrush
            onDrawWithContent {
                drawContent()
                try {
                    when (outline) {
                        is Outline.Rounded -> {
                            val roundRect = outline.roundRect
                            drawRoundRect(
                                brush = brush,
                                topLeft = Offset(roundRect.left, roundRect.top),
                                size = Size(roundRect.width, roundRect.height),
                                cornerRadius = roundRect.topLeftCornerRadius,
                                style = Stroke(width = 4.dp.toPx()),
                            )
                        }
                        is Outline.Rectangle -> {
                            val rect = outline.rect
                            val inset = 8.dp.toPx()
                            drawLine(
                                brush = brush,
                                start = Offset(rect.left + inset, rect.bottom - 2.dp.toPx()),
                                end = Offset(rect.right - inset, rect.bottom - 2.dp.toPx()),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                        is Outline.Generic -> drawPath(
                            path = outline.path,
                            brush = brush,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                } catch (_: RuntimeException) {
                    // Shader binding failure falls back to the gradient border already on the surface.
                }
            }
        }
    }
}
