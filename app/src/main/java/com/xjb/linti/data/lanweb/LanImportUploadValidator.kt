package com.xjb.linti.data.lanweb

import com.xjb.linti.data.import.DocumentKind
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * 局域网 import-studio 上传校验：文件名校验、扩展名/MIME/magic 一致性、大小上限与粘贴文本边界。
 * 纯 Kotlin 实现，方便单元测试覆盖鉴权之外的边界。
 */
object LanImportUploadValidator {
    const val MAX_UPLOAD_BYTES: Int = 20 * 1024 * 1024
    const val MAX_TEXT_BYTES: Int = 2 * 1024 * 1024
    const val MAX_PASTE_CHARS: Int = 200_000
    const val MAX_FILE_NAME_LENGTH: Int = 180

    val SUPPORTED_EXTENSIONS: Set<String> = setOf(
        "pdf", "docx", "doc", "xlsx", "xls", "csv", "txt",
        "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif",
    )

    sealed interface Result {
        data class Valid(
            val kind: DocumentKind,
            val safeFileName: String,
            val maxBytes: Int,
        ) : Result

        data class Invalid(
            val status: Int,
            val code: String,
            val message: String,
        ) : Result
    }

    fun maxBytesFor(kind: DocumentKind): Int = when (kind) {
        DocumentKind.TXT, DocumentKind.CSV -> MAX_TEXT_BYTES
        else -> MAX_UPLOAD_BYTES
    }

    fun validateFileName(rawName: String?): Result {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return Result.Invalid(400, "MISSING_FILE_NAME", "缺少文件名")
        }
        if (trimmed.length > MAX_FILE_NAME_LENGTH) {
            return Result.Invalid(400, "FILE_NAME_TOO_LONG", "文件名过长（最多 $MAX_FILE_NAME_LENGTH 字符）")
        }
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000') ||
            trimmed.any { it.isISOControl() } || trimmed.startsWith('.')
        ) {
            return Result.Invalid(400, "INVALID_FILE_NAME", "文件名包含非法字符")
        }
        val extension = trimmed.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isEmpty() || extension !in SUPPORTED_EXTENSIONS) {
            return Result.Invalid(
                415,
                "UNSUPPORTED_FILE_TYPE",
                "不支持的文件类型（支持 PDF / Word / Excel / CSV / TXT / 图片）",
            )
        }
        val kind = DocumentKind.fromFileName(trimmed)
            ?: return Result.Invalid(415, "UNSUPPORTED_FILE_TYPE", "不支持的文件类型")
        return Result.Valid(kind = kind, safeFileName = trimmed, maxBytes = maxBytesFor(kind))
    }

    fun validateUpload(
        rawName: String?,
        declaredMime: String?,
        bytes: ByteArray,
    ): Result {
        val nameResult = validateFileName(rawName)
        if (nameResult !is Result.Valid) return nameResult
        if (bytes.isEmpty()) {
            return Result.Invalid(400, "EMPTY_FILE", "上传文件为空")
        }
        if (bytes.size > nameResult.maxBytes) {
            val limitMb = nameResult.maxBytes / (1024 * 1024)
            return Result.Invalid(413, "FILE_TOO_LARGE", "文件超过大小上限（${limitMb}MB）")
        }
        val mime = declaredMime?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (mime.isNotEmpty() && !mimeMatchesKind(mime, nameResult.kind)) {
            return Result.Invalid(415, "MIME_MISMATCH", "文件内容类型与扩展名不匹配")
        }
        if (!magicMatchesKind(bytes, nameResult.kind)) {
            return Result.Invalid(415, "CONTENT_MISMATCH", "文件内容与扩展名不匹配")
        }
        return nameResult
    }

    fun validatePaste(rawText: String?): Result {
        val text = rawText.orEmpty()
        if (text.isBlank()) {
            return Result.Invalid(400, "EMPTY_TEXT", "请粘贴题目文本")
        }
        if (text.length > MAX_PASTE_CHARS) {
            return Result.Invalid(413, "TEXT_TOO_LARGE", "粘贴文本过长（最多 $MAX_PASTE_CHARS 字符）")
        }
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_TEXT_BYTES) {
            return Result.Invalid(413, "TEXT_TOO_LARGE", "粘贴文本超过大小上限")
        }
        return Result.Valid(DocumentKind.TXT, "文本粘贴导入", MAX_TEXT_BYTES)
    }

    private fun mimeMatchesKind(mime: String, kind: DocumentKind): Boolean = when (kind) {
        DocumentKind.PDF -> mime == "application/pdf" || mime == "application/octet-stream" || mime == "application/x-pdf"
        DocumentKind.DOCX -> mime in setOf(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword",
            "application/zip",
            "application/octet-stream",
            "application/x-zip-compressed",
        )
        DocumentKind.XLSX -> mime in setOf(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/zip",
            "application/octet-stream",
            "application/x-zip-compressed",
        )
        DocumentKind.CSV -> mime in setOf("text/csv", "text/plain", "application/csv", "application/octet-stream", "text/comma-separated-values")
        DocumentKind.TXT -> mime.startsWith("text/") || mime == "application/octet-stream"
        DocumentKind.IMAGE -> mime.startsWith("image/") || mime == "application/octet-stream"
        DocumentKind.CAMERA -> false
    }

    private fun magicMatchesKind(bytes: ByteArray, kind: DocumentKind): Boolean = when (kind) {
        DocumentKind.PDF -> startsWith(bytes, "%PDF-".toByteArray(Charsets.US_ASCII))
        DocumentKind.IMAGE -> isKnownImage(bytes)
        DocumentKind.DOCX -> isZip(bytes) || isOle(bytes)
        DocumentKind.XLSX -> isZip(bytes) || isOle(bytes)
        DocumentKind.CSV, DocumentKind.TXT -> isUtf8Text(bytes)
        DocumentKind.CAMERA -> false
    }

    private fun isKnownImage(bytes: ByteArray): Boolean {
        if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return true
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
        if (bytes.size >= 6 && startsWith(bytes, "GIF87a".toByteArray(Charsets.US_ASCII))) return true
        if (bytes.size >= 6 && startsWith(bytes, "GIF89a".toByteArray(Charsets.US_ASCII))) return true
        if (bytes.size >= 12 && startsWith(bytes, "RIFF".toByteArray(Charsets.US_ASCII)) &&
            bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray(Charsets.US_ASCII))
        ) return true
        if (bytes.size >= 2 && bytes[0] == 'B'.code.toByte() && bytes[1] == 'M'.code.toByte()) return true
        if (bytes.size >= 12 && bytes.copyOfRange(4, 8).contentEquals("ftyp".toByteArray(Charsets.US_ASCII))) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
            if (brand in setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1")) return true
        }
        return false
    }

    private fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte() || bytes[3] == 0x08.toByte())

    private fun isOle(bytes: ByteArray): Boolean =
        bytes.size >= 8 && startsWith(bytes, byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
        ))

    private fun isUtf8Text(bytes: ByteArray): Boolean {
        if (bytes.any { it == 0.toByte() }) return false
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            true
        } catch (_: CharacterCodingException) {
            false
        }
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray): Boolean {
        if (bytes.size < prefix.size) return false
        for (i in prefix.indices) {
            if (bytes[i] != prefix[i]) return false
        }
        return true
    }
}
