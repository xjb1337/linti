package com.xjb.linti.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.DailyStudyPoint
import com.xjb.linti.ui.formatPercent
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.time.LocalDate

@Composable
fun DailyTrendBarChart(
    points: List<DailyStudyPoint>,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }
    val totalAnswered = remember(points) { points.sumOf { it.answeredCount } }
    val totalCorrect = remember(points) { points.sumOf { it.correctCount } }
    val activeDays = remember(points) { points.count { it.answeredCount > 0 } }
    val overallAccuracy = if (totalAnswered == 0) 0.0 else totalCorrect.toDouble() / totalAnswered
    val selectedPoint = selectedIndex?.let { points.getOrNull(it) }
    val maxCount = remember(points) { points.maxOfOrNull { it.answeredCount } ?: 0 }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val summaryText = if (selectedPoint != null) {
                val dateLabel = "${selectedPoint.date.monthValue}/${selectedPoint.date.dayOfMonth}"
                if (selectedPoint.answeredCount == 0) {
                    "$dateLabel · 暂无作答"
                } else {
                    "$dateLabel · ${selectedPoint.answeredCount} 题 · 正确率 ${formatPercent(selectedPoint.accuracy)}"
                }
            } else {
                "共 $totalAnswered 题 · 正确率 ${formatPercent(overallAccuracy)} · 活跃 $activeDays 天"
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegendDot(color = palette.primary.copy(alpha = 0.28f), label = "作答")
                LegendDot(color = palette.primary, label = "答对")
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("daily-trend-canvas")
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            if (points.isEmpty() || size.width <= 0) return@detectTapGestures
                            val tapped = ((offset.x / size.width) * points.size)
                                .toInt()
                                .coerceIn(0, points.lastIndex)
                            selectedIndex = if (selectedIndex == tapped) null else tapped
                        }
                    },
            ) {
                val topPadding = 10.dp.toPx()
                val bottomY = size.height - 2.dp.toPx()
                val chartHeight = (bottomY - topPadding).coerceAtLeast(1f)
                val midY = topPadding + chartHeight / 2f

                if (maxCount > 0) {
                    drawLine(
                        color = palette.line.copy(alpha = 0.55f),
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                drawLine(
                    color = palette.line,
                    start = Offset(0f, bottomY),
                    end = Offset(size.width, bottomY),
                    strokeWidth = 1.dp.toPx(),
                )

                if (points.isNotEmpty() && maxCount > 0) {
                    val slotWidth = size.width / points.size
                    val barWidth = (slotWidth * 0.54f).coerceIn(3.dp.toPx(), 16.dp.toPx())
                    val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    val trackColor = palette.surfaceContainer.copy(alpha = 0.7f)
                    val answeredAlpha = 0.28f

                    points.forEachIndexed { index, point ->
                        val centerX = slotWidth * index + slotWidth / 2f
                        val left = centerX - barWidth / 2f
                        val isSelected = selectedIndex == index

                        drawRoundRect(
                            color = trackColor,
                            topLeft = Offset(left, topPadding),
                            size = Size(barWidth, chartHeight),
                            cornerRadius = radius,
                        )

                        if (point.answeredCount > 0) {
                            val totalHeight = maxOf(
                                3.dp.toPx(),
                                chartHeight * (point.answeredCount.toFloat() / maxCount),
                            ).coerceAtMost(chartHeight)
                            drawRoundRect(
                                color = palette.primary.copy(alpha = if (isSelected) 0.45f else answeredAlpha),
                                topLeft = Offset(left, bottomY - totalHeight),
                                size = Size(barWidth, totalHeight),
                                cornerRadius = radius,
                            )

                            if (point.correctCount > 0) {
                                val correctHeight = maxOf(
                                    3.dp.toPx(),
                                    chartHeight * (point.correctCount.toFloat() / maxCount),
                                ).coerceAtMost(totalHeight)
                                drawRoundRect(
                                    color = palette.primary,
                                    topLeft = Offset(left, bottomY - correctHeight),
                                    size = Size(barWidth, correctHeight),
                                    cornerRadius = radius,
                                )
                            }
                        }

                        if (isSelected) {
                            drawCircle(
                                color = palette.primary,
                                radius = 2.5.dp.toPx(),
                                center = Offset(centerX, 4.dp.toPx()),
                            )
                        }
                    }
                }
            }

            if (points.isNotEmpty() && maxCount == 0) {
                Text(
                    text = "近 ${points.size} 天暂无作答记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
                )
            }
        }

        if (points.isNotEmpty()) {
            val today = LocalDate.now()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formatAxisDate(points.first().date, today),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.textTertiary,
                )
                if (points.size >= 3) {
                    Text(
                        text = formatAxisDate(points[points.size / 2].date, today),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = palette.textTertiary,
                    )
                }
                Text(
                    text = formatAxisDate(points.last().date, today),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = palette.textTertiary,
                )
            }
        }
    }
}

@Composable
private fun LegendDot(
    color: androidx.compose.ui.graphics.Color,
    label: String,
) {
    val palette = LocalLintiPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textTertiary,
        )
    }
}

private fun formatAxisDate(date: LocalDate, today: LocalDate): String =
    if (date == today) "今日" else "${date.monthValue}/${date.dayOfMonth}"

@Composable
fun AccuracyDistributionRow(
    title: String,
    detailText: String,
    accuracy: Double,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val statusColor = when {
        accuracy < 0.6 -> palette.error
        accuracy < 0.8 -> palette.warning
        else -> palette.success
    }
    val fraction = accuracy.toFloat().coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = detailText,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = palette.textSecondary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatPercent(accuracy),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = palette.textTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
        ) {
            val radius = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(
                color = palette.surfaceContainer,
                size = size,
                cornerRadius = radius,
            )
            if (fraction > 0f) {
                val fillWidth = maxOf(size.height, size.width * fraction).coerceAtMost(size.width)
                drawRoundRect(
                    color = statusColor,
                    size = Size(fillWidth, size.height),
                    cornerRadius = radius,
                )
            }
        }
    }
}

@Composable
fun DailyGoalRing(
    completed: Int,
    goal: Int,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    strokeWidth: Dp = 4.5.dp,
) {
    val palette = LocalLintiPalette.current
    val safeGoal = goal.coerceAtLeast(1)
    val reached = completed >= safeGoal
    val targetProgress = (completed.toFloat() / safeGoal).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(420),
        label = "daily-goal-ring",
    )
    val arcColor = if (reached) palette.success else palette.primary

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(
                (this.size.width - strokePx).coerceAtLeast(1f),
                (this.size.height - strokePx).coerceAtLeast(1f),
            )
            drawArc(
                color = palette.line.copy(alpha = 0.7f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (animatedProgress > 0f) {
                drawArc(
                    color = arcColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }
        if (reached) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = "已达标",
                tint = palette.success,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Text(
                text = "${(targetProgress * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
            )
        }
    }
}

@Composable
fun DailyGoalSummaryRow(
    completed: Int,
    goal: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val reached = completed >= goal
    val rowModifier = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        modifier.fillMaxWidth()
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DailyGoalRing(completed = completed, goal = goal)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "今日目标",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary,
            )
            Text(
                text = "$completed / $goal 题",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = palette.textPrimary,
            )
        }
        if (reached) {
            StatusPill(
                text = "已达标",
                color = palette.success,
                background = palette.successSoft,
            )
        } else {
            Text(
                text = "还差 ${goal - completed} 题",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = palette.textSecondary,
            )
        }
    }
}
