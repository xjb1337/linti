package com.xjb.linti.domain

import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmImportUseCase
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.LocalQuestionParser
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
    fun optionShufflerKeepsSharedOptionsUnshuffled() {
        val shared = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙"), QuestionOption("C", "丙"))
        val question = q(1, groupId = 10, groupType = QuestionGroupType.SHARED_OPTIONS, sharedOptions = shared)
        val quizQ = OptionShuffler.toQuizQuestion(question, points = 1.0, shuffleOptions = true, random = Random(42))
        assertEquals(shared, quizQ.options)
        assertTrue(quizQ.labelMap.isEmpty())
        assertEquals("A", quizQ.correctAnswer)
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
}
