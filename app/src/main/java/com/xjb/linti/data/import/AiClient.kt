package com.xjb.linti.data.import

import com.xjb.linti.domain.DraftQuestion
import java.io.File

enum class AiParseFailureKind {
    ITEM,
    BATCH,
    PAGE,
}

data class AiParseFailure(
    val kind: AiParseFailureKind,
    val batchNumber: Int? = null,
    val itemNumber: Int? = null,
    val pageNumber: Int? = null,
    val reason: String,
)

data class AiParseResult(
    val questions: List<DraftQuestion>,
    val warnings: List<String> = emptyList(),
    val sourcePages: Map<Int, Int> = emptyMap(),
    val failures: List<AiParseFailure> = emptyList(),
    val truncated: Boolean = false,
) {
    val failedCount: Int get() = failures.size
}

internal fun AiParseResult.visibilityWarnings(): List<String> = buildList {
    if (failures.isNotEmpty() && warnings.none { warning ->
            listOf("无法解析", "失败", "未能", "未定位").any(warning::contains)
        }
    ) {
        add("AI 响应有 $failedCount 项/批/页未能处理，已保留 ${questions.size} 题，请核对原文件")
    }
    if (truncated && warnings.none { "截断" in it }) {
        add("AI 输出被截断，已恢复 ${questions.size} 题，其余题目可能缺失，请核对原文件")
    }
}

data class MultimodalImageInput(
    val bytes: ByteArray,
    val mimeType: String = "image/jpeg",
    val pageNumber: Int? = null,
)

data class PdfMultimodalTextResult(
    val text: String,
    val warnings: List<String> = emptyList(),
    val failures: List<AiParseFailure> = emptyList(),
) {
    val failedCount: Int get() = failures.size
}

interface AiClient {
    suspend fun parseQuestions(text: String): List<DraftQuestion>

    suspend fun parseQuestions(text: String, onProgress: (String) -> Unit): List<DraftQuestion> =
        parseQuestions(text)

    suspend fun parseQuestionsDetailed(
        text: String,
        onProgress: (String) -> Unit = {},
    ): AiParseResult = AiParseResult(parseQuestions(text, onProgress))

    suspend fun parseImagesWithMultimodal(
        images: List<MultimodalImageInput>,
        onProgress: (String) -> Unit = {},
    ): AiParseResult {
        throw UnsupportedOperationException("当前 AI 客户端不支持图片多模态导题")
    }

    suspend fun parsePdfWithMultimodal(
        pdfFile: File,
        scanPageIndices: List<Int>? = null,
        fileName: String = pdfFile.name,
        onProgress: (String) -> Unit = {},
    ): AiParseResult {
        throw UnsupportedOperationException("当前 AI 客户端不支持 PDF 多模态导题")
    }

    suspend fun extractTextFromPdfWithMultimodal(
        pdfFile: File,
        scanPageIndices: List<Int>? = null,
        fileName: String = pdfFile.name,
        onProgress: (String) -> Unit = {},
    ): PdfMultimodalTextResult {
        throw UnsupportedOperationException("当前 AI 客户端不支持扫描版 PDF 多模态文字提取")
    }
}

class AiConfigurationException(message: String) : IllegalArgumentException(message)
