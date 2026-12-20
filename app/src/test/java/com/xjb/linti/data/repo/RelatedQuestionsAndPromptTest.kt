package com.xjb.linti.data.repo

import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.OpenAiExplanationClient
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelatedQuestionsAndPromptTest {
    private fun q(
        id: Long,
        bankId: Long = 1L,
        stem: String,
        kp: String? = null,
        tags: String? = null,
    ) = Question(
        id = id,
        bankId = bankId,
        sourceNumber = "$id",
        type = QuestionType.SINGLE,
        stem = stem,
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = "A",
        explanation = "",
        tags = tags,
        knowledgePoint = kp,
        sourceFileName = "test.txt",
        createdAt = id,
        updatedAt = id,
    )

    @Test
    fun rankRelatedQuestionsPrioritizesSameKpThenTagThenStemSimilarityAndStaysInBank() {
        val target = q(
            id = 1,
            bankId = 1,
            stem = "心血管疾病患者高血压治疗首选药物是什么",
            kp = "高血压用药",
            tags = "内科,循环系统",
        )
        val sameKp = q(id = 2, bankId = 1, stem = "完全不相关题干", kp = "  高血压用药 ")
        val sameTag = q(id = 3, bankId = 1, stem = "另一道不相关题干", kp = "其他", tags = "循环系统")
        val similarStem = q(id = 4, bankId = 1, stem = "心血管疾病患者高血压治疗常用药物是什么")
        val unrelated = q(id = 5, bankId = 1, stem = "太阳系八大行星中体积最大的是哪个")
        val otherBank = q(id = 6, bankId = 2, stem = "心血管疾病患者高血压治疗首选药物是什么", kp = "高血压用药")

        val ranked = rankRelatedQuestions(
            target = target,
            candidates = listOf(target, unrelated, otherBank, similarStem, sameTag, sameKp),
            limit = 15,
        )
        assertEquals(listOf(2L, 3L, 4L), ranked.map { it.id })
    }

    @Test
    fun aiExplanationPromptAppendsStructuredHeadingsAndKeepsExistingKeywords() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"### 考点定位\nok"}}]}"""))
            val client = OpenAiExplanationClient(
                OkHttpClient.Builder().addInterceptor { chain ->
                    val orig = chain.request()
                    chain.proceed(orig.newBuilder().url(server.url(orig.url.encodedPath)).build())
                }.build(),
            )
            client.explain(
                question = q(id = 1, stem = "题干"),
                config = AiExplanationConfig("https://example.com/v1", "sk-test-key", "model-x", "OPENAI"),
            )
            val body = JSONObject(server.takeRequest().body.readUtf8())
            val system = body.getJSONArray("messages").getJSONObject(0).getString("content")
            assertTrue(system.contains("### 考点定位"))
            assertTrue(system.contains("### 逐项分析"))
            assertTrue(system.contains("### 速记口诀"))
            assertTrue(system.contains("- **A**："))
            listOf("标准答案", "不要更改答案", "正确答案为什么成立", "其他选项为什么不对", "3–6 句").forEach {
                assertTrue("missing keyword: $it", system.contains(it))
            }
        } finally {
            server.shutdown()
        }
    }
}
