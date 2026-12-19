package com.xjb.linti.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class ImportAndBankBatchUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun pasteImportScreenFillsTemplateAndSubmitsSelectedMethod() {
        var submittedText: String? = null
        var submittedMethod: ImportMethod? = null
        var openedAiSettings = false

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    PasteImportScreen(
                        onBack = {},
                        onStartPasteImport = { text, method ->
                            submittedText = text
                            submittedMethod = method
                        },
                        hasApiKey = false,
                        onOpenAiSettings = { openedAiSettings = true },
                    )
                }
            }
        }

        // Initially disabled when input is empty
        compose.onNodeWithTag("paste-submit-btn").assertIsNotEnabled()

        // Open template sheet and fill sample text
        compose.onNodeWithTag("paste-template-btn").performClick()
        compose.onNodeWithTag("paste-fill-sample-btn").performSemanticsAction(SemanticsActions.OnClick)

        // Submit button enabled and estimate shows 4 questions
        compose.onNodeWithText("预估约 4 题").assertExists()
        compose.onNodeWithTag("paste-submit-btn").assertIsEnabled()

        // Switching to AI without API key disables submit and shows settings link
        compose.onNodeWithTag("paste-method-ai").performClick()
        compose.onNodeWithTag("paste-submit-btn").assertIsNotEnabled()
        compose.onNodeWithTag("paste-open-ai-settings-btn").performClick()
        assertTrue(openedAiSettings)

        // Switch back to Local and submit
        compose.onNodeWithTag("paste-method-local").performClick()
        compose.onNodeWithTag("paste-submit-btn").performClick()
        assertEquals(PasteImportTemplates.fullSampleText, submittedText)
        assertEquals(ImportMethod.LOCAL_ONLY, submittedMethod)
    }

    @Test
    fun importReviewScreenShowsDuplicatesAndSupportsSkipAndBatchOps() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        val viewModel = LintiViewModel(app, container)
        var rendering by mutableStateOf(true)
        try {
            val bankId = runBlocking {
                viewModel.examDrafts.first { it != null }
                val id = container.repository.createBank("已有题库", now = 1L)
                container.repository.saveQuestion(
                    Question(
                        bankId = id,
                        sourceNumber = "1",
                        type = QuestionType.SINGLE,
                        stem = "HTTP 404 状态码表示什么？",
                        options = listOf(QuestionOption("A", "成功"), QuestionOption("B", "未找到")),
                        answer = "B",
                        createdAt = 1L,
                        updatedAt = 1L,
                    ),
                )
                val jobId = container.repository.insertImportReview(
                    job = com.xjb.linti.domain.ImportJob(
                        fileName = "测试导入",
                        mimeType = "text/plain",
                        kind = "txt",
                        method = ImportMethod.LOCAL_ONLY,
                        status = com.xjb.linti.domain.ImportStatus.REVIEW,
                        recognizedCount = 3,
                        confirmedCount = 2,
                        pendingCount = 1,
                        failedCount = 0,
                        createdAt = 2L,
                    ),
                    snapshot = com.xjb.linti.data.db.ImportReviewSnapshot(
                        fileName = "测试导入",
                        method = ImportMethod.LOCAL_ONLY,
                        kind = com.xjb.linti.data.import.DocumentKind.TXT,
                        drafts = listOf(
                            com.xjb.linti.domain.DraftQuestion(
                                sourceNumber = "1",
                                type = QuestionType.SINGLE,
                                stem = "1. HTTP 404 状态码表示什么?",
                                options = listOf(QuestionOption("A", "成功"), QuestionOption("B", "未找到")),
                                answer = "B",
                                needsReview = false,
                            ),
                            com.xjb.linti.domain.DraftQuestion(
                                sourceNumber = "2",
                                type = QuestionType.SINGLE,
                                stem = "TCP 与 UDP 的核心区别是什么？",
                                options = listOf(QuestionOption("A", "面向连接"), QuestionOption("B", "无连接")),
                                answer = "A",
                                needsReview = false,
                            ),
                            com.xjb.linti.domain.DraftQuestion(
                                sourceNumber = "3",
                                type = QuestionType.SINGLE,
                                stem = "（3）TCP 与 UDP 的核心区别是什么?",
                                options = listOf(QuestionOption("A", "面向连接"), QuestionOption("B", "无连接")),
                                answer = "",
                                needsReview = true,
                            ),
                        ),
                        warnings = emptyList(),
                        failedCount = 0,
                        targetBankId = id,
                        newBankName = "",
                    ),
                )
                assertTrue(viewModel.openImportJobForReview(jobId))
                id
            }

            val skippedCalls = mutableListOf<Set<Int>>()
            val typeChangeCalls = mutableListOf<Pair<Set<Int>, QuestionType>>()

            compose.setContent {
                if (rendering) {
                    LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                        Surface(Modifier.fillMaxSize()) {
                            ImportReviewScreen(
                                viewModel = viewModel,
                                onBack = {},
                                onImported = {},
                                loadExistingStems = { container.repository.questionStemsForBank(bankId) },
                                onBatchDeleteDrafts = { skippedCalls += it },
                                onBatchChangeDraftType = { indices, type -> typeChangeCalls += indices to type },
                            )
                        }
                    }
                }
            }

            compose.waitUntil(5_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText("发现 2 道重复题"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("review-duplicate-banner").assertExists()
            compose.onNodeWithText("发现 2 道重复题").assertExists()

            // Tap skip duplicates -> passes indices 0 (existing in bank) and 2 (in batch)
            compose.onNodeWithTag("review-skip-duplicates-btn").performClick()
            assertEquals(listOf(setOf(0, 2)), skippedCalls)

            // Enter batch mode -> select pending only -> change type to 多选
            compose.onNodeWithTag("review-batch-toggle").performClick()
            compose.onNodeWithTag("review-batch-select-pending").performClick()
            compose.onNodeWithTag("review-batch-type-btn").performClick()
            compose.onNodeWithText("多选").performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertEquals(listOf(setOf(2) to QuestionType.MULTI), typeChangeCalls) }
        } finally {
            compose.runOnIdle { rendering = false }
            compose.waitForIdle()
            viewModel.viewModelScope.cancel()
            container.appScope.cancel()
            val waiter = Thread {
                runBlocking {
                    viewModel.viewModelScope.coroutineContext[Job]?.join()
                    container.appScope.coroutineContext[Job]?.join()
                }
            }
            waiter.start()
            waiter.join(5_000)
            db.close()
        }
    }
}
