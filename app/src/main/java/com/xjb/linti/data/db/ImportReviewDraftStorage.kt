package com.xjb.linti.data.db

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * 校对草稿的大行分块存储（schema v19）。
 *
 * 旧格式（无 manifest）保留在 import_review_drafts.payload_json 中。
 * 新格式写入 manifest + 按 UTF-8 字节切分的 BLOB 分块，import_review_drafts 仅保留小占位行，
 * 所有读取入口必须先检查 manifest，不能把占位 JSON 当成空草稿。
 */
object ImportReviewDraftStorage {
    const val FORMAT_VERSION = 2
    const val CHUNK_SIZE_BYTES = 128 * 1024
    const val MAX_PAYLOAD_BYTES = 64L * 1024 * 1024
    const val MAX_CHUNK_COUNT = 512
    const val CHUNKED_PLACEHOLDER = """{"formatVersion":2,"chunked":true}"""

    fun isChunkedPlaceholder(json: String): Boolean = json == CHUNKED_PLACEHOLDER

    data class ChunkedJson(
        val chunks: List<ByteArray>,
        val totalBytes: Long,
        val checksum: String,
    )

    fun split(json: String, chunkSize: Int = CHUNK_SIZE_BYTES): ChunkedJson {
        require(chunkSize in 1..CHUNK_SIZE_BYTES) { "草稿分块大小无效" }
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty()) { "草稿内容为空" }
        require(bytes.size.toLong() <= MAX_PAYLOAD_BYTES) { "校对草稿过大（${bytes.size} 字节）" }
        val chunks = ArrayList<ByteArray>((bytes.size + chunkSize - 1) / chunkSize)
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            chunks += bytes.copyOfRange(offset, end)
            offset = end
        }
        return ChunkedJson(
            chunks = chunks,
            totalBytes = bytes.size.toLong(),
            checksum = sha256Hex(bytes),
        )
    }

    fun assemble(manifest: ImportReviewDraftManifestEntity, chunks: List<ImportReviewDraftChunkEntity>): String {
        if (manifest.formatVersion != FORMAT_VERSION) {
            throw ImportReviewFormatException("不支持的草稿存储格式：${manifest.formatVersion}")
        }
        if (manifest.totalBytes !in 1..MAX_PAYLOAD_BYTES) {
            throw ImportReviewFormatException("草稿字节数无效")
        }
        if (manifest.chunkCount !in 1..MAX_CHUNK_COUNT) {
            throw ImportReviewFormatException("草稿分块数量无效")
        }
        val expectedChunks = ((manifest.totalBytes + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).toInt()
        if (manifest.chunkCount != expectedChunks) {
            throw ImportReviewFormatException("草稿分块数量与字节数不一致")
        }
        if (chunks.size != manifest.chunkCount) {
            throw ImportReviewFormatException("草稿分块缺失")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        chunks.forEachIndexed { index, chunk ->
            if (chunk.part != index) {
                throw ImportReviewFormatException("草稿分块序号异常")
            }
            val expectedSize = if (index == manifest.chunkCount - 1) {
                manifest.totalBytes - CHUNK_SIZE_BYTES.toLong() * index
            } else {
                CHUNK_SIZE_BYTES.toLong()
            }
            if (chunk.content.isEmpty() || chunk.content.size.toLong() != expectedSize) {
                throw ImportReviewFormatException("草稿分块大小异常")
            }
            digest.update(chunk.content)
        }
        val checksum = digest.digest().joinToString("") { "%02x".format(it) }
        if (!checksum.equals(manifest.checksum, ignoreCase = true)) {
            throw ImportReviewFormatException("草稿校验值不一致")
        }
        validateUtf8(chunks)
        val bytes = ByteArray(manifest.totalBytes.toInt())
        var offset = 0
        chunks.forEach { chunk ->
            System.arraycopy(chunk.content, 0, bytes, offset, chunk.content.size)
            offset += chunk.content.size
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (error: CharacterCodingException) {
            throw ImportReviewFormatException("草稿内容不是有效 UTF-8", error)
        }
    }

    private fun validateUtf8(chunks: List<ImportReviewDraftChunkEntity>) {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val output = CharBuffer.allocate(8192)
        try {
            var carry = ByteArray(0)
            chunks.forEach { chunk ->
                val bytes = if (carry.isEmpty()) chunk.content else carry + chunk.content
                val input = ByteBuffer.wrap(bytes)
                while (true) {
                    output.clear()
                    val result = decoder.decode(input, output, false)
                    if (result.isMalformed || result.isUnmappable) {
                        throw CharacterCodingException()
                    }
                    if (!result.isOverflow) break
                }
                carry = ByteArray(input.remaining())
                input.get(carry)
            }
            val end = ByteBuffer.wrap(carry)
            while (true) {
                output.clear()
                val result = decoder.decode(end, output, true)
                if (result.isMalformed || result.isUnmappable) {
                    throw CharacterCodingException()
                }
                if (!result.isOverflow) break
            }
            while (true) {
                output.clear()
                val result = decoder.flush(output)
                if (result.isMalformed || result.isUnmappable) {
                    throw CharacterCodingException()
                }
                if (!result.isOverflow) break
            }
        } catch (error: CharacterCodingException) {
            throw ImportReviewFormatException("草稿内容不是有效 UTF-8", error)
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
