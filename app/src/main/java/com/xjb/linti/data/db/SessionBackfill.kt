package com.xjb.linti.data.db

import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class LegacySessionRow(
    val id: Long,
    val mode: String,
    val startedAt: Long,
    val endedAt: Long?,
    val questionIdsJson: String,
    val answersJson: String,
    val status: String = SessionBackfill.COMPLETED,
)

data class LegacyQuestionRow(
    val id: Long,
    val bankId: Long,
    val type: String,
    val answer: String,
    val optionsJson: String,
)

data class AttemptSeed(
    val questionId: Long,
    val bankId: Long,
    val mode: String,
    val answer: String,
    val isCorrect: Boolean,
    val answeredAt: Long,
    val sessionId: Long? = null,
    val id: Long = 0,
    val answerViewed: Boolean = false,
)

data class LegacyProgressRow(
    val bankId: Long,
    val mode: String,
    val roundStartedAt: Long,
)

data class LegacyBackfillData(
    val sessions: List<LegacySessionRow>,
    val questions: List<LegacyQuestionRow>,
    val progress: List<LegacyProgressRow>,
)

enum class LegacyAnswerDecodeStatus {
    VALID,
    EMPTY,
    PARTIAL,
    UNREADABLE,
}

data class LegacyAnswerDecodeResult(
    val answers: Map<Long, String>,
    val status: LegacyAnswerDecodeStatus,
    val invalidKeyCount: Int = 0,
    val invalidValueCount: Int = 0,
    val blankValueCount: Int = 0,
)

/**
 * 仅供 v1 历史会话回填使用的答案解码：区分合法空答案、部分异常与无法解码，
 * 不改变通用 JsonCodec.decodeAnswers 的宽松语义。
 */
object LegacyAnswerDecoder {
    fun decode(json: String?): LegacyAnswerDecodeResult {
        if (json.isNullOrBlank()) {
            return LegacyAnswerDecodeResult(emptyMap(), LegacyAnswerDecodeStatus.EMPTY)
        }
        val root = try {
            JSONObject(json)
        } catch (error: JSONException) {
            return LegacyAnswerDecodeResult(emptyMap(), LegacyAnswerDecodeStatus.UNREADABLE)
        }
        val answers = LinkedHashMap<Long, String>()
        var invalidKeys = 0
        var invalidValues = 0
        var blankValues = 0
        root.keys().forEach { key ->
            val questionId = key.toLongOrNull()
            if (questionId == null || questionId <= 0L) {
                invalidKeys++
                return@forEach
            }
            val rawValue = root.opt(key)
            if (rawValue !is String) {
                invalidValues++
                return@forEach
            }
            if (rawValue.isBlank()) {
                blankValues++
                return@forEach
            }
            answers[questionId] = rawValue
        }
        val status = when {
            root.length() == 0 -> LegacyAnswerDecodeStatus.EMPTY
            invalidKeys > 0 || invalidValues > 0 || blankValues > 0 -> LegacyAnswerDecodeStatus.PARTIAL
            else -> LegacyAnswerDecodeStatus.VALID
        }
        return LegacyAnswerDecodeResult(
            answers = answers,
            status = status,
            invalidKeyCount = invalidKeys,
            invalidValueCount = invalidValues,
            blankValueCount = blankValues,
        )
    }
}

data class LegacyBackfillDiagnostics(
    val totalSessions: Int = 0,
    val completedPracticeSessions: Int = 0,
    val excludedExamSessions: Int = 0,
    val excludedIncompleteSessions: Int = 0,
    val emptyAnswerSessions: Int = 0,
    val partialAnswerSessions: Int = 0,
    val unreadableAnswerSessions: Int = 0,
    val unreadableQuestionIdSessions: Int = 0,
    val invalidAnswerKeyCount: Int = 0,
    val invalidAnswerValueCount: Int = 0,
    val blankAnswerCount: Int = 0,
    val validAnswerCount: Int = 0,
    val missingQuestionCount: Int = 0,
    val unansweredQuestionCount: Int = 0,
    val generatedAttemptCount: Int = 0,
    val recomputedSequenceBankCount: Int = 0,
) {
    val hasFindings: Boolean
        get() = excludedExamSessions > 0 ||
            excludedIncompleteSessions > 0 ||
            emptyAnswerSessions > 0 ||
            partialAnswerSessions > 0 ||
            unreadableAnswerSessions > 0 ||
            unreadableQuestionIdSessions > 0 ||
            invalidAnswerKeyCount > 0 ||
            invalidAnswerValueCount > 0 ||
            blankAnswerCount > 0 ||
            missingQuestionCount > 0

    fun summary(): String =
        "sessions=$totalSessions completedPractice=$completedPracticeSessions " +
            "excludedExam=$excludedExamSessions excludedIncomplete=$excludedIncompleteSessions " +
            "empty=$emptyAnswerSessions partial=$partialAnswerSessions unreadable=$unreadableAnswerSessions " +
            "unreadableQuestionIds=$unreadableQuestionIdSessions invalidKeys=$invalidAnswerKeyCount " +
            "invalidValues=$invalidAnswerValueCount blanks=$blankAnswerCount validAnswers=$validAnswerCount " +
            "missingQuestions=$missingQuestionCount unanswered=$unansweredQuestionCount " +
            "attempts=$generatedAttemptCount sequenceBanks=$recomputedSequenceBankCount"
}

data class LegacyBackfillResult(
    val attempts: List<AttemptSeed>,
    val sequenceCounts: List<Pair<Long, Int>>,
    val diagnostics: LegacyBackfillDiagnostics,
)

object SessionBackfill {
    const val SEQUENCE = "SEQUENCE"
    const val EXAM = "EXAM"
    const val COMPLETED = "COMPLETED"

    fun buildAttempts(
        sessions: List<LegacySessionRow>,
        questions: Map<Long, LegacyQuestionRow>,
    ): List<AttemptSeed> {
        val result = mutableListOf<AttemptSeed>()
        sessions.forEach { session ->
            if (session.mode == EXAM) return@forEach
            if (session.status != COMPLETED) return@forEach
            val answers = LegacyAnswerDecoder.decode(session.answersJson).answers
            val ids = (JsonCodec.decodeLongList(session.questionIdsJson) + answers.keys).distinct()
            ids.forEach questionLoop@{ questionId ->
                val answer = answers[questionId] ?: return@questionLoop
                val question = questions[questionId] ?: return@questionLoop
                val quizQuestion = QuizQuestion(
                    questionId = question.id,
                    bankId = question.bankId,
                    sourceNumber = "",
                    type = questionTypeOf(question.type),
                    stem = "",
                    options = JsonCodec.decodeOptions(question.optionsJson),
                    correctAnswer = question.answer,
                    explanation = "",
                    points = 1.0,
                )
                val grade = Grader.gradeQuestion(
                    question = quizQuestion,
                    answer = answer,
                    multiSelectRule = MultiSelectRule.LESS_NO_SCORE,
                )
                result += AttemptSeed(
                    questionId = questionId,
                    bankId = question.bankId,
                    mode = session.mode,
                    answer = answer,
                    isCorrect = grade.outcome == QuestionOutcome.CORRECT,
                    answeredAt = session.endedAt ?: session.startedAt,
                    sessionId = session.id,
                )
            }
        }
        return result
    }

    fun recomputeSequenceCounts(
        progressRows: List<LegacyProgressRow>,
        attempts: List<AttemptSeed>,
        existingQuestionIds: Set<Long>,
    ): List<Pair<Long, Int>> = progressRows
        .filter { it.mode == SEQUENCE }
        .map { row ->
            row.bankId to attempts
                .asSequence()
                .filter { it.bankId == row.bankId }
                .filter { it.mode == SEQUENCE }
                .filter { it.answeredAt >= row.roundStartedAt }
                .filter { it.questionId in existingQuestionIds }
                .map { it.questionId }
                .distinct()
                .count()
        }

    fun backfill(data: LegacyBackfillData): Pair<List<AttemptSeed>, List<Pair<Long, Int>>> {
        val result = backfillWithDiagnostics(data)
        return result.attempts to result.sequenceCounts
    }

    fun backfillWithDiagnostics(data: LegacyBackfillData): LegacyBackfillResult {
        val questionMap = data.questions.associateBy { it.id }
        val attempts = mutableListOf<AttemptSeed>()
        var excludedExamSessions = 0
        var excludedIncompleteSessions = 0
        var completedPracticeSessions = 0
        var emptyAnswerSessions = 0
        var partialAnswerSessions = 0
        var unreadableAnswerSessions = 0
        var unreadableQuestionIdSessions = 0
        var invalidAnswerKeyCount = 0
        var invalidAnswerValueCount = 0
        var blankAnswerCount = 0
        var validAnswerCount = 0
        var missingQuestionCount = 0
        var unansweredQuestionCount = 0

        data.sessions.forEach { session ->
            if (session.mode == EXAM) {
                excludedExamSessions++
                return@forEach
            }
            if (session.status != COMPLETED) {
                excludedIncompleteSessions++
                return@forEach
            }
            completedPracticeSessions++
            val decoded = LegacyAnswerDecoder.decode(session.answersJson)
            when (decoded.status) {
                LegacyAnswerDecodeStatus.VALID -> Unit
                LegacyAnswerDecodeStatus.EMPTY -> emptyAnswerSessions++
                LegacyAnswerDecodeStatus.PARTIAL -> partialAnswerSessions++
                LegacyAnswerDecodeStatus.UNREADABLE -> unreadableAnswerSessions++
            }
            invalidAnswerKeyCount += decoded.invalidKeyCount
            invalidAnswerValueCount += decoded.invalidValueCount
            blankAnswerCount += decoded.blankValueCount
            validAnswerCount += decoded.answers.size
            if (isQuestionIdsJsonUnreadable(session.questionIdsJson)) unreadableQuestionIdSessions++
            val ids = (JsonCodec.decodeLongList(session.questionIdsJson) + decoded.answers.keys).distinct()
            ids.forEach questionLoop@{ questionId ->
                val answer = decoded.answers[questionId]
                if (answer == null) {
                    unansweredQuestionCount++
                    return@questionLoop
                }
                val question = questionMap[questionId]
                if (question == null) {
                    missingQuestionCount++
                    return@questionLoop
                }
                val quizQuestion = QuizQuestion(
                    questionId = question.id,
                    bankId = question.bankId,
                    sourceNumber = "",
                    type = questionTypeOf(question.type),
                    stem = "",
                    options = JsonCodec.decodeOptions(question.optionsJson),
                    correctAnswer = question.answer,
                    explanation = "",
                    points = 1.0,
                )
                val grade = Grader.gradeQuestion(
                    question = quizQuestion,
                    answer = answer,
                    multiSelectRule = MultiSelectRule.LESS_NO_SCORE,
                )
                attempts += AttemptSeed(
                    questionId = questionId,
                    bankId = question.bankId,
                    mode = session.mode,
                    answer = answer,
                    isCorrect = grade.outcome == QuestionOutcome.CORRECT,
                    answeredAt = session.endedAt ?: session.startedAt,
                    sessionId = session.id,
                )
            }
        }
        val counts = recomputeSequenceCounts(data.progress, attempts, questionMap.keys)
        return LegacyBackfillResult(
            attempts = attempts,
            sequenceCounts = counts,
            diagnostics = LegacyBackfillDiagnostics(
                totalSessions = data.sessions.size,
                completedPracticeSessions = completedPracticeSessions,
                excludedExamSessions = excludedExamSessions,
                excludedIncompleteSessions = excludedIncompleteSessions,
                emptyAnswerSessions = emptyAnswerSessions,
                partialAnswerSessions = partialAnswerSessions,
                unreadableAnswerSessions = unreadableAnswerSessions,
                unreadableQuestionIdSessions = unreadableQuestionIdSessions,
                invalidAnswerKeyCount = invalidAnswerKeyCount,
                invalidAnswerValueCount = invalidAnswerValueCount,
                blankAnswerCount = blankAnswerCount,
                validAnswerCount = validAnswerCount,
                missingQuestionCount = missingQuestionCount,
                unansweredQuestionCount = unansweredQuestionCount,
                generatedAttemptCount = attempts.size,
                recomputedSequenceBankCount = counts.size,
            ),
        )
    }

    private fun isQuestionIdsJsonUnreadable(json: String): Boolean {
        if (json.isBlank()) return false
        return try {
            JSONArray(json)
            false
        } catch (error: JSONException) {
            true
        }
    }

    fun latestPerQuestion(attempts: List<AttemptSeed>): Map<Long, AttemptSeed> {
        val result = LinkedHashMap<Long, AttemptSeed>()
        attempts
            .sortedWith(
                compareByDescending<AttemptSeed> { it.answeredAt }
                    .thenByDescending { it.id },
            )
            .forEach { seed -> result.putIfAbsent(seed.questionId, seed) }
        return result
    }

    private fun questionTypeOf(value: String): QuestionType =
        QuestionType.entries.firstOrNull { it.name == value } ?: QuestionType.SINGLE
}

fun AttemptSeed.toEntity(): QuestionAttemptEntity = QuestionAttemptEntity(
    questionId = questionId,
    bankId = bankId,
    mode = mode,
    answer = answer,
    isCorrect = isCorrect,
    answeredAt = answeredAt,
    sessionId = sessionId,
    answerViewed = answerViewed,
)

fun QuestionAttemptEntity.toSeed(): AttemptSeed = AttemptSeed(
    questionId = questionId,
    bankId = bankId,
    mode = mode,
    answer = answer,
    isCorrect = isCorrect,
    answeredAt = answeredAt,
    sessionId = sessionId,
    id = id,
    answerViewed = answerViewed,
)
