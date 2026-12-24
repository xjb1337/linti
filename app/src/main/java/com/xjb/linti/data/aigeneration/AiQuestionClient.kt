package com.xjb.linti.data.aigeneration

import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.DEFAULT_RETRY_BASE_DELAY_MS
import com.xjb.linti.data.explanation.DEFAULT_RETRY_MAX_ATTEMPTS
import com.xjb.linti.data.explanation.executeWithRetry
import com.xjb.linti.data.explanation.putDeepSeekThinking
import com.xjb.linti.data.explanation.redactSecret
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.readBodyTextBounded
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface AiQuestionSource {
    data class Topic(val text: String) : AiQuestionSource
    data class References(val questions: List<Question>) : AiQuestionSource
}

interface AiQuestionClient {
    suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields>
    suspend fun generate(
        source: AiQuestionSource,
        type: QuestionType,
        count: Int,
        config: AiExplanationConfig,
        avoidStems: List<String>,
    ): List<AiDraftFields> = generate(source, type, count, config)
    suspend fun generate(source: AiQuestionSource, counts: Map<QuestionType, Int>, config: AiExplanationConfig): List<AiDraftFields> {
        val active = counts.filterValues { it > 0 }
        require(active.isNotEmpty())
        return active.flatMap { (type, count) -> generate(source, type, count, config) }
    }
    suspend fun generate(
        source: AiQuestionSource,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
        config: AiExplanationConfig,
    ): List<AiDraftFields> {
        if (xPairGroupCount <= 0) return generate(source, counts, config)
        throw UnsupportedOperationException("当前客户端不支持 X 型配对出题")
    }
    suspend fun generate(
        source: AiQuestionSource,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
        config: AiExplanationConfig,
        avoidStems: List<String>,
    ): List<AiDraftFields> = generate(source, counts, xPairGroupCount, config)
    suspend fun generateMaterial(batch: MaterialBatch, config: AiExplanationConfig): List<AiDraftFields> =
        throw UnsupportedOperationException()
    suspend fun generateMaterial(batch: MaterialBatch, xPairGroupCount: Int, config: AiExplanationConfig): List<AiDraftFields> {
        if (xPairGroupCount <= 0) return generateMaterial(batch, config)
        throw UnsupportedOperationException("当前客户端不支持 X 型配对材料出题")
    }
}

class OpenAiQuestionClient(
    httpClient: OkHttpClient = SharedHttp.base.newBuilder()
        .callTimeout(120, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build(),
    private val maxRetries: Int = DEFAULT_RETRY_MAX_ATTEMPTS,
    private val retryDelayMs: Long = DEFAULT_RETRY_BASE_DELAY_MS,
) : AiQuestionClient {
    private val client = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

    private fun extractChoiceContent(responseBody: String): String {
        val choice = JSONObject(responseBody).optJSONArray("choices")?.optJSONObject(0)
            ?: throw AiExplanationException(AiExplanationError.RESPONSE)
        if (choice.optString("finish_reason") == "length") {
            throw AiExplanationException(
                AiExplanationError.RESPONSE,
                "AI 输出被截断（达到长度上限），请减少单次生成题数或降低思考强度后重试",
            )
        }
        val message = choice.optJSONObject("message")
        return (message?.opt("content") as? String) ?: throw AiExplanationException(AiExplanationError.RESPONSE)
    }

    override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
        generate(source, type, count, config, emptyList())

    override suspend fun generate(
        source: AiQuestionSource,
        type: QuestionType,
        count: Int,
        config: AiExplanationConfig,
        avoidStems: List<String>,
    ): List<AiDraftFields> = withContext(Dispatchers.IO) {
        require(type in listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE) && count in 1..10)
        val url = AiEndpointValidator.parseValidHttpsEndpoint(config.endpoint)
            ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (config.apiKey.isBlank()) throw AiExplanationException(AiExplanationError.NOT_CONFIGURED)
        if (!AiEndpointValidator.isValidApiKeyFormat(config.apiKey)) {
            throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
        }
        val input = JSONObject().put("type", type.name).put("count", count)
        attachAvoidStems(input, avoidStems)
        when (source) {
            is AiQuestionSource.Topic -> { require(source.text.isNotBlank()); input.put("topic", source.text.trim()) }
            is AiQuestionSource.References -> {
                require(source.questions.size in 1..5)
                input.put("references", JSONArray().apply { source.questions.forEach { q ->
                    put(JSONObject().put("stem", q.stem).put("options", JSONArray().apply {
                        q.options.forEach { put(JSONObject().put("label", it.label).put("text", it.text)) }
                    }).put("answer", q.answer).put("explanation", q.explanation))
                } })
            }
        }
        val body = JSONObject().put("model", config.model).apply {
            if (AiEndpointValidator.isOfficialDeepSeekBaseUrl(config.baseUrl)) {
                putDeepSeekThinking(this, config.reasoningEffort)
                put("response_format", JSONObject().put("type", "json_object"))
                put("max_tokens", config.reasoningEffort.generationMaxTokens)
            } else if (config.reasoningEffort == AiExplanationReasoningEffort.NONE) {
                put("temperature", 0.1)
            }
        }.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            .put(JSONObject().put("role", "user").put("content", input.toString())))
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${config.apiKey}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        executeWithRetry(
            client = client,
            request = request,
            apiKey = config.apiKey,
            maxRetries = maxRetries,
            retryDelayMs = retryDelayMs,
        ) { response ->
            val responseBody = response.readBodyTextBounded()
            try {
                val rawContent = extractChoiceContent(responseBody)
                val content = stripJsonFenceIfNeeded(rawContent)
                StrictJson.check(content)
                val tokener = org.json.JSONTokener(content)
                val root = tokener.nextValue()
                if (root !is JSONObject || tokener.nextClean() != '\u0000') throw IllegalArgumentException()
                fun redact(value: String) = redactSecret(value, config.apiKey)
                AiDraftCodec.parseResponse(content, count).map { fields ->
                    fields.copy(type = redact(fields.type), stem = redact(fields.stem),
                        options = fields.options.map { it.copy(label = redact(it.label), text = redact(it.text)) },
                        answer = redact(fields.answer), explanation = redact(fields.explanation), expectedType = type.name)
                }
            } catch (e: AiExplanationException) { throw e }
            catch (_: JSONException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
            catch (_: IllegalArgumentException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
        }
    }

    override suspend fun generate(source: AiQuestionSource, counts: Map<QuestionType, Int>, config: AiExplanationConfig): List<AiDraftFields> =
        generate(source, counts, xPairGroupCount = 0, config = config, avoidStems = emptyList())

    override suspend fun generate(
        source: AiQuestionSource,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
        config: AiExplanationConfig,
    ): List<AiDraftFields> = generate(source, counts, xPairGroupCount, config, emptyList())

    override suspend fun generate(
        source: AiQuestionSource,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
        config: AiExplanationConfig,
        avoidStems: List<String>,
    ): List<AiDraftFields> = withContext(Dispatchers.IO) {
        val active = counts.filterValues { it > 0 }
        val total = active.values.sum()
        require(xPairGroupCount >= 0) { "X 型配对组数不能为负数" }
        require(active.isNotEmpty() || xPairGroupCount > 0) { "请至少选择一种题型或 X 型配对组数" }
        require(active.values.all { it in 1..10 }) { "每种题型单次最多 10 题" }
        if (xPairGroupCount == 0) {
            require(total in 1..20) { "单次出题总数须在 1–20 题之间" }
            if (active.size == 1) {
                val (onlyType, onlyCount) = active.entries.single()
                if (onlyType in listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE)) {
                    return@withContext generate(source, onlyType, onlyCount, config, avoidStems)
                }
            }
        } else {
            val estimate = total + xPairGroupCount * 3
            require(estimate <= MAX_ESTIMATED_QUESTIONS_WITH_XPAIR) {
                "单次预估题数不能超过 $MAX_ESTIMATED_QUESTIONS_WITH_XPAIR 题（当前 $estimate 题）"
            }
        }
        val url = AiEndpointValidator.parseValidHttpsEndpoint(config.endpoint)
            ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (config.apiKey.isBlank()) throw AiExplanationException(AiExplanationError.NOT_CONFIGURED)
        if (!AiEndpointValidator.isValidApiKeyFormat(config.apiKey)) {
            throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
        }
        val countsJson = JSONObject().apply {
            QuestionType.entries.forEach { type ->
                val n = active[type] ?: 0
                if (n > 0) put(type.name, n)
            }
        }
        val input = JSONObject().put("counts", countsJson).apply {
            if (xPairGroupCount > 0) put("xPairGroupCount", xPairGroupCount)
        }
        attachAvoidStems(input, avoidStems)
        when (source) {
            is AiQuestionSource.Topic -> { require(source.text.isNotBlank()); input.put("topic", source.text.trim()) }
            is AiQuestionSource.References -> {
                require(source.questions.size in 1..5)
                input.put("references", JSONArray().apply { source.questions.forEach { q ->
                    put(JSONObject().put("stem", q.stem).put("options", JSONArray().apply {
                        q.options.forEach { put(JSONObject().put("label", it.label).put("text", it.text)) }
                    }).put("answer", q.answer).put("explanation", q.explanation))
                } })
            }
        }
        val systemPrompt = if (xPairGroupCount > 0) MIXED_WITH_XPAIR_SYSTEM_PROMPT else MIXED_SYSTEM_PROMPT
        val body = JSONObject().put("model", config.model).apply {
            if (AiEndpointValidator.isOfficialDeepSeekBaseUrl(config.baseUrl)) {
                putDeepSeekThinking(this, config.reasoningEffort)
                put("response_format", JSONObject().put("type", "json_object"))
                put("max_tokens", config.reasoningEffort.generationMaxTokens)
            } else if (config.reasoningEffort == AiExplanationReasoningEffort.NONE) {
                put("temperature", 0.1)
            }
        }.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", input.toString())))
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${config.apiKey}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        executeWithRetry(
            client = client,
            request = request,
            apiKey = config.apiKey,
            maxRetries = maxRetries,
            retryDelayMs = retryDelayMs,
        ) { response ->
            val responseBody = response.readBodyTextBounded()
            try {
                val rawContent = extractChoiceContent(responseBody)
                val content = stripJsonFenceIfNeeded(rawContent)
                StrictJson.check(content)
                val tokener = org.json.JSONTokener(content)
                val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException()
                if (tokener.nextClean() != '\u0000') throw IllegalArgumentException()
                val result = parseMixedOrMaterialDrafts(
                    root = root,
                    requestedCounts = active,
                    xPairGroupCount = xPairGroupCount,
                    apiKey = config.apiKey,
                    materialText = null,
                    strictUpperBound = xPairGroupCount == 0,
                )
                if (result.isEmpty()) throw IllegalArgumentException()
                result
            } catch (e: AiExplanationException) { throw e }
            catch (_: JSONException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
            catch (_: IllegalArgumentException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
        }
    }

    private fun attachAvoidStems(input: JSONObject, avoidStems: List<String>) {
        val cleaned = AiQuestionBatchPlanner.summarizeAvoidStems(avoidStems)
        if (cleaned.isNotEmpty()) {
            input.put("avoidStems", JSONArray(cleaned))
        }
    }

    override suspend fun generateMaterial(batch: MaterialBatch, config: AiExplanationConfig): List<AiDraftFields> =
        generateMaterial(batch, xPairGroupCount = 0, config = config)

    override suspend fun generateMaterial(
        batch: MaterialBatch,
        xPairGroupCount: Int,
        config: AiExplanationConfig,
    ): List<AiDraftFields> = withContext(Dispatchers.IO) {
        val active = batch.counts.filterValues { it > 0 }
        require(xPairGroupCount >= 0) { "X 型配对组数不能为负数" }
        require(batch.text.isNotBlank() && (active.isNotEmpty() || xPairGroupCount > 0))
        if (xPairGroupCount > 0) {
            val estimate = active.values.sum() + xPairGroupCount * 3
            require(estimate <= MAX_ESTIMATED_QUESTIONS_WITH_XPAIR) {
                "单次预估题数不能超过 $MAX_ESTIMATED_QUESTIONS_WITH_XPAIR 题（当前 $estimate 题）"
            }
        }
        val url = AiEndpointValidator.parseValidHttpsEndpoint(config.endpoint)
            ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (config.apiKey.isBlank()) throw AiExplanationException(AiExplanationError.NOT_CONFIGURED)
        if (!AiEndpointValidator.isValidApiKeyFormat(config.apiKey) || batch.text.contains(config.apiKey)) {
            throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
        }
        val counts = JSONObject().apply { active.forEach { (type, count) -> put(type.name, count) } }
        val input = JSONObject().put("material", batch.text).put("counts", counts).apply {
            if (xPairGroupCount > 0) put("xPairGroupCount", xPairGroupCount)
        }
        val systemPrompt = if (xPairGroupCount > 0) MATERIAL_WITH_XPAIR_PROMPT else MATERIAL_PROMPT
        val body = JSONObject().put("model", config.model).apply {
            if (AiEndpointValidator.isOfficialDeepSeekBaseUrl(config.baseUrl)) {
                putDeepSeekThinking(this, config.reasoningEffort)
                put("max_tokens", config.reasoningEffort.generationMaxTokens)
                put("response_format", JSONObject().put("type", "json_object"))
            } else if (config.reasoningEffort == AiExplanationReasoningEffort.NONE) {
                put("temperature", 0.1)
            }
        }.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", input.toString())))
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${config.apiKey}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        executeWithRetry(
            client = client,
            request = request,
            apiKey = config.apiKey,
            maxRetries = maxRetries,
            retryDelayMs = retryDelayMs,
        ) { response ->
            val responseBody = response.readBodyTextBounded()
            try {
                val rawContent = extractChoiceContent(responseBody)
                val content = stripJsonFenceIfNeeded(rawContent)
                StrictJson.check(content)
                val tokener = org.json.JSONTokener(content)
                val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException()
                if (tokener.nextClean() != '\u0000') throw IllegalArgumentException()
                parseMixedOrMaterialDrafts(
                    root = root,
                    requestedCounts = active,
                    xPairGroupCount = xPairGroupCount,
                    apiKey = config.apiKey,
                    materialText = batch.text,
                    strictUpperBound = false,
                )
            } catch (e: AiExplanationException) { throw e }
            catch (_: JSONException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
            catch (_: IllegalArgumentException) { throw AiExplanationException(AiExplanationError.RESPONSE) }
        }
    }

    private fun parseMixedOrMaterialDrafts(
        root: JSONObject,
        requestedCounts: Map<QuestionType, Int>,
        xPairGroupCount: Int,
        apiKey: String,
        materialText: String?,
        strictUpperBound: Boolean,
    ): List<AiDraftFields> {
        val rawItems = flattenQuestionsFromRoot(root)
        val totalRequestedNormal = requestedCounts.values.sum()
        if (strictUpperBound && rawItems.isEmpty()) {
            throw IllegalArgumentException()
        } else if (xPairGroupCount > 0 && rawItems.isEmpty()) {
            throw IllegalArgumentException()
        }
        // Preserve billed items when model returns slightly more than requested instead of discarding all.
        val boundedRawItems = if (strictUpperBound && rawItems.size > totalRequestedNormal) {
            rawItems.take(totalRequestedNormal)
        } else {
            rawItems
        }
        val propagatedItems = propagateSharedGroupFields(boundedRawItems)
        val remaining = requestedCounts.toMutableMap()
        val seenGroupOrder = linkedMapOf<String, Int>()
        val result = mutableListOf<AiDraftFields>()
        val isMaterial = materialText != null
        fun redact(value: String) = redactSecret(value, apiKey)

        propagatedItems.forEachIndexed { index, obj ->
            val decoded = try {
                AiDraftCodec.decode(obj.toString())
            } catch (_: Exception) {
                // 单条异常不丢弃已计费的其余合法题目
                result += AiDraftFields(
                    material = isMaterial,
                    materialText = materialText.orEmpty(),
                    generationProblem = "题目解析异常",
                )
                return@forEachIndexed
            }
            val type = QuestionType.entries.firstOrNull { it.name == decoded.type }
            val answers = decoded.acceptedAnswers.map { alternatives -> alternatives.map(::redact) }
            val redactedExcerpt = if (decoded.sourceExcerpt.contains(apiKey)) "" else decoded.sourceExcerpt

            if (xPairGroupCount > 0 && decoded.isSharedOptions) {
                val redactedKey = decoded.draftGroupKey?.let(::redact)?.trim()?.takeIf { it.isNotEmpty() }
                val problem: String
                if (decoded.generationProblem.isNotBlank()) {
                    problem = redact(decoded.generationProblem)
                } else if (redactedKey == null) {
                    problem = "缺少配对组标识"
                } else {
                    val groupNumber = seenGroupOrder.getOrPut(redactedKey) { seenGroupOrder.size + 1 }
                    problem = if (groupNumber > xPairGroupCount) "X型配对组数超出要求" else ""
                }
                val order = if (decoded.groupOrder > 0) decoded.groupOrder else index + 1
                result += decoded.copy(
                    type = redact(decoded.type),
                    stem = redact(decoded.stem),
                    options = decoded.options.map { it.copy(label = redact(it.label), text = redact(it.text)) },
                    answer = redact(decoded.answer),
                    explanation = redact(decoded.explanation),
                    sourceExcerpt = redactedExcerpt,
                    acceptedAnswers = answers,
                    material = isMaterial,
                    materialText = materialText.orEmpty(),
                    expectedType = QuestionType.MULTI.name,
                    draftGroupKey = redactedKey,
                    groupType = QuestionGroupType.SHARED_OPTIONS.name,
                    sharedStem = decoded.sharedStem?.let(::redact),
                    sharedOptions = decoded.sharedOptions.map { it.copy(label = redact(it.label), text = redact(it.text)) },
                    groupOrder = order,
                    generationProblem = problem,
                )
            } else {
                val available = if (type == null) 0 else remaining[type] ?: 0
                if (type != null && available > 0) remaining[type] = available - 1
                val problem = when {
                    decoded.generationProblem.isNotBlank() -> redact(decoded.generationProblem)
                    available <= 0 -> "题型或数量不符合要求"
                    else -> ""
                }
                result += decoded.copy(
                    type = redact(decoded.type),
                    stem = redact(decoded.stem),
                    options = decoded.options.map { it.copy(label = redact(it.label), text = redact(it.text)) },
                    answer = if (type == QuestionType.FILL && answers.isNotEmpty()) {
                        answers.joinToString("；") { it.firstOrNull().orEmpty() }
                    } else {
                        redact(decoded.answer)
                    },
                    explanation = redact(decoded.explanation),
                    sourceExcerpt = redactedExcerpt,
                    acceptedAnswers = answers,
                    material = isMaterial,
                    materialText = materialText.orEmpty(),
                    expectedType = if (!isMaterial && type != null && available > 0) type.name else "",
                    draftGroupKey = decoded.draftGroupKey?.let(::redact),
                    groupType = decoded.groupType?.let(::redact),
                    sharedStem = decoded.sharedStem?.let(::redact),
                    sharedOptions = decoded.sharedOptions.map { it.copy(label = redact(it.label), text = redact(it.text)) },
                    generationProblem = problem,
                )
            }
        }

        remaining.forEach { (type, missingCount) ->
            repeat(missingCount) {
                result += AiDraftFields(
                    type = type.name,
                    expectedType = type.name,
                    material = isMaterial,
                    materialText = materialText.orEmpty(),
                    generationProblem = "返回数量不足",
                )
            }
        }

        if (xPairGroupCount > 0) {
            val missingGroups = (xPairGroupCount - seenGroupOrder.size).coerceAtLeast(0)
            for (i in 1..missingGroups) {
                result += AiDraftFields(
                    type = QuestionType.MULTI.name,
                    expectedType = QuestionType.MULTI.name,
                    groupType = QuestionGroupType.SHARED_OPTIONS.name,
                    draftGroupKey = "xpair-missing-$i",
                    groupOrder = 1,
                    material = isMaterial,
                    materialText = materialText.orEmpty(),
                    generationProblem = "返回数量不足",
                )
            }
        }
        return result
    }

    private fun flattenQuestionsFromRoot(root: JSONObject): List<JSONObject> {
        val rawQuestions = root.opt("questions")
        val rawGroups = root.opt("groups")
        val hasQuestionsArray = rawQuestions is JSONArray
        val hasGroupsArray = rawGroups is JSONArray
        if (!hasQuestionsArray && !hasGroupsArray) throw IllegalArgumentException()

        val flattened = mutableListOf<JSONObject>()
        var syntheticGroupSeq = 0

        fun appendGroupObject(groupObj: JSONObject) {
            val nested = (groupObj.opt("questions") as? JSONArray) ?: (groupObj.opt("items") as? JSONArray)
            if (nested == null) {
                flattened += groupObj
                return
            }
            syntheticGroupSeq += 1
            val groupKey = (groupObj.opt("draftGroupKey") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: "xpair-$syntheticGroupSeq"
            val groupType = (groupObj.opt("groupType") as? String)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                ?: QuestionGroupType.SHARED_OPTIONS.name
            val sharedStem = groupObj.opt("sharedStem")
            val sharedOptions = groupObj.opt("sharedOptions")
            val groupExcerpt = groupObj.opt("sourceExcerpt")
            for (j in 0 until nested.length()) {
                val rawChild = nested.optJSONObject(j)
                val child = if (rawChild != null) {
                    JSONObject(rawChild.toString())
                } else {
                    JSONObject().put("_generationProblem", "题目格式异常")
                }
                if (!child.has("draftGroupKey") || child.isNull("draftGroupKey")) child.put("draftGroupKey", groupKey)
                if (!child.has("groupType") || child.isNull("groupType")) child.put("groupType", groupType)
                if ((!child.has("sharedStem") || child.isNull("sharedStem")) && sharedStem != null && sharedStem != JSONObject.NULL) {
                    child.put("sharedStem", sharedStem)
                }
                if ((!child.has("sharedOptions") || child.isNull("sharedOptions")) && sharedOptions is JSONArray) {
                    child.put("sharedOptions", sharedOptions)
                }
                if ((!child.has("groupOrder") || child.isNull("groupOrder")) || child.optInt("groupOrder", 0) <= 0) {
                    child.put("groupOrder", j + 1)
                }
                if (!child.has("options") || child.isNull("options")) {
                    child.put("options", JSONArray())
                }
                if ((!child.has("sourceExcerpt") || child.optString("sourceExcerpt", "").isBlank()) &&
                    groupExcerpt is String && groupExcerpt.isNotBlank()
                ) {
                    child.put("sourceExcerpt", groupExcerpt)
                }
                flattened += child
            }
        }

        if (rawQuestions is JSONArray) {
            for (i in 0 until rawQuestions.length()) {
                val obj = rawQuestions.optJSONObject(i)
                if (obj == null) {
                    flattened += JSONObject().put("_generationProblem", "题目格式异常")
                } else if (obj.opt("questions") is JSONArray || obj.opt("items") is JSONArray) {
                    appendGroupObject(obj)
                } else {
                    flattened += obj
                }
            }
        }
        if (rawGroups is JSONArray) {
            for (i in 0 until rawGroups.length()) {
                val obj = rawGroups.optJSONObject(i)
                if (obj == null) {
                    flattened += JSONObject().put("_generationProblem", "题目格式异常")
                } else {
                    appendGroupObject(obj)
                }
            }
        }
        return flattened
    }

    private fun propagateSharedGroupFields(items: List<JSONObject>): List<JSONObject> {
        val sharedOptionsByKey = mutableMapOf<String, JSONArray>()
        val sharedStemByKey = mutableMapOf<String, String>()
        val groupTypeByKey = mutableMapOf<String, String>()
        val orderCounterByKey = mutableMapOf<String, Int>()

        items.forEach { obj ->
            val key = (obj.opt("draftGroupKey") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val options = obj.optJSONArray("sharedOptions")
            if (options != null && options.length() > 0 && key !in sharedOptionsByKey) {
                sharedOptionsByKey[key] = options
            }
            val stem = (obj.opt("sharedStem") as? String)?.trim()?.takeIf { it.isNotEmpty() }
            if (stem != null && key !in sharedStemByKey) {
                sharedStemByKey[key] = stem
            }
            val type = (obj.opt("groupType") as? String)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            if (type != null && key !in groupTypeByKey) {
                groupTypeByKey[key] = type
            }
        }

        return items.map { raw ->
            val key = (raw.opt("draftGroupKey") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@map raw
            val copy = JSONObject(raw.toString())
            val resolvedType = (copy.opt("groupType") as? String)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                ?: groupTypeByKey[key]
            if (resolvedType != null) copy.put("groupType", resolvedType)
            val existingShared = copy.optJSONArray("sharedOptions")
            if ((existingShared == null || existingShared.length() == 0) && key in sharedOptionsByKey) {
                copy.put("sharedOptions", sharedOptionsByKey.getValue(key))
            }
            if ((copy.opt("sharedStem") as? String).isNullOrBlank() && key in sharedStemByKey) {
                copy.put("sharedStem", sharedStemByKey.getValue(key))
            }
            val seq = (orderCounterByKey[key] ?: 0) + 1
            orderCounterByKey[key] = seq
            if (copy.optInt("groupOrder", 0) <= 0) {
                copy.put("groupOrder", seq)
            }
            copy
        }
    }

    companion object {
        const val MAX_ESTIMATED_QUESTIONS_WITH_XPAIR = 25

        internal fun stripJsonFenceIfNeeded(raw: String): String =
            AiEndpointValidator.stripJsonFenceIfNeeded(raw)

        const val MATERIAL_PROMPT = "你是中文出题助手。只依据用户提供的材料和各题型数量出题，不使用材料以外的题库内容。只返回一个 JSON 对象，不要使用 Markdown 或附加文字。结构为 {\"questions\":[{\"type\":\"SINGLE|MULTI|JUDGE|FILL|ESSAY\",\"stem\":\"题干\",\"options\":[{\"label\":\"A\",\"text\":\"选项内容\"}],\"answer\":\"答案或问答参考要点\",\"acceptedAnswers\":[[\"标准答案\",\"同义写法\"]],\"explanation\":\"解析\",\"sourceExcerpt\":\"材料中的连续原文片段\"}]}。按 counts 指定的题型和数量出题；每题的 sourceExcerpt 必须逐字摘自本批材料。单选和多选有 2–8 个 A–H 选项，答案为选项标签，单选一个、多选至少两个；判断题答案为 true 或 false。填空题用连续下划线表示每个空，acceptedAnswers 按空的顺序列出每空标准答案及可接受同义写法。问答题在 answer 中提供参考答案要点。非选择题 options 为空数组，非填空题 acceptedAnswers 为空数组。每题须提供非空题干和解析。单选和多选的正确答案应在各选项位置中随机均匀分布。"
        const val MATERIAL_WITH_XPAIR_PROMPT = "你是中文出题助手。只依据用户提供的材料、counts 中各普通题型数量和 xPairGroupCount 指定的 X 型配对题组数出题，不使用材料以外的题库内容。只返回一个 JSON 对象，不要使用 Markdown 或附加文字。结构为 {\"questions\":[...]}。普通题项字段：{\"type\":\"SINGLE|MULTI|JUDGE|FILL|ESSAY\",\"stem\":\"题干\",\"options\":[{\"label\":\"A\",\"text\":\"选项内容\"}],\"answer\":\"答案或问答参考要点\",\"acceptedAnswers\":[[\"标准答案\",\"同义写法\"]],\"explanation\":\"解析\",\"sourceExcerpt\":\"材料中的连续原文片段\"}。X 型配对题按组展开写入同一 questions 数组：生成 xPairGroupCount 个 SHARED_OPTIONS 组，每组使用唯一 draftGroupKey（如 \"xpair-1\"、\"xpair-2\"），包含 5 个共用备选选项 sharedOptions（标签 A–E）、可选 sharedStem，以及 2–3 道 type 为 \"MULTI\" 的子题（groupOrder 依次为 1、2、3；options 为空数组 []；groupType 为 \"SHARED_OPTIONS\"；每道子题 answer 为 2–4 个正确选项字母如 \"AC\" 或 \"BDE\"；每道子题均须提供非空 stem、explanation 和逐字摘自材料的 sourceExcerpt）。非选择题 options 为空数组，非填空题 acceptedAnswers 为空数组。单选和多选的正确答案应在各选项位置中随机均匀分布。"
        const val MIXED_SYSTEM_PROMPT = "你是中文出题助手。根据用户给出的主题或参照题，严格按 counts 指定的各题型和数量生成新题，不要照抄参照题；若输入含 avoidStems，请避开这些已生成题目的考点与表述，不要重复出题。只返回一个 JSON 对象，不要使用 Markdown 或附加文字。结构必须为 {\"questions\":[{\"type\":\"SINGLE|MULTI|JUDGE|FILL|ESSAY\",\"stem\":\"题干\",\"options\":[{\"label\":\"A\",\"text\":\"选项内容\"}],\"answer\":\"答案或问答参考要点\",\"acceptedAnswers\":[[\"标准答案\",\"同义写法\"]],\"explanation\":\"解析\"}]}。单选和多选提供 2–8 个标签唯一的 A–H 选项，单选答案为单个选项标签，多选答案为至少两个选项标签的字符串，且正确答案应在各选项位置中随机均匀分布，不要集中在同一位置；判断题 options 为空数组，answer 只能是 true 或 false 字符串；填空题用连续下划线（如 ____）表示每个空，options 为空数组，acceptedAnswers 按空的顺序列出每空标准答案及可接受同义写法；问答题 options 为空数组，在 answer 中提供清晰参考要点。非选择题 options 为空数组，非填空题 acceptedAnswers 为空数组。每题均须提供非空题干和解析。"
        const val MIXED_WITH_XPAIR_SYSTEM_PROMPT = "你是中文出题助手。根据用户给出的主题或参照题，严格按 counts 中各普通题型数量和 xPairGroupCount 指定的 X 型配对题组数生成新题，不要照抄参照题；若输入含 avoidStems，请避开这些已生成题目的考点与表述，不要重复出题。只返回一个 JSON 对象，不要使用 Markdown 或附加文字。结构必须为 {\"questions\":[...]}。普通题项字段：{\"type\":\"SINGLE|MULTI|JUDGE|FILL|ESSAY\",\"stem\":\"题干\",\"options\":[{\"label\":\"A\",\"text\":\"选项内容\"}],\"answer\":\"答案或问答参考要点\",\"acceptedAnswers\":[[\"标准答案\",\"同义写法\"]],\"explanation\":\"解析\"}。X 型配对题按组展开写入同一 questions 数组：生成 xPairGroupCount 个 SHARED_OPTIONS 组，每组使用唯一 draftGroupKey（如 \"xpair-1\"、\"xpair-2\"），包含 5 个共用备选选项 sharedOptions（标签 A–E，内容非空）、可选 sharedStem，以及 2–3 道 type 为 \"MULTI\" 的子题（groupType 为 \"SHARED_OPTIONS\"，groupOrder 依次为 1、2、3，options 为空数组 []，每道子题 answer 为 2–4 个正确选项标签字符串如 \"AC\" 或 \"BDE\"，须提供非空 stem 和 explanation，正确答案应在 A–E 中均匀分布）。单选和多选提供 2–8 个标签唯一的 A–H 选项，判断题 options 为空数组且 answer 只能是 true 或 false，填空题用连续下划线表示每个空且 acceptedAnswers 按空列出答案及同义写法，问答题在 answer 中提供参考要点。非选择题 options 为空数组，非填空题 acceptedAnswers 为空数组。"
        const val SYSTEM_PROMPT = "你是中文出题助手。根据用户给出的主题或参照题，生成指定题型和数量的新题，不要照抄参照题；若输入含 avoidStems，请避开这些已生成题目的考点与表述，不要重复出题。只返回一个 JSON 对象，不要使用 Markdown 或附加文字。结构必须为 {\"questions\":[{\"type\":\"SINGLE|MULTI|JUDGE\",\"stem\":\"题干\",\"options\":[{\"label\":\"A\",\"text\":\"选项内容\"}],\"answer\":\"答案\",\"explanation\":\"解析\"}]}。type 必须等于指定题型；单选和多选提供 2–8 个标签唯一的 A–H 选项，单选答案为一个标签，多选答案为至少两个标签的字符串；判断题 options 为空数组，answer 只能是 true 或 false 字符串。单选和多选的正确答案应在各选项位置中随机均匀分布，不要集中在同一位置。每题均须提供非空题干、答案和解析。"
    }
}
