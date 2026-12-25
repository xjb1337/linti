package com.xjb.linti.domain

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.FlashcardReviewEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.MasteredQuestionEntity
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.data.repo.LintiRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class TodayReviewAndWeakChaptersTest {
    @Test
    fun computeWeakChaptersFollowsExactFormulaAndExcludesEmptyAndEssay() {
        val chapters = listOf(
            Chapter(id = 1, bankId = 1, name = "空章节"),
            Chapter(id = 2, bankId = 1, name = "低样本章节"),
            Chapter(id = 3, bankId = 1, name = "全对章节"),
            Chapter(id = 4, bankId = 1, name = "高错章节"),
            Chapter(id = 5, bankId = 1, name = "无作答章节"),
        )
        fun q(id: Long, ch: Long, type: QuestionType = QuestionType.SINGLE) = Question(
            id = id, bankId = 1, chapterId = ch, sourceNumber = "$id", type = type,
            stem = "q$id", options = emptyList(), answer = "A", sourceFileName = "t",
        )
        val questions = listOf(
            q(10, 1, QuestionType.ESSAY), // 空（仅问答题）
            q(20, 2), q(21, 2), // 2题，1次错误 -> sampleWeight = 1/3
            q(30, 3), q(31, 3), // 2题，3次全对 -> acc=1, unanswered=0, score=0
            q(40, 4), q(41, 4), q(42, 4), // 3题，2次判分错 + 1次仅看答案，answered=1 -> acc=0, unans=2/3, sample=2/3
            q(50, 5), // 1题，0次作答 -> sampleWeight=0, score=0
        )
        val attempts = listOf(
            AttemptStatRecord(20, 1, 1, isCorrect = false, sessionId = null),
            AttemptStatRecord(30, 1, 1, isCorrect = true, sessionId = null),
            AttemptStatRecord(30, 1, 2, isCorrect = true, sessionId = null),
            AttemptStatRecord(31, 1, 3, isCorrect = true, sessionId = null),
            AttemptStatRecord(40, 1, 1, isCorrect = false, sessionId = null),
            AttemptStatRecord(40, 1, 2, isCorrect = false, sessionId = null),
            AttemptStatRecord(40, 1, 3, isCorrect = true, sessionId = null, answerViewed = true), // viewed 不计正确也不计样本权重
        )
        val metrics = StudyStatsCalculator.computeWeakChapters(1L, chapters, questions, attempts, limit = 5)
        assertEquals(listOf(4L, 2L, 5L, 3L), metrics.map { it.chapterId })

        val ch4 = metrics.first()
        val expectedCh4 = (1.0 * 0.65 + (2.0 / 3.0) * 0.35) * (2.0 / 3.0)
        assertEquals(expectedCh4, ch4.weakScore, 1e-6)
        assertEquals(0.0, ch4.accuracy, 1e-6)
        assertEquals(1, ch4.answered)
        assertEquals(3, ch4.total)

        val ch2 = metrics[1]
        val expectedCh2 = (1.0 * 0.65 + 0.5 * 0.35) * (1.0 / 3.0)
        assertEquals(expectedCh2, ch2.weakScore, 1e-6)
        assertEquals(0.0, metrics.last().weakScore, 1e-6)
    }

    @Test
    fun observeTodayReviewSummaryDeduplicatesOverlapAndRecomputesAcrossMidnight() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            val zone = ZoneId.of("Asia/Shanghai")
            val day1Noon = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            val day2Start = LocalDate.of(2026, 12, 21).atStartOfDay(zone).toInstant().toEpochMilli()
            val day2Noon = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

            db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "b", createdAt = 1, updatedAt = 1))
            db.chapterDao().insert(ChapterEntity(id = 1, bankId = 1, name = "c1", sortOrder = 0, createdAt = 1, updatedAt = 1))
            (1L..3L).forEach { id ->
                db.questionDao().insert(
                    QuestionEntity(
                        id = id, bankId = 1, chapterId = 1, sourceNumber = "$id", type = "SINGLE",
                        stem = "q$id", optionsJson = "[]", answer = "A", explanation = "",
                        sourceFileName = "t", createdAt = 1, updatedAt = 1,
                    ),
                )
            }
            // q1: 既错题又到期闪卡（去重只算 1）
            db.wrongItemDao().upsert(WrongItemEntity(1, 1, 1, 10, false, true))
            // q2: 仅错题
            db.wrongItemDao().upsert(WrongItemEntity(2, 1, 1, 10, false, true))
            // q1 今天到期；q3 明天中午到期（day1 不计，day2 计）
            db.flashcardReviewDao().upsert(FlashcardReviewEntity(1, 1, 1, day1Noon + 1000, day1Noon - 86_400_000, day1Noon - 1000, 1, 0))
            db.flashcardReviewDao().upsert(FlashcardReviewEntity(3, 1, 1, day2Noon, day1Noon - 86_400_000, day1Noon - 1000, 1, 0))
            // q2 为未复习新卡，dailyNewCards = 0 时不计入闪卡

            val s1 = repo.observeTodayReviewSummary(now = { day1Noon }, zone = zone, dailyNewCards = { 0 }).first()
            assertEquals(setOf(1L, 2L), s1.pendingWrongIds)
            assertEquals(setOf(1L), s1.dueFlashcardIds)
            assertEquals(2, s1.distinctTotal)
            assertEquals(1, s1.overlapCount)

            val s2 = repo.observeTodayReviewSummary(now = { day2Start + 1000 }, zone = zone, dailyNewCards = { 0 }).first()
            assertEquals(setOf(1L, 3L), s2.dueFlashcardIds)
            assertEquals(3, s2.distinctTotal)
            assertTrue(s2.pendingWrongIds == setOf(1L, 2L))

            // 已斩题在 excludeMastered = true 时从待复习错题中排除
            db.masteredQuestionDao().upsert(MasteredQuestionEntity(questionId = 2L, masteredAt = day2Start))
            val s3 = repo.observeTodayReviewSummary(
                now = { day2Start + 1000 },
                zone = zone,
                dailyNewCards = { 0 },
                excludeMastered = { true },
            ).first()
            assertEquals(setOf(1L), s3.pendingWrongIds)
            assertEquals(setOf(1L, 3L), s3.dueFlashcardIds)
            assertEquals(2, s3.distinctTotal)
        } finally {
            db.close()
        }
    }
}
