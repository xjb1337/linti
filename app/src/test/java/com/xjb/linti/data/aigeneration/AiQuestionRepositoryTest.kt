package com.xjb.linti.data.aigeneration

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.explanation.*
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.domain.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class AiQuestionRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "t.db"
    private lateinit var db: LintiDatabase
    private lateinit var repo: LintiRepository
    private lateinit var ai: AiQuestionRepository
    private var bank = 0L
    private val settings = FakeExplanationSettings()
    private val valid = AiDraftFields("SINGLE", "虚构题干", listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")), "A", "虚构解析")
    private var results = listOf(valid)
    private var failReason: AiExplanationError? = null
    private var noMaterialResults = false
    private var waiting: CompletableDeferred<Unit>? = null
    private var started = CompletableDeferred<Unit>()
    private var calls = 0
    private var sourceSeen: AiQuestionSource? = null
    private val fake = object : AiQuestionClient {
        override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> {
            calls++; sourceSeen = source
            started.complete(Unit)
            waiting?.await()
            failReason?.let { throw AiExplanationException(it) }
            return results
        }
        override suspend fun generateMaterial(batch: MaterialBatch, config: AiExplanationConfig): List<AiDraftFields> {
            failReason?.let { throw AiExplanationException(it) }
            return if (noMaterialResults) emptyList() else listOf(valid.copy(material = true, materialText = batch.text, sourceExcerpt = batch.text))
        }
    }
    private fun open() {
        db = Room.databaseBuilder(context, LintiDatabase::class.java, dbName)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.TRUNCATE)
            .allowMainThreadQueries()
            .build()
        repo = LintiRepository(db); ai = AiQuestionRepository(db, settings, fake) { 123L }
    }
    @Before fun setup(): Unit = runBlocking {
        context.deleteDatabase(dbName)
        open()
        bank = repo.createBank("虚构题库")
    }
    @After fun close() { db.close(); context.deleteDatabase(dbName) }
    private suspend fun generate(count: Int = results.size) =
        ai.generate(AiQuestionTarget.Existing(bank), "虚构主题", emptyList(), mapOf(QuestionType.SINGLE to count))

    @Test fun generatedDraftsShuffleOnlyAfterValidationAndKeepCorrectTextOnApproval() = runBlocking {
        var draws = 0
        val random = object : Random() {
            override fun nextBits(bitCount: Int): Int = error("不应请求原始随机位")
            override fun nextInt(until: Int): Int { draws++; return 0 }
        }
        ai = AiQuestionRepository(db, settings, fake, random) { 123L }
        val missingAnswer = valid.copy(answer = "")
        val referenced = valid.copy(explanation = "选 A，因为甲符合条件")
        results = listOf(missingAnswer, valid, referenced)
        generate()
        val saved = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(missingAnswer.copy(expectedType = "SINGLE"), saved[0].fields)
        assertTrue(saved[0].problems.contains("待补答案"))
        assertEquals(listOf("乙", "甲"), saved[1].fields.options.map { it.text })
        assertEquals(listOf("A", "B"), saved[1].fields.options.map { it.label })
        assertEquals("B", saved[1].fields.answer)
        assertTrue(saved[1].problems.isEmpty())
        assertEquals(referenced.copy(expectedType = "SINGLE"), saved[2].fields)
        assertEquals(1, draws)
        ai.approve(saved[1].id)
        val question = repo.getQuestions(bank).single()
        assertEquals("B", question.answer)
        assertEquals("甲", question.options.single { it.label == question.answer }.text)
    }

    @Test fun persistenceValidationAtomicApprovalDiscardAndCascade() = runBlocking {
        results = listOf(valid, valid.copy(answer = ""))
        generate()
        db.close(); open()
        val saved = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(2, saved.size); assertEquals("", saved[1].fields.answer); assertTrue(saved[1].problems.contains("待补答案"))
        assertTrue(runCatching { ai.approveAll(saved.map { it.id }) }.isFailure)
        assertTrue(db.questionDao().getByBank(bank).isEmpty()); assertEquals(2, db.aiQuestionDraftDao().getByBank(bank).size)
        ai.update(saved[1].id, saved[1].fields.copy(answer = "B"))
        assertTrue(db.aiQuestionDraftDao().get(saved[1].id)!!.toDraft().problems.isEmpty())
        ai.approveAll(saved.map { it.id })
        assertTrue(db.aiQuestionDraftDao().getByBank(bank).isEmpty())
        assertEquals(listOf("AI_GENERATED", "AI_GENERATED"), db.questionDao().getByBank(bank).map { it.origin })
        val aiQuestion = repo.getQuestions(bank).first()
        val exam = ExamBuilder().build(ExamConfig(singleCount = 1, passScore = 0.0), listOf(aiQuestion))
        assertNull(exam.error)
        assertEquals(QuestionOrigin.AI_GENERATED, exam.questions.single().origin)
        val wrongAnswer = aiQuestion.options.first { it.label != aiQuestion.answer }.label
        repo.commitPracticeAnswer(PracticeCommit(bank, PracticeMode.SEQUENCE, aiQuestion.id, bank, wrongAnswer, false, 0, 100, 0))
        assertNotNull(db.wrongItemDao().getByQuestion(aiQuestion.id))
        val paper = repo.createPastPaper(bank, 2024, "虚构卷")
        assertTrue(runCatching { repo.addQuestionsToPastPaper(paper, listOf(db.questionDao().getByBank(bank).first().id)) }.isFailure)
        assertTrue(repo.getPastPaperItems(paper).isEmpty())
        results = listOf(valid, valid)
        generate()
        val again = db.aiQuestionDraftDao().getByBank(bank)
        ai.discard(again[0].id)
        assertEquals(1, db.aiQuestionDraftDao().getByBank(bank).size)
        db.openHelper.writableDatabase.execSQL("DELETE FROM question_banks WHERE id = $bank")
        assertTrue(db.aiQuestionDraftDao().getByBank(bank).isEmpty())
    }

    @Test fun wrongResultCountAndClientFailureWriteNothingAndWrongTypeNeedsCorrection() = runBlocking {
        failReason = AiExplanationError.UNAUTHORIZED
        assertTrue(runCatching { generate(1) }.isFailure)
        assertTrue(db.aiQuestionDraftDao().getByBank(bank).isEmpty())
        failReason = null
        results = emptyList()
        val error = runCatching { generate(1) }.exceptionOrNull()
        assertEquals(AiExplanationError.RESPONSE, (error as AiExplanationException).reason)
        assertTrue(db.aiQuestionDraftDao().getByBank(bank).isEmpty())
        results = listOf(valid.copy(type = "MULTI", answer = "AB"))
        generate(1)
        val draft = db.aiQuestionDraftDao().getByBank(bank).single().toDraft()
        assertTrue(draft.problems.any { it.contains("不一致") })
        assertEquals(results.single().copy(expectedType = "SINGLE"), draft.fields)
        assertTrue(runCatching { ai.approve(draft.id) }.isFailure)
    }

    @Test fun referencesMustBelongToBankAndAreNotSentBeforeGenerate() = runBlocking {
        val other = repo.createBank("另一虚构题库")
        val first = repo.saveQuestion(Question(bankId = bank, stem = "虚构参照一", sourceFileName = "虚构"))
        val second = repo.saveQuestion(Question(bankId = bank, stem = "虚构参照二", sourceFileName = "虚构"))
        val foreign = repo.saveQuestion(Question(bankId = other, stem = "外题库", sourceFileName = "虚构"))
        val oneSingle = mapOf(QuestionType.SINGLE to 1)
        assertEquals(0, calls)
        assertTrue(runCatching { ai.generate(AiQuestionTarget.Existing(bank), null, listOf(first, foreign), oneSingle) }.isFailure)
        assertTrue(runCatching { ai.generate(AiQuestionTarget.Existing(bank), "主题", listOf(first), oneSingle) }.isFailure)
        assertTrue(runCatching { ai.generate(AiQuestionTarget.Existing(bank), null, emptyList(), oneSingle) }.isFailure)
        assertEquals(0, calls)
        ai.generate(AiQuestionTarget.Existing(bank), null, listOf(second, first), oneSingle)
        assertEquals(1, calls)
        assertEquals(listOf(second, first), (sourceSeen as AiQuestionSource.References).questions.map { it.id })
    }

    @Test fun backupTenKeepsOriginOldBackupsResetOriginAndDraftsExcluded() = runBlocking {
        generate(); val id = db.aiQuestionDraftDao().getByBank(bank).single().id; ai.approve(id)
        generate()
        val backup = repo.exportBackupJson()
        val json = JSONObject(backup)
        assertEquals(BackupCodec.CURRENT_VERSION, json.getInt("version"))
        assertTrue(json.has("aiQuestionDrafts"))
        assertEquals(1, json.getJSONArray("aiQuestionDrafts").length())
        assertEquals("AI_GENERATED", json.getJSONArray("questions").getJSONObject(0).getString("origin"))
        val bad = JSONObject(backup); bad.getJSONArray("questions").getJSONObject(0).put("origin", "坏值")
        assertTrue(runCatching { repo.restoreBackupJson(bad.toString()) }.isFailure)
        assertEquals("AI_GENERATED", db.questionDao().getByBank(bank).single().origin)
        assertEquals(1, db.aiQuestionDraftDao().getByBank(bank).size)
        val missing = JSONObject(backup); missing.getJSONArray("questions").getJSONObject(0).remove("origin")
        assertTrue(runCatching { repo.restoreBackupJson(missing.toString()) }.isFailure)
        assertEquals(1, db.aiQuestionDraftDao().getByBank(bank).size)
        repo.restoreBackupJson(backup)
        assertEquals("AI_GENERATED", db.questionDao().getByBank(bank).single().origin)
        assertEquals(1, db.aiQuestionDraftDao().getByBank(bank).size)
        for (version in 1..9) {
            val legacy = JSONObject(backup).put("version", version)
            repo.restoreBackupJson(legacy.toString())
            assertEquals("version $version", "IMPORTED", db.questionDao().getByBank(bank).single().origin)
            assertTrue("version $version", db.aiQuestionDraftDao().getByBank(bank).isEmpty())
        }
    }

    @Test fun newBankTransactionRollsBackAndFailuresOrCancelNeverCreateBank() = runBlocking {
        val initialBanks = db.questionBankDao().getAll().size
        val oneSingle = mapOf(QuestionType.SINGLE to 1)
        val failingRandom = object : Random() { override fun nextBits(bitCount: Int): Int = error("虚构写入失败") }
        val aiWithBadRandom = AiQuestionRepository(db, settings, fake, failingRandom)
        assertTrue(runCatching { aiWithBadRandom.generate(AiQuestionTarget.New("虚构新库"), "虚构主题", emptyList(), oneSingle) }.isFailure)
        assertEquals(initialBanks, db.questionBankDao().getAll().size)

        failReason = AiExplanationError.RESPONSE
        assertTrue(runCatching { ai.generate(AiQuestionTarget.New("虚构新库"), "虚构主题", emptyList(), oneSingle) }.isFailure)
        val batch = MaterialBatch(1, "虚构材料", oneSingle)
        assertTrue(runCatching { ai.generateMaterialBatch(AiQuestionTarget.New("虚构新库"), batch) }.isFailure)
        failReason = null; noMaterialResults = true
        assertTrue(runCatching { ai.generateMaterialBatch(AiQuestionTarget.New("虚构新库"), batch) }.isFailure)
        assertEquals(initialBanks, db.questionBankDao().getAll().size)

        noMaterialResults = false
        started = CompletableDeferred()
        assertTrue(runCatching { ai.generate(AiQuestionTarget.New("虚构新库"), null, listOf(1), oneSingle) }.isFailure)
        assertFalse(started.isCompleted)
        assertEquals(initialBanks, db.questionBankDao().getAll().size)

        waiting = CompletableDeferred()
        val job = async { ai.generate(AiQuestionTarget.New("虚构新库"), "虚构主题", emptyList(), oneSingle) }
        started.await()
        job.cancelAndJoin()
        waiting = null
        assertEquals(initialBanks, db.questionBankDao().getAll().size)
    }

    @Test fun mixedCountsGenerationSavesAndApprovesMultipleTypes() = runBlocking {
        val mixedClient = object : AiQuestionClient {
            override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
                error("混合题型不应走单题型接口")

            override suspend fun generate(source: AiQuestionSource, counts: Map<QuestionType, Int>, config: AiExplanationConfig): List<AiDraftFields> = listOf(
                AiDraftFields("SINGLE", "单选测试", listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")), "A", "单选解析"),
                AiDraftFields("MULTI", "多选测试", listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙"), QuestionOption("C", "丙")), "AB", "多选解析"),
                AiDraftFields("JUDGE", "判断测试", emptyList(), "false", "判断解析"),
                AiDraftFields("FILL", "协议端口为____。", emptyList(), "443", "填空解析", acceptedAnswers = listOf(listOf("443"))),
                AiDraftFields("ESSAY", "简述要点。", emptyList(), "要点一与要点二", "问答解析"),
            )
        }
        ai = AiQuestionRepository(db, settings, mixedClient) { 456L }
        ai.generate(
            target = AiQuestionTarget.Existing(bank),
            topic = "综合测试",
            referenceIds = emptyList(),
            counts = mapOf(
                QuestionType.SINGLE to 1,
                QuestionType.MULTI to 1,
                QuestionType.JUDGE to 1,
                QuestionType.FILL to 1,
                QuestionType.ESSAY to 1,
            ),
        )
        val saved = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(5, saved.size)
        assertTrue(saved.all { it.problems.isEmpty() })
        ai.approveAll(saved.map { it.id })
        val approved = repo.getQuestions(bank)
        assertEquals(
            setOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE, QuestionType.FILL, QuestionType.ESSAY),
            approved.map { it.type }.toSet(),
        )
    }

    @Test fun xPairDraftsSkipSingleItemShuffleAndGroupOnApproval() = runBlocking {
        val sharedOpts = listOf(
            QuestionOption("A", "选项A"),
            QuestionOption("B", "选项B"),
            QuestionOption("C", "选项C"),
            QuestionOption("D", "选项D"),
            QuestionOption("E", "选项E"),
        )
        val xPairClient = object : AiQuestionClient {
            override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
                error("不应走单题型接口")

            override suspend fun generate(
                source: AiQuestionSource,
                counts: Map<QuestionType, Int>,
                xPairGroupCount: Int,
                config: AiExplanationConfig,
            ): List<AiDraftFields> {
                assertEquals(2, xPairGroupCount)
                return listOf(
                    AiDraftFields(
                        type = "MULTI",
                        stem = "组一子题1",
                        options = emptyList(),
                        answer = "AC",
                        explanation = "解析1",
                        expectedType = "MULTI",
                        draftGroupKey = "xp-1",
                        groupType = QuestionGroupType.SHARED_OPTIONS.name,
                        sharedStem = "共用题干一",
                        sharedOptions = sharedOpts,
                        groupOrder = 1,
                    ),
                    AiDraftFields(
                        type = "MULTI",
                        stem = "组一子题2",
                        options = emptyList(),
                        answer = "BDE",
                        explanation = "解析2",
                        expectedType = "MULTI",
                        draftGroupKey = "xp-1",
                        groupType = QuestionGroupType.SHARED_OPTIONS.name,
                        sharedStem = "共用题干一",
                        sharedOptions = sharedOpts,
                        groupOrder = 2,
                    ),
                    AiDraftFields(
                        type = "MULTI",
                        stem = "组二子题1",
                        options = emptyList(),
                        answer = "AD",
                        explanation = "解析3",
                        expectedType = "MULTI",
                        draftGroupKey = "xp-2",
                        groupType = QuestionGroupType.SHARED_OPTIONS.name,
                        sharedStem = "共用题干二",
                        sharedOptions = sharedOpts,
                        groupOrder = 1,
                    ),
                )
            }
        }
        ai = AiQuestionRepository(db, settings, xPairClient, Random(42)) { 789L }
        ai.generate(
            target = AiQuestionTarget.Existing(bank),
            topic = "药理学配对",
            referenceIds = emptyList(),
            counts = emptyMap(),
            xPairGroupCount = 2,
        )
        val savedDrafts = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(3, savedDrafts.size)
        assertTrue(savedDrafts.all { it.problems.isEmpty() })
        // 答案不得被单题乱序清空
        assertEquals(listOf("AC", "BDE", "AD"), savedDrafts.map { it.fields.answer })

        // 按组审批 xp-1（落库后带批次隔离前缀）
        val xp1Key = savedDrafts.first().fields.draftGroupKey!!
        assertTrue(xp1Key.endsWith("_xp-1"))
        ai.approveGroup(bank, xp1Key)
        assertEquals(1, db.aiQuestionDraftDao().getByBank(bank).size)
        val group1Questions = repo.getQuestions(bank)
        assertEquals(2, group1Questions.size)
        val firstGroupId = group1Questions[0].groupId
        assertNotNull(firstGroupId)
        assertEquals(firstGroupId, group1Questions[1].groupId)
        assertEquals(listOf(1, 2), group1Questions.map { it.groupOrder })
        assertTrue(group1Questions.all { it.isXPairMatch && it.displayType == QuestionDisplayType.X_PAIR })
        assertEquals(5, group1Questions[0].sharedOptions.size)
        assertEquals("共用题干一", group1Questions[0].sharedStem)

        // 再审批 xp-2，验证创建了不同的 groupId
        ai.approveAll(db.aiQuestionDraftDao().getByBank(bank).map { it.id })
        val allGroups = db.questionGroupDao().getByBank(bank)
        assertEquals(2, allGroups.size)
        assertTrue(allGroups.all { it.groupType == QuestionGroupType.SHARED_OPTIONS.name })
        val allApproved = repo.getQuestions(bank)
        assertEquals(3, allApproved.size)
        assertNotEquals(firstGroupId, allApproved.single { it.stem == "组二子题1" }.groupId)
    }

    @Test fun updateSharedOptionsSyncsSiblingsAndApproveAllBlocksPartialGroup() = runBlocking {
        val sharedOpts = listOf(
            QuestionOption("A", "旧A"),
            QuestionOption("B", "旧B"),
            QuestionOption("C", "旧C"),
        )
        val xPairClient = object : AiQuestionClient {
            override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
                error("不应走单题型接口")

            override suspend fun generate(
                source: AiQuestionSource,
                counts: Map<QuestionType, Int>,
                xPairGroupCount: Int,
                config: AiExplanationConfig,
            ): List<AiDraftFields> = listOf(
                AiDraftFields(
                    type = "MULTI",
                    stem = "子题一",
                    answer = "AB",
                    explanation = "解析一",
                    expectedType = "MULTI",
                    draftGroupKey = "sync-g1",
                    groupType = QuestionGroupType.SHARED_OPTIONS.name,
                    sharedOptions = sharedOpts,
                    groupOrder = 1,
                ),
                AiDraftFields(
                    type = "MULTI",
                    stem = "子题二",
                    answer = "BC",
                    explanation = "解析二",
                    expectedType = "MULTI",
                    draftGroupKey = "sync-g1",
                    groupType = QuestionGroupType.SHARED_OPTIONS.name,
                    sharedOptions = sharedOpts,
                    groupOrder = 2,
                ),
            )
        }
        ai = AiQuestionRepository(db, settings, xPairClient, Random(7)) { 999L }
        ai.generate(AiQuestionTarget.Existing(bank), "同步测试", emptyList(), emptyMap(), xPairGroupCount = 1)
        val saved = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(2, saved.size)

        // 只选其中 1 道题通过必须被拦截（不能拆散配对组）
        assertTrue(runCatching { ai.approveAll(listOf(saved[0].id)) }.isFailure)
        assertTrue(db.questionDao().getByBank(bank).isEmpty())

        // 编辑第 1 道子题的 sharedOptions，第 2 道兄弟草稿应同步更新并重新校验
        val updatedOpts = listOf(
            QuestionOption("A", "新A"),
            QuestionOption("B", "新B"),
        )
        ai.update(saved[0].id, saved[0].fields.copy(sharedOptions = updatedOpts))
        val reloaded = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        assertEquals(updatedOpts, reloaded[0].fields.sharedOptions)
        assertEquals(updatedOpts, reloaded[1].fields.sharedOptions)
        // 子题二答案为 BC，删除 C 后应自动产生校验错误
        assertTrue(reloaded[0].problems.isEmpty())
        assertTrue(reloaded[1].problems.any { it.contains("不在共用选项中") })
    }

    @Test fun multiBatchGenerationReusesNewBankSendsAvoidStemsAndReportsProgress() = runBlocking {
        val seenCounts = mutableListOf<Int>()
        val seenAvoid = mutableListOf<List<String>>()
        val progressLog = mutableListOf<AiGenerationProgress>()
        val batchClient = object : AiQuestionClient {
            override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
                error("should use avoidStems overload")

            override suspend fun generate(
                source: AiQuestionSource,
                type: QuestionType,
                count: Int,
                config: AiExplanationConfig,
                avoidStems: List<String>,
            ): List<AiDraftFields> {
                val batchNo = seenCounts.size + 1
                seenCounts += count
                seenAvoid += avoidStems
                return (1..count).map { idx ->
                    AiDraftFields(
                        type = type.name,
                        stem = "批次${batchNo}题${idx}",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        explanation = "解析",
                        expectedType = type.name,
                    )
                }
            }
        }
        ai = AiQuestionRepository(db, settings, batchClient, Random(7)) { 999L }
        val targetBankId = ai.generate(
            target = AiQuestionTarget.New("大批量测试库"),
            topic = "综合考点",
            referenceIds = emptyList(),
            counts = mapOf(QuestionType.SINGLE to 25),
            onProgress = { progressLog += it },
        )
        assertEquals(listOf(10, 10, 5), seenCounts)
        assertTrue(seenAvoid[0].isEmpty())
        assertTrue(seenAvoid[1].contains("批次1题1"))
        assertTrue(seenAvoid[2].contains("批次2题10"))
        assertEquals(listOf(1, 2, 3), progressLog.map { it.currentBatch })
        assertEquals(listOf(0, 10, 20), progressLog.map { it.savedCount })
        assertEquals(25, db.aiQuestionDraftDao().getByBank(targetBankId).size)
        assertEquals(1, db.questionBankDao().getAll().count { it.name == "大批量测试库" })
    }

    @Test fun partialFailurePreservesAlreadySavedBatches() = runBlocking {
        var call = 0
        val flakyClient = object : AiQuestionClient {
            override suspend fun generate(source: AiQuestionSource, type: QuestionType, count: Int, config: AiExplanationConfig): List<AiDraftFields> =
                error("should use avoidStems overload")

            override suspend fun generate(
                source: AiQuestionSource,
                type: QuestionType,
                count: Int,
                config: AiExplanationConfig,
                avoidStems: List<String>,
            ): List<AiDraftFields> {
                call++
                if (call == 2) throw AiExplanationException(AiExplanationError.TIMEOUT)
                return (1..count).map { idx ->
                    AiDraftFields(
                        type = type.name,
                        stem = "首批题${idx}",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        explanation = "解析",
                        expectedType = type.name,
                    )
                }
            }
        }
        ai = AiQuestionRepository(db, settings, flakyClient, Random(7)) { 999L }
        val error = runCatching {
            ai.generate(
                target = AiQuestionTarget.New("部分成功库"),
                topic = "综合考点",
                referenceIds = emptyList(),
                counts = mapOf(QuestionType.SINGLE to 25),
            )
        }.exceptionOrNull()
        assertTrue(error is PartialGenerationException)
        val partial = error as PartialGenerationException
        assertEquals(1, partial.completedBatches)
        assertEquals(3, partial.totalBatches)
        assertEquals(10, partial.savedCount)
        assertEquals(10, db.aiQuestionDraftDao().getByBank(partial.bankId).size)
    }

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

        val batchAi = AiQuestionRepository(db, settings, client) { 1000L }

        // 对同一题库发起两次 X 型配对题生成，两批客户端都返回 "xpair-1"
        batchAi.generate(AiQuestionTarget.Existing(bank), "主题一", emptyList(), emptyMap(), xPairGroupCount = 1)
        batchAi.generate(AiQuestionTarget.Existing(bank), "主题二", emptyList(), emptyMap(), xPairGroupCount = 1)

        val drafts = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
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
        batchAi.update(batch2Drafts[0].id, batch2Drafts[0].fields.copy(sharedOptions = editedOpts))

        val reloaded = db.aiQuestionDraftDao().getByBank(bank).map { it.toDraft() }
        val b1After = reloaded.filter { it.fields.stem.startsWith("批次1") }
        val b2After = reloaded.filter { it.fields.stem.startsWith("批次2") }
        assertTrue(b1After.all { it.fields.sharedOptions.first().text == "批次1选项A" })
        assertTrue(b2After.all { it.fields.sharedOptions.first().text == "批次2新选项A" })

        // 入库后必须生成 2 个独立题组，且各自共用选项互不污染
        batchAi.approveAll(reloaded.map { it.id })
        val questions = repo.getQuestions(bank)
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
