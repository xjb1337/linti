package com.xjb.linti.data.prefs

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.FontFamily
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

typealias ImportedFont = CustomFontStore.ImportedFont

/**
 * Private storage for user-imported fonts: `filesDir/fonts/` only.
 * Never touches QuestionImageStore or its `question_images` directory.
 */
class CustomFontStore(context: Context) {
    private val appContext = context.applicationContext
    val directory: File get() = File(appContext.filesDir, FONT_DIR_NAME)

    data class ImportedFont(val name: String, val fileName: String) {
        val displayName: String get() = name
    }

    fun importFont(uri: Uri): Result<ImportedFont> {
        var temp: File? = null
        return try {
            val declaredSize = runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
            if (declaredSize > MAX_FONT_BYTES) {
                return Result.failure(IllegalArgumentException("字体文件不能超过 20 MB"))
            }

            val dir = directory
            if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建字体目录")
            val tempFile = File.createTempFile("font-", ".tmp", dir)
            temp = tempFile

            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("无法读取字体文件")
            input.use { source ->
                tempFile.outputStream().use { target ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_FONT_BYTES) throw IllegalArgumentException("字体文件不能超过 20 MB")
                        target.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                    }
                }
            }
            if (total == 0L) throw IllegalArgumentException("字体文件为空")

            val kind = fontKind(tempFile) ?: throw IllegalArgumentException("字体文件格式无效：仅支持 .ttf / .otf / .ttc")
            if (!looksStructurallyValidFont(tempFile, kind)) {
                throw IllegalArgumentException("字体文件已损坏或无法解析")
            }
            val typeface = try {
                Typeface.createFromFile(tempFile)
            } catch (_: RuntimeException) {
                null
            } ?: throw IllegalArgumentException("字体文件已损坏或无法解析")

            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            val target = File(dir, "$hash.${kind.extension}")
            try {
                Files.move(
                    tempFile.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            temp = null

            dir.listFiles().orEmpty().filter { it.isFile && it.name != target.name }.forEach { it.delete() }
            clearMemoryCache()
            fontFamilyCache.put(cacheKey(target), FontFamily(typeface))
            val rawName = runCatching { displayName(uri) }.getOrNull().orEmpty().ifBlank { target.name }
            val friendlyName = rawName.substringBeforeLast('.').ifBlank { "自定义字体" }
            Result.success(ImportedFont(friendlyName, target.name))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            temp?.delete()
        }
    }

    fun loadCustomFontFamily(fileName: String?): FontFamily? {
        if (fileName.isNullOrBlank()) return null
        val file = resolveFontFile(fileName) ?: return null
        val key = cacheKey(file)
        fontFamilyCache.get(key)?.let { return it }
        val kind = fontKind(file) ?: return null
        if (!looksStructurallyValidFont(file, kind)) return null
        return try {
            val typeface = Typeface.createFromFile(file) ?: return null
            FontFamily(typeface).also { fontFamilyCache.put(key, it) }
        } catch (_: RuntimeException) {
            null
        }
    }

    /** 异步加载并缓存自定义字体（在 Dispatchers.IO 上完成文件校验与 Typeface 创建）。 */
    suspend fun loadCustomFontFamilyAsync(fileName: String?): FontFamily? {
        if (fileName.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            loadCustomFontFamily(fileName)
        }
    }

    fun loadCustomFontFamilyOrDefault(fileName: String?): FontFamily =
        loadCustomFontFamily(fileName) ?: FontFamily.SansSerif

    fun clearCustomFonts() {
        clearMemoryCache()
        try {
            directory.deleteRecursively()
        } catch (_: SecurityException) {
            // Best effort cleanup.
        }
    }

    private fun cacheKey(file: File): String = "${file.absolutePath}:${file.length()}:${file.lastModified()}"

    private fun resolveFontFile(fileName: String): File? {
        if (fileName.isBlank() || fileName == "." || fileName == "..") return null
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains('\u0000')) return null
        return try {
            val root = directory.canonicalFile
            val file = File(root, fileName).canonicalFile
            if (file.parentFile == root && file.isFile) file else null
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun fontKind(file: File): FontKind? {
        val header = ByteArray(4)
        val read = file.inputStream().use { it.read(header) }
        if (read < 4) return null
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        return when {
            b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00 -> FontKind.TRUETYPE
            b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65 -> FontKind.TRUETYPE
            b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F -> FontKind.OPENTYPE
            b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66 -> FontKind.COLLECTION
            else -> null
        }
    }

    private fun looksStructurallyValidFont(file: File, kind: FontKind): Boolean {
        return try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                when (kind) {
                    FontKind.TRUETYPE, FontKind.OPENTYPE -> {
                        if (raf.length() < 12) return@use false
                        raf.seek(4)
                        val tables = raf.readUnsignedShort()
                        if (tables <= 0 || 12L + tables.toLong() * 16L > raf.length()) return@use false
                        val tags = mutableSetOf<String>()
                        raf.seek(12)
                        repeat(tables) {
                            val tag = ByteArray(4)
                            raf.readFully(tag)
                            tags += tag.toString(Charsets.ISO_8859_1)
                            raf.skipBytes(12)
                        }
                        "cmap" in tags && "head" in tags
                    }
                    FontKind.COLLECTION -> {
                        if (raf.length() < 16) return@use false
                        raf.seek(8)
                        val fonts = raf.readInt()
                        fonts > 0 && 12L + fonts.toLong() * 4L <= raf.length()
                    }
                }
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun displayName(uri: Uri): String {
        val providerName = runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                }
        }.getOrNull()
        return providerName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')
            ?: "font"
    }

    private enum class FontKind(val extension: String) {
        TRUETYPE("ttf"),
        OPENTYPE("otf"),
        COLLECTION("ttc"),
    }

    companion object {
        const val FONT_DIR_NAME = "fonts"
        const val MAX_FONT_BYTES = 20L * 1024 * 1024
        private val fontFamilyCache = LruCache<String, FontFamily>(4)

        fun clearMemoryCache() {
            fontFamilyCache.evictAll()
        }
    }
}
