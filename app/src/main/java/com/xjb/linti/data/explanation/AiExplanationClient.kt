package com.xjb.linti.data.explanation

import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.aigeneration.StreamingSecretRedactor
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.awaitResponse
import com.xjb.linti.data.net.readBodyTextBounded
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.data.prefs.SettingsStore
import com.xjb.linti.domain.Question
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

enum class AiExplanationError(val message: String, val needsSettings: Boolean = false) {
    NOT_CONFIGURED("尚未配置 AI", true),
    INVALID_CONFIGURATION("AI 配置无效", true),
    HTTPS_REQUIRED("AI 地址必须使用 HTTPS", true),
    UNAUTHORIZED("AI 认证失败（401/403）"),
    TIMEOUT("AI 请求超时"),
    NETWORK("网络请求失败"),
    RESPONSE("AI 返回格式错误或内容为空"),
    SERVER("AI 服务请求失败"),
    QUESTION_MISSING("题目已删除"),
}

class AiExplanationException(
    val reason: AiExplanationError,
    val detailMessage: String? = null,
) : Exception(detailMessage?.takeIf { it.isNotBlank() } ?: reason.message)

internal const val DEFAULT_RETRY_MAX_ATTEMPTS = 2
internal const val DEFAULT_RETRY_BASE_DELAY_MS = 300L
private const val MAX_ERROR_BODY_BYTES = 64 * 1024
private const val MAX_ERROR_SUMMARY_CHARS = 120
private const val MAX_SSE_BYTES = 8 * 1024 * 1024

internal fun redactSecret(text: String, secret: String): String =
    AiEndpointValidator.redactSecret(text, secret)

internal fun extractServerErrorSummary(
    bodyText: String,
    apiKey: String,
    maxChars: Int = MAX_ERROR_SUMMARY_CHARS,
): String? {
    if (bodyText.isBlank()) return null
    val parsedMessage = runCatching {
        val json = JSONObject(bodyText)
        json.optJSONObject("error")?.optString("message", "")?.takeIf { it.isNotBlank() }
            ?: json.optString("message", "").takeIf { it.isNotBlank() }
    }.getOrNull()
    val candidate = (parsedMessage ?: bodyText).replace(Regex("\\s+"), " ").trim()
    if (candidate.isEmpty()) return null
    return redactSecret(candidate, apiKey).take(maxChars)
}

internal fun mapHttpError(code: Int, bodyText: String, apiKey: String): AiExplanationException {
    val summary = if (code in 300..399) null else extractServerErrorSummary(bodyText, apiKey)
    val suffix = summary?.let { "：$it" }.orEmpty()
    return when {
        code == 401 || code == 403 -> AiExplanationException(
            AiExplanationError.UNAUTHORIZED,
            "AI 认证失败（HTTP $code），请检查 API Key 或访问权限$suffix",
        )
        code == 400 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 请求参数有误（HTTP 400）$suffix",
        )
        code == 402 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 账户余额不足（HTTP 402），请充值后重试$suffix",
        )
        code == 429 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 请求过于频繁或触发限流（HTTP 429），请稍后重试$suffix",
        )
        code == 500 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 服务内部错误（HTTP 500），请稍后重试$suffix",
        )
        code == 503 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 服务暂时不可用（HTTP 503），请稍后重试$suffix",
        )
        code in 300..399 -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 接口返回重定向（HTTP $code），已拒绝跳转，请检查接口地址",
        )
        else -> AiExplanationException(
            AiExplanationError.SERVER,
            "AI 服务请求失败（HTTP $code）$suffix",
        )
    }
}

internal fun isRetryableStatus(code: Int): Boolean = code == 429 || code == 503

internal suspend fun <T> executeWithRetry(
    client: OkHttpClient,
    request: Request,
    apiKey: String,
    maxRetries: Int = DEFAULT_RETRY_MAX_ATTEMPTS,
    retryDelayMs: Long = DEFAULT_RETRY_BASE_DELAY_MS,
    onResponse: suspend (Response) -> T,
): T {
    var attempt = 0
    while (true) {
        val response = try {
            client.awaitResponse(request)
        } catch (e: IOException) {
            throw AiExplanationException(
                if (e is InterruptedIOException) AiExplanationError.TIMEOUT else AiExplanationError.NETWORK,
            )
        }
        if (isRetryableStatus(response.code) && attempt < maxRetries) {
            val retryAfterMs = AiEndpointValidator.parseRetryAfterMs(response.header("Retry-After"))
            response.close()
            val delayMs = retryAfterMs ?: (retryDelayMs * (1L shl attempt))
            if (delayMs > 0L) delay(delayMs)
            attempt++
            continue
        }
        return try {
            response.use { res ->
                if (res.code == 401 || res.code == 403 || !res.isSuccessful) {
                    val errorBody = runCatching { res.readBodyTextBounded(MAX_ERROR_BODY_BYTES) }.getOrDefault("")
                    throw mapHttpError(res.code, errorBody, apiKey)
                }
                onResponse(res)
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw AiExplanationException(
                if (e is InterruptedIOException) AiExplanationError.TIMEOUT else AiExplanationError.NETWORK,
            )
        }
    }
}

// 普通类避免默认 toString 把密钥写入日志。
/** 规范化 OpenAI 兼容 Base URL：若用户粘贴了完整 /chat/completions 端点则自动还原为 Base URL。 */
fun normalizeOpenAiBaseUrl(raw: String): String = AiEndpointValidator.normalizeBaseUrl(raw)

class AiExplanationConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val provider: String,
    val reasoningEffort: AiExplanationReasoningEffort = AiExplanationReasoningEffort.HIGH,
) {
    val endpoint: String get() = "${normalizeOpenAiBaseUrl(baseUrl).trimEnd('/')}/chat/completions"
}

fun explanationConfig(settings: SettingsStore): AiExplanationConfig {
    val snapshot = settings.snapshot()
    val key = settings.apiKeyForRequest().trim()
    // 只填 Key 即可用：空地址兜底官方 DeepSeek，模型默认 deepseek-flash（保留原始尾部斜杠供官方地址严格校验）
    val configuredBase = AiEndpointValidator.normalizeBaseUrl(snapshot.baseUrl)
        .ifBlank { AiEndpointValidator.OFFICIAL_BASE_URL }
    if (key.isBlank()) throw AiExplanationException(AiExplanationError.NOT_CONFIGURED)
    if (!configuredBase.startsWith("https://", ignoreCase = true)) {
        throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
    }
    if (AiEndpointValidator.parseValidHttpsUrl(configuredBase) == null || !AiEndpointValidator.isValidApiKeyFormat(key)) {
        throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
    }
    val model = snapshot.model.trim().ifBlank {
        AiEndpointValidator.defaultModel(snapshot.provider, configuredBase)
    }
    if (model == key || (key.length >= 8 && (model.contains(key) || configuredBase.contains(key)))) {
        throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
    }
    return AiExplanationConfig(configuredBase, key, model, snapshot.provider.name, snapshot.aiExplanationReasoningEffort)
}

enum class AiFollowUpRole(val apiValue: String) {
    USER("user"),
    ASSISTANT("assistant"),
}

data class AiFollowUpTurn(
    val role: AiFollowUpRole,
    val content: String,
)

interface AiExplanationClient {
    suspend fun explain(question: Question, config: AiExplanationConfig): String

    suspend fun explainStream(
        question: Question,
        config: AiExplanationConfig,
        onDelta: ((String) -> Unit)? = null,
    ): String {
        val result = explain(question, config)
        if (onDelta != null && result.isNotEmpty()) onDelta(result)
        return result
    }

    suspend fun askFollowUp(
        question: Question,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        config: AiExplanationConfig,
    ): String {
        throw AiExplanationException(AiExplanationError.SERVER)
    }

    suspend fun askFollowUpStream(
        question: Question,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        config: AiExplanationConfig,
        onDelta: ((String) -> Unit)? = null,
    ): String {
        val result = askFollowUp(question, baseExplanation, history, userQuestion, config)
        if (onDelta != null && result.isNotEmpty()) onDelta(result)
        return result
    }
}

// 官方 DeepSeek 要求显式 thinking 开关：关闭时配 temperature，开启时配 reasoning_effort；
// 自定义接口不假设支持该字段，完全不发送。
internal fun putDeepSeekThinking(body: JSONObject, effort: AiExplanationReasoningEffort) {
    if (effort == AiExplanationReasoningEffort.NONE) {
        body.put("thinking", JSONObject().put("type", "disabled"))
        body.put("temperature", 0.1)
    } else {
        body.put("thinking", JSONObject().put("type", "enabled"))
        body.put("reasoning_effort", effort.apiValue)
    }
}

class OpenAiExplanationClient(
    httpClient: OkHttpClient = SharedHttp.base.newBuilder()
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build(),
    private val maxRetries: Int = DEFAULT_RETRY_MAX_ATTEMPTS,
    private val retryDelayMs: Long = DEFAULT_RETRY_BASE_DELAY_MS,
) : AiExplanationClient {
    // 不允许重定向带走 Authorization，尤其不能降级到 HTTP。
    private val client = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    override suspend fun explain(question: Question, config: AiExplanationConfig): String =
        explainStream(question, config, onDelta = null)

    override suspend fun explainStream(
        question: Question,
        config: AiExplanationConfig,
        onDelta: ((String) -> Unit)?,
    ): String = withContext(Dispatchers.IO) {
        val questionJson = buildQuestionJson(question)
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            .put(JSONObject().put("role", "user").put("content", questionJson.toString()))
        executeChatCompletion(messages, config, onDelta = onDelta)
    }

    override suspend fun askFollowUp(
        question: Question,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        config: AiExplanationConfig,
    ): String = askFollowUpStream(
        question = question,
        baseExplanation = baseExplanation,
        history = history,
        userQuestion = userQuestion,
        config = config,
        onDelta = null,
    )

    override suspend fun askFollowUpStream(
        question: Question,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        config: AiExplanationConfig,
        onDelta: ((String) -> Unit)?,
    ): String = withContext(Dispatchers.IO) {
        val trimmedQuestion = userQuestion.trim()
        if (trimmedQuestion.isBlank()) throw AiExplanationException(AiExplanationError.RESPONSE)
        val contextJson = buildQuestionJson(question).apply {
            val cleanBase = baseExplanation?.trim().orEmpty()
            if (cleanBase.isNotEmpty()) put("aiExplanation", cleanBase)
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", FOLLOW_UP_SYSTEM_PROMPT))
            .put(JSONObject().put("role", "user").put("content", "题目上下文：${contextJson}"))
        history.forEach { turn ->
            val content = turn.content.trim()
            if (content.isNotEmpty()) {
                messages.put(JSONObject().put("role", turn.role.apiValue).put("content", content))
            }
        }
        messages.put(JSONObject().put("role", AiFollowUpRole.USER.apiValue).put("content", trimmedQuestion))
        executeChatCompletion(messages, config, onDelta = onDelta)
    }

    internal fun buildQuestionJson(question: Question): JSONObject = JSONObject()
        .put("type", question.type.label)
        .put("stem", question.stem)
        .put("options", JSONArray().apply {
            question.options.forEach { put(JSONObject().put("label", it.label).put("text", it.text)) }
        })
        .put("answer", question.answer)
        .put("explanation", question.explanation)
        .apply {
            question.groupType?.let { put("groupType", it.name) }
            val sharedStem = question.sharedStem?.trim()
            if (!sharedStem.isNullOrEmpty()) put("sharedStem", sharedStem)
            if (question.sharedOptions.isNotEmpty()) {
                put("sharedOptions", JSONArray().apply {
                    question.sharedOptions.forEach { put(JSONObject().put("label", it.label).put("text", it.text)) }
                })
            }
        }

    private suspend fun executeChatCompletion(
        messages: JSONArray,
        config: AiExplanationConfig,
        onDelta: ((String) -> Unit)? = null,
    ): String {
        val url = AiEndpointValidator.parseValidHttpsEndpoint(config.endpoint)
            ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (config.apiKey.isBlank()) throw AiExplanationException(AiExplanationError.NOT_CONFIGURED)
        if (!AiEndpointValidator.isValidApiKeyFormat(config.apiKey)) {
            throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
        }
        val body = JSONObject()
            .put("model", config.model)
            .apply {
                if (AiEndpointValidator.isOfficialDeepSeekBaseUrl(config.baseUrl)) {
                    putDeepSeekThinking(this, config.reasoningEffort)
                    put("max_tokens", config.reasoningEffort.explanationMaxTokens)
                } else if (config.reasoningEffort == AiExplanationReasoningEffort.NONE) {
                    put("temperature", 0.1)
                }
                if (onDelta != null) put("stream", true)
            }
            .put("messages", messages)
        val requestBuilder = Request.Builder().url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (onDelta != null) {
            requestBuilder.header("Accept", "text/event-stream")
        }
        return executeWithRetry(
            client = client,
            request = requestBuilder.build(),
            apiKey = config.apiKey,
            maxRetries = maxRetries,
            retryDelayMs = retryDelayMs,
        ) { response ->
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if (onDelta != null && contentType.contains("text/event-stream")) {
                return@executeWithRetry readSseStream(response, config.apiKey, onDelta)
            }
            val responseBody = response.readBodyTextBounded()
            if (onDelta != null && looksLikeSseBody(responseBody)) {
                return@executeWithRetry parseSseBody(responseBody, config.apiKey, onDelta)
            }
            val content = parseStandardContent(responseBody, config.apiKey)
            if (onDelta != null) onDelta(content)
            content
        }
    }

    private fun parseStandardContent(responseBody: String, apiKey: String): String {
        val content = try {
            val root = JSONObject(responseBody)
            val firstChoice = root.optJSONArray("choices")?.optJSONObject(0)
            val message = firstChoice?.optJSONObject("message")
            val text = redactSecret((message?.opt("content") as? String).orEmpty(), apiKey).trim()
            if (text.isNotBlank() && firstChoice?.optString("finish_reason") == "length") {
                "$text$TRUNCATION_WARNING_SUFFIX"
            } else {
                text
            }
        } catch (_: Exception) {
            throw AiExplanationException(AiExplanationError.RESPONSE)
        }
        if (content.isBlank()) throw AiExplanationException(AiExplanationError.RESPONSE)
        return content
    }

    private fun looksLikeSseBody(body: String): Boolean {
        val firstNonEmpty = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return false
        return firstNonEmpty.startsWith("data:") || firstNonEmpty.startsWith("event:")
    }

    private suspend fun parseSseBody(
        rawBody: String,
        apiKey: String,
        onDelta: (String) -> Unit,
    ): String {
        val total = StringBuilder()
        val redactor = StreamingSecretRedactor(apiKey, onDelta)
        val truncated = BooleanArray(1)
        for (line in rawBody.lineSequence()) {
            currentCoroutineContext().ensureActive()
            if (!consumeSseLine(line, apiKey, total, redactor, truncated)) break
        }
        if (truncated[0] && total.isNotBlank()) {
            total.append(TRUNCATION_WARNING_SUFFIX)
            redactor.accept(TRUNCATION_WARNING_SUFFIX)
        }
        redactor.flush()
        val content = redactSecret(total.toString(), apiKey).trim()
        if (content.isBlank()) throw AiExplanationException(AiExplanationError.RESPONSE)
        return content
    }

    private suspend fun readSseStream(
        response: Response,
        apiKey: String,
        onDelta: (String) -> Unit,
    ): String {
        val body = response.body ?: throw AiExplanationException(AiExplanationError.RESPONSE)
        val total = StringBuilder()
        val redactor = StreamingSecretRedactor(apiKey, onDelta)
        val truncated = BooleanArray(1)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { response.close() }
            }
        }
        try {
            var bytesRead = 0
            body.byteStream().buffered().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val (line, consumed) = readLineBoundedUtf8(input, MAX_SSE_BYTES - bytesRead) ?: break
                    bytesRead += consumed
                    if (!consumeSseLine(line, apiKey, total, redactor, truncated)) break
                }
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancelHandle?.dispose()
        }
        if (truncated[0] && total.isNotBlank()) {
            total.append(TRUNCATION_WARNING_SUFFIX)
            redactor.accept(TRUNCATION_WARNING_SUFFIX)
        }
        redactor.flush()
        val content = redactSecret(total.toString(), apiKey).trim()
        if (content.isBlank()) throw AiExplanationException(AiExplanationError.RESPONSE)
        return content
    }

    /** 按字节上限读取单行 UTF-8 文本，防止无换行符的超大载荷耗尽内存。 */
    private fun readLineBoundedUtf8(input: InputStream, remainingBytes: Int): Pair<String, Int>? {
        if (remainingBytes < 0) throw IOException("响应体积超过上限")
        val lineBytes = ByteArrayOutputStream()
        var consumed = 0
        var sawAnyByte = false
        while (true) {
            val next = input.read()
            if (next < 0) {
                return if (!sawAnyByte) null else lineBytes.toString(Charsets.UTF_8.name()) to consumed
            }
            sawAnyByte = true
            consumed++
            if (consumed > remainingBytes) {
                throw IOException("响应体积超过上限")
            }
            if (next == '\n'.code) {
                val raw = lineBytes.toByteArray()
                val length = if (raw.isNotEmpty() && raw.last() == '\r'.code.toByte()) raw.size - 1 else raw.size
                return String(raw, 0, length, Charsets.UTF_8) to consumed
            }
            if (next == '\r'.code) {
                input.mark(1)
                val following = input.read()
                if (following == '\n'.code) {
                    consumed++
                    if (consumed > remainingBytes) {
                        throw IOException("响应体积超过上限")
                    }
                } else if (following >= 0) {
                    input.reset()
                }
                return lineBytes.toString(Charsets.UTF_8.name()) to consumed
            }
            lineBytes.write(next)
        }
    }

    /** 返回 false 表示遇到 `[DONE]` 终止符。单条损坏 JSON 行直接跳过，不中断整个流式响应。 */
    private fun consumeSseLine(
        rawLine: String,
        apiKey: String,
        total: StringBuilder,
        redactor: StreamingSecretRedactor,
        truncated: BooleanArray,
    ): Boolean {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith(":") || line.startsWith("event:") || line.startsWith("id:") || line.startsWith("retry:")) {
            return true
        }
        if (!line.startsWith("data:")) return true
        val payload = line.removePrefix("data:").trim()
        if (payload == "[DONE]") return false
        val root = try {
            JSONObject(payload)
        } catch (_: Exception) {
            // Skip a single malformed SSE event line rather than discarding the entire stream.
            return true
        }
        root.optJSONObject("error")?.let {
            val summary = extractServerErrorSummary(payload, apiKey)
            throw AiExplanationException(
                AiExplanationError.SERVER,
                "AI 流式服务返回错误${summary?.let { "：$it" }.orEmpty()}",
            )
        }
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
        if (choice?.optString("finish_reason") == "length") {
            truncated[0] = true
        }
        // 仅读取 content 字段，绝不把 reasoning_content 暴露给用户
        val delta = (choice?.optJSONObject("delta")?.opt("content") as? String)
            ?: (choice?.optJSONObject("message")?.opt("content") as? String)
        if (!delta.isNullOrEmpty()) {
            total.append(delta)
            redactor.accept(delta)
        }
        return true
    }

    private companion object {
        const val TRUNCATION_WARNING_SUFFIX = "\n\n> 提示：AI 输出达到长度上限被截断，可降低思考强度或追问继续补充。"
        const val SYSTEM_PROMPT = "请依据给定的标准答案解释本题，不要更改答案。说明正确答案为什么成立；有选项时说明其他选项为什么不对，没有选项时解释关键知识点。使用中文作答，控制在 3–6 句，可以使用选项内容。\n\n输出请使用如下 Markdown 结构：\n### 考点定位\n简要指出考查知识点。\n### 逐项分析\n有选项时逐条使用 `- **A**：...` 格式说明；无选项时概述得分要点。\n### 速记口诀\n给出简短易记的口诀或总结。"
        const val FOLLOW_UP_SYSTEM_PROMPT = "你是刷题解析助手。请依据给定的题目、标准答案与已有解析，围绕学生的追问直接作答，不要更改标准答案。使用简洁清晰的中文回答，可用短列表或记忆口诀帮助理解。"
    }
}
