package com.xjb.linti.data.import

import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.displayType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalQuestionParserTest {
    private val parser = LocalQuestionParser()

    @Test
    fun `parses standard single choice question`() {
        val result = parser.parse(resource("parser/standard_single.txt"))

        assertEquals(1, result.questions.size)
        val question = result.questions.single()
        assertEquals("1", question.sourceNumber)
        assertEquals(QuestionType.SINGLE, question.type)
        assertEquals(listOf("A", "B", "C", "D"), question.options.map { it.label })
        assertEquals("C", question.answer)
        assertTrue(question.explanation.contains("肌钙蛋白"))
        assertFalse(question.needsReview)
    }

    @Test
    fun `recognizes all supported question number variants`() {
        val text = """
            1、题干一是否完整？
            A. 选项甲
            B. 选项乙
            答案：A
            （2）题干二是否完整？
            A. 选项甲
            B. 选项乙
            答案：B
            第3题 题干三是否完整？
            A. 选项甲
            B. 选项乙
            答案：A
            4) 题干四是否完整？
            A. 选项甲
            B. 选项乙
            答案：B
        """.trimIndent()

        val result = parser.parse(text)

        assertEquals(listOf("1", "2", "3", "4"), result.questions.map { it.sourceNumber })
        assertTrue(result.questions.all { it.stem.startsWith("题干") })
    }

    @Test
    fun `normalizes multi select answer order`() {
        val text = """
            1. [多选题] 下列哪些属于虚构示例中的正确项？
            A. 甲项
            B. 乙项
            C. 丙项
            D. 丁项
            答案：B、A
        """.trimIndent()

        val result = parser.parse(text)

        assertEquals(QuestionType.MULTI, result.questions.single().type)
        assertEquals("AB", result.questions.single().answer)
        assertFalse(result.questions.single().needsReview)
    }

    @Test
    fun `normalizes judge answers`() {
        val text = """
            1. [判断题] 标准大气压下纯水在 100 摄氏度沸腾。
            答案：正确
            2. [判断题] 该虚构说法被标记为错误。
            答案：×
            3. [判断] 该虚构陈述为真。
            答案：T
            4. [判断] 该虚构陈述为假。
            答案：false
        """.trimIndent()

        val result = parser.parse(text)

        assertEquals(4, result.questions.size)
        assertEquals(listOf("true", "false", "true", "false"), result.questions.map { it.answer })
        assertTrue(result.questions.all { it.type == QuestionType.JUDGE })
    }

    @Test fun parsesEssayAndReferenceAnswer() {
        val result = parser.parse("1. [问答题] 虚构植物需要什么条件？\n参考答案：充足光照与水分。")
        assertEquals(QuestionType.ESSAY, result.questions.single().type)
        assertEquals("充足光照与水分。", result.questions.single().answer)
        assertFalse(result.questions.single().needsReview)
    }

    @Test
    fun `parses fill in the blank question`() {
        val text = """
            1. [填空题] 血液中运输氧气的主要蛋白是____。
            答案： 血红蛋白
        """.trimIndent()

        val result = parser.parse(text)
        val question = result.questions.single()

        assertEquals(QuestionType.FILL, question.type)
        assertEquals("血红蛋白", question.answer)
        assertFalse(question.needsReview)
    }

    @Test
    fun `parses option separator variants and continuation lines`() {
        val text = """
            1. 单选题 选项格式与跨行合并测试题干。
            A、选项一
            B) 选项二
            C）选项三
            D：选项四
            E. 选项五包含跨行
            继续内容
            答案：E
        """.trimIndent()

        val result = parser.parse(text)
        val question = result.questions.single()

        assertEquals(listOf("A", "B", "C", "D", "E"), question.options.map { it.label })
        assertTrue(question.options.last().text.contains("继续内容"))
        assertEquals("E", question.answer)
    }

    @Test
    fun `marks both neighboring questions when numbering jumps`() {
        val text = """
            14. 第一道虚构题干是否完整？
            A. 选项甲
            B. 选项乙
            答案：A
            16. 第二道虚构题干是否完整？
            A. 选项甲
            B. 选项乙
            答案：B
        """.trimIndent()

        val result = parser.parse(text)

        assertEquals(2, result.questions.size)
        assertTrue(result.questions.all { it.needsReview })
        assertTrue(result.questions.all { question ->
            question.reviewReasons.any { it.contains("14") && it.contains("16") }
        })
        assertFalse(result.questions.any { it.sourceNumber == "15" })
    }

    @Test
    fun `marks question without answer for review`() {
        val text = """
            1. 缺少答案的虚构题干是否完整？
            A. 选项甲
            B. 选项乙
        """.trimIndent()

        val question = parser.parse(text).questions.single()

        assertTrue(question.needsReview)
        assertTrue(question.reviewReasons.any { it.contains("未找到答案") })
    }

    @Test
    fun `marks single choice with too few options for review`() {
        val text = """
            1. [单选题] 只有一个选项的虚构题干是否完整？
            A. 唯一选项
            答案：A
        """.trimIndent()

        val question = parser.parse(text).questions.single()

        assertTrue(question.needsReview)
        assertTrue(question.reviewReasons.any { it.contains("选项不足") })
    }

    @Test
    fun `fills answers from end answer list by question number`() {
        val text = """
            1. 第一道虚构单选题题干是否完整？
            A. 甲
            B. 乙
            C. 丙
            2. 第二道虚构多选题题干是否完整？
            A. 甲
            B. 乙
            C. 丙
            3. [判断题] 第三道虚构判断题题干完整。
            参考答案：1.C 2.AB 3.正确
        """.trimIndent()

        val result = parser.parse(text)

        assertEquals(3, result.questions.size)
        assertEquals("C", result.questions[0].answer)
        assertEquals("AB", result.questions[1].answer)
        assertEquals("true", result.questions[2].answer)
        assertTrue(result.questions.none { it.reviewReasons.any { reason -> reason.contains("未找到答案") } })
    }

    @Test
    fun `splits a continuous mixed text with at least five questions`() {
        val result = parser.parse(resource("parser/mixed_questions.txt"))

        assertEquals(5, result.questions.size)
        assertEquals(
            listOf(
                QuestionType.SINGLE,
                QuestionType.MULTI,
                QuestionType.JUDGE,
                QuestionType.FILL,
                QuestionType.SINGLE,
            ),
            result.questions.map { it.type },
        )
        assertEquals(listOf("1", "2", "3", "4", "5"), result.questions.map { it.sourceNumber })
        assertTrue(result.questions.all { it.stem.isNotBlank() })
    }

    @Test
    fun `separates answer and explanation mixed on one line`() {
        val text = """
            1. 答案与解析混排的虚构题干是否完整？
            A. 甲
            B. 乙
            答案：B。解析：这是与答案同一行的解析内容。
        """.trimIndent()

        val question = parser.parse(text).questions.single()

        assertEquals("B", question.answer)
        assertEquals("这是与答案同一行的解析内容。", question.explanation)
        assertFalse(question.needsReview)
    }

    @Test
    fun `supports options through H`() {
        val text = """
            1. [多选题] 选项可扩展到 H 的虚构题干是否完整？
            A. 甲
            B. 乙
            C. 丙
            D. 丁
            E. 戊
            F. 己
            G. 庚
            H. 辛
            答案：H、A
        """.trimIndent()

        val question = parser.parse(text).questions.single()

        assertEquals(8, question.options.size)
        assertEquals(listOf("A", "B", "C", "D", "E", "F", "G", "H"), question.options.map { it.label })
        assertEquals("AH", question.answer)
    }

    @Test
    fun `empty and header only inputs return zero questions without crashing`() {
        val empty = parser.parse("   \n\n ")
        val headerOnly = parser.parse("内部练习题\n仅供内部使用")

        assertEquals(0, empty.questions.size)
        assertTrue(empty.warnings.isNotEmpty())
        assertEquals(0, headerOnly.questions.size)
        assertTrue(headerOnly.warnings.isNotEmpty())
    }

    @Test
    fun `marks answer letter outside options for review`() {
        val text = """
            1. 答案字母越界的虚构题干是否完整？
            A. 甲
            B. 乙
            答案：D
        """.trimIndent()

        val question = parser.parse(text).questions.single()

        assertTrue(question.needsReview)
        assertTrue(question.reviewReasons.any { it.contains("不在选项中") })
    }

    @Test
    fun `handles inline options and answer on one line`() {
        val text = "1. 一行内的虚构题干是否完整？ A. 甲 B. 乙 C. 丙 答案：B 解析：同一行解析。"

        val question = parser.parse(text).questions.single()

        assertEquals(3, question.options.size)
        assertEquals("B", question.answer)
        assertEquals("同一行解析。", question.explanation)
    }

    @Test
    fun `parses X-pair group headers, forces MULTI, and auto-classifies multi-letter standard shared options`() {
        val raw = """
            （1~2题共用备选答案，多选）
            A. 阿司匹林
            B. 氯吡格雷
            C. 肝素
            1. 单字母答案仍强制为多选配对？
            答案：A
            2. 缺失答案仍强制为多选配对？

            (3-4题共用备选答案，X型)
            A. 甲
            B. 乙
            C. 丙
            3. 子题三？
            答案：AC
            4. 子题四？
            答案：BC

            【X型配对题】
            A. 选项一
            B. 选项二
            C. 选项三
            5. 无范围配对五？
            答案：AB
            6. 无范围配对六？
            答案：BC

            【多选配伍题】
            A. 项甲
            B. 项乙
            7. 配伍七？
            答案：AB

            X型配对题（8~9题）
            A. 备选甲
            B. 备选乙
            C. 备选丙
            8. 范围后置八？
            答案：AC
            9. 范围后置九？
            答案：B

            （10~11题共用备选答案）
            A. 东
            B. 南
            C. 西
            D. 北
            10. 普通B型单选？
            答案：A
            11. 多字母答案自动判为X型配对？
            答案：ACD
        """.trimIndent()

        val result = parser.parse(raw)
        assertEquals(11, result.questions.size)

        // (1~2题共用备选答案，多选) -> forced MULTI even for 1-letter or missing answer
        listOf(0, 1).forEach { idx ->
            val q = result.questions[idx]
            assertEquals(QuestionType.MULTI, q.type)
            assertEquals(QuestionType.MULTI, q.explicitType)
            assertEquals(QuestionGroupType.SHARED_OPTIONS, q.groupType)
            assertEquals(QuestionDisplayType.X_PAIR, q.displayType)
            assertEquals(3, q.sharedOptions.size)
        }
        assertEquals(result.questions[0].draftGroupKey, result.questions[1].draftGroupKey)

        // (3-4题共用备选答案，X型)
        listOf(2, 3).forEach { idx ->
            val q = result.questions[idx]
            assertEquals(QuestionDisplayType.X_PAIR, q.displayType)
            assertEquals(QuestionType.MULTI, q.explicitType)
        }
        assertEquals(result.questions[2].draftGroupKey, result.questions[3].draftGroupKey)

        // 【X型配对题】 (no range)
        listOf(4, 5).forEach { idx ->
            val q = result.questions[idx]
            assertEquals(QuestionDisplayType.X_PAIR, q.displayType)
            assertEquals(QuestionType.MULTI, q.explicitType)
            assertEquals(3, q.sharedOptions.size)
        }
        assertEquals(result.questions[4].draftGroupKey, result.questions[5].draftGroupKey)

        // 【多选配伍题】
        assertEquals(QuestionDisplayType.X_PAIR, result.questions[6].displayType)
        assertEquals(QuestionType.MULTI, result.questions[6].explicitType)

        // X型配对题（8~9题）
        listOf(7, 8).forEach { idx ->
            val q = result.questions[idx]
            assertEquals(QuestionDisplayType.X_PAIR, q.displayType)
            assertEquals(QuestionType.MULTI, q.explicitType)
        }
        assertEquals(result.questions[7].draftGroupKey, result.questions[8].draftGroupKey)

        // Standard (10~11题共用备选答案): single-letter -> B-type (SINGLE), multi-letter -> X_PAIR (MULTI)
        val q10 = result.questions[9]
        val q11 = result.questions[10]
        assertEquals(q10.draftGroupKey, q11.draftGroupKey)
        assertEquals(QuestionType.SINGLE, q10.type)
        assertEquals(QuestionDisplayType.SINGLE, q10.displayType)
        assertEquals(QuestionType.MULTI, q11.type)
        assertEquals(QuestionGroupType.SHARED_OPTIONS, q11.groupType)
        assertEquals(QuestionDisplayType.X_PAIR, q11.displayType)
    }

    @Test
    fun `parses multiple shared options on the same line`() {
        val raw = """
            （1~2题共用备选答案）
            A. 阿司匹林  B. 氯吡格雷  C. 肝素
            D. 华法林  E．利伐沙班
            1. 环氧酶抑制剂是哪一种？
            答案：A
            2. P2Y12受体拮抗剂是哪一种？
            答案：B
        """.trimIndent()

        val result = parser.parse(raw)
        assertEquals(2, result.questions.size)
        result.questions.forEach { q ->
            assertEquals(QuestionGroupType.SHARED_OPTIONS, q.groupType)
            assertEquals(listOf("A", "B", "C", "D", "E"), q.sharedOptions.map { it.label })
            assertEquals(
                listOf("阿司匹林", "氯吡格雷", "肝素", "华法林", "利伐沙班"),
                q.sharedOptions.map { it.text },
            )
            assertFalse(q.needsReview)
        }
        assertEquals(result.questions[0].draftGroupKey, result.questions[1].draftGroupKey)
    }

    @Test
    fun `scopes numbering and end answers per section when exam resets from 1`() {
        val raw = """
            一、单选题
            1. 单选第一题题干是否完整？
            A. 甲
            B. 乙
            2. 单选第二题题干是否完整？
            A. 甲
            B. 乙
            二、多选题
            1. 多选第一题题干是否完整？
            A. 甲
            B. 乙
            C. 丙
            2. 多选第二题题干是否完整？
            A. 甲
            B. 乙
            C. 丙
            参考答案
            一、单选题
            1.A 2.B
            二、多选题
            1.AB 2.AC
        """.trimIndent()

        val result = parser.parse(raw)
        assertEquals(4, result.questions.size)
        assertEquals(listOf("A", "B", "AB", "AC"), result.questions.map { it.answer })
        assertTrue(result.warnings.none { it.contains("重复") })
        assertTrue(result.warnings.none { it.contains("未找到对应题目") })
        assertTrue(result.questions.none { it.reviewReasons.any { r -> r.contains("顺序异常") } })
        assertTrue(result.questions.none { it.reviewReasons.any { r -> r.contains("重复出现") } })
        assertTrue(result.questions.all { !it.needsReview })
    }

    @Test
    fun `scopes per-section inline end answers without marking ambiguousNumbers`() {
        val raw = """
            一、单选题
            1. 第一部分第一题题干？
            A. 甲
            B. 乙
            2. 第一部分第二题题干？
            A. 甲
            B. 乙
            参考答案
            1.A
            2.B
            二、多选题
            1. 第二部分第一题题干？
            A. 甲
            B. 乙
            2. 第二部分第二题题干？
            A. 甲
            B. 乙
            参考答案
            1.AB
            2.BC
        """.trimIndent()

        val result = parser.parse(raw)
        assertEquals(4, result.questions.size)
        assertEquals(listOf("A", "B", "AB", "BC"), result.questions.map { it.answer })
        assertTrue(result.warnings.none { it.contains("重复") })
        assertTrue(result.questions.none { it.reviewReasons.any { r -> r.contains("顺序异常") } })
    }

    @Test
    fun `extractEndAnswerBlock uses strict full-line matching and keeps letter-prefixed stems`() {
        val text = """
            1. 第一道虚构题干是否完整？
            A. 甲
            B. 乙
            答案
            2. A 型血患者的虚构题干是否完整？
            A. 甲型
            B. 乙型
            3. B 型血患者的虚构题干是否完整？
            A. 甲型
            B. 乙型
        """.trimIndent()

        val extracted = parser.extractEndAnswerBlock(text)
        assertTrue(extracted.answersByNumber.isEmpty())
        assertTrue(extracted.bodyText.contains("2. A 型血患者的虚构题干是否完整？"))
        assertTrue(extracted.bodyText.contains("3. B 型血患者的虚构题干是否完整？"))

        val withValidBlock = """
            1. 第一道虚构题干是否完整？
            A. 甲
            B. 乙
            2. A 型血患者的虚构题干是否完整？
            A. 甲型
            B. 乙型
            参考答案
            1.A 2.B
            3. B 型血患者的后续题干？
        """.trimIndent()

        val extractedValid = parser.extractEndAnswerBlock(withValidBlock)
        assertEquals(mapOf(1 to "A", 2 to "B"), extractedValid.answersByNumber)
        assertFalse(extractedValid.bodyText.contains("1.A 2.B"))
        assertTrue(extractedValid.bodyText.contains("3. B 型血患者的后续题干？"))
    }

    @Test
    fun `parses large multi-question paper accurately with linear line offset lookup`() {
        val count = 200
        val sb = StringBuilder()
        for (i in 1..count) {
            sb.appendLine("$i. 第${i}道批量性能测试题干是否完整？")
            sb.appendLine("A. 选项甲")
            sb.appendLine("B. 选项乙")
            sb.appendLine("答案：${if (i % 2 == 0) "B" else "A"}")
        }

        val result = parser.parse(sb.toString())
        assertEquals(count, result.questions.size)
        assertEquals("1", result.questions.first().sourceNumber)
        assertEquals(count.toString(), result.questions.last().sourceNumber)
        assertEquals("A", result.questions.first().answer)
        assertEquals("B", result.questions.last().answer)
        assertTrue(result.questions.all { !it.needsReview })
    }

    @Test
    fun `does not back-attach earlier section questions to later section group headers`() {
        val text = """
            一、单选题
            1. 第一节独立题目？
            A. 甲
            B. 乙
            答案：A

            二、共用题干题
            （1-2题共用题干）某患者持续发热三天。
            1. 第二节子题一？
            A. 丙
            B. 丁
            答案：A
            2. 第二节子题二？
            A. 戊
            B. 己
            答案：B
        """.trimIndent()

        val result = parser.parse(text)
        assertEquals(3, result.questions.size)
        assertNull(result.questions[0].draftGroupKey)
        assertNotNull(result.questions[1].draftGroupKey)
        assertEquals(result.questions[1].draftGroupKey, result.questions[2].draftGroupKey)
    }

    @Test
    fun `extractEndAnswerBlock handles more than 500 trailing answers without truncating`() {
        val count = 600
        val sb = StringBuilder()
        sb.appendLine("参考答案")
        for (i in 1..count) {
            sb.appendLine("$i. A")
        }
        val extracted = parser.extractEndAnswerBlock(sb.toString())
        assertEquals(count, extracted.answersByNumber.size)
        assertEquals("A", extracted.answersByNumber[count])
    }

    private fun resource(path: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) {
            "Missing test resource $path"
        }.bufferedReader(Charsets.UTF_8).use { it.readText() }
}
