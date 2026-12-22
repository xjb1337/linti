package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.backup.BackupPayload
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class Phase0DataIntegrityTest {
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
    fun extractImageFileNamesThrowsOnCorruptJsonAndCleanImagesAbortsSafely() = runBlocking {
        val corrupt = "{not-valid-json"
        assertTrue(runCatching { ImportReviewCodec.extractImageFileNames(corrupt) }.isFailure)
        assertTrue(runCatching { ImportReviewCodec.extractImageFileNames("""{"drafts":"bad"}""") }.isFailure)

        val validName = "a".repeat(64) + ".jpg"
        val orphanFile = File(imageDir, validName).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val jobId = db.importJobDao().insert(
            ImportJobEntity(
                fileName = "b".repeat(64) + ".jpg",
                mimeType = "image/jpeg",
                kind = "txt",
                method = "LOCAL",
                status = "REVIEW",
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = 100L,
            ),
        )
        db.importReviewDraftDao().upsert(
            ImportReviewDraftEntity(jobId = jobId, payloadJson = corrupt, updatedAt = 100L),
        )

        // cleanImages must abort without deleting orphanFile and without throwing to callers
        repo.cleanImages()
        assertTrue(orphanFile.exists())

        val validImage = QuestionImage(validName, 100, 100)
        assertEquals(listOf(validImage.fileName), ImportReviewCodec.extractImageFileNames(
            """{"drafts":[{"images":[{"fileName":"${validImage.fileName}"}]}]}""",
        ))
    }

    @Test
    fun observableQuestionsByBankIncludesQuestionGroupFields() = runBlocking {
        val bankId = repo.createBank("分组测试题库")
        val groupId = db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = bankId,
                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                sharedStem = "共用材料内容",
                sharedOptionsJson = JsonCodec.encodeOptions(
                    listOf(QuestionOption("A", "选项一"), QuestionOption("B", "选项二")),
                ),
                createdAt = 100L,
            ),
        )
        repo.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                type = QuestionType.MULTI,
                stem = "子题干",
                answer = "AB",
                groupId = groupId,
                groupOrder = 0,
                sourceFileName = "test.txt",
            ),
        )

        val emitted = repo.observableQuestionsByBank(bankId).first()
        assertEquals(1, emitted.size)
        assertEquals("共用材料内容", emitted.single().sharedStem)
        assertEquals(QuestionGroupType.SHARED_OPTIONS, emitted.single().groupType)
        assertEquals(2, emitted.single().sharedOptions.size)
    }

    @Test
    fun restoreBackupRejectsInvalidChapterBeforeDeletingExistingData() = runBlocking {
        val bankId = repo.createBank("原题库")
        val payload = BackupPayload(
            version = BackupCodec.CURRENT_VERSION,
            exportedAt = 100L,
            banks = listOf(QuestionBankEntity(id = 10L, name = "新题库", createdAt = 1L, updatedAt = 1L)),
            chapters = listOf(ChapterEntity(id = 1L, bankId = 10L, name = "  ", sortOrder = 0, createdAt = 1L, updatedAt = 1L)),
        )
        val encoded = BackupCodec.encode(payload)
        val result = runCatching { repo.restoreBackupJson(encoded) }
        assertTrue(result.isFailure)
        assertEquals(listOf(bankId), repo.getBanks().map { it.id })
    }

    @Test
    fun essayAutoScheduleSetsZeroFirstReviewedAtToProtectDailyQuota() = runBlocking {
        val bankId = repo.createBank("简答测试")
        val qid = repo.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                type = QuestionType.ESSAY,
                stem = "简述原理",
                answer = "参考答案",
                sourceFileName = "test.txt",
            ),
        )
        repo.commitPracticeAnswer(
            PracticeCommit(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE,
                questionId = qid,
                questionBankId = bankId,
                answer = "[自评:答对]我的回答",
                isCorrect = true,
                currentIndex = 0,
                answeredAt = 1_000_000_000L,
                roundStartedAt = 0L,
                submissionId = "essay-sub-1",
            ),
        )
        val review = db.flashcardReviewDao().get(qid)!!
        assertEquals(0L, review.firstReviewedAt)
        assertEquals(1, review.reviewCount)
    }

    @Test
    fun computeInSampleSizeAvoids4095FullDecodeAndCleansOnlyStaleStageDirs() {
        assertEquals(2, QuestionImageStore.computeInSampleSize(4095, 4095, 2048))
        assertEquals(2, QuestionImageStore.computeInSampleSize(4096, 2200, 2048))
        assertEquals(1, QuestionImageStore.computeInSampleSize(2048, 1536, 2048))

        val parent = tempFolder.newFolder("files")
        val now = 10_000_000L
        val staleBackup = File(parent, "backup-stage-old").apply {
            mkdirs()
            File(this, "a.tmp").writeText("old")
            setLastModified(now - AppContainer.STALE_STAGE_MAX_AGE_MS - 1_000L)
        }
        val staleShare = File(parent, "bank-share-stage-old").apply {
            mkdirs()
            setLastModified(now - AppContainer.STALE_STAGE_MAX_AGE_MS - 1_000L)
        }
        val freshBackup = File(parent, "backup-stage-fresh").apply {
            mkdirs()
            setLastModified(now - 60_000L)
        }
        val unrelated = File(parent, "question_images").apply {
            mkdirs()
            setLastModified(0L)
        }

        val removed = AppContainer.cleanStaleStagingDirectories(parent, nowMillis = now)
        assertEquals(2, removed)
        assertFalse(staleBackup.exists())
        assertFalse(staleShare.exists())
        assertTrue(freshBackup.exists())
        assertTrue(unrelated.exists())
    }
}
