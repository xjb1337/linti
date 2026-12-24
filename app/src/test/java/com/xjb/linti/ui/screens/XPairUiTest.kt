package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.aigeneration.AiDraftFields
import com.xjb.linti.data.aigeneration.AiQuestionDraft
import com.xjb.linti.domain.AppearanceMode
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.TypeStats
import com.xjb.linti.ui.QuizUiState
import com.xjb.linti.ui.components.QuestionDraftEditor
import com.xjb.linti.ui.components.QuizAnswerSheetModalContent
import com.xjb.linti.ui.components.buildAnswerSheetEntries
import com.xjb.linti.ui.components.groupAnswerSheetEntriesByType
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class XPairUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val sharedOpts = listOf(
        QuestionOption("A", "选项甲"),
        QuestionOption("B", "选项乙"),
        QuestionOption("C", "选项丙"),
        QuestionOption("D", "选项丁"),
        QuestionOption("E", "选项戊"),
    )

    @Test
    fun aiQuestionFormSupportsXPairPresetAndEstimateLimit() {
        var counts by mutableStateOf(QuestionType.entries.associateWith { 0 })
        var groups by mutableIntStateOf(0)
        var topic by mutableStateOf("心血管")

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    AiQuestionFormContent(
                        topicMode = true,
                        topic = topic,
                        selected = emptySet(),
                        counts = counts,
                        questions = emptyList(),
                        loading = false,
                        error = null,
                        onTopicMode = {},
                        onTopic = { topic = it },
                        onSelected = {},
                        onCount = { type, v -> counts = counts + (type to v) },
                        onApplyCounts = { counts = it },
                        onSettings = {},
                        onGenerate = {},
                        xPairGroups = groups,
                        onXPairGroups = { groups = it },
                        onApplyPreset = { c, g ->
                            counts = c
                            groups = g
                        },
                    )
                }
            }
        }

        compose.onNodeWithTag("ai-preset-xpair2").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(2, groups)
            assertEquals(0, counts.values.sum())
        }
        compose.onNodeWithText("预计 6 题").assertExists()
        compose.onNodeWithText("生成 2 组配对").performScrollTo().assertIsEnabled()

        // 10 normal + 5 groups * 3 = 25 -> auto-batches into 2 batches and remains incrementable
        compose.runOnIdle {
            counts = QuestionType.entries.associateWith { if (it == QuestionType.SINGLE) 10 else 0 }
            groups = 5
        }
        compose.onNodeWithTag("ai-xpair-plus").performScrollTo().assertIsEnabled()
        compose.onNodeWithText("预计 25 题 · 2 批").assertExists()

        // Anti-typo cap: 50 groups -> cannot increment xPairGroups further
        compose.runOnIdle { groups = AI_QUESTION_MAX_XPAIR_GROUPS }
        compose.onNodeWithTag("ai-xpair-plus").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun aiDraftListShowsXPairGroupBadgesAndApprovesWholeGroup() {
        var approvedGroupKey: String? = null
        val f1 = AiDraftFields(
            type = "MULTI",
            stem = "配对小题 1",
            options = emptyList(),
            answer = "AB",
            explanation = "解析 1",
            draftGroupKey = "xp_1",
            groupType = QuestionGroupType.SHARED_OPTIONS.name,
            sharedStem = "共用说明文字",
            sharedOptions = sharedOpts,
            groupOrder = 1,
        )
        val f2 = f1.copy(stem = "配对小题 2", answer = "CDE", explanation = "解析 2", groupOrder = 2)
        val drafts = listOf(
            AiQuestionDraft(1L, 7L, f1, emptyList(), 1L),
            AiQuestionDraft(2L, 7L, f2, emptyList(), 2L),
        )

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    AiDraftListContent(
                        drafts = drafts,
                        onEdit = {},
                        onApprove = {},
                        onDiscard = {},
                        onApproveAll = {},
                        onApproveGroup = { approvedGroupKey = it },
                    )
                }
            }
        }

        compose.onAllNodesWithText("X型配对")[0].assertExists()
        compose.onNodeWithText("同组 1/2").assertExists()
        compose.onNodeWithText("同组 2/2").performScrollTo().assertExists()
        compose.onAllNodesWithTag("ai-approve-group-xp_1")[0].performScrollTo().performClick()
        compose.runOnIdle { assertEquals("xp_1", approvedGroupKey) }
    }

    @Test
    fun topicPracticeSplitsMultiAndXPairFilters() {
        var capturedDisplayTypes: Set<QuestionDisplayType>? = null
        val bank = topicBank(1L, "配对测试库")
        val normalMulti = topicQuestion(10L, 1L, QuestionType.MULTI)
        val xPair1 = Question(
            id = 11L,
            bankId = 1L,
            type = QuestionType.MULTI,
            stem = "配对题 1",
            options = sharedOpts,
            answer = "AB",
            groupId = 99L,
            groupOrder = 1,
            groupType = QuestionGroupType.SHARED_OPTIONS,
            sharedOptions = sharedOpts,
        )
        val xPair2 = xPair1.copy(id = 12L, stem = "配对题 2", groupOrder = 2)

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    TopicPracticeSetupContent(
                        banks = listOf(bank),
                        questions = listOf(normalMulti, xPair1, xPair2),
                        initialBankId = 1L,
                        onBack = {},
                        onStart = { _, _, _, _ -> },
                        onStartByDisplayType = { _, dt, _, _ -> capturedDisplayTypes = dt },
                    )
                }
            }
        }

        compose.onNodeWithTag("topic-type-MULTI").assertTextContains("多选 1")
        compose.onNodeWithTag("topic-type-X_PAIR").assertTextContains("X型配对 2")
        compose.onNodeWithTag("topic-type-MULTI").performClick()
        compose.onNodeWithTag("topic-total").assertTextContains("可练 2 题")
        compose.onNodeWithTag("topic-start").performClick()
        compose.runOnIdle { assertEquals(setOf(QuestionDisplayType.X_PAIR), capturedDisplayTypes) }
    }

    @Test
    fun answerSheetOrdersXPairBetweenMultiAndJudge() {
        fun q(id: Long, type: QuestionType, groupType: QuestionGroupType? = null) = QuizQuestion(
            questionId = id,
            bankId = 1L,
            sourceNumber = id.toString(),
            type = type,
            stem = "题干 $id",
            options = sharedOpts,
            correctAnswer = if (type == QuestionType.MULTI) "AB" else "A",
            explanation = "",
            groupId = if (groupType != null) 50L else null,
            groupType = groupType,
            sharedOptions = if (groupType != null) sharedOpts else emptyList(),
        )
        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(
                q(1L, QuestionType.ESSAY),
                q(2L, QuestionType.MULTI, QuestionGroupType.SHARED_OPTIONS),
                q(3L, QuestionType.JUDGE),
                q(4L, QuestionType.MULTI),
                q(5L, QuestionType.SINGLE),
            ),
            currentIndex = 0,
        )
        val sections = groupAnswerSheetEntriesByType(buildAnswerSheetEntries(quiz) { QuestionOutcome.UNANSWERED })
        assertEquals(
            listOf(
                QuestionDisplayType.SINGLE,
                QuestionDisplayType.MULTI,
                QuestionDisplayType.X_PAIR,
                QuestionDisplayType.JUDGE,
                QuestionDisplayType.ESSAY,
            ),
            sections.map { it.displayType },
        )

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    QuizAnswerSheetModalContent(
                        quiz = quiz,
                        outcomeProvider = { QuestionOutcome.UNANSWERED },
                        isSubmitting = false,
                        onSelectQuestion = {},
                        onSubmitExam = {},
                        onDismiss = {},
                    )
                }
            }
        }
        compose.onNodeWithTag("answer-sheet-section-X_PAIR").assertIsDisplayed()
        compose.onNodeWithText("X型配对题").assertIsDisplayed()
    }

    @Test
    fun draftEditorTogglesSharedOptionsBetweenBTypeAndXPairAndResultShowsXPairLabel() {
        var draft by mutableStateOf(
            DraftQuestion(
                sourceNumber = "1",
                type = QuestionType.MULTI,
                stem = "配对题干",
                options = emptyList(),
                answer = "AB",
                groupType = QuestionGroupType.SHARED_OPTIONS,
                sharedOptions = sharedOpts,
            ),
        )
        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    Column {
                        QuestionDraftEditor(
                            draft = draft,
                            index = 0,
                            onChange = { draft = it },
                        )
                        TypeStatsRow(
                            TypeStats(
                                type = QuestionType.MULTI,
                                total = 2,
                                correct = 1,
                                wrong = 1,
                                unanswered = 0,
                                score = 2.0,
                                maxScore = 4.0,
                                displayType = QuestionDisplayType.X_PAIR,
                            ),
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("A. 选项甲").assertExists()
        compose.onNodeWithText("X型配对").assertExists()
        compose.onNodeWithTag("draft-shared-toggle-single-0").performClick()
        compose.runOnIdle { assertEquals(QuestionType.SINGLE, draft.type) }
        compose.onNodeWithTag("draft-shared-toggle-multi-0").performClick()
        compose.runOnIdle { assertEquals(QuestionType.MULTI, draft.type) }
    }

    @Test
    fun xPairGroupHeaderJumpsToSiblingAndTogglesSharedStem() {
        val q1 = QuizQuestion(
            questionId = 1L,
            bankId = 1L,
            sourceNumber = "1",
            type = QuestionType.MULTI,
            stem = "小题 1",
            options = sharedOpts,
            correctAnswer = "AB",
            explanation = "",
            groupId = 77L,
            groupOrder = 1,
            sharedStem = "这里是共用说明",
            groupType = QuestionGroupType.SHARED_OPTIONS,
            sharedOptions = sharedOpts,
        )
        val q2 = q1.copy(questionId = 2L, sourceNumber = "2", stem = "小题 2", groupOrder = 2)
        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(q1, q2),
            committedIds = setOf(2L),
            currentIndex = 0,
        )
        var jumpedTo = -1

        compose.setContent {
            LintiTheme(appearanceMode = AppearanceMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) {
                    XPairGroupHeader(
                        currentQuestion = q1,
                        groupMembers = listOf(0 to q1, 1 to q2),
                        quiz = quiz,
                        outcomeProvider = { QuestionOutcome.CORRECT },
                        fontScale = 1f,
                        onJumpToIndex = { jumpedTo = it },
                    )
                }
            }
        }

        compose.onNodeWithText("X型配对 · 共用备选答案").assertIsDisplayed()
        compose.onNodeWithText("第 1 / 2 小题").assertIsDisplayed()
        compose.onNodeWithTag("quiz-xpair-sibling-2").performClick()
        compose.runOnIdle { assertEquals(1, jumpedTo) }
        compose.onNodeWithTag("quiz-xpair-shared-stem").assertDoesNotExist()
        compose.onNodeWithTag("quiz-xpair-stem-toggle").performClick()
        compose.onNodeWithTag("quiz-xpair-shared-stem").assertIsDisplayed()
    }
}
