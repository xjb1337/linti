package com.xjb.linti.data.aigeneration

import com.xjb.linti.domain.QuestionType

data class AiQuestionBatchPlan(
    val index: Int,
    val counts: Map<QuestionType, Int>,
    val xPairGroups: Int = 0,
) {
    val normalCount: Int get() = counts.values.sum()
    val estimatedCount: Int get() = normalCount + xPairGroups * 3
}

object AiQuestionBatchPlanner {
    const val MAX_NORMAL_PER_BATCH = 10
    const val MAX_XPAIR_GROUPS_PER_BATCH = 5
    const val MAX_TOTAL_NORMAL = 200
    const val MAX_TOTAL_XPAIR_GROUPS = 50
    const val CONFIRM_THRESHOLD = 20
    const val MAX_AVOID_STEMS = 30
    const val MAX_AVOID_STEM_CHARS = 60

    fun plan(counts: Map<QuestionType, Int>, xPairGroups: Int = 0): List<AiQuestionBatchPlan> {
        require(xPairGroups in 0..MAX_TOTAL_XPAIR_GROUPS) {
            "X 型配对组数须在 0–$MAX_TOTAL_XPAIR_GROUPS 组之间"
        }
        val active = counts.filterValues { it > 0 }
        require(counts.values.all { it >= 0 }) { "题型数量不能为负数" }
        val totalNormal = active.values.sum()
        require(totalNormal <= MAX_TOTAL_NORMAL) {
            "单次常规出题总数最多 $MAX_TOTAL_NORMAL 题（当前 $totalNormal 题）"
        }
        require(totalNormal > 0 || xPairGroups > 0) { "请至少选择一种题型或 X 型配对组数" }

        val batches = mutableListOf<AiQuestionBatchPlan>()
        val remaining = QuestionType.entries
            .mapNotNull { type -> active[type]?.takeIf { it > 0 }?.let { type to it } }
            .toMutableList()

        while (remaining.isNotEmpty()) {
            val batchCounts = linkedMapOf<QuestionType, Int>()
            var capacity = MAX_NORMAL_PER_BATCH
            val iterator = remaining.listIterator()
            while (iterator.hasNext() && capacity > 0) {
                val (type, left) = iterator.next()
                val take = minOf(left, capacity)
                batchCounts[type] = take
                capacity -= take
                if (take >= left) {
                    iterator.remove()
                } else {
                    iterator.set(type to (left - take))
                }
            }
            batches += AiQuestionBatchPlan(
                index = batches.size + 1,
                counts = batchCounts,
                xPairGroups = 0,
            )
        }

        var remainingGroups = xPairGroups
        while (remainingGroups > 0) {
            val takeGroups = minOf(remainingGroups, MAX_XPAIR_GROUPS_PER_BATCH)
            batches += AiQuestionBatchPlan(
                index = batches.size + 1,
                counts = emptyMap(),
                xPairGroups = takeGroups,
            )
            remainingGroups -= takeGroups
        }
        return batches
    }

    fun estimatedTotal(counts: Map<QuestionType, Int>, xPairGroups: Int): Int =
        counts.values.sum() + xPairGroups * 3

    fun estimateBatchCount(counts: Map<QuestionType, Int>, xPairGroups: Int): Int {
        if (xPairGroups !in 0..MAX_TOTAL_XPAIR_GROUPS) return 0
        if (counts.values.any { it < 0 }) return 0
        val totalNormal = counts.values.sum()
        if (totalNormal > MAX_TOTAL_NORMAL) return 0
        val normalBatches = if (totalNormal > 0) (totalNormal + MAX_NORMAL_PER_BATCH - 1) / MAX_NORMAL_PER_BATCH else 0
        val xPairBatches = if (xPairGroups > 0) (xPairGroups + MAX_XPAIR_GROUPS_PER_BATCH - 1) / MAX_XPAIR_GROUPS_PER_BATCH else 0
        return normalBatches + xPairBatches
    }

    fun requiresConfirmation(counts: Map<QuestionType, Int>, xPairGroups: Int): Boolean {
        val batchCount = estimateBatchCount(counts, xPairGroups)
        return batchCount > 1 && estimatedTotal(counts, xPairGroups) > CONFIRM_THRESHOLD
    }

    fun summarizeAvoidStems(stems: List<String>): List<String> {
        val normalized = stems.asSequence()
            .map { raw -> raw.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .map { it.take(MAX_AVOID_STEM_CHARS) }
            .distinct()
            .toList()
        return if (normalized.size <= MAX_AVOID_STEMS) {
            normalized
        } else {
            normalized.takeLast(MAX_AVOID_STEMS)
        }
    }
}
