package com.xjb.linti.data.aigeneration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.FakeExplanationSettings
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class AiQuestionGroupBatchIsolationTest {
    private lateinit var db: LintiDatabase
    private lateinit var repo: LintiRepository
    private var bankId = 0L

    @Before
    fun setUp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db)
        bankId = repo.createBank("X型配对题库")
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun separateBatchesWithSameDraftGroupKeyStayIsolatedOnEditAndApproval() = runBlocking {
        var batchCall = 0
        val client = object : AiQuestionClient {
            override suspend fun generate(
                source: AiQuestionSource,
                type: QuestionType,
                count: Int,
                config: AiExplanationConfig,
            ): List<AiDraftFields> = emptyList()

            override suspend fun generate(
                source: AiQuestionSource,
                counts: Map<QuestionType, Int>,
                xPairGroupCount: Int,
                config: AiExplanationConfig,
                avoidStems: List<String>,
            ): List<AiDraftFields> {
                batchCall += 1
                val batchLabel = "批次$batchCall"
                val sharedOpts = listOf(
                    QuestionOption("A", "${batchLabel}选项A"),
                    QuestionOption("B", "${batchLabel}选项B"),
                    QuestionOption("C", "${batchLabel}选项C"),
                    QuestionOption("D", "${batchLabel}选项D"),
                    QuestionOption("E", "${batchLabel}选项E"),
                )
                return listOf(
                    AiDraftFields(
                        type = "MULTI",
                        stem = "${batchLabel}子题1",
                        options = emptyList(),
                        answer = "AB",
                        explanation = "解析1",
                        draftGroupKey = "xpair-1",
                        groupType = QuestionGroupType.SHARED_OPTIONS.name,
                        sharedOptions = sharedOpts,
                        groupOrder = 0,
                    ),
                    AiDraftFields(
                        type = "MULTI",
                        stem = "${batchLabel}子题2",
                        options = emptyList(),
                        answer = "CD",
                        explanation = "解析2",
                        draftGroupKey = "xpair-1",
                        groupType = QuestionGroupType.SHARED_OPTIONS.name,
                        sharedOptions = sharedOpts,
                        groupOrder = 1,
                    ),
                )
            }

            override suspend fun generateMaterial(
                batch: MaterialBatch,
                config: AiExplanationConfig,
            ): List<AiDraftFields> = emptyList()
        }

        val ai = AiQuestionRepository(db, FakeExplanationSettings(), client) { 1000L }

        // 对同一题库发起两次 X 型配对题生成，两批客户端都返回 "xpair-1"
        ai.generate(AiQuestionTarget.Existing(bankId), "主题一", emptyList(), emptyMap(), xPairGroupCount = 1)
        ai.generate(AiQuestionTarget.Existing(bankId), "主题二", emptyList(), emptyMap(), xPairGroupCount = 1)

        val drafts = db.aiQuestionDraftDao().getByBank(bankId).map { it.toDraft() }
        assertEquals(4, drafts.size)

        val batch1Drafts = drafts.filter { it.fields.stem.startsWith("批次1") }
        val batch2Drafts = drafts.filter { it.fields.stem.startsWith("批次2") }
        assertEquals(2, batch1Drafts.size)
        assertEquals(2, batch2Drafts.size)

        val key1 = batch1Drafts[0].fields.draftGroupKey
        val key2 = batch2Drafts[0].fields.draftGroupKey
        assertNotNull(key1)
        assertNotNull(key2)
        assertEquals(key1, batch1Drafts[1].fields.draftGroupKey)
        assertEquals(key2, batch2Drafts[1].fields.draftGroupKey)
        assertNotEquals(key1, key2)
        assertTrue(key1!!.endsWith("_xpair-1"))
        assertTrue(key2!!.endsWith("_xpair-1"))

        // 修改第 2 批的共用选项，不应覆盖第 1 批
        val editedOpts = batch2Drafts[0].fields.sharedOptions.map {
            if (it.label == "A") it.copy(text = "批次2新选项A") else it
        }
        ai.update(batch2Drafts[0].id, batch2Drafts[0].fields.copy(sharedOptions = editedOpts))

        val reloaded = db.aiQuestionDraftDao().getByBank(bankId).map { it.toDraft() }
        val b1After = reloaded.filter { it.fields.stem.startsWith("批次1") }
        val b2After = reloaded.filter { it.fields.stem.startsWith("批次2") }
        assertTrue(b1After.all { it.fields.sharedOptions.first().text == "批次1选项A" })
        assertTrue(b2After.all { it.fields.sharedOptions.first().text == "批次2新选项A" })

        // 入库后必须生成 2 个独立题组，且各自共用选项互不污染
        ai.approveAll(reloaded.map { it.id })
        val questions = repo.getQuestions(bankId)
        assertEquals(4, questions.size)
        val groupIds = questions.mapNotNull { it.groupId }.distinct()
        assertEquals(2, groupIds.size)
        val q1 = questions.first { it.stem == "批次1子题1" }
        val q2 = questions.first { it.stem == "批次2子题1" }
        assertNotEquals(q1.groupId, q2.groupId)
        assertEquals("批次1选项A", q1.sharedOptions.first().text)
        assertEquals("批次2新选项A", q2.sharedOptions.first().text)
    }
}
