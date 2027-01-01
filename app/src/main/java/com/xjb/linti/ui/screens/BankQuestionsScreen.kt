package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
fun BankQuestionsScreen(
    viewModel: LintiViewModel,
    bankId: Long,
    onBack: () -> Unit,
    onQuiz: () -> Unit,
    onQuestionClick: (Long) -> Unit,
    batchOnlyQuestionIds: List<Long>? = null,
    onClearBatchFilter: () -> Unit = {},
) {
    val banks by viewModel.banks.collectAsStateWithLifecycle()
    val summariesFlow = remember(viewModel, bankId) { viewModel.observeBankQuestionSummaries(bankId) }
    val chaptersFlow = remember(viewModel, bankId) { viewModel.chaptersForBank(bankId) }
    val questionSummaries by summariesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val chapters by chaptersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val masteredIds by viewModel.masteredQuestionIds.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    val bank = banks.firstOrNull { it.id == bankId }

    if (bank == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            LintiPageHeader(
                title = "试题管理",
                onBack = onBack,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            EmptyState(
                title = "题库不存在",
                action = {
                    OutlinedActionButton(text = "返回", compact = true, onClick = onBack)
                },
            )
        }
        return
    }

    val visibleQuestions = remember(questionSummaries, batchOnlyQuestionIds) {
        if (batchOnlyQuestionIds != null) {
            val batchIds = batchOnlyQuestionIds.toSet()
            questionSummaries.filter { it.id in batchIds }
        } else {
            questionSummaries
        }
    }

    val pageListState = rememberLazyListState()
    LintiCollapsingPage(
        title = "试题管理",
        state = pageListState,
        onBack = onBack,
    ) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("bank-questions-list"),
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
                    title = "试题管理",
                    subtitle = "${bank.name} · 共 ${bank.questionCount} 题",
                    onBack = onBack,
                )
            }
            if (batchOnlyQuestionIds != null) {
                item(key = "bank-questions-batch-banner") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "仅查看本批 ${batchOnlyQuestionIds.size} 题",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.primary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClearBatchFilter) {
                            Text("显示全部")
                        }
                    }
                }
            }
            item(key = "bank-questions-batch-section") {
                BankDetailBatchSection(
                    questions = visibleQuestions,
                    chapters = chapters,
                    headerTitle = if (batchOnlyQuestionIds != null) {
                        "本批试题 · ${visibleQuestions.size} 题"
                    } else {
                        "全部试题 · ${visibleQuestions.size} 题"
                    },
                    onPracticeFiltered = { ids ->
                        viewModel.launchTask {
                            val result = viewModel.startFilteredBankQuiz(bankId, ids)
                            if (result.started) {
                                onQuiz()
                            } else {
                                viewModel.showMessage(result.message ?: "当前筛选没有可练题")
                            }
                        }
                    },
                    onMoveToChapter = { ids, chapterId ->
                        viewModel.moveQuestionsToChapterBatch(ids, chapterId)
                    },
                    onDeleteQuestions = { ids ->
                        viewModel.deleteQuestionsBatch(ids)
                    },
                    onMoveToBank = { ids, targetBankId ->
                        viewModel.moveQuestionsToBankBatch(ids, targetBankId)
                    },
                    availableBanks = banks.map { it.id to it.name },
                    currentBankId = bankId,
                    masteredIds = masteredIds,
                    onRestoreMastered = { ids ->
                        viewModel.restoreMasteredQuestionsBatch(ids)
                    },
                    onMarkReviewed = { ids ->
                        viewModel.markQuestionsReviewedBatch(ids)
                    },
                    onQuestionClick = onQuestionClick,
                )
            }
        }
    }
}
