package com.xjb.linti.data.db

/** Surrogate-safe text chunking and strict sequential reassembly shared by exam draft and exam paper codecs. */
internal object ChunkedText {
    fun <T> split(
        text: String,
        chunkSize: Int,
        factory: (part: Int, content: String) -> T,
    ): List<T> {
        val rows = mutableListOf<T>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + chunkSize, text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) {
                end--
            }
            rows += factory(rows.size, text.substring(start, end))
            start = end
        }
        return rows
    }

    fun <T> assemble(
        parts: List<T>,
        partIndex: (T) -> Int,
        content: (T) -> String,
        errorMessage: String,
        onInvalid: (String) -> Nothing = { throw IllegalArgumentException(it) },
    ): String {
        val sorted = parts.sortedBy(partIndex)
        if (sorted.isEmpty() || sorted.indices.any { partIndex(sorted[it]) != it }) {
            onInvalid(errorMessage)
        }
        return sorted.joinToString("", transform = content)
    }
}
