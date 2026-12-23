package com.xjb.linti.data.explanation

import androidx.room.withTransaction
import com.xjb.linti.data.db.AiExplanationEntity
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.toDomain
import com.xjb.linti.data.prefs.SettingsStore
import com.xjb.linti.domain.Question
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.IOException
import java.io.InterruptedIOException

data class AiExplanationRecord(val explanation: AiExplanationEntity, val stale: Boolean)

class AiExplanationRepository(
    private val database: LintiDatabase,
    private val settings: SettingsStore,
    private val client: AiExplanationClient,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val explanations = database.aiExplanationDao()
    private val questions = database.questionDao()
    private val questionGroups = database.questionGroupDao()

    private suspend fun loadQuestionWithGroup(questionId: Long): Question? {
        val entity = questions.getById(questionId) ?: return null
        val group = entity.groupId?.let { groupId ->
            questionGroups.getByIds(listOf(groupId)).firstOrNull()
        }
        return entity.toDomain(group)
    }

    fun configurationError(): AiExplanationError? = try {
        explanationConfig(settings)
        null
    } catch (e: AiExplanationException) {
        e.reason
    }

    fun observe(questionId: Long): Flow<AiExplanationRecord?> = combine(
        explanations.observe(questionId), questions.observeById(questionId),
    ) { explanation, question ->
        if (explanation == null || question == null) null
        else AiExplanationRecord(explanation, question.updatedAt > explanation.questionUpdatedAt)
    }

    suspend fun generate(questionId: Long, onDelta: ((String) -> Unit)? = null) {
        val config = explanationConfig(settings)
        val question = loadQuestionWithGroup(questionId)
            ?: throw AiExplanationException(AiExplanationError.QUESTION_MISSING)
        val raw = if (onDelta != null) {
            client.explainStream(question, config, onDelta)
        } else {
            client.explain(question, config)
        }
        val content = raw.replace(config.apiKey, "[已隐藏]").trim()
        if (content.isBlank()) throw AiExplanationException(AiExplanationError.RESPONSE)
        database.withTransaction {
            if (questions.getById(questionId) == null) throw AiExplanationException(AiExplanationError.QUESTION_MISSING)
            explanations.upsert(AiExplanationEntity(questionId, content, config.model, config.provider, question.updatedAt, now()))
        }
    }

    suspend fun delete(questionId: Long) = explanations.delete(questionId)

    suspend fun askFollowUp(
        question: Question,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        onDelta: ((String) -> Unit)? = null,
    ): Result<String> {
        val trimmed = userQuestion.trim()
        if (trimmed.isEmpty()) return Result.failure(AiExplanationException(AiExplanationError.RESPONSE))
        return try {
            val config = explanationConfig(settings)
            val raw = if (onDelta != null) {
                client.askFollowUpStream(
                    question = question,
                    baseExplanation = baseExplanation,
                    history = history,
                    userQuestion = trimmed,
                    config = config,
                    onDelta = onDelta,
                )
            } else {
                client.askFollowUp(
                    question = question,
                    baseExplanation = baseExplanation,
                    history = history,
                    userQuestion = trimmed,
                    config = config,
                )
            }
            val content = raw.replace(config.apiKey, "[已隐藏]").trim()
            if (content.isBlank()) {
                Result.failure(AiExplanationException(AiExplanationError.RESPONSE))
            } else {
                Result.success(content)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiExplanationException) {
            Result.failure(e)
        } catch (e: IOException) {
            Result.failure(
                AiExplanationException(
                    if (e is InterruptedIOException) AiExplanationError.TIMEOUT else AiExplanationError.NETWORK,
                ),
            )
        }
    }

    suspend fun askFollowUp(
        questionId: Long,
        baseExplanation: String?,
        history: List<AiFollowUpTurn>,
        userQuestion: String,
        onDelta: ((String) -> Unit)? = null,
    ): Result<String> {
        val question = loadQuestionWithGroup(questionId)
            ?: return Result.failure(AiExplanationException(AiExplanationError.QUESTION_MISSING))
        return askFollowUp(
            question = question,
            baseExplanation = baseExplanation,
            history = history,
            userQuestion = userQuestion,
            onDelta = onDelta,
        )
    }
}
