package com.xjb.linti.domain

import java.time.Instant
import java.time.ZoneId

enum class FlashcardRating {
    FORGOT,
    FUZZY,
    REMEMBERED,
}

data class FlashcardReview(
    val questionId: Long,
    val bankId: Long,
    val step: Int,
    val dueAt: Long,
    val firstReviewedAt: Long,
    val lastReviewedAt: Long,
    val reviewCount: Int,
    val lapseCount: Int,
)

data class FlashcardQueue(
    val questions: List<Question>,
    val nextDueAt: Long?,
    val introducedToday: Int,
)

/** 日期间隔按本地日历计算，以便跨夏令时仍保持相同的本地时间。 */
object FlashcardSchedule {
    fun rememberedDays(currentStep: Int): Int = when ((currentStep.toLong() + 1).coerceAtMost(7).toInt()) {
        1 -> 1
        2 -> 2
        3 -> 4
        4 -> 8
        5 -> 16
        6 -> 32
        else -> 60
    }

    /** 模糊档保持当前 step 不升档也不归零，采用较短过渡间隔回调。 */
    fun fuzzyDays(currentStep: Int): Int =
        if (currentStep <= 0) 1 else (rememberedDays(currentStep - 1) / 2).coerceAtLeast(1)

    fun review(
        questionId: Long,
        bankId: Long,
        previous: FlashcardReview?,
        rating: FlashcardRating,
        clock: QuizClock,
        zone: ZoneId,
    ): FlashcardReview {
        val now = clock.nowMillis()
        val prevStep = previous?.step ?: 0
        val nextStep = when (rating) {
            FlashcardRating.FORGOT -> 0
            FlashcardRating.FUZZY -> prevStep
            FlashcardRating.REMEMBERED -> (prevStep.toLong() + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val due = when (rating) {
            FlashcardRating.FORGOT -> now + 10 * 60_000L
            FlashcardRating.FUZZY -> Instant.ofEpochMilli(now)
                .atZone(zone)
                .plusDays(fuzzyDays(prevStep).toLong())
                .toInstant()
                .toEpochMilli()
            FlashcardRating.REMEMBERED -> Instant.ofEpochMilli(now)
                .atZone(zone)
                .plusDays(rememberedDays(prevStep).toLong())
                .toInstant()
                .toEpochMilli()
        }
        return FlashcardReview(
            questionId = questionId,
            bankId = bankId,
            step = nextStep,
            dueAt = due,
            firstReviewedAt = previous?.firstReviewedAt ?: now,
            lastReviewedAt = now,
            reviewCount = (previous?.reviewCount ?: 0) + 1,
            lapseCount = (previous?.lapseCount ?: 0) + if (rating == FlashcardRating.FORGOT) 1 else 0,
        )
    }

    fun review(questionId: Long, bankId: Long, previous: FlashcardReview?, remembered: Boolean, clock: QuizClock, zone: ZoneId): FlashcardReview =
        review(
            questionId = questionId,
            bankId = bankId,
            previous = previous,
            rating = if (remembered) FlashcardRating.REMEMBERED else FlashcardRating.FORGOT,
            clock = clock,
            zone = zone,
        )

    /** reviews 包含所有题库，以便新卡额度在题库之间共享。sessionTail 保持本次忘记的顺序。 */
    fun queue(questions: List<Question>, reviews: List<FlashcardReview>, dailyNewLimit: Int?, clock: QuizClock, zone: ZoneId, sessionTail: List<Long> = emptyList()): FlashcardQueue {
        require(dailyNewLimit == null || dailyNewLimit >= 0)
        val now = clock.nowMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val introduced = reviews.count { it.firstReviewedAt > 0L && it.firstReviewedAt >= start && it.firstReviewedAt < end }
        val byId = reviews.associateBy { it.questionId }
        val byQuestionId = questions.associateBy { it.id }
        val tailIds = sessionTail.distinct().filter { it in byQuestionId && it in byId }
        val tailSet = tailIds.toSet()
        val due = questions.filter { it.id !in tailSet && byId[it.id]?.dueAt?.let { dueAt -> dueAt < end } == true }
            .sortedBy { byId.getValue(it.id).dueAt }
        val allowance = dailyNewLimit?.let { (it - introduced).coerceAtLeast(0) } ?: Int.MAX_VALUE
        val fresh = questions.asSequence().filter { it.id !in byId }.take(allowance).toList()
        val tail = tailIds.mapNotNull(byQuestionId::get)
        val queued = due + fresh + tail
        val queuedIds = queued.mapTo(HashSet()) { it.id }
        val next = questions.asSequence()
            .filter { it.id !in queuedIds }
            .mapNotNull { byId[it.id]?.dueAt }
            .filter { it > now }
            .minOrNull()
        return FlashcardQueue(queued, next, introduced)
    }
}
