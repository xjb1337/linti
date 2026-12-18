package com.xjb.linti.data.import

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

internal object ZipSupport {
    private const val MAX_ENTRY_BYTES = 30 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 80 * 1024 * 1024

    fun readEntries(
        input: InputStream,
        maxEntries: Int = 250,
        selector: (String) -> Boolean,
    ): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        var total = 0L
        var count = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > maxEntries) throw IllegalArgumentException("压缩文档条目过多，已停止读取")
                if (!entry.isDirectory && selector(entry.name)) {
                    val bytes = readLimited(zip, MAX_ENTRY_BYTES)
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) {
                        throw IllegalArgumentException("压缩文档内容过大，已停止读取")
                    }
                    result[entry.name] = bytes
                } else if (!entry.isDirectory) {
                    // 未选中的条目也必须读掉，不能交给 ZipInputStream.closeEntry()：
                    // 它会把该 entry 的 deflate 流完整解压且不经过上面的上限统计（zip bomb）。
                    total += drainLimited(zip, MAX_ENTRY_BYTES)
                    if (total > MAX_TOTAL_BYTES) {
                        throw IllegalArgumentException("压缩文档内容过大，已停止读取")
                    }
                }
                zip.closeEntry()
            }
        }
        return result
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw IllegalArgumentException("单个文档条目过大，已停止读取")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun drainLimited(input: InputStream, limit: Int): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw IllegalArgumentException("单个文档条目过大，已停止读取")
            }
        }
        return total
    }
}
