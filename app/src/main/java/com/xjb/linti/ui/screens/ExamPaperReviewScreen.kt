package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.ExamPaperQuestion
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.effectiveOptions
import com.xjb.linti.domain.matchesCurrentQuestion
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiMarkdownText
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.AiExplanationSection
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.SimpleProgressBar
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatDateTime
import com.xjb.linti.ui.formatScore
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.bestOnColor
import kotlinx.coroutines.launch

// 回看内容和判分来自交卷快照；仅 AI 解析入口核对实时题库，避免将新题解析贴在旧题上。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamPaperReviewScreen(
    viewModel: LintiViewModel,
    sessionId: Long,
    initialWrongOnly: Boolean,
    onBack: () -> Unit,
    initialUnansweredOnly: Boolean = false,
) {
    DisposableEffect(viewModel) {
        viewModel.setExamPaperReviewVisible(true)
        onDispose { viewModel.setExamPaperReviewVisible(false) }
    }
    val state by viewModel.examPaperReview.collectAsStateWithLifecycle()
    LaunchedEffect(sessionId) { viewModel.loadExamPaperReview(sessionId) }
    val current = state.takeIf { it.sessionId == sessionId }
    val review = current?.review
    val fontScaleState by viewModel.fontScale.collectAsStateWithLifecycle()
    val fontScale = fontScaleState.factor

    var reviewFilter by rememberSaveable {
        mutableStateOf(
            when {
                initialUnansweredOnly -> "unanswered"
                initialWrongOnly -> "wrong"
                else -> "all"
            },
        )
    }
    val unansweredQuestions = review?.questions
        ?.filter { it.outcome == QuestionOutcome.UNANSWERED }
        .orEmpty()
    val visible = when {
        review == null -> emptyList()
        reviewFilter == "wrong" -> review.wrongQuestions
        reviewFilter == "unanswered" -> unansweredQuestions
        else -> review.questions
    }
    val pagerState = rememberPagerState(initialPage = 0) { visible.size }
    // 切换筛选从头看起；本场序号始终按整卷计，不因筛选重新编号
    LaunchedEffect(reviewFilter, sessionId) {
        if (pagerState.currentPage > 0) pagerState.scrollToPage(0)
    }
    val scope = rememberCoroutineScope()
    var showJumpSheet by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "试卷回看",
            subtitle = review?.let { "${it.bankName} · 模拟考试" },
            onBack = onBack,
            actions = {
                val data = review
                if (data != null) {
                    StatusPill(
                        text = "交卷 ${formatDateTime(data.submittedAt)}",
                        color = LocalLintiPalette.current.primary,
                        background = LocalLintiPalette.current.primaryPale,
                    )
                }
            },
        )
        when {
            current == null || current.loading -> {
                ReviewStatusCard(title = "正在载入")
            }
            current.failed -> {
                ReviewStatusCard(
                    title = "试卷读取失败",
                    message = "原卷快照缺失或损坏，请重试。",
                    action = {
                        OutlinedActionButton(
                            text = "重试",
                            onClick = { viewModel.loadExamPaperReview(sessionId) },
                            compact = true,
                        )
                    },
                )
            }
            review == null -> {
                ReviewStatusCard(
                    title = "没有原卷",
                    message = "这场考试没有保存原卷快照。",
                    action = { OutlinedActionButton(text = "返回", onClick = onBack, compact = true) },
                )
            }
            visible.isEmpty() -> {
                if (reviewFilter != "all") {
                    ReviewStatusCard(
                        title = if (reviewFilter == "unanswered") "本场无漏答" else "本场无错题",
                        action = {
                            OutlinedActionButton(text = "看全部试题", onClick = { reviewFilter = "all" }, compact = true)
                        },
                    )
                } else {
                    ReviewStatusCard(title = "原卷没有题目")
                }
            }
            else -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReviewFilterTab(
                        text = "全部试题 ${review.questions.size}",
                        selected = reviewFilter == "all",
                        onClick = { reviewFilter = "all" },
                    )
                    ReviewFilterTab(
                        text = "本场错题 ${review.wrongQuestions.size}",
                        selected = reviewFilter == "wrong",
                        onClick = { reviewFilter = "wrong" },
                    )
                    ReviewFilterTab(
                        text = "漏答 ${unansweredQuestions.size}",
                        selected = reviewFilter == "unanswered",
                        onClick = { reviewFilter = "unanswered" },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val page = pagerState.currentPage.coerceIn(0, visible.lastIndex)
                    Text(
                        text = "${page + 1} / ${visible.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = LocalLintiPalette.current.textSecondary,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(10.dp))
                    SimpleProgressBar(
                        progress = (page + 1f) / visible.size,
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f),
                    key = { visible[it].index },
                ) { page ->
                    ExamPaperQuestionPage(
                        question = visible[page],
                        totalCount = review.questions.size,
                        fontScale = fontScale,
                        viewModel = viewModel,
                    )
                }
                Surface(color = LocalLintiPalette.current.surface, shadowElevation = 0.dp) {
                    Column {
                        ThinDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedActionButton(
                                text = "上一题",
                                enabled = pagerState.currentPage > 0,
                                compact = true,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                    }
                                },
                            )
                            OutlinedActionButton(
                                text = "题目跳转",
                                compact = true,
                                modifier = Modifier.weight(1f),
                                onClick = { showJumpSheet = true },
                            )
                            OutlinedActionButton(
                                text = "下一题",
                                enabled = pagerState.currentPage < visible.lastIndex,
                                compact = true,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    scope.launch {
                                        pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showJumpSheet && review != null && visible.isNotEmpty()) {
        LintiSheet(
            title = when (reviewFilter) {
                "wrong" -> "本场错题（本场序号）"
                "unanswered" -> "本场漏答（本场序号）"
                else -> "全部试题（本场序号）"
            },
            onDismiss = { showJumpSheet = false },
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        visible,
                        key = { _, question -> question.index },
                        contentType = { _, _ -> "review_answer_cell" },
                    ) { index, question ->
                        AnswerGridCell(
                            number = question.index + 1,
                            current = index == pagerState.currentPage,
                            flagged = false,
                            outcome = question.outcome,
                            answered = !question.userAnswer.isNullOrBlank(),
                            onClick = {
                                scope.launch {
                                    pagerState.scrollToPage(index)
                                    showJumpSheet = false
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewStatusCard(
    title: String,
    message: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    EmptyState(
        title = title,
        message = message,
        action = action,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

@Composable
private fun ReviewFilterTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    LintiFilterChip(
        selected = selected,
        onClick = onClick,
        label = text,
        modifier = Modifier.semantics { role = Role.Tab },
    )
}

// Kotlin 2.0 lint 误报：value 已在 producer 内赋值（含 collect 回调）
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun ExamPaperQuestionPage(
    question: ExamPaperQuestion,
    totalCount: Int,
    fontScale: Float,
    viewModel: LintiViewModel,
) {
    val palette = LocalLintiPalette.current
    val current by produceState<Pair<Boolean, Question?>>(false to null, question.questionId, viewModel) {
        viewModel.observeQuestionForExplanation(question.questionId).collect { value = true to it }
    }
    var showLatest by remember(question.questionId) { mutableStateOf(false) }
    val userLetters = AnswerNormalizer.lettersIn(question.userAnswer)
    val correctLetters = AnswerNormalizer.lettersIn(question.correctAnswer)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StatusPill(text = question.type.label, color = palette.primary, background = palette.primaryPale)
            if (question.origin == com.xjb.linti.domain.QuestionOrigin.AI_GENERATED) {
                StatusPill("AI 出题", color = palette.aiAccent, background = palette.aiSoft)
            }
            val outcomeStyle = examPaperOutcomeStyle(question.outcome)
            StatusPill(
                text = outcomeStyle.first,
                color = outcomeStyle.second,
                background = outcomeStyle.third,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "第 ${question.index + 1} 题 / 共 $totalCount 题",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary,
                maxLines = 1,
            )
        }
        val sharedStem = question.sharedStem?.trim()?.takeIf { it.isNotEmpty() }
        if (sharedStem != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceContainer)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("exam-paper-shared-stem"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "共用题干",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
                SelectionContainer {
                    Text(
                        text = sharedStem,
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                        color = palette.textPrimary,
                    )
                }
            }
        }
        SelectionContainer {
            Text(
                text = question.stem,
                style = scaledTextStyle(MaterialTheme.typography.bodyLarge, fontScale),
                color = palette.textPrimary,
            )
        }
        QuestionImages(question.images)
        when (question.type) {
            QuestionType.SINGLE, QuestionType.MULTI -> {
                question.effectiveOptions().forEach { option ->
                    ReadOnlyReviewChoiceRow(
                        badge = option.label,
                        text = option.text,
                        selected = option.label.uppercase() in userLetters,
                        multiSelect = question.type == QuestionType.MULTI,
                        correct = option.label.uppercase() in correctLetters,
                        fontScale = fontScale,
                    )
                }
            }

            QuestionType.JUDGE -> {
                val correctIsTrue = AnswerNormalizer.normalizeJudge(question.correctAnswer) == "true"
                ReadOnlyReviewChoiceRow(
                    badge = "A",
                    text = "正确",
                    selected = question.userAnswer == "true",
                    multiSelect = false,
                    correct = correctIsTrue,
                    fontScale = fontScale,
                )
                ReadOnlyReviewChoiceRow(
                    badge = "B",
                    text = "错误",
                    selected = question.userAnswer == "false",
                    multiSelect = false,
                    correct = !correctIsTrue,
                    fontScale = fontScale,
                )
            }

            QuestionType.FILL, QuestionType.ESSAY -> Unit
        }
        ExamPaperAnswerSummary(question)
        question.explanation?.let { explanation ->
            SectionHeader(title = "解析")
            SelectionContainer {
                LintiMarkdownText(
                    markdown = explanation,
                    style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
                    color = palette.textPrimary,
                )
            }
        }
        val latest = current.second
        if (current.first && latest != null && !question.matchesCurrentQuestion(latest)) {
            LintiCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("题目已修改", color = palette.warning, style = MaterialTheme.typography.labelMedium)
                    OutlinedActionButton(
                        text = "AI 解析",
                        onClick = { showLatest = true },
                        compact = true,
                        modifier = Modifier.testTag("ai-review-latest"),
                    )
                }
            }
        } else if (current.first) {
            AiExplanationSection(question.questionId, viewModel)
        }
    }
    if (showLatest) {
        QuestionExplanationDetail(
            questionId = question.questionId,
            viewModel = viewModel,
            onDismiss = { showLatest = false },
            initialQuestion = current.second,
        )
    }
}

// 试卷回看专用只读选项行：不挂载点击/波纹/单选语义，避免误导用户以为仍可作答
@Composable
private fun ReadOnlyReviewChoiceRow(
    badge: String,
    text: String,
    selected: Boolean,
    multiSelect: Boolean,
    correct: Boolean,
    fontScale: Float,
) {
    val palette = LocalLintiPalette.current
    val bg = when {
        selected && correct -> palette.successSoft
        selected -> palette.errorSoft
        correct -> palette.successSoft.copy(alpha = 0.65f)
        else -> palette.surface
    }
    val borderColor = when {
        selected && correct -> palette.success.copy(alpha = 0.72f)
        selected -> palette.error.copy(alpha = 0.72f)
        correct -> palette.success.copy(alpha = 0.62f)
        else -> palette.line.copy(alpha = 0.45f)
    }
    val ink = when {
        selected && correct -> palette.success
        selected -> palette.error
        correct -> palette.success
        else -> palette.textSecondary
    }
    val badgeBg = when {
        selected && correct -> palette.success
        selected -> palette.error
        correct -> palette.success
        else -> palette.surfaceContainer
    }
    val stateText = when {
        selected && correct -> "，已选，正确"
        selected -> "，已选，错选"
        correct -> "，正确"
        else -> ""
    }
    val shape = RoundedCornerShape(18.dp)
    val badgeShape = if (multiSelect) RoundedCornerShape(10.dp) else CircleShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(bg)
            .border(
                width = if (selected || correct) LintiBorders.selected else LintiBorders.hairline,
                color = borderColor,
                shape = shape,
            )
            .padding(horizontal = 16.dp, vertical = 13.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$badge，$text$stateText"
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(badgeShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = bestOnColor(badgeBg),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = text,
            style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale),
            color = palette.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (selected || correct) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (selected && !correct) Icons.Outlined.Close else Icons.Outlined.Check,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ExamPaperAnswerSummary(question: ExamPaperQuestion) {
    val palette = LocalLintiPalette.current
    val userValueColor = when {
        question.userAnswer.isNullOrBlank() -> palette.textSecondary
        question.outcome == QuestionOutcome.WRONG -> palette.error
        question.outcome == QuestionOutcome.CORRECT -> palette.success
        else -> palette.textPrimary
    }
    LintiCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExamPaperSummaryRow(
                label = "我的作答",
                value = examPaperUserAnswerText(question),
                valueColor = userValueColor,
            )
            ExamPaperSummaryRow(
                label = "正确答案",
                value = examPaperCorrectAnswerText(question),
                valueColor = palette.success,
            )
            ExamPaperSummaryRow(
                label = "得分",
                value = "${formatScore(question.score)} / ${formatScore(question.maxScore)} 分",
                valueColor = palette.primary,
            )
        }
    }
}

@Composable
private fun ExamPaperSummaryRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    val palette = LocalLintiPalette.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
            modifier = Modifier.width(76.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

// 判分状态以文字说明为主，颜色只是辅助（读屏也能区分正确/错误/未做）
@Composable
private fun examPaperOutcomeStyle(outcome: QuestionOutcome): Triple<String, Color, Color> {
    val palette = LocalLintiPalette.current
    return when (outcome) {
        QuestionOutcome.CORRECT -> Triple("正确", palette.success, palette.successSoft)
        QuestionOutcome.WRONG -> Triple("错误", palette.error, palette.errorSoft)
        QuestionOutcome.UNANSWERED -> Triple("未做", palette.textSecondary, palette.surfaceContainer)
    }
}

private fun examPaperUserAnswerText(question: ExamPaperQuestion): String {
    if (question.userAnswer.isNullOrBlank()) return "未做"
    return when (question.type) {
        QuestionType.JUDGE -> when (AnswerNormalizer.normalizeJudge(question.userAnswer)) {
            "true" -> "正确"
            "false" -> "错误"
            else -> question.userAnswer.orEmpty()
        }
        QuestionType.FILL -> question.userAnswer.orEmpty()
        QuestionType.ESSAY -> com.xjb.linti.domain.EssayAnswer.text(question.userAnswer.orEmpty()).ifBlank { "（未输入）" }
        else -> AnswerNormalizer.lettersIn(question.userAnswer).sorted().joinToString(" ")
    }
}

private fun examPaperCorrectAnswerText(question: ExamPaperQuestion): String =
    when (question.type) {
        QuestionType.JUDGE -> when (AnswerNormalizer.normalizeJudge(question.correctAnswer)) {
            "true" -> "正确"
            "false" -> "错误"
            else -> question.correctAnswer
        }
        QuestionType.FILL, QuestionType.ESSAY -> question.correctAnswer
        else -> AnswerNormalizer.lettersIn(question.correctAnswer).sorted().joinToString(" ")
    }

@Composable
internal fun AnswerGridCell(
    number: Int,
    current: Boolean,
    flagged: Boolean,
    outcome: QuestionOutcome?,
    answered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = when (outcome) {
        QuestionOutcome.CORRECT -> LocalLintiPalette.current.successSoft
        QuestionOutcome.WRONG -> LocalLintiPalette.current.errorSoft
        else -> if (answered) LocalLintiPalette.current.primaryPale else LocalLintiPalette.current.background
    }
    val color = when (outcome) {
        QuestionOutcome.CORRECT -> LocalLintiPalette.current.success
        QuestionOutcome.WRONG -> LocalLintiPalette.current.error
        else -> if (answered) LocalLintiPalette.current.primary else LocalLintiPalette.current.textSecondary
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(11.dp))
            .background(background)
            .border(
                width = if (current) 2.dp else 1.dp,
                color = if (current) LocalLintiPalette.current.primary else LocalLintiPalette.current.line,
                shape = RoundedCornerShape(11.dp),
            )
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = buildString {
                    append("第"); append(number); append("题")
                    append(
                        when (outcome) {
                            QuestionOutcome.CORRECT -> "，答对"
                            QuestionOutcome.WRONG -> "，答错"
                            else -> if (answered) "，已答" else "，未做"
                        },
                    )
                    if (current) append("，当前题")
                    if (flagged) append("，已标记")
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = number.toString(),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
        )
        if (flagged) {
            Icon(
                Icons.Outlined.Flag,
                contentDescription = "已标记",
                tint = LocalLintiPalette.current.warning,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(10.dp),
            )
        }
    }
}
