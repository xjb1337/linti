package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PracticeRoundSummaryPanel(
    summary: QuizRoundSummary,
    replaying: Boolean,
    onReplayWrong: () -> Unit,
    onComplete: () -> Unit,
    onClose: () -> Unit,
    onWrongBook: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    LintiCard(
        modifier = modifier
            .fillMaxWidth(),
        containerColor = palette.surfaceLow,
        shapeRadius = 18.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "本轮总结",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                )
                Text(
                    text = "本轮 ${summary.total} 题 · 答对 ${summary.correct} · 答错 ${summary.wrong} · 未计分 ${summary.unscored}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                )
                val accuracy = summary.accuracy
                Text(
                    text = if (accuracy == null) {
                        "暂无可计分作答"
                    } else {
                        "正确率 ${(accuracy * 100).roundToInt()}%（${summary.correct} / ${summary.total}）"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
            }
            val wrongCount = summary.wrongQuestionIds.size
            if (wrongCount > 0) {
                PrimaryActionButton(
                    text = if (replaying) "正在开始重练…" else "重练本轮错题 $wrongCount 道",
                    onClick = onReplayWrong,
                    enabled = !replaying,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                PrimaryActionButton(
                    text = "完成练习",
                    onClick = onComplete,
                    enabled = !replaying,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                OutlinedActionButton(
                    text = "回看本轮",
                    onClick = onClose,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 12.dp,
                        vertical = 10.dp,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                TextButton(
                    onClick = onWrongBook,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        text = "题库错题本",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.textSecondary,
                    )
                }
            }
        }
    }
}
