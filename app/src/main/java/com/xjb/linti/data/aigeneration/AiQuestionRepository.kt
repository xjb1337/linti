package com.xjb.linti.data.aigeneration

import androidx.room.withTransaction
import com.xjb.linti.data.db.AiQuestionDraftEntity
import com.xjb.linti.data.db.JsonCodec
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.db.toDomain
import com.xjb.linti.data.db.toEntity
import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.explanationConfig
import com.xjb.linti.data.prefs.SettingsStore
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.random.Random

sealed interface AiQuestionTarget {
    data class Existing(val bankId: Long) : AiQuestionTarget
    data class New(val name: String) : AiQuestionTarget
}

class AiQuestionRepository(private val database: LintiDatabase, private val settings: SettingsStore,
    private val client: AiQuestionClient, private val random: Random = Random.Default,
    private val now: () -> Long = System::currentTimeMillis) {
    private val drafts = database.aiQuestionDraftDao()
    fun observe(bankId: Long) = drafts.observeByBank(bankId).map { list -> list.map { it.toDraft() } }

    suspend fun generate(
        target: AiQuestionTarget,
        topic: String?,
        referenceIds: List<Long>,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int = 0,
    ): Long {
        val active = counts.filterValues { it > 0 }
        val total = active.values.sum()
        require(xPairGroupCount >= 0) { "X 型配对组数不能为负数" }
        require(active.isNotEmpty() || xPairGroupCount > 0) { "请至少选择一种题型或 X 型配对组数" }
        require(active.values.all { it in 1..10 }) { "每种题型单次最多 10 题" }
        if (xPairGroupCount == 0) {
            require(total in 1..20) { "单次出题总数须在 1–20 题之间" }
        } else {
            val estimate = total + xPairGroupCount * 3
            require(estimate <= OpenAiQuestionClient.MAX_ESTIMATED_QUESTIONS_WITH_XPAIR) {
                "单次预估题数不能超过 ${OpenAiQuestionClient.MAX_ESTIMATED_QUESTIONS_WITH_XPAIR} 题（当前 $estimate 题）"
            }
        }
        require((!topic.isNullOrBlank()) xor referenceIds.isNotEmpty())
        require(referenceIds.size <= 5 && referenceIds.distinct().size == referenceIds.size)
        if (target is AiQuestionTarget.Existing) require(database.questionBankDao().getById(target.bankId) != null)
        val source = if (!topic.isNullOrBlank()) AiQuestionSource.Topic(topic) else {
            val bankId = (target as? AiQuestionTarget.Existing)?.bankId ?: throw IllegalArgumentException("请选择已有题库")
            val selected = database.questionDao().getByIds(referenceIds).associateBy { it.id }
            require(selected.size == referenceIds.size && selected.values.all { it.bankId == bankId })
            AiQuestionSource.References(referenceIds.map { selected.getValue(it).toDomain() })
        }
        val config = explanationConfig(settings)
        val fields = if (xPairGroupCount > 0) {
            val mixedFields = client.generate(source, active, xPairGroupCount, config)
            if (mixedFields.isEmpty()) throw AiExplanationException(AiExplanationError.RESPONSE)
            mixedFields
        } else if (active.size == 1 && active.keys.single() in listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE)) {
            val (onlyType, onlyCount) = active.entries.single()
            val singleFields = client.generate(source, onlyType, onlyCount, config)
            if (singleFields.size != onlyCount) throw AiExplanationException(AiExplanationError.RESPONSE)
            singleFields.map { it.copy(expectedType = onlyType.name) }
        } else {
            val mixedFields = client.generate(source, active, config)
            if (mixedFields.isEmpty()) throw AiExplanationException(AiExplanationError.RESPONSE)
            mixedFields
        }
        return saveDrafts(target, fields)
    }

    fun materialConfig() = explanationConfig(settings)

    fun serviceHost(config: com.xjb.linti.data.explanation.AiExplanationConfig = materialConfig()): String = config.endpoint.let { endpoint ->
        val host = okhttp3.HttpUrl.Companion.run { endpoint.toHttpUrlOrNull()?.host } ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (host.contains(config.apiKey, ignoreCase = true)) throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
        host
    }

    suspend fun generateMaterialBatch(
        bankId: Long,
        batch: MaterialBatch,
        config: com.xjb.linti.data.explanation.AiExplanationConfig = materialConfig(),
        xPairGroupCount: Int = 0,
    ) {
        generateMaterialBatch(AiQuestionTarget.Existing(bankId), batch, config, xPairGroupCount)
    }

    suspend fun generateMaterialBatch(
        target: AiQuestionTarget,
        batch: MaterialBatch,
        config: com.xjb.linti.data.explanation.AiExplanationConfig = materialConfig(),
        xPairGroupCount: Int = 0,
    ): Long {
        if (target is AiQuestionTarget.Existing) require(database.questionBankDao().getById(target.bankId) != null)
        val fields = if (xPairGroupCount > 0) {
            client.generateMaterial(batch, xPairGroupCount, config)
        } else {
            client.generateMaterial(batch, config)
        }
        if (fields.isEmpty()) throw AiExplanationException(AiExplanationError.RESPONSE)
        return saveDrafts(target, fields)
    }

    private suspend fun saveDrafts(target: AiQuestionTarget, fields: List<AiDraftFields>): Long {
        currentCoroutineContext().ensureActive()
        return database.withTransaction {
            val bankId = when (target) {
                is AiQuestionTarget.Existing -> target.bankId.also { require(database.questionBankDao().getById(it) != null) }
                is AiQuestionTarget.New -> {
                    val name = target.name.trim()
                    require(name.isNotEmpty())
                    val timestamp = now()
                    database.questionBankDao().insert(QuestionBankEntity(name = name, createdAt = timestamp, updatedAt = timestamp))
                }
            }
            drafts.insertAll(fields.map { result ->
                // SHARED_OPTIONS 草稿须保持同组选项标签一致，避免单题独立乱序清空 answer。
                val field = if (result.isSharedOptions) result else AiDraftOptionShuffler.shuffleIfSafe(result, random)
                AiQuestionDraftEntity(bankId = bankId, payload = AiDraftCodec.encode(field),
                    problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(field)), createdAt = now())
            })
            bankId
        }
    }

    suspend fun update(id: Long, fields: AiDraftFields) = database.withTransaction {
        val draft = requireNotNull(drafts.get(id))
        val previous = AiDraftCodec.decode(draft.payload)
        val normalizedKey = fields.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() }
        drafts.update(
            draft.copy(
                payload = AiDraftCodec.encode(fields),
                problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(fields)),
            ),
        )
        // 编辑 B/X 型配对子题共用选项时，同步更新同 bankId + draftGroupKey 的兄弟草稿并重新校验
        if (fields.isSharedOptions && normalizedKey != null && previous.sharedOptions != fields.sharedOptions) {
            drafts.getByBank(draft.bankId).forEach { sibling ->
                if (sibling.id == draft.id) return@forEach
                val siblingFields = AiDraftCodec.decode(sibling.payload)
                if (siblingFields.isSharedOptions && siblingFields.draftGroupKey?.trim() == normalizedKey) {
                    val synced = siblingFields.copy(
                        sharedOptions = fields.sharedOptions,
                        invalidOptions = false,
                    )
                    drafts.update(
                        sibling.copy(
                            payload = AiDraftCodec.encode(synced),
                            problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(synced)),
                        ),
                    )
                }
            }
        }
    }
    suspend fun discard(id: Long) = drafts.delete(id)
    suspend fun approve(id: Long) = approveAll(listOf(id))

    suspend fun approveGroup(bankId: Long, draftGroupKey: String) = database.withTransaction {
        val normalizedKey = draftGroupKey.trim()
        require(normalizedKey.isNotEmpty())
        val matchingIds = drafts.getByBank(bankId)
            .filter { entity ->
                val decoded = AiDraftCodec.decode(entity.payload)
                decoded.isSharedOptions && decoded.draftGroupKey?.trim() == normalizedKey
            }
            .map { it.id }
        require(matchingIds.isNotEmpty()) { "未找到对应的配对草稿组" }
        approveAll(matchingIds)
    }

    suspend fun approveAll(ids: List<Long>) = database.withTransaction {
        require(ids.isNotEmpty() && ids.distinct().size == ids.size)
        val records = ids.map { requireNotNull(drafts.get(it)) }
        val values = records.map { it to AiDraftCodec.decode(it.payload) }
        require(values.all { AiDraftValidator.validate(it.second).isEmpty() && JsonCodec.decodeStrings(it.first.problemsJson).isEmpty() }) { "请先修正草稿问题" }
        val selectedIdSet = ids.toSet()
        val selectedGroups = values
            .filter { (_, field) -> field.isSharedOptions && !field.draftGroupKey.isNullOrBlank() }
            .map { (record, field) -> record.bankId to field.draftGroupKey!!.trim() }
            .toSet()
        if (selectedGroups.isNotEmpty()) {
            selectedGroups.groupBy({ it.first }, { it.second }).forEach { (bankId, keys) ->
                val keySet = keys.toSet()
                val allBankDrafts = drafts.getByBank(bankId)
                val hasUnselectedSibling = allBankDrafts.any { sibling ->
                    if (sibling.id in selectedIdSet) return@any false
                    val decoded = AiDraftCodec.decode(sibling.payload)
                    decoded.isSharedOptions && decoded.draftGroupKey?.trim() in keySet
                }
                require(!hasUnselectedSibling) { "配对题组须整组通过，请先修正或一并选择同组全部小题" }
            }
        }
        val touchedBanks = mutableSetOf<Long>()
        var latestTimestamp = 0L

        val groupMetaByKey = values
            .filter { (_, field) -> field.isSharedOptions && !field.draftGroupKey.isNullOrBlank() }
            .groupBy { (record, field) -> record.bankId to field.draftGroupKey!!.trim() }
            .mapValues { (_, items) ->
                val sharedStem = items.firstNotNullOfOrNull { it.second.sharedStem?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
                val sharedOptions = items.firstOrNull { it.second.sharedOptions.isNotEmpty() }?.second?.sharedOptions.orEmpty()
                    .map { it.copy(label = it.label.trim().uppercase(), text = it.text.trim()) }
                sharedStem to sharedOptions
            }
        val groupIdByKey = mutableMapOf<Pair<Long, String>, Long>()

        values.forEach { (record, field) ->
            val type = QuestionType.valueOf(field.type)
            val timestamp = now()
            latestTimestamp = maxOf(latestTimestamp, timestamp)
            touchedBanks += record.bankId

            val groupId: Long? = if (field.isSharedOptions) {
                val normalizedKey = field.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() }
                if (normalizedKey != null) {
                    val mapKey = record.bankId to normalizedKey
                    groupIdByKey.getOrPut(mapKey) {
                        val (sharedStem, sharedOptions) = groupMetaByKey[mapKey] ?: ("" to emptyList())
                        database.questionGroupDao().insert(
                            QuestionGroupEntity(
                                bankId = record.bankId,
                                groupType = QuestionGroupType.SHARED_OPTIONS.name,
                                sharedStem = sharedStem,
                                sharedOptionsJson = JsonCodec.encodeOptions(sharedOptions),
                                createdAt = timestamp,
                            ),
                        )
                    }
                } else {
                    val normalizedShared = field.sharedOptions.map {
                        it.copy(label = it.label.trim().uppercase(), text = it.text.trim())
                    }
                    database.questionGroupDao().insert(
                        QuestionGroupEntity(
                            bankId = record.bankId,
                            groupType = QuestionGroupType.SHARED_OPTIONS.name,
                            sharedStem = field.sharedStem?.trim().orEmpty(),
                            sharedOptionsJson = JsonCodec.encodeOptions(normalizedShared),
                            createdAt = timestamp,
                        ),
                    )
                }
            } else {
                null
            }

            val normalizedOptions = if (field.isSharedOptions && field.options.isEmpty()) {
                emptyList()
            } else {
                field.options.map { it.copy(label = it.label.trim().uppercase(), text = it.text.trim()) }
            }

            database.questionDao().insert(Question(bankId = record.bankId, type = type, stem = field.stem.trim(),
                options = normalizedOptions,
                answer = AnswerNormalizer.normalizeForStorage(type, field.answer), explanation = field.explanation.trim(),
                sourceFileName = "AI 出题", origin = QuestionOrigin.AI_GENERATED,
                sourceExcerpt = field.sourceExcerpt.takeIf { it.isNotBlank() }, acceptedAnswers = field.acceptedAnswers,
                groupId = groupId,
                groupOrder = if (groupId != null) field.groupOrder else 0,
                groupType = if (groupId != null) QuestionGroupType.SHARED_OPTIONS else null,
                createdAt = timestamp, updatedAt = timestamp).toEntity())
            drafts.delete(record.id)
        }
        touchedBanks.forEach { bankId -> database.questionBankDao().touch(bankId, latestTimestamp) }
    }
}
