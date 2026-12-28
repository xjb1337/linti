package com.xjb.linti.data.import

import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

data class ImportRun(
    val method: ImportMethod,
    val extraction: ExtractionResult,
    val questions: List<DraftQuestion>,
    val warnings: List<String>,
    val failedCount: Int,
    val aiFailures: List<AiParseFailure> = emptyList(),
    val aiTruncated: Boolean = false,
) {
    val recognizedCount: Int get() = questions.size
    val pendingCount: Int get() = questions.count { it.needsReview }
    val confirmedCount: Int get() = questions.count { !it.needsReview }
}

class ImportPipeline(
    private val extractorRegistry: DocumentExtractorRegistry,
    private val parser: QuestionParser,
    private val aiClientProvider: suspend () -> AiClient?,
    private val imageStore: QuestionImageStore? = null,
    private val callAiWhenLocalFailsProvider: () -> Boolean = { false },
) {
    suspend fun run(
        input: InputStream,
        fileName: String,
        method: ImportMethod,
        kindOverride: DocumentKind? = null,
        onProgress: (String) -> Unit = {},
    ): ImportRun = withContext(Dispatchers.IO) {
        onProgress("正在读取并提取文件内容…")
        val extraction = extractorRegistry.extract(input, fileName, kindOverride)
        val aiWarnings = mutableListOf<String>()

        if (method != ImportMethod.AI_ONLY) {
            onProgress("正在解析题目与选项…")
        }
        val localParse = if (method == ImportMethod.AI_ONLY && extraction.embeddedImages.isEmpty()) null else parser.parse(extraction.text)
        val imageWarnings = mutableListOf<String>()
        val localWithImages = DocxImages.attach(localParse?.questions.orEmpty(), extraction, imageStore, imageWarnings)
        val cleanText = DocxImages.strip(extraction.text)

        var effectiveMethod = method
        val aiFailures = mutableListOf<AiParseFailure>()
        var aiTruncated = false
        val questions = when (method) {
            ImportMethod.LOCAL_ONLY -> {
                if (localWithImages.isNotEmpty() || cleanText.isBlank() || !callAiWhenLocalFailsProvider()) {
                    localWithImages
                } else {
                    val fallbackClient = runCatching { aiClientProvider() }.getOrElse { error ->
                        if (error is CancellationException) throw error
                        aiWarnings += "AI 配置不可用：${error.message ?: "未知错误"}"
                        null
                    }
                    if (fallbackClient == null) {
                        if (aiWarnings.isEmpty()) {
                            aiWarnings += "本地未能切分题目；可在「我的 → AI 服务」配置 Key 后启用 AI 自动兜底"
                        }
                        aiFailures += AiParseFailure(
                            kind = AiParseFailureKind.BATCH,
                            reason = "AI 配置不可用，无法执行自动兜底",
                        )
                        emptyList()
                    } else {
                        val aiOutcome = runAiImport(
                            cleanText = cleanText,
                            localWithImages = localWithImages,
                            aiWarnings = aiWarnings,
                            imageWarnings = imageWarnings,
                            aiFailures = aiFailures,
                            onProgress = onProgress,
                            preResolvedClient = fallbackClient,
                        )
                        aiTruncated = aiTruncated || aiOutcome.truncated
                        if (aiOutcome.questions.isNotEmpty()) {
                            effectiveMethod = ImportMethod.AI_ONLY
                            aiWarnings.add(0, "本地规则未能切分题目，已按设置自动转用 AI 整理")
                        }
                        aiOutcome.questions
                    }
                }
            }
            ImportMethod.AI_ONLY -> {
                if (cleanText.isBlank()) {
                    if (extraction.warnings.isEmpty()) {
                        aiWarnings += "文件未读取到可用文字，无法识别"
                    }
                    emptyList()
                } else {
                    val aiOutcome = runAiImport(
                        cleanText = cleanText,
                        localWithImages = localWithImages,
                        aiWarnings = aiWarnings,
                        imageWarnings = imageWarnings,
                        aiFailures = aiFailures,
                        onProgress = onProgress,
                        preResolvedClient = null,
                    )
                    aiTruncated = aiTruncated || aiOutcome.truncated
                    aiOutcome.questions
                }
            }
        }

        val warnings = buildList {
            addAll(extraction.warnings)
            if (effectiveMethod == ImportMethod.LOCAL_ONLY || questions.isEmpty()) {
                addAll(localParse?.warnings.orEmpty())
            }
            addAll(aiWarnings)
            addAll(imageWarnings)
        }.distinct()
        val blankExtractionFailure = if (questions.isEmpty() && extraction.text.isBlank()) 1 else 0
        ImportRun(
            method = effectiveMethod,
            extraction = extraction.copy(text = cleanText, embeddedImages = emptyMap()),
            questions = questions,
            warnings = warnings,
            failedCount = maxOf(blankExtractionFailure, aiFailures.size),
            aiFailures = aiFailures,
            aiTruncated = aiTruncated,
        )
    }

    private data class AiImportOutcome(
        val questions: List<DraftQuestion>,
        val truncated: Boolean,
    )

    private suspend fun runAiImport(
        cleanText: String,
        localWithImages: List<DraftQuestion>,
        aiWarnings: MutableList<String>,
        imageWarnings: MutableList<String>,
        aiFailures: MutableList<AiParseFailure>,
        onProgress: (String) -> Unit,
        preResolvedClient: AiClient?,
    ): AiImportOutcome {
        if (cleanText.length > OpenAiCompatibleAiClient.MAX_INPUT_CHARS) {
            aiWarnings += "文档文字超过 AI 单次处理上限（${OpenAiCompatibleAiClient.MAX_INPUT_CHARS} 字），超出部分未送入识别，建议拆分文档后分批导入"
        }
        val requestResult = requestAi(cleanText, aiWarnings, onProgress, preResolvedClient)
        aiFailures += requestResult.failures
        val aiResult = requestResult.questions
        val used = mutableSetOf<Int>()
        fun normNum(value: String): String =
            value.trim().trimEnd('.', '、', ')', '）', ':', '：')
        fun normStem(value: String): String =
            value.trim().replace(Regex("\\s+"), " ")
        val aiNumberCounts = aiResult.groupingBy { normNum(it.sourceNumber) }.eachCount()
        val matched = aiResult.mapIndexed { index, question ->
            val available = localWithImages.indices.filter { it !in used }
            val qStem = normStem(question.stem)
            val qNum = normNum(question.sourceNumber)
            val sameStem = available.filter { normStem(localWithImages[it].stem) == qStem }
            val sameNumber = available.filter {
                qNum.isNotBlank() && aiNumberCounts[qNum] == 1 &&
                    normNum(localWithImages[it].sourceNumber) == qNum
            }
            val sourceIndex = sameStem.singleOrNull() ?: sameNumber.singleOrNull()
            sourceIndex?.let(used::add)
            question.copy(images = sourceIndex?.let { localWithImages[it].images }.orEmpty())
        }
        val unmatchedWithImages = localWithImages.indices.filter { it !in used }
            .map { localWithImages[it] }.filter { it.images.isNotEmpty() }
        val resolved = when {
            unmatchedWithImages.isEmpty() -> matched
            matched.isEmpty() -> {
                imageWarnings += "部分图片未能与 AI 结果可靠匹配，已保留本地原题供核对"
                localWithImages.map { question ->
                    question.copy(
                        needsReview = true,
                        reviewReasons = (question.reviewReasons + "AI 结果与图片题无法可靠匹配，已保留本地原题").distinct(),
                    )
                }
            }
            else -> {
                imageWarnings += "部分图片题（${unmatchedWithImages.size} 道）未能与 AI 结果可靠匹配，已保留其余 AI 结果并追加本地图片原题供核对"
                matched + unmatchedWithImages.map { question ->
                    question.copy(
                        needsReview = true,
                        reviewReasons = (question.reviewReasons + "AI 结果与图片题无法可靠匹配，已保留本地原题").distinct(),
                    )
                }
            }
        }
        if (resolved.isEmpty() && aiWarnings.isEmpty()) {
            aiWarnings += "AI 未从文档中识别出题目，请检查文件内容或改用本地识别"
        }
        return AiImportOutcome(resolved, requestResult.truncated)
    }

    private suspend fun requestAi(
        text: String,
        warnings: MutableList<String>,
        onProgress: (String) -> Unit,
        preResolvedClient: AiClient?,
    ): AiRequestOutcome {
        if (text.isBlank()) return AiRequestOutcome(emptyList())
        val client = preResolvedClient ?: runCatching { aiClientProvider() }.getOrElse { error ->
            if (error is CancellationException) throw error
            val message = "AI 配置不可用：${error.message ?: "未知错误"}"
            warnings += message
            return AiRequestOutcome(
                questions = emptyList(),
                failures = listOf(AiParseFailure(kind = AiParseFailureKind.BATCH, reason = message)),
            )
        }
        if (client == null) {
            val message = "尚未配置 AI 服务，请先在「我的 → AI 服务」中填写并保存 API Key"
            warnings += message
            return AiRequestOutcome(
                questions = emptyList(),
                failures = listOf(AiParseFailure(kind = AiParseFailureKind.BATCH, reason = message)),
            )
        }
        onProgress("正在调用 AI 识别题目…")
        return try {
            val result = client.parseQuestionsDetailed(text, onProgress)
            warnings += result.warnings
            warnings += result.visibilityWarnings()
            val questions = result.questions.map { question ->
                val validation = DraftValidator.validate(question)
                val reasons = (validation.reasons + question.reviewReasons).distinct()
                question.copy(
                    needsReview = reasons.isNotEmpty(),
                    reviewReasons = reasons,
                )
            }
            AiRequestOutcome(questions, result.failures, result.truncated)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = "AI 识别失败：${error.message ?: "未知错误"}"
            warnings += message
            AiRequestOutcome(
                questions = emptyList(),
                failures = listOf(AiParseFailure(kind = AiParseFailureKind.BATCH, reason = message)),
            )
        }
    }

    private data class AiRequestOutcome(
        val questions: List<DraftQuestion>,
        val failures: List<AiParseFailure> = emptyList(),
        val truncated: Boolean = false,
    )
}
