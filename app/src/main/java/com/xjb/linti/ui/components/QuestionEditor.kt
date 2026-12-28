package com.xjb.linti.ui.components

import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.isXPairMatch
import com.xjb.linti.data.import.DraftValidator

internal enum class DraftEditorFocusTarget {
    NONE,
    STEM,
    ANSWER,
    OPTIONS,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuestionDraftEditor(
    draft: DraftQuestion,
    index: Int,
    onChange: (DraftQuestion) -> Unit,
    imageControls: @Composable () -> Unit = {},
    editImages: Boolean = false,
    focusTarget: DraftEditorFocusTarget = DraftEditorFocusTarget.NONE,
    focusRequestId: Int = 0,
    showConfirmActions: Boolean = true,
    editorKey: Any? = null,
) {
    var acceptedText by remember(editorKey, draft.type) { mutableStateOf(formatFillAnswersText(draft)) }
    val stemFocusRequester = remember { FocusRequester() }
    val answerFocusRequester = remember { FocusRequester() }
    val optionFocusRequester = remember { FocusRequester() }
    val targetOptionIndex = remember(draft.options) {
        draft.options.indexOfFirst { it.text.isBlank() }.let { if (it >= 0) it else 0 }
    }
    LaunchedEffect(editorKey, draft.type, draft.acceptedAnswers, draft.answer) {
        if (draft.type != QuestionType.FILL) return@LaunchedEffect
        val currentAnswers = parseFillAnswers(acceptedText)
        val currentAnswer = currentAnswers.joinToString("；") { it.firstOrNull().orEmpty() }
        val isSyncedWithLocal = if (draft.acceptedAnswers.isNotEmpty()) {
            draft.acceptedAnswers == currentAnswers ||
                normalizeFillForCompare(draft.acceptedAnswers) == normalizeFillForCompare(currentAnswers)
        } else {
            (draft.answer.isBlank() && currentAnswers.isEmpty()) ||
                draft.answer == currentAnswer ||
                draft.answer == acceptedText
        }
        if (!isSyncedWithLocal) {
            acceptedText = formatFillAnswersText(draft)
        }
    }
    LaunchedEffect(focusTarget, focusRequestId, draft.type) {
        if (focusRequestId <= 0 || focusTarget == DraftEditorFocusTarget.NONE) return@LaunchedEffect
        val target = when (focusTarget) {
            DraftEditorFocusTarget.STEM -> stemFocusRequester
            DraftEditorFocusTarget.ANSWER -> {
                if (draft.type == QuestionType.JUDGE) stemFocusRequester else answerFocusRequester
            }
            DraftEditorFocusTarget.OPTIONS -> {
                if (draft.options.isEmpty()) stemFocusRequester else optionFocusRequester
            }
            DraftEditorFocusTarget.NONE -> return@LaunchedEffect
        }
        target.requestFocus()
    }
    LintiCard(
        shapeRadius = 14.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "第 ${index + 1} 条 · 原题号 ${draft.sourceNumber.ifBlank { "—" }}",
                    style = MaterialTheme.typography.titleMedium,
                    color = LocalLintiPalette.current.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (draft.needsReview) {
                    if (showConfirmActions) {
                        TextButton(
                            onClick = {
                                onChange(
                                    draft.copy(
                                        needsReview = false,
                                        reviewReasons = emptyList(),
                                        confidence = 1.0,
                                    ),
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = LocalLintiPalette.current.success,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "标记已确认",
                                style = MaterialTheme.typography.labelMedium,
                                color = LocalLintiPalette.current.success,
                            )
                        }
                    }
                    StatusPill("待核对", color = LocalLintiPalette.current.warning, background = LocalLintiPalette.current.warningSoft)
                } else {
                    StatusPill("已确认", color = LocalLintiPalette.current.success, background = LocalLintiPalette.current.successSoft)
                }
            }
            if (draft.reviewReasons.isNotEmpty()) {
                WarningNote(
                    message = "需核对：" + draft.reviewReasons.joinToString("；"),
                )
            }
            val palette = LocalLintiPalette.current
            val isSharedOptions = draft.groupType == QuestionGroupType.SHARED_OPTIONS
            val isXPair = draft.isXPairMatch
            val xPairFg = if (palette.background.luminance() < 0.25f) Color(0xFF5EEAD4) else Color(0xFF0F766E)
            val xPairBg = if (palette.background.luminance() < 0.25f) Color(0xFF133330) else Color(0xFFE6F4F2)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isSharedOptions) {
                    FilterChip(
                        selected = draft.type == QuestionType.SINGLE,
                        onClick = { onChange(draft.copy(type = QuestionType.SINGLE, explicitType = QuestionType.SINGLE)) },
                        label = { Text("单选（B型配伍）", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = palette.primarySoft,
                            selectedLabelColor = palette.primary,
                        ),
                        modifier = Modifier.testTag("draft-shared-toggle-single-$index"),
                    )
                    FilterChip(
                        selected = draft.type == QuestionType.MULTI,
                        onClick = { onChange(draft.copy(type = QuestionType.MULTI, explicitType = QuestionType.MULTI)) },
                        label = { Text("多选（X型配对）", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = xPairBg,
                            selectedLabelColor = xPairFg,
                        ),
                        modifier = Modifier.testTag("draft-shared-toggle-multi-$index"),
                    )
                } else {
                    QuestionType.entries.forEach { type ->
                        FilterChip(
                            selected = draft.type == type,
                            onClick = { onChange(draft.copy(type = type)) },
                            label = { Text(type.label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.primarySoft,
                                selectedLabelColor = palette.primary,
                            ),
                        )
                    }
                }
            }
            if (isSharedOptions && draft.sharedOptions.isNotEmpty()) {
                LintiCard(
                    shapeRadius = 10.dp,
                    containerColor = if (isXPair) xPairBg.copy(alpha = 0.55f) else palette.primaryPale,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        StatusPill(
                            text = if (isXPair) "${draft.displayType.shortLabel} · 共用备选答案" else "共用备选答案",
                            color = if (isXPair) xPairFg else palette.primary,
                            background = if (isXPair) xPairBg else palette.primarySoft,
                        )
                        draft.sharedOptions.forEach { option ->
                            Text(
                                text = "${option.label}. ${option.text}",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
            }
            OutlinedTextField(
                value = draft.stem,
                onValueChange = { onChange(draft.copy(stem = it)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(stemFocusRequester),
                label = { Text("题干") },
                minLines = 2,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodyMedium,
                shape = RoundedCornerShape(10.dp),
            )
            QuestionImages(draft.images, if (editImages) ({ images -> onChange(draft.copy(images = images)) }) else null)
            imageControls()
            val showOwnOptionsEditor = (draft.type == QuestionType.SINGLE || draft.type == QuestionType.MULTI) &&
                !(isSharedOptions && draft.options.isEmpty() && draft.sharedOptions.isNotEmpty())
            if (showOwnOptionsEditor) {
                draft.options.forEachIndexed { optionIndex, option ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = option.label.ifBlank {
                                ('A'.code + optionIndex).toChar().toString()
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = LocalLintiPalette.current.textSecondary,
                            modifier = Modifier.width(22.dp),
                        )
                        OutlinedTextField(
                            value = option.text,
                            onValueChange = { text ->
                                val options = draft.options.toMutableList()
                                options[optionIndex] = option.copy(text = text)
                                onChange(draft.copy(options = options))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (optionIndex == targetOptionIndex) {
                                        Modifier.focusRequester(optionFocusRequester)
                                    } else {
                                        Modifier
                                    },
                                ),
                            placeholder = { Text("选项内容", style = MaterialTheme.typography.bodySmall) },
                            singleLine = false,
                            maxLines = 3,
                            textStyle = MaterialTheme.typography.bodySmall,
                            shape = RoundedCornerShape(9.dp),
                        )
                        if (draft.options.size > 2) {
                            IconButton(
                                onClick = {
                                    val options = draft.options
                                        .filterIndexed { current, _ -> current != optionIndex }
                                        .mapIndexed { current, old ->
                                            old.copy(
                                                label = ('A'.code + current).toChar().toString(),
                                            )
                                        }
                                    onChange(draft.copy(options = options))
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "删除选项",
                                    tint = LocalLintiPalette.current.textSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
                if (draft.options.size < 8) {
                    TextButton(
                        onClick = {
                            val label = ('A'.code + draft.options.size).toChar().toString()
                            onChange(
                                draft.copy(
                                    options = draft.options + QuestionOption(label, ""),
                                ),
                            )
                        },
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("添加选项")
                    }
                }
            }
            if (draft.type == QuestionType.FILL) {
                OutlinedTextField(
                    value = acceptedText,
                    onValueChange = { value ->
                        acceptedText = value
                        val answers = parseFillAnswers(value)
                        onChange(
                            draft.copy(
                                acceptedAnswers = answers,
                                answer = answers.joinToString("；") { it.firstOrNull().orEmpty() },
                            ),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(answerFocusRequester),
                    label = { Text("标准答案（每空一行，同义写法用 | 分隔）") },
                    minLines = 1,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(10.dp),
                )
            }
            if (draft.type == QuestionType.JUDGE) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = draft.answer == "true",
                        onClick = { onChange(draft.copy(answer = "true")) },
                        label = { Text("正确") },
                    )
                    FilterChip(
                        selected = draft.answer == "false",
                        onClick = { onChange(draft.copy(answer = "false")) },
                        label = { Text("错误") },
                    )
                }
            } else if (draft.type != QuestionType.FILL) {
                OutlinedTextField(
                    value = draft.answer,
                    onValueChange = { onChange(draft.copy(answer = it)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(answerFocusRequester),
                    label = {
                        Text(when (draft.type) { QuestionType.FILL -> "标准答案"; QuestionType.ESSAY -> "参考答案"; else -> "答案" })
                    },
                    placeholder = if (draft.type == QuestionType.MULTI) {
                        { Text("如 ABD", style = MaterialTheme.typography.bodySmall) }
                    } else {
                        null
                    },
                    singleLine = draft.type != QuestionType.ESSAY,
                    minLines = if (draft.type == QuestionType.ESSAY) 3 else 1,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(10.dp),
                )
            }
            OutlinedTextField(
                value = draft.explanation,
                onValueChange = { onChange(draft.copy(explanation = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("解析") },
                minLines = 2,
                maxLines = 5,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp),
            )
            OutlinedTextField(
                value = draft.knowledgePoint.orEmpty(),
                onValueChange = { onChange(draft.copy(knowledgePoint = it.ifBlank { null })) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("知识点") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp),
            )
            OutlinedTextField(
                value = draft.tags.orEmpty(),
                onValueChange = { onChange(draft.copy(tags = it.ifBlank { null })) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("标签") },
                placeholder = { Text("多个标签用逗号或空格分隔") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp),
            )
            if (showConfirmActions && draft.needsReview) {
                Button(
                    onClick = {
                        val validation = DraftValidator.validate(draft)
                        if (validation.reasons.isEmpty()) {
                            onChange(
                                draft.copy(
                                    needsReview = false,
                                    reviewReasons = emptyList(),
                                    confidence = 1.0,
                                ),
                            )
                        } else {
                            onChange(
                                draft.copy(
                                    needsReview = true,
                                    reviewReasons = DraftValidator.mergeReasons(
                                        existing = draft.reviewReasons,
                                        validation = validation,
                                    ),
                                ),
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LocalLintiPalette.current.success,
                        contentColor = LocalLintiPalette.current.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("确认此题")
                }
            } else if (showConfirmActions) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = LocalLintiPalette.current.success,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            onChange(
                                draft.copy(
                                    needsReview = true,
                                    reviewReasons = listOf("用户重新标记为待核对"),
                                ),
                            )
                        },
                    ) {
                        Text("重新标记", color = LocalLintiPalette.current.warning)
                    }
                }
            }
        }
    }
}

private fun formatFillAnswersText(draft: DraftQuestion): String {
    if (draft.acceptedAnswers.isNotEmpty()) {
        return draft.acceptedAnswers.joinToString("\n") { it.joinToString(" | ") }
    }
    return if (draft.type == QuestionType.FILL && draft.answer.isNotBlank()) draft.answer else ""
}

private fun parseFillAnswers(text: String): List<List<String>> =
    text.lines()
        .filter { it.isNotBlank() }
        .map { line -> line.split("|").map(String::trim) }

private fun normalizeFillForCompare(answers: List<List<String>>): List<List<String>> =
    answers.map { group -> group.filter(String::isNotBlank) }.filter { it.isNotEmpty() }
