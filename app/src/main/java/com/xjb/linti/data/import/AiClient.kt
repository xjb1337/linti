package com.xjb.linti.data.import

import com.xjb.linti.domain.DraftQuestion

data class AiParseResult(
    val questions: List<DraftQuestion>,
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
}

class AiConfigurationException(message: String) : IllegalArgumentException(message)
