package com.xjb.linti.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.Chapter
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionDraftEditor
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.findActivity
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.util.UUID

@Composable
fun QuestionEditScreen(
    viewModel: LintiViewModel,
    questionId: Long,
    onBack: () -> Unit,
    newBankId: Long? = null,
) {
    val sessionKey = questionId to newBankId
    val sessionToken = rememberSaveable(questionId, newBankId) { UUID.randomUUID().toString() }
    val sessionState by viewModel.questionEditSession.collectAsStateWithLifecycle()
    val session = sessionState?.takeIf { it.key == sessionKey && it.sessionToken == sessionToken }
    val draft = session?.draft
    val chapterId = session?.chapterId
    val bankId = session?.bankId
    val loading = session?.loading ?: true
    val addingImage = session?.addingImage ?: false
    val saveLocked = session?.saving == true || session?.saved == true
    val original = session?.original
    val isDirty = draft != null && !loading && !saveLocked && if (original != null) {
        draft.stem != original.stem ||
            draft.type != original.type ||
            draft.answer != original.answer ||
            draft.explanation != original.explanation ||
            draft.options != original.options ||
            draft.acceptedAnswers != original.acceptedAnswers ||
            draft.knowledgePoint != original.knowledgePoint ||
            draft.tags != original.tags ||
            draft.images != original.images ||
            draft.needsReview != original.needsReview ||
            bankId != original.bankId ||
            chapterId != original.chapterId
    } else {
        draft.stem.isNotBlank() ||
            draft.answer.isNotBlank() ||
            draft.explanation.isNotBlank() ||
            draft.images.isNotEmpty() ||
            draft.options.any { it.text.isNotBlank() } ||
            !draft.knowledgePoint.isNullOrBlank() ||
            !draft.tags.isNullOrBlank() ||
            chapterId != null
    }

    var chapters by remember { mutableStateOf<List<Chapter>>(emptyList()) }
    var chapterMenu by remember { mutableStateOf(false) }
    var bankMenu by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraReady by rememberSaveable { mutableStateOf(false) }

    val handleBack = {
        if (isDirty) confirmDiscard = true else onBack()
    }
    BackHandler(enabled = isDirty, onBack = handleBack)

    LaunchedEffect(questionId, newBankId, sessionToken) {
        viewModel.ensureQuestionEditSession(questionId, newBankId, sessionToken)
    }

    DisposableEffect(questionId, newBankId, sessionToken) {
        onDispose {
            if (context.findActivity()?.isChangingConfigurations != true) {
                cameraPath?.let { java.io.File(it).delete() }
                viewModel.closeQuestionEditSession(sessionKey, sessionToken)
            }
        }
    }

    fun addImage(uri: Uri, cameraFile: java.io.File? = null) {
        if (cameraPath == cameraFile?.absolutePath) cameraPath = null
        viewModel.addQuestionEditImage(sessionKey, sessionToken, uri, cameraFile)
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { addImage(it) }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { addImage(it) }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success && cameraPath != null) cameraReady = true
        else {
            cameraPath?.let { java.io.File(it).delete() }
            cameraPath = null
            cameraReady = false
        }
    }
    LaunchedEffect(cameraReady, draft) {
        val path = cameraPath
        if (cameraReady && draft != null && path != null) {
            cameraReady = false
            val file = java.io.File(path)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            addImage(uri, file)
        }
    }

    val banks by viewModel.banks.collectAsStateWithLifecycle()
    LaunchedEffect(bankId) {
        val selected = bankId
        chapters = if (selected != null) viewModel.getChapters(selected) else emptyList()
    }

    val savedEventToken = session?.savedEventToken ?: 0L
    LaunchedEffect(savedEventToken) {
        if (savedEventToken > 0L) {
            viewModel.consumeQuestionEditSavedEvent(sessionKey, sessionToken, savedEventToken)
            onBack()
        }
    }

    fun save() {
        viewModel.saveQuestionEditSession(sessionKey, sessionToken)
    }

    val palette = LocalLintiPalette.current
    Column(modifier = Modifier.fillMaxSize().imePadding()) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = LintiSpacing.md),
            title = if (newBankId != null) "新增题目" else "编辑题目",
            onBack = handleBack,
        )
        when {
            loading || saveLocked -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val status = when {
                        loading -> "加载中…"
                        session?.saved == true -> "已保存"
                        else -> "保存中…"
                    }
                    Text(status, style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                }
            }
            draft == null -> {
                EmptyState(
                    title = "题目不存在",
                    message = "该题可能已被删除。",
                    modifier = Modifier.padding(LintiSpacing.md),
                    action = {
                        OutlinedActionButton(text = "返回", onClick = onBack)
                    },
                )
            }
            else -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(LintiSpacing.md),
                ) {
                    if (newBankId == null) {
                        Box {
                            OutlinedButton(
                                onClick = { bankMenu = true },
                                modifier = Modifier.fillMaxWidth().testTag("question-bank-picker"),
                                shape = RoundedCornerShape(LintiRadius.md),
                            ) {
                                Text("所属题库：" + (banks.firstOrNull { it.id == bankId }?.name ?: "当前题库"))
                            }
                            DropdownMenu(
                                expanded = bankMenu,
                                onDismissRequest = { bankMenu = false },
                                shape = RoundedCornerShape(LintiRadius.md),
                                containerColor = palette.surface,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                border = BorderStroke(LintiBorders.hairline, palette.line),
                            ) {
                                banks.forEach { bank ->
                                    DropdownMenuItem(
                                        text = { Text(bank.name) },
                                        onClick = {
                                            viewModel.updateQuestionEditLocation(sessionKey, sessionToken, bank.id, null)
                                            bankMenu = false
                                        },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(LintiSpacing.sm))
                    }
                    Box {
                        OutlinedButton(
                            onClick = { chapterMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(LintiRadius.md),
                        ) {
                            Text("章节：" + (chapters.firstOrNull { it.id == chapterId }?.name ?: "未分类"))
                        }
                        DropdownMenu(
                            expanded = chapterMenu,
                            onDismissRequest = { chapterMenu = false },
                            shape = RoundedCornerShape(LintiRadius.md),
                            containerColor = palette.surface,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            border = BorderStroke(LintiBorders.hairline, palette.line),
                        ) {
                            (listOf(null to "未分类") + chapters.map { it.id to it.name }).forEach { (id, name) ->
                                DropdownMenuItem(
                                    text = { Text(name) },
                                    onClick = {
                                        viewModel.updateQuestionEditLocation(sessionKey, sessionToken, bankId, id)
                                        chapterMenu = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(LintiSpacing.sm))
                    QuestionDraftEditor(
                        draft = draft,
                        index = 0,
                        onChange = { viewModel.updateQuestionEditDraft(sessionKey, sessionToken, it) },
                        editImages = true,
                        editorKey = questionId to sessionToken,
                        imageControls = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val enabled = !addingImage && draft.images.size < 4
                                OutlinedButton(
                                    enabled = enabled,
                                    shape = RoundedCornerShape(LintiRadius.md),
                                    onClick = {
                                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    },
                                ) { Text("相册") }
                                OutlinedButton(
                                    enabled = enabled,
                                    shape = RoundedCornerShape(LintiRadius.md),
                                    onClick = { filePicker.launch(arrayOf("image/*")) },
                                ) { Text("文件") }
                                OutlinedButton(
                                    enabled = enabled,
                                    shape = RoundedCornerShape(LintiRadius.md),
                                    onClick = {
                                        val directory = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
                                        val file = java.io.File.createTempFile("question-", ".jpg", directory)
                                        cameraPath = file.absolutePath
                                        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
                                    },
                                ) { Text("拍照") }
                            }
                        },
                    )
                    Spacer(Modifier.height(LintiSpacing.xs))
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
                                text = "保存",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !saveLocked && !addingImage,
                                onClick = { save() },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        LintiConfirmationSheet(
            title = "放弃未保存的修改？",
            message = "离开后未保存的修改将丢失。",
            confirmLabel = "放弃修改",
            danger = true,
            onDismiss = { confirmDiscard = false },
            onConfirm = {
                confirmDiscard = false
                onBack()
            },
        )
    }
}
