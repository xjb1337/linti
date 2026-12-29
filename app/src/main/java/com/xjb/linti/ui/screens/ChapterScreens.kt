package com.xjb.linti.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.Question
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.ThinDivider
import android.util.Log
import androidx.compose.runtime.saveable.rememberSaveable
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.CancellationException

@Composable
fun ChapterScreen(viewModel: LintiViewModel, bankId: Long, onBack: () -> Unit) {
    val chapters by remember(bankId) { viewModel.chaptersForBank(bankId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val questions by remember(bankId) { viewModel.questionsForBank(bankId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    fun perform(block: suspend () -> Unit) {
        viewModel.launchTask {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("ChapterScreen", "Chapter action failed", error)
                viewModel.showMessage(error.message ?: "操作失败")
            }
        }
    }
    ChapterContent(
        chapters = chapters, questions = questions, onBack = onBack,
        onCreate = { name -> perform { viewModel.createChapter(bankId, name) } },
        onRename = { id, name -> perform { viewModel.renameChapter(id, name) } },
        onDelete = { id -> perform { viewModel.deleteChapter(id) } },
        onReorder = { id, direction -> perform { viewModel.moveChapter(id, direction) } },
        onMove = { ids, target -> perform { viewModel.moveQuestions(bankId, ids, target) } },
    )
}

@Composable
fun ChapterContent(
    chapters: List<Chapter>,
    questions: List<Question>,
    onBack: () -> Unit,
    onCreate: (String) -> Unit,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onReorder: (Long, Int) -> Unit,
    onMove: (Set<Long>, Long?) -> Unit,
) {
    val palette = LocalLintiPalette.current
    var inQuestions by rememberSaveable { mutableStateOf(false) }
    var currentChapter by rememberSaveable { mutableStateOf<Long?>(null) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editingChapterId by rememberSaveable { mutableStateOf<Long?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var deletingChapterId by rememberSaveable { mutableStateOf<Long?>(null) }
    var moveMenu by remember { mutableStateOf(false) }
    val editingChapter = remember(chapters, editingChapterId) {
        editingChapterId?.let { id -> chapters.firstOrNull { it.id == id } }
    }
    val deleting = remember(chapters, deletingChapterId) {
        deletingChapterId?.let { id -> chapters.firstOrNull { it.id == id } }
    }
    val exitQuestions = { inQuestions = false; selected = emptySet() }
    BackHandler(enabled = inQuestions && !editing) { exitQuestions() }
    BackHandler(enabled = editing) { editing = false }
    val ordered = remember(chapters) { chapters.sortedWith(compareBy(Chapter::sortOrder, Chapter::id)) }
    val shown = remember(questions, currentChapter) { questions.filter { it.chapterId == currentChapter } }
    val countsByChapter = remember(questions) { questions.groupingBy { it.chapterId }.eachCount() }
    val title = remember(currentChapter, ordered) {
        if (currentChapter == null) "未分类" else ordered.firstOrNull { it.id == currentChapter }?.name ?: "章节"
    }

    if (editing) {
        val duplicate = ordered.any { it.id != editingChapter?.id && it.name == name.trim() }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = LintiSpacing.md),
        ) {
            LintiPageHeader(
                title = if (editingChapter == null) "新建章节" else "重命名章节",
                onBack = { editing = false },
                actions = {
                    TextButton(enabled = name.isNotBlank() && !duplicate, onClick = {
                        val chapter = editingChapter
                        if (chapter == null) onCreate(name.trim()) else onRename(chapter.id, name.trim())
                        editing = false
                    }) { Text("保存") }
                },
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("章节名称") },
                singleLine = true,
                isError = duplicate,
                supportingText = if (duplicate) ({ Text("章节名称已存在") }) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LintiSpacing.sm)
                    .testTag("chapter-name"),
            )
        }
        return
    }

    val headerActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (inQuestions) {
            Box {
                TextButton(enabled = selected.isNotEmpty(), onClick = { moveMenu = true }) { Text("移到…") }
                DropdownMenu(
                    expanded = moveMenu,
                    onDismissRequest = { moveMenu = false },
                    shape = RoundedCornerShape(LintiRadius.md),
                    containerColor = palette.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(LintiBorders.hairline, palette.line),
                ) {
                    (ordered.map { it.id to it.name } + listOf(null to "未分类")).forEach { (id, label) ->
                        DropdownMenuItem(
                            text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            enabled = id != currentChapter,
                            onClick = {
                                onMove(selected, id); selected = emptySet(); moveMenu = false
                            },
                        )
                    }
                }
            }
        } else {
            TextButton(onClick = { editingChapterId = null; name = ""; editing = true }) { Text("新建") }
        }
    }

    val pageTitle = if (inQuestions) title else "章节"
    val pageBack = if (inQuestions) exitQuestions else onBack
    val pageListState = rememberLazyListState()
    LintiCollapsingPage(pageTitle, pageListState, onBack = pageBack, actions = headerActions) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item(key = "chapter-header") {
                LintiPageHeader(
                    title = pageTitle,
                    onBack = pageBack,
                    actions = headerActions,
                )
            }
            if (inQuestions) {
                if (shown.isEmpty()) {
                    item(key = "chapter-questions-empty", contentType = "empty") {
                        EmptyState(
                            title = "该章节暂无题目",
                            message = "从其他章节或未分类移入即可",
                        )
                    }
                } else {
                    item(key = "chapter-selection-count", contentType = "chapter_selection_count") {
                        Text(
                            text = "已选 ${selected.size} / ${shown.size} 题",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                        )
                    }
                    items(shown, key = { it.id }, contentType = { "chapter_question" }) { question ->
                        val isChecked = question.id in selected
                        LintiCard(shapeRadius = LintiRadius.lg) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .toggleable(
                                        value = isChecked,
                                        role = Role.Checkbox,
                                        onValueChange = { checked ->
                                            selected = if (checked) selected + question.id else selected - question.id
                                        },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = null,
                                    modifier = Modifier.testTag("chapter-question-${question.id}"),
                                )
                                Text(
                                    text = question.stem,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.textPrimary,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = LintiSpacing.xs),
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            } else {
                if (ordered.isEmpty()) {
                    item(key = "chapters-empty", contentType = "empty") {
                        EmptyState(
                            title = "还没有章节",
                            message = "点击右上角「新建」创建章节",
                            contentPadding = PaddingValues(horizontal = LintiSpacing.md, vertical = LintiSpacing.lg),
                        )
                    }
                }
                items(ordered, key = { it.id }, contentType = { "chapter_row" }) { chapter ->
                    val count = countsByChapter[chapter.id] ?: 0
                    val canMoveUp = chapter != ordered.first()
                    val canMoveDown = chapter != ordered.last()
                    LintiCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) {
                                        currentChapter = chapter.id
                                        inQuestions = true
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = chapter.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(LintiSpacing.xs))
                                Text(
                                    text = "$count 题",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary,
                                )
                                Icon(
                                    Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = palette.textTertiary,
                                )
                            }
                            ThinDivider()
                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                IconButton(
                                    enabled = canMoveUp,
                                    onClick = { onReorder(chapter.id, -1) },
                                ) {
                                    Icon(
                                        Icons.Outlined.ArrowUpward,
                                        contentDescription = "上移${chapter.name}",
                                        tint = if (canMoveUp) palette.textSecondary else palette.textTertiary.copy(alpha = 0.5f),
                                    )
                                }
                                IconButton(
                                    enabled = canMoveDown,
                                    onClick = { onReorder(chapter.id, 1) },
                                ) {
                                    Icon(
                                        Icons.Outlined.ArrowDownward,
                                        contentDescription = "下移${chapter.name}",
                                        tint = if (canMoveDown) palette.textSecondary else palette.textTertiary.copy(alpha = 0.5f),
                                    )
                                }
                                IconButton(onClick = { editingChapterId = chapter.id; name = chapter.name; editing = true }) {
                                    Icon(
                                        Icons.Outlined.Edit,
                                        contentDescription = "重命名${chapter.name}",
                                        tint = palette.textSecondary,
                                    )
                                }
                                IconButton(onClick = { deletingChapterId = chapter.id }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "删除${chapter.name}",
                                        tint = palette.error,
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "chapter-uncategorized", contentType = "chapter_uncategorized") {
                    LintiCard(onClick = { currentChapter = null; inQuestions = true }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "未分类",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(LintiSpacing.xs))
                            Text(
                                text = "${countsByChapter[null] ?: 0} 题",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = palette.textTertiary,
                            )
                        }
                    }
                }
            }
        }
    }
    deleting?.let { chapter ->
        val count = countsByChapter[chapter.id] ?: 0
        LintiConfirmationSheet(
            "删除 ${chapter.name}？",
            "$count 题将回到未分类",
            "删除",
            danger = true,
            onConfirm = { onDelete(chapter.id); deletingChapterId = null },
            onDismiss = { deletingChapterId = null },
        )
    }
}
