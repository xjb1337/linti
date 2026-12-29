package com.xjb.linti.ui.screens

import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.SplitSlotUiState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.findActivity
import com.xjb.linti.ui.theme.LintiSpacing

@Composable
fun SplitImportScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onMatched: () -> Unit,
) {
    val split by viewModel.splitImportState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val palette = LocalLintiPalette.current

    DisposableEffect(Unit) {
        onDispose {
            if (context.findActivity()?.isChangingConfigurations != true) {
                viewModel.onSplitScreenLeft()
            }
        }
    }
    BackHandler(onBack = onBack)

    val questionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> viewModel.selectSplitQuestionFile(uri) }
    val answerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> viewModel.selectSplitAnswerFile(uri) }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = LintiSpacing.md),
            title = "试题/答案分文件",
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.md),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            SplitFileSlotCard(
                title = "试题文件",
                hint = "TXT / DOCX / PDF（含文字层）",
                slot = split.question,
                icon = Icons.Outlined.Description,
                enabled = !split.isMatching,
                onSelect = {
                    questionLauncher.launch(
                        arrayOf(
                            "text/plain",
                            "application/pdf",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/msword",
                        ),
                    )
                },
            )
            SplitFileSlotCard(
                title = "答案文件",
                hint = "TXT / CSV / XLSX（首个工作表）",
                slot = split.answer,
                icon = Icons.Outlined.TableChart,
                enabled = !split.isMatching,
                onSelect = {
                    answerLauncher.launch(
                        arrayOf(
                            "text/plain",
                            "text/csv",
                            "text/comma-separated-values",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/vnd.ms-excel",
                        ),
                    )
                },
            )
            if (split.matchError != null) {
                WarningNote(message = split.matchError.orEmpty())
            }
            Spacer(Modifier.height(4.dp))
        }
        Surface(
            color = palette.surface,
            shadowElevation = 0.dp,
        ) {
            Column {
                ThinDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LintiSpacing.md, vertical = LintiSpacing.sm),
                ) {
                    PrimaryActionButton(
                        text = if (split.isMatching) "正在匹配…" else "匹配并校对",
                        enabled = split.canMatch,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            viewModel.launchTask {
                                if (viewModel.matchSplitFiles()) {
                                    onMatched()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SplitFileSlotCard(
    title: String,
    hint: String,
    slot: SplitSlotUiState,
    icon: ImageVector,
    enabled: Boolean = true,
    onSelect: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    LintiCard {
        Column(verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.primary,
                    modifier = Modifier.width(22.dp),
                )
                Spacer(Modifier.width(LintiSpacing.xs))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (slot.isSelected) {
                    StatusPill(
                        text = "已选择",
                        color = palette.success,
                        background = palette.successSoft,
                    )
                }
            }
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
            if (slot.isSelected) {
                Text(
                    text = slot.fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (slot.error != null) {
                WarningNote(message = slot.error.orEmpty())
            }
            OutlinedActionButton(
                text = if (slot.isSelected) "更换文件" else "选择文件",
                icon = if (slot.isSelected) Icons.Outlined.UploadFile else Icons.AutoMirrored.Outlined.CallSplit,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                onClick = onSelect,
            )
        }
    }
}
