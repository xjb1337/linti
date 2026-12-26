package com.xjb.linti.ui.screens

import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuizQuestion

internal data class QuizRoundSummary(
    val total: Int,
    val correct: Int,
    val wrong: Int,
    val unscored: Int,
    val wrongQuestionIds: List<Long>,
    val completed: Boolean,
) {
    val gradedTotal: Int get() = correct + wrong
    val accuracy: Double? get() = if (gradedTotal == 0 || total == 0) null else correct.toDouble() / gradedTotal
}

internal sealed interface QuizPrimaryNavigationAction {
    data object Next : QuizPrimaryNavigationAction
    data class CatchUp(val remaining: Int, val targetIndex: Int) : QuizPrimaryNavigationAction
    data object Summary : QuizPrimaryNavigationAction
    data object Disabled : QuizPrimaryNavigationAction
}

internal fun buildQuizRoundSummary(
    questions: List<QuizQuestion>,
    committedIds: Set<Long>,
    answerViewedIds: Set<Long>,
    outcomes: Map<Long, QuestionOutcome>,
): QuizRoundSummary {
    val total = questions.size
    var correct = 0
    var wrong = 0
    val wrongIds = ArrayList<Long>()
    questions.forEach { question ->
        val id = question.questionId
        if (id !in committedIds) return@forEach
        when (outcomes[id]) {
            QuestionOutcome.CORRECT -> if (id !in answerViewedIds) correct++
            QuestionOutcome.WRONG -> {
                wrong++
                wrongIds += id
            }
            QuestionOutcome.UNANSWERED, null -> Unit
        }
    }
    return QuizRoundSummary(
        total = total,
        correct = correct,
        wrong = wrong,
        unscored = (total - correct - wrong).coerceAtLeast(0),
        wrongQuestionIds = wrongIds,
        completed = total > 0 && questions.all { it.questionId in committedIds },
    )
}

internal fun resolveQuizPrimaryNavigation(
    questions: List<QuizQuestion>,
    committedIds: Set<Long>,
    currentIndex: Int,
    mode: PracticeMode,
    reciting: Boolean,
): QuizPrimaryNavigationAction {
    if (questions.isEmpty()) return QuizPrimaryNavigationAction.Disabled
    if (mode == PracticeMode.EXAM) return QuizPrimaryNavigationAction.Disabled
    val index = currentIndex.coerceIn(0, questions.lastIndex)
    val summaryEnabled = mode != PracticeMode.RECITE &&
        mode != PracticeMode.FLASHCARD &&
        !reciting
    val allCommitted = questions.all { it.questionId in committedIds }
    if (summaryEnabled && allCommitted) return QuizPrimaryNavigationAction.Summary
    if (index < questions.lastIndex) return QuizPrimaryNavigationAction.Next
    if (!summaryEnabled) return QuizPrimaryNavigationAction.Disabled
    val currentCommitted = questions[index].questionId in committedIds
    if (!currentCommitted) return QuizPrimaryNavigationAction.Disabled
    val missingIndices = questions.indices.filter { questions[it].questionId !in committedIds }
    if (missingIndices.isEmpty()) return QuizPrimaryNavigationAction.Summary
    return QuizPrimaryNavigationAction.CatchUp(
        remaining = missingIndices.size,
        targetIndex = missingIndices.first(),
    )
}
