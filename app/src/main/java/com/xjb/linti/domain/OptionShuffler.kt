package com.xjb.linti.domain

import java.util.Locale
import kotlin.random.Random

/**
 * 题面转换与选项乱序工具，供练习与模拟考试共用。
 * 重排后保持 labelMap（新标签 -> 原标签）以便判分与落库还原原始选项。
 */
object OptionShuffler {

    fun toQuizQuestion(
        question: Question,
        points: Double,
        shuffleOptions: Boolean = false,
        random: Random = Random.Default,
    ): QuizQuestion {
        val isSharedOptions = question.groupType == QuestionGroupType.SHARED_OPTIONS
        val effectiveOptions = if (isSharedOptions && question.options.isEmpty() && question.sharedOptions.isNotEmpty()) {
            question.sharedOptions
        } else {
            question.options
        }
        val canShuffle = shuffleOptions &&
            !isSharedOptions &&
            (question.type == QuestionType.SINGLE || question.type == QuestionType.MULTI) &&
            effectiveOptions.size >= 2
        if (!canShuffle) {
            return buildQuizQuestion(question = question, points = points, options = effectiveOptions)
        }
        val correctOldLabels = AnswerNormalizer.lettersIn(question.answer)
        val shuffled = question.options.shuffled(random)
        val newOptions = shuffled.mapIndexed { index, option ->
            option.copy(label = ('A' + index).toString())
        }
        val newAnswer = shuffled.mapIndexedNotNull { index, option ->
            if (option.label.uppercase(Locale.ROOT) in correctOldLabels) ('A' + index).toString() else null
        }.sorted().joinToString("")
        val labelMap = shuffled.mapIndexed { index, option ->
            ('A' + index).toString() to option.label
        }.toMap()
        return buildQuizQuestion(
            question = question,
            points = points,
            options = newOptions,
            answer = newAnswer.ifBlank { question.answer },
            labelMap = labelMap,
        )
    }

    fun shuffleDeterministic(
        question: Question,
        points: Double,
        seed: Long,
    ): QuizQuestion = toQuizQuestion(
        question = question,
        points = points,
        shuffleOptions = true,
        random = Random(seed * 31L + question.id),
    )

    fun mapOriginalAnswerToShuffled(
        originalAnswer: String,
        labelMap: Map<String, String>,
    ): String {
        if (originalAnswer.isBlank() || labelMap.isEmpty()) return originalAnswer
        val inverse = labelMap.entries.associate { (newLabel, oldLabel) ->
            oldLabel.uppercase(Locale.ROOT) to newLabel
        }
        return AnswerNormalizer.lettersIn(originalAnswer)
            .map { inverse[it] ?: it }
            .sorted()
            .joinToString("")
    }

    private fun buildQuizQuestion(
        question: Question,
        points: Double,
        options: List<QuestionOption> = question.options,
        answer: String = question.answer,
        labelMap: Map<String, String> = emptyMap(),
    ): QuizQuestion = QuizQuestion(
        questionId = question.id,
        bankId = question.bankId,
        sourceNumber = question.sourceNumber,
        type = question.type,
        stem = question.stem,
        options = options,
        correctAnswer = answer,
        explanation = question.explanation,
        tags = question.tags,
        points = points,
        origin = question.origin,
        labelMap = labelMap,
        acceptedAnswers = question.acceptedAnswers,
        images = question.images,
        groupId = question.groupId,
        groupOrder = question.groupOrder,
        sharedStem = question.sharedStem,
        groupType = question.groupType,
        sharedOptions = question.sharedOptions,
    )
}
