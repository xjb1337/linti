package com.xjb.linti.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionShufflerTest {
    @Test
    fun `shuffleDeterministic is reproducible and round-trips multi-select labels`() {
        val multi = Question(
            id = 42L,
            bankId = 1L,
            type = QuestionType.MULTI,
            stem = "多选测试",
            options = listOf(
                QuestionOption("A", "选项一"),
                QuestionOption("B", "选项二"),
                QuestionOption("C", "选项三"),
                QuestionOption("D", "选项四"),
            ),
            answer = "BD",
            sourceFileName = "测试",
        )
        val first = OptionShuffler.shuffleDeterministic(multi, 1.0, seed = 7L)
        val second = OptionShuffler.shuffleDeterministic(multi, 1.0, seed = 7L)
        assertEquals(first.options, second.options)
        assertEquals(first.correctAnswer, second.correctAnswer)
        assertEquals(first.labelMap, second.labelMap)

        val mapped = OptionShuffler.mapOriginalAnswerToShuffled("BD", first.labelMap)
        assertEquals(first.correctAnswer, mapped)
        assertEquals("BD", QuizSession.mapAnswerToOriginal(mapped, first.labelMap))

        val judge = Question(id = 43L, bankId = 1L, type = QuestionType.JUDGE, stem = "判断", answer = "true", sourceFileName = "测试")
        val judgeQuiz = OptionShuffler.shuffleDeterministic(judge, 1.0, seed = 7L)
        assertTrue(judgeQuiz.labelMap.isEmpty())
    }
}
