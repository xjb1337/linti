package com.xjb.linti.data.import

import com.xjb.linti.domain.DraftQuestion
import java.io.File

data class AiParseResult(
    val questions: List<DraftQuestion>,
    val warnings: List<String> = emptyList(),
    val sourcePages: Map<Int, Int> = emptyMap(),
)

data class MultimodalImageInput(
    val bytes: ByteArray,
    val mimeType: String = "image/jpeg",
    val pageNumber: Int? = null,
)

data class PdfMultimodalTextResult(
    val text: String,
    val warnings: List<String> = emptyList(),
)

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
