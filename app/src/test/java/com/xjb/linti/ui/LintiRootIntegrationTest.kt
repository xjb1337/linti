package com.xjb.linti.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.ui.components.LocalAiFollowUpCoordinator
import com.xjb.linti.ui.theme.EyeCarePaperPalette
import com.xjb.linti.ui.theme.LintiTheme
import com.xjb.linti.ui.theme.LocalEyeCarePaper
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class LintiRootIntegrationTest {
    @get:Rule
    val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel
    private var rendering by mutableStateOf(true)
    private var mounted = false

    @Before
    fun setup() {
        app.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        container.quizPreferences.setAppearanceMode(AppearanceMode.LIGHT)
        viewModel = LintiViewModel(app, container)
    }

    @After
    fun close() {
        if (mounted) {
            compose.runOnIdle { rendering = false }
            compose.waitForIdle()
        }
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

    private fun mountRoot(
        onThemeSnapshot: (Boolean, Color, AiFollowUpCoordinator?) -> Unit = { _, _, _ -> },
    ) {
        mounted = true
        compose.setContent {
            if (rendering) {
                val appearanceMode by viewModel.appearanceMode.collectAsStateWithLifecycle()
                val colorTheme by viewModel.colorTheme.collectAsStateWithLifecycle()
                val eyeCarePaper by viewModel.eyeCarePaperMode.collectAsStateWithLifecycle()
                LintiTheme(
                    appearanceMode = appearanceMode,
                    colorTheme = colorTheme,
                    eyeCarePaper = eyeCarePaper,
                ) {
                    onThemeSnapshot(
                        LocalEyeCarePaper.current,
                        LocalLintiPalette.current.background,
                        LocalAiFollowUpCoordinator.current,
                    )
                    LintiRoot(viewModel)
                }
            }
        }
    }

    private fun waitTag(tag: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitText(text: String, substring: Boolean = false) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitDb(condition: suspend () -> Boolean) {
        compose.waitUntil(15_000) { runBlocking { condition() } }
    }

    private suspend fun seedSampleBanks() {
        db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "临床解剖学", createdAt = 1L, updatedAt = 100L))
        db.questionBankDao().insert(QuestionBankEntity(id = 2L, name = "药理学精讲", createdAt = 2L, updatedAt = 50L))
        db.chapterDao().insert(ChapterEntity(id = 10L, bankId = 1L, name = "心血管系统", sortOrder = 0, createdAt = 1L, updatedAt = 1L))
        val opts = """[{"label":"A","text":"选项一"},{"label":"B","text":"选项二"}]"""
        db.questionDao().insert(
            QuestionEntity(
                id = 101L,
                bankId = 1L,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "主动脉弓发出的三大分支不包括哪项",
                optionsJson = opts,
                answer = "A",
                explanation = "解剖学解析",
                sourceFileName = "seed.txt",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 102L,
                bankId = 1L,
                sourceNumber = "2",
                type = "SINGLE",
                stem = "关于静脉瓣的解剖特点下列说法正确的是",
                optionsJson = opts,
                answer = "B",
                explanation = "循环系统解析",
                sourceFileName = "seed.txt",
                createdAt = 2L,
                updatedAt = 2L,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 103L,
                bankId = 1L,
                sourceNumber = "3",
                type = "JUDGE",
                stem = "肺静脉内流动的是动脉血",
                optionsJson = "[]",
                answer = "TRUE",
                explanation = "",
                sourceFileName = "seed.txt",
                createdAt = 3L,
                updatedAt = 3L,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 201L,
                bankId = 2L,
                sourceNumber = "1",
                type = "JUDGE",
                stem = "青霉素属于β-内酰胺类抗生素",
                optionsJson = "[]",
                answer = "TRUE",
                explanation = "",
                sourceFileName = "seed.txt",
                createdAt = 4L,
                updatedAt = 4L,
            ),
        )
        db.wrongItemDao().upsert(
            WrongItemEntity(
                questionId = 101L,
                bankId = 1L,
                wrongCount = 1,
                lastWrongAt = 10L,
                corrected = false,
                pendingReview = true,
            ),
        )
        db.favoriteDao().upsert(FavoriteEntity(questionId = 102L, createdAt = 10L))
    }

    @Test
    fun threeTabWorkbenchAndActiveBankPersistence() {
        runBlocking { seedSampleBanks() }
        mountRoot()

        waitTag("home-hero-card")
        // 3 Tab 导航（学习 / 题库 / 我的）
        compose.onNodeWithText("学习").assertIsDisplayed()
        compose.onNodeWithText("题库").assertIsDisplayed()
        compose.onNodeWithText("我的").assertIsDisplayed()
        compose.onNodeWithText("练习").assertDoesNotExist()

        // LintiProgressRing 已接入首页学习主卡
        compose.onNodeWithTag("home-progress-ring").assertIsDisplayed()

        // 切换当前题库并验证持久化到 QuizPreferences
        compose.onNodeWithTag("home-bank-switcher").performClick()
        waitTag("switch-bank-2")
        compose.onNodeWithTag("switch-bank-2").assertExists().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { viewModel.activeBankId.value == 2L }
        assertEquals(2L, container.quizPreferences.activeBankId.value)

        // 切至「题库」Tab，确认当前学习标记同步展示
        compose.onNodeWithText("题库").performClick()
        waitTag("bank-card-2")
        compose.onNodeWithText("当前学习").assertIsDisplayed()

        // 切回「学习」Tab，保持已选当前题库
        compose.onNodeWithText("学习").performClick()
        waitTag("home-bank-switcher")
        compose.onNodeWithText("药理学精讲").assertIsDisplayed()
    }

    @Test
    fun pasteImportRoutesToReviewAndPersistsNewBank() {
        mountRoot()

        waitText("粘贴导题")
        compose.onNodeWithText("粘贴导题").performClick()
        waitTag("paste-input")

        // 打开模板并填入示例文本，点击开始解析
        compose.onNodeWithTag("paste-template-btn").performClick()
        waitTag("paste-fill-sample-btn")
        compose.onNodeWithTag("paste-fill-sample-btn").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        compose.onNodeWithTag("paste-submit-btn").performClick()

        // 监听 importNavigation 自动跳转校对页
        waitText("校对并入库")
        assertTrue(viewModel.importState.value.drafts.isNotEmpty())
        val expectedDraftCount = viewModel.importState.value.drafts.size

        // 确认入库为新题库
        waitText("创建并入库 $expectedDraftCount 题")
        compose.onNodeWithText("创建并入库 $expectedDraftCount 题").performClick()
        waitDb {
            val banks = db.questionBankDao().getAll()
            banks.size == 1 && db.questionDao().getByBank(banks.single().id).size == expectedDraftCount
        }
    }

    @Test
    fun eyeCarePaperModeSyncsAcrossQuizThemeAndAppearanceSettings() {
        runBlocking { seedSampleBanks() }
        var observedEyeCare = false
        var observedBackground = Color.Unspecified
        mountRoot { eyeCare, bg, _ ->
            observedEyeCare = eyeCare
            observedBackground = bg
        }

        waitTag("home-hero-card")
        assertFalse(observedEyeCare)
        assertNotEquals(EyeCarePaperPalette.background, observedBackground)

        // 进入刷题页并在更多设置中开启护眼纸张模式
        compose.onNodeWithText("开始顺序练习").performClick()
        waitText("主动脉弓发出的三大分支不包括哪项", substring = true)
        compose.onNodeWithContentDescription("更多设置").performClick()
        waitTag("quiz-setting-eye-care")
        compose.onNodeWithTag("quiz-setting-eye-care").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.waitForIdle()

        assertTrue(viewModel.eyeCarePaperMode.value)
        assertTrue(observedEyeCare)
        assertEquals(EyeCarePaperPalette.background, observedBackground)

        // 返回首页 -> 「我的」 -> 「外观」核验开关同步且可关闭
        compose.onNodeWithContentDescription("返回").performClick()
        waitText("我的")
        compose.onNodeWithText("我的").performClick()
        waitText("外观")
        compose.onNodeWithText("外观").performClick()
        waitTag("appearance-eye-care-switch")
        compose.onNodeWithTag("appearance-eye-care-switch").assertIsOn().performClick()
        compose.waitForIdle()

        assertFalse(viewModel.eyeCarePaperMode.value)
        assertFalse(observedEyeCare)
        assertNotEquals(EyeCarePaperPalette.background, observedBackground)
    }

    @Test
    fun bankDetailBatchSectionFiltersPracticesMovesAndDeletesQuestions() {
        runBlocking { seedSampleBanks() }
        mountRoot()

        // 进入「题库」Tab -> 打开「临床解剖学」详情页
        waitText("题库")
        compose.onNodeWithText("题库").performClick()
        waitTag("bank-card-1")
        compose.onNodeWithTag("bank-card-1").performClick()
        waitTag("bank-home-list")

        // 滚动到嵌入式题目管理区
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("bank-batch-toggle", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                run {
                    compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-batch-toggle"))
                    compose.onAllNodesWithTag("bank-batch-toggle", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
        }
        compose.onNodeWithTag("bank-filter-wrong").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        // 点击「刷当前 1 题」进入 QuizScreen，验证仅包含筛选出的错题 101
        compose.onNodeWithTag("bank-practice-filtered-btn").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("quiz-answer-sheet-button").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(viewModel.quizState.value.active)
        assertEquals(listOf(101L), viewModel.quizState.value.questions.map { it.questionId })

        // 返回题库详情，切回「全部」，测试批量归类章节（在 viewModelScope 执行）
        compose.onNodeWithContentDescription("返回").performClick()
        waitTag("bank-home-list")
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-batch-toggle"))
        compose.onNodeWithTag("bank-filter-all").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("bank-batch-toggle").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-question-item-102"))
        compose.onNodeWithTag("bank-question-item-102").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-batch-move-btn"))
        compose.onNodeWithTag("bank-batch-move-btn").performSemanticsAction(SemanticsActions.OnClick)
        waitTag("bank-chapter-option-10")
        compose.onNodeWithTag("bank-chapter-option-10").performSemanticsAction(SemanticsActions.OnClick)
        waitDb { db.questionDao().getById(102L)?.chapterId == 10L }

        // 测试批量删除题目（在 viewModelScope 执行）
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-batch-toggle"))
        compose.onNodeWithTag("bank-batch-toggle").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-question-item-103"))
        compose.onNodeWithTag("bank-question-item-103").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasTestTag("bank-batch-delete-btn"))
        compose.onNodeWithTag("bank-batch-delete-btn").performSemanticsAction(SemanticsActions.OnClick)
        waitText("确认删除")
        compose.onNodeWithText("确认删除").performSemanticsAction(SemanticsActions.OnClick)
        waitDb { db.questionDao().getByBank(1L).map { it.id } == listOf(101L, 102L) }
    }

    @Test
    fun messagesChannelPreservesRapidAndDuplicateMessagesWithoutSwallowing() = runBlocking {
        viewModel.showMessage("提示甲")
        viewModel.showMessage("提示乙")
        viewModel.showMessage("提示甲")
        val received = withTimeoutOrNull(3_000) {
            viewModel.messages.take(3).toList()
        }
        assertEquals(listOf("提示甲", "提示乙", "提示甲"), received)
        assertEquals("提示甲", viewModel.message.value)
    }
}
