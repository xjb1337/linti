package com.xjb.linti.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GraderTest {
    @Test
    fun `single choice is all or nothing and missing is unanswered`() {
        val questions = listOf(question(1, QuestionType.SINGLE, "C", 2.0))
        val correct = Grader.grade(questions, mapOf(1L to "c"), ExamConfig())
        val wrong = Grader.grade(questions, mapOf(1L to "B"), ExamConfig())
        val missing = Grader.grade(questions, emptyMap(), ExamConfig())

        assertEquals(2.0, correct.totalScore, 0.0)
        assertEquals(QuestionOutcome.CORRECT, correct.outcomes.getValue(1).outcome)
        assertEquals(0.0, wrong.totalScore, 0.0)
        assertEquals(QuestionOutcome.WRONG, wrong.outcomes.getValue(1).outcome)
        assertEquals(QuestionOutcome.UNANSWERED, missing.outcomes.getValue(1).outcome)
        assertEquals(1, missing.unansweredCount)
    }

    @Test
    fun `multi choice supports no partial and partial rules`() {
        val question = question(
            id = 1,
            type = QuestionType.MULTI,
            answer = "ACD",
            points = 3.0,
            options = listOf(
                QuestionOption("A", "甲"),
                QuestionOption("B", "乙"),
                QuestionOption("C", "丙"),
                QuestionOption("D", "丁"),
            ),
        )
        val answers = mapOf(1L to "A、C")

        val noScore = Grader.grade(
            listOf(question),
            answers,
            ExamConfig(multiSelectRule = MultiSelectRule.LESS_NO_SCORE),
        )
        val partial = Grader.grade(
            listOf(question),
            answers,
            ExamConfig(multiSelectRule = MultiSelectRule.LESS_PARTIAL),
        )
        val extra = Grader.grade(
            listOf(question),
            mapOf(1L to "ABC"),
            ExamConfig(multiSelectRule = MultiSelectRule.LESS_PARTIAL),
        )

        assertEquals(0.0, noScore.totalScore, 0.0)
        assertEquals(2.0, partial.totalScore, 0.0)
        assertEquals(QuestionOutcome.WRONG, partial.outcomes.getValue(1).outcome)
        assertEquals(0.0, extra.totalScore, 0.0)
    }

    @Test
    fun `multi choice exact match gets full points`() {
        val question = question(
            id = 1,
            type = QuestionType.MULTI,
            answer = "ACD",
            points = 2.0,
            options = listOf(
                QuestionOption("A", "甲"),
                QuestionOption("B", "乙"),
                QuestionOption("C", "丙"),
                QuestionOption("D", "丁"),
            ),
        )

        val result = Grader.grade(
            listOf(question),
            mapOf(1L to "D、A、C"),
            ExamConfig(multiSelectRule = MultiSelectRule.LESS_NO_SCORE),
        )

        assertEquals(2.0, result.totalScore, 0.0)
        assertEquals(QuestionOutcome.CORRECT, result.outcomes.getValue(1).outcome)
    }

    @Test
    fun `judge accepts normalized Chinese and boolean tokens`() {
        val question = question(1, QuestionType.JUDGE, "true", 2.0)

        val correct = Grader.grade(listOf(question), mapOf(1L to "正确"), ExamConfig())
        val alsoCorrect = Grader.grade(listOf(question), mapOf(1L to "T"), ExamConfig())
        val wrong = Grader.grade(listOf(question), mapOf(1L to "错误"), ExamConfig())

        assertEquals(2.0, correct.totalScore, 0.0)
        assertEquals(2.0, alsoCorrect.totalScore, 0.0)
        assertEquals(0.0, wrong.totalScore, 0.0)
    }

    @Test
    fun `fill in is trim fullwidth and case normalized`() {
        val question = question(1, QuestionType.FILL, "Hello 世界", 2.0)
        val result = Grader.grade(
            listOf(question),
            mapOf(1L to "  ｈｅｌｌｏ　世界  "),
            ExamConfig(),
        )

        assertEquals(2.0, result.totalScore, 0.0)
        assertEquals(QuestionOutcome.CORRECT, result.outcomes.getValue(1).outcome)
    }

    @Test
    fun `reports total pass status and per type statistics`() {
        val questions = listOf(
            question(1, QuestionType.SINGLE, "A", 2.0),
            question(
                2,
                QuestionType.MULTI,
                "AB",
                2.0,
                options = listOf(
                    QuestionOption("A", "甲"),
                    QuestionOption("B", "乙"),
                ),
            ),
            question(3, QuestionType.JUDGE, "false", 2.0),
            question(4, QuestionType.FILL, "肺水肿", 2.0),
        )
        val result = Grader.grade(
            questions,
            mapOf(
                1L to "A",
                2L to "AB",
                3L to "错误",
            ),
            ExamConfig(passScore = 5.0),
        )

        assertEquals(6.0, result.totalScore, 0.0)
        assertEquals(8.0, result.maxScore, 0.0)
        assertTrue(result.passed)
        assertEquals(3, result.correctCount)
        assertEquals(0, result.wrongCount)
        assertEquals(1, result.unansweredCount)
        assertEquals(3, result.answeredCount)
        assertEquals(0.75, result.accuracy, 0.0001)
        assertEquals(4, result.typeStats.size)
        val singleStats = result.typeStats.first { it.type == QuestionType.SINGLE }
        assertEquals(1, singleStats.total)
        assertEquals(1, singleStats.correct)
        assertEquals(1.0, singleStats.accuracy, 0.0)
    }

    @Test
    fun `fails when score is below pass line`() {
        val result = Grader.grade(
            listOf(question(1, QuestionType.SINGLE, "A", 2.0)),
            mapOf(1L to "B"),
            ExamConfig(passScore = 1.0),
        )

        assertFalse(result.passed)
    }

    @Test
    fun `grades fill alternatives and essay self-assessment and checks essay eligibility`() {
        val fill = question(1, QuestionType.FILL, "甲；乙", 2.0).copy(
            acceptedAnswers = listOf(listOf("甲", "甲同义"), listOf("乙", "乙同义")),
        )
        assertEquals(QuestionOutcome.CORRECT, Grader.gradeQuestion(fill, "甲同义；乙", MultiSelectRule.LESS_NO_SCORE).outcome)
        assertEquals(QuestionOutcome.WRONG, Grader.gradeQuestion(fill, "甲同义；丙", MultiSelectRule.LESS_NO_SCORE).outcome)

        val essay = question(2, QuestionType.ESSAY, "虚构要点", 2.0)
        assertEquals(QuestionOutcome.UNANSWERED, Grader.gradeQuestion(essay, "用户文字", MultiSelectRule.LESS_NO_SCORE).outcome)
        assertEquals(QuestionOutcome.CORRECT, Grader.gradeQuestion(essay, EssayAnswer.encode("", true), MultiSelectRule.LESS_NO_SCORE).outcome)
        assertEquals(QuestionOutcome.WRONG, Grader.gradeQuestion(essay, EssayAnswer.encode("虚构", false), MultiSelectRule.LESS_NO_SCORE).outcome)

        val domainEssay = Question(id = 1, type = QuestionType.ESSAY, stem = "虚构问题", answer = "虚构要点")
        assertTrue(ExamEligibility.isEligible(domainEssay))
        assertEquals(null, ExamBuilder().build(ExamConfig(essayCount = 1, passScore = 0.0), listOf(domainEssay)).error)
        assertTrue(resolveFlashcardAnswer(domainEssay) is FlashcardAnswer.Resolved)
    }

    @Test
    fun `splits typeStats between ordinary MULTI and X_PAIR in display order`() {
        val shared = listOf(
            QuestionOption("A", "甲"),
            QuestionOption("B", "乙"),
            QuestionOption("C", "丙"),
        )
        val questions = listOf(
            question(1, QuestionType.SINGLE, "A", 1.0),
            question(2, QuestionType.MULTI, "AB", 2.0, shared),
            question(3, QuestionType.MULTI, "AC", 3.0, shared).copy(
                groupId = 77L,
                groupType = QuestionGroupType.SHARED_OPTIONS,
                sharedOptions = shared,
            ),
            question(4, QuestionType.JUDGE, "true", 1.0),
        )
        val result = Grader.grade(
            questions = questions,
            answers = mapOf(1L to "A", 2L to "AB", 3L to "A", 4L to "true"),
            config = ExamConfig(passScore = 0.0, multiSelectRule = MultiSelectRule.LESS_PARTIAL),
        )
        assertEquals(
            listOf(
                QuestionDisplayType.SINGLE,
                QuestionDisplayType.MULTI,
                QuestionDisplayType.X_PAIR,
                QuestionDisplayType.JUDGE,
            ),
            result.typeStats.map { it.effectiveDisplayType },
        )
        val multiStat = result.typeStats.first { it.displayType == QuestionDisplayType.MULTI }
        val xPairStat = result.typeStats.first { it.displayType == QuestionDisplayType.X_PAIR }
        assertEquals(QuestionType.MULTI, multiStat.type)
        assertEquals(QuestionType.MULTI, xPairStat.type)
        assertEquals(1, multiStat.correct)
        assertEquals(0, xPairStat.correct)
        assertEquals(1, xPairStat.wrong)
        assertEquals(1.5, xPairStat.score, 0.0)
        assertEquals(3.0, xPairStat.maxScore, 0.0)
    }

    private fun question(
        id: Long,
        type: QuestionType,
        answer: String,
        points: Double,
        options: List<QuestionOption> = emptyList(),
    ) = QuizQuestion(
        questionId = id,
        bankId = 1,
        sourceNumber = id.toString(),
        type = type,
        stem = "虚构题干 $id",
        options = options,
        correctAnswer = answer,
        explanation = "虚构解析",
        points = points,
    )
}
