package com.xjb.linti.data.backup

import android.app.Application
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.LintiRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 合成备份内存压测：仅使用临时目录与内存数据库，记录编码/归档/暂存/恢复读取的峰值与耗时；
 * Robolectric JVM 的堆上限与真机不同，结果只用于同机前后对比。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class BackupMemoryStressTest {
    @get:Rule val temporary = TemporaryFolder()

    private class CountingOutputStream : OutputStream() {
        var count = 0L
            private set

        override fun write(value: Int) {
            count++
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            count += length
        }
    }

    private data class PhaseResult<T>(val value: T, val elapsedMs: Long, val peakUsedBytes: Long)

    private fun usedMemory(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

    private fun threadAllocatedBytes(): Long {
        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean")
            .invoke(null)
        return Class.forName("com.sun.management.ThreadMXBean")
            .getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
            .invoke(bean, Thread.currentThread().id) as Long
    }

    private fun <T> measured(block: () -> T): PhaseResult<T> {
        System.gc()
        val peak = AtomicLong(usedMemory())
        val running = AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                peak.accumulateAndGet(usedMemory()) { left, right -> maxOf(left, right) }
                try {
                    Thread.sleep(2)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val start = System.nanoTime()
        val value = try {
            block()
        } finally {
            running.set(false)
            sampler.interrupt()
            sampler.join(1_000)
        }
        return PhaseResult(value, (System.nanoTime() - start) / 1_000_000, peak.get())
    }

    private fun payload(count: Int, stem: String = "第 %d 题 中文题干 🙂"): BackupPayload {
        val questions = (1..count).map { index ->
            QuestionEntity(
                id = index.toLong(),
                bankId = 1L,
                sourceNumber = index.toString(),
                type = "SINGLE",
                stem = stem.format(index),
                optionsJson = """[{"label":"A","text":"选项甲"},{"label":"B","text":"选项乙"},{"label":"C","text":"选项丙"},{"label":"D","text":"选项丁"}]""",
                answer = "A",
                explanation = "解析 $index 中文解析内容",
                sourceFileName = "stress.pdf",
                createdAt = 1L,
                updatedAt = 1L,
            )
        }
        return BackupPayload(
            exportedAt = 1L,
            banks = listOf(QuestionBankEntity(id = 1L, name = "内存压测题库", createdAt = 1L, updatedAt = 1L)),
            questions = questions,
        )
    }

    private fun directoryBytes(dir: File): Long = dir.walkTopDown()
        .filter { it.isFile }
        .sumOf { it.length() }

    private fun assertRecordLimitRejected(
        json: String,
        limits: BackupRecordLimits,
        expectedMessage: String,
    ) {
        val textError = runCatching { BackupCodec.decode(json, limits) }.exceptionOrNull()
        assertTrue("文本读取未拒绝：$textError", textError is IllegalArgumentException)
        assertTrue(textError.orEmptyMessage().contains(expectedMessage))

        val file = temporary.newFile().apply { writeText(json) }
        val archiveError = runCatching { BackupCodec.decodeArchive(file, limits) }.exceptionOrNull()
        assertTrue("归档读取未拒绝：$archiveError", archiveError is IllegalArgumentException)
        assertTrue(archiveError.orEmptyMessage().contains(expectedMessage))
    }

    private fun Throwable?.orEmptyMessage(): String = this?.message.orEmpty()

    @Test
    fun `measure synthetic backup encode write and stage across question counts`() {
        val store = QuestionImageStore(temporary.newFolder("memory-image-store"))
        val stageParent = temporary.newFolder("memory-stage-parent")
        listOf(10_000, 50_000, 100_000).forEach { count ->
            val payload = payload(count)
            val encoded = measured { BackupCodec.encode(payload) }
            val json = encoded.value
            val jsonBytes = json.toByteArray(Charsets.UTF_8).size

            val sink = CountingOutputStream()
            val written = measured { BackupArchive.write(sink, payload, json, store) }
            val zipFile = File(temporary.root, "memory-$count.zip")
            zipFile.outputStream().use { BackupArchive.write(it, payload, json, store) }

            val staged = measured { BackupArchive.stage(zipFile.inputStream(), stageParent) }
            assertEquals(count, staged.value.payload.questions.size)
            val tempBytes = directoryBytes(staged.value.directory) + zipFile.length()
            staged.value.directory.deleteRecursively()
            zipFile.delete()

            println(
                "[backup-memory] questions=$count jsonUtf8Bytes=$jsonBytes encodeMs=${encoded.elapsedMs} " +
                    "encodePeak=${encoded.peakUsedBytes} writeMs=${written.elapsedMs} writePeak=${written.peakUsedBytes} " +
                    "zipBytes=${sink.count} stageMs=${staged.elapsedMs} stagePeak=${staged.peakUsedBytes} " +
                    "tempBytes=$tempBytes maxHeapBytes=${Runtime.getRuntime().maxMemory()}",
            )
        }
    }

    @Test
    fun `repository export measures snapshot lock wait and export peak for 10000 questions`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val store = QuestionImageStore(temporary.newFolder("repo-image-store"))
        val repo = LintiRepository(db, store)
        val exportFile = File(temporary.root, "repo-export.zip")
        try {
            db.questionBankDao().insert(QuestionBankEntity(id = 1L, name = "数据库压测题库", createdAt = 1L, updatedAt = 1L))
            payload(10_000).questions.chunked(500).forEach { db.questionDao().insertAll(it) }

            val peak = AtomicLong(usedMemory())
            val running = AtomicBoolean(true)
            val sampler = Thread {
                while (running.get()) {
                    peak.accumulateAndGet(usedMemory()) { left, right -> maxOf(left, right) }
                    try {
                        Thread.sleep(2)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            val start = System.nanoTime()
            val export = async(start = CoroutineStart.UNDISPATCHED) {
                exportFile.outputStream().use { repo.exportBackup(it, now = 1L) }
            }
            val lockStart = System.nanoTime()
            val probeCount = async(Dispatchers.Default) {
                db.withTransaction { db.questionBankDao().count() }
            }.await()
            val lockWaitMs = (System.nanoTime() - lockStart) / 1_000_000
            export.await()
            val totalMs = (System.nanoTime() - start) / 1_000_000
            running.set(false)
            sampler.interrupt()
            sampler.join(1_000)

            val staged = BackupArchive.stage(exportFile.inputStream(), temporary.newFolder("repo-stage"))
            assertEquals(10_000, staged.payload.questions.size)
            assertEquals(1, probeCount)
            staged.directory.deleteRecursively()
            println(
                "[backup-memory] repoQuestions=10000 exportMs=$totalMs dbLockWaitMs=$lockWaitMs " +
                    "peakUsedBytes=${peak.get()} zipBytes=${exportFile.length()} " +
                    "maxHeapBytes=${Runtime.getRuntime().maxMemory()}",
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `archive write streams utf8 without allocating a full byte copy`() {
        val payload = BackupPayload(
            exportedAt = 1L,
            banks = listOf(QuestionBankEntity(id = 1L, name = "流式写入题库", createdAt = 1L, updatedAt = 1L)),
            questions = listOf(
                payload(1).questions.single().copy(stem = "中".repeat(8_000_000)),
            ),
        )
        val json = BackupCodec.encode(payload)
        val jsonUtf8Bytes = json.toByteArray(Charsets.UTF_8).size
        val store = QuestionImageStore(temporary.newFolder("stream-write-images"))
        val before = threadAllocatedBytes()
        val sink = CountingOutputStream()
        BackupArchive.write(sink, payload, json, store)
        val allocated = threadAllocatedBytes() - before

        assertTrue(sink.count > 0)
        assertTrue(
            "归档写入应流式编码 UTF-8，实际分配 $allocated 字节，JSON 为 $jsonUtf8Bytes 字节",
            allocated < jsonUtf8Bytes / 2L,
        )
    }

    @Test
    fun `archive write aborts oversized json while streaming without full byte allocation`() {
        val payload = payload(1)
        val json = "x".repeat(BackupArchive.MAX_JSON_BYTES + 1_024)
        val store = QuestionImageStore(temporary.newFolder("oversized-write-images"))
        val before = threadAllocatedBytes()
        val error = runCatching {
            BackupArchive.write(CountingOutputStream(), payload, json, store)
        }.exceptionOrNull()
        val allocated = threadAllocatedBytes() - before

        assertTrue("超限 JSON 必须被拒绝，实际为 $error", error is IllegalArgumentException)
        assertTrue(error!!.message.orEmpty().contains("备份内容过大"))
        assertTrue(
            "超限 JSON 应在流式计数时中止，实际分配 $allocated 字节",
            allocated < 8L * 1024 * 1024,
        )
    }

    @Test
    fun `streaming payload writer enforces the utf8 limit without materializing the document`() {
        val payload = BackupPayload(
            exportedAt = 1L,
            banks = listOf(QuestionBankEntity(id = 1L, name = "流式超限题库", createdAt = 1L, updatedAt = 1L)),
            questions = listOf(payload(1).questions.single().copy(stem = "中".repeat(22 * 1024 * 1024))),
        )
        val store = QuestionImageStore(temporary.newFolder("stream-oversized-images"))
        val before = threadAllocatedBytes()
        val error = runCatching {
            BackupArchive.write(CountingOutputStream(), payload, store)
        }.exceptionOrNull()
        val allocated = threadAllocatedBytes() - before

        assertTrue("超限流式编码必须被拒绝，实际为 $error", error is IllegalArgumentException)
        assertTrue(error!!.message.orEmpty().contains("备份内容过大"))
        assertTrue("流式编码不应复制整份 JSON，实际分配 $allocated 字节", allocated < 8L * 1024 * 1024)
    }

    @Test
    fun `stage removes the decoded backup json and retains only verified image files`() {
        val payload = payload(20)
        val store = QuestionImageStore(temporary.newFolder("stage-retention-images"))
        val zip = ByteArrayOutputStream()
        BackupArchive.write(zip, payload, store)
        val parent = temporary.newFolder("stage-retention")

        val staged = BackupArchive.stage(zip.toByteArray().inputStream(), parent)

        assertEquals(20, staged.payload.questions.size)
        assertTrue(staged.directory.isDirectory)
        assertTrue(!File(staged.directory, "backup.json").exists())
    }

    @Test
    fun archiveRejectsInvalidUtf8AndTrailingDataAndCleansStage() {
        val parent = temporary.newFolder("bad-json")
        val json = BackupCodec.encode(payload(1))
        val invalid = json.toByteArray().apply { this[indexOfFirst { it < 0 }] = 0xff.toByte() }
        for (bytes in listOf(invalid, (json + "{}").toByteArray())) {
            val zip = ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(zip).use {
                it.putNextEntry(java.util.zip.ZipEntry("backup.json"))
                it.write(bytes)
            }
            val result = runCatching { BackupArchive.stage(zip.toByteArray().inputStream(), parent) }
            assertTrue(result.exceptionOrNull() is Exception)
            assertTrue(parent.listFiles()!!.isEmpty())
        }
    }

    @Test
    fun archiveAcceptsVersionLastAndPreservesLongIds() {
        val store = QuestionImageStore(temporary.newFolder("reordered"))
        for (version in BackupCodec.FIRST_ZIP_VERSION..BackupCodec.CURRENT_VERSION) {
            val source = payload(1).copy(version = version, exportedAt = Long.MAX_VALUE)
            val json = BackupCodec.encode(source)
            val reordered = "{" + json.substringAfter(',').dropLast(1) + ""","version":$version}"""
            val output = ByteArrayOutputStream()
            BackupArchive.write(output, source, reordered, store)
            val staged = BackupArchive.stage(output.toByteArray().inputStream(), temporary.root)
            assertEquals(BackupCodec.decode(json), staged.payload)
        }
    }

    @Test
    fun exportRejectsInvalidImageEvenWhenHashMatches() {
        val store = QuestionImageStore(temporary.newFolder("bad-image"))
        val bytes = byteArrayOf(1, 2, 3)
        val name = QuestionImageStore.sha256(bytes) + ".png"
        File(store.directory, name).writeBytes(bytes)
        val image = com.xjb.linti.data.db.QuestionImageEntity(1L, 0, name, 10, 10)
        val source = payload(1).copy(questionImages = listOf(image))
        val output = ByteArrayOutputStream()
        val error = runCatching { BackupArchive.write(output, source, store) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(0, output.size())
    }

    @Test
    fun archiveRejectsOutOfRangeIntegers() {
        val store = QuestionImageStore(temporary.newFolder("overflow"))
        val source = payload(1)
        val json = BackupCodec.encode(source)
        for (key in listOf("exportedAt", "id")) {
            val invalid = json.replaceFirst(""""$key":1""", """"$key":9223372036854775808""")
            val zip = ByteArrayOutputStream()
            BackupArchive.write(zip, source, invalid, store)
            val error = runCatching { BackupArchive.stage(zip.toByteArray().inputStream(), temporary.root) }.exceptionOrNull()
            assertTrue(key, error is IllegalArgumentException)
        }
    }

    @Test
    fun archiveRejectsNonemptyDirectoryEntries() {
        val zip = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(zip).use {
            it.putNextEntry(java.util.zip.ZipEntry("images/"))
            it.write(42)
            it.putNextEntry(java.util.zip.ZipEntry("backup.json"))
            it.write(BackupCodec.encode(payload(1)).toByteArray())
        }
        val parent = temporary.newFolder("bad-directory")
        val error = runCatching { BackupArchive.stage(zip.toByteArray().inputStream(), parent) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(parent.listFiles()!!.isEmpty())
    }

    @Test
    fun archiveReaderRejectsDeeplyNestedIgnoredFieldBeforeVersion() {
        val source = payload(1).copy(version = BackupCodec.FIRST_ZIP_VERSION)
        val encoded = BackupCodec.encode(source)
        val nested = "[".repeat(65) + "0" + "]".repeat(65)
        val json = """{"future":$nested,""" + encoded.drop(1)
        val file = temporary.newFile("deep-before-version.json").apply { writeText(json) }

        val error = runCatching { BackupCodec.decodeArchive(file) }.exceptionOrNull()

        assertTrue("深层忽略字段应被拒绝，实际为 $error", error is IllegalArgumentException)
        assertTrue(error.orEmptyMessage().contains("嵌套"))
    }

    @Test
    fun archiveReaderAcceptsOrdinaryNestedIgnoredFieldBeforeVersion() {
        val source = payload(1).copy(version = BackupCodec.FIRST_ZIP_VERSION)
        val encoded = BackupCodec.encode(source)
        val json = """{"future":{"nested":[{"ok":true}]},""" + encoded.drop(1)
        val file = temporary.newFile("bounded-before-version.json").apply { writeText(json) }

        val decoded = BackupCodec.decodeArchive(file)

        assertEquals(source.version, decoded.version)
        assertEquals(1, decoded.questions.size)
        assertEquals(source.questions.single().stem, decoded.questions.single().stem)
    }

    @Test
    fun decodedRecordCapRejectsOversizedSectionInBothReaders() {
        val json = BackupCodec.encode(
            BackupPayload(
                version = BackupCodec.FIRST_ZIP_VERSION,
                exportedAt = 1L,
                banks = listOf(
                    QuestionBankEntity(1L, "题库一", 1L, 1L),
                    QuestionBankEntity(2L, "题库二", 1L, 1L),
                    QuestionBankEntity(3L, "题库三", 1L, 1L),
                ),
            ),
        )

        assertRecordLimitRejected(
            json = json,
            limits = BackupRecordLimits(perSection = 2, total = 10),
            expectedMessage = "banks",
        )
    }

    @Test
    fun decodedRecordCapRejectsOversizedTotalAcrossSectionsInBothReaders() {
        val json = BackupCodec.encode(
            BackupPayload(
                version = BackupCodec.FIRST_ZIP_VERSION,
                exportedAt = 1L,
                banks = listOf(
                    QuestionBankEntity(1L, "题库一", 1L, 1L),
                    QuestionBankEntity(2L, "题库二", 1L, 1L),
                ),
                chapters = listOf(
                    ChapterEntity(1L, 1L, "章节一", 0, 1L, 1L),
                    ChapterEntity(2L, 1L, "章节二", 1, 1L, 1L),
                ),
            ),
        )

        assertRecordLimitRejected(
            json = json,
            limits = BackupRecordLimits(perSection = 10, total = 3),
            expectedMessage = "总数量",
        )
    }

    @Test
    fun exportAppliesTheSameRecordCapsAsRestore() {
        val base = payload(1)
        val question = base.questions.single()
        val oversized = base.copy(
            questions = List(BackupRecordLimits.DEFAULT.perSection + 1) { question },
        )

        val error = runCatching { BackupCodec.encode(oversized) }.exceptionOrNull()

        assertTrue("超限备份不应导出为无法恢复的文件，实际为 $error", error is IllegalArgumentException)
        assertTrue(error.orEmptyMessage().contains("questions"))
    }

    @Test
    fun archiveRejectsRecordCapBeforeWritingOutputForEveryOverload() {
        val base = payload(1)
        val question = base.questions.single()
        val oversized = base.copy(
            questions = List(BackupRecordLimits.DEFAULT.perSection + 1) { question },
        )
        val store = QuestionImageStore(temporary.newFolder("record-cap-output"))
        val overloads: List<Pair<String, (ByteArrayOutputStream) -> Unit>> = listOf(
            "payload" to { output -> BackupArchive.write(output, oversized, store) },
            "pre-serialized" to { output -> BackupArchive.write(output, oversized, "{}", store) },
        )

        overloads.forEach { (name, write) ->
            val output = ByteArrayOutputStream()
            val error = runCatching { write(output) }.exceptionOrNull()
            assertTrue("$name 超限归档必须拒绝，实际为 $error", error is IllegalArgumentException)
            assertEquals("$name 超限时不得写出半截 ZIP", 0, output.size())
        }
    }
}
