package com.xjb.linti.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LocalLintiPalette

val NOTE_QUICK_TAGS: List<String> = listOf(
    "#易混点",
    "#必背口诀",
    "#高频考点",
    "#审题陷阱",
)

/** 在笔记文本中一键插入快捷标签，避免重复标签或多余空白。 */
fun insertNoteQuickTag(currentText: String, tag: String): String {
    val cleanTag = tag.trim()
    if (cleanTag.isEmpty()) return currentText
    if (currentText.contains(cleanTag)) return currentText
    return when {
        currentText.isBlank() -> "$cleanTag "
        currentText.endsWith("\n") || currentText.endsWith(" ") -> "$currentText$cleanTag "
        else -> "$currentText\n$cleanTag "
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuizNoteSheet(
    text: String,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onRequestClose: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onRequestClose,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.surface,
        contentColor = palette.textPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp)
                .testTag("quiz-note-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "本题笔记",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${text.length} 字",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary,
                )
                IconButton(onClick = onRequestClose) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭笔记", tint = palette.textSecondary)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                NOTE_QUICK_TAGS.forEach { tag ->
                    val inserted = text.contains(tag)
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable { onTextChange(insertNoteQuickTag(text, tag)) }
                            .semantics { role = Role.Button }
                            .testTag("note-quick-tag-$tag"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (inserted) palette.primarySoft else palette.surfaceContainer,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (inserted) palette.primary.copy(alpha = 0.45f) else palette.line.copy(alpha = 0.7f),
                            ),
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (inserted) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (inserted) palette.primary else palette.textSecondary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quiz-note-input"),
                placeholder = {
                    Text(
                        text = "记录易错点、口诀或解题思路…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textTertiary,
                    )
                },
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = palette.textPrimary),
                minLines = 5,
                maxLines = 10,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = palette.primary,
                    unfocusedIndicatorColor = palette.line,
                    focusedContainerColor = palette.surface,
                    unfocusedContainerColor = palette.surfaceContainer,
                    cursorColor = palette.primary,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedActionButton(
                    text = "取消",
                    onClick = onRequestClose,
                    modifier = Modifier.weight(1f),
                )
                PrimaryActionButton(
                    text = "保存",
                    onClick = onSave,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quiz-note-save"),
                )
            }
            Spacer(Modifier.padding(bottom = 2.dp))
        }
    }
}
