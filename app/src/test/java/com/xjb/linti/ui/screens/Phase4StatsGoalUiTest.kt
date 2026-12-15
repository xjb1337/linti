package com.xjb.linti.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.theme.LintiTheme
import java.time.LocalDate
import java.time.ZoneId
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
class Phase4StatsGoalUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val fixedDay: LocalDate = LocalDate.of(2026, 6, 10)
    private val fixedNowMs: Long = fixedDay.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() {
        app.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        viewModel = LintiViewModel(
            application = app,
            container = container,
            clock = QuizClock { fixedNowMs },
            flashcardZone = zone,
        )
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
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
        app.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private suspend fun seedStatsData() {
        db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "临床解剖库", createdAt = 1L, updatedAt = 20L))
        db.questionBankDao().insert(QuestionBankEntity(id = 2L, name = "药理学库", createdAt = 2L, updatedAt = 10L))

        val singleOptions = """[{"label":"A","text":"甲选项"},{"label":"B","text":"乙选项"}]"""
        val multiOptions = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"},{"label":"C","text":"丙"}]"""
        db.questionDao().insert(
            QuestionEntity(
                id = 11L,
                bankId = 1L,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "心血管系统解剖单选题",
                optionsJson = singleOptions,
                answer = "A",
                explanation = "",
                tags = "心血管",
                knowledgePoint = "循环系统",
                sourceFileName = "mock.txt",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        db.questionDao().insert(
            QuestionEntity(
                id = 12L,
                bankId = 2L,
                sourceNumber = "2",
                type = "MULTI",
                stem = "抗菌药物适应证多选题",
                optionsJson = multiOptions,
                answer = "AB",
                explanation = "",
                tags = "抗菌药",
                knowledgePoint = "临床用药",
                sourceFileName = "mock.txt",
                createdAt = 2L,
                updatedAt = 2L,
            ),
        )

        val yesterdayMs = fixedDay.minusDays(1).atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
        db.questionAttemptDao().insertAll(
            listOf(
                QuestionAttemptEntity(
                    questionId = 11L,
                    bankId = 1L,
                    mode = "SEQUENCE",
                    answer = "B",
                    isCorrect = false,
                    answeredAt = yesterdayMs,
                ),
                QuestionAttemptEntity(
                    questionId = 11L,
                    bankId = 1L,
                    mode = "SEQUENCE",
                    answer = "B",
                    isCorrect = false,
                    answeredAt = fixedNowMs,
                ),
                QuestionAttemptEntity(
                    questionId = 12L,
                    bankId = 2L,
                    mode = "SEQUENCE",
                    answer = "AB",
                    isCorrect = true,
                    answeredAt = fixedNowMs,
                ),
            ),
        )
    }

    @Test
    fun dailyStudyGoalPreferencesDefaultPersistAndValidate() {
        val prefs = QuizPreferences(app)
        assertEquals(30, prefs.dailyStudyGoal.value)

        listOf<Int?>(null, 20, 30, 50, 100).forEach { goal ->
            prefs.setDailyStudyGoal(goal)
            assertEquals(goal, prefs.dailyStudyGoal.value)
            assertEquals(goal, QuizPreferences(app).dailyStudyGoal.value)
        }

        assertTrue(runCatching { prefs.setDailyStudyGoal(45) }.isFailure)
        app.getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE)
            .edit()
            .putInt("daily_study_goal", 45)
            .commit()
        assertEquals(30, QuizPreferences(app).dailyStudyGoal.value)
    }

    @Test
    fun studySettingsScreenPersistsDailyGoalSelection() {
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        StudySettingsScreen(viewModel = viewModel, onBack = {})
                    }
                }
            }
        }

        compose.onNodeWithText("每日刷题目标").assertIsDisplayed()
        compose.onNodeWithTag("daily-goal-30").assertIsSelected()

        compose.onNodeWithTag("daily-goal-50").performClick()
        compose.onNodeWithTag("daily-goal-50").assertIsSelected()
        assertEquals(50, container.quizPreferences.dailyStudyGoal.value)

        compose.onNodeWithTag("daily-goal-0").performClick()
        compose.onNodeWithTag("daily-goal-0").assertIsSelected()
        assertNull(container.quizPreferences.dailyStudyGoal.value)
    }

    @Test
    fun statsScreenEmptyStateRendersAndTogglesRangeWithoutCrash() {
        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        StatsScreen(viewModel = viewModel, onBack = {})
                    }
                }
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("近 14 天暂无作答记录").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("学习趋势").assertIsDisplayed()
        compose.onNodeWithText("近 14 天暂无作答记录").assertIsDisplayed()
        compose.onNodeWithTag("stats-range-30").performClick()
        compose.onNodeWithTag("stats-range-30").assertIsSelected()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("近 30 天暂无作答记录").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("近 30 天暂无作答记录").assertIsDisplayed()
    }

    @Test
    fun statsScreenFiltersBankAndLaunchesWeakPointTopicQuizzes() = runBlocking {
        seedStatsData()
        var quizNavigated = 0

        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        StatsScreen(
                            viewModel = viewModel,
                            onBack = {},
                            onQuiz = { quizNavigated++ },
                        )
                    }
                }
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("心血管").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag("stats-list").performScrollToNode(hasTestTag("stats-weak-tag-心血管"))
        compose.onNodeWithTag("stats-weak-tag-心血管").assertIsDisplayed()

        // 按题库筛选到药理学库后，只应保留该库的多选题与零薄弱项提示
        compose.onNodeWithTag("stats-list").performScrollToNode(hasTestTag("stats-bank-2"))
        compose.onNodeWithTag("stats-bank-2").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("暂无明显薄弱知识点").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodesWithText("心血管").fetchSemanticsNodes().isEmpty())

        // 切回全部题库后点击薄弱知识点，直接进入针对性专项练习
        compose.onNodeWithTag("stats-bank-all").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("心血管").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("stats-list").performScrollToNode(hasTestTag("stats-weak-tag-心血管"))
        compose.onNodeWithTag("stats-weak-tag-心血管").performClick()

        compose.waitUntil(5_000) { quizNavigated == 1 }
        val firstQuiz = viewModel.quizState.value
        assertTrue(firstQuiz.active)
        assertEquals(PracticeMode.TOPIC, firstQuiz.mode)
        assertEquals(listOf(11L), firstQuiz.questions.map { it.questionId })

        // 再点击题型分布中的多选题行，发起该题型薄弱练习
        compose.onNodeWithTag("stats-list").performScrollToNode(hasTestTag("stats-type-row-MULTI"))
        compose.onNodeWithTag("stats-type-row-MULTI").performClick()

        compose.waitUntil(5_000) { quizNavigated == 2 }
        val secondQuiz = viewModel.quizState.value
        assertEquals(PracticeMode.TOPIC, secondQuiz.mode)
        assertEquals(listOf(QuestionType.MULTI), secondQuiz.questions.map { it.type })
    }

    @Test
    fun homeAndPracticeShowDailyGoalProgressReachedAndHideWhenDisabled() = runBlocking {
        seedStatsData()
        container.quizPreferences.setDailyStudyGoal(20)
        var screen by mutableStateOf("home")

        compose.setContent {
            if (rendering) {
                LintiTheme {
                    Surface(Modifier.fillMaxSize()) {
                        if (screen == "home") {
                            HomeScreen(
                                viewModel = viewModel,
                                onReview = {},
                                onSplitImport = {},
                                onImageOcr = {},
                                onPdfOcr = {},
                                onOpenBank = {},
                            )
                        } else {
                            PracticeHubScreen(
                                viewModel = viewModel,
                                onOpenBank = {},
                                onOpenHome = {},
                                onQuiz = {},
                                onExamSetup = {},
                                onTopicPractice = {},
                                onExamHistory = {},
                                onWrongBook = {},
                                onFavorites = {},
                                onFlashcards = {},
                                onRecite = {},
                            )
                        }
                    }
                }
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("2 / 20 题").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("home-daily-goal-card").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("还差 18 题").assertIsDisplayed()

        // 再增加今日作答直至达标
        val extraAttempts = (1..18).map { offset ->
            QuestionAttemptEntity(
                questionId = 11L,
                bankId = 1L,
                mode = "SEQUENCE",
                answer = "A",
                isCorrect = true,
                answeredAt = fixedNowMs + offset,
            )
        }
        db.questionAttemptDao().insertAll(extraAttempts)

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("20 / 20 题").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("已达标").assertIsDisplayed()

        // 切换到练习页同步验证每日目标进度展示
        compose.runOnIdle { screen = "practice" }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("20 / 20 题").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("practice-daily-goal").assertIsDisplayed()
        compose.onNodeWithText("已达标").assertIsDisplayed()

        // 关闭每日目标后，入口隐藏
        compose.runOnIdle { viewModel.setDailyStudyGoal(null) }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("20 / 20 题").fetchSemanticsNodes().isEmpty()
        }
    }
}
