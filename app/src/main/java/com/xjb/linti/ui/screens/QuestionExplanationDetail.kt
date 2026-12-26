package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.Question
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.theme.LocalLintiPalette

// Kotlin 2.0 lint 误报：value 已在 producer 内赋值（含 collect 回调）
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
internal fun QuestionExplanationDetail(
    questionId: Long,
    viewModel: LintiViewModel,
    initialQuestion: Question? = null,
    onDismiss: () -> Unit,
) {
    val question by produceState<Question?>(initialValue = initialQuestion, questionId, viewModel) {
        value = viewModel.loadQuestionForExplanation(questionId) ?: value
    }
    LintiSheet(title = "题目详情", onDismiss = onDismiss) {
        val item = question
        if (item != null) QuestionDetailContent(item) { AiExplanationSection(item.id, viewModel) }
    }
}

@Composable
internal fun QuestionDetailContent(item: Question, extra: @Composable () -> Unit = {}) {
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val maxSheetContentHeight = (screenHeightDp * 0.72f).dp.coerceIn(320.dp, 680.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .heightIn(max = maxSheetContentHeight)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item.origin == com.xjb.linti.domain.QuestionOrigin.AI_GENERATED) {
            StatusPill("AI 出题", color = LocalLintiPalette.current.aiAccent, background = LocalLintiPalette.current.aiSoft)
        }
        Text(item.stem, style = MaterialTheme.typography.bodyLarge)
        QuestionImages(item.images)
        item.options.forEach { Text("${it.label}. ${it.text}") }
        Text("答案：${AnswerNormalizer.displayAnswer(item.type, item.answer)}")
        item.sourceExcerpt?.takeIf { it.isNotBlank() }?.let { Text("出处：$it") }
        Text("解析", style = MaterialTheme.typography.labelMedium)
        Text(item.explanation.ifBlank { "暂无解析" })
        extra()
    }
}
