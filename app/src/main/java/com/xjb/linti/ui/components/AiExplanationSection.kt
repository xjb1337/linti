package com.xjb.linti.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.explanation.AiExplanationRecord
import com.xjb.linti.data.explanation.AiFollowUpRole
import com.xjb.linti.domain.FontScale
import com.xjb.linti.ui.AiExplanationRequestState
import com.xjb.linti.ui.AiFollowUpCoordinator
import com.xjb.linti.ui.AiFollowUpMessage
import com.xjb.linti.ui.AiFollowUpPreset
import com.xjb.linti.ui.AiFollowUpThreadState
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.screens.scaledTextStyle
import com.xjb.linti.ui.theme.LintiMotion
import com.xjb.linti.ui.theme.LintiPressIndication
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val LocalAiExplanationSettings = staticCompositionLocalOf<() -> Unit> { {} }

/** 可选全局注入的多轮追问协调器，供 Wave 2 在顶层挂载 viewModel 级持久化实例。 */
val LocalAiFollowUpCoordinator = staticCompositionLocalOf<AiFollowUpCoordinator?> { null }

@Composable
fun AiExplanationSection(
    questionId: Long,
    viewModel: LintiViewModel,
    onSavedToNote: () -> Unit = {},
) {
    val record by remember(viewModel, questionId) { viewModel.observeAiExplanation(questionId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val requestFlow = remember(viewModel, questionId) {
        viewModel.aiExplanationRequests
            .map { it[questionId] ?: AiExplanationRequestState() }
            .distinctUntilChanged()
    }
    val request by requestFlow.collectAsStateWithLifecycle(
        initialValue = viewModel.aiExplanationRequests.value[questionId] ?: AiExplanationRequestState(),
    )
    val fontScale by viewModel.fontScale.collectAsStateWithLifecycle()
    val openSettings = LocalAiExplanationSettings.current
    val coordinator = LocalAiFollowUpCoordinator.current
    val followUpFlow = remember(coordinator, questionId) {
        coordinator?.threads
            ?.map { it[questionId] ?: AiFollowUpThreadState() }
            ?.distinctUntilChanged()
    }
    val followUpState = followUpFlow?.collectAsStateWithLifecycle(
        initialValue = coordinator?.stateFor(questionId) ?: AiFollowUpThreadState(),
    )?.value ?: AiFollowUpThreadState()
    val baseExplanation = record?.explanation?.content

    AiExplanationContent(
        record = record,
        questionId = questionId,
        fontScale = fontScale,
        request = request,
        onGenerate = { viewModel.requestAiExplanation(questionId, openSettings) },
        onDelete = {
            coordinator?.clear(questionId)
            viewModel.deleteAiExplanation(questionId)
        },
        onCancel = { viewModel.cancelAiExplanation(questionId) },
        onAppendToNote = record?.let { current ->
            {
                viewModel.launchTask {
                    if (viewModel.appendAiExplanationToNote(questionId, current.explanation.content)) {
                        onSavedToNote()
                    }
                }
            }
        },
        followUpState = if (coordinator != null) followUpState else null,
        onFollowUpPreset = coordinator?.let { active ->
            { preset ->
                active.sendPreset(
                    questionId = questionId,
                    preset = preset,
                    baseExplanation = baseExplanation,
                    onOpenSettings = openSettings,
                )
            }
        },
        onFollowUpSend = coordinator?.let { active ->
            { prompt ->
                active.sendFollowUp(
                    questionId = questionId,
                    prompt = prompt,
                    baseExplanation = baseExplanation,
                    onOpenSettings = openSettings,
                )
            }
        },
        onFollowUpRetry = coordinator?.let { active ->
            {
                active.retry(
                    questionId = questionId,
                    baseExplanation = baseExplanation,
                    onOpenSettings = openSettings,
                )
            }
        },
        onSaveFollowUpToNote = { content ->
            viewModel.launchTask {
                if (viewModel.appendAiExplanationToNote(questionId, content)) {
                    onSavedToNote()
                }
            }
        },
        onClearFollowUp = coordinator?.let { active -> { active.clear(questionId) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiExplanationContent(
    record: AiExplanationRecord?,
    questionId: Long = 0L,
    fontScale: FontScale = FontScale.STANDARD,
    request: AiExplanationRequestState,
    onGenerate: () -> Unit,
    onDelete: () -> Unit,
    onAppendToNote: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    followUpState: AiFollowUpThreadState? = null,
    onFollowUpPreset: ((AiFollowUpPreset) -> Unit)? = null,
    onFollowUpSend: ((String) -> Unit)? = null,
    onFollowUpRetry: (() -> Unit)? = null,
    onSaveFollowUpToNote: ((String) -> Unit)? = null,
    onClearFollowUp: (() -> Unit)? = null,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    var confirmDelete by remember(questionId) { mutableStateOf(false) }
    if (record == null && !request.loading && request.error == null) {
        val generateInteraction = remember { MutableInteractionSource() }
        val generatePressModifier = rememberAiPillPressModifier(generateInteraction)
        Surface(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onGenerate()
            },
            interactionSource = generateInteraction,
            shape = CircleShape,
            color = palette.aiSoft,
            modifier = Modifier
                .fillMaxWidth()
                .then(generatePressModifier)
                .heightIn(min = 48.dp)
                .testTag("ai-explanation-generate"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "AI 解析",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.aiAccent,
                )
            }
        }
        return
    }
    val followUpEnabled = record != null && onFollowUpSend != null
    LintiCard(
        modifier = Modifier.fillMaxWidth().testTag("ai-explanation-card"),
        containerColor = palette.surface,
        borderColor = palette.aiAccent.copy(alpha = 0.22f),
        shapeRadius = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.aiSoft)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = palette.aiAccent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "AI 解析",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = palette.aiAccent,
                )
                if (record != null) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = record.explanation.model,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            if (record?.stale == true) Text("题目已修改", style = MaterialTheme.typography.labelMedium, color = palette.warning)
            if (record != null) {
                SelectionContainer {
                    LintiMarkdownText(
                        markdown = record.explanation.content,
                        style = scaledTextStyle(MaterialTheme.typography.bodyMedium, fontScale.factor),
                        color = palette.textPrimary,
                    )
                }
            }
            AnimatedVisibility(
                visible = request.loading,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("ai-explanation-loading"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = palette.aiAccent,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "正在生成解析…",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        if (onCancel != null) {
                            TextButton(
                                onClick = onCancel,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("ai-explanation-cancel"),
                            ) {
                                Text("取消", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
                            }
                        }
                    }
                    LintiPulseSkeleton(modifier = Modifier.fillMaxWidth().height(13.dp))
                    LintiPulseSkeleton(modifier = Modifier.fillMaxWidth(0.86f).height(13.dp))
                    LintiPulseSkeleton(modifier = Modifier.fillMaxWidth(0.62f).height(13.dp))
                }
            }
            request.error?.let {
                Text(
                    it.message,
                    color = palette.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("ai-explanation-error"),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val regenInteraction = remember { MutableInteractionSource() }
                val regenPressModifier = rememberAiPillPressModifier(regenInteraction, enabled = !request.loading)
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onGenerate()
                    },
                    interactionSource = regenInteraction,
                    enabled = !request.loading,
                    shape = CircleShape,
                    color = palette.surfaceContainer,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .then(regenPressModifier)
                        .heightIn(min = 48.dp)
                        .testTag("ai-explanation-generate"),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (record == null) "AI 解析" else "重新生成",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (request.loading) palette.textTertiary else palette.textPrimary,
                            maxLines = 1,
                        )
                    }
                }
                if (record != null && onAppendToNote != null) {
                    val saveNoteInteraction = remember { MutableInteractionSource() }
                    val saveNotePressModifier = rememberAiPillPressModifier(saveNoteInteraction, enabled = !request.loading)
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onAppendToNote()
                        },
                        interactionSource = saveNoteInteraction,
                        enabled = !request.loading,
                        shape = CircleShape,
                        color = palette.primarySoft,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .then(saveNotePressModifier)
                            .heightIn(min = 48.dp)
                            .testTag("ai-explanation-save-note"),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "存入笔记",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (request.loading) palette.textTertiary else palette.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (record != null) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        enabled = !request.loading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .heightIn(min = 48.dp)
                            .testTag("ai-explanation-delete"),
                    ) {
                        Text("删除", style = MaterialTheme.typography.labelMedium, color = palette.error)
                    }
                }
            }

            if (followUpEnabled) {
                val thread = followUpState ?: AiFollowUpThreadState()
                ThinDivider()
                AiFollowUpPanel(
                    questionId = questionId,
                    fontScale = fontScale.factor,
                    state = thread,
                    disabled = request.loading || thread.loading,
                    onPreset = { preset ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (onFollowUpPreset != null) {
                            onFollowUpPreset(preset)
                        } else {
                            onFollowUpSend(preset.prompt)
                        }
                    },
                    onSend = onFollowUpSend,
                    onRetry = onFollowUpRetry,
                    onSaveToNote = onSaveFollowUpToNote,
                    onClear = onClearFollowUp,
                )
            }
        }
    }

    if (confirmDelete) {
        LintiConfirmationSheet(
            title = "删除这条 AI 解析？",
            message = "删除后将同时清空本题的追问对话记录，无法撤销。",
            confirmLabel = "确认删除",
            danger = true,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiFollowUpPanel(
    questionId: Long,
    fontScale: Float,
    state: AiFollowUpThreadState,
    disabled: Boolean,
    onPreset: (AiFollowUpPreset) -> Unit,
    onSend: (String) -> Unit,
    onRetry: (() -> Unit)?,
    onSaveToNote: ((String) -> Unit)?,
    onClear: (() -> Unit)?,
) {
    val palette = LocalLintiPalette.current
    val haptic = LocalHapticFeedback.current
    val coordinator = LocalAiFollowUpCoordinator.current
    var draft by remember(questionId, coordinator) { mutableStateOf(coordinator?.draftFor(questionId).orEmpty()) }
    fun changeDraft(text: String) {
        draft = text
        coordinator?.updateDraft(questionId, text)
    }
    var confirmClear by remember(questionId) { mutableStateOf(false) }

    fun submitDraft() {
        val text = draft.trim()
        if (text.isEmpty() || disabled) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onSend(text)
        changeDraft("")
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("ai-followup-panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                AiFollowUpPreset.entries.forEach { preset ->
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = LintiPressIndication.Button,
                                enabled = !disabled,
                                role = Role.Button,
                            ) { onPreset(preset) }
                            .testTag("ai-followup-preset-${preset.name}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.aiSoft)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (disabled) palette.textTertiary else palette.aiAccent,
                            )
                        }
                    }
                }
            }
            if (state.messages.isNotEmpty() && !state.loading && onClear != null) {
                TextButton(
                    onClick = { confirmClear = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("ai-followup-clear"),
                ) {
                    Text("清空", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                }
            }
        }

        if (confirmClear && onClear != null) {
            LintiConfirmationSheet(
                title = "清空追问对话？",
                message = "清空后本题的多轮追问记录将不可恢复。",
                confirmLabel = "确认清空",
                danger = true,
                onDismiss = { confirmClear = false },
                onConfirm = {
                    confirmClear = false
                    changeDraft("")
                    onClear()
                },
            )
        }

        if (state.messages.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.messages.forEach { message ->
                    AiFollowUpBubble(
                        message = message,
                        fontScale = fontScale,
                        onSaveToNote = if (message.role == AiFollowUpRole.ASSISTANT) onSaveToNote else null,
                    )
                }
            }
        }

        if (state.loading && state.messages.lastOrNull()?.isStreaming != true) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("ai-followup-loading"),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.aiAccent,
                )
                Spacer(Modifier.width(8.dp))
                Text("正在思考…", style = MaterialTheme.typography.labelMedium, color = palette.textSecondary)
            }
        }

        state.error?.let { error ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.errorSoft)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = error.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.error,
                    modifier = Modifier.weight(1f).testTag("ai-followup-error"),
                )
                if (state.canRetry && onRetry != null) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ai-followup-retry"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("重试", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = ::changeDraft,
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai-followup-input"),
                placeholder = {
                    Text(
                        "继续追问这道题…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textTertiary,
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.textPrimary),
                maxLines = 3,
                enabled = !disabled,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submitDraft() }),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = palette.aiAccent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedContainerColor = palette.surfaceLow,
                    unfocusedContainerColor = palette.surfaceContainer,
                    cursorColor = palette.aiAccent,
                ),
            )
            val canSend = !disabled && draft.isNotBlank()
            IconButton(
                onClick = ::submitDraft,
                enabled = canSend,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (canSend) palette.primary else palette.surfaceContainer)
                    .testTag("ai-followup-send"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "发送追问",
                    tint = if (canSend) palette.onPrimary else palette.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun AiFollowUpBubble(
    message: AiFollowUpMessage,
    fontScale: Float,
    onSaveToNote: ((String) -> Unit)?,
) {
    val palette = LocalLintiPalette.current
    val isUser = message.role == AiFollowUpRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (isUser) {
            Box(
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomStart = 14.dp, bottomEnd = 14.dp))
                    .background(palette.primarySoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("ai-followup-user-${message.id}"),
            ) {
                Text(
                    text = message.presetLabel ?: message.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.primary,
                    fontWeight = if (message.presetLabel != null) FontWeight.Medium else FontWeight.Normal,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                    .background(palette.surfaceContainer)
                    .padding(horizontal = 13.dp, vertical = 10.dp)
                    .testTag("ai-followup-assistant-${message.id}"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SelectionContainer {
                    LintiMarkdownText(
                        markdown = message.content,
                        style = scaledTextStyle(MaterialTheme.typography.bodySmall, fontScale),
                        color = palette.textPrimary,
                    )
                }
                if (onSaveToNote != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = LintiPressIndication.Button,
                                ) { onSaveToNote(message.content) }
                                .padding(horizontal = 4.dp)
                                .testTag("ai-followup-save-note-${message.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.surface)
                                    .border(1.dp, palette.line.copy(alpha = 0.7f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.NoteAdd,
                                    contentDescription = null,
                                    tint = palette.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "存入笔记",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberAiPillPressModifier(
    interaction: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && enabled) LintiMotion.ButtonPressScale else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "ai pill press scale",
    )
    val alpha by animateFloatAsState(
        if (pressed && enabled) LintiMotion.PressAlpha else 1f,
        tween(LintiMotion.PressMillis, easing = LintiMotion.EaseOut),
        label = "ai pill press alpha",
    )
    return Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
        this.alpha = alpha
    }
}
