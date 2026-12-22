package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.HighlightColor
import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class Phase1ADataPerfTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: LintiDatabase
    private lateinit var imageDir: File
    private lateinit var store: QuestionImageStore
    private lateinit var repo: LintiRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        imageDir = tempFolder.newFolder("question_images")
        store = QuestionImageStore(imageDir)
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db, store)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun batchHighlightsAiExplanationsAndMasteredCountsSupportChunkingOver500() = runBlocking {
        val bank1 = repo.createBank("库1")
        val bank2 = repo.createBank("库2")
        val qIds = (1..520).map { idx ->
            QuestionEntity(
                id = idx.toLong(),
                bankId = if (idx <= 500) bank1 else bank2,
                sourceNumber = idx.toString(),
                type = QuestionType.SINGLE.name,
                stem = "题干 $idx",
                optionsJson = "[]",
                answer = "A",
                explanation = "",
                sourceFileName = "src",
                createdAt = 1L,
                updatedAt = 1L,
            )
        }
        db.questionDao().insertAll(qIds)

        repo.saveQuestionHighlights(1L, listOf(HighlightSpan(0, 2, HighlightColor.YELLOW)), updatedAt = 10L)
        repo.saveQuestionHighlights(515L, listOf(HighlightSpan(0, 1, HighlightColor.GREEN)), updatedAt = 10L)
        db.aiExplanationDao().insertAll(
            listOf(
                AiExplanationEntity(2L, "解析2", "m", "p", 1L, 10L),
                AiExplanationEntity(519L, "解析519", "m", "p", 1L, 10L),
            ),
        )
        repo.markQuestionMastered(1L, 10L)
        repo.markQuestionMastered(2L, 10L)
        repo.markQuestionMastered(510L, 10L)

        val allIds = (1L..520L).toList()
        val highlights = repo.getQuestionHighlightsByIds(allIds)
        assertEquals(2, highlights.size)
        assertEquals(HighlightColor.YELLOW, highlights.getValue(1L).single().color)
        assertEquals(HighlightColor.GREEN, highlights.getValue(515L).single().color)

        val explained = repo.getAiExplainedQuestionIds(allIds)
        assertEquals(setOf(2L, 519L), explained)

        val mastered = repo.getMasteredCountsByBank()
        assertEquals(mapOf(bank1 to 2, bank2 to 1), mastered)
    }

    @Test
    fun syncRevisionIncrementsAndLanSyncEventsEmitTopics() = runBlocking {
        withTimeout(5_000L) {
            val startRev = repo.syncRevision.value
            val eventDeferred = async(start = CoroutineStart.UNDISPATCHED) { repo.lanSyncEvents.first() }
            val bankId = repo.createBank("同步题库")
            assertEquals("banks", eventDeferred.await())
            assertTrue(repo.syncRevision.value > startRev)

            val qDeferred = async(start = CoroutineStart.UNDISPATCHED) { repo.lanSyncEvents.first() }
            val qid = repo.saveQuestion(
                Question(
                    bankId = bankId,
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "题干",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "s",
                ),
            )
            assertEquals("questions", qDeferred.await())

            val favDeferred = async(start = CoroutineStart.UNDISPATCHED) { repo.lanSyncEvents.first() }
            repo.toggleFavorite(qid, now = 100L)
            assertEquals("favorites", favDeferred.await())

            val noteDeferred = async(start = CoroutineStart.UNDISPATCHED) { repo.lanSyncEvents.first() }
            repo.saveNote(qid, "我的笔记", now = 100L)
            assertEquals("notes", noteDeferred.await())

            val masterDeferred = async(start = CoroutineStart.UNDISPATCHED) { repo.lanSyncEvents.first() }
            repo.markQuestionMastered(qid, masteredAt = 100L)
            assertEquals("mastery", masterDeferred.await())
        }
    }

    @Test
    fun compactBackupJsonAndStreamingExportRoundTripAndScopedStats() = runBlocking {
        val bankId = repo.createBank("紧凑备份库")
        val qid = repo.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "题干",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "s",
            ),
        )
        val json = repo.exportBackupJson(now = 500L)
        assertFalse(json.contains("\n  \""))

        val zipOut = ByteArrayOutputStream()
        repo.exportBackup(zipOut, now = 500L)
        repo.restoreBackup(ByteArrayInputStream(zipOut.toByteArray()))
        assertEquals(listOf(qid), repo.getQuestions(bankId).map { it.id })

        val shareOut = ByteArrayOutputStream()
        val shareMeta = repo.exportBankShare(bankId, shareOut, now = 500L)
        assertEquals(1, shareMeta.questionCount)

        val stats = repo.studyStatsData(bankId, LocalDate.of(2026, 6, 10), ZoneId.of("UTC"))
        assertEquals(1, stats.totalQuestions)
        assertEquals(14, stats.trend14Days.size)
        assertEquals(30, stats.trend30Days.size)
        assertEquals(84, stats.heatmap84Days.size)
        assertEquals(stats.heatmap84Days.takeLast(14), stats.trend14Days)
        assertEquals(stats.heatmap84Days.takeLast(30), stats.trend30Days)
    }
}
