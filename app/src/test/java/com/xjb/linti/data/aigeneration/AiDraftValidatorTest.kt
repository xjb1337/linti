package com.xjb.linti.data.aigeneration

import com.xjb.linti.domain.QuestionOption
import org.junit.Assert.*
import org.junit.Test

class AiDraftValidatorTest {
    private val options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙"), QuestionOption("C", "丙"))
    private val valid = AiDraftFields("SINGLE", "虚构题干", options, "A", "虚构解析")
    private fun invalid(fields: AiDraftFields, problem: String) = assertTrue(AiDraftValidator.validate(fields).toString(), AiDraftValidator.validate(fields).any { it.contains(problem) })

    @Test fun validatesEachFieldAndNeverFillsMissingAnswer() {
        assertTrue(AiDraftValidator.validate(valid).isEmpty())
        invalid(valid.copy(type = "FILL"), "不能有选项")
        invalid(valid.copy(type = "UNKNOWN"), "题型")
        val fill = AiDraftFields(
            type = "FILL",
            stem = "TCP 是面向____的传输层协议。",
            options = emptyList(),
            answer = "连接",
            acceptedAnswers = listOf(listOf("连接", "有连接")),
            explanation = "TCP 需要三次握手建立连接。",
        )
        assertTrue(AiDraftValidator.validate(fill).isEmpty())
        invalid(fill.copy(acceptedAnswers = emptyList()), "空数与答案数不一致")
        val essay = AiDraftFields(
            type = "ESSAY",
            stem = "简述 HTTP 与 HTTPS 的区别。",
            options = emptyList(),
            answer = "HTTPS 在 HTTP 基础上加入 TLS/SSL 加密传输。",
            explanation = "核心在于加密与身份认证。",
        )
        assertTrue(AiDraftValidator.validate(essay).isEmpty())
        invalid(essay.copy(answer = ""), "待补参考答案")
        val materialDraft = valid.copy(material = true, materialText = "虚构材料：甲与乙。", sourceExcerpt = "甲与乙")
        assertTrue(AiDraftValidator.validate(materialDraft).isEmpty())
        invalid(materialDraft.copy(sourceExcerpt = "不存在"), "出处片段不在材料中")
        invalid(valid.copy(stem = "  "), "题干")
        invalid(valid.copy(explanation = ""), "解析")
        invalid(valid.copy(options = emptyList()), "数量")
        invalid(valid.copy(options = List(9) { QuestionOption("A", "甲") }), "数量")
        invalid(valid.copy(options = listOf(QuestionOption("A", "甲"), QuestionOption("a", "乙"))), "重复")
        invalid(valid.copy(options = listOf(QuestionOption("", "甲"), QuestionOption("B", "乙"))), "标签")
        invalid(valid.copy(options = listOf(QuestionOption("Z", "甲"), QuestionOption("B", "乙"))), "标签")
        invalid(valid.copy(options = listOf(QuestionOption("A", ""), QuestionOption("B", "乙"))), "内容")
        invalid(valid.copy(invalidOptions = true), "格式")
        invalid(valid.copy(expectedType = "MULTI"), "不一致")
        val missing = AiDraftCodec.parseResponse("""{"questions":[{"type":"SINGLE","stem":"虚构题干","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"explanation":"虚构解析"}]}""", 1).single()
        assertEquals("", missing.answer)
        invalid(missing, "待补答案")
        assertEquals(missing, AiDraftCodec.decode(AiDraftCodec.encode(missing)))
    }

    @Test fun validatesSingleMultiAndJudgeWithoutLooseAnswerGuessing() {
        invalid(valid.copy(answer = "AB"), "单选")
        invalid(valid.copy(answer = "D"), "不在选项")
        invalid(valid.copy(answer = "答案 A"), "格式")
        invalid(valid.copy(answer = "AA"), "重复")
        val multi = valid.copy(type = "MULTI", answer = "A,B")
        assertTrue(AiDraftValidator.validate(multi).isEmpty())
        invalid(multi.copy(answer = "A"), "至少")
        invalid(multi.copy(answer = "AD"), "不在选项")
        val judge = valid.copy(type = "JUDGE", options = emptyList(), answer = "true")
        assertTrue(AiDraftValidator.validate(judge).isEmpty())
        assertTrue(AiDraftValidator.validate(judge.copy(answer = "错误")).isEmpty())
        invalid(judge.copy(answer = "正确但不完整"), "答案无效")
        invalid(judge.copy(options = options), "不能有选项")
        invalid(judge.copy(answer = ""), "待补答案")
    }

    @Test fun malformedEnvelopeRejectedButBadItemRemainsEditable() {
        for (body in listOf("不是 JSON", "[]", "{}", "{\"questions\":null}", "{\"questions\":[]}", "{\"questions\":[{}]} trailing", "{questions:[{}]}", "{'questions':[{}]}", "{\"questions\":[{},]}", "{\"questions\":[{}],\"questions\":[]}")) {
            assertTrue(body, runCatching { AiDraftCodec.parseResponse(body, 1) }.isFailure)
        }
        for (body in listOf("{\"questions\":[null]}", "{\"questions\":[{}]}", "{\"questions\":[{\"options\":42}]}")) {
            val draft = AiDraftCodec.parseResponse(body, 1).single()
            assertTrue(AiDraftValidator.validate(draft).isNotEmpty())
            assertEquals("", draft.answer)
        }
    }

    @Test fun validatesAndRoundTripsSharedOptionsXPairDrafts() {
        val shared = listOf(
            QuestionOption("A", "选项甲"),
            QuestionOption("B", "选项乙"),
            QuestionOption("C", "选项丙"),
            QuestionOption("D", "选项丁"),
            QuestionOption("E", "选项戊"),
        )
        val xPair = AiDraftFields(
            type = "MULTI",
            stem = "属于第一组的选项有？",
            options = emptyList(),
            answer = "AC",
            explanation = "甲和丙符合条件。",
            draftGroupKey = "xpair-1",
            groupType = "SHARED_OPTIONS",
            sharedStem = "共用提示语",
            sharedOptions = shared,
            groupOrder = 1,
        )
        assertTrue(xPair.isSharedOptions)
        assertTrue(AiDraftValidator.validate(xPair).isEmpty())
        assertEquals(xPair, AiDraftCodec.decode(AiDraftCodec.encode(xPair)))

        // 兼容模型省略 options 字段的 SHARED_OPTIONS 返回
        val parsed = AiDraftCodec.parseResponse(
            """{"questions":[{"type":"MULTI","draftGroupKey":"xpair-1","groupType":"SHARED_OPTIONS","sharedStem":"提示","sharedOptions":[{"label":"A","text":"甲"},{"label":"B","text":"乙"},{"label":"C","text":"丙"}],"groupOrder":2,"stem":"子题二","answer":"AB","explanation":"解析"}]}""",
            1,
        ).single()
        assertFalse(parsed.invalidOptions)
        assertTrue(AiDraftValidator.validate(parsed).isEmpty())
        assertEquals("xpair-1", parsed.draftGroupKey)
        assertEquals(2, parsed.groupOrder)
        assertEquals(3, parsed.sharedOptions.size)

        // 旧草稿 JSON 缺省 5 个新字段应安全回退默认值
        val legacy = AiDraftCodec.decode("""{"type":"SINGLE","stem":"旧题","options":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}],"answer":"A","explanation":"解析"}""")
        assertNull(legacy.draftGroupKey)
        assertNull(legacy.groupType)
        assertNull(legacy.sharedStem)
        assertTrue(legacy.sharedOptions.isEmpty())
        assertEquals(0, legacy.groupOrder)

        // 异常校验
        invalid(xPair.copy(sharedOptions = listOf(QuestionOption("A", "仅一项"))), "共用选项数量")
        invalid(xPair.copy(sharedOptions = List(9) { QuestionOption(('A' + (it % 8)).toString(), "项$it") }), "共用选项数量")
        invalid(xPair.copy(sharedOptions = listOf(QuestionOption("A", "甲"), QuestionOption("a", "乙"))), "共用选项标签重复")
        invalid(xPair.copy(sharedOptions = listOf(QuestionOption("A", ""), QuestionOption("B", "乙"))), "共用选项内容为空")
        invalid(xPair.copy(answer = "A"), "至少")
        invalid(xPair.copy(answer = "AF"), "不在共用选项中")

        val missingShared = AiDraftCodec.parseResponse(
            """{"questions":[{"type":"MULTI","groupType":"SHARED_OPTIONS","stem":"子题","answer":"AB","explanation":"解析"}]}""",
            1,
        ).single()
        assertTrue(missingShared.invalidOptions)
        invalid(missingShared, "选项格式无效")
    }
}
