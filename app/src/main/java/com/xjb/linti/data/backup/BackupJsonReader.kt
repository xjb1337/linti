package com.xjb.linti.data.backup

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStreamReader

/** ZIP 已解压到私有临时目录。先找到版本号，再按文件原顺序逐行转换，允许头字段后置。 */
internal class BackupJsonReader(private val file: File) {
    private companion object {
        const val MAX_JSON_DEPTH = 64
    }

    private fun open() = JsonReader(InputStreamReader(file.inputStream(), Charsets.UTF_8.newDecoder()).buffered())

    fun version(): Int = open().use { reader ->
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "version") return@use reader.versionNumber()
            reader.skipValueBounded(1)
        }
        throw IllegalArgumentException("备份缺少版本号")
    }

    private fun JsonReader.versionNumber(): Int {
        require(peek() == JsonToken.NUMBER) { "备份版本号无效" }
        return nextString().toIntOrNull() ?: throw IllegalArgumentException("备份版本号无效")
    }

    fun read(version: Int, sections: Map<String, (JSONObject) -> Unit>): Long = open().use { reader ->
        val seen = mutableSetOf<String>()
        var exportedAt: Long? = null
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(seen.add(key)) { "备份字段重复" }
            when (key) {
                "version" -> require(reader.versionNumber() == version) { "备份版本号不一致" }
                "exportedAt" -> {
                    require(reader.peek() == JsonToken.NUMBER) { "备份时间无效" }
                    exportedAt = reader.nextString().toLongOrNull() ?: throw IllegalArgumentException("备份时间无效")
                }
                else -> {
                    val consume = sections[key]
                    if (consume == null) {
                        reader.skipValueBounded(1)
                        continue
                    }
                    require(reader.peek() == JsonToken.BEGIN_ARRAY) { "备份的 $key 不是数组" }
                    reader.beginArray()
                    while (reader.hasNext()) {
                        require(reader.peek() == JsonToken.BEGIN_OBJECT) { "备份的 $key 元素无效" }
                        consume(reader.readObject(0))
                    }
                    reader.endArray()
                }
            }
        }
        reader.endObject()
        require(reader.peek() == JsonToken.END_DOCUMENT) { "备份末尾有多余内容" }
        sections.keys.forEach { require(it in seen) { "备份缺少 $it" } }
        require("version" in seen) { "备份缺少版本号" }
        requireNotNull(exportedAt) { "备份缺少导出时间" }
    }

    private fun JsonReader.readObject(depth: Int): JSONObject {
        val obj = JSONObject()
        beginObject()
        while (hasNext()) {
            val key = nextName()
            require(!obj.has(key)) { "备份记录字段重复" }
            obj.put(key, value(depth + 1))
        }
        endObject()
        return obj
    }

    private fun JsonReader.value(depth: Int): Any {
        require(depth <= MAX_JSON_DEPTH) { "备份记录嵌套过深" }
        return when (peek()) {
            JsonToken.BEGIN_OBJECT -> readObject(depth)
            JsonToken.BEGIN_ARRAY -> {
                val array = JSONArray()
                beginArray()
                while (hasNext()) array.put(value(depth + 1))
                endArray()
                array
            }
            JsonToken.NULL -> { nextNull(); JSONObject.NULL }
            JsonToken.BOOLEAN -> nextBoolean()
            JsonToken.STRING -> nextString()
            JsonToken.NUMBER -> {
                val raw = nextString()
                if ('.' in raw || 'e' in raw || 'E' in raw) {
                    raw.toDouble().also { require(it.isFinite()) { "备份数字无效" } }
                } else {
                    raw.toLongOrNull() ?: throw IllegalArgumentException("备份整数越界")
                }
            }
            else -> throw IllegalArgumentException("备份记录无效")
        }
    }

    private fun JsonReader.skipValueBounded(depth: Int) {
        require(depth <= MAX_JSON_DEPTH) { "备份字段嵌套过深" }
        when (peek()) {
            JsonToken.BEGIN_OBJECT -> {
                beginObject()
                while (hasNext()) {
                    nextName()
                    skipValueBounded(depth + 1)
                }
                endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                beginArray()
                while (hasNext()) skipValueBounded(depth + 1)
                endArray()
            }
            JsonToken.NULL,
            JsonToken.BOOLEAN,
            JsonToken.STRING,
            JsonToken.NUMBER -> skipValue()
            else -> throw IllegalArgumentException("备份字段无效")
        }
    }
}
