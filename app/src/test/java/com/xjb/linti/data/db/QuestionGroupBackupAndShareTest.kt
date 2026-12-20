package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.share.BankShareArchive
import com.xjb.linti.data.share.BankSharePayload
import com.xjb.linti.data.share.SharedQuestion
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuestionGroupBackupAndShareTest {
    private lateinit var db: LintiDatabase
    private lateinit var imageDir: File
    private lateinit var repository: LintiRepository

    @Before
    fun setUp() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java).allowMainThreadQueries().build()
            imageDir = File(context.cacheDir, "qgroup-test-${System.nanoTime()}").apply { mkdirs() }
            repository = LintiRepository(db, imageStore = QuestionImageStore(imageDir))
            db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "题组题库", createdAt = 1, updatedAt = 1))
            val gid = db.questionGroupDao().insert(
                QuestionGroupEntity(
                    id = 10, bankId = 1, groupType = QuestionGroupType.SHARED_STEM.name,
                    sharedStem = "共用病例资料", sharedOptionsJson = "[]", createdAt = 1,
                ),
            )
            db.questionDao().insert(
                QuestionEntity(
                    id = 1, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "子题1",
                    optionsJson = """[{"label":"A","text":"甲"}]""", answer = "A", explanation = "",
                    sourceFileName = "t.txt", createdAt = 1, updatedAt = 1,
                    groupId = gid, groupOrder = 1,
                ),
            )
            db.questionHighlightDao().upsert(
                QuestionHighlightEntity(questionId = 1, spansJson = """[{"start":0,"end":2,"color":"YELLOW"}]""", updatedAt = 99),
            )
        }
    }

    @After
    fun tearDown() {
        db.close()
        imageDir.deleteRecursively()
    }

    @Test
    fun backupV16RoundTripsGroupsAndHighlightsAndStillRestoresV15() = runBlocking {
        val backup = repository.exportBackupJson(999)
        val root = JSONObject(backup)
        assertEquals(16, root.getInt("version"))
        assertEquals(1, root.getJSONArray("questionGroups").length())
        assertEquals(1, root.getJSONArray("questionHighlights").length())

        repository.restoreBackupJson(backup)
        val restoredGroup = db.questionGroupDao().getAll().single()
        val restoredQ = db.questionDao().getAll().single()
        assertEquals(restoredGroup.id, restoredQ.groupId)
        assertEquals(1, restoredQ.groupOrder)
        assertEquals(restoredQ.id, db.questionHighlightDao().getAll().single().questionId)

        val v15 = JSONObject(backup).apply {
            put("version", 15)
            remove("questionGroups")
            remove("questionHighlights")
            getJSONArray("questions").getJSONObject(0).apply {
                remove("groupId")
                remove("groupOrder")
            }
        }
        repository.restoreBackupJson(v15.toString())
        assertTrue(db.questionGroupDao().getAll().isEmpty())
        assertTrue(db.questionHighlightDao().getAll().isEmpty())
        assertNull(db.questionDao().getAll().single().groupId)
        assertEquals(0, db.questionDao().getAll().single().groupOrder)
    }

    @Test
    fun bankShareV2RoundTripsGroupsWithoutHighlightsAndDecodesV1() = runBlocking {
        val out = ByteArrayOutputStream()
        repository.exportBankShare(1, out, now = 500)
        val staged = BankShareArchive.stage(ByteArrayInputStream(out.toByteArray()), imageDir)
        try {
            assertEquals(2, staged.payload.version)
            assertEquals(1, staged.payload.questionGroups.size)
            assertEquals("共用病例资料", staged.payload.questionGroups.single().sharedStem)
            assertEquals(1, staged.payload.questions.single().groupRefId)
            val json = BankShareArchive.encodeJson(staged.payload)
            assertFalse(json.contains("questionHighlights"))
        } finally {
            staged.directory.deleteRecursively()
        }

        val imported = repository.importBankShare(ByteArrayInputStream(out.toByteArray()), now = 600)
        val newGroups = db.questionGroupDao().getByBank(imported.bankId)
        val newQuestions = db.questionDao().getByBank(imported.bankId)
        assertEquals(1, newGroups.size)
        assertEquals(newGroups.single().id, newQuestions.single().groupId)
        assertNull(db.questionHighlightDao().getByQuestion(newQuestions.single().id))

        val v1Json = BankShareArchive.encodeJson(
            BankSharePayload(
                version = 1,
                exportedAt = 1,
                bankName = "旧包题库",
                bankNote = null,
                chapters = emptyList(),
                questions = listOf(
                    SharedQuestion(
                        refId = 1, chapterRefId = null, type = QuestionType.SINGLE, stem = "旧题",
                        options = emptyList(), answer = "A", explanation = "", tags = null, knowledgePoint = null,
                        sourceNumber = "1", sourceFileName = "old.txt", origin = QuestionOrigin.IMPORTED,
                        sourceExcerpt = null, acceptedAnswers = emptyList(), images = emptyList(),
                    ),
                ),
                pastPapers = emptyList(),
            ),
        )
        val v1Decoded = BankShareArchive.decodeJson(v1Json)
        assertEquals(1, v1Decoded.version)
        assertTrue(v1Decoded.questionGroups.isEmpty())
        assertNull(v1Decoded.questions.single().groupRefId)
    }

    @Test
    fun movingGroupedQuestionToAnotherBankClearsGroupIdSoBackupRestoresCleanly() = runBlocking {
        db.questionBankDao().insert(QuestionBankEntity(id = 2, name = "目标题库", createdAt = 2, updatedAt = 2))
        repository.moveQuestionsToBank(setOf(1L), targetBankId = 2L, now = 500)

        val moved = db.questionDao().getById(1L)!!
        assertEquals(2L, moved.bankId)
        assertNull(moved.groupId)
        assertEquals(0, moved.groupOrder)

        val backup = repository.exportBackupJson(999)
        repository.restoreBackupJson(backup)
        val restored = db.questionDao().getAll().single()
        assertEquals(2L, restored.bankId)
        assertNull(restored.groupId)
    }
}
