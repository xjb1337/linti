package com.xjb.linti.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.ImportBatchNotice
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
internal fun BankImportSuccessCard(
    notice: ImportBatchNotice,
    onPractice: () -> Unit,
    onViewBatch: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val insertedCount = notice.questionIds.size
    val stackButtons = LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.2f
    val primaryBg = palette.success
    val primaryFg = if (palette.success.luminance() > 0.45f) palette.background else palette.surface
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) LintiMotion.ButtonPressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "import-success-cta-scale",
    )
    LintiCard(
        modifier = modifier
            .fillMaxWidth(),
        containerColor = palette.successSoft,
        borderColor = palette.success.copy(alpha = 0.38f),
        shapeRadius = 18.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "已加入 ${notice.bankName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val detail = buildString {
                        append("新增 $insertedCount 题")
                        if (notice.skippedDuplicates > 0) {
                            append(" · 跳过重复 ${notice.skippedDuplicates} 题")
                        }
                        if (notice.pendingCount > 0) {
                            append(" · ${notice.pendingCount} 题待确认")
                        }
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onDismiss,
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "关闭导入成功提示",
                        tint = palette.textSecondary,
                    )
                }
            }
            val primaryLabel = if (notice.createdBank) "开始练习" else "立即练习"
            if (stackButtons) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onPractice,
                        interactionSource = interaction,
                        shape = CircleShape,
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryBg,
                            contentColor = primaryFg,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedActionButton(
                        text = "查看本批",
                        onClick = onViewBatch,
                        compact = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onPractice,
                        interactionSource = interaction,
                        shape = CircleShape,
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = primaryBg,
                            contentColor = primaryFg,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = primaryLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedActionButton(
                        text = "查看本批",
                        onClick = onViewBatch,
                        compact = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
