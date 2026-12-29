package com.xjb.linti.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.NoteQuestionItem
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.LintiSearchField
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.QuestionImages
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.formatDateTime
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LintiRadius
import com.xjb.linti.ui.theme.LintiSpacing
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.delay

internal object SearchHistoryStore {
    private const val MAX_ITEMS = 8
    val queries = mutableStateListOf<String>()

    fun record(raw: String) {
        val term = raw.trim()
        if (term.isEmpty()) return
        queries.removeAll { it.equals(term, ignoreCase = true) }
        queries.add(0, term)
        while (queries.size > MAX_ITEMS) {
            queries.removeAt(queries.lastIndex)
        }
    }

    fun clear() {
        queries.clear()
    }
}

internal fun buildHighlightedText(
    text: String,
    query: String,
    highlightColor: Color,
    highlightBackground: Color,
): AnnotatedString {
    val terms = query.trim()
        .split(Regex("\\s+"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedByDescending { it.length }
    if (text.isEmpty() || terms.isEmpty()) return AnnotatedString(text)

    val ranges = mutableListOf<IntRange>()
    for (term in terms) {
        var startIndex = 0
        while (startIndex < text.length) {
            val found = text.indexOf(term, startIndex = startIndex, ignoreCase = true)
            if (found < 0) break
            ranges.add(found until (found + term.length))
            startIndex = found + term.length
        }
    }
    if (ranges.isEmpty()) return AnnotatedString(text)

    ranges.sortWith(compareBy<IntRange> { it.first }.thenBy { it.last })
    val merged = mutableListOf<IntRange>()
    for (range in ranges) {
        val last = merged.lastOrNull()
        if (last == null || range.first > last.last + 1) {
            merged.add(range)
        } else if (range.last > last.last) {
            merged[merged.lastIndex] = last.first..range.last
        }
    }

    val style = SpanStyle(
        color = highlightColor,
        fontWeight = FontWeight.SemiBold,
        background = highlightBackground,
    )
    return buildAnnotatedString {
        append(text)
        for (range in merged) {
            addStyle(style = style, start = range.first, end = range.last + 1)
        }
    }
}

internal fun filterSearchQuestions(
    questions: List<Question>,
    selectedType: QuestionType?,
    wrongOnly: Boolean,
    favoriteOnly: Boolean,
    wrongIds: Set<Long>,
    favoriteIds: Set<Long>,
): List<Question> = questions.filter { q ->
    (selectedType == null || q.type == selectedType) &&
        (!wrongOnly || q.id in wrongIds) &&
        (!favoriteOnly || q.id in favoriteIds)
}

@Composable
fun FavoritesScreen(
    viewModel: LintiViewModel,
    bankId: Long?,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    val favorites by viewModel.favoriteQuestions.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    var detailQuestionId by remember { mutableStateOf<Long?>(null) }
    val filtered = favorites.filter { bankId == null || it.bankId == bankId }
    val bankName = banks.firstOrNull { it.id == bankId }?.name

    fun startAll() {
        viewModel.launchTask {
            val result = viewModel.startFavoriteQuiz(bankId)
            if (result.started) onQuiz()
            else viewModel.showMessage(result.message ?: "无法开始收藏练习")
        }
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("收藏", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item {
                LintiPageHeader(
                    title = "收藏",
                    subtitle = bankName ?: "全部题库",
                    onBack = onBack,
                    actions = {
                        StatusPill("${filtered.size} 题", color = LocalLintiPalette.current.primary, background = LocalLintiPalette.current.primaryPale)
                    },
                )
            }
            item {
                LintiCard(
                    modifier = Modifier.animateItem(),
                    containerColor = LocalLintiPalette.current.primaryPale,
                    borderColor = LocalLintiPalette.current.primarySoft,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.BookmarkBorder,
                            contentDescription = null,
                            tint = LocalLintiPalette.current.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(9.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "收藏练习",
                                style = MaterialTheme.typography.titleMedium,
                                color = LocalLintiPalette.current.textPrimary,
                            )
                        }
                        PrimaryActionButton(
                            text = "开始练习",
                            enabled = filtered.isNotEmpty(),
                            onClick = ::startAll,
                        )
                    }
                }
            }
            if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        modifier = Modifier.animateItem(),
                        title = "还没有收藏题",
                        action = {
                            OutlinedActionButton(text = "返回练习", compact = true, onClick = onBack)
                        },
                    )
                }
            } else {
                items(filtered, key = { "fav-${it.questionId}" }, contentType = { "favorite_item" }) { item ->
                    LintiCard(
                        modifier = Modifier.animateItem(),
                        shapeRadius = LintiRadius.lg,
                        onClick = {
                            viewModel.launchTask {
                                val result = viewModel.startSingleQuestionQuiz(
                                    item.questionId,
                                    PracticeMode.FAVORITE,
                                )
                                if (result.started) onQuiz()
                                else viewModel.showMessage(result.message ?: "题目已不存在")
                            }
                        },
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(item.type.label, color = LocalLintiPalette.current.primary, background = LocalLintiPalette.current.primaryPale)
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = item.bankName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalLintiPalette.current.textSecondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "收藏于 ${formatDateTime(item.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalLintiPalette.current.textSecondary,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(
                                text = item.stem,
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalLintiPalette.current.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(7.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "答案：" + AnswerNormalizer.displayAnswer(item.type, item.answer),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LocalLintiPalette.current.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { detailQuestionId = item.questionId }) {
                                    Text("详情", maxLines = 1)
                                }
                                Icon(
                                    Icons.Outlined.ChevronRight,
                                    contentDescription = "练习这道题",
                                    tint = LocalLintiPalette.current.textTertiary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    detailQuestionId?.let { id -> QuestionExplanationDetail(id, viewModel) { detailQuestionId = null } }
}

@Composable
fun NotesScreen(
    viewModel: LintiViewModel,
    bankId: Long?,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    val notes by viewModel.noteQuestions.collectAsStateWithLifecycle()
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val filtered = notes.filter { bankId == null || it.bankId == bankId }
    val bankName = banks.firstOrNull { it.id == bankId }?.name
    var editingNote by remember { mutableStateOf<NoteQuestionItem?>(null) }
    var deletingNote by remember { mutableStateOf<NoteQuestionItem?>(null) }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("笔记", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item {
                LintiPageHeader(
                    title = "笔记",
                    subtitle = bankName ?: "全部题库",
                    onBack = onBack,
                    actions = {
                        StatusPill("${filtered.size} 条", color = LocalLintiPalette.current.aiAccent, background = LocalLintiPalette.current.aiSoft)
                    },
                )
            }
            if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        modifier = Modifier.animateItem(),
                        title = "还没有复习笔记",
                        action = {
                            OutlinedActionButton(text = "返回练习", compact = true, onClick = onBack)
                        },
                    )
                }
            } else {
                items(filtered, key = { "note-${it.questionId}" }, contentType = { "note_item" }) { item ->
                    LintiCard(
                        modifier = Modifier.animateItem(),
                        shapeRadius = LintiRadius.lg,
                        onClick = {
                            viewModel.launchTask {
                                val result = viewModel.startSingleQuestionQuiz(
                                    item.questionId,
                                    PracticeMode.SEQUENCE,
                                )
                                if (result.started) onQuiz()
                                else viewModel.showMessage(result.message ?: "题目已不存在")
                            }
                        },
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Outlined.EditNote,
                                    contentDescription = null,
                                    tint = LocalLintiPalette.current.aiAccent,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = item.bankName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalLintiPalette.current.textSecondary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                StatusPill(item.type.label, color = LocalLintiPalette.current.primary, background = LocalLintiPalette.current.primaryPale)
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(
                                text = item.stem,
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalLintiPalette.current.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = item.content,
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalLintiPalette.current.textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(LintiRadius.md))
                                    .background(LocalLintiPalette.current.aiSoft)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "更新于 ${formatDateTime(item.updatedAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(
                                    onClick = { editingNote = item },
                                    modifier = Modifier.testTag("note-edit-${item.questionId}"),
                                ) { Text("编辑") }
                                TextButton(
                                    onClick = { deletingNote = item },
                                    modifier = Modifier.testTag("note-delete-${item.questionId}"),
                                ) { Text("删除", color = LocalLintiPalette.current.error) }
                            }
                        }
                    }
                }
            }
        }
    }

    editingNote?.let { item ->
        var noteText by remember(item.questionId) { mutableStateOf(item.content) }
        LintiSheet(
            title = "编辑笔记",
            onDismiss = { editingNote = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    modifier = Modifier.fillMaxWidth().testTag("note-edit-input"),
                    minLines = 3,
                    maxLines = 8,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedActionButton(
                        text = "取消",
                        compact = true,
                        onClick = { editingNote = null },
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryActionButton(
                        text = "保存",
                        enabled = noteText.isNotBlank(),
                        onClick = {
                            val text = noteText
                            editingNote = null
                            viewModel.launchTask { viewModel.saveNote(item.questionId, text) }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    deletingNote?.let { item ->
        LintiConfirmationSheet(
            title = "删除这条笔记？",
            message = "将删除「${item.stem.take(30)}」的笔记内容，不可撤销。",
            confirmLabel = "删除",
            danger = true,
            onDismiss = { deletingNote = null },
            onConfirm = {
                deletingNote = null
                viewModel.launchTask { viewModel.saveNote(item.questionId, "") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    viewModel: LintiViewModel,
    bankId: Long?,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val collection by viewModel.questionCollection.collectAsStateWithLifecycle()
    val wrongQuestions by viewModel.wrongQuestions.collectAsStateWithLifecycle()
    val favoriteQuestions by viewModel.favoriteQuestions.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current

    var query by rememberSaveable { mutableStateOf("") }
    var selectedTypeName by rememberSaveable { mutableStateOf<String?>(null) }
    var wrongOnly by rememberSaveable { mutableStateOf(false) }
    var favoriteOnly by rememberSaveable { mutableStateOf(false) }

    val selectedType = selectedTypeName?.let { name -> QuestionType.entries.firstOrNull { it.name == name } }
    val bankName = banks.firstOrNull { it.id == bankId }?.name
    val wrongIds = remember(wrongQuestions) { wrongQuestions.map { it.wrongItem.questionId }.toSet() }
    val favoriteIds = remember(favoriteQuestions) { favoriteQuestions.map { it.questionId }.toSet() }
    val rawResults = collection?.questions.orEmpty()
    var searchScope by rememberSaveable(bankId) { mutableStateOf("全部") }
    val scoped = remember(rawResults, query, searchScope) {
        val term = query.trim()
        if (term.isBlank() || searchScope == "全部") rawResults else rawResults.filter { q ->
            val text = when (searchScope) {
                "题干" -> q.stem
                "解析" -> q.explanation
                "答案" -> q.answer
                else -> listOfNotNull(q.knowledgePoint, q.tags).joinToString(" ")
            }
            text.contains(term, ignoreCase = true)
        }
    }
    val results = remember(scoped, selectedType, wrongOnly, favoriteOnly, wrongIds, favoriteIds) {
        filterSearchQuestions(
            questions = scoped,
            selectedType = selectedType,
            wrongOnly = wrongOnly,
            favoriteOnly = favoriteOnly,
            wrongIds = wrongIds,
            favoriteIds = favoriteIds,
        )
    }
    val hasActiveFilter = selectedType != null || wrongOnly || favoriteOnly || searchScope != "全部"

    LaunchedEffect(bankId, query) {
        if (query.isNotBlank()) {
            delay(220)
            SearchHistoryStore.record(query)
        }
        viewModel.searchQuestionCollection(bankId, query)
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("搜索题目", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("search-list"),
            contentPadding = PaddingValues(
                start = LintiSpacing.md,
                end = LintiSpacing.md,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = LintiSpacing.lg,
            ),
            verticalArrangement = Arrangement.spacedBy(LintiSpacing.sm),
        ) {
            item {
                LintiPageHeader(
                    title = "搜索题目",
                    subtitle = bankName ?: "全部题库",
                    onBack = onBack,
                    actions = {
                        StatusPill(
                            text = "${results.size} 条结果",
                            color = palette.primary,
                            background = palette.primaryPale,
                        )
                    },
                )
            }
            item {
                LintiSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = "搜索题干、答案、解析或知识点",
                    modifier = Modifier.testTag("search-input"),
                )
            }
            if (query.isNotBlank()) item(key = "search-scope", contentType = "filter") {
                Row(Modifier.animateItem().fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("全部", "题干", "知识点", "答案", "解析").forEach { field ->
                        LintiFilterChip(searchScope == field, { searchScope = field }, field)
                    }
                }
            }
            item(key = "search-filters") {
                Row(
                    modifier = Modifier
                        .animateItem()
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("search-filter-row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LintiFilterChip(
                        label = "仅看错题",
                        selected = wrongOnly,
                        onClick = { wrongOnly = !wrongOnly },
                        modifier = Modifier.testTag("search-filter-wrong"),
                    )
                    LintiFilterChip(
                        label = "仅看收藏",
                        selected = favoriteOnly,
                        onClick = { favoriteOnly = !favoriteOnly },
                        modifier = Modifier.testTag("search-filter-favorite"),
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(palette.line),
                    )
                    LintiFilterChip(
                        label = "全部题型",
                        selected = selectedType == null,
                        onClick = { selectedTypeName = null },
                        modifier = Modifier.testTag("search-filter-type-all"),
                    )
                    QuestionType.entries.forEach { type ->
                        LintiFilterChip(
                            label = type.label,
                            selected = selectedType == type,
                            onClick = {
                                selectedTypeName = if (selectedType == type) null else type.name
                            },
                            modifier = Modifier.testTag("search-filter-type-${type.name}"),
                        )
                    }
                }
            }
            if (query.isBlank() && SearchHistoryStore.queries.isNotEmpty()) {
                item(key = "search-recent-history") {
                    Column(
                        modifier = Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .testTag("search-recent-section"),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "最近搜索",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(LintiRadius.md))
                                    .clickable(role = Role.Button) { SearchHistoryStore.clear() }
                                    .padding(horizontal = 10.dp)
                                    .testTag("search-recent-clear"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "清空",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary,
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            SearchHistoryStore.queries.forEach { term ->
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { query = term }
                                        .testTag("search-recent-pill-$term"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 36.dp)
                                            .clip(CircleShape)
                                            .background(palette.surface)
                                            .border(LintiBorders.hairline, palette.line, CircleShape)
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.History,
                                            contentDescription = null,
                                            tint = palette.textTertiary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = term,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (collection?.loading == true) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                    )
                }
            }
            if (results.isEmpty() && collection?.loading != true) {
                item {
                    EmptyState(
                        modifier = Modifier.animateItem(),
                        title = "没有找到匹配题目",
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 28.dp),
                        action = {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasActiveFilter) {
                                    OutlinedActionButton(
                                        text = "重置筛选",
                                        compact = true,
                                        onClick = {
                                            searchScope = "全部"
                                            selectedTypeName = null
                                            wrongOnly = false
                                            favoriteOnly = false
                                        },
                                    )
                                }
                                if (query.isNotBlank()) {
                                    OutlinedActionButton(
                                        text = "清空搜索",
                                        compact = true,
                                        onClick = { query = "" },
                                    )
                                } else if (!hasActiveFilter) {
                                    OutlinedActionButton(text = "返回", compact = true, onClick = onBack)
                                }
                            }
                        },
                    )
                }
            } else {
                item {
                    SectionHeader(
                        title = if (query.isBlank() && !hasActiveFilter) "全部题目" else "匹配题目",
                    )
                }
                items(results, key = { "search-${it.id}" }, contentType = { "search_result" }) { question ->
                    SearchResultRow(
                        modifier = Modifier.animateItem(),
                        question = question,
                        query = query,
                        isWrong = question.id in wrongIds,
                        isFavorite = question.id in favoriteIds,
                        onClick = {
                            if (query.isNotBlank()) SearchHistoryStore.record(query)
                            viewModel.launchTask {
                                val result = viewModel.startSingleQuestionQuiz(
                                    question.id,
                                    PracticeMode.SEQUENCE,
                                )
                                if (result.started) onQuiz()
                                else viewModel.showMessage(result.message ?: "题目已不存在")
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    modifier: Modifier = Modifier,
    question: Question,
    query: String,
    isWrong: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val highlightColor = palette.primary
    val highlightBg = palette.primarySoft
    val stemHighlighted = remember(question.stem, query, highlightColor, highlightBg) {
        buildHighlightedText(question.stem, query, highlightColor, highlightBg)
    }
    val answerText = remember(question.type, question.answer) {
        "答案：" + AnswerNormalizer.displayAnswer(question.type, question.answer)
    }
    val answerHighlighted = remember(answerText, query, highlightColor, highlightBg) {
        buildHighlightedText(answerText, query, highlightColor, highlightBg)
    }
    val optionsText = remember(question.options) {
        question.options.joinToString(" / ") { "${it.label}.${it.text}" }
    }
    val optionsHighlighted = remember(optionsText, query, highlightColor, highlightBg) {
        buildHighlightedText(optionsText, query, highlightColor, highlightBg)
    }

    LintiCard(
        modifier = modifier,
        shapeRadius = LintiRadius.lg,
        onClick = onClick,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = question.sourceNumber.ifBlank { "—" },
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                )
                Spacer(Modifier.width(7.dp))
                StatusPill(question.type.label, color = palette.primary, background = palette.primaryPale)
                if (isWrong) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill("错题", color = palette.error, background = palette.errorSoft)
                }
                if (isFavorite) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill("收藏", color = palette.warning, background = palette.warningSoft)
                }
                if (question.origin == QuestionOrigin.AI_GENERATED) {
                    Spacer(Modifier.width(6.dp))
                    StatusPill("AI 出题", color = palette.aiAccent, background = palette.aiSoft)
                }
                Spacer(Modifier.weight(1f))
                if (question.needsReview) {
                    StatusPill("待核对", color = palette.warning, background = palette.warningSoft)
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = stemHighlighted,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (query.isNotBlank() && question.explanation.contains(query.trim(), ignoreCase = true)) {
                val start = (question.explanation.indexOf(query.trim(), ignoreCase = true) - 16).coerceAtLeast(0)
                Text(buildHighlightedText("解析 · " + question.explanation.drop(start).take(120), query, highlightColor, highlightBg),
                    style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, maxLines = 3,
                    overflow = TextOverflow.Ellipsis)
            }
            QuestionImages(question.images)
            if (question.options.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = optionsHighlighted,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = answerHighlighted,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.primary,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                question.knowledgePoint?.takeIf { it.isNotBlank() }?.let { knowledgePoint ->
                    val kpHighlighted = remember(knowledgePoint, query, highlightColor, highlightBg) {
                        buildHighlightedText(knowledgePoint, query, highlightColor, highlightBg)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = kpHighlighted,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}
