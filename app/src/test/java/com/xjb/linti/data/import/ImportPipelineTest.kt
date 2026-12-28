package com.xjb.linti.data.import

import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ImportPipelineTest {
    private val localText = """
        1. 流水线虚构题干是否完整？
        A. 甲
        B. 乙
        答案：A
    """.trimIndent()

    @Test
    fun `local only parses without calling AI`() = runTest {
        var calls = 0
        val pipeline = pipeline(
            aiClient = FakeAiClient {
                calls++
                emptyList()
            },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.LOCAL_ONLY,
        )

        assertEquals(1, run.questions.size)
        assertEquals(0, calls)
        assertEquals(ImportMethod.LOCAL_ONLY, run.method)
    }

    @Test
    fun `AI only uses fake client and keeps valid output unflagged`() = runTest {
        var receivedText = ""
        val pipeline = pipeline(
            aiClient = FakeAiClient {
                receivedText = it
                listOf(aiQuestion(needsReview = false))
            },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
        )

        assertTrue(receivedText.contains("流水线"))
        assertEquals(1, run.questions.size)
        assertFalse(run.questions.single().needsReview)
        assertTrue(run.questions.single().reviewReasons.isEmpty())
    }

    @Test
    fun `AI only still marks output for review when validation fails or AI flags reasons`() = runTest {
        val pipeline = pipeline(
            aiClient = FakeAiClient {
                listOf(
                    aiQuestion(needsReview = false).copy(answer = ""),
                    aiQuestion(needsReview = true).copy(reviewReasons = listOf("题干疑有ocr错字")),
                )
            },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
        )

        assertEquals(2, run.questions.size)
        assertTrue(run.questions.all { it.needsReview })
        assertTrue(run.questions[0].reviewReasons.isNotEmpty())
        assertTrue(run.questions[1].reviewReasons.contains("题干疑有ocr错字"))
    }

    @Test
    fun `AI exception is contained and reported`() = runTest {
        val pipeline = pipeline(
            aiClient = FakeAiClient { error("模拟网络失败") },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
        )

        assertTrue(run.questions.isEmpty())
        assertTrue(run.warnings.any { it.contains("AI 识别失败") })
        assertEquals(1, run.failedCount)
    }

    @Test
    fun `AI detailed response carries rejected item count and warning`() = runTest {
        val pipeline = pipeline(
            aiClient = FakeDetailedAiClient {
                AiParseResult(
                    questions = listOf(aiQuestion(needsReview = false)),
                    failures = listOf(
                        AiParseFailure(
                            kind = AiParseFailureKind.ITEM,
                            batchNumber = 1,
                            itemNumber = 2,
                            reason = "不是题目对象",
                        ),
                        AiParseFailure(
                            kind = AiParseFailureKind.ITEM,
                            batchNumber = 1,
                            itemNumber = 3,
                            reason = "缺少题干",
                        ),
                    ),
                )
            },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
        )

        assertEquals(1, run.questions.size)
        assertEquals(2, run.failedCount)
        assertTrue(run.warnings.any { "2 项/批/页" in it })
    }

    @Test
    fun `truncated AI response stays visible without inventing a failure count`() = runTest {
        val pipeline = pipeline(
            aiClient = FakeDetailedAiClient {
                AiParseResult(
                    questions = listOf(aiQuestion(needsReview = false)),
                    truncated = true,
                )
            },
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
        )

        assertEquals(1, run.questions.size)
        assertEquals(0, run.failedCount)
        assertTrue(run.warnings.any { "截断" in it && "已恢复 1 题" in it })
    }

    @Test
    fun `AI only reports progress and missing key warning`() = runTest {
        val progresses = mutableListOf<String>()
        val missingPipeline = pipeline(aiClient = null)
        val missingRun = missingPipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
            onProgress = { progresses += it },
        )
        assertTrue(missingRun.questions.isEmpty())
        assertTrue(missingRun.warnings.any { it.contains("尚未配置 AI 服务") })
        assertTrue(progresses.any { it.contains("读取") })

        progresses.clear()
        val okPipeline = pipeline(aiClient = FakeAiClient { listOf(aiQuestion(needsReview = false)) })
        val okRun = okPipeline.run(
            input = ByteArrayInputStream(localText.toByteArray()),
            fileName = "questions.txt",
            method = ImportMethod.AI_ONLY,
            onProgress = { progresses += it },
        )
        assertEquals(1, okRun.questions.size)
        assertTrue(progresses.any { it.contains("调用 AI") })
    }

    @Test
    fun `local only falls back to AI when enabled and local parsing finds nothing`() = runTest {
        val unnumberedText = "无题号纯段落：下面哪项描述正确？选项甲与选项乙，正确答案是甲。"
        var aiCalls = 0
        val registry = DocumentExtractorRegistry(
            extractors = mapOf(DocumentKind.TXT to TxtDocumentExtractor()),
        )
        val fallbackOn = ImportPipeline(
            extractorRegistry = registry,
            parser = LocalQuestionParser(),
            aiClientProvider = {
                FakeAiClient {
                    aiCalls++
                    listOf(aiQuestion(needsReview = false))
                }
            },
            callAiWhenLocalFailsProvider = { true },
        )
        val runOn = fallbackOn.run(
            input = ByteArrayInputStream(unnumberedText.toByteArray()),
            fileName = "unnumbered.txt",
            method = ImportMethod.LOCAL_ONLY,
        )
        assertEquals(1, aiCalls)
        assertEquals(1, runOn.questions.size)
        assertEquals(ImportMethod.AI_ONLY, runOn.method)
        assertTrue(runOn.warnings.any { "自动转用 AI" in it })

        aiCalls = 0
        val fallbackOff = ImportPipeline(
            extractorRegistry = registry,
            parser = LocalQuestionParser(),
            aiClientProvider = {
                FakeAiClient {
                    aiCalls++
                    listOf(aiQuestion(needsReview = false))
                }
            },
            callAiWhenLocalFailsProvider = { false },
        )
        val runOff = fallbackOff.run(
            input = ByteArrayInputStream(unnumberedText.toByteArray()),
            fileName = "unnumbered.txt",
            method = ImportMethod.LOCAL_ONLY,
        )
        assertEquals(0, aiCalls)
        assertTrue(runOff.questions.isEmpty())
        assertEquals(ImportMethod.LOCAL_ONLY, runOff.method)
    }

    private fun pipeline(aiClient: AiClient?): ImportPipeline {
        val registry = DocumentExtractorRegistry(
            extractors = mapOf(DocumentKind.TXT to TxtDocumentExtractor()),
        )
        return ImportPipeline(
            extractorRegistry = registry,
            parser = LocalQuestionParser(),
            aiClientProvider = { aiClient },
        )
    }

    private fun aiQuestion(
        needsReview: Boolean,
        answer: String = "A",
    ) = DraftQuestion(
        sourceNumber = "1",
        type = QuestionType.SINGLE,
        stem = "AI 返回的虚构题干是否完整？",
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = answer,
        explanation = "AI 返回的虚构解析",
        needsReview = needsReview,
    )

    private class FakeAiClient(
        private val block: (String) -> List<DraftQuestion>,
    ) : AiClient {
        override suspend fun parseQuestions(text: String): List<DraftQuestion> = block(text)
    }

    private class FakeDetailedAiClient(
        private val block: (String) -> AiParseResult,
    ) : AiClient {
        override suspend fun parseQuestions(text: String): List<DraftQuestion> =
            block(text).questions

        override suspend fun parseQuestionsDetailed(
            text: String,
            onProgress: (String) -> Unit,
        ): AiParseResult = block(text)
    }
}
