package com.xjb.linti.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.ui.LintiRoot
import com.xjb.linti.ui.nav.Routes
import com.xjb.linti.ui.shouldUseNavigationRail
import com.xjb.linti.ui.theme.LintiTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w1024dp-h900dp-mdpi", application = Application::class)
class TabletAdaptiveLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var fixture: QuizToggleTestFixture
    private var rendering by mutableStateOf(true)

    @Before
    fun setup() = runBlocking {
        ApplicationProvider.getApplicationContext<Application>()
            .getSharedPreferences("linti_quiz_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        fixture = QuizToggleTestFixture().also { it.setup() }
        fixture.container.quizPreferences.setAppearanceMode(AppearanceMode.LIGHT)
        fixture.container.quizPreferences.setShufflePracticeOptions(false)
    }

    @After
    fun close() {
        compose.runOnIdle { rendering = false }
        compose.waitForIdle()
        fixture.close()
    }

    private suspend fun seedSharedStemBank(): Long {
        val bankId = 2L
        fixture.db.questionBankDao().insert(
            QuestionBankEntity(id = bankId, name = "材料题库", createdAt = 2L, updatedAt = 2L),
        )
        val groupId = fixture.db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = bankId,
                groupType = QuestionGroupType.SHARED_STEM.name,
                sharedStem = "患者男，62岁，反复胸闷胸痛3年，加重2小时入院。心电图示 V1-V4 导联 ST 段抬高。",
                createdAt = 2L,
            ),
        )
        val opts = """[{"label":"A","text":"前壁心肌梗死"},{"label":"B","text":"下壁心肌梗死"},{"label":"C","text":"急性心包炎"}]"""
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 201L,
                bankId = bankId,
                sourceNumber = "1",
                type = "SINGLE",
                stem = "最可能的诊断是？",
                optionsJson = opts,
                answer = "A",
                explanation = "V1-V4 导联提示前壁。",
                sourceFileName = "material.txt",
                createdAt = 2L,
                updatedAt = 2L,
                groupId = groupId,
                groupOrder = 0,
            ),
        )
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 202L,
                bankId = bankId,
                sourceNumber = "2",
                type = "SINGLE",
                stem = "首选检查项目是？",
                optionsJson = opts,
                answer = "A",
                explanation = "心肌坏死标志物与冠脉造影。",
                sourceFileName = "material.txt",
                createdAt = 3L,
                updatedAt = 3L,
                groupId = groupId,
                groupOrder = 1,
            ),
        )
        return bankId
    }

    @Test
    fun adaptiveBreakpointHelpersMatchMaterialThresholds() {
        assertFalse(shouldUseNavigationRail(599.dp))
        assertTrue(shouldUseNavigationRail(600.dp))
        assertFalse(shouldUseQuizWideLayout(839.dp))
        assertTrue(shouldUseQuizWideLayout(840.dp))
    }

    @Test
    fun compactWidthKeepsBottomBarAndHidesNavigationRail() {
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Box(Modifier.size(width = 360.dp, height = 780.dp)) {
                        LintiRoot(fixture.viewModel)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("bottom-nav-${Routes.Home}").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("tablet-navigation-rail").assertDoesNotExist()
    }

    @Test
    fun mediumWidthShowsNavigationRailAndRoutesBetweenTabs() {
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Box(Modifier.size(width = 700.dp, height = 800.dp)) {
                        LintiRoot(fixture.viewModel)
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("tablet-navigation-rail").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("tablet-navigation-rail").assertIsDisplayed()
        compose.onNodeWithTag("rail-nav-${Routes.Home}").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertDoesNotExist()

        compose.onNodeWithTag("rail-nav-${Routes.Banks}").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("bank-card-1").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("rail-nav-${Routes.Banks}").assertIsSelected()
    }

    @Test
    fun wideQuizSharedStemRendersSideBySideTwoPaneLayout() = runBlocking {
        val bankId = seedSharedStemBank()
        val result = fixture.viewModel.startSequenceQuiz(bankId)
        assertTrue(result.started)

        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.size(width = 900.dp, height = 700.dp)) {
                        QuizScreen(
                            viewModel = fixture.viewModel,
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("quiz-two-pane-layout").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("quiz-two-pane-layout").assertIsDisplayed()
        compose.onNodeWithTag("quiz-shared-stem-pane").assertIsDisplayed()
        compose.onNodeWithTag("quiz-shared-stem-divider").assertIsDisplayed()
        compose.onNodeWithTag("quiz-answer-pane").assertIsDisplayed()

        val stemBounds = compose.onNodeWithTag("quiz-shared-stem-pane").fetchSemanticsNode().boundsInRoot
        val answerBounds = compose.onNodeWithTag("quiz-answer-pane").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected shared stem pane on the left of answer pane, got stem=$stemBounds answer=$answerBounds",
            stemBounds.left < answerBounds.left && stemBounds.right <= answerBounds.left,
        )
    }

    @Test
    fun wideQuizSingleQuestionRendersCenteredLayout() = runBlocking {
        fixture.startPractice()
        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.size(width = 900.dp, height = 700.dp)) {
                        QuizScreen(
                            viewModel = fixture.viewModel,
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("quiz-centered-layout").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("quiz-centered-layout").assertIsDisplayed()
        compose.onNodeWithTag("quiz-two-pane-layout").assertDoesNotExist()
        compose.onNodeWithTag("quiz-shared-stem-pane").assertDoesNotExist()
    }

    @Test
    fun compactQuizSharedStemKeepsVerticalSplitLayout() = runBlocking {
        val bankId = seedSharedStemBank()
        val result = fixture.viewModel.startSequenceQuiz(bankId)
        assertTrue(result.started)

        compose.setContent {
            if (rendering) {
                LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                    Surface(Modifier.size(width = 360.dp, height = 780.dp)) {
                        QuizScreen(
                            viewModel = fixture.viewModel,
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("quiz-shared-stem-pane").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("quiz-shared-stem-pane").assertIsDisplayed()
        compose.onNodeWithTag("quiz-shared-stem-divider").assertIsDisplayed()
        compose.onNodeWithTag("quiz-two-pane-layout").assertDoesNotExist()
        compose.onNodeWithTag("quiz-centered-layout").assertDoesNotExist()
    }
}
