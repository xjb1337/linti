package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.aigeneration.*
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.domain.*
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class AiQuestionContentTest {
    @get:Rule val compose = createComposeRule()
    private val valid = AiDraftFields("SINGLE", "虚构题干：哪项是甲？", listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")), "A", "虚构解析")
    @Test fun formOnlyCallsGenerateWhenTappedAndShowsSettingsError() {
        var topic by mutableStateOf("")
        var counts by mutableStateOf(mapOf(
            QuestionType.SINGLE to 1,
            QuestionType.MULTI to 0,
            QuestionType.JUDGE to 0,
            QuestionType.FILL to 0,
            QuestionType.ESSAY to 0,
        ))
        var calls = 0
        var settings = 0
        compose.setContent { LintiTheme { Surface(Modifier.fillMaxSize()) {
            AiQuestionFormContent(
                topicMode = true,
                topic = topic,
                selected = emptySet(),
                counts = counts,
                questions = emptyList(),
                loading = false,
                error = AiExplanationError.NOT_CONFIGURED,
                onTopicMode = {},
                onTopic = { topic = it },
                onSelected = {},
                onCount = { type, value -> counts = counts + (type to value) },
                onApplyCounts = { counts = it },
                onSettings = { settings++ },
                onGenerate = { calls++ },
            )
        } } }
        assertEquals(0, calls)
        compose.onNodeWithTag("ai-generate").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("ai-topic").performScrollTo().performTextInput("虚构植物")
        compose.onNodeWithTag("ai-count-plus-MULTI").performScrollTo().performClick()
        compose.onNodeWithTag("ai-count-plus-JUDGE").performScrollTo().performClick()
        assertEquals(1, counts[QuestionType.MULTI])
        assertEquals(1, counts[QuestionType.JUDGE])
        compose.onNodeWithTag("ai-preset-all5").performScrollTo().performClick()
        assertEquals(QuestionType.entries.associateWith { 1 }, counts)
        compose.onNodeWithText("前往设置").performScrollTo().performClick()
        assertEquals(1, settings); assertEquals(0, calls)
        compose.onNodeWithTag("ai-generate").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, calls)
    }
    @Test fun reviewBlocksProblemDraftAndOffersEditAndBatch() {
        var edited = 0L; var approved = 0L; var batches = 0
        val drafts = listOf(AiQuestionDraft(1, 7, valid, emptyList(), 1),
            AiQuestionDraft(2, 7, valid.copy(answer = ""), listOf("待补答案"), 2))
        compose.setContent { LintiTheme { Surface(Modifier.fillMaxSize()) {
            AiDraftListContent(drafts, { edited = it.id }, { approved = it.id }, {}, { batches++ })
        } } }
        compose.onAllNodesWithText("待补答案")[0].performScrollTo().assertExists()
        compose.onAllNodesWithText("通过")[1].assertIsNotEnabled()
        compose.onAllNodesWithText("编辑")[1].performClick(); assertEquals(2L, edited)
        compose.onAllNodesWithText("通过")[0].performScrollTo().performClick(); assertEquals(1L, approved)
        compose.onNodeWithText("通过全部可入库题目").performScrollTo().performClick(); assertEquals(1, batches)
    }
    @Test fun aiLabelAppearsOnReciteCard() {
        val question = Question(id = 1, stem = "虚构生成题", origin = QuestionOrigin.AI_GENERATED)
        compose.setContent { LintiTheme { Surface(Modifier.fillMaxSize()) { ReciteCard(question) } } }
        compose.onNodeWithText("AI 出题").assertExists()
    }

    @Test fun selectApprovableDraftIdsBlocksBrokenPairGroupAtomically() {
        val sharedOpts = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙"))
        val brokenGroupMemberOk = AiQuestionDraft(
            id = 1,
            bankId = 7,
            fields = valid.copy(
                type = "MULTI",
                answer = "AB",
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                draftGroupKey = "g-bad",
                sharedOptions = sharedOpts,
            ),
            problems = emptyList(),
            createdAt = 1,
        )
        val brokenGroupMemberBad = AiQuestionDraft(
            id = 2,
            bankId = 7,
            fields = valid.copy(
                type = "MULTI",
                answer = "",
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                draftGroupKey = "g-bad",
                sharedOptions = sharedOpts,
            ),
            problems = listOf("待补答案"),
            createdAt = 2,
        )
        val goodGroupMember = AiQuestionDraft(
            id = 3,
            bankId = 7,
            fields = valid.copy(
                type = "MULTI",
                answer = "AB",
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                draftGroupKey = "g-ok",
                sharedOptions = sharedOpts,
            ),
            problems = emptyList(),
            createdAt = 3,
        )
        val singleValid = AiQuestionDraft(id = 4, bankId = 7, fields = valid, problems = emptyList(), createdAt = 4)
        assertEquals(
            listOf(3L, 4L),
            selectApprovableDraftIds(listOf(brokenGroupMemberOk, brokenGroupMemberBad, goodGroupMember, singleValid)),
        )
        // 仅存在残缺配对组时，“通过全部可入库题目”按钮必须禁用
        compose.setContent { LintiTheme { Surface(Modifier.fillMaxSize()) {
            AiDraftListContent(listOf(brokenGroupMemberOk, brokenGroupMemberBad), {}, {}, {}, {})
        } } }
        compose.onNodeWithText("通过全部可入库题目").assertIsNotEnabled()
    }
}
