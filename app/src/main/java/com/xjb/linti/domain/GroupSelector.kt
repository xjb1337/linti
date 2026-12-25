package com.xjb.linti.domain

import kotlin.random.Random

/**
 * 题组选择工具：A3/A4 共享题干题与 B 型配伍题以「整组」为最小抽取单位，
 * 确保组卷与专项练习都不会把同一题组拆散，且组内保持 groupOrder 递增。
 */
object GroupSelector {
    data class Bucket(
        val groupId: Long?,
        val questions: List<Question>,
    )

    /**
     * 按 `groupId` 分桶（`null` 各自成单题组），组内按 `groupOrder`、`id` 升序。
     * 若同一 `groupId` 下存在混合题型，则按方案回退为各自单题组。
     */
    fun buckets(questions: List<Question>): List<Bucket> {
        val result = mutableListOf<Bucket>()
        val grouped = questions.withIndex().groupBy { (_, q) -> q.groupId }
        val emittedGroups = mutableSetOf<Long>()
        questions.forEach { q ->
            val gid = q.groupId
            if (gid == null) {
                result += Bucket(null, listOf(q))
            } else if (emittedGroups.add(gid)) {
                val members = grouped[gid].orEmpty()
                    .map { it.value }
                    .sortedWith(compareBy<Question> { it.groupOrder }.thenBy { it.id })
                val sameType = members.map { it.type }.distinct().size <= 1
                if (sameType) {
                    result += Bucket(gid, members)
                } else {
                    members.forEach { single -> result += Bucket(null, listOf(single)) }
                }
            }
        }
        return result
    }

    fun selectForExam(
        available: List<Question>,
        requested: Int,
        wrongFirst: Boolean,
        wrongQuestionIds: Set<Long>,
        unansweredFirst: Boolean,
        answeredQuestionIds: Set<Long>,
        random: Random,
        warnings: MutableList<String>,
    ): List<Question> {
        val shuffled = buckets(available).shuffled(random)
        val wrongBuckets = if (wrongFirst) {
            shuffled.filter { bucket -> bucket.questions.any { it.id in wrongQuestionIds } }
        } else {
            emptyList()
        }
        val wrongBucketRefs = wrongBuckets.toSet()
        val unansweredBuckets = if (unansweredFirst) {
            shuffled.filter { bucket ->
                bucket !in wrongBucketRefs &&
                    !bucket.questions.all { it.id in answeredQuestionIds }
            }
        } else {
            emptyList()
        }
        val used = (wrongBuckets + unansweredBuckets).toSet()
        val rest = shuffled.filter { it !in used }
        val ordered = wrongBuckets + unansweredBuckets + rest

        val chosen = mutableListOf<Question>()
        var remaining = requested
        ordered.forEach { bucket ->
            if (remaining <= 0) return@forEach
            if (bucket.questions.size <= remaining) {
                chosen += bucket.questions
                remaining -= bucket.questions.size
            } else if (bucket.groupId != null) {
                warnings += "有 1 个题组（${bucket.questions.size} 小题）超出剩余题量，未整组抽入"
            }
        }
        return chosen
    }

    fun drawGroupedQuestions(
        candidates: List<Question>,
        count: Int,
        random: Random = Random.Default,
    ): List<Question> {
        val shuffledBuckets = buckets(candidates).shuffled(random)
        val chosen = mutableListOf<Bucket>()
        var remaining = count
        shuffledBuckets.forEach { bucket ->
            if (remaining <= 0) return@forEach
            if (bucket.questions.size <= remaining) {
                chosen += bucket
                remaining -= bucket.questions.size
            }
        }
        // 组级再次打乱，组内绝不打乱，保持 groupOrder 递增。
        return chosen.shuffled(random).flatMap { it.questions }
    }

    /**
     * 错题优先的整组抽取：同组内只要有任意 1 题在 `wrongQuestionIds` 中，整组进入优先队列；
     * 组内永不拆散且保持 `groupOrder` 递增。
     */
    fun drawGroupedWithWrongFirst(
        candidates: List<Question>,
        wrongQuestionIds: Set<Long>,
        count: Int,
        random: Random = Random.Default,
    ): List<Question> {
        if (candidates.isEmpty() || count <= 0) return emptyList()
        val allBuckets = buckets(candidates)
        val wrongBuckets = allBuckets
            .filter { bucket -> bucket.questions.any { it.id in wrongQuestionIds } }
            .shuffled(random)
        val wrongSet = wrongBuckets.toSet()
        val restBuckets = allBuckets
            .filterNot { it in wrongSet }
            .shuffled(random)
        val chosen = mutableListOf<Question>()
        var remaining = count
        (wrongBuckets + restBuckets).forEach { bucket ->
            if (remaining <= 0) return@forEach
            if (bucket.questions.size <= remaining) {
                chosen += bucket.questions
                remaining -= bucket.questions.size
            }
        }
        return chosen
    }

    /**
     * 保留首次出现顺序，将同一 `groupId` 的题目聚合连续排列并按 `groupOrder`、`id` 升序。
     */
    fun orderPreservingGroups(questions: List<Question>): List<Question> =
        buckets(questions).flatMap { it.questions }
}
