package com.xjb.linti.data.aigeneration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.backup.BackupPayload
import com.xjb.linti.data.db.AiQuestionDraftEntity
import com.xjb.linti.data.db.JsonCodec
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.explanation.AiExplanationConfig
import com.xjb.linti.data.explanation.FakeExplanationSettings
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.ui.AiQuestionCoordinator
import com.xjb.linti.ui.screens.selectApprovableDraftIds
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import android.database.sqlite.SQLiteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class AiQuestionDraftRecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: LintiDatabase
    private lateinit var repository: LintiRepository
    private lateinit var ai: AiQuestionRepository

    private val validFields = AiDraftFields(
        type = QuestionType.SINGLE.name,
        stem = "虚构题干",
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = "A",
        explanation = "虚构解析",
    )

    private fun sharedFields(groupKey: String, order: Int = 0) = validFields.copy(
        groupType = QuestionGroupType.SHARED_OPTIONS.name,
        draftGroupKey = groupKey,
        sharedStem = "共用材料",
        sharedOptions = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        options = emptyList(),
        groupOrder = order,
    )

    private val unusedClient = object : AiQuestionClient {
        override suspend fun generate(
            source: AiQuestionSource,
            type: QuestionType,
            count: Int,
            config: AiExplanationConfig,
        ): List<AiDraftFields> = error("本测试不调用模型")
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LintiRepository(db)
        ai = AiQuestionRepository(db, FakeExplanationSettings(), unusedClient)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `backup rejects malformed ai draft internals but accepts incomplete editable fields`() {
        val entities = listOf(
            AiQuestionDraftEntity(
                id = 7,
                bankId = 1,
                payload = AiDraftCodec.encode(
                    AiDraftFields(stem = "", options = emptyList(), answer = "", explanation = ""),
                ),
                problemsJson = "[]",
                createdAt = 10,
            ),
        )
        val base = BackupPayload(
            exportedAt = 1,
            banks = listOf(QuestionBankEntity(1, "虚构题库", 1, 1)),
            aiQuestionDrafts = entities,
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(base))
        assertEquals("", decoded.aiQuestionDrafts.single().payload.let(AiDraftCodec::decode).stem)

        val malformed = listOf(
            "{" to "[]",
            "[]" to "[]",
            """{"stem":3}""" to "[]",
            AiDraftCodec.encode(validFields) to "{}",
            AiDraftCodec.encode(validFields) to "[1]",
            AiDraftCodec.encode(validFields) to """["提醒",3]""",
        )
        malformed.forEach { (payload, problems) ->
            val json = BackupCodec.encode(
                base.copy(
                    aiQuestionDrafts = listOf(entities.single().copy(payload = payload, problemsJson = problems)),
                ),
            )
            val failure = runCatching { BackupCodec.decode(json) }.exceptionOrNull()
            assertTrue("损坏内部 JSON 必须拒绝: $payload / $problems", failure != null)
            assertTrue(
                "错误应标明草稿编号和类别且不泄露原文: ${failure?.message}",
                failure?.message.orEmpty().contains("#7") &&
                    failure?.message.orEmpty().contains("AI 出题草稿"),
            )
            assertTrue(failure?.message.orEmpty().length < 120)
        }
    }

    @Test
    fun `repository isolates a bad draft and other drafts remain editable`() = runBlocking {
        val bankId = repository.createBank("虚构题库")
        val ids = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = AiDraftCodec.encode(validFields),
                    problemsJson = "[]",
                    createdAt = 1,
                ),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = "{",
                    problemsJson = "[]",
                    createdAt = 2,
                ),
            ),
        )

        val visible = ai.observe(bankId).first()
        assertEquals(ids.first(), visible.single().id)

        val edited = validFields.copy(stem = "修正后题干")
        ai.update(ids.first(), edited)
        assertEquals("修正后题干", AiDraftCodec.decode(db.aiQuestionDraftDao().get(ids.first())!!.payload).stem)
        assertEquals("{", db.aiQuestionDraftDao().get(ids.last())!!.payload)
    }

    @Test
    fun `corrupt group sibling blocks that group but not an unrelated group`() = runBlocking {
        val bankId = repository.createBank("虚构题库")
        val brokenFields = sharedFields("broken-group")
        val goodFields = sharedFields("good-group")
        val ids = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(bankId = bankId, payload = AiDraftCodec.encode(brokenFields), problemsJson = "[]", createdAt = 1),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = """{"type":"SINGLE","stem":"坏同组","groupType":"SHARED_OPTIONS","draftGroupKey":"broken-group","options":"bad"}""",
                    problemsJson = "[]",
                    createdAt = 2,
                ),
                AiQuestionDraftEntity(bankId = bankId, payload = AiDraftCodec.encode(goodFields), problemsJson = "[]", createdAt = 3),
            ),
        )

        assertTrue(runCatching { ai.approveGroup(bankId, "broken-group") }.isFailure)
        assertEquals(emptyList<Any>(), repository.getQuestions(bankId))
        assertTrue(db.aiQuestionDraftDao().get(ids[0]) != null)

        ai.approveGroup(bankId, "good-group")
        assertEquals(1, repository.getQuestions(bankId).size)
        assertEquals(null, db.aiQuestionDraftDao().get(ids[2]))
        assertTrue(db.aiQuestionDraftDao().get(ids[1]) != null)
    }

    @Test
    fun `editing shared group metadata is atomic when a group sibling is corrupt`() = runBlocking {
        val bankId = repository.createBank("虚构题库")
        val original = sharedFields("group-edit")
        val ids = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(bankId = bankId, payload = AiDraftCodec.encode(original), problemsJson = "[]", createdAt = 1),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = """{"groupType":"SHARED_OPTIONS","draftGroupKey":"group-edit","options":"bad"}""",
                    problemsJson = "[]",
                    createdAt = 2,
                ),
            ),
        )

        assertTrue(
            runCatching {
                ai.update(ids[0], original.copy(sharedStem = "修改后的共用材料"))
            }.isFailure,
        )
        assertEquals(AiDraftCodec.encode(original), db.aiQuestionDraftDao().get(ids[0])!!.payload)
    }

    @Test
    fun `draft with malformed problems list cannot be approved`() = runBlocking {
        val bankId = repository.createBank("虚构题库")
        val id = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = AiDraftCodec.encode(validFields),
                    problemsJson = "{}",
                    createdAt = 1,
                ),
            ),
        ).single()

        assertTrue(runCatching { ai.approveAll(listOf(id)) }.isFailure)
        assertEquals(emptyList<Any>(), repository.getQuestions(bankId))
        assertTrue(db.aiQuestionDraftDao().get(id) != null)
    }

    @Test
    fun `batch approval skips only the group identified by a corrupt draft`() = runBlocking {
        val bankId = repository.createBank("虚构题库")
        val ids = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = AiDraftCodec.encode(sharedFields("broken-group")),
                    problemsJson = "[]",
                    createdAt = 1,
                ),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = """{"groupType":"SHARED_OPTIONS","draftGroupKey":"broken-group","options":"bad"}""",
                    problemsJson = "[]",
                    createdAt = 2,
                ),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = AiDraftCodec.encode(sharedFields("good-group")),
                    problemsJson = "[]",
                    createdAt = 3,
                ),
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = AiDraftCodec.encode(validFields),
                    problemsJson = "[]",
                    createdAt = 4,
                ),
            ),
        )

        val snapshot = ai.observeState(bankId).first()
        val selected = selectApprovableDraftIds(snapshot.drafts, snapshot.invalid)
        assertEquals(listOf(ids[2], ids[3]), selected)
        ai.approveAll(selected)
        assertEquals(2, repository.getQuestions(bankId).size)
        assertEquals(listOf(ids[0], ids[1]), db.aiQuestionDraftDao().getByBank(bankId).map { it.id })
    }

    @Test
    fun `export and restore reject malformed internal drafts without changing local rows`() = runBlocking {
        val bankId = repository.createBank("本地题库")
        val localId = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(
                    bankId = bankId,
                    payload = "{",
                    problemsJson = "[]",
                    createdAt = 1,
                ),
            ),
        ).single()
        assertTrue(runCatching { repository.exportBackupJson(now = 2) }.isFailure)
        assertEquals("{", db.aiQuestionDraftDao().get(localId)!!.payload)
        assertEquals(1, db.aiQuestionDraftDao().getAll().size)

        val sentinel = repository.createBank("哨兵题库")
        val sentinelId = db.aiQuestionDraftDao().insertAll(
            listOf(
                AiQuestionDraftEntity(
                    bankId = sentinel,
                    payload = AiDraftCodec.encode(validFields),
                    problemsJson = "[]",
                    createdAt = 3,
                ),
            ),
        ).single()
        val brokenJson = BackupCodec.encode(
            BackupPayload(
                exportedAt = 4,
                banks = listOf(QuestionBankEntity(1, "外部题库", 4, 4)),
                aiQuestionDrafts = listOf(
                    AiQuestionDraftEntity(
                        id = 99,
                        bankId = 1,
                        payload = "{",
                        problemsJson = "[]",
                        createdAt = 4,
                    ),
                ),
            ),
        )
        assertTrue(runCatching { repository.restoreBackupJson(brokenJson) }.isFailure)
        assertEquals(setOf("本地题库", "哨兵题库"), repository.getBanks().map { it.name }.toSet())
        assertEquals(AiDraftCodec.encode(validFields), db.aiQuestionDraftDao().get(sentinelId)!!.payload)
        assertEquals(2, db.aiQuestionDraftDao().getAll().size)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `coordinator preserves drafts on database failure and retry replaces the state`() = runTest {
        val validDraft = AiQuestionDraft(1, 9, validFields, emptyList(), 1)
        val first = AiQuestionDraftSnapshot(
            drafts = listOf(validDraft),
            invalid = listOf(AiQuestionDraftIssue(2, "内容不是有效 JSON")),
        )
        val recovered = AiQuestionDraftSnapshot(
            drafts = listOf(validDraft.copy(fields = validFields.copy(stem = "重试成功"))),
            invalid = emptyList(),
        )
        var attempts = 0
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val coordinator = AiQuestionCoordinator(
            scope = scope,
            repository = ai,
            readMaterial = { error("未使用") },
            recognizeMaterialPdf = { error("未使用") },
            clearMaterialFile = {},
            onMessage = {},
            draftObserver = {
                flow {
                    attempts += 1
                    if (attempts == 1) {
                        emit(first)
                        throw SQLiteException("虚构数据库繁忙")
                    }
                    emit(recovered)
                }
            },
        )

        coordinator.observeDrafts(9)
        advanceUntilIdle()
        assertEquals(first.drafts, coordinator.draftState.value.drafts)
        assertEquals(first.invalid, coordinator.draftState.value.invalid)
        assertTrue(coordinator.draftState.value.loadError != null)

        coordinator.retryDrafts()
        advanceUntilIdle()
        assertEquals(recovered.drafts, coordinator.draftState.value.drafts)
        assertEquals(emptyList<AiQuestionDraftIssue>(), coordinator.draftState.value.invalid)
        assertEquals(null, coordinator.draftState.value.loadError)
        assertEquals(2, attempts)
        scope.cancel()
    }
}
