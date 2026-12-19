package com.xjb.linti.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.AiExplanationEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.theme.LintiTheme
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class ReviewScreensUiTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel

    @Before
    fun setup() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "临床基础库", createdAt = 1, updatedAt = 10))
        db.questionBankDao().insert(QuestionBankEntity(id = 2, name = "药理学库", createdAt = 2, updatedAt = 20))

        val optJson = """[{"label":"A","text":"甲选项"},{"label":"B","text":"乙选项"},{"label":"C","text":"丙选项"}]"""
        db.questionDao().insert(
            QuestionEntity(
                id = 1,
                bankId = 1,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "临床单选第一题",
                optionsJson = optJson,
                answer = "B",
                explanation = "因为 B 是正确答案",
                tags = "心血管",
                knowledgePoint = "生理",
                sourceFileName = "mock",
                createdAt = 1,
                updatedAt = 1,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 2,
                bankId = 2,
                sourceNumber = "2",
                type = "MULTI",
                stem = "药理多选高频题",
                optionsJson = optJson,
                answer = "AC",
                explanation = "AC 均正确",
                tags = "抗菌药",
                knowledgePoint = "药动学",
                sourceFileName = "mock",
                createdAt = 2,
                updatedAt = 2,
            ),
        )
        db.aiExplanationDao().upsert(
            AiExplanationEntity(
                questionId = 1,
                content = "AI 要点解析",
                model = "deepseek-chat",
                provider = "DEEPSEEK",
                questionUpdatedAt = 1,
                createdAt = 10,
            ),
        )
        db.wrongItemDao().insertAll(
            listOf(
                WrongItemEntity(
                    questionId = 1,
                    bankId = 1,
                    wrongCount = 1,
                    lastWrongAt = 500_000L,
                    corrected = false,
                    pendingReview = true,
                    correctStreak = 0,
                    masteredAt = null,
                ),
                WrongItemEntity(
                    questionId = 2,
                    bankId = 2,
                    wrongCount = 5,
                    lastWrongAt = 100_000L,
                    corrected = false,
                    pendingReview = true,
                    correctStreak = 0,
                    masteredAt = null,
                ),
            ),
        )

        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        container.quizPreferences.setDailyNewCards(20)
        viewModel = LintiViewModel(app, container, QuizClock { 1_780_290_000_000L }, flashcardZone = ZoneId.of("Asia/Shanghai"))
    }

    @After
    fun close() {
        runBlocking { withTimeoutOrNull(3_000) { viewModel.examDrafts.first { it != null } } }
        viewModel.viewModelScope.cancel()
        viewModel.viewModelScope.coroutineContext[Job]?.let { job ->
            val waiter = Thread { runBlocking { job.join() } }
            waiter.start()
            waiter.join(5_000)
        }
        container.appScope.cancel()
        container.appScope.coroutineContext[Job]?.let { job ->
            val waiter = Thread { runBlocking { job.join() } }
            waiter.start()
            waiter.join(5_000)
        }
        db.close()
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForTag(tag: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun wrongBookSortFilterAndSnackbarUndo() {
        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    WrongBookScreen(viewModel = viewModel, initialBankId = null, onBack = {}, onQuiz = {})
                }
            }
        }
        waitForText("1. 临床单选第一题")
        waitForText("2. 药理多选高频题")

        // Switch sort to 高频错题 and verify 5-wrong item renders above 1-wrong item
        compose.onNodeWithTag("wrong-sort-frequency").performScrollTo().performClick()
        compose.onNodeWithTag("wrong-sort-frequency").assertIsSelected()
        val highFreqTop = compose.onNodeWithText("2. 药理多选高频题").fetchSemanticsNode().boundsInRoot.top
        val lowFreqTop = compose.onNodeWithText("1. 临床单选第一题").fetchSemanticsNode().boundsInRoot.top
        assertTrue("高频错题应排在低频错题上方", highFreqTop < lowFreqTop)

        // Filter by 题型: MULTI
        compose.onNodeWithTag("wrong-type-multi").performScrollTo().performClick()
        compose.onNodeWithText("2. 药理多选高频题").assertExists()
        compose.onNodeWithText("1. 临床单选第一题").assertDoesNotExist()

        // Reset type and filter by 知识点: 生理
        compose.onNodeWithTag("wrong-type-all").performScrollTo().performClick()
        compose.onNodeWithTag("wrong-tag-生理").performScrollTo().performClick()
        compose.onNodeWithText("1. 临床单选第一题").assertExists()
        compose.onNodeWithText("2. 药理多选高频题").assertDoesNotExist()

        // Remove wrong item and undo via Snackbar
        compose.onNodeWithText("移出").performScrollTo().performClick()
        waitForText("撤销")
        compose.onNodeWithText("1. 临床单选第一题").assertDoesNotExist()
        compose.onNodeWithText("撤销").performClick()
        waitForText("1. 临床单选第一题")
        val item1 = runBlocking { db.wrongItemDao().getByQuestion(1)!! }
        assertTrue(item1.pendingReview)
    }

    @Test
    fun flashcardsThreeTierFuzzyUndoAndBankFilter() {
        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    FlashcardsScreen(viewModel = viewModel, bankId = null, onBack = {})
                }
            }
        }
        waitForText("临床单选第一题")

        // Bank filter chips appear when bankId == null and > 1 bank
        waitForTag("flashcard-bank-2")
        compose.onNodeWithTag("flashcard-bank-2").performClick()
        waitForText("药理多选高频题")
        compose.onNodeWithTag("flashcard-bank-all").performClick()
        waitForText("临床单选第一题")

        // Flip and check 3-tier rating buttons
        compose.onNodeWithTag("flashcard-flip-button").performClick()
        compose.onNodeWithTag("flashcard-forgot").assertExists()
        compose.onNodeWithTag("flashcard-fuzzy").assertExists()
        compose.onNodeWithTag("flashcard-remembered").assertExists()

        // Tap 模糊 (step remains 0)
        compose.onNodeWithTag("flashcard-fuzzy").performClick()
        waitForText("药理多选高频题")
        val fuzzyRecord = runBlocking { db.flashcardReviewDao().get(1)!! }
        assertEquals(0, fuzzyRecord.step)
        assertEquals(1, fuzzyRecord.reviewCount)

        // Tap 撤销 and verify question 1 is back & DB restored
        compose.onNodeWithTag("flashcard-undo").performClick()
        waitForText("临床单选第一题")
        assertEquals(null, runBlocking { db.flashcardReviewDao().get(1) })
    }

    @Test
    fun reciteFilterHighlightAndMemoryMode() {
        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    ReciteScreen(viewModel = viewModel, bankId = null, onBack = {})
                }
            }
        }
        waitForText("临床单选第一题")
        waitForTag("recite-highlight-1-B")
        waitForText("AI 要点解析")

        // Toggle 默背模式 hides answer & highlight, tapping card reveals it
        compose.onNodeWithTag("recite-hide-answer-toggle").performClick()
        waitForTag("recite-masked-hint-1")
        compose.onNodeWithTag("recite-highlight-1-B", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("recite-card-1").performSemanticsAction(SemanticsActions.OnClick)
        waitForTag("recite-highlight-1-B")

        // Filter by bank 2
        compose.onNodeWithTag("recite-bank-2").performClick()
        waitForText("药理多选高频题")
        compose.onNodeWithText("临床单选第一题").assertDoesNotExist()
    }
}
