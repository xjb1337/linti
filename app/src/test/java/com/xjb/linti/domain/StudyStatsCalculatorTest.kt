package com.xjb.linti.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StudyStatsCalculatorTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun attempt(
        questionId: Long,
        bankId: Long = 10L,
        answeredAt: Long = 1_000L,
        isCorrect: Boolean = true,
        sessionId: Long? = null,
        answerViewed: Boolean = false,
    ) = AttemptStatRecord(questionId, bankId, answeredAt, isCorrect, sessionId, answerViewed)

    private fun question(
        id: Long,
        bankId: Long = 10L,
        type: QuestionType = QuestionType.SINGLE,
        tags: String? = null,
        knowledgePoint: String? = null,
        answer: String = "A",
    ) = Question(
        id = id,
        bankId = bankId,
        type = type,
        stem = "题干 $id",
        options = if (type == QuestionType.SINGLE || type == QuestionType.MULTI) {
            listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙"))
        } else {
            emptyList()
        },
        answer = answer,
        tags = tags,
        knowledgePoint = knowledgePoint,
        sourceFileName = "test.txt",
    )

    private fun legacySession(
        id: Long,
        bankId: Long? = 10L,
        answeredCount: Int = 3,
        correctCount: Int = 2,
        at: Long = 1_000L,
        answeredQuestionIds: Set<Long> = setOf(7L, 8L, 9L),
        status: String = "COMPLETED",
    ) = LegacySessionRecord(id, bankId, answeredCount, correctCount, at, answeredQuestionIds, status)

    @Test
    fun `aggregate merges attempts and un-backfilled sessions without double counting`() {
        val attempts = listOf(
            attempt(1L, answeredAt = 2_000L, isCorrect = true, sessionId = 100L),
            attempt(2L, answeredAt = 2_000L, isCorrect = false, sessionId = 100L),
            attempt(3L, answeredAt = 3_000L, isCorrect = true),
        )
        val sessions = listOf(
            legacySession(100L, answeredCount = 2, correctCount = 1),
            legacySession(101L, answeredCount = 4, correctCount = 3),
        )

        val result = StudyStatsCalculator.aggregateForScope(
            attempts = attempts,
            sessions = sessions,
            todayStart = 0L,
            zone = zone,
        )

        assertEquals(7, result.totalAnswered)
        assertEquals(5, result.totalCorrect)
        assertEquals(2, result.sessionCount)
        assertTrue(result.accuracy > 0.0)
    }

    @Test
    fun `aggregate excludes non-completed sessions and counts today separately`() {
        val attempts = listOf(
            attempt(1L, answeredAt = 5_000L),
            attempt(2L, answeredAt = 50_000L),
        )
        val sessions = listOf(
            legacySession(200L, status = "IN_PROGRESS", answeredCount = 99, correctCount = 99),
        )

        val result = StudyStatsCalculator.aggregateForScope(attempts, sessions, 10_000L, zone)

        assertEquals(2, result.totalAnswered)
        assertEquals(1, result.todayAnswered)
        assertEquals(0, result.sessionCount)
    }

    @Test
    fun `answeredQuestionIds unions attempts and un-backfilled sessions for the bank`() {
        val attempts = listOf(
            attempt(1L, bankId = 10L, sessionId = 100L),
            attempt(2L, bankId = 10L),
            attempt(3L, bankId = 11L),
        )
        val sessions = listOf(
            legacySession(100L, bankId = 10L, answeredQuestionIds = setOf(7L, 8L)),
            legacySession(101L, bankId = 10L, answeredQuestionIds = setOf(9L)),
            legacySession(102L, bankId = 11L, answeredQuestionIds = setOf(20L)),
        )

        val result = StudyStatsCalculator.answeredQuestionIds(attempts, sessions, 10L)

        assertEquals(setOf(1L, 2L, 9L), result)
    }

    @Test
    fun `dailyTrend and breakdowns handle empty data safely`() {
        val today = LocalDate.of(2026, 3, 15)
        val trend14 = StudyStatsCalculator.dailyTrend(emptyList(), emptyList(), 14, today, zone)
        val trend30 = StudyStatsCalculator.dailyTrend(emptyList(), emptyList(), 30, today, zone)

        assertEquals(14, trend14.size)
        assertEquals(30, trend30.size)
        assertEquals(LocalDate.of(2026, 3, 2), trend14.first().date)
        assertEquals(today, trend14.last().date)
        assertTrue(trend14.all { it.answeredCount == 0 && it.correctCount == 0 && it.accuracy == 0.0 })
        assertTrue(StudyStatsCalculator.typeBreakdown(emptyList(), emptyList()).isEmpty())
        assertTrue(StudyStatsCalculator.weakTags(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `dailyTrend crosses leap month boundary and merges legacy sessions without double counting`() {
        val today = LocalDate.of(2024, 3, 1)
        val feb28Ms = LocalDate.of(2024, 2, 28).atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli()
        val feb29Ms = LocalDate.of(2024, 2, 29).atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli()
        val mar1Ms = LocalDate.of(2024, 3, 1).atStartOfDay(zone).plusHours(9).toInstant().toEpochMilli()

        val attempts = listOf(
            attempt(1L, bankId = 10L, answeredAt = feb28Ms, isCorrect = true, sessionId = 100L),
            attempt(2L, bankId = 10L, answeredAt = mar1Ms, isCorrect = true, answerViewed = true),
            attempt(3L, bankId = 20L, answeredAt = mar1Ms, isCorrect = false),
        )
        val sessions = listOf(
            legacySession(100L, bankId = 10L, answeredCount = 5, correctCount = 5, at = feb28Ms),
            legacySession(101L, bankId = 10L, answeredCount = 4, correctCount = 3, at = feb29Ms),
            legacySession(102L, bankId = 20L, answeredCount = 6, correctCount = 6, at = mar1Ms),
        )

        val allBankTrend = StudyStatsCalculator.dailyTrend(attempts, sessions, 14, today, zone, bankId = null)
        assertEquals(14, allBankTrend.size)
        assertEquals(LocalDate.of(2024, 2, 17), allBankTrend.first().date)
        assertEquals(LocalDate.of(2024, 2, 29), allBankTrend[12].date)
        assertEquals(1, allBankTrend[11].answeredCount) // Feb 28: backfilled session 100 ignored
        assertEquals(4, allBankTrend[12].answeredCount) // Feb 29: legacy session 101
        assertEquals(3, allBankTrend[12].correctCount)
        assertEquals(8, allBankTrend[13].answeredCount) // Mar 1: 2 attempts + legacy 102 (6)
        assertEquals(6, allBankTrend[13].correctCount) // answerViewed attempt excluded from correct

        val bank10Trend = StudyStatsCalculator.dailyTrend(attempts, sessions, 14, today, zone, bankId = 10L)
        assertEquals(1, bank10Trend[13].answeredCount)
        assertEquals(0, bank10Trend[13].correctCount)
    }

    @Test
    fun `dailyTrend and aggregateForScope respect local calendar timezone and DST`() {
        val shanghai = ZoneId.of("Asia/Shanghai")
        val utcMidnightBefore = Instant.parse("2026-04-10T15:59:59Z").toEpochMilli() // 2026-04-10 23:59:59 +08
        val utcMidnightAfter = Instant.parse("2026-04-10T16:00:00Z").toEpochMilli() // 2026-04-11 00:00:00 +08
        val today = LocalDate.of(2026, 4, 11)
        val todayStart = today.atStartOfDay(shanghai).toInstant().toEpochMilli()

        val attempts = listOf(
            attempt(1L, bankId = 1L, answeredAt = utcMidnightBefore, isCorrect = true),
            attempt(2L, bankId = 1L, answeredAt = utcMidnightAfter, isCorrect = true),
        )
        val trend = StudyStatsCalculator.dailyTrend(attempts, emptyList(), 14, today, shanghai)
        assertEquals(1, trend[12].answeredCount)
        assertEquals(1, trend[13].answeredCount)

        val scoped = StudyStatsCalculator.aggregateForScope(attempts, emptyList(), todayStart, shanghai, bankId = 1L, today = today)
        assertEquals(2, scoped.totalAnswered)
        assertEquals(1, scoped.todayAnswered)
        assertEquals(2, scoped.streakDays)

        val nyZone = ZoneId.of("America/New_York")
        val dstDay = LocalDate.of(2026, 3, 9)
        val springForwardMorning = LocalDate.of(2026, 3, 8).atTime(23, 30).atZone(nyZone).toInstant().toEpochMilli()
        val dstTrend = StudyStatsCalculator.dailyTrend(
            listOf(attempt(3L, answeredAt = springForwardMorning)),
            emptyList(),
            14,
            dstDay,
            nyZone,
        )
        assertEquals(LocalDate.of(2026, 3, 8), dstTrend[12].date)
        assertEquals(1, dstTrend[12].answeredCount)
        assertEquals(0, dstTrend[13].answeredCount)
    }

    @Test
    fun `typeBreakdown and weakTags filter noise sort by lowest accuracy and respect bank scope`() {
        val questions = listOf(
            question(1L, bankId = 10L, type = QuestionType.SINGLE, tags = "心血管, 病理", knowledgePoint = "病理"),
            question(2L, bankId = 10L, type = QuestionType.MULTI, tags = "药动学", answer = "AB"),
            question(3L, bankId = 10L, type = QuestionType.JUDGE, tags = "冷门噪声", answer = "对"),
            question(4L, bankId = 20L, type = QuestionType.FILL, tags = "抗菌药", answer = "青霉素"),
        )
        val attempts = listOf(
            // q1: 心血管 + 病理 (deduped so 3 attempts instead of 6): 1 correct, 2 wrong -> 33.3%
            attempt(1L, bankId = 10L, isCorrect = false),
            attempt(1L, bankId = 10L, isCorrect = false),
            attempt(1L, bankId = 10L, isCorrect = true),
            // q2: 药动学: 2 attempts, 1 correct, 1 answerViewed (excluded from accuracy denominator & wrongCount) -> 100%
            attempt(2L, bankId = 10L, isCorrect = true),
            attempt(2L, bankId = 10L, isCorrect = true, answerViewed = true),
            // q3: 冷门噪声: only 1 attempt (< minAttempts = 2) -> filtered out
            attempt(3L, bankId = 10L, isCorrect = false),
            // q4 (bank 20): 抗菌药: 2 correct -> 100% (no wrongCount -> excluded from weakTags)
            attempt(4L, bankId = 20L, isCorrect = true),
            attempt(4L, bankId = 20L, isCorrect = true),
        )

        val typesAll = StudyStatsCalculator.typeBreakdown(attempts, questions)
        assertEquals(4, typesAll.size)
        assertEquals(QuestionType.JUDGE, typesAll[0].type) // 0%
        assertEquals(QuestionType.SINGLE, typesAll[1].type) // 33.3%
        assertEquals(QuestionType.MULTI, typesAll[2].type) // 100% (1/1 graded, 1 viewed)
        assertEquals(1, typesAll[2].viewedCount)
        assertEquals(1.0, typesAll[2].accuracy, 1e-6)
        assertEquals(QuestionType.FILL, typesAll[3].type) // 100%

        val typesBank10 = StudyStatsCalculator.typeBreakdown(attempts, questions, bankId = 10L)
        assertEquals(3, typesBank10.size)

        val weak = StudyStatsCalculator.weakTags(attempts, questions, bankId = 10L)
        assertEquals(listOf("心血管", "病理"), weak.map { it.tag })
        assertEquals(3, weak.first().answeredCount)
        assertEquals(2, weak.first().wrongCount)
        assertEquals(1, weak.first().correctCount)

        val taggedEligible = TopicPractice.eligibleQuestions(
            allQuestions = questions,
            bankIds = setOf(10L),
            types = QuestionType.entries.toSet(),
            tag = "心血管",
        )
        assertEquals(listOf(1L), taggedEligible.map { it.id })
    }

    @Test
    fun `streakDays grants yesterday grace period and resets after full missed day`() {
        val today = LocalDate.of(2026, 6, 10)
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val yesterday = today.minusDays(1).atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli()
        val twoDaysAgo = today.minusDays(2).atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli()
        val threeDaysAgo = today.minusDays(3).atStartOfDay(zone).plusHours(10).toInstant().toEpochMilli()

        val grace = StudyStatsCalculator.aggregateForScope(
            attempts = listOf(attempt(1L, answeredAt = yesterday), attempt(2L, answeredAt = twoDaysAgo)),
            sessions = emptyList(),
            todayStart = todayStart,
            zone = zone,
            today = today,
        )
        assertEquals(2, grace.streakDays)

        val broken = StudyStatsCalculator.aggregateForScope(
            attempts = listOf(attempt(1L, answeredAt = twoDaysAgo), attempt(2L, answeredAt = threeDaysAgo)),
            sessions = emptyList(),
            todayStart = todayStart,
            zone = zone,
            today = today,
        )
        assertEquals(0, broken.streakDays)
    }

    @Test
    fun `computeSummaryAndTrends matches aggregateForScope and dailyTrend slices`() {
        val today = LocalDate.of(2026, 6, 10)
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val yesterday = today.minusDays(1).atStartOfDay(zone).plusHours(8).toInstant().toEpochMilli()
        val tenDaysAgo = today.minusDays(10).atStartOfDay(zone).plusHours(8).toInstant().toEpochMilli()
        val attempts = listOf(
            attempt(1L, bankId = 10L, answeredAt = todayStart + 1_000L, isCorrect = true),
            attempt(2L, bankId = 10L, answeredAt = yesterday, isCorrect = true, answerViewed = true),
            attempt(3L, bankId = 10L, answeredAt = tenDaysAgo, isCorrect = false, sessionId = 100L),
            attempt(4L, bankId = 20L, answeredAt = todayStart + 2_000L, isCorrect = false),
        )
        val sessions = listOf(
            legacySession(100L, bankId = 10L, answeredCount = 5, correctCount = 5, at = tenDaysAgo),
            legacySession(101L, bankId = 10L, answeredCount = 3, correctCount = 2, at = yesterday),
        )

        val combined = StudyStatsCalculator.computeSummaryAndTrends(attempts, sessions, todayStart, zone, today, bankId = 10L)
        assertEquals(StudyStatsCalculator.aggregateForScope(attempts, sessions, todayStart, zone, bankId = 10L, today = today), combined.aggregate)
        assertEquals(StudyStatsCalculator.dailyTrend(attempts, sessions, 14, today, zone, bankId = 10L), combined.trend14Days)
        assertEquals(StudyStatsCalculator.dailyTrend(attempts, sessions, 30, today, zone, bankId = 10L), combined.trend30Days)
        assertEquals(StudyStatsCalculator.dailyTrend(attempts, sessions, 84, today, zone, bankId = 10L), combined.heatmap84Days)
    }
}
