package com.xjb.linti.data.import

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.io.ByteArrayOutputStream
import java.io.InputStream

data class DecodedText(
    val text: String,
    val charsetName: String,
    val usedFallbackEncoding: Boolean,
)

object TextDecoder {
    const val MAX_TEXT_BYTES = 30 * 1024 * 1024

    private val utf8 = Charsets.UTF_8
    private val utf16le = Charsets.UTF_16LE
    private val utf16be = Charsets.UTF_16BE
    private val gb18030: Charset = runCatching { Charset.forName("GB18030") }
        .getOrElse { Charset.defaultCharset() }

    fun decode(bytes: ByteArray): DecodedText {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            val text = decodeStrict(bytes.copyOfRange(2, bytes.size), utf16le)
                ?: String(bytes, 2, bytes.size - 2, utf16le)
            return DecodedText(text, utf16le.name(), usedFallbackEncoding = false)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            val text = decodeStrict(bytes.copyOfRange(2, bytes.size), utf16be)
                ?: String(bytes, 2, bytes.size - 2, utf16be)
            return DecodedText(text, utf16be.name(), usedFallbackEncoding = false)
        }
        val withoutBom = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }

        decodeStrict(withoutBom, utf8)?.let { text ->
            return DecodedText(text, utf8.name(), usedFallbackEncoding = false)
        }
        val fallback = decodeStrict(withoutBom, gb18030)
            ?: String(withoutBom, gb18030)
        return DecodedText(
            text = fallback,
            charsetName = gb18030.name(),
            usedFallbackEncoding = true,
        )
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? {
        return try {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    /** 读取文本文件字节并限制上限，避免大文件 readBytes() 直接把内存撑爆。 */
    fun readBytesLimited(input: InputStream, maxBytes: Int = MAX_TEXT_BYTES): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IllegalArgumentException("文本文件超过 ${maxBytes / 1024 / 1024} MB 上限，请拆分后导入")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
