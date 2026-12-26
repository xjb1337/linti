package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.ImportBatchNotice
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryActionButton(
                    text = if (notice.createdBank) "开始练习" else "练这 $insertedCount 题",
                    onClick = onPractice,
                    modifier = Modifier.weight(1f),
                )
                OutlinedActionButton(
                    text = "查看本批",
                    onClick = onViewBatch,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
