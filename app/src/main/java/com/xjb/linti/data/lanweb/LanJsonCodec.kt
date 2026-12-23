package com.xjb.linti.data.lanweb

import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal const val LAN_LOCK_STRIPE_COUNT = 64

internal data class LanGroupSibling(
    val questionId: Long,
    val index: Int,
    val order: Int,
)

internal inline fun <T> buildGroupSiblingsMap(
    items: List<T>,
    groupId: (T) -> Long?,
    questionId: (T) -> Long,
    groupOrder: (T) -> Int,
): Map<Long, List<LanGroupSibling>> {
    val grouped = mutableMapOf<Long, MutableList<LanGroupSibling>>()
    items.forEachIndexed { index, item ->
        val gid = groupId(item) ?: return@forEachIndexed
        grouped.getOrPut(gid) { mutableListOf() }
            .add(LanGroupSibling(questionId = questionId(item), index = index, order = groupOrder(item)))
    }
    return grouped.mapValues { (_, list) ->
        list.sortedWith(compareBy<LanGroupSibling> { it.order }.thenBy { it.index })
    }
}

internal fun encodeGroupObject(
    groupId: Long,
    groupOrder: Int,
    groupType: String,
    sharedStem: String,
    sharedOptions: List<QuestionOption>,
    questionId: Long,
    siblings: List<LanGroupSibling>?,
): JSONObject {
    val resolved = siblings?.takeIf { it.isNotEmpty() }
        ?: listOf(LanGroupSibling(questionId = questionId, index = 0, order = groupOrder))
    val siblingArray = JSONArray()
    resolved.forEach { entry ->
        siblingArray.put(
            JSONObject()
                .put("questionId", entry.questionId)
                .put("index", entry.index)
                .put("order", entry.order),
        )
    }
    return JSONObject()
        .put("groupId", groupId)
        .put("groupOrder", groupOrder)
        .put("groupType", groupType)
        .put("sharedStem", sharedStem)
        .put("sharedOptions", encodeOptions(sharedOptions))
        .put("totalInGroup", resolved.size)
        .put("siblingIndices", siblingArray)
}

internal fun encodeOptions(options: List<QuestionOption>): JSONArray {
    val array = JSONArray()
    options.forEach { option ->
        array.put(JSONObject().put("label", option.label).put("text", option.text))
    }
    return array
}

internal fun encodeAcceptedAnswers(acceptedAnswers: List<List<String>>): JSONArray {
    val outer = JSONArray()
    acceptedAnswers.forEach { alts ->
        val inner = JSONArray()
        alts.forEach { inner.put(it) }
        outer.put(inner)
    }
    return outer
}

internal fun encodeImages(images: List<QuestionImage>): JSONArray {
    val array = JSONArray()
    images.forEach { image ->
        array.put(
            JSONObject()
                .put("fileName", image.fileName)
                .put("url", "/api/images/${image.fileName}")
                .put("width", image.width)
                .put("height", image.height),
        )
    }
    return array
}

internal fun encodeHighlights(spans: List<HighlightSpan>): JSONArray {
    val array = JSONArray()
    spans.forEach { span ->
        array.put(
            JSONObject()
                .put("start", span.start)
                .put("end", span.end)
                .put("color", span.color.name),
        )
    }
    return array
}

internal fun encodeBooleanHistory(history: List<Boolean>): JSONArray {
    val array = JSONArray()
    history.forEach { array.put(it) }
    return array
}

internal fun parseJsonObject(request: HttpRequest): JSONObject? {
    val text = request.bodyText().trim()
    if (text.isEmpty()) return JSONObject()
    return try {
        JSONObject(text)
    } catch (_: JSONException) {
        null
    }
}

internal fun parseStrictInt(body: JSONObject, key: String): Int? {
    if (!body.has(key) || body.isNull(key)) return null
    return when (val raw = body.opt(key)) {
        is Int -> raw
        is Long -> raw.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
        else -> null
    }
}

internal fun parseStrictLong(body: JSONObject, key: String): Long? {
    if (!body.has(key) || body.isNull(key)) return null
    return when (val raw = body.opt(key)) {
        is Int -> raw.toLong()
        is Long -> raw
        else -> null
    }
}

internal fun parseStrictBoolean(body: JSONObject, key: String): Boolean? {
    if (!body.has(key) || body.isNull(key)) return null
    return body.opt(key) as? Boolean
}

internal fun parseOptionalBoolean(body: JSONObject, key: String, default: Boolean): Boolean? {
    if (!body.has(key) || body.isNull(key)) return default
    return body.opt(key) as? Boolean
}

internal fun noStoreOkJson(json: String): HttpResponse = HttpResponse.json(
    status = 200,
    reason = "OK",
    json = json,
    extraHeaders = mapOf("Cache-Control" to "no-store"),
)
