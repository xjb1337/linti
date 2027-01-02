package com.xjb.linti.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.data.prefs.SettingsSnapshot
import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.ui.components.parseInlineMarkdown
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 聚合无 Android/Robolectric 依赖的 UI 纯逻辑单测（毫秒级纯 JVM 运行）。 */
class UiPureLogicTest {
    @Test
    fun formatAiServiceSubtitleCoversAllProvidersAndUrls() {
        assertEquals("未配置", formatAiServiceSubtitle(SettingsSnapshot(hasApiKey = false)))
        assertEquals(
            "DeepSeek · deepseek-flash",
            formatAiServiceSubtitle(SettingsSnapshot(provider = AiProvider.DEEPSEEK, hasApiKey = true)),
        )
        assertEquals(
            "DeepSeek · deepseek-chat",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.DEEPSEEK,
                    hasApiKey = true,
                    baseUrl = "https://api.deepseek.com/v1",
                    model = "deepseek-chat",
                ),
            ),
        )
        assertEquals(
            "DeepSeek · gpt-4o-mini",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.DEEPSEEK,
                    hasApiKey = true,
                    baseUrl = "https://proxy.example.com/v1",
                ),
            ),
        )
        assertEquals(
            "OpenAI 兼容 · gpt-4o-mini",
            formatAiServiceSubtitle(SettingsSnapshot(provider = AiProvider.OPENAI_COMPATIBLE, hasApiKey = true)),
        )
        assertEquals(
            "OpenAI 兼容 · qwen-plus",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.OPENAI_COMPATIBLE,
                    hasApiKey = true,
                    baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                    model = "qwen-plus",
                ),
            ),
        )
        assertEquals(
            "自定义 · my-model",
            formatAiServiceSubtitle(
                SettingsSnapshot(
                    provider = AiProvider.CUSTOM,
                    hasApiKey = true,
                    baseUrl = "https://llm.example.com/v1",
                    model = "my-model",
                ),
            ),
        )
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
    fun filterBankQuestionsCoversAllFilterModes() {
        val items = listOf(
            BankQuestionSummary(1L, 1L, "1", QuestionType.SINGLE, "A", null, null, needsReview = false, isAnswered = false, isWrongPending = false, isFavorite = false),
            BankQuestionSummary(2L, 1L, "2", QuestionType.MULTI, "B", null, null, needsReview = false, isAnswered = true, isWrongPending = true, isFavorite = true),
            BankQuestionSummary(3L, 1L, "3", QuestionType.FILL, "C", null, null, needsReview = true, isAnswered = true, isWrongPending = false, isFavorite = false),
        )
        assertEquals(listOf(1L, 2L, 3L), filterBankQuestions(items, BankQuestionFilter.ALL).map { it.id })
        assertEquals(listOf(1L), filterBankQuestions(items, BankQuestionFilter.UNANSWERED).map { it.id })
        assertEquals(listOf(2L), filterBankQuestions(items, BankQuestionFilter.WRONG).map { it.id })
        assertEquals(listOf(2L), filterBankQuestions(items, BankQuestionFilter.FAVORITE).map { it.id })
        assertEquals(listOf(3L), filterBankQuestions(items, BankQuestionFilter.NEEDS_REVIEW).map { it.id })
    }

    @Test
    fun aiBankDefaultNamesAndCountsSummaryFormatCleanly() {
        val fallback = "AI 出题 2026-11-14"
        assertEquals("虚构主题", defaultAiBankName(" 虚构主题 ", "", "", false, fallback))
        assertEquals("虚构资料.docx", defaultAiBankName("", "正文", "虚构资料.docx", true, fallback))
        assertEquals("虚构标题", defaultAiBankName("", "导言\n## 虚构标题\n内容", "", true, fallback))
        assertEquals("虚构材料正文", defaultAiBankName("", "虚构材料正文", "", true, fallback))
        assertEquals(fallback, defaultAiBankName("", "", "", true, fallback))

        assertEquals(
            "单选 1 · 多选 1 · 判断 1 · 填空 1 · 问答 1",
            formatQuestionCountsSummary(QuestionType.entries.associateWith { 1 }),
        )
    }

    @Test
    fun `parseInlineMarkdown formats bold italic code and keeps unclosed markers`() {
        val parsed = parseInlineMarkdown("重点**记忆**与*斜体*以及`code`，保留*未闭合")
        assertEquals("重点记忆与斜体以及code，保留*未闭合", parsed.text)
        assertTrue(parsed.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold && parsed.text.substring(it.start, it.end) == "记忆" })
        assertTrue(parsed.spanStyles.any { it.item.fontStyle == FontStyle.Italic && parsed.text.substring(it.start, it.end) == "斜体" })
        assertTrue(parsed.spanStyles.any { parsed.text.substring(it.start, it.end) == "code" })
    }
}
