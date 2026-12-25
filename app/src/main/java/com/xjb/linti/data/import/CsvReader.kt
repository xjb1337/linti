package com.xjb.linti.data.import

data class CsvParseResult(
    val rows: List<List<String>>,
    val warnings: List<String> = emptyList(),
)

object CsvReader {
    fun parse(text: String): List<List<String>> = parseWithWarnings(text).rows

    fun parseWithWarnings(text: String): CsvParseResult {
        if (text.isBlank()) return CsvParseResult(emptyList())
        val delimiter = detectDelimiter(text)
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var index = 0

        fun finishField() {
            row += field.toString().trim()
            field.clear()
        }

        fun finishRow() {
            finishField()
            if (row.any { it.isNotBlank() }) {
                rows += row.toList()
            }
            row = mutableListOf()
        }

        while (index < text.length) {
            val char = text[index]
            when {
                char == '"' -> {
                    if (inQuotes && index + 1 < text.length && text[index + 1] == '"') {
                        field.append('"')
                        index++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                char == delimiter && !inQuotes -> finishField()
                (char == '\n' || char == '\r') && !inQuotes -> {
                    if (char == '\r' && index + 1 < text.length && text[index + 1] == '\n') {
                        index++
                    }
                    finishRow()
                }
                else -> field.append(char)
            }
            index++
        }
        val warnings = if (inQuotes) {
            listOf("CSV 存在未闭合的双引号，后续内容可能被合并或截断，请检查源文件")
        } else {
            emptyList()
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            finishRow()
        }
        return CsvParseResult(rows = rows, warnings = warnings)
    }

    private fun detectDelimiter(text: String): Char {
        val candidates = listOf(',', '\t', ';')
        val counts = IntArray(candidates.size)
        var inQuotes = false
        var startedLine = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (!startedLine && (ch == '\r' || ch == '\n')) {
                i++
                continue
            }
            startedLine = true
            if (ch == '"') {
                if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                    i += 2
                    continue
                }
                inQuotes = !inQuotes
            } else if (!inQuotes) {
                if (ch == '\r' || ch == '\n') break
                val idx = candidates.indexOf(ch)
                if (idx >= 0) counts[idx]++
            }
            i++
        }
        var bestIdx = 0
        for (idx in 1 until candidates.size) {
            if (counts[idx] > counts[bestIdx]) bestIdx = idx
        }
        return candidates[bestIdx]
    }
}
