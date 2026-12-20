package com.xjb.linti.domain

import kotlin.random.Random

class ExamBuilder {
    fun build(
        config: ExamConfig,
        questions: List<Question>,
        wrongQuestionIds: Set<Long> = emptySet(),
        answeredQuestionIds: Set<Long> = emptySet(),
        random: Random = Random.Default,
    ): ExamBuildResult {
        if (config.totalQuestions == 0) {
            return ExamBuildResult(error = "未设置任何题型数量，请先配置试卷")
        }
        if (questions.isEmpty()) {
            return ExamBuildResult(error = "题库中没有可抽取的题目")
        }

        val eligibleQuestions = questions.filter(ExamEligibility::isEligible)
        val warnings = mutableListOf<String>()
        val chosen = mutableListOf<Question>()

        QuestionType.entries.forEach { type ->
            val requested = config.countFor(type)
            if (requested <= 0) return@forEach

            val available = eligibleQuestions.filter { it.type == type }
            if (available.isEmpty()) {
                warnings += "${type.label}题不足：需要 $requested 道，当前 0 道"
                return@forEach
            }

            val shuffled = available.shuffled(random)
            val wrongFirst = if (config.wrongFirst) {
                shuffled.filter { it.id in wrongQuestionIds }
            } else {
                emptyList()
            }
            val wrongFirstIds = wrongFirst.mapTo(mutableSetOf()) { it.id }
            val unansweredFirst = if (config.unansweredFirst) {
                shuffled.filter {
                    it.id !in answeredQuestionIds && it.id !in wrongFirstIds
                }
            } else {
                emptyList()
            }
            val used = (wrongFirst + unansweredFirst).mapTo(mutableSetOf()) { it.id }
            val rest = shuffled.filter { it.id !in used }
            val ordered = wrongFirst + unansweredFirst + rest
            val takeCount = minOf(requested, ordered.size)
            if (takeCount < requested) {
                warnings += "${type.label}题不足：需要 $requested 道，实际抽取 $takeCount 道"
            }
            chosen += ordered.take(takeCount)
        }

        if (chosen.isEmpty()) {
            return ExamBuildResult(
                warnings = warnings,
                error = "题库中没有符合当前配置的题目",
            )
        }

        val quizQuestions = chosen.map { question ->
            OptionShuffler.toQuizQuestion(
                question = question,
                points = config.pointsFor(question.type),
                shuffleOptions = config.shuffleOptions,
                random = random,
            )
        }
        val actualMaxScore = quizQuestions.sumOf { it.points }
        if (quizQuestions.any { !it.points.isFinite() || it.points < 0.0 } || !actualMaxScore.isFinite() ||
            !config.passScore.isFinite() || config.passScore < 0.0
        ) {
            return ExamBuildResult(warnings = warnings, error = "试卷分值或及格分无效，请重新设置")
        }
        if (config.passScore > actualMaxScore) {
            return ExamBuildResult(
                warnings = warnings,
                error = "及格分不能超过实际试卷满分 ${actualMaxScore.toString().removeSuffix(".0")} 分",
            )
        }
        return ExamBuildResult(questions = quizQuestions, warnings = warnings)
    }
}
