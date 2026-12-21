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

        QuestionDisplayType.entries.forEach { displayType ->
            val requested = config.countFor(displayType)
            if (requested <= 0) return@forEach

            val available = eligibleQuestions.filter { it.displayType == displayType }
            if (available.isEmpty()) {
                warnings += "${displayType.label}不足：需要 $requested 道，当前 0 道"
                return@forEach
            }

            val ordered = GroupSelector.selectForExam(
                available = available,
                requested = requested,
                wrongFirst = config.wrongFirst,
                wrongQuestionIds = wrongQuestionIds,
                unansweredFirst = config.unansweredFirst,
                answeredQuestionIds = answeredQuestionIds,
                random = random,
                warnings = warnings,
            )
            if (ordered.size < requested) {
                warnings += "${displayType.label}不足：需要 $requested 道，实际抽取 ${ordered.size} 道"
            }
            chosen += ordered
        }

        if (chosen.isEmpty()) {
            return ExamBuildResult(
                warnings = warnings,
                error = "题库中没有符合当前配置的题目",
            )
        }

        val groupShuffleSeed = if (config.shuffleOptions) random.nextLong() else null
        val quizQuestions = chosen.map { question ->
            OptionShuffler.toQuizQuestion(
                question = question,
                points = config.pointsFor(question.displayType),
                shuffleOptions = config.shuffleOptions,
                random = random,
                sharedGroupSeed = groupShuffleSeed,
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
