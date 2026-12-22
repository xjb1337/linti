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
        sharedGroupSeed: Long? = null,
    ): QuizQuestion {
        val isSharedOptions = question.groupType == QuestionGroupType.SHARED_OPTIONS
        val usedSharedOptions = isSharedOptions && question.options.isEmpty() && question.sharedOptions.isNotEmpty()
        val effectiveOptions = if (usedSharedOptions) {
            question.sharedOptions
        } else {
            question.options
        }
        val canShuffle = shuffleOptions &&
            (question.type == QuestionType.SINGLE || question.type == QuestionType.MULTI) &&
            effectiveOptions.size in 2..AnswerNormalizer.MAX_OPTION_COUNT &&
            (!isSharedOptions || question.groupId != null)
        if (!canShuffle) {
            return buildQuizQuestion(question = question, points = points, options = effectiveOptions)
        }
        val effectiveRandom = if (isSharedOptions) {
            val groupId = requireNotNull(question.groupId)
            val seed = sharedGroupSeed ?: 0L
            Random(seed * 31L + groupId)
        } else {
            random
        }
        val correctOldLabels = AnswerNormalizer.lettersIn(question.answer)
        val shuffled = effectiveOptions.shuffled(effectiveRandom)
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
            sharedOptions = if (usedSharedOptions) newOptions else question.sharedOptions,
        )
    }

    fun shuffleDeterministic(
        question: Question,
        points: Double,
        seed: Long,
    ): QuizQuestion {
        val isSharedOptions = question.groupType == QuestionGroupType.SHARED_OPTIONS
        val entityKey = if (isSharedOptions && question.groupId != null) question.groupId else question.id
        return toQuizQuestion(
            question = question,
            points = points,
            shuffleOptions = true,
            random = Random(seed * 31L + entityKey),
            sharedGroupSeed = seed,
        )
    }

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
        sharedOptions: List<QuestionOption> = question.sharedOptions,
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
        sharedOptions = sharedOptions,
    )
}
