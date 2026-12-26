package com.xjb.linti.data.backup

import java.io.Writer

/**
 * Minimal JSON writer for export paths that must not materialize a second complete document.
 * The writer does not close its destination because BackupArchive keeps writing image entries.
 */
internal class BackupJsonWriter(private val output: Writer) {
    private data class Frame(
        val array: Boolean,
        var first: Boolean = true,
        var expectingValue: Boolean = false,
    )

    private val frames = ArrayDeque<Frame>()
    private val copyBuffer = CharArray(8192)

    fun beginObject(): BackupJsonWriter = begin(array = false)

    fun endObject(): BackupJsonWriter = end(array = false)

    fun beginArray(): BackupJsonWriter = begin(array = true)

    fun endArray(): BackupJsonWriter = end(array = true)

    fun name(value: String): BackupJsonWriter {
        val frame = checkNotNull(frames.lastOrNull()) { "JSON 字段必须位于对象内" }
        check(!frame.array && !frame.expectingValue) { "JSON 对象字段位置无效" }
        if (!frame.first) output.write(','.code)
        frame.first = false
        writeQuoted(value)
        output.write(':'.code)
        frame.expectingValue = true
        return this
    }

    fun string(value: String): BackupJsonWriter {
        prepareValue()
        writeQuoted(value)
        return this
    }

    fun nullableString(value: String?): BackupJsonWriter =
        if (value == null) nullValue() else string(value)

    fun number(value: Long): BackupJsonWriter {
        prepareValue()
        output.write(value.toString())
        return this
    }

    fun number(value: Int): BackupJsonWriter = number(value.toLong())

    fun number(value: Double): BackupJsonWriter {
        require(value.isFinite()) { "备份字段不是有限数值" }
        prepareValue()
        output.write(value.toString())
        return this
    }

    fun nullableNumber(value: Long?): BackupJsonWriter =
        if (value == null) nullValue() else number(value)

    fun nullableNumber(value: Double?): BackupJsonWriter =
        if (value == null) nullValue() else number(value)

    fun bool(value: Boolean): BackupJsonWriter {
        prepareValue()
        output.write(if (value) "true" else "false")
        return this
    }

    fun nullableBool(value: Boolean?): BackupJsonWriter =
        if (value == null) nullValue() else bool(value)

    fun nullValue(): BackupJsonWriter {
        prepareValue()
        output.write("null")
        return this
    }

    fun rawJson(value: String): BackupJsonWriter {
        prepareValue()
        writeRange(value, 0, value.length)
        return this
    }

    fun flush() = output.flush()

    private fun begin(array: Boolean): BackupJsonWriter {
        prepareValue()
        output.write(if (array) '['.code else '{'.code)
        frames.addLast(Frame(array = array))
        return this
    }

    private fun end(array: Boolean): BackupJsonWriter {
        val frame = frames.removeLastOrNull() ?: error("JSON 容器未打开")
        check(frame.array == array && !frame.expectingValue) { "JSON 容器关闭顺序无效" }
        output.write(if (array) ']'.code else '}'.code)
        return this
    }

    private fun prepareValue() {
        val frame = frames.lastOrNull() ?: return
        if (frame.array) {
            if (!frame.first) output.write(','.code)
            frame.first = false
        } else {
            check(frame.expectingValue) { "JSON 对象值缺少字段名" }
            frame.expectingValue = false
        }
    }

    private fun writeQuoted(value: String) {
        output.write('"'.code)
        var start = 0
        value.indices.forEach { index ->
            val char = value[index]
            val replacement = when (char) {
                '"' -> "\\\""
                '\\' -> "\\\\"
                '\b' -> "\\b"
                '\u000C' -> "\\f"
                '\n' -> "\\n"
                '\r' -> "\\r"
                '\t' -> "\\t"
                else -> if (char.code < 0x20) unicodeEscape(char) else null
            }
            if (replacement != null) {
                if (start < index) writeRange(value, start, index)
                output.write(replacement)
                start = index + 1
            }
        }
        if (start < value.length) writeRange(value, start, value.length)
        output.write('"'.code)
    }

    private fun writeRange(value: String, start: Int, end: Int) {
        var cursor = start
        while (cursor < end) {
            val count = minOf(copyBuffer.size, end - cursor)
            repeat(count) { offset ->
                copyBuffer[offset] = value[cursor + offset]
            }
            output.write(copyBuffer, 0, count)
            cursor += count
        }
    }

    private fun unicodeEscape(char: Char): String {
        val digits = "0123456789abcdef"
        return buildString(6) {
            append("\\u")
            append(digits[(char.code ushr 12) and 0xF])
            append(digits[(char.code ushr 8) and 0xF])
            append(digits[(char.code ushr 4) and 0xF])
            append(digits[char.code and 0xF])
        }
    }
}
