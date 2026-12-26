package com.xjb.linti.data.backup

import android.graphics.BitmapFactory
import com.xjb.linti.data.db.ExamDraftCodec
import com.xjb.linti.data.db.ExamPaperCodec
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.QuestionImage
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.StringReader
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Returns every image needed by the database payload, including exam papers and import drafts. */
fun backupImageReferences(payload: BackupPayload): Map<String, QuestionImage> {
    val result = linkedMapOf<String, QuestionImage>()
    fun add(image: QuestionImage) {
        require(
            QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                image.width in 1..QuestionImageStore.MAX_EDGE &&
                image.height in 1..QuestionImageStore.MAX_EDGE,
        ) { "备份图片引用无效" }
        val previous = result.putIfAbsent(image.fileName, image)
        require(previous == null || previous == image) { "备份图片尺寸不一致" }
    }
    payload.questionImages.forEach { add(QuestionImage(it.fileName, it.width, it.height)) }
    payload.importReviewDrafts.forEach { review -> review.snapshot.drafts.forEach { draft -> draft.images.forEach(::add) } }
    val chunks = payload.examPaperChunks.groupBy { it.sessionId }
    payload.examPapers.forEach { paper ->
        ExamPaperCodec.decode(paper, chunks[paper.sessionId].orEmpty()).forEach { question -> question.images.forEach(::add) }
    }
    ExamDraftCodec.validateBackup(
        drafts = payload.examDrafts,
        chunks = payload.examDraftChunks,
        bankIds = payload.banks.map { it.id }.toSet(),
    ).forEach { draft ->
        draft.questions.forEach { question -> question.images.forEach(::add) }
    }
    return result
}

object BackupArchive {
    const val MAX_IMAGE_BYTES = 30 * 1024 * 1024
    const val MAX_JSON_BYTES = 64 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 256L * 1024 * 1024
    const val MAX_ENTRIES = 10000

    data class Staged(val directory: File, val payload: BackupPayload, val images: Map<String, QuestionImage>)

    fun write(output: OutputStream, json: String, store: QuestionImageStore) {
        write(output, BackupCodec.decode(json), json, store)
    }

    fun write(output: OutputStream, payload: BackupPayload, store: QuestionImageStore) {
        writeChecked(output, payload, store) { writer ->
            BackupCodec.write(payload, writer)
        }
    }

    fun write(output: OutputStream, payload: BackupPayload, json: String, store: QuestionImageStore) {
        writeChecked(output, payload, store) { writer ->
            val buffer = CharArray(8192)
            StringReader(json).use { reader ->
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    writer.write(buffer, 0, count)
                }
            }
        }
    }

    private fun writeChecked(
        output: OutputStream,
        payload: BackupPayload,
        store: QuestionImageStore,
        writeJson: (Writer) -> Unit,
    ) {
        BackupCodec.validateRecordLimits(payload)
        val refs = backupImageReferences(payload)
        require(refs.size + 1 <= MAX_ENTRIES) { "备份内容过大" }
        var imageBytes = 0L
        refs.forEach { (name, image) ->
            val file = File(store.directory, name)
            verifyImage(file, image)
            imageBytes += file.length()
            require(imageBytes <= MAX_TOTAL_BYTES) { "备份内容过大" }
        }
        val jsonLimit = minOf(MAX_JSON_BYTES.toLong(), MAX_TOTAL_BYTES - imageBytes)
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            val limited = SizeLimitedOutputStream(zip, jsonLimit)
            val writer = OutputStreamWriter(limited, Charsets.UTF_8)
            writeJson(writer)
            writer.flush()
            zip.closeEntry()
            refs.forEach { (name, image) ->
                val file = File(store.directory, name)
                zip.putNextEntry(ZipEntry("images/$name"))
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun stage(input: InputStream, parent: File): Staged {
        parent.mkdirs()
        val directory = java.nio.file.Files.createTempDirectory(parent.toPath(), "backup-stage-").toFile()
        try {
            var total = 0L
            val names = mutableSetOf<String>()
            var backupFile: File? = null
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(names.size < MAX_ENTRIES && names.add(entry.name)) { "备份条目重复或过多" }
                    val name = entry.name
                    require(!name.startsWith('/') && !name.contains('\\') && name.split('/').none { it == ".." || it == "." }) { "备份路径无效" }
                    if (entry.isDirectory) {
                        require(name == "images/" && zip.read() == -1) { "备份目录无效" }
                        zip.closeEntry()
                        continue
                    }
                    require(name == "backup.json" || (name.startsWith("images/") && QuestionImageStore.FILE_NAME.matches(name.removePrefix("images/")))) { "备份条目无效" }
                    val limit = if (name == "backup.json") MAX_JSON_BYTES else MAX_IMAGE_BYTES
                    val target = if (name == "backup.json") {
                        File(directory, "backup.json").also { backupFile = it }
                    } else {
                        File(directory, name.removePrefix("images/"))
                    }
                    var size = 0L
                    target.outputStream().use { out ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            size += n; total += n
                            require(size <= limit && total <= MAX_TOTAL_BYTES) { "备份条目过大" }
                            out.write(buffer, 0, n)
                        }
                    }
                    zip.closeEntry()
                }
            }
            val jsonFile = requireNotNull(backupFile) { "备份缺少 backup.json" }
            val payload = BackupCodec.decodeArchive(jsonFile)
            require(payload.version >= BackupCodec.FIRST_ZIP_VERSION) { "ZIP 备份版本无效" }
            val refs = backupImageReferences(payload)
            val actual = names.filter { it.startsWith("images/") && it != "images/" }.map { it.removePrefix("images/") }.toSet()
            require(actual == refs.keys) { "备份图片缺失或多余" }
            refs.forEach { (name, image) -> verifyImage(File(directory, name), image) }
            jsonFile.delete()
            return Staged(directory, payload, refs)
        } catch (error: Throwable) {
            directory.deleteRecursively()
            throw error
        }
    }

    private class SizeLimitedOutputStream(
        private val delegate: OutputStream,
        private val limit: Long,
    ) : OutputStream() {
        private var count = 0L

        override fun write(value: Int) {
            ensureRoom(1)
            delegate.write(value)
            count++
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            ensureRoom(length.toLong())
            delegate.write(buffer, offset, length)
            count += length
        }

        private fun ensureRoom(length: Long) {
            require(length >= 0 && count <= limit - length) { "备份内容过大" }
        }
    }

    private fun verifyImageSha256(file: File, image: QuestionImage) {
        require(file.isFile && file.length() in 1..MAX_IMAGE_BYTES.toLong()) { "备份图片缺失或过大" }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        java.security.DigestInputStream(file.inputStream().buffered(), digest).use { input ->
            while (input.read(buffer) >= 0) {
                // streaming hash calculation
            }
        }
        val actual = QuestionImageStore.sha256Hex(digest)
        require(actual == image.fileName.substringBefore('.')) { "备份图片校验失败" }
    }

    /** 导出前轻量校验：仅流式计算 SHA-256 并检查大小上限，不整图读入内存或重复解码 Bitmap。 */
    fun verifyImageForExport(file: File, image: QuestionImage) {
        verifyImageSha256(file, image)
    }

    /** 流式校验 SHA-256 并仅解码一次图片边界尺寸与 MIME 类型，避免整图读入内存与重复解码。 */
    fun verifyImage(file: File, image: QuestionImage) {
        verifyImageSha256(file, image)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val expectedMime = if (image.fileName.endsWith(".png")) "image/png" else "image/jpeg"
        require(bounds.outWidth == image.width && bounds.outHeight == image.height && bounds.outMimeType == expectedMime) { "备份图片尺寸或格式无效" }
    }
}
