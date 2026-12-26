package com.xjb.linti.data.import

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.explanation.putDeepSeekThinking
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.executeCancellable
import com.xjb.linti.data.net.readBodyTextBounded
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
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit

class OpenAiCompatibleAiClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String = "gpt-4o-mini",
    httpClient: OkHttpClient = defaultHttpClient(),
    private val maxRetriesPerChunk: Int = DEFAULT_CHUNK_RETRIES,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    private val pdfPageBatchRenderer: ((File, List<Int>) -> List<MultimodalImageInput>)? = null,
) : AiClient {
    private val normalizedBaseUrl = AiEndpointValidator.normalizeBaseUrl(baseUrl).trimEnd('/')
    private val endpoint: String
    private val client = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    init {
        val url = AiEndpointValidator.parseValidHttpsUrl(normalizedBaseUrl)
            ?: throw AiConfigurationException(
                if (!normalizedBaseUrl.startsWith("https://", ignoreCase = true)) {
                    "AI Base URL 必须使用 HTTPS"
                } else {
                    "AI Base URL 无效"
                },
            )
        if (apiKey.isBlank()) {
            throw AiConfigurationException("尚未配置 API Key")
        }
        if (!AiEndpointValidator.isValidApiKeyFormat(apiKey)) {
            throw AiConfigurationException("API Key 格式无效")
        }
        endpoint = "${url.toString().trimEnd('/')}/chat/completions"
    }

    private data class ChunkParseResult(
        val questions: List<DraftQuestion>,
        val truncated: Boolean,
        val pageNumbers: List<Int?> = emptyList(),
        val failures: List<AiParseFailure> = emptyList(),
        val explicitEmpty: Boolean = false,
        val arrayMalformed: Boolean = false,
        val skippedItems: Int = 0,
    )

    private data class RawTextResult(
        val text: String,
        val truncated: Boolean,
    )

    private data class GroupMetadata(
        val groupType: QuestionGroupType,
        val sharedStem: String?,
        val sharedOptions: List<QuestionOption>,
    )

    private data class ParsedOptions(
        val options: List<QuestionOption>,
        val issues: List<String>,
    )

    private class ChunkRequestException(
        message: String,
        val retryable: Boolean,
        val httpCode: Int? = null,
        val rawErrorBody: String = "",
        val retryAfterMs: Long? = null,
        val retriedAfterUncertainty: Boolean = false,
        cause: Throwable? = null,
    ) : IllegalStateException(message, cause)

    private class MultimodalUnsupportedException(
        message: String,
        cause: Throwable,
    ) : IllegalStateException(message, cause)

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
            !extractedAnswers.hasMultipleSections &&
            extractedAnswers.ambiguousNumbers.isEmpty() &&
            extractedAnswers.answersByNumber.size >= 2 &&
            extractedAnswers.bodyText.isNotBlank()
        val chunks = if (useStrippedBody) {
            splitTextIntoChunks(extractedAnswers.bodyText, MAX_CHUNK_CHARS)
        } else {
            rawChunks
        }
        if (chunks.isEmpty()) return@withContext AiParseResult(emptyList(), warnings)

        val accumulated = mutableListOf<DraftQuestion>()
        val failures = mutableListOf<AiParseFailure>()
        var truncated = false
        var firstError: Throwable? = null

        for (index in chunks.indices) {
            val chunk = chunks[index]
            currentCoroutineContext().ensureActive()
            val status = if (chunks.size == 1) {
                "正在调用 AI 识别题目…"
            } else {
                "正在调用 AI 识别题目（第 ${index + 1} / ${chunks.size} 批，已识别 ${accumulated.size} 题）…"
            }
            onProgress(status)
            try {
                val chunkResult = requestChunkWithRetry(chunk, index + 1, chunks.size, onProgress) {
                    warnings += RETRY_BILLING_UNCERTAIN_WARNING
                }
                accumulated += namespaceAndPropagateBatch(chunkResult.questions, index)
                failures += chunkResult.failures
                truncated = truncated || chunkResult.truncated
                addResultWarnings(
                    result = chunkResult,
                    batchNumber = index + 1,
                    totalBatches = chunks.size,
                    warnings = warnings,
                )
                if (chunkResult.truncated) {
                    warnings += if (chunks.size == 1) {
                        "AI 输出过长被截断，已恢复 ${chunkResult.questions.size} 题，其余题目可能缺失，请核对"
                    } else {
                        "第 ${index + 1}/${chunks.size} 批 AI 输出过长被截断，本批已恢复 ${chunkResult.questions.size} 题，其余题目可能缺失，请核对"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (firstError == null) firstError = error
                failures += AiParseFailure(
                    kind = AiParseFailureKind.BATCH,
                    batchNumber = index + 1,
                    reason = error.message?.takeIf(String::isNotBlank) ?: "批次处理失败",
                )
                if (chunks.size == 1 || isPermanentBatchFailure(error)) {
                    if (accumulated.isEmpty()) throw error.withVisibleBillingNotice(warnings)
                    val unprocessed = chunks.size - index - 1
                    warnings += "第 ${index + 1}/${chunks.size} 批整理失败（${error.message ?: "未知错误"}），已保留前面 ${accumulated.size} 题" +
                        if (unprocessed > 0) "；后续 $unprocessed 批未处理" else ""
                    break
                }
                warnings += "第 ${index + 1}/${chunks.size} 批整理失败（${error.message ?: "未知错误"}），已跳过该批并保留其余结果"
                if (isBillingUncertain(error)) {
                    warnings += BILLING_UNCERTAIN_WARNING
                }
            }
        }

        if (accumulated.isEmpty()) {
            firstError?.let { throw it.withVisibleBillingNotice(warnings) }
            return@withContext AiParseResult(
                questions = emptyList(),
                warnings = warnings.distinct(),
                failures = failures,
                truncated = truncated,
            )
        }

        val (resolved, backfillWarnings) = backfillEndAnswers(accumulated, extractedAnswers)
        warnings += backfillWarnings
        AiParseResult(
            questions = resolved,
            warnings = warnings.distinct(),
            failures = failures,
            truncated = truncated,
        )
    }

    override suspend fun parseImagesWithMultimodal(
        images: List<MultimodalImageInput>,
        onProgress: (String) -> Unit,
    ): AiParseResult = withContext(Dispatchers.IO) {
        if (images.isEmpty()) return@withContext AiParseResult(emptyList())
        val batches = images.chunked(PdfLimits.MAX_RENDERED_PAGES_PER_BATCH)
        parseImageBatchesLazily(
            totalBatches = batches.size,
            totalImageCount = images.size,
            batchProvider = { batchIndex -> batches[batchIndex] },
            expectedPageNumbersProvider = { batchIndex ->
                batches[batchIndex].mapNotNull { it.pageNumber?.takeIf { page -> page > 0 } }
            },
            onProgress = onProgress,
        )
    }

    internal suspend fun parseImageBatchesLazily(
        totalBatches: Int,
        totalImageCount: Int?,
        batchProvider: (Int) -> List<MultimodalImageInput>,
        expectedPageNumbersProvider: (Int) -> List<Int> = { emptyList() },
        onProgress: (String) -> Unit,
    ): AiParseResult {
        val accumulated = mutableListOf<DraftQuestion>()
        val sourcePages = mutableMapOf<Int, Int>()
        val warnings = mutableListOf<String>()
        val failures = mutableListOf<AiParseFailure>()
        var truncated = false
        var firstError: Throwable? = null

        for (batchIndex in 0 until totalBatches) {
            currentCoroutineContext().ensureActive()
            val expectedPages = expectedPageNumbersProvider(batchIndex).filter { it > 0 }.distinct()
            val batch = try {
                batchProvider(batchIndex)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val mapped = mapMultimodalFailureIfNeeded(error)
                if (firstError == null) firstError = mapped
                if (expectedPages.isEmpty()) {
                    failures += AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        batchNumber = batchIndex + 1,
                        reason = mapped.message?.takeIf(String::isNotBlank) ?: "页面渲染失败",
                    )
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（${mapped.message ?: "未知错误"}）"
                } else {
                    expectedPages.forEach { page ->
                        failures += AiParseFailure(
                            kind = AiParseFailureKind.PAGE,
                            batchNumber = batchIndex + 1,
                            pageNumber = page,
                            reason = mapped.message?.takeIf(String::isNotBlank) ?: "页面渲染失败",
                        )
                    }
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（${mapped.message ?: "未知错误"}；" +
                        "第 ${expectedPages.joinToString("、")} 页），已跳过该批并保留其余结果"
                }
                continue
            }
            currentCoroutineContext().ensureActive()
            val renderedPages = batch.mapNotNull { it.pageNumber?.takeIf { page -> page > 0 } }.toSet()
            val missingPages = expectedPages.filter { it !in renderedPages }
            if (missingPages.isNotEmpty()) {
                missingPages.forEach { page ->
                    failures += AiParseFailure(
                        kind = AiParseFailureKind.PAGE,
                        batchNumber = batchIndex + 1,
                        pageNumber = page,
                        reason = "页面未能渲染或编码",
                    )
                }
                warnings += "第 ${batchIndex + 1}/$totalBatches 批有 ${missingPages.size} 页未能渲染或编码（第 ${missingPages.joinToString("、")} 页），已跳过这些页"
            }
            if (batch.isEmpty()) {
                if (expectedPages.isEmpty()) {
                    val error = IllegalStateException("第 ${batchIndex + 1}/$totalBatches 批没有可识别的页面")
                    if (firstError == null) firstError = error
                    warnings += error.message.orEmpty()
                } else if (firstError == null) {
                    firstError = IllegalStateException(
                        "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（第 ${expectedPages.joinToString("、")} 页）",
                    )
                }
                continue
            }
            val status = if (totalBatches == 1 && totalImageCount != null) {
                "正在使用 AI 多模态识别图片（共 $totalImageCount 张）…"
            } else {
                "正在使用 AI 多模态识别图片（第 ${batchIndex + 1} / $totalBatches 批）…"
            }
            onProgress(status)
            val batchPageNumbers = batch.mapNotNull { it.pageNumber?.takeIf { page -> page > 0 } }
            val promptText = if (batch.size > 1 && batchPageNumbers.size == batch.size) {
                "$MULTIMODAL_IMAGE_USER_PROMPT 本批共 ${batch.size} 张图片，按顺序对应第 ${batchPageNumbers.joinToString("、")} 页；请在每题 JSON 中尽量附带整数 pageNumber 字段指明该题所在页码。"
            } else {
                MULTIMODAL_IMAGE_USER_PROMPT
            }
            val contentArray = JSONArray().put(
                JSONObject()
                    .put("type", "text")
                    .put("text", promptText),
            )
            batch.forEach { image ->
                contentArray.put(buildImageUrlContentBlock(image.bytes, image.mimeType))
            }
            try {
                val result = requestMultimodalQuestionsWithRetry(
                    userContent = contentArray,
                    systemPrompt = MULTIMODAL_SYSTEM_PROMPT,
                    batchNumber = batchIndex + 1,
                    totalBatches = totalBatches,
                    onProgress = onProgress,
                ) {
                    warnings += RETRY_BILLING_UNCERTAIN_WARNING
                }
                val validPages = batchPageNumbers.toSet()
                fun resolvePage(rawPage: Int?): Int? {
                    if (rawPage != null) return rawPage.takeIf { it in validPages }
                    return if (batch.size == 1) validPages.singleOrNull() else null
                }
                val resolvedResult = result.copy(
                    pageNumbers = result.pageNumbers.map(::resolvePage),
                    failures = result.failures.map { it.copy(pageNumber = resolvePage(it.pageNumber)) },
                )
                val propagatedBatch = namespaceAndPropagateBatch(resolvedResult.questions, batchIndex)
                propagatedBatch.forEachIndexed { localIdx, draft ->
                    val draftIdx = accumulated.size
                    accumulated += draft
                    val resolvedPage = resolvedResult.pageNumbers.getOrNull(localIdx)
                    if (resolvedPage != null) {
                        sourcePages[draftIdx] = resolvedPage
                    }
                }
                failures += resolvedResult.failures
                truncated = truncated || resolvedResult.truncated
                addResultWarnings(
                    result = resolvedResult,
                    batchNumber = batchIndex + 1,
                    totalBatches = totalBatches,
                    warnings = warnings,
                )
                if (resolvedResult.questions.isNotEmpty() && resolvedResult.pageNumbers.any { it == null }) {
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批部分题目未定位原图，请对照原始图片人工核对"
                }
                if (resolvedResult.truncated) {
                    warnings += if (totalBatches == 1) {
                        "AI 输出过长被截断，已恢复 ${resolvedResult.questions.size} 题，其余题目可能缺失，请核对"
                    } else {
                        "第 ${batchIndex + 1}/$totalBatches 批 AI 输出过长被截断，本批已恢复 ${resolvedResult.questions.size} 题，其余题目可能缺失，请核对"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val mapped = mapMultimodalFailureIfNeeded(error)
                if (firstError == null) firstError = mapped
                failures += AiParseFailure(
                    kind = AiParseFailureKind.BATCH,
                    batchNumber = batchIndex + 1,
                    reason = mapped.message?.takeIf(String::isNotBlank) ?: "图片识别失败",
                )
                if (totalBatches == 1) {
                    throw mapped.withVisibleBillingNotice(warnings)
                }
                if (isPermanentBatchFailure(mapped)) {
                    if (accumulated.isEmpty()) throw mapped.withVisibleBillingNotice(warnings)
                    val unprocessedPages = (batchIndex + 1 until totalBatches)
                        .flatMap { index -> expectedPageNumbersProvider(index) }
                        .filter { it > 0 }
                        .distinct()
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批图片识别失败（${mapped.message ?: "未知错误"}），已保留前面 ${accumulated.size} 题" +
                        if (unprocessedPages.isNotEmpty()) "；第 ${unprocessedPages.joinToString("、")} 页未处理" else ""
                    break
                }
                warnings += "第 ${batchIndex + 1}/$totalBatches 批图片识别失败（${mapped.message ?: "未知错误"}），已跳过该批并保留其余结果"
                if (isBillingUncertain(mapped)) {
                    warnings += BILLING_UNCERTAIN_WARNING
                }
            }
        }

        if (accumulated.isEmpty()) {
            firstError?.let { throw it.withVisibleBillingNotice(warnings) }
            return AiParseResult(
                questions = emptyList(),
                warnings = warnings.distinct(),
                failures = failures,
                truncated = truncated,
            )
        }
        return AiParseResult(
            questions = accumulated,
            warnings = warnings.distinct(),
            sourcePages = sourcePages,
            failures = failures,
            truncated = truncated,
        )
    }

    internal suspend fun extractTextFromBatchesLazily(
        totalBatches: Int,
        batchProvider: (Int) -> List<MultimodalImageInput>,
        expectedPageNumbersProvider: (Int) -> List<Int>,
        onProgress: (String) -> Unit,
    ): PdfMultimodalTextResult {
        val parts = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val failures = mutableListOf<AiParseFailure>()
        var firstError: Throwable? = null
        var renderedAny = false
        for (batchIndex in 0 until totalBatches) {
            currentCoroutineContext().ensureActive()
            val expectedPages = expectedPageNumbersProvider(batchIndex).filter { it > 0 }.distinct()
            val batch = try {
                batchProvider(batchIndex)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val mapped = mapMultimodalFailureIfNeeded(error)
                if (firstError == null) firstError = mapped
                if (expectedPages.isEmpty()) {
                    failures += AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        batchNumber = batchIndex + 1,
                        reason = mapped.message?.takeIf(String::isNotBlank) ?: "页面渲染失败",
                    )
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（${mapped.message ?: "未知错误"}）"
                } else {
                    expectedPages.forEach { page ->
                        failures += AiParseFailure(
                            kind = AiParseFailureKind.PAGE,
                            batchNumber = batchIndex + 1,
                            pageNumber = page,
                            reason = mapped.message?.takeIf(String::isNotBlank) ?: "页面渲染失败",
                        )
                    }
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（${mapped.message ?: "未知错误"}；" +
                        "第 ${expectedPages.joinToString("、")} 页），已跳过该批并保留其余结果"
                }
                continue
            }
            val renderedPages = batch.mapNotNull { it.pageNumber?.takeIf { page -> page > 0 } }.toSet()
            val missingPages = expectedPages.filter { it !in renderedPages }
            if (missingPages.isNotEmpty()) {
                missingPages.forEach { page ->
                    failures += AiParseFailure(
                        kind = AiParseFailureKind.PAGE,
                        batchNumber = batchIndex + 1,
                        pageNumber = page,
                        reason = "页面未能渲染或编码",
                    )
                }
                warnings += "第 ${batchIndex + 1}/$totalBatches 批有 ${missingPages.size} 页未能渲染或编码（第 ${missingPages.joinToString("、")} 页），已跳过这些页"
            }
            if (batch.isEmpty()) {
                val error = if (expectedPages.isEmpty()) {
                    IllegalStateException("第 ${batchIndex + 1}/$totalBatches 批没有可提取文字的页面")
                } else {
                    IllegalStateException(
                        "第 ${batchIndex + 1}/$totalBatches 批页面渲染失败（第 ${expectedPages.joinToString("、")} 页）",
                    )
                }
                if (firstError == null) firstError = error
                continue
            }
            renderedAny = true
            onProgress(
                if (totalBatches == 1) "正在使用 AI 多模态提取材料文字…"
                else "正在使用 AI 多模态提取材料文字（第 ${batchIndex + 1} / $totalBatches 批）…",
            )
            val contentArray = JSONArray().put(
                JSONObject().put("type", "text").put("text", EXTRACT_TEXT_USER_PROMPT),
            )
            batch.forEach { contentArray.put(buildImageUrlContentBlock(it.bytes, it.mimeType)) }
            try {
                val result = requestRawTextWithRetry(
                    userContent = contentArray,
                    systemPrompt = EXTRACT_TEXT_SYSTEM_PROMPT,
                    onProgress = onProgress,
                ) {
                    warnings += RETRY_BILLING_UNCERTAIN_WARNING
                }
                if (result.text.isNotBlank()) {
                    parts += result.text.trim()
                } else {
                    val emptyError = IllegalStateException(
                        "第 ${batchIndex + 1}/$totalBatches 批材料提取返回空内容，请重试或核对原文件",
                    )
                    if (firstError == null) firstError = emptyError
                    failures += AiParseFailure(
                        kind = AiParseFailureKind.BATCH,
                        batchNumber = batchIndex + 1,
                        reason = "AI 返回的材料文字为空",
                    )
                    warnings += emptyError.message.orEmpty()
                }
                if (result.truncated) {
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批材料提取输出过长被截断，请核对"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val mapped = mapMultimodalFailureIfNeeded(error)
                if (firstError == null) firstError = mapped
                failures += AiParseFailure(
                    kind = AiParseFailureKind.BATCH,
                    batchNumber = batchIndex + 1,
                    reason = mapped.message?.takeIf(String::isNotBlank) ?: "材料文字提取失败",
                )
                if (totalBatches == 1 || isPermanentBatchFailure(mapped)) {
                    if (parts.isEmpty()) throw mapped.withVisibleBillingNotice(warnings)
                    val unprocessedPages = (batchIndex + 1 until totalBatches)
                        .flatMap(expectedPageNumbersProvider)
                        .filter { it > 0 }
                        .distinct()
                    warnings += "第 ${batchIndex + 1}/$totalBatches 批提取失败（${mapped.message ?: "未知错误"}），已保留前面 ${parts.size} 批" +
                        if (unprocessedPages.isNotEmpty()) "；后续第 ${unprocessedPages.joinToString("、")} 页未处理" else ""
                    break
                }
                warnings += "第 ${batchIndex + 1}/$totalBatches 批提取失败（${mapped.message ?: "未知错误"}），已跳过该批并保留其余结果"
                if (isBillingUncertain(mapped)) {
                    warnings += BILLING_UNCERTAIN_WARNING
                }
            }
        }
        if (!renderedAny) {
            firstError?.let { throw it.withVisibleBillingNotice(warnings) }
        }
        if (parts.isEmpty()) {
            firstError?.let { throw it.withVisibleBillingNotice(warnings) }
        }
        return PdfMultimodalTextResult(
            text = parts.joinToString("\n\n").trim(),
            warnings = warnings.distinct(),
            failures = failures,
        )
    }

    override suspend fun parsePdfWithMultimodal(
        pdfFile: File,
        scanPageIndices: List<Int>?,
        fileName: String,
        onProgress: (String) -> Unit,
    ): AiParseResult = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) throw IllegalArgumentException("PDF 临时文件不存在，请重新选择")
        val targetPages = scanPageIndices?.distinct()?.sorted()
        var tempSubsetFile: File? = null
        val retryWarnings = mutableListOf<String>()
        var uploadedOriginalPageIndices: List<Int>? = null
        try {
            val uploadFile = if (!targetPages.isNullOrEmpty()) {
                val extracted = PdfPageSubsetExtractor.extractPageSubset(
                    sourceFile = pdfFile,
                    pageIndices = targetPages,
                    outputDir = pdfFile.parentFile ?: File(System.getProperty("java.io.tmpdir").orEmpty()),
                )
                if (extracted != null) {
                    tempSubsetFile = extracted.file
                    uploadedOriginalPageIndices = extracted.originalPageIndices
                    extracted.file
                } else {
                    null
                }
            } else {
                pdfFile
            }

            // Try OpenAI-compatible native PDF `file` content block first when file fits size limit.
            if (uploadFile != null && uploadFile.length() in 1..PdfLimits.MAX_MULTIMODAL_PDF_BYTES) {
                onProgress("正在将 PDF 上传至 AI 模型识别…")
                val requestBody = buildStreamingPdfRequestBody(
                    systemPrompt = MULTIMODAL_SYSTEM_PROMPT,
                    userPrompt = MULTIMODAL_PDF_USER_PROMPT,
                    fileName = fileName,
                    pdfFile = uploadFile,
                    expectJsonObject = false,
                )
                try {
                    val result = executeWithRetryLoop(1, 1, onProgress, {
                        retryWarnings += RETRY_BILLING_UNCERTAIN_WARNING
                    }) {
                        val raw = executeChatCompletionRequest(requestBody)
                        parseQuestionArrayBatch(
                            content = raw.text,
                            truncatedByLength = raw.truncated,
                            finalizeGroups = false,
                            batchNumber = 1,
                        )
                    }
                    val originalPages = uploadedOriginalPageIndices ?: knownPdfPageIndices(pdfFile)
                    val uploadPageCount = originalPages.size
                    fun resolvePage(rawPage: Int?): Int? {
                        if (rawPage != null) {
                            return originalPages.getOrNull(rawPage - 1)?.plus(1)
                        }
                        return if (uploadPageCount == 1) originalPages.single() + 1 else null
                    }
                    val resolvedResult = result.copy(
                        pageNumbers = result.pageNumbers.map(::resolvePage),
                        failures = result.failures.map { it.copy(pageNumber = resolvePage(it.pageNumber)) },
                    )
                    val questions = propagateSharedGroupMetadataAcrossDrafts(resolvedResult.questions)
                    val sourcePages = resolvedResult.pageNumbers.mapIndexedNotNull { index, page ->
                        page?.let { index to it }
                    }.toMap()
                    val warnings = mutableListOf<String>()
                    warnings += retryWarnings
                    addResultWarnings(
                        result = resolvedResult,
                        batchNumber = 1,
                        totalBatches = 1,
                        warnings = warnings,
                    )
                    if (resolvedResult.truncated) {
                        warnings += "AI 输出过长被截断，已恢复 ${questions.size} 题，其余题目可能缺失，请核对"
                    }
                    if (questions.isNotEmpty() && resolvedResult.pageNumbers.any { it == null }) {
                        warnings += "部分题目未定位原页，请对照原 PDF 人工核对"
                    }
                    return@withContext AiParseResult(
                        questions = questions,
                        warnings = warnings.distinct(),
                        sourcePages = sourcePages,
                        failures = resolvedResult.failures,
                        truncated = resolvedResult.truncated,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: ChunkRequestException) {
                    if (!isUnsupportedFileBlockError(error.httpCode, error.rawErrorBody)) {
                        throw mapMultimodalFailureIfNeeded(error)
                    }
                    onProgress("当前模型不支持原生 PDF 直传，正在自动转为图片分页识别…")
                }
            } else {
                onProgress("正在将扫描页渲染为图片并交由 AI 识别…")
            }

            // Fallback: lazily render only one batch of scanned pages at a time to compressed JPEG.
            val pagesToRender = targetPages ?: knownPdfPageIndices(pdfFile)
            if (pagesToRender.isEmpty()) {
                throw IllegalStateException("未能读取 PDF 页面，请检查文件是否损坏或已加密")
            }
            val pageBatches = pagesToRender.chunked(PdfLimits.MAX_RENDERED_PAGES_PER_BATCH)
            val result = parseImageBatchesLazily(
                totalBatches = pageBatches.size,
                totalImageCount = pagesToRender.size,
                batchProvider = { batchIndex ->
                    renderPageBatchToImages(pdfFile, pageBatches[batchIndex])
                },
                expectedPageNumbersProvider = { batchIndex ->
                    pageBatches[batchIndex].map { it + 1 }
                },
                onProgress = onProgress,
            )
            if (result.questions.isEmpty() && result.warnings.isEmpty()) {
                throw IllegalStateException("PDF 页面渲染失败，请检查文件是否完整")
            }
            result.copy(warnings = (retryWarnings + result.warnings).distinct())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw error.withVisibleBillingNotice(retryWarnings)
        } finally {
            tempSubsetFile?.delete()
        }
    }

    override suspend fun extractTextFromPdfWithMultimodal(
        pdfFile: File,
        scanPageIndices: List<Int>?,
        fileName: String,
        onProgress: (String) -> Unit,
    ): PdfMultimodalTextResult = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) throw IllegalArgumentException("PDF 临时文件不存在，请重新选择")
        val targetPages = scanPageIndices?.distinct()?.sorted()
        var tempSubsetFile: File? = null
        val retryWarnings = mutableListOf<String>()
        try {
            val uploadFile = if (!targetPages.isNullOrEmpty()) {
                val extracted = PdfPageSubsetExtractor.extractPages(
                    sourceFile = pdfFile,
                    pageIndices = targetPages,
                    outputDir = pdfFile.parentFile ?: File(System.getProperty("java.io.tmpdir").orEmpty()),
                )
                if (extracted != null) {
                    tempSubsetFile = extracted
                    extracted
                } else {
                    null
                }
            } else {
                pdfFile
            }

            if (uploadFile != null && uploadFile.length() in 1..PdfLimits.MAX_MULTIMODAL_PDF_BYTES) {
                onProgress("正在将 PDF 上传至 AI 模型提取文字…")
                val requestBody = buildStreamingPdfRequestBody(
                    systemPrompt = EXTRACT_TEXT_SYSTEM_PROMPT,
                    userPrompt = EXTRACT_TEXT_USER_PROMPT,
                    fileName = fileName,
                    pdfFile = uploadFile,
                    expectJsonObject = false,
                )
                try {
                    val result = executeWithRetryLoop(1, 1, onProgress, {
                        retryWarnings += RETRY_BILLING_UNCERTAIN_WARNING
                    }) {
                        val raw = executeChatCompletionRequest(requestBody)
                        RawTextResult(text = redactKey(raw.text).trim(), truncated = raw.truncated)
                    }
                    val warnings = buildList {
                        addAll(retryWarnings)
                        if (result.truncated) add("AI 输出过长被截断，部分材料内容可能缺失，请核对")
                        if (result.text.isBlank()) add("AI 未返回识别文字，请重试或检查文件内容")
                    }
                    val failures = if (result.text.isBlank()) {
                        listOf(AiParseFailure(kind = AiParseFailureKind.BATCH, reason = "AI 返回的材料文字为空"))
                    } else {
                        emptyList()
                    }
                    return@withContext PdfMultimodalTextResult(text = result.text, warnings = warnings, failures = failures)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: ChunkRequestException) {
                    if (!isUnsupportedFileBlockError(error.httpCode, error.rawErrorBody)) {
                        throw mapMultimodalFailureIfNeeded(error)
                    }
                    onProgress("当前模型不支持原生 PDF 直传，正在自动转为图片分页提取文字…")
                }
            } else {
                onProgress("正在将扫描页渲染为图片并提取文字…")
            }

            val pagesToRender = targetPages ?: allPdfPageIndices(pdfFile)
            if (pagesToRender.isEmpty()) {
                throw IllegalStateException("未能读取 PDF 页面，请检查文件是否损坏或已加密")
            }
            val pageBatches = pagesToRender.chunked(PdfLimits.MAX_RENDERED_PAGES_PER_BATCH)
            val result = extractTextFromBatchesLazily(
                totalBatches = pageBatches.size,
                batchProvider = { batchIndex ->
                    renderPageBatchToImages(pdfFile, pageBatches[batchIndex])
                },
                expectedPageNumbersProvider = { batchIndex ->
                    pageBatches[batchIndex].map { it + 1 }
                },
                onProgress = onProgress,
            )
            result.copy(warnings = (retryWarnings + result.warnings).distinct())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw error.withVisibleBillingNotice(retryWarnings)
        } finally {
            tempSubsetFile?.delete()
        }
    }

    private fun allPdfPageIndices(pdfFile: File): List<Int> = runCatching {
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                (0 until renderer.pageCount.coerceAtMost(PdfLimits.MAX_PAGES)).toList()
            }
        }
    }.getOrDefault(emptyList())

    private fun knownPdfPageIndices(pdfFile: File): List<Int> {
        val rendered = allPdfPageIndices(pdfFile)
        if (rendered.isNotEmpty()) return rendered
        val count = PdfPageSubsetExtractor.pageCount(pdfFile) ?: return emptyList()
        return (0 until count.coerceAtMost(PdfLimits.MAX_PAGES)).toList()
    }

    private fun renderPageBatchToImages(pdfFile: File, pageIndices: List<Int>): List<MultimodalImageInput> =
        pdfPageBatchRenderer?.invoke(pdfFile, pageIndices)
            ?: PdfPageRenderer.renderPagesToJpegBatch(pdfFile, pageIndices).map { (pageIndex, jpeg) ->
                MultimodalImageInput(
                    bytes = jpeg,
                    mimeType = "image/jpeg",
                    pageNumber = pageIndex + 1,
                )
            }

    private suspend fun requestChunkWithRetry(
        chunk: String,
        batchNumber: Int,
        totalBatches: Int,
        onProgress: (String) -> Unit,
        onUncertainRetry: () -> Unit = {},
    ): ChunkParseResult = executeWithRetryLoop(batchNumber, totalBatches, onProgress, onUncertainRetry) {
        requestChatCompletionQuestions(
            systemPrompt = SYSTEM_PROMPT,
            userContent = chunk,
            expectJsonObject = true,
            batchNumber = batchNumber,
        )
    }

    private suspend fun requestMultimodalQuestionsWithRetry(
        userContent: JSONArray,
        systemPrompt: String,
        batchNumber: Int,
        totalBatches: Int,
        onProgress: (String) -> Unit,
        onUncertainRetry: () -> Unit = {},
    ): ChunkParseResult = executeWithRetryLoop(batchNumber, totalBatches, onProgress, onUncertainRetry) {
        requestChatCompletionQuestions(
            systemPrompt = systemPrompt,
            userContent = userContent,
            expectJsonObject = false,
            batchNumber = batchNumber,
        )
    }

    private suspend fun requestRawTextWithRetry(
        userContent: JSONArray,
        systemPrompt: String,
        onProgress: (String) -> Unit,
        onUncertainRetry: () -> Unit = {},
    ): RawTextResult = executeWithRetryLoop(1, 1, onProgress, onUncertainRetry) {
        val raw = requestChatCompletionRaw(systemPrompt = systemPrompt, userContent = userContent, expectJsonObject = false)
        RawTextResult(text = redactKey(raw.text).trim(), truncated = raw.truncated)
    }

    private suspend fun <T> executeWithRetryLoop(
        batchNumber: Int,
        totalBatches: Int,
        onProgress: (String) -> Unit,
        onUncertainRetry: () -> Unit = {},
        block: suspend () -> T,
    ): T {
        var attempt = 0
        var retriedAfterUncertainty = false
        while (true) {
            try {
                return block()
            } catch (error: ChunkRequestException) {
                if (!error.retryable || attempt >= maxRetriesPerChunk) {
                    val notice = when {
                        retriedAfterUncertainty -> RETRY_BILLING_UNCERTAIN_WARNING
                        isBillingUncertain(error) -> BILLING_UNCERTAIN_WARNING
                        else -> null
                    }
                    throw error.withBillingNotice(notice, retriedAfterUncertainty)
                }
                if (isBillingUncertain(error)) {
                    retriedAfterUncertainty = true
                    onUncertainRetry()
                }
                attempt++
                if (totalBatches == 1) {
                    onProgress("AI 响应异常，正在自动重试（第 $attempt 次）…")
                } else {
                    onProgress("第 $batchNumber / $totalBatches 批响应异常，正在自动重试…")
                }
                val waitMs = error.retryAfterMs ?: retryDelayMs
                if (waitMs > 0L) delay(waitMs)
            }
        }
    }

    private suspend fun requestChatCompletionQuestions(
        systemPrompt: String,
        userContent: Any,
        expectJsonObject: Boolean,
        batchNumber: Int,
    ): ChunkParseResult {
        val raw = requestChatCompletionRaw(systemPrompt, userContent, expectJsonObject)
        return parseQuestionArrayBatch(
            content = raw.text,
            truncatedByLength = raw.truncated,
            finalizeGroups = false,
            batchNumber = batchNumber,
        )
    }

    private suspend fun requestChatCompletionRaw(
        systemPrompt: String,
        userContent: Any,
        expectJsonObject: Boolean,
    ): RawTextResult {
        val isOfficialDeepSeek = AiEndpointValidator.isOfficialDeepSeekBaseUrl(normalizedBaseUrl)
        fun buildBody(includeResponseFormat: Boolean): RequestBody {
            val requestJson = JSONObject()
                .put("model", model)
                .apply {
                    put("max_tokens", MAX_OUTPUT_TOKENS)
                    if (isOfficialDeepSeek) {
                        putDeepSeekThinking(this, AiExplanationReasoningEffort.NONE)
                    } else {
                        put("temperature", 0.1)
                    }
                    if (includeResponseFormat) {
                        put("response_format", JSONObject().put("type", "json_object"))
                    }
                }
                .put(
                    "messages",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("role", "system")
                                .put("content", systemPrompt),
                        )
                        .put(
                            JSONObject()
                                .put("role", "user")
                                .put("content", userContent),
                        ),
                )
            return requestJson.toString().toRequestBody(JSON_MEDIA_TYPE)
        }

        return try {
            executeChatCompletionRequest(buildBody(includeResponseFormat = expectJsonObject))
        } catch (error: ChunkRequestException) {
            if (expectJsonObject && !isOfficialDeepSeek && isUnsupportedResponseFormatError(error.httpCode, error.rawErrorBody)) {
                executeChatCompletionRequest(buildBody(includeResponseFormat = false))
            } else {
                throw error
            }
        }
    }

    private fun buildStreamingPdfRequestBody(
        systemPrompt: String,
        userPrompt: String,
        fileName: String,
        pdfFile: File,
        expectJsonObject: Boolean,
    ): RequestBody {
        val isOfficialDeepSeek = AiEndpointValidator.isOfficialDeepSeekBaseUrl(normalizedBaseUrl)
        val safeName = fileName.trim().ifBlank { "document.pdf" }
        val prefix = buildString {
            append("{\"model\":").append(JSONObject.quote(model))
            append(",\"max_tokens\":").append(MAX_OUTPUT_TOKENS)
            if (isOfficialDeepSeek) {
                append(",\"thinking\":{\"type\":\"disabled\"},\"temperature\":0.1")
            } else {
                append(",\"temperature\":0.1")
            }
            if (expectJsonObject) {
                append(",\"response_format\":{\"type\":\"json_object\"}")
            }
            append(",\"messages\":[{\"role\":\"system\",\"content\":")
            append(JSONObject.quote(systemPrompt))
            append("},{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":")
            append(JSONObject.quote(userPrompt))
            append("},{\"type\":\"file\",\"file\":{\"filename\":")
            append(JSONObject.quote(safeName))
            append(",\"file_data\":\"data:application/pdf;base64,")
        }
        val suffix = "\"}}]}]}"
        return object : RequestBody() {
            override fun contentType(): MediaType = JSON_MEDIA_TYPE

            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(prefix)
                val nonClosingStream = object : FilterOutputStream(sink.outputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        out.write(b, off, len)
                    }

                    override fun close() {
                        flush()
                    }
                }
                Base64.getEncoder().wrap(nonClosingStream).use { base64Out ->
                    pdfFile.inputStream().buffered().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            base64Out.write(buffer, 0, read)
                        }
                    }
                }
                sink.writeUtf8(suffix)
            }
        }
    }

    private suspend fun executeChatCompletionRequest(requestBody: RequestBody): RawTextResult {
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(requestBody)
            .build()

        try {
            return client.executeCancellable(request) { response ->
                val body = response.readBodyTextBounded()
                if (!response.isSuccessful) {
                    val retryable = response.code == 429 || response.code == 503
                    val retryAfterMs = AiEndpointValidator.parseRetryAfterMs(response.header("Retry-After"))
                    throw ChunkRequestException(
                        message = formatHttpError(response.code, body),
                        retryable = retryable,
                        httpCode = response.code,
                        rawErrorBody = body,
                        retryAfterMs = retryAfterMs,
                    )
                }
                extractChoiceTextAndMeta(body)
            }
        } catch (e: InterruptedIOException) {
            throw ChunkRequestException("AI 请求超时（超过 90 秒），请检查网络或缩小文件后重试", retryable = true)
        } catch (e: IOException) {
            throw ChunkRequestException("AI 网络连接失败，请检查网络后重试", retryable = true)
        }
    }

    private fun extractChoiceTextAndMeta(body: String): RawTextResult {
        val root = runCatching { JSONObject(body) }.getOrElse {
            throw IllegalStateException("AI 返回内容不是有效 JSON")
        }
        val choices = root.optJSONArray("choices")
            ?: throw IllegalStateException("AI 返回结果缺少 choices 字段")
        if (choices.length() == 0) {
            throw IllegalStateException("AI 未返回有效识别结果")
        }
        val firstChoice = choices.optJSONObject(0)
        val finishReason = firstChoice?.optText("finish_reason").orEmpty()
        val content = firstChoice
            ?.optJSONObject("message")
            ?.optText("content")
            .orEmpty()
        return RawTextResult(text = content, truncated = finishReason == "length")
    }

    private fun mapMultimodalFailureIfNeeded(error: Exception): Exception {
        if (error is ChunkRequestException &&
            error.httpCode in setOf(400, 422) &&
            isUnsupportedMultimodalError(error.rawErrorBody)
        ) {
            val serverSummary = extractRedactedServerMessage(error.rawErrorBody)
            val detail = if (serverSummary != null) {
                "$MULTIMODAL_UNSUPPORTED_MESSAGE（服务端提示：$serverSummary）"
            } else {
                MULTIMODAL_UNSUPPORTED_MESSAGE
            }
            val billingNotice = if (error.retriedAfterUncertainty) RETRY_BILLING_UNCERTAIN_WARNING else null
            return MultimodalUnsupportedException(
                listOfNotNull(detail, billingNotice).joinToString("；"),
                error,
            )
        }
        return error
    }

    private fun ChunkRequestException.withBillingNotice(
        notice: String?,
        retriedAfterUncertainty: Boolean,
    ): ChunkRequestException {
        if (notice == null || message?.contains("重复计费") == true) {
            return if (retriedAfterUncertainty == this.retriedAfterUncertainty) this else ChunkRequestException(
                message = message ?: "AI 请求失败",
                retryable = retryable,
                httpCode = httpCode,
                rawErrorBody = rawErrorBody,
                retryAfterMs = retryAfterMs,
                retriedAfterUncertainty = retriedAfterUncertainty,
                cause = this,
            )
        }
        return ChunkRequestException(
            message = "${message ?: "AI 请求失败"}；$notice",
            retryable = retryable,
            httpCode = httpCode,
            rawErrorBody = rawErrorBody,
            retryAfterMs = retryAfterMs,
            retriedAfterUncertainty = retriedAfterUncertainty,
            cause = this,
        )
    }

    private fun Throwable.withVisibleBillingNotice(warnings: List<String>): Throwable {
        val notice = warnings.firstOrNull { "重复计费" in it } ?: return this
        if (message?.contains("重复计费") == true) return this
        return IllegalStateException("${message ?: "AI 识别失败"}；$notice", this)
    }

    private fun isPermanentBatchFailure(error: Throwable): Boolean {
        if (error is MultimodalUnsupportedException) return true
        val request = generateSequence(error) { it.cause }
            .filterIsInstance<ChunkRequestException>()
            .firstOrNull()
            ?: return false
        val code = request.httpCode ?: return false
        return code in 300..399 || code in setOf(
            400,
            401,
            402,
            403,
            404,
            405,
            406,
            407,
            409,
            410,
            411,
            412,
            413,
            414,
            415,
            422,
        )
    }

    private fun isBillingUncertain(error: Throwable): Boolean {
        val request = generateSequence(error) { it.cause }
            .filterIsInstance<ChunkRequestException>()
            .firstOrNull()
            ?: return false
        return request.retryable && request.httpCode == null
    }

    private fun addResultWarnings(
        result: ChunkParseResult,
        batchNumber: Int,
        totalBatches: Int,
        warnings: MutableList<String>,
    ) {
        val batchPrefix = if (totalBatches == 1) "" else "第 $batchNumber/$totalBatches 批"
        if (result.explicitEmpty) {
            warnings += if (batchPrefix.isEmpty()) {
                "AI 返回的题目列表为空，未识别出题目"
            } else {
                "$batchPrefix AI 返回的题目列表为空，未识别出题目"
            }
        }
        val itemFailures = result.failures.filter { it.kind == AiParseFailureKind.ITEM }
        if (itemFailures.isNotEmpty()) {
            val indexed = itemFailures.mapNotNull { it.itemNumber }.distinct()
            val location = if (indexed.isNotEmpty()) "（原数组第 ${indexed.joinToString("、")} 项）" else ""
            val retained = itemFailures.size - result.skippedItems
            val disposition = buildList {
                if (result.skippedItems > 0) add("已跳过 ${result.skippedItems} 项")
                if (retained > 0) add("已保留 $retained 道存在异常字段的题目")
            }.joinToString("，")
            warnings += "${batchPrefix}有 ${itemFailures.size} 项无法解析全部字段$location，$disposition，请核对原文件"
        }
        if (result.arrayMalformed) {
            warnings += "${batchPrefix}AI 返回的题目数组格式异常，已尽量恢复 ${result.questions.size} 题，其余题目可能缺失，请核对原文件"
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
            if (num in extracted.ambiguousNumbers || counts[num] != 1) return@mapIndexed draft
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

    private fun extractRedactedServerMessage(body: String): String? =
        runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONObject("error")
            ?.optString("message")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::redactKey)
            ?.take(120)

    private fun formatHttpError(code: Int, body: String): String {
        val serverMessage = extractRedactedServerMessage(body)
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
        val raw = extractChoiceTextAndMeta(body)
        return parseQuestionArrayBatch(raw.text, truncatedByLength = raw.truncated, batchNumber = 1)
    }

    internal fun parseQuestionArray(
        content: String,
        truncatedByLength: Boolean = false,
        finalizeGroups: Boolean = true,
    ): List<DraftQuestion> = parseQuestionArrayBatch(
        content = content,
        truncatedByLength = truncatedByLength,
        finalizeGroups = finalizeGroups,
        batchNumber = 1,
    ).questions

    private fun parseQuestionArrayBatch(
        content: String,
        truncatedByLength: Boolean = false,
        finalizeGroups: Boolean = true,
        batchNumber: Int? = null,
    ): ChunkParseResult {
        val cleaned = AiEndpointValidator.stripJsonFenceIfNeeded(content).trim()
        if (cleaned.isBlank()) {
            throw IllegalStateException("AI 返回内容为空，未能解析出题目")
        }
        var explicitEmpty = false
        var rescuedFromMalformedArray = false
        val rawItems: List<Pair<Int?, JSONObject?>> = run {
            val rootObject = if (cleaned.startsWith("{")) {
                runCatching { JSONObject(cleaned) }.getOrNull()
            } else {
                null
            }
            val objArray = rootObject?.optJSONArray("questions")
            if (objArray != null) {
                if (objArray.length() == 0) explicitEmpty = true
                (0 until objArray.length()).map { index -> index + 1 to objArray.optJSONObject(index) }
            } else if (rootObject?.opt("stem") is String) {
                rescuedFromMalformedArray = true
                listOf(1 to rootObject)
            } else {
                val start = cleaned.indexOf('[')
                val end = cleaned.lastIndexOf(']')
                val fullArray = if (start >= 0 && end > start) {
                    runCatching { JSONArray(cleaned.substring(start, end + 1)) }.getOrNull()
                } else null
                if (fullArray != null) {
                    if (fullArray.length() == 0) explicitEmpty = true
                    (0 until fullArray.length()).map { index -> index + 1 to fullArray.optJSONObject(index) }
                } else {
                    if (!truncatedByLength && (start >= 0 || cleaned.contains("\"questions\""))) {
                        rescuedFromMalformedArray = true
                    }
                    rescueJsonObjects(cleaned).map { null to it }
                }
            }
        }
        if (explicitEmpty) {
            return ChunkParseResult(
                questions = emptyList(),
                truncated = truncatedByLength,
                explicitEmpty = true,
            )
        }
        if (rawItems.isEmpty()) {
            throw IllegalStateException(
                if (truncatedByLength) {
                    "AI 输出过长被截断，未能解析出题目"
                } else {
                    "AI 返回内容格式异常或被截断，未能解析出题目"
                },
            )
        }
        val questions = mutableListOf<DraftQuestion>()
        val pageNumbers = mutableListOf<Int?>()
        val failures = mutableListOf<AiParseFailure>()
        if (rescuedFromMalformedArray) {
            failures += AiParseFailure(
                kind = AiParseFailureKind.BATCH,
                batchNumber = batchNumber,
                reason = "题目数组 JSON 格式异常，已尽量恢复可解析的题目",
            )
        }
        rawItems.forEach { (itemNumber, item) ->
            if (item == null) {
                failures += AiParseFailure(
                    kind = AiParseFailureKind.ITEM,
                    batchNumber = batchNumber,
                    itemNumber = itemNumber,
                    reason = "不是题目对象",
                )
                return@forEach
            }
            val pageNumber = parsePageHint(item.opt("pageNumber"))
            val itemIssues = mutableListOf<String>()
            val draft = toDraftQuestion(item, itemIssues)
            if (draft == null) {
                failures += AiParseFailure(
                    kind = AiParseFailureKind.ITEM,
                    batchNumber = batchNumber,
                    itemNumber = itemNumber,
                    pageNumber = pageNumber,
                    reason = "缺少题干或题干不是字符串",
                )
                return@forEach
            }
            if (itemIssues.isNotEmpty()) {
                failures += AiParseFailure(
                    kind = AiParseFailureKind.ITEM,
                    batchNumber = batchNumber,
                    itemNumber = itemNumber,
                    pageNumber = pageNumber,
                    reason = itemIssues.joinToString("；"),
                )
            }
            questions += draft
            pageNumbers += pageNumber
        }
        val finalizedQuestions = if (finalizeGroups) {
            propagateSharedGroupMetadataAcrossDrafts(questions)
        } else {
            questions
        }
        return ChunkParseResult(
            questions = finalizedQuestions,
            truncated = truncatedByLength,
            pageNumbers = pageNumbers,
            failures = failures,
            arrayMalformed = rescuedFromMalformedArray,
            skippedItems = rawItems.size - questions.size,
        )
    }

    private fun parsePageHint(value: Any?): Int? {
        val number = value as? Number ?: return null
        val double = number.toDouble()
        if (!double.isFinite() || double % 1.0 != 0.0 ||
            double < 1.0 || double > Int.MAX_VALUE.toDouble()
        ) return null
        return double.toInt()
    }

    private fun namespaceAndPropagateBatch(
        drafts: List<DraftQuestion>,
        batchIndex: Int,
    ): List<DraftQuestion> {
        val namespaced = drafts.map { draft ->
            val rawKey = draft.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() } ?: return@map draft
            draft.copy(draftGroupKey = "b${batchIndex}_$rawKey")
        }
        return propagateSharedGroupMetadataAcrossDrafts(namespaced)
    }

    private fun propagateSharedGroupMetadataAcrossDrafts(drafts: List<DraftQuestion>): List<DraftQuestion> {
        val metadataByKey = mutableMapOf<String, GroupMetadata>()
        drafts.forEach { draft ->
            val key = draft.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val existing = metadataByKey[key]
            val type = draft.groupType ?: existing?.groupType ?: return@forEach
            val stem = draft.sharedStem?.takeIf { it.isNotBlank() } ?: existing?.sharedStem
            val opts = if (draft.sharedOptions.isNotEmpty()) draft.sharedOptions else existing?.sharedOptions.orEmpty()
            metadataByKey[key] = GroupMetadata(type, stem, opts)
        }
        val orderCounters = mutableMapOf<String, Int>()
        return drafts.map { draft ->
            val key = draft.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() } ?: return@map draft
            val meta = metadataByKey[key]
            val resolvedType = draft.groupType ?: meta?.groupType
            val resolvedStem = draft.sharedStem?.takeIf { it.isNotBlank() } ?: meta?.sharedStem
            val resolvedOptions = if (draft.sharedOptions.isNotEmpty()) {
                draft.sharedOptions
            } else {
                meta?.sharedOptions.orEmpty()
            }
            val validGroup = resolvedType != null && (
                (resolvedType == QuestionGroupType.SHARED_STEM && !resolvedStem.isNullOrBlank()) ||
                    (resolvedType == QuestionGroupType.SHARED_OPTIONS && resolvedOptions.size >= 2)
                )
            if (!validGroup) {
                return@map draft.copy(
                    draftGroupKey = null,
                    groupType = null,
                    sharedStem = null,
                    sharedOptions = emptyList(),
                    groupOrder = 0,
                )
            }
            val order = orderCounters.getOrDefault(key, 0)
            orderCounters[key] = order + 1
            draft.copy(
                groupType = resolvedType,
                sharedStem = resolvedStem,
                sharedOptions = if (resolvedType == QuestionGroupType.SHARED_OPTIONS) resolvedOptions else emptyList(),
                groupOrder = order,
            )
        }
    }

    private fun toDraftQuestion(item: JSONObject, issues: MutableList<String>): DraftQuestion? {
        val stem = (item.opt("stem") as? String)?.let(::redactKey)?.trim().orEmpty()
        if (stem.isBlank()) return null
        val rawAnswer = redactKey(item.optScalar("answer"))
        val type = parseType(item.optText("type"), rawAnswer)
        val parsedOptions = parseOptionsArray(item.opt("options"), "选项")
        issues += parsedOptions.issues
        val options = parsedOptions.options
        val rawGroupKey = redactKey(item.optText("groupKey"))
        val hasGroupKey = rawGroupKey.isNotBlank()
        val rawGroupType = item.optText("groupType").uppercase()
        val parsedGroupType = QuestionGroupType.entries.firstOrNull { it.name == rawGroupType }
        val rawSharedStem = redactKey(item.optText("sharedStem"))
        val parsedSharedOptions = parseOptionsArray(item.opt("sharedOptions"), "共享选项")
        if (hasGroupKey) issues += parsedSharedOptions.issues
        val rawSharedOptions = parsedSharedOptions.options
        val normalizedAnswer = AnswerNormalizer.normalizeForStorage(type, rawAnswer)
        val returnedReasons = item.optJSONArray("reviewReasons")?.let { reasons ->
            buildList {
                for (reasonIndex in 0 until reasons.length()) {
                    val reason = redactKey((reasons.opt(reasonIndex) as? String).orEmpty().trim())
                    if (reason.isNotBlank()) add(reason)
                }
            }
        }.orEmpty()
        val tags = when (val rawTags = item.opt("tags")) {
            is JSONArray -> (0 until rawTags.length())
                .mapNotNull { i -> redactKey((rawTags.opt(i) as? String).orEmpty().trim()).takeIf { it.isNotBlank() } }
                .joinToString("、")
                .takeIf { it.isNotBlank() }
            is String -> redactKey(rawTags.trim()).takeIf { it.isNotBlank() && it != "null" }
            else -> null
        }
        return DraftQuestion(
            sourceNumber = redactKey(item.optScalar("sourceNumber")),
            type = type,
            stem = stem,
            options = options,
            answer = normalizedAnswer,
            explanation = redactKey(item.optText("explanation")),
            tags = tags,
            confidence = item.optDouble("confidence", 0.6).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.6,
            needsReview = true,
            reviewReasons = (returnedReasons + issues + "AI 识别结果，请人工确认").distinct(),
            rawSnippet = redactKey(item.toString()),
            draftGroupKey = if (hasGroupKey) rawGroupKey else null,
            groupType = if (hasGroupKey) parsedGroupType else null,
            sharedStem = if (hasGroupKey) rawSharedStem.takeIf { it.isNotBlank() } else null,
            sharedOptions = if (hasGroupKey) rawSharedOptions else emptyList(),
        )
    }

    private fun parseOptionsArray(optionsArray: Any?, fieldName: String): ParsedOptions {
        if (optionsArray == null || optionsArray === JSONObject.NULL) return ParsedOptions(emptyList(), emptyList())
        if (optionsArray !is JSONArray) return ParsedOptions(emptyList(), listOf("${fieldName}字段不是数组，已忽略"))
        val options = mutableListOf<QuestionOption>()
        val issues = mutableListOf<String>()
        for (optionIndex in 0 until optionsArray.length()) {
            val option = optionsArray.optJSONObject(optionIndex)
            if (option == null) {
                issues += "第 ${optionIndex + 1} 个${fieldName}字段不是对象，已忽略"
                continue
            }
            val label = option.optText("label").uppercase()
            val text = redactKey(option.optText("text"))
            if (label.isBlank() || text.isBlank()) {
                issues += "第 ${optionIndex + 1} 个${fieldName}缺少有效标签或内容，已忽略"
                continue
            }
            options += QuestionOption(label.take(1), text)
        }
        return ParsedOptions(options, issues)
    }

    private fun JSONObject.optScalar(key: String): String = when (val value = opt(key)) {
        is Number, is Boolean -> value.toString()
        is String -> value.trim()
        else -> ""
    }

    private fun JSONObject.optText(key: String): String =
        (opt(key) as? String).orEmpty().trim()

    private fun redactKey(value: String): String =
        AiEndpointValidator.redactSecret(value, apiKey)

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
        const val BILLING_UNCERTAIN_WARNING = "响应丢失时 AI 服务可能已处理本次请求，重试或继续时可能产生重复计费，请核对结果与账单"
        const val RETRY_BILLING_UNCERTAIN_WARNING = "AI 响应超时或连接中断后已自动重试；响应丢失时 AI 服务可能已处理首次请求，可能产生重复计费，请核对结果与账单"
        const val MULTIMODAL_UNSUPPORTED_MESSAGE =
            "当前 AI 模型不支持 PDF / 图片识别，请在「我的 → AI 服务」切换支持视觉多模态的模型（如 gpt-4o、gemini-2.5-flash、qwen-vl 等）"

        private const val MULTIMODAL_IMAGE_USER_PROMPT =
            "请识别图片中的所有试卷/练习题，并严格按系统要求输出 {\"questions\": [...]} JSON 对象。若图片中有答案或解析请一并提取；无答案则留空字符串并在 reviewReasons 中说明「缺少答案」。"
        private const val MULTIMODAL_PDF_USER_PROMPT =
            "请识别该 PDF 中的所有题目，并严格按系统要求输出 {\"questions\": [...]} JSON 对象。每道题请附带整数 pageNumber，使用本次上传文件第 1 页起算的页码，不得猜填。若文中有答案或解析请一并提取；无答案则留空字符串并在 reviewReasons 中说明「缺少答案」。"
        private const val EXTRACT_TEXT_SYSTEM_PROMPT =
            "你是精准的文档文字提取助手。请按阅读顺序逐页忠实转录附件中的所有文字、题号、选项、答案、解析、表格和公式。只返回提取出的纯文本内容，不要添加任何解释、总结或 Markdown 代码围栏。"
        private const val EXTRACT_TEXT_USER_PROMPT =
            "请完整提取附件中的所有文字内容，保留原有段落与题号结构。"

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
        private const val MULTIMODAL_SYSTEM_PROMPT = SYSTEM_PROMPT

        internal fun buildNativePdfContentBlock(fileName: String, pdfBytes: ByteArray): JSONObject {
            val base64 = Base64.getEncoder().encodeToString(pdfBytes)
            val safeName = fileName.trim().ifBlank { "document.pdf" }
            return JSONObject()
                .put("type", "file")
                .put(
                    "file",
                    JSONObject()
                        .put("filename", safeName)
                        .put("file_data", "data:application/pdf;base64,$base64"),
                )
        }

        internal fun buildImageUrlContentBlock(imageBytes: ByteArray, mimeType: String = "image/jpeg"): JSONObject {
            val base64 = Base64.getEncoder().encodeToString(imageBytes)
            return JSONObject()
                .put("type", "image_url")
                .put(
                    "image_url",
                    JSONObject().put("url", "data:$mimeType;base64,$base64"),
                )
        }

        internal fun isUnsupportedFileBlockError(httpCode: Int?, body: String): Boolean {
            if (httpCode != 400 && httpCode != 422) return false
            val lower = body.lowercase()
            val featureMentioned = listOf(
                "pdf",
                "file",
                "input_file",
                "content type",
                "file type",
                "file format",
                "mime",
                "modality",
                "variant",
            ).any { it in lower }
            val rejected = listOf(
                "unsupported",
                "not support",
                "invalid type",
                "invalid content type",
                "invalid file type",
                "unknown type",
                "unknown content type",
                "unrecognized",
            ).any { it in lower }
            return featureMentioned && rejected
        }

        internal fun isUnsupportedMultimodalError(body: String): Boolean {
            val lower = body.lowercase()
            return listOf(
                "unsupported",
                "not supported",
                "multimodal",
                "vision",
                "image_url",
                "input_file",
                "application/pdf",
                "modality",
                "invalid type",
                "unknown type",
            ).any { it in lower }
        }

        internal fun isUnsupportedResponseFormatError(httpCode: Int?, body: String): Boolean {
            if (httpCode != 400 && httpCode != 422) return false
            val lower = body.lowercase()
            return "response_format" in lower || "json_object" in lower
        }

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
