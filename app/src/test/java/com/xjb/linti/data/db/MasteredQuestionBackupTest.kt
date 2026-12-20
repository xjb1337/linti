package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.repo.LintiRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class MasteredQuestionBackupTest {
    private lateinit var db: LintiDatabase
    private lateinit var repository: LintiRepository

    @Before
    fun setUp() {
        runBlocking {
            db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LintiDatabase::class.java)
                .allowMainThreadQueries().build()
            repository = LintiRepository(db)
            db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "虚构题库", createdAt = 1, updatedAt = 1))
            db.questionDao().insert(
                QuestionEntity(
                    id = 1, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "虚构题",
                    optionsJson = "[]", answer = "A", explanation = "", sourceFileName = "虚构来源",
                    createdAt = 1, updatedAt = 1,
                ),
            )
        }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun exportAndRestoreRoundTripMasteredQuestionsAndMistakeReason() = runBlocking {
        db.masteredQuestionDao().upsert(MasteredQuestionEntity(questionId = 1, masteredAt = 123))
        db.wrongItemDao().upsert(
            WrongItemEntity(
                questionId = 1, bankId = 1, wrongCount = 1, lastWrongAt = 10,
                corrected = false, pendingReview = true, mistakeReason = "CARELESS",
            ),
        )

        val backup = repository.exportBackupJson(999)
        val json = JSONObject(backup)
        assertEquals(BackupCodec.CURRENT_VERSION, json.getInt("version"))
        assertEquals(1, json.getJSONArray("masteredQuestions").length())

        repository.restoreBackupJson(backup)

        val restoredQuestion = db.questionDao().getAll().single()
        assertEquals(restoredQuestion.id, db.masteredQuestionDao().getAllIds().single())
        assertEquals(123L, db.masteredQuestionDao().getAll().single().masteredAt)
        assertEquals("CARELESS", db.wrongItemDao().getByQuestion(restoredQuestion.id)?.mistakeReason)
    }

    @Test
    fun restoreRejectsMasteredQuestionWithUnknownQuestionId() = runBlocking {
        db.masteredQuestionDao().upsert(MasteredQuestionEntity(questionId = 1, masteredAt = 123))
        val broken = JSONObject(repository.exportBackupJson(999)).apply {
            getJSONArray("masteredQuestions").getJSONObject(0).put("questionId", 999)
        }

        assertTrue(runCatching { repository.restoreBackupJson(broken.toString()) }.isFailure)

        assertEquals(listOf(1L), db.masteredQuestionDao().getAllIds())
    }

    @Test
    fun versionFourteenBackupWithoutMasteredFieldsStillRestores() = runBlocking {
        db.masteredQuestionDao().upsert(MasteredQuestionEntity(questionId = 1, masteredAt = 123))
        db.wrongItemDao().upsert(
            WrongItemEntity(questionId = 1, bankId = 1, wrongCount = 1, lastWrongAt = 10, corrected = false, pendingReview = true),
        )
        val legacy = JSONObject(repository.exportBackupJson(999)).apply {
            put("version", 14)
            remove("masteredQuestions")
            getJSONArray("wrongItems").getJSONObject(0).remove("mistakeReason")
        }

        repository.restoreBackupJson(legacy.toString())

        assertTrue(db.masteredQuestionDao().getAllIds().isEmpty())
        assertNull(db.wrongItemDao().getByQuestion(db.questionDao().getAll().single().id)?.mistakeReason)
    }
}
