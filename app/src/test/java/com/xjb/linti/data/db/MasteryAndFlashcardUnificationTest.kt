package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FlashcardSchedule
import com.xjb.linti.domain.QuizClock
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class MasteryAndFlashcardUnificationTest {
    private lateinit var db: LintiDatabase
    private lateinit var repo: LintiRepository
    private val zone = ZoneId.of("Asia/Shanghai")

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db)
        db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "题库一", createdAt = 1L, updatedAt = 1L))
        db.questionBankDao().insert(QuestionBankEntity(id = 2L, name = "题库二", createdAt = 1L, updatedAt = 1L))
        (1L..4L).forEach { id ->
            db.questionDao().insert(
                QuestionEntity(
                    id = id,
                    bankId = if (id <= 2L) 1L else 2L,
                    sourceNumber = "$id",
                    type = "SINGLE",
                    stem = "题目 $id",
                    optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                    answer = "A",
                    explanation = "",
                    sourceFileName = "t",
                    createdAt = id,
                    updatedAt = id,
                ),
            )
        }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun markQuestionMasteredUpdatesWrongItemAndEmitsSync() = runBlocking {
        db.wrongItemDao().upsert(WrongItemEntity(1L, 1L, 2, 100L, corrected = false, pendingReview = true))

        val eventsDeferred = async { repo.lanSyncEvents.take(2).toList() }
        yield()
        repo.markQuestionMastered(1L, 500L)
        val events = eventsDeferred.await()

        val wrong = db.wrongItemDao().getByQuestion(1L)
        assertNotNull(wrong)
        assertTrue(wrong!!.corrected)
        assertFalse(wrong.pendingReview)
        assertEquals(500L, wrong.masteredAt)
        assertEquals(setOf("mastery", "wrong"), events.toSet())
    }

    @Test
    fun legacyMasteredWrongItemExcludedConsistentlyAcrossAllQueries() = runBlocking {
        // 模拟升级前历史残留：wrong_items.pending_review = 1，同时已在 mastered_questions 中
        db.wrongItemDao().upsert(WrongItemEntity(1L, 1L, 1, 100L, corrected = false, pendingReview = true))
        db.wrongItemDao().upsert(WrongItemEntity(2L, 1L, 1, 101L, corrected = false, pendingReview = true))
        db.masteredQuestionDao().upsert(MasteredQuestionEntity(questionId = 1L, masteredAt = 200L))

        val now = LocalDate.of(2026, 12, 20).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

        assertEquals(listOf(2L), repo.wrongQuestions.first().map { it.wrongItem.questionId })
        assertEquals(listOf(2L), repo.getWrongRows().map { it.wrongItem.questionId })
        assertEquals(listOf(2L), repo.getPendingWrongRows().map { it.wrongItem.questionId })
        assertEquals(1, repo.countPendingWrong(null))
        assertEquals(1, repo.countPendingWrong(1L))
        assertEquals(1, repo.bankSummaries.first().first { it.id == 1L }.pendingWrongCount)

        val summaries = repo.observeBankQuestionSummaries(1L).first().associateBy { it.id }
        assertFalse(summaries.getValue(1L).isWrongPending)
        assertTrue(summaries.getValue(2L).isWrongPending)

        val todaySummary = repo.observeTodayReviewSummary(
            now = { now },
            zone = zone,
            dailyNewCards = { 0 },
        ).first()
        assertEquals(setOf(2L), todaySummary.pendingWrongIds)

        val stats = repo.studyStatsData(bankId = 1L, today = LocalDate.of(2026, 12, 20), zone = zone)
        assertEquals(1, stats.pendingWrong)
    }

    @Test
    fun flashcardSnapshotSharesDailyNewQuotaAcrossBanksAndFiltersMastered() = runBlocking {
        val now = LocalDate.of(2026, 12, 20).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val clock = QuizClock { now }

        // 在题库一复习 2 张新卡（占满每日新卡上限 2）
        repo.reviewFlashcard(1L, FlashcardRating.REMEMBERED, clock, zone)
        repo.reviewFlashcard(2L, FlashcardRating.REMEMBERED, clock, zone)

        // 切到题库二，flashcardSnapshot(2) 必须包含全库 reviews 以扣减跨库共享额度
        val bank2Snapshot = repo.flashcardSnapshot(bankId = 2L, excludeMastered = false)
        val bank2Queue = FlashcardSchedule.queue(
            questions = bank2Snapshot.questions,
            reviews = bank2Snapshot.reviews,
            dailyNewLimit = 2,
            clock = clock,
            zone = zone,
        )
        assertEquals(2, bank2Queue.introducedToday)
        assertTrue(bank2Queue.questions.isEmpty())

        // 斩掉题库二第 3 题并开启 excludeMastered：快照与今日复习均排除第 3 题
        repo.markQuestionMastered(3L, now + 1000L)
        val filteredBank2 = repo.flashcardSnapshot(bankId = 2L, excludeMastered = true)
        assertEquals(listOf(4L), filteredBank2.questions.map { it.id })

        val skipFlow = MutableStateFlow(true)
        val summarySkipped = repo.observeTodayReviewSummary(
            now = { now },
            zone = zone,
            dailyNewCards = { 10 },
            excludeMasteredFlow = skipFlow,
        ).first()
        assertFalse(3L in summarySkipped.dueFlashcardIds)
        assertTrue(4L in summarySkipped.dueFlashcardIds)

        skipFlow.value = false
        val summaryIncluded = repo.observeTodayReviewSummary(
            now = { now },
            zone = zone,
            dailyNewCards = { 10 },
            excludeMasteredFlow = skipFlow,
        ).first()
        assertTrue(3L in summaryIncluded.dueFlashcardIds)
        assertTrue(4L in summaryIncluded.dueFlashcardIds)
    }
}
