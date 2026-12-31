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
import java.util.UUID
import kotlin.random.Random

sealed interface AiQuestionTarget {
    data class Existing(val bankId: Long) : AiQuestionTarget
    data class New(val name: String) : AiQuestionTarget
}

data class AiGenerationProgress(
    val currentBatch: Int,
    val totalBatches: Int,
    val savedCount: Int,
    val targetCount: Int,
)

class PartialGenerationException(
    val bankId: Long,
    val completedBatches: Int,
    val totalBatches: Int,
    val savedCount: Int,
    val underlying: Throwable,
) : Exception(
    "已保存 $savedCount 题（完成 $completedBatches/$totalBatches 批），后续批次失败",
    underlying,
)

class AiQuestionRepository(
    private val database: LintiDatabase,
    private val settings: SettingsStore,
    private val client: AiQuestionClient,
    private val random: Random = Random.Default,
    private val now: () -> Long = System::currentTimeMillis,
    private val onDataChanged: (String) -> Unit = {},
) {
    private val drafts = database.aiQuestionDraftDao()
    fun observeState(bankId: Long) = drafts.observeByBank(bankId).map { list ->
        val valid = mutableListOf<AiQuestionDraft>()
        val invalid = mutableListOf<AiQuestionDraftIssue>()
        list.forEach { entity ->
            try {
                valid += entity.toDraft()
            } catch (error: AiDraftDecodeException) {
                invalid += AiQuestionDraftIssue(
                    id = entity.id,
                    category = error.category,
                    groupReference = AiDraftCodec.groupReference(entity.payload),
                    bankId = entity.bankId,
                )
            }
        }
        AiQuestionDraftSnapshot(valid, invalid)
    }

    fun observe(bankId: Long) = observeState(bankId).map { it.drafts }

    suspend fun generate(
        target: AiQuestionTarget,
        topic: String?,
        referenceIds: List<Long>,
        counts: Map<QuestionType, Int>,
        xPairGroupCount: Int = 0,
        onProgress: ((AiGenerationProgress) -> Unit)? = null,
    ): Long {
        val batches = AiQuestionBatchPlanner.plan(counts, xPairGroupCount)
        val targetDisplayCount = AiQuestionBatchPlanner.estimatedTotal(counts.filterValues { it > 0 }, xPairGroupCount)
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
        var currentTarget: AiQuestionTarget = target
        var savedBankId: Long? = null
        var savedCount = 0
        var completedBatches = 0
        val avoidStems = mutableListOf<String>()

        for (batch in batches) {
            onProgress?.invoke(
                AiGenerationProgress(
                    currentBatch = batch.index,
                    totalBatches = batches.size,
                    savedCount = savedCount,
                    targetCount = targetDisplayCount,
                ),
            )
            val stemsForPrompt = if (avoidStems.isEmpty()) emptyList() else AiQuestionBatchPlanner.summarizeAvoidStems(avoidStems)
            val fields = try {
                val active = batch.counts.filterValues { it > 0 }
                if (batch.xPairGroups > 0) {
                    val mixedFields = client.generate(source, active, batch.xPairGroups, config, stemsForPrompt)
                    if (mixedFields.isEmpty()) throw AiExplanationException(AiExplanationError.RESPONSE)
                    mixedFields
                } else if (active.size == 1 && active.keys.single() in listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE)) {
                    val (onlyType, onlyCount) = active.entries.single()
                    val singleFields = client.generate(source, onlyType, onlyCount, config, stemsForPrompt)
                    if (singleFields.size != onlyCount) throw AiExplanationException(AiExplanationError.RESPONSE)
                    singleFields.map { it.copy(expectedType = onlyType.name) }
                } else {
                    val mixedFields = client.generate(source, active, 0, config, stemsForPrompt)
                    if (mixedFields.isEmpty()) throw AiExplanationException(AiExplanationError.RESPONSE)
                    mixedFields
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (savedBankId != null && completedBatches > 0) {
                    throw PartialGenerationException(
                        bankId = savedBankId,
                        completedBatches = completedBatches,
                        totalBatches = batches.size,
                        savedCount = savedCount,
                        underlying = e,
                    )
                }
                throw e
            }
            val bankId = saveDrafts(currentTarget, fields)
            savedBankId = bankId
            currentTarget = AiQuestionTarget.Existing(bankId)
            savedCount += fields.size
            completedBatches += 1
            fields.forEach { field ->
                field.sharedStem?.takeIf { it.isNotBlank() }?.let(avoidStems::add)
                field.stem.takeIf { it.isNotBlank() }?.let(avoidStems::add)
            }
        }
        return requireNotNull(savedBankId)
    }

    fun materialConfig() = explanationConfig(settings)

    fun serviceHost(config: com.xjb.linti.data.explanation.AiExplanationConfig = materialConfig()): String = config.endpoint.let { endpoint ->
        val host = okhttp3.HttpUrl.Companion.run { endpoint.toHttpUrlOrNull()?.host } ?: throw AiExplanationException(AiExplanationError.HTTPS_REQUIRED)
        if (config.apiKey.length >= 8 && host.contains(config.apiKey, ignoreCase = true)) throw AiExplanationException(AiExplanationError.INVALID_CONFIGURATION)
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
        val createdNewBank = target is AiQuestionTarget.New
        val bankId = database.withTransaction {
            val resolvedBankId = when (target) {
                is AiQuestionTarget.Existing -> target.bankId.also { require(database.questionBankDao().getById(it) != null) }
                is AiQuestionTarget.New -> {
                    val name = target.name.trim()
                    require(name.isNotEmpty())
                    val timestamp = now()
                    database.questionBankDao().insert(QuestionBankEntity(name = name, createdAt = timestamp, updatedAt = timestamp))
                }
            }
            val batchPrefix = "b_${now()}_${UUID.randomUUID().toString().replace("-", "").take(8)}_"
            drafts.insertAll(fields.map { rawResult ->
                val trimmedGroupKey = rawResult.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() }
                val result = if (trimmedGroupKey != null) {
                    rawResult.copy(draftGroupKey = "$batchPrefix$trimmedGroupKey")
                } else {
                    rawResult
                }
                // SHARED_OPTIONS 草稿须保持同组选项标签一致，避免单题独立乱序清空 answer。
                val field = if (result.isSharedOptions) result else AiDraftOptionShuffler.shuffleIfSafe(result, random)
                AiQuestionDraftEntity(bankId = resolvedBankId, payload = AiDraftCodec.encode(field),
                    problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(field)), createdAt = now())
            })
            resolvedBankId
        }
        if (createdNewBank) {
            onDataChanged("banks")
        }
        return bankId
    }

    suspend fun update(id: Long, fields: AiDraftFields) = database.withTransaction {
        val draft = requireNotNull(drafts.get(id))
        val previous = AiDraftCodec.decodeStored(draft.payload, draft.problemsJson)
        val normalizedKey = fields.draftGroupKey?.trim()?.takeIf { it.isNotEmpty() }
        // 编辑 B/X 型配对子题共用选项或共享题干时，同步更新同 bankId + draftGroupKey 的兄弟草稿并重新校验
        val sharedChanged = previous.sharedOptions != fields.sharedOptions || previous.sharedStem != fields.sharedStem
        val siblingUpdates = if (fields.isSharedOptions && normalizedKey != null && sharedChanged) {
            drafts.getByBank(draft.bankId).mapNotNull { sibling ->
                if (sibling.id == draft.id) return@mapNotNull null
                val siblingFields = try {
                    AiDraftCodec.decodeStored(sibling.payload, sibling.problemsJson)
                } catch (error: AiDraftDecodeException) {
                    if (corruptDraftAffectsGroup(sibling, normalizedKey)) {
                        throw IllegalStateException(
                            "同组存在损坏草稿，无法同步共用内容；请先删除损坏草稿",
                            error,
                        )
                    }
                    return@mapNotNull null
                }
                if (siblingFields.isSharedOptions && siblingFields.draftGroupKey?.trim() == normalizedKey) {
                    val synced = siblingFields.copy(
                        sharedStem = fields.sharedStem,
                        sharedOptions = fields.sharedOptions,
                        invalidOptions = false,
                    )
                    sibling.copy(
                        payload = AiDraftCodec.encode(synced),
                        problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(synced)),
                    )
                } else {
                    null
                }
            }
        } else {
            emptyList()
        }
        drafts.update(
            draft.copy(
                payload = AiDraftCodec.encode(fields),
                problemsJson = JsonCodec.encodeStrings(AiDraftValidator.validate(fields)),
            ),
        )
        siblingUpdates.forEach { drafts.update(it) }
    }

    private fun corruptDraftAffectsGroup(entity: AiQuestionDraftEntity, groupKey: String): Boolean {
        return when (val reference = AiDraftCodec.groupReference(entity.payload)) {
            AiDraftGroupReference.Unknown -> true
            AiDraftGroupReference.Unrelated -> false
            is AiDraftGroupReference.SharedOptions -> reference.key == groupKey
        }
    }

    private fun corruptDraftAffectsAnyGroup(entity: AiQuestionDraftEntity, groupKeys: Set<String>): Boolean {
        return when (val reference = AiDraftCodec.groupReference(entity.payload)) {
            AiDraftGroupReference.Unknown -> true
            AiDraftGroupReference.Unrelated -> false
            is AiDraftGroupReference.SharedOptions -> reference.key in groupKeys
        }
    }

    suspend fun discard(id: Long) = drafts.delete(id)
    suspend fun approve(id: Long) = approveAll(listOf(id))

    suspend fun approveGroup(bankId: Long, draftGroupKey: String) {
        database.withTransaction {
            val normalizedKey = draftGroupKey.trim()
            require(normalizedKey.isNotEmpty())
            val bankDrafts = drafts.getByBank(bankId)
            val matchingIds = bankDrafts.mapNotNull { entity ->
                val decoded = try {
                    AiDraftCodec.decodeStored(entity.payload, entity.problemsJson)
                } catch (error: AiDraftDecodeException) {
                    if (corruptDraftAffectsGroup(entity, normalizedKey)) {
                        throw IllegalStateException(
                            "同组存在损坏草稿，无法整组通过；请先删除损坏草稿",
                            error,
                        )
                    }
                    return@mapNotNull null
                }
                entity.id.takeIf {
                    decoded.isSharedOptions && decoded.draftGroupKey?.trim() == normalizedKey
                }
            }
            require(matchingIds.isNotEmpty()) { "未找到对应的配对草稿组" }
            approveAllLocked(matchingIds)
        }
        onDataChanged("questions")
    }

    suspend fun approveAll(ids: List<Long>) {
        database.withTransaction {
            approveAllLocked(ids)
        }
        onDataChanged("questions")
    }

    private suspend fun approveAllLocked(ids: List<Long>) {
        require(ids.isNotEmpty() && ids.distinct().size == ids.size)
        val records = ids.map { requireNotNull(drafts.get(it)) }
        val values = records.map { record ->
            val fields = try {
                AiDraftCodec.decodeStored(record.payload, record.problemsJson)
            } catch (error: AiDraftDecodeException) {
                throw IllegalStateException(
                    "AI 出题草稿 #${record.id} ${error.category}，无法批准；请先删除该草稿",
                    error,
                )
            }
            record to fields
        }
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
                    val decoded = try {
                        AiDraftCodec.decodeStored(sibling.payload, sibling.problemsJson)
                    } catch (_: AiDraftDecodeException) {
                        return@any corruptDraftAffectsAnyGroup(sibling, keySet)
                    }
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
