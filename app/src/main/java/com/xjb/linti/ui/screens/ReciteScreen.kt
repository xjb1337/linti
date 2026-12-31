package com.xjb.linti.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import com.xjb.linti.ui.components.LintiMarkdownText
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.FlashcardAnswer
import com.xjb.linti.domain.FontScale
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.effectiveOptions
import com.xjb.linti.domain.resolveFlashcardAnswer
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
fun ReciteScreen(
    viewModel: LintiViewModel,
    bankId: Long?,
    onBack: () -> Unit,
) {
    val collection by viewModel.questionCollection.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()

    var selectedBankId by rememberSaveable(bankId) { mutableStateOf<Long?>(null) }
    val effectiveBankId = bankId ?: selectedBankId
    var typeFilter by rememberSaveable { mutableStateOf<QuestionType?>(null) }
    var hideAnswers by rememberSaveable { mutableStateOf(viewModel.hideReciteAnswers) }
    var revealedIds by rememberSaveable(
        effectiveBankId,
        hideAnswers,
        stateSaver = listSaver(save = { it.toList() }, restore = { it.toSet() }),
    ) { mutableStateOf<Set<Long>>(emptySet()) }

    LaunchedEffect(effectiveBankId) {
        viewModel.loadBankQuestionCollection(effectiveBankId)
    }

    val allQuestions = collection?.questions.orEmpty()
    val availableTypes = remember(allQuestions) {
        val present = allQuestions.map { it.type }.toSet()
        QuestionType.entries.filter { it in present }
    }
    LaunchedEffect(availableTypes) {
        if (typeFilter != null && typeFilter !in availableTypes) {
            typeFilter = null
        }
    }
    val questions = remember(allQuestions, typeFilter) {
        if (typeFilter == null) allQuestions else allQuestions.filter { it.type == typeFilter }
    }
    val selectedBankName = remember(banks, effectiveBankId) {
        effectiveBankId?.let { id -> banks.firstOrNull { it.id == id }?.name }
    }
    val headerSubtitle = buildString {
        if (selectedBankName != null) {
            append(selectedBankName)
            append(" · ")
        }
        append("${questions.size} 题")
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("背题模式", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.imePadding(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(
                    title = "背题模式",
                    subtitle = headerSubtitle,
                    onBack = onBack,
                )
            }
            if (bankId == null && banks.size > 1) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        LintiFilterChip(
                            selected = selectedBankId == null,
                            onClick = { selectedBankId = null },
                            label = "全部题库",
                            modifier = Modifier.testTag("recite-bank-all"),
                        )
                        banks.forEach { bank ->
                            LintiFilterChip(
                                selected = selectedBankId == bank.id,
                                onClick = { selectedBankId = bank.id },
                                label = bank.name,
                                modifier = Modifier.testTag("recite-bank-${bank.id}"),
                            )
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    LintiFilterChip(
                        selected = hideAnswers,
                        onClick = {
                            hideAnswers = !hideAnswers
                            viewModel.hideReciteAnswers = hideAnswers
                        },
                        label = "默背模式",
                        leadingIcon = if (hideAnswers) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        modifier = Modifier.testTag("recite-hide-answer-toggle"),
                    )
                    if (hideAnswers && revealedIds.isNotEmpty()) {
                        OutlinedActionButton("全部收起", onClick = { revealedIds = emptySet() }, compact = true)
                    }
                    if (availableTypes.size > 1) {
                        LintiFilterChip(
                            selected = typeFilter == null,
                            onClick = { typeFilter = null },
                            label = "全部题型",
                            modifier = Modifier.testTag("recite-type-all"),
                        )
                        availableTypes.forEach { type ->
                            LintiFilterChip(
                                selected = typeFilter == type,
                                onClick = { typeFilter = type },
                                label = type.label,
                                modifier = Modifier.testTag("recite-type-${type.name.lowercase()}"),
                            )
                        }
                    }
                }
            }
            if (questions.isEmpty()) {
                item {
                    EmptyState(
                        title = if (collection?.loading == true) "正在载入" else "暂无可背诵题目",
                        action = if (collection?.loading == true) {
                            null
                        } else {
                            { OutlinedActionButton(text = "返回", onClick = onBack, compact = true) }
                        },
                    )
                }
            } else {
                items(questions, key = { "recite-${it.id}" }, contentType = { "recite_card" }) { question ->
                    val cardShowAnswer = !hideAnswers || question.id in revealedIds
                    ReciteCard(
                        question = question,
                        fontScale = fontScale,
                        showAnswer = cardShowAnswer,
                        onToggleReveal = if (hideAnswers) {
                            {
                                revealedIds = if (question.id in revealedIds) {
                                    revealedIds - question.id
                                } else {
                                    revealedIds + question.id
                                }
                            }
                        } else {
                            null
                        },
                        answerExtra = {
                            AiExplanationSection(
                                questionId = question.id,
                                viewModel = viewModel,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReciteCard(
    question: Question,
    fontScale: FontScale = FontScale.STANDARD,
    showAnswer: Boolean = true,
    onToggleReveal: (() -> Unit)? = null,
    answerExtra: @Composable () -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    val resolved = remember(question) { resolveFlashcardAnswer(question) }
    val correctLabels = (resolved as? FlashcardAnswer.Resolved)?.highlightedLabels.orEmpty()

    // 揭晓后不再把折叠挂在整张卡片上，防止划选文字或点 AI 解析区域时误收起
    LintiCard(
        modifier = Modifier.testTag("recite-card-${question.id}"),
        onClick = if (!showAnswer) onToggleReveal else null,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(question.type.label, color = palette.primary, background = palette.primaryPale)
                if (question.origin == QuestionOrigin.AI_GENERATED) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill("AI 出题", color = palette.aiAccent, background = palette.aiSoft)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "第 ${question.sourceNumber.ifBlank { "—" }} 题",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showAnswer && onToggleReveal != null) {
                    TextButton(
                        onClick = onToggleReveal,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("收起答案", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val sharedStem = question.sharedStem?.trim()?.takeIf { it.isNotEmpty() }
            if (sharedStem != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceContainer)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("recite-shared-stem-${question.id}"),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "共用题干",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                    )
                    SelectionContainer {
                        Text(
                            text = sharedStem,
                            style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale.factor),
                            color = palette.textPrimary,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            SelectionContainer {
                Text(
                    text = question.stem,
                    style = scaledTextStyle(MaterialTheme.typography.bodyLarge, fontScale.factor),
                    color = palette.textPrimary,
                )
            }
            QuestionImages(question.images)
            val displayOptions = question.effectiveOptions()
            if (displayOptions.isNotEmpty() && question.type != QuestionType.ESSAY) {
                Spacer(Modifier.height(9.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    displayOptions.forEach { option ->
                        val highlighted = showAnswer && normalizeOptionLabel(option.label) in correctLabels
                        val rowBg by animateColorAsState(
                            targetValue = if (highlighted) palette.successSoft else palette.surface,
                            animationSpec = tween(160),
                            label = "reciteOptionBg",
                        )
                        val rowText by animateColorAsState(
                            targetValue = if (highlighted) palette.success else palette.textPrimary,
                            animationSpec = tween(160),
                            label = "reciteOptionText",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("recite-option-${question.id}-${option.label}")
                                .semantics { selected = highlighted }
                                .clip(RoundedCornerShape(8.dp))
                                .background(rowBg)
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "${option.label}. ${option.text}",
                                style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale.factor),
                                color = rowText,
                                modifier = Modifier.weight(1f),
                            )
                            if (highlighted) {
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = "正确选项",
                                    tint = palette.success,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .testTag("recite-highlight-${question.id}-${option.label}"),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(9.dp))
            if (showAnswer) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.successSoft)
                        .padding(horizontal = 11.dp, vertical = 8.dp)
                        .testTag("recite-answer-${question.id}"),
                ) {
                    Column {
                        SelectionContainer {
                            Text(
                                text = "${if (question.type == QuestionType.ESSAY) "参考答案" else "答案"}：${displayQuestionAnswer(question)}",
                                style = scaledTextStyle(MaterialTheme.typography.labelMedium, fontScale.factor),
                                color = palette.success,
                            )
                        }
                        if (question.explanation.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            SelectionContainer {
                                LintiMarkdownText(
                                    markdown = question.explanation,
                                    style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale.factor),
                                    color = palette.textPrimary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                ThinDivider()
                Spacer(Modifier.height(10.dp))
                answerExtra()
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceContainer)
                        .padding(horizontal = 11.dp, vertical = 9.dp)
                        .testTag("recite-masked-hint-${question.id}"),
                ) {
                    Text(
                        text = "轻点卡片查看答案与解析",
                        style = scaledTextStyle(MaterialTheme.typography.labelMedium, fontScale.factor),
                        color = palette.textSecondary,
                    )
                }
            }
        }
    }
}

private fun displayQuestionAnswer(question: Question): String = when (question.type) {
    QuestionType.JUDGE -> when (question.answer) {
        "true" -> "正确"
        "false" -> "错误"
        else -> question.answer
    }
    else -> question.answer
}
