package com.xjb.linti.data.images

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.xjb.linti.domain.QuestionImage
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

internal class QuestionImageStoreHooks(
    val afterCleanupReferencesRead: suspend () -> Unit = {},
    val beforeCoordinatorWait: suspend () -> Unit = {},
    val beforeImportPublish: () -> Unit = {},
    val afterStagedImagesInstalled: suspend () -> Unit = {},
    val beforeRollback: () -> Unit = {},
    val beforeRollbackFileOperation: (File) -> Unit = {},
    val afterStagedTransactionReturned: suspend () -> Unit = {},
    val afterStagedTransactionCommitted: suspend () -> Unit = {},
    val afterBackupPayloadRead: suspend () -> Unit = {},
)

/** Content-addressed, normalized files shared by questions and immutable exam snapshots. */
class QuestionImageStore internal constructor(
    val directory: File,
    internal val hooks: QuestionImageStoreHooks,
) {
    constructor(directory: File) : this(directory, QuestionImageStoreHooks())

    private val held = mutableMapOf<String, Int>()
    @Synchronized fun retain(image: QuestionImage) { held[image.fileName] = (held[image.fileName] ?: 0) + 1 }
    @Synchronized fun release(image: QuestionImage) {
        val count = held[image.fileName] ?: return
        if (count <= 1) held.remove(image.fileName) else held[image.fileName] = count - 1
    }
    @Synchronized fun retainedNames(): Set<String> = held.keys.toSet()

    internal suspend fun <T> withDirectoryLock(block: suspend () -> T): T {
        hooks.beforeCoordinatorWait()
        return directoryMutex().withLock { block() }
    }

    private fun directoryMutex(): Mutex {
        val key = runCatching { directory.canonicalPath }.getOrElse { directory.absolutePath }
        return directoryMutexes.computeIfAbsent(key) { Mutex() }
    }

    internal fun isDirectoryLocked(): Boolean = directoryMutex().isLocked

    companion object {
        private val directoryMutexes = ConcurrentHashMap<String, Mutex>()
        const val MAX_IMAGES = 4
        const val MAX_EDGE = 2048
        const val MAX_INPUT_BYTES = 30 * 1024 * 1024
        val FILE_NAME = Regex("[0-9a-f]{64}\\.(jpg|png)")
        const val MAX_IMAGE_BYTES_DECODE_PIXELS = 12_000_000L
        fun sha256Hex(digest: MessageDigest): String =
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        fun sha256(bytes: ByteArray): String =
            sha256Hex(MessageDigest.getInstance("SHA-256").apply { update(bytes) })

        /**
         * 计算解码降采样倍数：防止 4095x4095 等临界尺寸以 sample=1 分配 ~64MB 位图，
         * 同时对 <= 3072px 的常规图片保持足够清晰度后再精确缩放至 MAX_EDGE。
         */
        fun computeInSampleSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Int {
            var sample = 1
            val edgeLimit = (maxEdge * 3) / 2
            while (max(width, height) / sample > edgeLimit ||
                (width.toLong() / sample) * (height.toLong() / sample) > MAX_IMAGE_BYTES_DECODE_PIXELS
            ) {
                sample *= 2
            }
            return sample
        }
    }

    fun import(input: InputStream): QuestionImage {
        val bytes = input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_INPUT_BYTES) { "图片过大" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片" }
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
        })) { "无法读取图片" }
        var oriented = bitmap
        var resized = bitmap
        try {
            val orientation = runCatching {
                ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val matrix = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
            oriented = if (matrix.isIdentity) {
                bitmap
            } else {
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            }
            val factor = minOf(1f, MAX_EDGE.toFloat() / max(oriented.width, oriented.height))
            resized = if (factor < 1f) Bitmap.createScaledBitmap(
                oriented, max(1, (oriented.width * factor).roundToInt()), max(1, (oriented.height * factor).roundToInt()), true,
            ) else oriented
            val png = resized.hasAlpha()
            val output = ByteArrayOutputStream()
            check(resized.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 85, output)) { "图片压缩失败" }
            val normalized = output.toByteArray()
            val width = resized.width
            val height = resized.height
            val hash = sha256(normalized)
            val fileName = hash + if (png) ".png" else ".jpg"
            directory.mkdirs()
            val target = File(directory, fileName)
            val temporary = if (!target.exists() || target.length() != normalized.size.toLong() || sha256(target.readBytes()) != hash) {
                File.createTempFile("image-", ".tmp", directory).also { it.writeBytes(normalized) }
            } else {
                null
            }
            return try {
                hooks.beforeImportPublish()
                synchronized(this) {
                    fun targetMatches(): Boolean =
                        target.isFile && target.length() == normalized.size.toLong() && sha256(target.readBytes()) == hash
                    if (!targetMatches()) {
                        val staged = temporary?.takeIf { it.isFile } ?: File.createTempFile("image-", ".tmp", directory).also {
                            it.writeBytes(normalized)
                        }
                        check(staged.renameTo(target) || targetMatches()) { "图片保存失败" }
                        staged.delete()
                    }
                    QuestionImage(fileName, width, height).also(::retain)
                }
            } finally {
                temporary?.delete()
            }
        } finally {
            if (resized !== oriented && resized !== bitmap) resized.recycle()
            if (oriented !== bitmap) oriented.recycle()
            bitmap.recycle()
        }
    }

    fun file(image: QuestionImage): File {
        require(FILE_NAME.matches(image.fileName)) { "图片文件名无效" }
        return File(directory, image.fileName)
    }
}

/** Deletes only unreferenced, content-addressed images; callers supply every live reference. */
class QuestionImageCleaner(private val directory: File) {
    fun clean(referencedNames: Set<String>): List<String> = directory.listFiles().orEmpty()
        .filter { it.isFile && QuestionImageStore.FILE_NAME.matches(it.name) && it.name !in referencedNames }
        .mapNotNull { if (it.delete()) it.name else null }
}
