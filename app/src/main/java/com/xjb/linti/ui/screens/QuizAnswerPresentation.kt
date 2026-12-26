package com.xjb.linti.ui.screens

import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion

internal enum class QuizOptionMark {
    NONE,
    SELECTED,
    CORRECT,
    WRONG,
    MISSED,
    REFERENCE,
}

internal data class QuizAnswerComparison(
    val correctText: String,
    val userText: String?,
    val showUserAnswer: Boolean,
    val missedLabels: List<String>,
    val wrongLabels: List<String>,
)

internal fun quizOptionMark(
    selected: Boolean,
    correct: Boolean,
    reveal: Boolean,
    hasUserAnswer: Boolean,
    reciting: Boolean,
): QuizOptionMark {
    if (!reveal) return if (selected) QuizOptionMark.SELECTED else QuizOptionMark.NONE
    if (reciting && !hasUserAnswer) {
        return if (correct) QuizOptionMark.REFERENCE else QuizOptionMark.NONE
    }
    if (!hasUserAnswer) return if (correct) QuizOptionMark.REFERENCE else QuizOptionMark.NONE
    return when {
        selected && correct -> QuizOptionMark.CORRECT
        selected -> QuizOptionMark.WRONG
        correct -> QuizOptionMark.MISSED
        else -> QuizOptionMark.NONE
    }
}

internal fun buildQuizAnswerComparison(
    question: QuizQuestion,
    userAnswer: String,
    reciting: Boolean,
): QuizAnswerComparison {
    val hasUserAnswer = userAnswer.isNotBlank()
    val showUserAnswer = hasUserAnswer
    val correctText = when (question.type) {
        QuestionType.SINGLE, QuestionType.MULTI ->
            AnswerNormalizer.normalizeLetters(question.correctAnswer).ifBlank { question.correctAnswer }
        QuestionType.JUDGE -> AnswerNormalizer.displayAnswer(question.type, question.correctAnswer)
        QuestionType.FILL, QuestionType.ESSAY -> question.correctAnswer
    }
    val userText = userAnswer
        .takeIf { showUserAnswer }
        ?.let { raw ->
            when (question.type) {
                QuestionType.SINGLE, QuestionType.MULTI ->
                    AnswerNormalizer.normalizeLetters(raw).ifBlank { raw }
                QuestionType.JUDGE -> AnswerNormalizer.displayAnswer(question.type, raw)
                QuestionType.FILL, QuestionType.ESSAY -> raw
            }
        }
    if (question.type != QuestionType.SINGLE && question.type != QuestionType.MULTI || !showUserAnswer) {
        return QuizAnswerComparison(
            correctText = correctText,
            userText = userText,
            showUserAnswer = showUserAnswer,
            missedLabels = emptyList(),
            wrongLabels = emptyList(),
        )
    }
    val correctLabels = AnswerNormalizer.lettersIn(question.correctAnswer)
    val selectedLabels = AnswerNormalizer.lettersIn(userAnswer)
    val displayOrder = buildList {
        question.options.forEach { option ->
            val label = option.label.uppercase()
            if (label.isNotEmpty() && label !in this) add(label)
        }
        (correctLabels + selectedLabels).sorted().forEach { label ->
            if (label !in this) add(label)
        }
    }
    return QuizAnswerComparison(
        correctText = correctText,
        userText = userText,
        showUserAnswer = true,
        missedLabels = displayOrder.filter { it in correctLabels && it !in selectedLabels },
        wrongLabels = displayOrder.filter { it in selectedLabels && it !in correctLabels },
    )
}

internal fun shouldShowQuizQuestionNumber(stem: String): Boolean {
    val leadingText = stem.trimStart()
    return !Regex("""^(?:第\s*\d+\s*题|\d+\s*[、.．)）:：])""").containsMatchIn(leadingText)
}
