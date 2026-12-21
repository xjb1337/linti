package com.xjb.linti.domain

import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmImportUseCase
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.LocalQuestionParser
import com.xjb.linti.data.import.OpenAiCompatibleAiClient
import com.xjb.linti.data.repo.LintiRepository
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.LintiDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class GroupedQuestionsAndImportTest {
    private fun q(
        id: Long,
        groupId: Long? = null,
        groupOrder: Int = 0,
        groupType: QuestionGroupType? = null,
        sharedOptions: List<QuestionOption> = emptyList(),
    ) = Question(
        id = id,
        bankId = 1,
        sourceNumber = "$id",
        type = QuestionType.SINGLE,
        stem = "题干 $id",
        options = if (groupType == QuestionGroupType.SHARED_OPTIONS) emptyList() else listOf(
            QuestionOption("A", "选项A"),
            QuestionOption("B", "选项B"),
        ),
        answer = "A",
        explanation = "",
        sourceFileName = "t.txt",
        createdAt = id,
        updatedAt = id,
        groupId = groupId,
        groupOrder = groupOrder,
        sharedStem = groupId?.let { "共享题干 $it" },
        groupType = groupType,
        sharedOptions = sharedOptions,
    )

    @Test
    fun examBuilderAndTopicPracticeNeverSplitGroupsAcross100Seeds() {
        val grouped = listOf(
            q(1, groupId = 100, groupOrder = 0),
            q(2, groupId = 100, groupOrder = 1),
            q(3, groupId = 100, groupOrder = 2),
            q(4, groupId = 200, groupOrder = 0),
            q(5, groupId = 200, groupOrder = 1),
            q(6, groupId = null),
            q(7, groupId = null),
        )
        val builder = ExamBuilder()
        val config = ExamConfig(singleCount = 5, passScore = 0.0)
        repeat(100) { seed ->
            val result = builder.build(config, grouped, random = Random(seed))
            assertEquals(null, result.error)
            val ids = result.questions.map { it.questionId }
            val g100 = ids.filter { it in 1L..3L }
            if (g100.isNotEmpty()) {
                assertEquals(listOf(1L, 2L, 3L), g100)
                val first = ids.indexOf(1L)
                assertEquals(listOf(1L, 2L, 3L), ids.subList(first, first + 3))
            }
            val g200 = ids.filter { it in 4L..5L }
            if (g200.isNotEmpty()) {
                assertEquals(listOf(4L, 5L), g200)
                val first = ids.indexOf(4L)
                assertEquals(listOf(4L, 5L), ids.subList(first, first + 2))
            }

            val drawn = TopicPractice.drawQuestions(grouped, count = 5, random = Random(seed))
            assertTrue(drawn is TopicDrawResult.Success)
            val dIds = (drawn as TopicDrawResult.Success).questions.map { it.id }
            val dg100 = dIds.filter { it in 1L..3L }
            if (dg100.isNotEmpty()) {
                val first = dIds.indexOf(1L)
                assertEquals(listOf(1L, 2L, 3L), dIds.subList(first, first + 3))
            }
        }
    }

    @Test
    fun optionShufflerShufflesSharedOptionsConsistentlyPerGroupId() {
        val shared = listOf(
            QuestionOption("A", "甲"),
            QuestionOption("B", "乙"),
            QuestionOption("C", "丙"),
            QuestionOption("D", "丁"),
            QuestionOption("E", "戊"),
        )
        val first = q(1, groupId = 10, groupOrder = 0, groupType = QuestionGroupType.SHARED_OPTIONS, sharedOptions = shared)
        val second = q(2, groupId = 10, groupOrder = 1, groupType = QuestionGroupType.SHARED_OPTIONS, sharedOptions = shared).copy(answer = "C")
        val q1 = OptionShuffler.toQuizQuestion(first, points = 1.0, shuffleOptions = true, sharedGroupSeed = 42L)
        val q2 = OptionShuffler.toQuizQuestion(second, points = 1.0, shuffleOptions = true, sharedGroupSeed = 42L)
        assertEquals(q1.options, q2.options)
        assertEquals(q1.labelMap, q2.labelMap)
        assertEquals("甲", q1.options.first { it.label == q1.correctAnswer }.text)
        assertEquals("丙", q2.options.first { it.label == q2.correctAnswer }.text)
    }

    @Test
    fun localParserAndConfirmImportCreateSingleGroupForSharedStemQuestions() = runBlocking {
        val raw = """
            （1~3题共用题干）
            患者男，58岁，反复胸痛3年，加重2小时。
            1. 首选检查是？
            A. 心电图
            B. 胸片
            答案：A
            2. 最可能诊断是？
            A. 心肌梗死
            B. 肺炎
            答案：A
            3. 首选治疗原则是？
            A. 再灌注治疗
            B. 观察
            答案：A
        """.trimIndent()
        val parsed = LocalQuestionParser().parse(raw)
        assertEquals(3, parsed.questions.size)
        assertEquals(1, parsed.questions.map { it.draftGroupKey }.distinct().size)
        assertTrue(parsed.questions.all { it.groupType == QuestionGroupType.SHARED_STEM })
        assertTrue(parsed.questions.all { it.sharedStem?.contains("反复胸痛") == true })

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            val result = ConfirmImportUseCase(repo).execute(
                drafts = parsed.questions,
                target = ConfirmTarget(newBankName = "导入题组库"),
                sourceFileName = "group.txt",
                importJobId = null,
                now = 100,
            )
            assertTrue(result is ConfirmImportResult.Success)
            val bankId = (result as ConfirmImportResult.Success).value.bankId
            assertEquals(1, db.questionGroupDao().getByBank(bankId).size)
            val saved = repo.getQuestions(bankId)
            assertEquals(3, saved.size)
            val gid = saved.first().groupId
            assertTrue(gid != null && saved.all { it.groupId == gid })
            assertEquals(listOf(0, 1, 2), saved.map { it.groupOrder })
            assertTrue(saved.all { it.sharedStem?.contains("反复胸痛") == true })
        } finally {
            db.close()
        }
    }

    @Test
    fun localParserStripsGroupHeadersFromPreviousQuestionAndValidatesSharedOptionsAndMaterial() {
        val raw = """
            1. 独立普通题的题干内容？
            A. 普通甲
            B. 普通乙
            答案：A
            解析：普通解析。

            （2~3题共用备选答案）
            A. 阿司匹林
            B. 氯吡格雷
            C. 肝素
            2. 环氧酶抑制剂是？
            答案：A
            3. P2Y12受体拮抗剂是？
            答案：B

            材料如下：
            患者女，42岁，持续发热1周。
            4. 首选检查？
            A. 血培养
            B. 脑电图
            答案：A
            5. 最可能病因？
            A. 细菌感染
            B. 过敏
            答案：A
            6. 首选药物？
            A. 抗生素
            B. 激素
            答案：A
        """.trimIndent()
        val parsed = LocalQuestionParser().parse(raw)
        assertEquals(6, parsed.questions.size)

        val q1 = parsed.questions[0]
        assertEquals(null, q1.draftGroupKey)
        assertTrue(!q1.explanation.contains("共用备选答案"))
        assertTrue(!q1.stem.contains("共用备选答案"))

        val q2 = parsed.questions[1]
        val q3 = parsed.questions[2]
        assertEquals(QuestionGroupType.SHARED_OPTIONS, q2.groupType)
        assertEquals(q2.draftGroupKey, q3.draftGroupKey)
        assertEquals(3, q2.sharedOptions.size)
        assertTrue("B型配伍题不应误报选项不足: ${q2.reviewReasons}", q2.reviewReasons.none { "选项不足" in it })
        assertTrue("B型配伍题不应误报选项不足: ${q3.reviewReasons}", q3.reviewReasons.none { "选项不足" in it })

        val matQuestions = parsed.questions.subList(3, 6)
        assertEquals(1, matQuestions.map { it.draftGroupKey }.distinct().size)
        assertTrue(matQuestions.all { it.groupType == QuestionGroupType.SHARED_STEM && it.sharedStem?.contains("持续发热") == true })
        assertEquals(listOf(0, 1, 2), matQuestions.map { it.groupOrder })
    }

    @Test
    fun aiClientParsesGroupSchemaFieldsAndAssignsOrder() {
        val client = OpenAiCompatibleAiClient(baseUrl = "https://example.com/v1", apiKey = "sk-test-key")
        val content = """
            {"questions":[
              {"sourceNumber":"1","type":"SINGLE","stem":"子题1","options":[],"answer":"A","explanation":"","groupKey":"g1","groupType":"SHARED_OPTIONS","sharedStem":"配伍提示","sharedOptions":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]},
              {"sourceNumber":"2","type":"SINGLE","stem":"子题2","options":[],"answer":"B","explanation":"","groupKey":"g1","groupType":"SHARED_OPTIONS","sharedStem":"配伍提示","sharedOptions":[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]},
              {"sourceNumber":"3","type":"SINGLE","stem":"非法组降级单题","options":[{"label":"A","text":"对"},{"label":"B","text":"错"}],"answer":"A","explanation":"","groupKey":"bad","groupType":"UNKNOWN"}
            ]}
        """.trimIndent()
        val drafts = client.parseQuestionArray(content)
        assertEquals(3, drafts.size)
        assertEquals("g1", drafts[0].draftGroupKey)
        assertEquals(QuestionGroupType.SHARED_OPTIONS, drafts[0].groupType)
        assertEquals(2, drafts[0].sharedOptions.size)
        assertEquals(0, drafts[0].groupOrder)
        assertEquals(1, drafts[1].groupOrder)
        assertEquals(null, drafts[2].draftGroupKey)
        assertEquals(null, drafts[2].groupType)
    }

    @Test
    fun groupSelectorWrongFirstAndOrderPreservingKeepGroupsIntact() {
        val questions = listOf(
            q(1, groupId = 10, groupOrder = 0),
            q(2, groupId = 10, groupOrder = 1),
            q(3, groupId = 10, groupOrder = 2),
            q(4, groupId = null),
            q(5, groupId = null),
        )
        // 仅同组第 2 题为错题：整组应一起优先抽出且不拆散
        val drawn = GroupSelector.drawGroupedWithWrongFirst(
            candidates = questions,
            wrongQuestionIds = setOf(2L),
            count = 4,
            random = Random(7),
        )
        assertEquals(listOf(1L, 2L, 3L), drawn.take(3).map { it.id })
        assertEquals(4, drawn.size)

        // 乱序输入按组重排连续且 groupOrder 递增
        val unordered = listOf(
            q(3, groupId = 10, groupOrder = 2),
            q(4, groupId = null),
            q(1, groupId = 10, groupOrder = 0),
            q(2, groupId = 10, groupOrder = 1),
        )
        assertEquals(listOf(1L, 2L, 3L, 4L), GroupSelector.orderPreservingGroups(unordered).map { it.id })
    }
}
