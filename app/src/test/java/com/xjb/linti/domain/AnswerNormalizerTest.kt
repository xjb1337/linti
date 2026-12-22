package com.xjb.linti.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnswerNormalizerTest {
    @Test
    fun `normalizes sorted letters and fullwidth characters`() {
        assertEquals("ABC", AnswerNormalizer.normalizeLetters("ｃ、A、b"))
        assertEquals("", AnswerNormalizer.normalizeLetters("没有字母"))
    }

    @Test
    fun `normalizes common judge spellings`() {
        assertEquals("true", AnswerNormalizer.normalizeJudge("正确"))
        assertEquals("true", AnswerNormalizer.normalizeJudge("√"))
        assertEquals("true", AnswerNormalizer.normalizeJudge("T"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("错误"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("×"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("false"))
        assertNull(AnswerNormalizer.normalizeJudge("也许"))
    }

    @Test
    fun `fill comparison ignores case width and repeated spaces`() {
        assertEquals(
            AnswerNormalizer.normalizeFillForComparison(" ＡＢＣ　 测试 "),
            AnswerNormalizer.normalizeFillForComparison("abc 测试"),
        )
    }

    @Test
    fun `judge normalization handles negated phrases without inverting`() {
        assertEquals("false", AnswerNormalizer.normalizeJudge("非正确"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("不完全正确"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("不准确"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("不对"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("说法有误"))
        assertEquals("false", AnswerNormalizer.normalizeJudge("结论错误但前半句正确"))
    }

    @Test
    fun `option letters support beyond H up to Z`() {
        assertEquals("AIJ", AnswerNormalizer.normalizeLetters("j, i, a"))
        assertEquals(setOf("A", "I", "J"), AnswerNormalizer.lettersIn("aij"))
    }

    @Test
    fun `fillMatches rejects blank standard answer and tolerates trailing separator`() {
        org.junit.Assert.assertFalse(AnswerNormalizer.fillMatches("", ""))
        org.junit.Assert.assertFalse(AnswerNormalizer.fillMatches("   ", "   "))
        org.junit.Assert.assertTrue(
            AnswerNormalizer.fillMatches(
                userAnswer = "甲;乙;",
                correctAnswer = "甲;乙",
                acceptedAnswers = listOf(listOf("甲"), listOf("乙")),
            ),
        )
        org.junit.Assert.assertFalse(
            AnswerNormalizer.fillMatches(
                userAnswer = "甲;;乙",
                correctAnswer = "甲;乙",
                acceptedAnswers = listOf(listOf("甲"), listOf("乙")),
            ),
        )
    }
}
