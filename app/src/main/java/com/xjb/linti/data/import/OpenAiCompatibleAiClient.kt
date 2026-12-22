package com.xjb.linti.data.import

import com.xjb.linti.data.explanation.normalizeOpenAiBaseUrl
import com.xjb.linti.data.explanation.putDeepSeekThinking
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.executeCancellable
import com.xjb.linti.data.net.readBodyTextBounded
import com.xjb.linti.data.ocr.OcrKeyResolver
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

class OpenAiCompatibleAiClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String = "gpt-4o-mini",
    httpClient: OkHttpClient = defaultHttpClient(),
    private val maxRetriesPerChunk: Int = DEFAULT_CHUNK_RETRIES,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
) : AiClient {
    private val normalizedBaseUrl = normalizeOpenAiBaseUrl(baseUrl).trimEnd('/')
    private val endpoint: String
    private val client = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    init {
        if (!normalizedBaseUrl.startsWith("https://", ignoreCase = true)) {
            throw AiConfigurationException("AI Base URL 必须使用 HTTPS")
        }
        val url = normalizedBaseUrl.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null) {
            throw AiConfigurationException("AI Base URL 无效")
        }
        if (apiKey.isBlank()) {
            throw AiConfigurationException("尚未配置 API Key")
        }
        if (apiKey.any { it.code !in 33..126 }) {
            throw AiConfigurationException("API Key 格式无效")
        }
        endpoint = "${url.toString().trimEnd('/')}/chat/completions"
    }

    private data class ChunkParseResult(
        val questions: List<DraftQuestion>,
        val truncated: Boolean,
    )

    private class ChunkRequestException(
        message: String,
        val retryable: Boolean,
    ) : IllegalStateException(message)

    override suspend fun parseQuestions(text: String): List<DraftQuestion> =
        parseQuestionsDetailed(text) {}.questions

    override suspend fun parseQuestions(
        text: String,
        onProgress: (String) -> Unit,
    ): List<DraftQuestion> = parseQuestionsDetailed(text, onProgress).questions

    override suspend fun parseQuestionsDetailed(
        text: String,
        onProgress: (String) -> Unit,
    ): AiParseResult = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext AiParseResult(emptyList())
        val warnings = mutableListOf<String>()
        val bounded = if (text.length > MAX_INPUT_CHARS) {
            warnings += "输入文本超过 AI 单次处理上限（$MAX_INPUT_CHARS 字），超出部分已截断未送入识别，建议拆分后分批导入"
            text.take(MAX_INPUT_CHARS)
        } else {
            text
        }
        val extractedAnswers = LocalQuestionParser().extractEndAnswerBlock(bounded)
        val rawChunks = splitTextIntoChunks(bounded, MAX_CHUNK_CHARS)
        val useStrippedBody = rawChunks.size > 1 &&
            extractedAnswers.answersByNumber.size >= 2 &&
            extractedAnswers.bodyText.isNotBlank()
        val chunks = if (useStrippedBody) {
            splitTextIntoChunks(extractedAnswers.bodyText, MAX_CHUNK_CHARS)
        } else {
            rawChunks
        }
        if (chunks.isEmpty()) return@withContext AiParseResult(emptyList(), warnings)

        val accumulated = mutableListOf<DraftQuestion>()
        var firstError: Throwable? = null

        chunks.forEachIndexed { index, chunk ->
            currentCoroutineContext().ensureActive()
            val status = if (chunks.size == 1) {
                "正在调用 AI 识别题目…"
            } else {
                "正在调用 AI 识别题目（第 ${index + 1} / ${chunks.size} 批，已识别 ${accumulated.size} 题）…"
            }
            onProgress(status)
            try {
                val chunkResult = requestChunkWithRetry(chunk, index + 1, chunks.size, onProgress)
                accumulated += chunkResult.questions
                if (chunkResult.truncated) {
                    warnings += if (chunks.size == 1) {
                        "AI 输出过长被截断，已保留前半部分完整题目，后半部分可能缺失，请核对"
                    } else {
                        "第 ${index + 1}/${chunks.size} 批 AI 输出过长被截断，后半部分题目可能缺失，请核对"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (firstError == null) firstError = error
                if (chunks.size == 1) {
                    throw error
                }
                warnings += "第 ${index + 1}/${chunks.size} 批整理失败（${error.message ?: "未知错误"}），已跳过该批并保留其余结果"
            }
        }

        if (accumulated.isEmpty()) {
            firstError?.let { throw it }
            return@withContext AiParseResult(emptyList(), warnings)
        }

        val (resolved, backfillWarnings) = backfillEndAnswers(accumulated, extractedAnswers)
        warnings += backfillWarnings
        AiParseResult(questions = resolved, warnings = warnings.distinct())
    }

    private suspend fun requestChunkWithRetry(
        chunk: String,
        batchNumber: Int,
        totalBatches: Int,
        onProgress: (String) -> Unit,
    ): ChunkParseResult {
        var attempt = 0
        while (true) {
            try {
                return requestChunk(chunk)
            } catch (error: ChunkRequestException) {
                if (!error.retryable || attempt >= maxRetriesPerChunk) {
                    throw error
                }
                attempt++
                if (totalBatches == 1) {
                    onProgress("AI 响应异常，正在自动重试（第 $attempt 次）…")
                } else {
                    onProgress("第 $batchNumber / $totalBatches 批响应异常，正在自动重试…")
                }
                if (retryDelayMs > 0L) delay(retryDelayMs)
            }
        }
    }

    private fun backfillEndAnswers(
        drafts: List<DraftQuestion>,
        extracted: ExtractedEndAnswers,
    ): Pair<List<DraftQuestion>, List<String>> {
        if (extracted.answersByNumber.isEmpty()) return drafts to emptyList()
        val numberKeys = drafts.map { normalizeQuestionNumber(it.sourceNumber) }
        val counts = numberKeys.filterNotNull().groupingBy { it }.eachCount()
        var filled = 0
        val updated = drafts.mapIndexed { index, draft ->
            if (draft.answer.isNotBlank()) return@mapIndexed draft
            val num = numberKeys[index] ?: return@mapIndexed draft
            if (counts[num] != 1) return@mapIndexed draft
            val rawEndAnswer = extracted.answersByNumber[num] ?: return@mapIndexed draft
            val normalized = AnswerNormalizer.normalizeForStorage(draft.type, rawEndAnswer)
            if (normalized.isBlank()) return@mapIndexed draft
            filled++
            draft.copy(answer = normalized)
        }
        val warnings = if (filled > 0) {
            listOf("已从文末答案列表自动回填 $filled 道题")
        } else {
            emptyList()
        }
        return updated to warnings
    }

    private suspend fun requestChunk(chunk: String): ChunkParseResult {
        val isOfficialDeepSeek = OcrKeyResolver.isOfficialDeepSeekBaseUrl(normalizedBaseUrl)
        val requestJson = JSONObject()
            .put("model", model)
            .apply {
                if (isOfficialDeepSeek) {
                    putDeepSeekThinking(this, AiExplanationReasoningEffort.NONE)
                    put("max_tokens", MAX_OUTPUT_TOKENS)
                    put("response_format", JSONObject().put("type", "json_object"))
                } else {
                    put("temperature", 0.1)
                }
            }
            .put(
                "messages",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("role", "system")
                            .put("content", SYSTEM_PROMPT),
                    )
                    .put(
                        JSONObject()
                            .put("role", "user")
                            .put("content", chunk),
                    ),
            )
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(requestJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            return client.executeCancellable(request) { response ->
                val body = response.readBodyTextBounded()
                if (!response.isSuccessful) {
                    val retryable = response.code == 429 || response.code in 500..599
                    throw ChunkRequestException(formatHttpError(response.code, body), retryable = retryable)
                }
                parseResponseWithMeta(body)
            }
        } catch (e: InterruptedIOException) {
            throw ChunkRequestException("AI 请求超时（超过 90 秒），请检查网络或缩小文件后重试", retryable = true)
        } catch (e: IOException) {
            throw ChunkRequestException("AI 网络连接失败，请检查网络后重试", retryable = true)
        }
    }

    private fun formatHttpError(code: Int, body: String): String {
        val serverMessage = runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONObject("error")
            ?.optString("message")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::redactKey)
            ?.take(120)
        return when (code) {
            in 300..399 -> "AI 请求失败：HTTP $code（服务返回重定向，已中止）"
            401, 403 -> "AI 认证失败（HTTP $code）：API Key 无效或未授权，请检查设置"
            402 -> "AI 账户余额不足（HTTP 402），请充值后重试"
            429 -> "AI 请求过于频繁（HTTP 429），请稍后重试"
            in 500..599 -> "AI 服务端繁忙或异常（HTTP $code），请稍后重试"
            else -> "AI 请求失败：HTTP $code" + (serverMessage?.let { "（$it）" } ?: "")
        }
    }

    internal fun parseResponse(body: String): List<DraftQuestion> =
        parseResponseWithMeta(body).questions

    private fun parseResponseWithMeta(body: String): ChunkParseResult {
        val root = runCatching { JSONObject(body) }.getOrElse {
            throw IllegalStateException("AI 返回内容不是有效 JSON")
        }
        val choices = root.optJSONArray("choices")
            ?: throw IllegalStateException("AI 返回结果缺少 choices 字段")
        if (choices.length() == 0) {
            throw IllegalStateException("AI 未返回有效识别结果")
        }
        val firstChoice = choices.optJSONObject(0)
        val finishReason = firstChoice?.optString("finish_reason").orEmpty()
        val content = firstChoice
            ?.optJSONObject("message")
            ?.optString("content")
            .orEmpty()
        val truncated = finishReason == "length"
        return ChunkParseResult(parseQuestionArray(content, truncatedByLength = truncated), truncated)
    }

    internal fun parseQuestionArray(content: String, truncatedByLength: Boolean = false): List<DraftQuestion> {
        val trimmed = content.trim()
        val cleaned = if (trimmed.startsWith("```")) {
            val withoutOpen = trimmed.removePrefix("```").substringAfter('\n', missingDelimiterValue = "").trimStart()
            if (withoutOpen.endsWith("```")) withoutOpen.removeSuffix("```").trim() else withoutOpen.trim()
        } else {
            trimmed
        }
        if (cleaned.isBlank()) {
            throw IllegalStateException("AI 返回内容为空，未能解析出题目")
        }
        var explicitEmpty = false
        val items: List<JSONObject> = run {
            val objArray = if (cleaned.startsWith("{")) {
                runCatching { JSONObject(cleaned) }.getOrNull()?.optJSONArray("questions")
            } else null
            if (objArray != null) {
                if (objArray.length() == 0) explicitEmpty = true
                (0 until objArray.length()).mapNotNull { objArray.optJSONObject(it) }
            } else {
                val start = cleaned.indexOf('[')
                val end = cleaned.lastIndexOf(']')
                val fullArray = if (start >= 0 && end > start) {
                    runCatching { JSONArray(cleaned.substring(start, end + 1)) }.getOrNull()
                } else null
                if (fullArray != null) {
                    if (fullArray.length() == 0) explicitEmpty = true
                    (0 until fullArray.length()).mapNotNull { fullArray.optJSONObject(it) }
                } else {
                    rescueJsonObjects(cleaned)
                }
            }
        }
        if (explicitEmpty) return emptyList()
        val parsed = items.mapNotNull { item -> toDraftQuestion(item) }
        if (parsed.isEmpty()) {
            throw IllegalStateException(
                if (truncatedByLength) {
                    "AI 输出过长被截断，未能解析出题目"
                } else {
                    "AI 返回内容格式异常或被截断，未能解析出题目"
                },
            )
        }
        val orderCounters = mutableMapOf<String, Int>()
        return parsed.map { draft ->
            val key = draft.draftGroupKey ?: return@map draft
            val order = orderCounters.getOrDefault(key, 0)
            orderCounters[key] = order + 1
            draft.copy(groupOrder = order)
        }
    }

    private fun toDraftQuestion(item: JSONObject): DraftQuestion? {
        val stem = redactKey(item.optString("stem").trim())
        if (stem.isBlank()) return null
        val rawAnswer = redactKey(item.optString("answer").trim())
        val type = parseType(item.optString("type"), rawAnswer)
        val options = parseOptionsArray(item.optJSONArray("options"))
        val rawGroupKey = if (item.isNull("groupKey")) "" else redactKey(item.optString("groupKey").trim())
        val rawGroupType = if (item.isNull("groupType")) "" else item.optString("groupType").trim().uppercase()
        val parsedGroupType = QuestionGroupType.entries.firstOrNull { it.name == rawGroupType }
        val rawSharedStem = if (item.isNull("sharedStem")) "" else redactKey(item.optString("sharedStem").trim())
        val rawSharedOptions = parseOptionsArray(item.optJSONArray("sharedOptions"))
        val validGroup = rawGroupKey.isNotBlank() && parsedGroupType != null && (
            (parsedGroupType == QuestionGroupType.SHARED_STEM && rawSharedStem.isNotBlank()) ||
                (parsedGroupType == QuestionGroupType.SHARED_OPTIONS && rawSharedOptions.size >= 2)
            )
        val normalizedAnswer = AnswerNormalizer.normalizeForStorage(type, rawAnswer)
        val returnedReasons = item.optJSONArray("reviewReasons")?.let { reasons ->
            buildList {
                for (reasonIndex in 0 until reasons.length()) {
                    val reason = redactKey(reasons.optString(reasonIndex).trim())
                    if (reason.isNotBlank()) add(reason)
                }
            }
        }.orEmpty()
        val tags = when (val rawTags = item.opt("tags")) {
            is JSONArray -> (0 until rawTags.length())
                .mapNotNull { i -> redactKey(rawTags.optString(i).trim()).takeIf { it.isNotBlank() } }
                .joinToString("、")
                .takeIf { it.isNotBlank() }
            is String -> redactKey(rawTags.trim()).takeIf { it.isNotBlank() && it != "null" }
            else -> null
        }
        return DraftQuestion(
            sourceNumber = redactKey(item.optString("sourceNumber").trim()),
            type = type,
            stem = stem,
            options = options,
            answer = normalizedAnswer,
            explanation = redactKey(item.optString("explanation").trim()),
            tags = tags,
            confidence = item.optDouble("confidence", 0.6).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.6,
            needsReview = true,
            reviewReasons = (returnedReasons + "AI 识别结果，请人工确认").distinct(),
            rawSnippet = redactKey(item.toString()),
            draftGroupKey = if (validGroup) rawGroupKey else null,
            groupType = if (validGroup) parsedGroupType else null,
            sharedStem = if (validGroup) rawSharedStem.takeIf { it.isNotBlank() } else null,
            sharedOptions = if (validGroup && parsedGroupType == QuestionGroupType.SHARED_OPTIONS) rawSharedOptions else emptyList(),
        )
    }

    private fun parseOptionsArray(optionsArray: JSONArray?): List<QuestionOption> {
        if (optionsArray == null) return emptyList()
        return buildList {
            for (optionIndex in 0 until optionsArray.length()) {
                val option = optionsArray.optJSONObject(optionIndex) ?: continue
                val label = option.optString("label").trim().uppercase()
                val text = redactKey(option.optString("text").trim())
                if (label.isNotBlank() && text.isNotBlank()) {
                    add(QuestionOption(label.take(1), text))
                }
            }
        }
    }

    private fun redactKey(value: String): String =
        value.replace(apiKey, "[已隐藏]")

    private fun parseType(rawType: String, rawAnswer: String): QuestionType {
        val normalized = rawType.uppercase()
        return when {
            "MULTI" in normalized || "多选" in rawType -> QuestionType.MULTI
            "JUDGE" in normalized || "判断" in rawType -> QuestionType.JUDGE
            "FILL" in normalized || "填空" in rawType -> QuestionType.FILL
            "ESSAY" in normalized || "问答" in rawType || "简答" in rawType -> QuestionType.ESSAY
            "SINGLE" in normalized || "单选" in rawType -> QuestionType.SINGLE
            AnswerNormalizer.normalizeJudge(rawAnswer) != null -> QuestionType.JUDGE
            AnswerNormalizer.normalizeLetters(rawAnswer).length > 1 -> QuestionType.MULTI
            else -> QuestionType.SINGLE
        }
    }

    internal companion object {
        const val MAX_INPUT_CHARS = 120_000
        const val MAX_CHUNK_CHARS = 3_500
        const val MAX_OUTPUT_TOKENS = 8_192
        const val DEFAULT_CHUNK_RETRIES = 1
        const val DEFAULT_RETRY_DELAY_MS = 800L
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val QUESTION_START_REGEX = Regex(
            "(?m)^[ \t]*(?:第\\s*\\d+\\s*题|(?:\\d+|[一二三四五六七八九十]+)\\s*[.、．)）]|[(（]\\s*\\d+\\s*[)）])",
        )
        val PARAGRAPH_BREAK_REGEX = Regex("\\r?\\n[ \t]*\\r?\\n+")
        const val SYSTEM_PROMPT = """
你是题库结构化助手。请把用户提供的教材或试卷题目整理为 JSON 对象，格式固定为：
{"questions": [ ... ]}
不得编造答案。每个元素字段：sourceNumber, type(SINGLE/MULTI/JUDGE/FILL/ESSAY), stem,
options(label/text 数组，最多 A-H), answer, explanation, tags, confidence(0-1),
needsReview, reviewReasons，以及可选题组字段：
groupKey(同组唯一标识字符串), groupType(SHARED_STEM/SHARED_OPTIONS), sharedStem(共享题干/材料), sharedOptions(B型配伍题或X型配对题共享备选答案 label/text 数组)。
X型配对题（多选配伍题，共用一组备选答案且子题为多选）：请设置 groupType="SHARED_OPTIONS"、共享同一 groupKey、填写 sharedOptions，并将每道子题的 type 设为 "MULTI"（子题 options 可留空数组，answer 为排序后的多选字母串如 "ACD"）。
普通单题请省略题组字段或置 null。
多选答案使用排序后的字母串，判断题答案用 true/false，填空题与问答题保留答案原文或要点；
如果原文中没有给出答案，请将 answer 留空字符串并在 reviewReasons 中说明「缺少答案」。
无法确定的题目仍需输出，并在 reviewReasons 中说明。
只返回合法 JSON 对象，不要 Markdown 代码围栏或额外解释。
"""

        fun splitTextIntoChunks(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
            if (text.length <= maxChars) return listOf(text)
            val questionBoundaries = QUESTION_START_REGEX.findAll(text).map { it.range.first }.toList()
            val paragraphBoundaries = PARAGRAPH_BREAK_REGEX.findAll(text).map { it.range.last + 1 }.toList()
            val chunks = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                var limit = minOf(start + maxChars, text.length)
                if (limit < text.length &&
                    Character.isHighSurrogate(text[limit - 1]) &&
                    Character.isLowSurrogate(text[limit])
                ) {
                    limit--
                }
                val boundary = if (limit == text.length) {
                    limit
                } else {
                    questionBoundaries.lastOrNull { it > start && it <= limit && text.substring(start, it).isNotBlank() }
                        ?: paragraphBoundaries.lastOrNull { it > start && it <= limit && text.substring(start, it).isNotBlank() }
                        ?: text.lastIndexOf('\n', limit - 1).takeIf { it > start && text.substring(start, it + 1).isNotBlank() }?.plus(1)
                        ?: limit
                }
                text.substring(start, boundary).trim().takeIf { it.isNotEmpty() }?.let(chunks::add)
                start = boundary
            }
            return chunks
        }

        fun rescueJsonObjects(text: String): List<JSONObject> {
            val result = mutableListOf<JSONObject>()
            val start = text.indexOf('[').takeIf { it >= 0 } ?: 0
            var inString = false
            var escape = false
            var depth = 0
            var objStart = -1
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escape) {
                        escape = false
                    } else if (c == '\\') {
                        escape = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> {
                            if (depth == 0) objStart = i
                            depth++
                        }
                        '}' -> {
                            if (depth > 0) {
                                depth--
                                if (depth == 0 && objStart >= 0) {
                                    runCatching { JSONObject(text.substring(objStart, i + 1)) }
                                        .getOrNull()
                                        ?.let(result::add)
                                    objStart = -1
                                }
                            }
                        }
                    }
                }
            }
            return result
        }

    fun defaultHttpClient(): OkHttpClient = SharedHttp.base.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
    }
}
