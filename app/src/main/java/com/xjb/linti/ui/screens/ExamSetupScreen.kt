package com.xjb.linti.ui.screens

import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.theme.LocalLintiPalette
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import androidx.compose.ui.platform.LocalFocusManager
import com.xjb.linti.ui.components.EditableNumberStepper
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.SettingSwitchRow
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.formatScore
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExamSetupScreen(
    viewModel: LintiViewModel,
    bankId: Long,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val examDrafts by viewModel.examDrafts.collectAsStateWithLifecycle()
    var config by remember(bankId) { mutableStateOf<ExamConfig?>(null) }
    var available by remember(bankId) { mutableStateOf<Map<QuestionDisplayType, Int>>(emptyMap()) }
    var countInputs by remember(bankId) { mutableStateOf<Map<QuestionDisplayType, String>>(emptyMap()) }
    var pointsInputs by remember(bankId) { mutableStateOf<Map<QuestionDisplayType, String>>(emptyMap()) }
    var passScoreText by remember(bankId) { mutableStateOf("60") }
    var starting by remember(bankId) { mutableStateOf(false) }
    var showDiscardConfirm by remember(bankId) { mutableStateOf(false) }
    var skippedMasteredCount by remember(bankId) { mutableStateOf(0) }
    var lastTotalPoints by remember(bankId) { mutableStateOf<Double?>(null) }
    val bankName = banks.firstOrNull { it.id == bankId }?.name ?: "题库"

    LaunchedEffect(bankId) {
        val setup = viewModel.examSetupData(bankId)
        val rules = viewModel.examRules.value
        skippedMasteredCount = viewModel.skippedMasteredExamCount(bankId)
        available = QuestionDisplayType.entries.associateWith { setup.countAvailable(it) }
        countInputs = QuestionDisplayType.entries.associateWith { setup.config.countFor(it).toString() }
        pointsInputs = QuestionDisplayType.entries.associateWith { formatScore(setup.config.pointsFor(it)) }
        config = setup.config.copy(
            shuffleOptions = rules.shuffleOptions,
            wrongFirst = rules.wrongFirst,
            unansweredFirst = rules.unansweredFirst,
            showAnswerAfterAnswer = rules.showAnswerAfterAnswer,
            multiSelectRule = rules.multiSelectRule,
        )
        passScoreText = formatScore(setup.config.passScore)
    }

    val currentConfig = config
    if (currentConfig == null || examDrafts == null) {
        Column {
            LintiPageHeader(modifier = Modifier.padding(horizontal = 16.dp), title = "模拟考试", onBack = onBack)
            EmptyState(
                title = "正在准备组卷",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        return
    }

    val draft = examDrafts?.firstOrNull { it.bankId == bankId }
    if (draft != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(modifier = Modifier.padding(horizontal = 16.dp), title = "模拟考试", subtitle = "题库：$bankName", onBack = onBack)
            LintiCard(modifier = Modifier.padding(20.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("未完成的考试", style = MaterialTheme.typography.titleMedium)
                    PrimaryActionButton(
                        text = "继续考试",
                        enabled = !starting,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            viewModel.launchTask {
                                starting = true
                                try {
                                    val result = viewModel.resumeExam(bankId)
                                    if (result.started) onQuiz()
                                    else viewModel.showMessage(result.message ?: "无法继续考试")
                                } finally {
                                    starting = false
                                }
                            }
                        },
                    )
                    TextButton(
                        enabled = !starting,
                        onClick = { showDiscardConfirm = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = LocalLintiPalette.current.error,
                        ),
                    ) {
                        Text("放弃本场", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (showDiscardConfirm) {
            LintiConfirmationSheet("放弃本场考试？", "未交卷的作答将被删除。", "放弃", danger = true, confirmEnabled = !starting,
                onDismiss = { showDiscardConfirm = false }, onConfirm = {
                    viewModel.launchTask {
                        starting = true
                        try {
                            if (viewModel.discardExamDraft(draft.draftId)) showDiscardConfirm = false
                        } finally { starting = false }
                    }
                })
        }
        return
    }

    val counts = QuestionDisplayType.entries.associateWith { displayType ->
        ExamInputValidation.count(countInputs[displayType].orEmpty(), available[displayType] ?: 0)
    }
    val points = QuestionDisplayType.entries.associateWith { displayType ->
        ExamInputValidation.points(pointsInputs[displayType].orEmpty())
    }
    val countsValid = counts.values.all { it != null }
    val formConfig = if (countsValid && points.values.all { it != null }) {
        QuestionDisplayType.entries.fold(currentConfig) { current, displayType ->
            current.withCount(displayType, counts.getValue(displayType)!!)
                .withPoints(displayType, points.getValue(displayType)!!)
        }
    } else null
    val availableQuestionCount = if (countsValid) counts.values.sumOf { it!! } else null
    val availableTotalPoints = formConfig?.totalPoints
    val enteredPassScore = passScoreText.toDoubleOrNull()
    val invalidPassScore = enteredPassScore == null || !enteredPassScore.isFinite() ||
        enteredPassScore < 0.0 || (availableTotalPoints != null && enteredPassScore > availableTotalPoints)

    LaunchedEffect(availableTotalPoints) {
        val total = availableTotalPoints ?: return@LaunchedEffect
        if (lastTotalPoints == total) return@LaunchedEffect
        lastTotalPoints = total
        val autoPassScore = (total * 0.6).roundToInt()
        passScoreText = autoPassScore.toString()
        config = config?.copy(passScore = autoPassScore.toDouble())
    }

    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "模拟考试",
            subtitle = "题库：$bankName",
            onBack = onBack,
            actions = {
                StatusPill("自定义组卷", color = LocalLintiPalette.current.primary, background = LocalLintiPalette.current.primaryPale)
            },
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (available.values.all { it == 0 }) {
                item {
                    EmptyState(
                        title = "暂无可组卷题目",
                        message = if (skippedMasteredCount > 0) {
                            "已自动跳过 $skippedMasteredCount 道已斩题，可在学习设置中关闭跳过已斩题"
                        } else {
                            null
                        },
                        action = {
                            OutlinedActionButton(text = "返回题库", onClick = onBack, compact = true)
                        },
                    )
                }
            }
            item(key = "exam-presets", contentType = "presets") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10 to 10, 30 to 30, 60 to 90).forEach { (size, minutes) ->
                            LintiFilterChip(
                                label = "$size 题 · $minutes 分",
                                selected = availableQuestionCount == size && currentConfig.durationMinutes == minutes,
                                enabled = available.values.sum() >= size,
                                onClick = {
                                    val requested = available.mapValues { 0 }.toMutableMap()
                                    repeat(size) {
                                        val type = available.keys.filter { requested.getValue(it) < available.getValue(it) }
                                            .minBy { requested.getValue(it).toDouble() / available.getValue(it) }
                                        requested[type] = requested.getValue(type) + 1
                                    }
                                    countInputs = requested.mapValues { it.value.toString() }
                                    config = currentConfig.copy(durationMinutes = minutes)
                                },
                            )
                        }
                    }
                    Text(
                        text = if (skippedMasteredCount > 0) {
                            "按可用题量分配，预设及格线为总分的 60% · 已跳过 $skippedMasteredCount 道已斩题"
                        } else {
                            "按可用题量分配，预设及格线为总分的 60%"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalLintiPalette.current.textSecondary,
                    )
                }
            }
            item {
                SectionHeader(title = "题型与分值", trailing = "共 ${availableQuestionCount ?: "—"} 题")
            }
            item {
                LintiCard {
                    Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "题量",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(86.dp),
                            )
                            Text(
                                text = "每题（分）",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(86.dp),
                            )
                        }
                        QuestionDisplayType.entries.filter { (available[it] ?: 0) > 0 }.forEach { displayType ->
                            ExamTypeRow(
                                displayType = displayType,
                                countText = countInputs[displayType].orEmpty(),
                                available = available[displayType] ?: 0,
                                pointsText = pointsInputs[displayType].orEmpty(),
                                countValid = counts[displayType] != null,
                                pointsValid = points[displayType] != null,
                                onCountChange = { input ->
                                    countInputs = countInputs + (displayType to input)
                                },
                                onPointsChange = { input ->
                                    pointsInputs = pointsInputs + (displayType to input)
                                },
                            )
                        }
                        ThinDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "试卷总分",
                                style = MaterialTheme.typography.titleMedium,
                                color = LocalLintiPalette.current.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${availableTotalPoints?.let(::formatScore) ?: "—"} 分",
                                style = MaterialTheme.typography.titleLarge,
                                color = LocalLintiPalette.current.primary,
                            )
                        }
                    }
                }
            }
            item {
                SectionHeader(title = "时间与及格线")
            }
            item {
                LintiCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "考试时长",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LocalLintiPalette.current.textPrimary,
                                )
                            }
                            Counter(
                                value = currentConfig.durationMinutes,
                                suffix = " 分钟",
                                min = 5,
                                max = 240,
                                step = 5,
                                onClamped = { _, clamped ->
                                    viewModel.showMessage("考试时长需在 5～240 分钟内，已调整为 $clamped 分钟")
                                },
                                onChange = {
                                    config = currentConfig.copy(durationMinutes = it)
                                },
                            )
                        }
                        ThinDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "及格分",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LocalLintiPalette.current.textPrimary,
                                )
                                Text(
                                    text = "满分 ${availableTotalPoints?.let(::formatScore) ?: "—"} 分",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalLintiPalette.current.textSecondary,
                                )
                            }
                            OutlinedTextField(
                                value = passScoreText,
                                onValueChange = { input ->
                                    passScoreText = input.filter { it.isDigit() || it == '.' }
                                    passScoreText.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { score ->
                                        config = currentConfig.copy(passScore = score)
                                    }
                                },
                                modifier = Modifier.width(114.dp),
                                singleLine = true,
                                isError = invalidPassScore,
                                suffix = { Text("分") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                textStyle = MaterialTheme.typography.bodyMedium,
                                shape = RoundedCornerShape(10.dp),
                            )
                        }
                        if (invalidPassScore) {
                            Text(
                                text = if (enteredPassScore == null || !enteredPassScore.isFinite()) {
                                    "请输入有效及格分"
                                } else {
                                    "及格分不能超过满分"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.error,
                            )
                        }
                    }
                }
            }
            item {
                SectionHeader(title = "组卷与判分规则")
            }
            item {
                LintiCard {
                    Column {
                        SettingSwitchRow(
                            title = "选项乱序",
                            checked = currentConfig.shuffleOptions,
                            onCheckedChange = {
                                val updated = currentConfig.copy(shuffleOptions = it)
                                config = updated
                                viewModel.saveExamRules(updated)
                            },
                        )
                        ThinDivider()
                        SettingSwitchRow(
                            title = "错题优先",
                            checked = currentConfig.wrongFirst,
                            onCheckedChange = {
                                val updated = currentConfig.copy(wrongFirst = it)
                                config = updated
                                viewModel.saveExamRules(updated)
                            },
                        )
                        ThinDivider()
                        SettingSwitchRow(
                            title = "未做优先",
                            checked = currentConfig.unansweredFirst,
                            onCheckedChange = {
                                val updated = currentConfig.copy(unansweredFirst = it)
                                config = updated
                                viewModel.saveExamRules(updated)
                            },
                        )
                        ThinDivider()
                        SettingSwitchRow(
                            title = "答后立即显示答案",
                            checked = currentConfig.showAnswerAfterAnswer,
                            onCheckedChange = {
                                val updated = currentConfig.copy(showAnswerAfterAnswer = it)
                                config = updated
                                viewModel.saveExamRules(updated)
                            },
                        )
                        Text(
                            if (currentConfig.showAnswerAfterAnswer) "即时反馈 · 提交后可查看解析"
                            else "严格模考 · 交卷后查看答案，已填写的简答题需自评",
                            style = MaterialTheme.typography.labelMedium,
                            color = LocalLintiPalette.current.textSecondary,
                        )
                        if ((available[QuestionDisplayType.MULTI] ?: 0) > 0) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "多选计分",
                                style = MaterialTheme.typography.labelMedium,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                            Spacer(Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                MultiSelectRule.entries.forEach { rule ->
                                    LintiFilterChip(
                                        selected = currentConfig.multiSelectRule == rule,
                                        onClick = {
                                            val updated = currentConfig.copy(multiSelectRule = rule)
                                            config = updated
                                            viewModel.saveExamRules(updated)
                                        },
                                        label = rule.label,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Surface(color = LocalLintiPalette.current.surface, shadowElevation = 0.dp) {
            Column {
                ThinDivider()
                val focusManager = LocalFocusManager.current
                PrimaryActionButton(
                    text = if (starting) "正在组卷…" else "开始考试 · " + (availableQuestionCount ?: "—") + " 题",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 11.dp),
                    enabled = !starting && formConfig != null && (availableQuestionCount ?: 0) > 0 && !invalidPassScore,
                    icon = Icons.Outlined.TaskAlt,
                    onClick = {
                        focusManager.clearFocus()
                        val configToStart = formConfig
                        val scoreToStart = enteredPassScore
                        if (configToStart != null && scoreToStart != null && !invalidPassScore) {
                            viewModel.saveExamRules(configToStart)
                            viewModel.launchTask {
                                starting = true
                                try {
                                    val result = viewModel.startExam(bankId, configToStart.copy(passScore = scoreToStart))
                                    if (result.started) {
                                        if (result.warnings.isNotEmpty()) {
                                            viewModel.showMessage(result.warnings.joinToString("；"))
                                        }
                                        onQuiz()
                                    } else {
                                        val refreshed = viewModel.examSetupData(bankId)
                                        skippedMasteredCount = viewModel.skippedMasteredExamCount(bankId)
                                        available = QuestionDisplayType.entries.associateWith { refreshed.countAvailable(it) }
                                        viewModel.showMessage(result.message ?: "无法开始考试")
                                    }
                                } finally {
                                    starting = false
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ExamTypeRow(
    displayType: QuestionDisplayType,
    countText: String,
    available: Int,
    pointsText: String,
    countValid: Boolean,
    pointsValid: Boolean,
    onCountChange: (String) -> Unit,
    onPointsChange: (String) -> Unit,
) {
    val palette = LocalLintiPalette.current
    val isXPair = displayType == QuestionDisplayType.X_PAIR
    val (xPairFg, xPairBg) = xPairColors(palette)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (isXPair) {
                    StatusPill(
                        text = displayType.shortLabel,
                        color = xPairFg,
                        background = xPairBg,
                    )
                } else {
                    Text(
                        text = displayType.shortLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                    )
                }
                Text(
                    text = "可用 $available 题",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
            }
            OutlinedTextField(
                value = countText,
                onValueChange = onCountChange,
                modifier = Modifier.width(86.dp).semantics { contentDescription = "${displayType.shortLabel}题量" },
                singleLine = true,
                isError = !countValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center),
                shape = RoundedCornerShape(10.dp),
            )
            OutlinedTextField(
                value = pointsText,
                onValueChange = onPointsChange,
                modifier = Modifier.width(86.dp).semantics { contentDescription = "${displayType.shortLabel}每题分值" },
                singleLine = true,
                isError = !pointsValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center),
                shape = RoundedCornerShape(10.dp),
            )
        }
        if (!countValid || !pointsValid) {
            val errors = buildList {
                if (!countValid) add("题量需为 0～$available 的整数")
                if (!pointsValid) add("每题 0.5～10 分，间隔 0.5 分")
            }
            Text(
                text = errors.joinToString("；"),
                style = MaterialTheme.typography.labelSmall,
                color = palette.error,
            )
        }
    }
}

@Composable
private fun Counter(
    value: Int,
    suffix: String,
    min: Int,
    max: Int,
    step: Int,
    modifier: Modifier = Modifier,
    onClamped: ((requested: Int, clamped: Int) -> Unit)? = null,
    onChange: (Int) -> Unit,
) {
    EditableNumberStepper(
        value = value,
        min = min,
        max = max,
        step = step,
        suffix = suffix,
        active = true,
        onValueChange = onChange,
        onClamped = onClamped,
        decrementDescription = "减少",
        incrementDescription = "增加",
        buttonSize = 30.dp,
        minValueWidth = 34.dp,
        maxValueWidth = 46.dp,
        framed = true,
        modifier = modifier,
    )
}
