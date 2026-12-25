package com.xjb.linti.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class AttemptStatRecord(
    val questionId: Long,
    val bankId: Long,
    val answeredAt: Long,
    val isCorrect: Boolean,
    val sessionId: Long?,
    val answerViewed: Boolean = false,
)

data class LegacySessionRecord(
    val id: Long,
    val bankId: Long?,
    val answeredCount: Int,
    val correctCount: Int,
    val at: Long,
    val answeredQuestionIds: Set<Long>,
    val status: String,
)

data class StudyAggregate(
    val totalAnswered: Int,
    val todayAnswered: Int,
    val totalCorrect: Int,
    val streakDays: Int,
    val sessionCount: Int,
    val viewedCount: Int = 0,
) {
    val accuracy: Double
        get() {
            val graded = (totalAnswered - viewedCount).coerceAtLeast(0)
            return if (graded == 0) 0.0 else totalCorrect.toDouble() / graded
        }
}

data class DailyStudyPoint(
    val date: LocalDate,
    val answeredCount: Int,
    val correctCount: Int,
    val viewedCount: Int = 0,
) {
    val accuracy: Double
        get() {
            val graded = (answeredCount - viewedCount).coerceAtLeast(0)
            return if (graded == 0) 0.0 else correctCount.toDouble() / graded
        }
}

data class QuestionTypeStat(
    val type: QuestionType,
    val answeredCount: Int,
    val correctCount: Int,
    val questionCount: Int,
    val viewedCount: Int = 0,
) {
    val accuracy: Double
        get() {
            val graded = (answeredCount - viewedCount).coerceAtLeast(0)
            return if (graded == 0) 0.0 else correctCount.toDouble() / graded
        }
}

data class WeakTagStat(
    val tag: String,
    val answeredCount: Int,
    val correctCount: Int,
    val wrongCount: Int,
    val questionCount: Int,
    val viewedCount: Int = 0,
) {
    val accuracy: Double
        get() {
            val graded = correctCount + wrongCount
            return if (graded == 0) 0.0 else correctCount.toDouble() / graded
        }
}

data class WeakChapterMetric(
    val chapterId: Long,
    val name: String,
    val accuracy: Double,
    val answered: Int,
    val total: Int,
    val weakScore: Double,
    val attemptCount: Int = 0,
)

object StudyStatsCalculator {
    private const val COMPLETED = "COMPLETED"
    const val DEFAULT_MIN_WEAK_TAG_ATTEMPTS = 2

    fun aggregateForScope(
        attempts: List<AttemptStatRecord>,
        sessions: List<LegacySessionRecord>,
        todayStart: Long,
        zone: ZoneId,
        bankId: Long? = null,
        today: LocalDate = LocalDate.now(zone),
    ): StudyAggregate {
        val backfilledIds = attempts.mapNotNull { it.sessionId }.toSet()
        val scopedAttempts = if (bankId == null) attempts else attempts.filter { it.bankId == bankId }
        val completedSessions = sessions.filter {
            it.status == COMPLETED && (bankId == null || it.bankId == bankId)
        }
        val legacySessions = completedSessions.filter { it.id !in backfilledIds }
        var totalAnswered = 0
        var todayAnswered = 0
        var totalCorrect = 0
        var viewedCount = 0
        val days = mutableSetOf<LocalDate>()
        scopedAttempts.forEach { attempt ->
            totalAnswered++
            if (attempt.answerViewed) {
                viewedCount++
            } else if (attempt.isCorrect) {
                totalCorrect++
            }
            if (attempt.answeredAt >= todayStart) todayAnswered++
            days += Instant.ofEpochMilli(attempt.answeredAt).atZone(zone).toLocalDate()
        }
        legacySessions.forEach { session ->
            totalAnswered += session.answeredCount
            totalCorrect += session.correctCount
            if (session.at >= todayStart) todayAnswered += session.answeredCount
            days += Instant.ofEpochMilli(session.at).atZone(zone).toLocalDate()
        }
        var streak = 0
        var expected = if (today in days) today else today.minusDays(1)
        for (day in days.sortedDescending()) {
            if (day == expected) {
                streak++
                expected = expected.minusDays(1)
            } else if (day < expected) {
                break
            }
        }
        return StudyAggregate(
            totalAnswered = totalAnswered,
            todayAnswered = todayAnswered,
            totalCorrect = totalCorrect,
            streakDays = streak,
            sessionCount = completedSessions.size,
            viewedCount = viewedCount,
        )
    }

    fun dailyTrend(
        attempts: List<AttemptStatRecord>,
        sessions: List<LegacySessionRecord>,
        days: Int,
        today: LocalDate,
        zone: ZoneId,
        bankId: Long? = null,
    ): List<DailyStudyPoint> {
        if (days <= 0) return emptyList()
        val startDate = today.minusDays((days - 1).toLong())
        val backfilledIds = attempts.mapNotNull { it.sessionId }.toSet()
        val scopedAttempts = if (bankId == null) attempts else attempts.filter { it.bankId == bankId }
        val legacySessions = sessions.filter {
            it.status == COMPLETED && it.id !in backfilledIds && (bankId == null || it.bankId == bankId)
        }
        val answeredByDay = mutableMapOf<LocalDate, Int>()
        val correctByDay = mutableMapOf<LocalDate, Int>()
        val viewedByDay = mutableMapOf<LocalDate, Int>()
        scopedAttempts.forEach { attempt ->
            val date = Instant.ofEpochMilli(attempt.answeredAt).atZone(zone).toLocalDate()
            if (!date.isBefore(startDate) && !date.isAfter(today)) {
                answeredByDay[date] = (answeredByDay[date] ?: 0) + 1
                if (attempt.answerViewed) {
                    viewedByDay[date] = (viewedByDay[date] ?: 0) + 1
                } else if (attempt.isCorrect) {
                    correctByDay[date] = (correctByDay[date] ?: 0) + 1
                }
            }
        }
        legacySessions.forEach { session ->
            val date = Instant.ofEpochMilli(session.at).atZone(zone).toLocalDate()
            if (!date.isBefore(startDate) && !date.isAfter(today)) {
                answeredByDay[date] = (answeredByDay[date] ?: 0) + session.answeredCount
                correctByDay[date] = (correctByDay[date] ?: 0) + session.correctCount
            }
        }
        return (0 until days).map { offset ->
            val date = startDate.plusDays(offset.toLong())
            DailyStudyPoint(
                date = date,
                answeredCount = answeredByDay[date] ?: 0,
                correctCount = correctByDay[date] ?: 0,
                viewedCount = viewedByDay[date] ?: 0,
            )
        }
    }

    data class SummaryAndTrends(
        val aggregate: StudyAggregate,
        val trend14Days: List<DailyStudyPoint>,
        val trend30Days: List<DailyStudyPoint>,
        val heatmap84Days: List<DailyStudyPoint>,
    )

    /** 单次遍历计算汇总统计与 14/30/84 天趋势，避免重复构建回填集合与重复时区转换。 */
    fun computeSummaryAndTrends(
        attempts: List<AttemptStatRecord>,
        sessions: List<LegacySessionRecord>,
        todayStart: Long,
        zone: ZoneId,
        today: LocalDate,
        bankId: Long? = null,
        maxTrendDays: Int = 84,
    ): SummaryAndTrends {
        val backfilledIds = attempts.mapNotNull { it.sessionId }.toSet()
        val scopedAttempts = if (bankId == null) attempts else attempts.filter { it.bankId == bankId }
        val completedSessions = sessions.filter {
            it.status == COMPLETED && (bankId == null || it.bankId == bankId)
        }
        val legacySessions = completedSessions.filter { it.id !in backfilledIds }
        val startDate = if (maxTrendDays <= 0) today.plusDays(1) else today.minusDays((maxTrendDays - 1).toLong())
        var totalAnswered = 0
        var todayAnswered = 0
        var totalCorrect = 0
        var viewedCount = 0
        val days = mutableSetOf<LocalDate>()
        val answeredByDay = mutableMapOf<LocalDate, Int>()
        val correctByDay = mutableMapOf<LocalDate, Int>()
        val viewedByDay = mutableMapOf<LocalDate, Int>()
        scopedAttempts.forEach { attempt ->
            totalAnswered++
            val date = Instant.ofEpochMilli(attempt.answeredAt).atZone(zone).toLocalDate()
            days += date
            val inTrend = maxTrendDays > 0 && !date.isBefore(startDate) && !date.isAfter(today)
            if (inTrend) answeredByDay[date] = (answeredByDay[date] ?: 0) + 1
            if (attempt.answerViewed) {
                viewedCount++
                if (inTrend) viewedByDay[date] = (viewedByDay[date] ?: 0) + 1
            } else if (attempt.isCorrect) {
                totalCorrect++
                if (inTrend) correctByDay[date] = (correctByDay[date] ?: 0) + 1
            }
            if (attempt.answeredAt >= todayStart) todayAnswered++
        }
        legacySessions.forEach { session ->
            val date = Instant.ofEpochMilli(session.at).atZone(zone).toLocalDate()
            totalAnswered += session.answeredCount
            totalCorrect += session.correctCount
            if (session.at >= todayStart) todayAnswered += session.answeredCount
            days += date
            if (maxTrendDays > 0 && !date.isBefore(startDate) && !date.isAfter(today)) {
                answeredByDay[date] = (answeredByDay[date] ?: 0) + session.answeredCount
                correctByDay[date] = (correctByDay[date] ?: 0) + session.correctCount
            }
        }
        var streak = 0
        var expected = if (today in days) today else today.minusDays(1)
        for (day in days.sortedDescending()) {
            if (day == expected) {
                streak++
                expected = expected.minusDays(1)
            } else if (day < expected) {
                break
            }
        }
        val heatmap = if (maxTrendDays <= 0) emptyList() else (0 until maxTrendDays).map { offset ->
            val date = startDate.plusDays(offset.toLong())
            DailyStudyPoint(
                date = date,
                answeredCount = answeredByDay[date] ?: 0,
                correctCount = correctByDay[date] ?: 0,
                viewedCount = viewedByDay[date] ?: 0,
            )
        }
        return SummaryAndTrends(
            aggregate = StudyAggregate(
                totalAnswered = totalAnswered,
                todayAnswered = todayAnswered,
                totalCorrect = totalCorrect,
                streakDays = streak,
                sessionCount = completedSessions.size,
                viewedCount = viewedCount,
            ),
            trend14Days = heatmap.takeLast(14),
            trend30Days = heatmap.takeLast(30),
            heatmap84Days = heatmap,
        )
    }

    fun typeBreakdown(
        attempts: List<AttemptStatRecord>,
        questions: List<Question>,
        bankId: Long? = null,
    ): List<QuestionTypeStat> {
        val scopedQuestions = if (bankId == null) questions else questions.filter { it.bankId == bankId }
        val scopedAttempts = if (bankId == null) attempts else attempts.filter { it.bankId == bankId }
        val questionById = scopedQuestions.associateBy { it.id }
        val questionCounts = scopedQuestions.groupingBy { it.type }.eachCount()
        val answeredByType = mutableMapOf<QuestionType, Int>()
        val correctByType = mutableMapOf<QuestionType, Int>()
        val viewedByType = mutableMapOf<QuestionType, Int>()
        scopedAttempts.forEach { attempt ->
            val type = questionById[attempt.questionId]?.type ?: return@forEach
            answeredByType[type] = (answeredByType[type] ?: 0) + 1
            if (attempt.answerViewed) {
                viewedByType[type] = (viewedByType[type] ?: 0) + 1
            } else if (attempt.isCorrect) {
                correctByType[type] = (correctByType[type] ?: 0) + 1
            }
        }
        return QuestionType.entries.mapNotNull { type ->
            val answered = answeredByType[type] ?: 0
            if (answered == 0) {
                null
            } else {
                QuestionTypeStat(
                    type = type,
                    answeredCount = answered,
                    correctCount = correctByType[type] ?: 0,
                    questionCount = questionCounts[type] ?: 0,
                    viewedCount = viewedByType[type] ?: 0,
                )
            }
        }.sortedWith(
            compareBy<QuestionTypeStat> { it.accuracy }
                .thenByDescending { it.answeredCount }
                .thenBy { it.type.ordinal },
        )
    }

    fun weakTags(
        attempts: List<AttemptStatRecord>,
        questions: List<Question>,
        bankId: Long? = null,
        minAttempts: Int = DEFAULT_MIN_WEAK_TAG_ATTEMPTS,
        limit: Int = 8,
    ): List<WeakTagStat> {
        if (limit <= 0) return emptyList()
        val scopedQuestions = if (bankId == null) questions else questions.filter { it.bankId == bankId }
        val scopedAttempts = if (bankId == null) attempts else attempts.filter { it.bankId == bankId }
        val tagsByQuestionId = mutableMapOf<Long, List<String>>()
        val questionCounts = mutableMapOf<String, Int>()
        scopedQuestions.forEach { question ->
            val tags = parseKnowledgeTags(question.knowledgePoint, question.tags)
            if (tags.isNotEmpty()) {
                tagsByQuestionId[question.id] = tags
                tags.forEach { tag ->
                    questionCounts[tag] = (questionCounts[tag] ?: 0) + 1
                }
            }
        }
        if (tagsByQuestionId.isEmpty()) return emptyList()
        val answeredCounts = mutableMapOf<String, Int>()
        val correctCounts = mutableMapOf<String, Int>()
        val wrongCounts = mutableMapOf<String, Int>()
        val viewedCounts = mutableMapOf<String, Int>()
        scopedAttempts.forEach { attempt ->
            val tags = tagsByQuestionId[attempt.questionId] ?: return@forEach
            tags.forEach { tag ->
                answeredCounts[tag] = (answeredCounts[tag] ?: 0) + 1
                when {
                    attempt.answerViewed -> viewedCounts[tag] = (viewedCounts[tag] ?: 0) + 1
                    attempt.isCorrect -> correctCounts[tag] = (correctCounts[tag] ?: 0) + 1
                    else -> wrongCounts[tag] = (wrongCounts[tag] ?: 0) + 1
                }
            }
        }
        return answeredCounts.entries.mapNotNull { (tag, answered) ->
            val wrong = wrongCounts[tag] ?: 0
            val correct = correctCounts[tag] ?: 0
            val graded = correct + wrong
            if (graded < minAttempts || wrong <= 0) {
                null
            } else {
                WeakTagStat(
                    tag = tag,
                    answeredCount = answered,
                    correctCount = correct,
                    wrongCount = wrong,
                    questionCount = questionCounts[tag] ?: 0,
                    viewedCount = viewedCounts[tag] ?: 0,
                )
            }
        }.sortedWith(
            compareBy<WeakTagStat> { it.accuracy }
                .thenByDescending { it.wrongCount }
                .thenByDescending { it.answeredCount }
                .thenBy { it.tag },
        ).take(limit)
    }

    /**
     * 薄弱章节评分（仅限指定 `bankId`，排除 `ESSAY` 题，只列 `total >= 1` 的章节）：
     * - `accuracy` = 该章非 `answerViewed` 的 attempts 中 `isCorrect` 占比（无独立作答时 0.0）
     * - `unansweredRatio` = `(total - answered) / total`
     * - `sampleWeight` = `min(1.0, attemptCount / 3.0)`
     * - `weakScore` = `((1 - accuracy) * 0.65 + unansweredRatio * 0.35) * sampleWeight`
     */
    fun computeWeakChapters(
        bankId: Long,
        chapters: List<Chapter>,
        questions: List<Question>,
        attempts: List<AttemptStatRecord>,
        limit: Int = 5,
        legacySessions: List<LegacySessionRecord> = emptyList(),
    ): List<WeakChapterMetric> {
        if (limit <= 0) return emptyList()
        val scopedQuestions = questions.filter { it.bankId == bankId && it.type != QuestionType.ESSAY && it.chapterId != null }
        val byChapter = scopedQuestions.groupBy { it.chapterId!! }
        val scopedAttempts = attempts.filter { it.bankId == bankId }
        val attemptsByQuestion = scopedAttempts.groupBy { it.questionId }
        val backfilledSessionIds = attempts.mapNotNull { it.sessionId }.toSet()
        val legacyAnsweredIds = legacySessions
            .asSequence()
            .filter { it.status == COMPLETED && it.id !in backfilledSessionIds && (it.bankId == null || it.bankId == bankId) }
            .flatMap { it.answeredQuestionIds.asSequence() }
            .toSet()
        return chapters
            .filter { it.bankId == bankId }
            .mapNotNull { chapter ->
                val chQuestions = byChapter[chapter.id].orEmpty()
                val total = chQuestions.size
                if (total < 1) return@mapNotNull null
                val chAttempts = chQuestions.flatMap { q -> attemptsByQuestion[q.id].orEmpty() }
                val answered = chQuestions.count { q ->
                    !attemptsByQuestion[q.id].isNullOrEmpty() || q.id in legacyAnsweredIds
                }
                val attemptCount = chAttempts.size
                val gradedAttempts = chAttempts.filter { !it.answerViewed }
                val accuracy = if (gradedAttempts.isEmpty()) 0.0 else {
                    gradedAttempts.count { it.isCorrect }.toDouble() / gradedAttempts.size
                }
                val unansweredRatio = (total - answered).toDouble() / total
                val sampleWeight = minOf(1.0, gradedAttempts.size / 3.0)
                val weakScore = ((1.0 - accuracy) * 0.65 + unansweredRatio * 0.35) * sampleWeight
                WeakChapterMetric(
                    chapterId = chapter.id,
                    name = chapter.name,
                    accuracy = accuracy,
                    answered = answered,
                    total = total,
                    weakScore = weakScore,
                    attemptCount = attemptCount,
                )
            }
            .sortedWith(
                compareByDescending<WeakChapterMetric> { it.weakScore }
                    .thenBy { it.accuracy }
                    .thenBy { it.chapterId },
            )
            .take(limit)
    }

    fun answeredQuestionIds(
        attempts: List<AttemptStatRecord>,
        sessions: List<LegacySessionRecord>,
        bankId: Long,
    ): Set<Long> {
        val backfilledIds = attempts.mapNotNull { it.sessionId }.toSet()
        val result = attempts
            .asSequence()
            .filter { it.bankId == bankId }
            .map { it.questionId }
            .toMutableSet()
        sessions
            .asSequence()
            .filter { it.status == COMPLETED && it.bankId == bankId && it.id !in backfilledIds }
            .flatMap { it.answeredQuestionIds.asSequence() }
            .forEach { result += it }
        return result
    }
}
