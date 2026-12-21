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

    @Test
    fun `shared options group uses identical permutation and maps empty options from sharedOptions`() {
        val shared = listOf(
            QuestionOption("A", "甲"),
            QuestionOption("B", "乙"),
            QuestionOption("C", "丙"),
            QuestionOption("D", "丁"),
            QuestionOption("E", "戊"),
        )
        val q1 = Question(
            id = 101L,
            bankId = 1L,
            type = QuestionType.MULTI,
            stem = "子题1",
            options = emptyList(),
            answer = "ACD",
            groupId = 88L,
            groupOrder = 0,
            groupType = QuestionGroupType.SHARED_OPTIONS,
            sharedOptions = shared,
        )
        val q2 = q1.copy(id = 102L, stem = "子题2", answer = "BE", groupOrder = 1)
        val qOtherGroup = q1.copy(id = 103L, groupId = 89L, answer = "ACD")
        val qNoGroupId = q1.copy(id = 104L, groupId = null, answer = "ACD")

        val quiz1 = OptionShuffler.toQuizQuestion(q1, points = 2.0, shuffleOptions = true, sharedGroupSeed = 123L)
        val quiz2 = OptionShuffler.toQuizQuestion(q2, points = 2.0, shuffleOptions = true, sharedGroupSeed = 123L)
        val quizDet1 = OptionShuffler.shuffleDeterministic(q1, points = 2.0, seed = 123L)
        val quizDet2 = OptionShuffler.shuffleDeterministic(q2, points = 2.0, seed = 123L)

        // Same groupId + seed produces identical permutation and labelMap even with different question IDs
        assertEquals(quiz1.options, quiz2.options)
        assertEquals(quiz1.sharedOptions, quiz2.sharedOptions)
        assertEquals(quiz1.labelMap, quiz2.labelMap)
        assertEquals(quiz1.options, quizDet1.options)
        assertEquals(quiz1.options, quizDet2.options)
        assertEquals(quiz1.labelMap, quizDet2.labelMap)

        // Mapped answers round-trip accurately to original option texts
        assertEquals("ACD", QuizSession.mapAnswerToOriginal(quiz1.correctAnswer, quiz1.labelMap))
        assertEquals("BE", QuizSession.mapAnswerToOriginal(quiz2.correctAnswer, quiz2.labelMap))
        assertEquals(
            setOf("甲", "丙", "丁"),
            quiz1.options.filter { it.label in AnswerNormalizer.lettersIn(quiz1.correctAnswer) }.map { it.text }.toSet(),
        )
        assertEquals(
            setOf("乙", "戊"),
            quiz2.options.filter { it.label in AnswerNormalizer.lettersIn(quiz2.correctAnswer) }.map { it.text }.toSet(),
        )

        // Different groupId gets its own permutation seed (still deterministic)
        val quizOther = OptionShuffler.toQuizQuestion(qOtherGroup, points = 2.0, shuffleOptions = true, sharedGroupSeed = 123L)
        assertEquals(
            setOf("甲", "丙", "丁"),
            quizOther.options.filter { it.label in AnswerNormalizer.lettersIn(quizOther.correctAnswer) }.map { it.text }.toSet(),
        )

        // Missing groupId keeps sharedOptions unshuffled without crashing
        val quizNoGroup = OptionShuffler.toQuizQuestion(qNoGroupId, points = 2.0, shuffleOptions = true, sharedGroupSeed = 123L)
        assertEquals(shared, quizNoGroup.options)
        assertTrue(quizNoGroup.labelMap.isEmpty())
        assertEquals("ACD", quizNoGroup.correctAnswer)
    }
}
