package com.xjb.linti.data.db

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 合成大校对草稿压力测试：只测量本地 Room/SQLite 行读写、备份恢复与图片清理，
 * 记录实际 UTF-8 字节数和耗时；Robolectric 结果不代表最低端真机结论。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportReviewLargeDraftStressTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class Metric(
        val label: String,
        val targetBytes: Int,
        val actualBytes: Int,
        val writeMs: Long,
        val reopenMs: Long,
        val editMs: Long,
        val backupMs: Long,
        val backupBytes: Int,
        val restoreMs: Long,
        val deleteMs: Long,
        val peakUsedBytes: Long,
    )

    private fun graphic(): ByteArray {
        val bitmap = Bitmap.createBitmap(24, 18, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        val output = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        bitmap.recycle()
        return output.toByteArray()
    }

    private fun usedMemory(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    private fun buildSnapshot(targetBytes: Int, image: QuestionImage): ImportReviewSnapshot {
        val filler = "中文题干🙂长文本、共享材料与解析。".repeat(1)
        val base = ImportReviewSnapshot(
            fileName = "大草稿.pdf",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    explanation = "",
                    sourceFileName = "大草稿.pdf",
                    images = listOf(image),
                    draftGroupKey = "g1",
                    groupType = QuestionGroupType.SHARED_STEM,
                    sharedStem = "共用材料",
                    groupOrder = 0,
                ),
            ),
            warnings = listOf("提示"),
            failedCount = 0,
            targetBankId = null,
            newBankName = "大草稿题库",
        )
        val baseBytes = ImportReviewCodec.encode(base).toByteArray(Charsets.UTF_8).size
        val rounds = ((targetBytes - baseBytes).coerceAtLeast(0) / filler.toByteArray(Charsets.UTF_8).size) + 1
        val text = filler.repeat(rounds)
        return base.copy(
            drafts = listOf(
                base.drafts.single().copy(
                    stem = text.take(text.length / 2),
                    explanation = text,
                    sharedStem = "共享材料：$text",
                ),
            ),
        )
    }

    private fun runSize(targetBytes: Int): Metric {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val root = temporary.newFolder("stress-${targetBytes}")
        val sourceDir = File(root, "source-images").apply { mkdirs() }
        val sourceStore = QuestionImageStore(sourceDir)
        val image = sourceStore.import(ByteArrayInputStream(graphic()))
        sourceStore.release(image)
        val sourceDbFile = File(root, "source.db")
        var db = Room.databaseBuilder(context, LintiDatabase::class.java, sourceDbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        var repo = LintiRepository(db, sourceStore)
        val snapshot = buildSnapshot(targetBytes, image)
        val encodedJson = ImportReviewCodec.encode(snapshot)
        val actualBytes = encodedJson.toByteArray(Charsets.UTF_8).size
        val job = ImportJob(
            fileName = snapshot.fileName,
            mimeType = "application/pdf",
            kind = DocumentKind.PDF.storageValue,
            method = ImportMethod.AI_ONLY,
            status = ImportStatus.REVIEW,
            recognizedCount = 1,
            confirmedCount = 1,
            pendingCount = 0,
            failedCount = 0,
            createdAt = 1L,
            warnings = snapshot.warnings,
        )
        var peak = usedMemory()
        val writeStart = System.nanoTime()
        val jobId = runBlocking { repo.insertImportReview(job, snapshot) }
        val writeMs = (System.nanoTime() - writeStart) / 1_000_000
        peak = maxOf(peak, usedMemory())
        db.close()

        val reopenStart = System.nanoTime()
        db = Room.databaseBuilder(context, LintiDatabase::class.java, sourceDbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db, sourceStore)
        val restored = runBlocking { repo.lookupImportReviewDraft(jobId) }
        val reopenMs = (System.nanoTime() - reopenStart) / 1_000_000
        assertTrue("读取大草稿失败：$targetBytes", restored is ImportReviewDraftLookup.Available)
        val reopened = (restored as ImportReviewDraftLookup.Available).snapshot
        assertEquals(snapshot.drafts.size, reopened.drafts.size)
        assertEquals(snapshot.drafts.single().stem, reopened.drafts.single().stem)
        assertEquals(snapshot.drafts.single().explanation, reopened.drafts.single().explanation)
        assertEquals(image, reopened.drafts.single().images.single())
        peak = maxOf(peak, usedMemory())

        val edited = reopened.copy(
            drafts = listOf(reopened.drafts.single().copy(stem = reopened.drafts.single().stem + "（编辑）")),
        )
        val editStart = System.nanoTime()
        runBlocking {
            repo.saveImportReviewDraft(jobId, edited)
            repo.cleanImages()
        }
        val editMs = (System.nanoTime() - editStart) / 1_000_000
        val afterEdit = runBlocking { repo.lookupImportReviewDraft(jobId) }
        assertTrue(afterEdit is ImportReviewDraftLookup.Available)
        assertEquals(
            edited.drafts.single().stem,
            (afterEdit as ImportReviewDraftLookup.Available).snapshot.drafts.single().stem,
        )
        assertTrue("cleanImages 误删草稿图片", File(sourceDir, image.fileName).exists())
        peak = maxOf(peak, usedMemory())

        val backupOut = ByteArrayOutputStream()
        val backupStart = System.nanoTime()
        runBlocking { repo.exportBackup(backupOut) }
        val backupMs = (System.nanoTime() - backupStart) / 1_000_000
        val backupBytes = backupOut.size()
        peak = maxOf(peak, usedMemory())

        val targetDir = File(root, "target-images").apply { mkdirs() }
        val targetStore = QuestionImageStore(targetDir)
        val targetDb = Room.databaseBuilder(context, LintiDatabase::class.java, File(root, "target.db").absolutePath)
            .allowMainThreadQueries()
            .build()
        val targetRepo = LintiRepository(targetDb, targetStore)
        val restoreStart = System.nanoTime()
        runBlocking { targetRepo.restoreBackup(ByteArrayInputStream(backupOut.toByteArray())) }
        val restoreMs = (System.nanoTime() - restoreStart) / 1_000_000
        peak = maxOf(peak, usedMemory())
        val restoredLookup = runBlocking { targetRepo.lookupImportReviewDraft(jobId) }
        assertTrue(restoredLookup is ImportReviewDraftLookup.Available)
        val restoredSnapshot = (restoredLookup as ImportReviewDraftLookup.Available).snapshot
        assertEquals(edited.drafts.single().stem, restoredSnapshot.drafts.single().stem)
        assertEquals(image.fileName, restoredSnapshot.drafts.single().images.single().fileName)
        assertTrue(File(targetDir, image.fileName).exists())
        targetDb.close()

        val deleteStart = System.nanoTime()
        val deleted = runBlocking {
            val snapshotBeforeDelete = repo.deletePendingImportReview(jobId)
            snapshotBeforeDelete
        }
        val deleteMs = (System.nanoTime() - deleteStart) / 1_000_000
        assertEquals(edited.drafts.single().stem, deleted?.drafts?.single()?.stem)
        assertEquals(ImportReviewDraftLookup.Missing, runBlocking { repo.lookupImportReviewDraft(jobId) })
        assertTrue("删除草稿后图片应可清理", !File(sourceDir, image.fileName).exists())
        db.close()

        return Metric(
            label = "${targetBytes / 1024} KiB",
            targetBytes = targetBytes,
            actualBytes = actualBytes,
            writeMs = writeMs,
            reopenMs = reopenMs,
            editMs = editMs,
            backupMs = backupMs,
            backupBytes = backupBytes,
            restoreMs = restoreMs,
            deleteMs = deleteMs,
            peakUsedBytes = peak,
        )
    }

    @Test
    fun `stress test large review drafts across sizes`() {
        val sizes = listOf(
            128 * 1024,
            512 * 1024,
            1024 * 1024,
            2 * 1024 * 1024,
            4 * 1024 * 1024,
            8 * 1024 * 1024,
        )
        val metrics = sizes.map(::runSize)
        metrics.forEach { metric ->
            println(
                "[large-draft] label=${metric.label} target=${metric.targetBytes} actualUtf8=${metric.actualBytes} " +
                    "writeMs=${metric.writeMs} reopenMs=${metric.reopenMs} editMs=${metric.editMs} " +
                    "backupMs=${metric.backupMs} backupBytes=${metric.backupBytes} restoreMs=${metric.restoreMs} " +
                    "deleteMs=${metric.deleteMs} peakUsedBytes=${metric.peakUsedBytes} " +
                    "maxHeapBytes=${Runtime.getRuntime().maxMemory()}",
            )
        }
        assertEquals(sizes.size, metrics.size)
        assertTrue(metrics.all { it.actualBytes >= it.targetBytes / 2 })
    }
}
