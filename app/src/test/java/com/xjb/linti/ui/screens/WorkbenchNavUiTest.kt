package com.xjb.linti.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.nav.LintiBottomBar
import com.xjb.linti.ui.nav.Routes
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class WorkbenchNavUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() {
        SearchHistoryStore.clear()
        app.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        viewModel = LintiViewModel(app, container)
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        SearchHistoryStore.clear()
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

    private suspend fun seedTwoBanks() {
        db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "临床解剖学", createdAt = 1L, updatedAt = 100L))
        db.questionBankDao().insert(QuestionBankEntity(id = 2L, name = "药理学精讲", createdAt = 2L, updatedAt = 50L))
        val opts = """[{"label":"A","text":"动脉"},{"label":"B","text":"静脉"}]"""
        db.questionDao().insert(
            QuestionEntity(
                id = 101L,
                bankId = 1L,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "主动脉弓发出的三大分支不包括哪项",
                optionsJson = opts,
                answer = "A",
                explanation = "解剖学核心考点",
                knowledgePoint = "心血管解剖",
                sourceFileName = "mock.txt",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 102L,
                bankId = 1L,
                sourceNumber = "2",
                type = "MULTI",
                stem = "关于静脉瓣的解剖特点下列说法正确的是",
                optionsJson = opts,
                answer = "AB",
                explanation = "多选解析",
                knowledgePoint = "循环系统",
                sourceFileName = "mock.txt",
                createdAt = 2L,
                updatedAt = 2L,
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
                knowledgePoint = "抗菌药物",
                sourceFileName = "mock.txt",
                createdAt = 3L,
                updatedAt = 3L,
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
    fun threeTabBottomBarAndRoutesMatchKaoshbaoArchitecture() {
        assertEquals(setOf(Routes.Home, Routes.Banks, Routes.Settings), Routes.topLevel)
        assertEquals("paste_import", Routes.PasteImport)
        assertEquals("practice", Routes.Practice)

        var current by mutableStateOf(Routes.Home)
        val visited = mutableListOf<String>()
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    LintiBottomBar(
                        currentRoute = current,
                        onNavigate = {
                            visited.add(it)
                            current = it
                        },
                    )
                }
            }
        }

        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("学习").assertIsDisplayed()
        compose.onNodeWithText("题库").assertIsDisplayed()
        compose.onNodeWithText("我的").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("练习").fetchSemanticsNodes().isEmpty())

        compose.onNodeWithText("题库").performClick()
        assertEquals(listOf(Routes.Banks), visited)
        compose.onNodeWithTag("bottom-nav-${Routes.Banks}").assertIsSelected()

        compose.onNodeWithText("我的").performClick()
        assertEquals(listOf(Routes.Banks, Routes.Settings), visited)
        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").assertIsSelected()
    }

    @Test
    fun buildHighlightedTextHighlightsCaseInsensitiveAndMultiWordMatches() {
        val color = Color.Blue
        val bg = Color.Cyan
        val single = buildHighlightedText("Hello Kotlin and kotlin", "kotlin", color, bg)
        assertEquals(2, single.spanStyles.size)
        assertEquals(6, single.spanStyles[0].start)
        assertEquals(12, single.spanStyles[0].end)
        assertEquals(FontWeight.SemiBold, single.spanStyles[0].item.fontWeight)
        assertEquals(color, single.spanStyles[0].item.color)
        assertEquals(bg, single.spanStyles[0].item.background)
        assertEquals(17, single.spanStyles[1].start)
        assertEquals(23, single.spanStyles[1].end)

        val multi = buildHighlightedText("主动脉弓解剖结构", "主动脉 解剖", color, bg)
        assertEquals(2, multi.spanStyles.size)
        assertEquals("主动脉", multi.text.substring(multi.spanStyles[0].start, multi.spanStyles[0].end))
        assertEquals("解剖", multi.text.substring(multi.spanStyles[1].start, multi.spanStyles[1].end))

        val blank = buildHighlightedText("无高亮文本", "   ", color, bg)
        assertTrue(blank.spanStyles.isEmpty())
    }

    @Test
    fun filterSearchQuestionsFiltersByTypeWrongAndFavorite() {
        val q1 = Question(id = 1L, bankId = 1L, type = QuestionType.SINGLE, stem = "s1", sourceFileName = "a")
        val q2 = Question(id = 2L, bankId = 1L, type = QuestionType.MULTI, stem = "s2", sourceFileName = "a")
        val q3 = Question(id = 3L, bankId = 1L, type = QuestionType.SINGLE, stem = "s3", sourceFileName = "a")
        val all = listOf(q1, q2, q3)

        assertEquals(listOf(q1, q3), filterSearchQuestions(all, QuestionType.SINGLE, false, false, setOf(1L), setOf(2L)))
        assertEquals(listOf(q1), filterSearchQuestions(all, null, true, false, setOf(1L), setOf(2L)))
        assertEquals(listOf(q2), filterSearchQuestions(all, null, false, true, setOf(1L), setOf(2L)))
        assertTrue(filterSearchQuestions(all, QuestionType.SINGLE, true, true, setOf(1L), setOf(2L)).isEmpty())
    }

    @Test
    fun resolveActiveBankPrefersExplicitIdThenRecentOpenedThenUpdatedAt() {
        assertNull(resolveActiveBank(emptyList(), null))
        val b1 = BankSummary(1L, "A", null, 1L, 100L, 10, 0, 0, 0, 0, 0, 0, 0, lastOpenedAt = 10L)
        val b2 = BankSummary(2L, "B", null, 2L, 50L, 10, 0, 0, 0, 0, 0, 0, 0, lastOpenedAt = 20L)
        assertEquals(b2, resolveActiveBank(listOf(b1, b2), null))
        assertEquals(b1, resolveActiveBank(listOf(b1, b2), 1L))
        assertEquals(b2, resolveActiveBank(listOf(b1, b2), 999L))
    }

    @Test
    fun homeWorkbenchSwitchesActiveBankAndExposesCoreGrid(): Unit = runBlocking {
        seedTwoBanks()
        var selectedBankId: Long? = null
        var chaptersBankId: Long? = null
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        HomeScreen(
                            viewModel = viewModel,
                            onReview = {},
                            onSplitImport = {},
                            onImageOcr = {},
                            onPdfOcr = {},
                            onOpenBank = {},
                            onSelectActiveBank = { selectedBankId = it },
                            onChapters = { chaptersBankId = it },
                        )
                    }
                }
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("临床解剖学").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("home-hero-card").assertIsDisplayed()
        compose.onNodeWithText("顺序练习").assertIsDisplayed()
        compose.onNodeWithText("随机练习").assertIsDisplayed()
        compose.onNodeWithText("章节练习").assertIsDisplayed()
        compose.onNodeWithText("模拟考试").assertIsDisplayed()
        compose.onNodeWithText("背题模式").assertIsDisplayed()
        compose.onNodeWithText("智能闪卡").assertIsDisplayed()
        compose.onNodeWithText("错题本").assertIsDisplayed()

        // 切换当前题库
        compose.onNodeWithTag("home-bank-switcher").performClick()
        compose.onNodeWithTag("switch-bank-2").assertExists().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { selectedBankId == 2L }
        compose.onNodeWithText("药理学精讲").assertIsDisplayed()

        // 点击章节练习携带当前切换后的 bankId
        compose.onNodeWithText("章节练习").performClick()
        assertEquals(2L, chaptersBankId)
    }

    @Test
    fun homeWorkbenchEmptyStateShowsThreeOnboardingActionsAndAi() {
        var pasteClicked = false
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        HomeScreen(
                            viewModel = viewModel,
                            onReview = {},
                            onSplitImport = {},
                            onImageOcr = {},
                            onPdfOcr = {},
                            onOpenBank = {},
                            onPasteImport = { pasteClicked = true },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("home-onboarding-card").assertIsDisplayed()
        compose.onNodeWithText("粘贴导题").assertIsDisplayed().performClick()
        assertTrue(pasteClicked)
        compose.onNodeWithText("文件导题").assertIsDisplayed()
        compose.onNodeWithText("体验示例题库").assertIsDisplayed()
        compose.onNodeWithText("AI 出题").assertIsDisplayed()
    }

    @Test
    fun banksScreenSupportsImportHubAndSettingActiveBank(): Unit = runBlocking {
        seedTwoBanks()
        var activeSelected: Long? = null
        var pasteClicked = false
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        BanksScreen(
                            viewModel = viewModel,
                            onOpenBank = {},
                            onQuiz = {},
                            onPasteImport = { pasteClicked = true },
                            onSelectActiveBank = { activeSelected = it },
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("药理学精讲").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("当前学习").assertIsDisplayed()
        compose.onNodeWithTag("set-active-bank-2").performClick()
        assertEquals(2L, activeSelected)

        compose.onNodeWithTag("banks-import-trigger").performClick()
        compose.onNodeWithText("拍照导题").assertExists()
        compose.onNodeWithText("粘贴导题").assertExists().performSemanticsAction(SemanticsActions.OnClick)
        assertTrue(pasteClicked)
    }

    @Test
    fun bankHomeScreenRendersOptionalBatchSectionSlot(): Unit = runBlocking {
        seedTwoBanks()
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        BankHomeScreen(
                            viewModel = viewModel,
                            bankId = 1L,
                            onBack = {},
                            onOpenHome = {},
                            onQuiz = {},
                            onExamSetup = {},
                            onTopicPractice = {},
                            onChapters = {},
                            onPastPapers = {},
                            onAiQuestions = {},
                            onAddQuestion = {},
                            onWrongBook = {},
                            onFavorites = {},
                            onNotes = {},
                            onSearch = {},
                            onFlashcards = {},
                            onRecite = {},
                            batchSectionSlot = { Text("批量操作占位插槽") },
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("临床解剖学").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("bank-home-list").performScrollToNode(hasText("批量操作占位插槽"))
        compose.onNodeWithText("批量操作占位插槽").assertIsDisplayed()
    }

    @Test
    fun searchScreenSupportsRecentHistoryAndQuickFilters(): Unit = runBlocking {
        seedTwoBanks()
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        SearchScreen(
                            viewModel = viewModel,
                            bankId = null,
                            onBack = {},
                            onQuiz = {},
                        )
                    }
                }
            }
        }

        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("3 条结果").fetchSemanticsNodes().isNotEmpty()
        }

        // 仅看错题筛选
        compose.onNodeWithTag("search-filter-wrong").performClick()
        compose.onNodeWithText("1 条结果").assertIsDisplayed()
        compose.onNodeWithTag("search-filter-wrong").performClick()

        // 仅看收藏筛选
        compose.onNodeWithTag("search-filter-favorite").performClick()
        compose.onNodeWithText("1 条结果").assertIsDisplayed()
        compose.onNodeWithTag("search-filter-favorite").performClick()

        // 题型筛选（判断题）
        compose.onNodeWithTag("search-filter-type-JUDGE").performClick()
        compose.onNodeWithText("1 条结果").assertIsDisplayed()
        compose.onNodeWithTag("search-filter-type-all").performClick()

        // 搜索记录与清空
        compose.onNodeWithTag("search-input").performTextInput("解剖")
        compose.waitUntil(5_000) { SearchHistoryStore.queries.contains("解剖") }
        compose.onNodeWithTag("search-input").performTextClearance()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("search-recent-pill-解剖").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("search-recent-clear").performClick()
        assertTrue(SearchHistoryStore.queries.isEmpty())
    }

    @Test
    fun settingsScreenStatsDashboardNavigatesToStats() {
        var navigatedRoute: String? = null
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onNavigate = { navigatedRoute = it },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("settings-stats-card").assertIsDisplayed().performClick()
        assertEquals(Routes.SettingsStats, navigatedRoute)
    }
}
