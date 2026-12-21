package com.xjb.linti.domain

import kotlin.random.Random

data class TopicCountOption(
    val count: Int,
    val isAll: Boolean,
    val enabled: Boolean,
)

sealed interface TopicDrawResult {
    data class Success(val questions: List<Question>) : TopicDrawResult
    data class Failure(val message: String) : TopicDrawResult
}

object TopicPractice {
    val fixedCounts = listOf(10, 20, 50)

    fun eligibleQuestions(
        allQuestions: List<Question>,
        bankIds: Set<Long>,
        types: Set<QuestionType>,
        chapterIds: Set<Long?>? = null,
        tag: String? = null,
    ): List<Question> {
        if (bankIds.isEmpty() || types.isEmpty()) return emptyList()
        return allQuestions.filter { question ->
            question.bankId in bankIds &&
                question.type in types &&
                (bankIds.size != 1 || chapterIds == null || question.chapterId in chapterIds) &&
                (tag == null || tag in parseKnowledgeTags(question.knowledgePoint, question.tags)) &&
                ExamEligibility.isEligible(question)
        }
    }

    fun countsByType(
        allQuestions: List<Question>,
        bankIds: Set<Long>,
        chapterIds: Set<Long?>? = null,
    ): Map<QuestionType, Int> = QuestionType.entries.associateWith { type ->
        eligibleQuestions(allQuestions, bankIds, setOf(type), chapterIds).size
    }

    fun eligibleQuestionsByDisplayType(
        allQuestions: List<Question>,
        bankIds: Set<Long>,
        displayTypes: Set<QuestionDisplayType>,
        chapterIds: Set<Long?>? = null,
        tag: String? = null,
    ): List<Question> {
        if (bankIds.isEmpty() || displayTypes.isEmpty()) return emptyList()
        return allQuestions.filter { question ->
            question.bankId in bankIds &&
                question.displayType in displayTypes &&
                (bankIds.size != 1 || chapterIds == null || question.chapterId in chapterIds) &&
                (tag == null || tag in parseKnowledgeTags(question.knowledgePoint, question.tags)) &&
                ExamEligibility.isEligible(question)
        }
    }

    fun countsByDisplayType(
        allQuestions: List<Question>,
        bankIds: Set<Long>,
        chapterIds: Set<Long?>? = null,
    ): Map<QuestionDisplayType, Int> = QuestionDisplayType.entries.associateWith { displayType ->
        eligibleQuestionsByDisplayType(allQuestions, bankIds, setOf(displayType), chapterIds).size
    }

    fun countOptions(availableCount: Int): List<TopicCountOption> {
        require(availableCount >= 0) { "可练题数不能为负" }
        val fixed = fixedCounts.map { count ->
            TopicCountOption(
                count = count,
                isAll = false,
                enabled = availableCount >= count,
            )
        }
        val all = if (
            availableCount in 1 until 50 &&
            availableCount !in fixedCounts
        ) {
            listOf(
                TopicCountOption(
                    count = availableCount,
                    isAll = true,
                    enabled = true,
                ),
            )
        } else {
            emptyList()
        }
        return fixed + all
    }

    fun defaultCount(availableCount: Int): Int? =
        countOptions(availableCount)
            .filter { it.enabled && it.count <= 20 }
            .maxOfOrNull { it.count }

    fun drawQuestions(
        candidates: List<Question>,
        count: Int,
        random: Random = Random.Default,
    ): TopicDrawResult {
        if (count <= 0) return TopicDrawResult.Failure("练习题量必须大于 0")
        if (count > candidates.size) {
            return TopicDrawResult.Failure("练习题量不能超过可练题数")
        }
        val questions = GroupSelector.drawGroupedQuestions(candidates, count, random)
        return TopicDrawResult.Success(questions)
    }
}
