package com.xjb.linti.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * 题干划词高亮区间（UTF-16 code unit 下标，与 Kotlin String / Compose AnnotatedString 一致）。
 */
data class HighlightSpan(
    val start: Int,
    val end: Int,
    val color: HighlightColor = HighlightColor.YELLOW,
)

object HighlightSpans {
    fun encode(spans: List<HighlightSpan>): String {
        val arr = JSONArray()
        spans.forEach { span ->
            arr.put(
                JSONObject()
                    .put("start", span.start)
                    .put("end", span.end)
                    .put("color", span.color.name),
            )
        }
        return arr.toString()
    }

    fun decode(json: String?): List<HighlightSpan> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val start = obj.optInt("start", -1)
                val end = obj.optInt("end", -1)
                val color = HighlightColor.entries.firstOrNull { it.name == obj.optString("color") }
                    ?: HighlightColor.YELLOW
                if (start >= 0 && end > start) {
                    add(HighlightSpan(start, end, color))
                }
            }
        }
    }

    /** 规范化并裁切到 [0, stemLength]；越界或空区间丢弃；同色相邻/重叠合并。 */
    fun trimToLength(spans: List<HighlightSpan>, stemLength: Int): List<HighlightSpan> {
        if (spans.isEmpty() || stemLength <= 0) return emptyList()
        val clamped = spans.mapNotNull { span ->
            val s = span.start.coerceIn(0, stemLength)
            val e = span.end.coerceIn(0, stemLength)
            if (e > s) HighlightSpan(s, e, span.color) else null
        }.sortedWith(compareBy<HighlightSpan> { it.start }.thenBy { it.end })
        return coalesce(clamped)
    }

    /**
     * 新增一个高亮区间：
     * - 越界区间裁切至 [0, stemLength]；
     * - 异色重叠：新覆盖旧；
     * - 同色重叠或相邻：合并保留外沿。
     */
    fun merge(
        existing: List<HighlightSpan>,
        incoming: HighlightSpan,
        stemLength: Int,
    ): List<HighlightSpan> {
        if (stemLength <= 0) return emptyList()
        val ns = incoming.start.coerceIn(0, stemLength)
        val ne = incoming.end.coerceIn(0, stemLength)
        if (ne <= ns) return trimToLength(existing, stemLength)
        val normalizedNew = HighlightSpan(ns, ne, incoming.color)
        val remaining = mutableListOf<HighlightSpan>()
        trimToLength(existing, stemLength).forEach { span ->
            if (span.end <= normalizedNew.start || span.start >= normalizedNew.end) {
                remaining += span
            } else {
                if (span.start < normalizedNew.start) {
                    remaining += HighlightSpan(span.start, normalizedNew.start, span.color)
                }
                if (span.end > normalizedNew.end) {
                    remaining += HighlightSpan(normalizedNew.end, span.end, span.color)
                }
            }
        }
        remaining += normalizedNew
        return coalesce(remaining.sortedWith(compareBy<HighlightSpan> { it.start }.thenBy { it.end }))
    }

    private fun coalesce(sorted: List<HighlightSpan>): List<HighlightSpan> {
        if (sorted.isEmpty()) return emptyList()
        val merged = mutableListOf<HighlightSpan>()
        sorted.forEach { current ->
            val last = merged.lastOrNull()
            if (last != null && last.color == current.color && current.start <= last.end) {
                merged[merged.lastIndex] = HighlightSpan(
                    start = last.start,
                    end = maxOf(last.end, current.end),
                    color = last.color,
                )
            } else {
                merged += current
            }
        }
        return merged
    }
}
