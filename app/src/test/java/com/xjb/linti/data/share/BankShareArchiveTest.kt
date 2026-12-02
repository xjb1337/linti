package com.xjb.linti.data.share

import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BankShareArchiveTest {

    private fun createPngBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    @Test
    fun exportAndImportBankSharePreservesContentAndStripsPersonalRecords() = runBlocking {
        val tempRoot = Files.createTempDirectory("bank-share-test").toFile()
        val storeDir = File(tempRoot, "images")
        val imageStore = QuestionImageStore(storeDir)
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            LintiDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db, imageStore)
            val bankId = repo.createBank("内科复习题库", note = "期中重点", now = 1_000L)
            val ch1 = repo.createChapter(bankId, "呼吸系统", now = 1_000L)
            val ch2 = repo.createChapter(bankId, "循环系统", now = 1_000L)
            val img = imageStore.import(ByteArrayInputStream(createPngBytes()))

            val q1Id = repo.saveQuestion(
                Question(
                    bankId = bankId,
                    chapterId = ch1,
                    type = QuestionType.SINGLE,
                    stem = "带图呼吸系统题",
                    options = listOf(QuestionOption("A", "选项1"), QuestionOption("B", "选项2")),
                    answer = "A",
                    explanation = "解析1",
                    knowledgePoint = "肺功能",
                    tags = "高频",
                    sourceNumber = "1",
                    images = listOf(img),
                    createdAt = 1_000L,
                    updatedAt = 1_000L,
                ),
            )
            val q2Id = repo.saveQuestion(
                Question(
                    bankId = bankId,
                    chapterId = ch2,
                    type = QuestionType.FILL,
                    stem = "心电图正常 PR 间期为 ___ 秒",
                    answer = "0.12-0.20",
                    explanation = "解析2",
                    acceptedAnswers = listOf(listOf("0.12-0.20", "0.12～0.20")),
                    sourceNumber = "2",
                    createdAt = 1_000L,
                    updatedAt = 1_000L,
                ),
            )
            val paperId = repo.createPastPaper(
                bankId = bankId,
                year = 2025,
                name = "2025 真题卷",
                source = PastPaperSource.OFFICIAL,
                sourceNote = "完整版",
                now = 1_000L,
            )
            repo.addQuestionsToPastPaper(paperId, listOf(q1Id, q2Id))

            // Add personal records that must NOT leak into shared bank
            repo.toggleFavorite(q1Id, now = 2_000L)
            repo.saveNote(q1Id, "我的私人笔记", now = 2_000L)
            repo.recordWrong(q1Id, bankId, now = 2_000L)

            val zipBytes = ByteArrayOutputStream()
            val exported = repo.exportBankShare(bankId, zipBytes, now = 3_000L)
            assertEquals("内科复习题库", exported.bankName)
            assertEquals(2, exported.questionCount)
            assertEquals(2, exported.chapterCount)
            assertEquals(1, exported.pastPaperCount)
            assertEquals(1, exported.imageCount)

            // Import into same database: must create a new bank without overwriting original
            val imported = repo.importBankShare(ByteArrayInputStream(zipBytes.toByteArray()), now = 4_000L)
            assertEquals("内科复习题库（分享）", imported.bankName)
            assertEquals(2, imported.questionCount)
            assertEquals(2, imported.chapterCount)
            assertEquals(1, imported.pastPaperCount)
            assertEquals(1, imported.imageCount)
            assertEquals(2, repo.getBanks().size)

            val importedQuestions = repo.getQuestions(imported.bankId)
            assertEquals(2, importedQuestions.size)
            assertEquals(listOf(img), importedQuestions[0].images)
            assertEquals(listOf(listOf("0.12-0.20", "0.12～0.20")), importedQuestions[1].acceptedAnswers)
            assertEquals(listOf("呼吸系统", "循环系统"), repo.getChapters(imported.bankId).map { it.name })
            val importedPapers = repo.getPastPapers(imported.bankId)
            assertEquals(1, importedPapers.size)
            assertEquals(2, repo.getPastPaperQuestions(importedPapers.single().id).size)

            // Verify personal data was stripped
            assertFalse(repo.isFavorite(importedQuestions[0].id))
            assertNull(repo.getNote(importedQuestions[0].id))
            assertTrue(repo.getPendingWrongRows(bankId = imported.bankId).isEmpty())
        } finally {
            db.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun stageRejectsPathTraversalAndNonShareZip() {
        val tempRoot = Files.createTempDirectory("bank-share-sec").toFile()
        try {
            val badZip = ByteArrayOutputStream()
            ZipOutputStream(badZip).use { zip ->
                zip.putNextEntry(ZipEntry("../evil.txt"))
                zip.write("boom".toByteArray())
                zip.closeEntry()
            }
            try {
                BankShareArchive.stage(ByteArrayInputStream(badZip.toByteArray()), tempRoot)
                fail("Should reject path traversal")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("路径"))
            }

            val backupZip = ByteArrayOutputStream()
            ZipOutputStream(backupZip).use { zip ->
                zip.putNextEntry(ZipEntry("backup.json"))
                zip.write("{}".toByteArray())
                zip.closeEntry()
            }
            try {
                BankShareArchive.stage(ByteArrayInputStream(backupZip.toByteArray()), tempRoot)
                fail("Should reject full backup zip in share importer")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message.orEmpty().contains("分享包"))
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
