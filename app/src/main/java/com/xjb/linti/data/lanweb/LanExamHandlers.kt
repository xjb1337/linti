package com.xjb.linti.data.lanweb

import com.xjb.linti.data.db.ExamDraftSnapshot
import com.xjb.linti.data.db.JsonCodec
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.ExamBuilder
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.ExamEligibility
import com.xjb.linti.domain.ExamPaperQuestion
import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.OptionShuffler
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizCountdown
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.QuizSession
import com.xjb.linti.domain.TypeStats
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.displayType
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Exam Mode REST handlers for LAN Web API.
 *
 * Phone DB draft ([ExamDraftSnapshot]) is the single source of truth with strict
 * revision-based optimistic concurrency. Mutations return HTTP 409 with
 * `code = "REVISION_CONFLICT"` and `latestDraft` whenever the draft is missing,
 * replaced, or stale.
 */
internal class LanExamHandlers(
    private val repository: LintiRepository,
    private val quizPreferences: QuizPreferences,
    private val aiExplanationRepository: AiExplanationRepository? = null,
    private val reviewZone: ZoneId = ZoneId.systemDefault(),
) {
    private val examBuilder = ExamBuilder()
    private val draftLockStripes = Array(LOCK_STRIPE_COUNT) { Mutex() }

    suspend fun handleGetExamSetup(request: HttpRequest, now: Long): HttpResponse {
        val bankId = parseRequiredBankIdParam(request.queryParams["bankId"])
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        val bank = repository.getBank(bankId)
            ?: return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")

        val allQuestions = repository.getQuestions(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val skipMastered = quizPreferences.skipMasteredInPractice.value
        val filtered = if (skipMastered) allQuestions.filterNot { it.id in masteredIds } else allQuestions
        val eligible = filtered.filter(ExamEligibility::isEligible)
        val eligibleIds = eligible.map { it.id }.toSet()

        val availableByDisplayType = QuestionDisplayType.entries.associateWith { displayType ->
            eligible.count { it.displayType == displayType }
        }
        val wrongIds = repository.getWrongRows()
            .asSequence()
            .filter { it.wrongItem.bankId == bankId }
            .map { it.wrongItem.questionId }
            .toSet()
        val answeredIds = repository.getAnsweredQuestionIds(bankId)

        val defaultConfig = ExamConfig(
            singleCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.SINGLE), 30),
            multiCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.MULTI), 10),
            xPairCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.X_PAIR), 6),
            judgeCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.JUDGE), 5),
            fillCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.FILL), 5),
            essayCount = minOf(availableByDisplayType.getValue(QuestionDisplayType.ESSAY), 5),
            singlePoints = 2.0,
            multiPoints = 2.0,
            xPairPoints = 2.0,
            judgePoints = 2.0,
            fillPoints = 2.0,
            essayPoints = 2.0,
            durationMinutes = 60,
            passScore = 60.0,
            shuffleOptions = true,
            wrongFirst = true,
            unansweredFirst = false,
            multiSelectRule = MultiSelectRule.LESS_NO_SCORE,
            showAnswerAfterAnswer = false,
        ).let { initial ->
            val total = initial.totalPoints
            initial.copy(
                passScore = if (total > 0) {
                    (total * 0.6).toInt().coerceAtLeast(1).toDouble().coerceAtMost(total)
                } else {
                    0.0
                },
            )
        }

        val activeDraft = repository.getExamDraft(bankId)?.let { encodeDraftSummary(it, now) }

        val availableJson = JSONObject()
        QuestionDisplayType.entries.forEach { displayType ->
            availableJson.put(displayType.name, availableByDisplayType.getValue(displayType))
        }

        val payload = JSONObject()
            .put("bankId", bankId)
            .put("bankName", bank.name)
            .put("available", availableJson)
            .put("totalEligible", eligible.size)
            .put("wrongCount", wrongIds.count { it in eligibleIds })
            .put("unansweredCount", eligible.count { it.id !in answeredIds })
            .put("masteredCount", allQuestions.count { it.id in masteredIds })
            .put("skipMastered", skipMastered)
            .put("defaultConfig", encodeExamConfig(defaultConfig))
            .put("activeDraft", activeDraft ?: JSONObject.NULL)
        return noStoreOkJson(payload.toString())
    }

    suspend fun handleGetExamDrafts(now: Long): HttpResponse {
        val summaries = repository.examDrafts.first()
        val array = JSONArray()
        summaries.forEach { summary ->
            val draft = runCatching { repository.getExamDraft(summary.bankId) }.getOrNull()
            if (draft != null) {
                array.put(encodeDraftSummary(draft, now))
            }
        }
        return noStoreOkJson(JSONObject().put("drafts", array).toString())
    }

    suspend fun handleGetExamDraft(request: HttpRequest, now: Long): HttpResponse {
        val bankId = parseRequiredBankIdParam(request.queryParams["bankId"])
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        if (repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }
        val draft = repository.getExamDraft(bankId)
        val payload = JSONObject()
            .put("draft", draft?.let { encodeDraftPayload(it, now) } ?: JSONObject.NULL)
        return noStoreOkJson(payload.toString())
    }

    suspend fun handleStartExam(request: HttpRequest, now: Long): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val paperId = if (body.has("paperId") && !body.isNull("paperId")) {
            parseStrictLong(body, "paperId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "paperId 参数无效")
        } else {
            null
        }
        val resolvedPaper = if (paperId != null) {
            repository.getPastPaper(paperId)
                ?: return HttpResponse.error(404, "Not Found", "PAPER_NOT_FOUND", "真题套卷不存在")
        } else {
            null
        }
        val bankId = if (body.has("bankId") && !body.isNull("bankId")) {
            parseStrictLong(body, "bankId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        } else {
            resolvedPaper?.bankId
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        }
        if (resolvedPaper != null && resolvedPaper.bankId != bankId) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "套卷不属于当前题库")
        }
        val bank = repository.getBank(bankId)
            ?: return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")

        val configJson = body.optJSONObject("config")
        val config = if (configJson != null) {
            parseExamConfig(configJson)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "组卷配置参数无效")
        } else if (resolvedPaper != null) {
            ExamConfig()
        } else {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 config 配置对象")
        }

        return withDraftLock(bankId) {
            val existing = repository.getExamDraft(bankId)
            if (existing != null) {
                val payload = JSONObject()
                    .put("error", "请先继续或放弃本场考试")
                    .put("code", "ACTIVE_DRAFT_EXISTS")
                    .put("activeDraft", encodeDraftSummary(existing, now))
                return@withDraftLock HttpResponse.json(
                    status = 409,
                    reason = "Conflict",
                    json = payload.toString(),
                    extraHeaders = mapOf("Cache-Control" to "no-store"),
                )
            }

            val finalConfig: ExamConfig
            val builtQuestions: List<QuizQuestion>
            val builtWarnings: List<String>

            if (resolvedPaper != null) {
                val paperQuestions = repository.getPastPaperQuestions(resolvedPaper.id)
                if (paperQuestions.isEmpty()) {
                    return@withDraftLock HttpResponse.error(400, "Bad Request", "EXAM_BUILD_FAILED", "该套卷暂无可考试题目")
                }
                val eligible = paperQuestions.filter(ExamEligibility::isEligible)
                if (eligible.isEmpty()) {
                    return@withDraftLock HttpResponse.error(400, "Bad Request", "EXAM_BUILD_FAILED", "该套卷中没有符合模考条件的题目")
                }
                val warnings = mutableListOf<String>()
                if (eligible.size < paperQuestions.size) {
                    warnings += "已自动跳过 ${paperQuestions.size - eligible.size} 道不符合模考条件的题目"
                }
                val quizQuestions = eligible.map { question ->
                    OptionShuffler.toQuizQuestion(
                        question = question,
                        points = config.pointsFor(question.displayType),
                        shuffleOptions = config.shuffleOptions,
                    )
                }
                val maxScore = quizQuestions.sumOf { it.points }
                val safePassScore = if (config.passScore > maxScore) (maxScore * 0.6).toInt().toDouble() else config.passScore
                finalConfig = config.copy(
                    singleCount = eligible.count { it.displayType == QuestionDisplayType.SINGLE },
                    multiCount = eligible.count { it.displayType == QuestionDisplayType.MULTI },
                    xPairCount = eligible.count { it.displayType == QuestionDisplayType.X_PAIR },
                    judgeCount = eligible.count { it.displayType == QuestionDisplayType.JUDGE },
                    fillCount = eligible.count { it.displayType == QuestionDisplayType.FILL },
                    essayCount = eligible.count { it.displayType == QuestionDisplayType.ESSAY },
                    passScore = safePassScore,
                )
                builtQuestions = quizQuestions
                builtWarnings = warnings
            } else {
                val allQuestions = repository.getQuestions(bankId)
                if (allQuestions.isEmpty()) {
                    return@withDraftLock HttpResponse.error(400, "Bad Request", "EXAM_BUILD_FAILED", "题库中没有可抽取的题目")
                }

                val masteredIds = repository.getMasteredQuestionIds()
                val questions = if (quizPreferences.skipMasteredInPractice.value) {
                    allQuestions.filterNot { it.id in masteredIds }
                } else {
                    allQuestions
                }
                if (questions.isEmpty()) {
                    return@withDraftLock HttpResponse.error(
                        400,
                        "Bad Request",
                        "EXAM_BUILD_FAILED",
                        "本题库所有题目均已斩完，可在题库详情中恢复",
                    )
                }

                val wrongIds = repository.getWrongRows()
                    .asSequence()
                    .filter { it.wrongItem.bankId == bankId }
                    .map { it.wrongItem.questionId }
                    .toSet()
                val answeredIds = repository.getAnsweredQuestionIds(bankId)
                val built = examBuilder.build(
                    config = config,
                    questions = questions,
                    wrongQuestionIds = wrongIds,
                    answeredQuestionIds = answeredIds,
                )
                if (built.error != null) {
                    return@withDraftLock HttpResponse.error(400, "Bad Request", "EXAM_BUILD_FAILED", built.error)
                }
                if (built.questions.isEmpty()) {
                    return@withDraftLock HttpResponse.error(400, "Bad Request", "EXAM_BUILD_FAILED", "没有可开始的题目")
                }
                finalConfig = config
                builtQuestions = built.questions
                builtWarnings = built.warnings
            }

            val draftId = UUID.randomUUID().toString()
            val questionIds = builtQuestions.map { it.questionId }.toSet()
            val bookmarks = repository.getFavoriteIdsForBank(bankId).intersect(questionIds)
            val snapshot = ExamDraftSnapshot(
                draftId = draftId,
                bankId = bankId,
                bankName = if (resolvedPaper != null) "${bank.name} · ${resolvedPaper.name}" else bank.name,
                config = finalConfig,
                questions = builtQuestions,
                answers = emptyMap(),
                committedIds = emptySet(),
                flaggedIds = emptySet(),
                bookmarkedIds = bookmarks,
                currentIndex = 0,
                startedAt = now,
                revision = 0L,
            )
            repository.createExamDraft(snapshot)

            val warningsArray = JSONArray()
            builtWarnings.forEach { warningsArray.put(it) }
            val payload = JSONObject()
                .put("draft", encodeDraftPayload(snapshot, now))
                .put("warnings", warningsArray)
            noStoreOkJson(payload.toString())
        }
    }

    suspend fun handleSaveExamDraft(
        draftId: String,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")

        val providedBankId = if (body.has("bankId") && !body.isNull("bankId")) {
            parseStrictLong(body, "bankId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
        } else {
            null
        }
        val baseRevision = if (body.has("baseRevision") && !body.isNull("baseRevision")) {
            parseStrictLong(body, "baseRevision")?.takeIf { it >= 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "baseRevision 参数无效")
        } else {
            null
        }

        val resolvedBankId = providedBankId
            ?: repository.examDrafts.first().firstOrNull { it.draftId == draftId }?.bankId
            ?: return revisionConflictResponse(
                reason = "DRAFT_NOT_FOUND",
                message = "考试进度已不存在（可能已在手机端交卷或放弃）",
                latestDraft = null,
                now = now,
            )

        return withDraftLock(resolvedBankId) {
            val existing = repository.getExamDraft(resolvedBankId)
                ?: return@withDraftLock revisionConflictResponse(
                    reason = "DRAFT_NOT_FOUND",
                    message = "考试进度已不存在（可能已在手机端交卷或放弃）",
                    latestDraft = null,
                    now = now,
                )

            if (existing.draftId != draftId) {
                return@withDraftLock revisionConflictResponse(
                    reason = "DRAFT_MISMATCH",
                    message = "手机端已开始新的考试",
                    latestDraft = existing,
                    now = now,
                )
            }

            if (baseRevision == null) {
                return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 baseRevision")
            }

            if (existing.revision != baseRevision) {
                return@withDraftLock revisionConflictResponse(
                    reason = "STALE_REVISION",
                    message = "手机端已有更新的作答进度",
                    latestDraft = existing,
                    now = now,
                )
            }

            val validIds = existing.questions.map { it.questionId }.toSet()
            val answers = if (body.has("answers") && !body.isNull("answers")) {
                parseAnswersMap(body.opt("answers"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "answers 格式无效")
            } else {
                existing.answers
            }
            val committedIds = if (body.has("committedIds") && !body.isNull("committedIds")) {
                parseIdSet(body.opt("committedIds"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "committedIds 格式无效")
            } else {
                existing.committedIds
            }
            val flaggedIds = if (body.has("flaggedIds") && !body.isNull("flaggedIds")) {
                parseIdSet(body.opt("flaggedIds"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "flaggedIds 格式无效")
            } else {
                existing.flaggedIds
            }
            val bookmarkedIds = if (body.has("bookmarkedIds") && !body.isNull("bookmarkedIds")) {
                parseIdSet(body.opt("bookmarkedIds"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bookmarkedIds 格式无效")
            } else {
                existing.bookmarkedIds
            }
            val currentIndex = if (body.has("currentIndex") && !body.isNull("currentIndex")) {
                parseStrictInt(body, "currentIndex")?.coerceIn(0, existing.questions.lastIndex)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "currentIndex 参数无效")
            } else {
                existing.currentIndex
            }

            val nextRevision = existing.revision + 1L
            val updated = existing.copy(
                answers = answers,
                committedIds = committedIds,
                flaggedIds = flaggedIds,
                bookmarkedIds = bookmarkedIds,
                currentIndex = currentIndex,
                revision = nextRevision,
            )

            val saved = repository.saveExamDraft(updated)
            val after = repository.getExamDraft(resolvedBankId)
            if (!saved || after == null || after.draftId != draftId || after.revision != nextRevision) {
                return@withDraftLock revisionConflictResponse(
                    reason = if (after == null) "DRAFT_NOT_FOUND" else if (after.draftId != draftId) "DRAFT_MISMATCH" else "STALE_REVISION",
                    message = if (after == null) "考试进度已不存在（可能已在手机端交卷或放弃）" else "手机端已有更新的作答进度",
                    latestDraft = after,
                    now = now,
                )
            }

            noStoreOkJson(
                JSONObject()
                    .put("ok", true)
                    .put("draftId", draftId)
                    .put("revision", nextRevision)
                    .put("serverNow", now)
                    .toString(),
            )
        }
    }

    suspend fun handleDiscardExamDraft(draftId: String): HttpResponse {
        val summary = repository.examDrafts.first().firstOrNull { it.draftId == draftId }
            ?: return HttpResponse.error(404, "Not Found", "DRAFT_NOT_FOUND", "考试进度不存在")
        return withDraftLock(summary.bankId) {
            val deleted = repository.discardExamDraft(draftId)
            if (!deleted) {
                return@withDraftLock HttpResponse.error(404, "Not Found", "DRAFT_NOT_FOUND", "考试进度不存在")
            }
            noStoreOkJson(
                JSONObject()
                    .put("ok", true)
                    .put("deleted", true)
                    .toString(),
            )
        }
    }

    suspend fun handleSubmitExam(
        draftId: String,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")

        val providedBankId = if (body.has("bankId") && !body.isNull("bankId")) {
            parseStrictLong(body, "bankId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
        } else {
            null
        }
        val baseRevision = if (body.has("baseRevision") && !body.isNull("baseRevision")) {
            parseStrictLong(body, "baseRevision")?.takeIf { it >= 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "baseRevision 参数无效")
        } else {
            null
        }
        val requestedAutoSubmitted = if (body.has("autoSubmitted") && !body.isNull("autoSubmitted")) {
            body.opt("autoSubmitted") as? Boolean
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "autoSubmitted 参数无效")
        } else {
            false
        }

        val resolvedBankId = providedBankId
            ?: repository.examDrafts.first().firstOrNull { it.draftId == draftId }?.bankId
            ?: return revisionConflictResponse(
                reason = "DRAFT_NOT_FOUND",
                message = "考试进度已不存在（可能已在手机端交卷或放弃）",
                latestDraft = null,
                now = now,
            )

        return withDraftLock(resolvedBankId) {
            val existing = repository.getExamDraft(resolvedBankId)
                ?: return@withDraftLock revisionConflictResponse(
                    reason = "DRAFT_NOT_FOUND",
                    message = "考试进度已不存在（可能已在手机端交卷或放弃）",
                    latestDraft = null,
                    now = now,
                )

            if (existing.draftId != draftId) {
                return@withDraftLock revisionConflictResponse(
                    reason = "DRAFT_MISMATCH",
                    message = "手机端已开始新的考试",
                    latestDraft = existing,
                    now = now,
                )
            }
            if (baseRevision == null) {
                return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 baseRevision")
            }
            if (existing.revision != baseRevision) {
                return@withDraftLock revisionConflictResponse(
                    reason = "STALE_REVISION",
                    message = "手机端已有更新的作答进度，请先同步后再交卷",
                    latestDraft = existing,
                    now = now,
                )
            }

            val validIds = existing.questions.map { it.questionId }.toSet()
            val finalAnswers = if (body.has("answers") && !body.isNull("answers")) {
                parseAnswersMap(body.opt("answers"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "answers 格式无效")
            } else {
                existing.answers
            }
            val finalFlaggedIds = if (body.has("flaggedIds") && !body.isNull("flaggedIds")) {
                parseIdSet(body.opt("flaggedIds"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "flaggedIds 格式无效")
            } else {
                existing.flaggedIds
            }
            val finalBookmarkedIds = if (body.has("bookmarkedIds") && !body.isNull("bookmarkedIds")) {
                parseIdSet(body.opt("bookmarkedIds"), validIds)
                    ?: return@withDraftLock HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bookmarkedIds 格式无效")
            } else {
                existing.bookmarkedIds
            }

            val expired = QuizCountdown.state(existing.startedAt, existing.config.durationMinutes, now).expired
            val submittedAutomatically = requestedAutoSubmitted || expired
            val elapsedMillis = (now - existing.startedAt).coerceAtLeast(0L)
            val durationMillis = if (existing.config.durationMinutes > 0) {
                elapsedMillis.coerceAtMost(existing.config.durationMinutes.toLong() * 60_000L)
            } else {
                elapsedMillis
            }

            val grading = Grader.grade(existing.questions, finalAnswers, existing.config)
            val records = existing.questions.mapNotNull { question ->
                val answer = finalAnswers[question.questionId]?.takeIf {
                    it.isNotBlank() && (question.type != QuestionType.ESSAY || EssayAnswer.isAssessed(it))
                } ?: return@mapNotNull null
                ExamRecord(
                    questionId = question.questionId,
                    bankId = question.bankId,
                    answer = QuizSession.mapAnswerToOriginal(answer, question.labelMap),
                    isCorrect = grading.outcomes[question.questionId]?.outcome == QuestionOutcome.CORRECT,
                )
            }

            val warnings = mutableListOf<String>()
            val unassessedEssays = existing.questions.count { question ->
                question.type == QuestionType.ESSAY &&
                    !EssayAnswer.isAssessed(finalAnswers[question.questionId].orEmpty())
            }
            if (unassessedEssays > 0) {
                warnings += "有 $unassessedEssays 道简答题未自评，已按未作答计 0 分"
            }
            if (submittedAutomatically) {
                warnings += "考试时间已到，系统已自动交卷"
            }

            val sessionId = try {
                withContext(NonCancellable) {
                    repository.submitExamSession(
                        snapshot = SessionSnapshot(
                            bankId = existing.bankId,
                            bankName = existing.bankName,
                            mode = PracticeMode.EXAM,
                            config = existing.config,
                            questions = existing.questions,
                            answers = finalAnswers,
                            flaggedIds = finalFlaggedIds,
                            bookmarkedIds = finalBookmarkedIds,
                            startedAt = existing.startedAt,
                            endedAt = now,
                            grading = grading,
                        ),
                        records = records,
                        draftId = draftId,
                        reviewZone = reviewZone,
                    )
                }
            } catch (_: IllegalStateException) {
                val latest = repository.getExamDraft(resolvedBankId)
                return@withDraftLock revisionConflictResponse(
                    reason = if (latest == null) "DRAFT_NOT_FOUND" else "DRAFT_MISMATCH",
                    message = if (latest == null) "考试进度已不存在（可能已在手机端交卷或放弃）" else "手机端已开始新的考试",
                    latestDraft = latest,
                    now = now,
                )
            }

            val warningsArray = JSONArray()
            warnings.forEach { warningsArray.put(it) }

            val payload = JSONObject()
                .put("sessionId", sessionId)
                .put("bankId", existing.bankId)
                .put("bankName", existing.bankName)
                .put("mode", PracticeMode.EXAM.name)
                .put("startedAt", existing.startedAt)
                .put("submittedAt", now)
                .put("durationSeconds", durationMillis / 1000L)
                .put("autoSubmitted", submittedAutomatically)
                .put("totalScore", grading.totalScore)
                .put("totalPoints", grading.maxScore)
                .put("maxScore", grading.maxScore)
                .put("passScore", existing.config.passScore)
                .put("passed", grading.passed)
                .put("accuracy", grading.accuracy)
                .put("answeredCount", grading.answeredCount)
                .put("correctCount", grading.correctCount)
                .put("wrongCount", grading.wrongCount)
                .put("unansweredCount", grading.unansweredCount)
                .put("warnings", warningsArray)
                .put("hasPaper", true)
                .put("sectionBreakdown", encodeSectionBreakdown(grading.typeStats))
            noStoreOkJson(payload.toString())
        }
    }

    suspend fun handleGetExamHistory(): HttpResponse {
        val entries = repository.getExamHistory()
        val entriesArray = JSONArray()
        entries.forEach { entry ->
            entriesArray.put(
                JSONObject()
                    .put("sessionId", entry.sessionId)
                    .put("bankId", entry.bankId ?: JSONObject.NULL)
                    .put("bankName", entry.bankName)
                    .put("submittedAt", entry.submittedAt ?: JSONObject.NULL)
                    .put("score", entry.score ?: JSONObject.NULL)
                    .put("maxScore", entry.maxScore ?: JSONObject.NULL)
                    .put("passed", entry.passed ?: JSONObject.NULL)
                    .put("accuracy", entry.accuracy ?: JSONObject.NULL),
            )
        }
        val pointsArray = JSONArray()
        entries.asSequence()
            .filter { (it.submittedAt ?: 0L) > 0L }
            .take(10)
            .toList()
            .reversed()
            .forEach { entry ->
                pointsArray.put(
                    JSONObject()
                        .put("sessionId", entry.sessionId)
                        .put("bankName", entry.bankName)
                        .put("submittedAt", entry.submittedAt ?: JSONObject.NULL)
                        .put("accuracy", entry.accuracy ?: JSONObject.NULL),
                )
            }
        val payload = JSONObject()
            .put("entries", entriesArray)
            .put("accuracyPoints", pointsArray)
        return noStoreOkJson(payload.toString())
    }

    suspend fun handleGetExamHistoryDetail(sessionId: Long): HttpResponse {
        val detail = repository.getExamHistoryDetail(sessionId)
            ?: return HttpResponse.error(404, "Not Found", "HISTORY_NOT_FOUND", "模考记录不存在")
        val payload = JSONObject()
            .put("sessionId", detail.sessionId)
            .put("bankId", detail.bankId ?: JSONObject.NULL)
            .put("bankName", detail.bankName)
            .put("startedAt", detail.startedAt ?: JSONObject.NULL)
            .put("submittedAt", detail.submittedAt ?: JSONObject.NULL)
            .put("durationSeconds", detail.durationSeconds ?: JSONObject.NULL)
            .put("score", detail.score ?: JSONObject.NULL)
            .put("totalScore", detail.score ?: JSONObject.NULL)
            .put("maxScore", detail.maxScore ?: JSONObject.NULL)
            .put("totalPoints", detail.maxScore ?: JSONObject.NULL)
            .put("passed", detail.passed ?: JSONObject.NULL)
            .put("passScore", detail.passScore ?: JSONObject.NULL)
            .put("totalQuestions", detail.totalQuestions ?: JSONObject.NULL)
            .put("correctCount", detail.correctCount)
            .put("wrongCount", detail.wrongCount)
            .put("unansweredCount", detail.unansweredCount)
            .put("accuracy", detail.accuracy ?: JSONObject.NULL)
            .put("hasPaper", detail.hasPaper)
            .put("sectionBreakdown", encodeSectionBreakdown(detail.typeStats))
        return noStoreOkJson(payload.toString())
    }

    suspend fun handleDeleteExamHistory(sessionId: Long): HttpResponse {
        if (repository.getExamHistoryDetail(sessionId) == null) {
            return HttpResponse.error(404, "Not Found", "HISTORY_NOT_FOUND", "模考记录不存在")
        }
        repository.deleteExamHistory(sessionId)
        return noStoreOkJson(
            JSONObject()
                .put("ok", true)
                .put("deleted", true)
                .toString(),
        )
    }

    suspend fun handleClearExamHistory(): HttpResponse {
        repository.clearExamHistory()
        return noStoreOkJson(JSONObject().put("ok", true).toString())
    }

    suspend fun handleGetExamPaperReview(sessionId: Long): HttpResponse {
        val review = try {
            repository.getExamPaperReview(sessionId)
        } catch (_: Exception) {
            return HttpResponse.error(500, "Internal Server Error", "PAPER_CORRUPTED", "原卷快照读取失败")
        } ?: return HttpResponse.error(404, "Not Found", "PAPER_NOT_FOUND", "原卷快照不存在")

        val detail = repository.getExamHistoryDetail(sessionId)
        val sessionEntity = repository.getAllSessions().firstOrNull { it.id == sessionId }
        val flaggedIds = sessionEntity?.let { JsonCodec.decodeLongSet(it.flagsJson) }.orEmpty()
        val siblingsMap = buildGroupSiblingsForPaper(review.questions)
        val aiExplainedIds = repository.getAiExplainedQuestionIds(review.questions.map { it.questionId })

        val questionsArray = JSONArray()
        review.questions.forEach { question ->
            val hasAi = question.questionId in aiExplainedIds
            questionsArray.put(
                JSONObject()
                    .put("index", question.index)
                    .put("questionId", question.questionId)
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("displayType", question.displayType.name)
                    .put("stem", question.stem)
                    .put("options", encodeOptions(question.options))
                    .put("userAnswer", question.userAnswer ?: JSONObject.NULL)
                    .put("correctAnswer", question.correctAnswer)
                    .put("explanation", question.explanation ?: JSONObject.NULL)
                    .put("points", question.points)
                    .put("outcome", question.outcome.name)
                    .put("score", question.score)
                    .put("maxScore", question.maxScore)
                    .put("flagged", question.questionId in flaggedIds)
                    .put("hasAiExplanation", hasAi)
                    .put("images", encodeImages(question.images))
                    .put("group", encodePaperGroup(question, question.groupId?.let { siblingsMap[it] })),
            )
        }

        val flaggedArray = JSONArray()
        flaggedIds.sorted().forEach { flaggedArray.put(it) }

        val payload = JSONObject()
            .put("sessionId", review.sessionId)
            .put("bankId", detail?.bankId ?: JSONObject.NULL)
            .put("bankName", review.bankName)
            .put("submittedAt", review.submittedAt ?: JSONObject.NULL)
            .put("score", detail?.score ?: JSONObject.NULL)
            .put("maxScore", detail?.maxScore ?: JSONObject.NULL)
            .put("passScore", detail?.passScore ?: JSONObject.NULL)
            .put("passed", detail?.passed ?: JSONObject.NULL)
            .put("durationSeconds", detail?.durationSeconds ?: JSONObject.NULL)
            .put("flaggedIds", flaggedArray)
            .put("questions", questionsArray)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun encodeDraftPayload(snapshot: ExamDraftSnapshot, now: Long): JSONObject {
        val questionIds = snapshot.questions.map { it.questionId }
        val questionIdSet = questionIds.toSet()
        val masteredIds = repository.getMasteredQuestionIds()
        val wrongPendingIds = repository.getPendingWrongRows(questionIds = questionIdSet)
            .map { it.wrongItem.questionId }
            .toSet()
        val notesByQuestion = repository.noteQuestions.first()
            .asSequence()
            .filter { it.questionId in questionIdSet }
            .associate { it.questionId to it.content }
        val recentHistoryMap = repository.recentHistoryFor(questionIds, RECENT_HISTORY_LIMIT)
        val mistakeReasonMap = repository.mistakeReasonsFor(questionIds)
        val highlightsByQuestion = repository.getQuestionHighlightsByIds(questionIds)
        val aiExplainedIds = repository.getAiExplainedQuestionIds(questionIds)
        val siblingsMap = buildGroupSiblingsForQuiz(snapshot.questions)

        val questionsArray = JSONArray()
        snapshot.questions.forEach { question ->
            val highlights = highlightsByQuestion[question.questionId].orEmpty()
            val hasAi = question.questionId in aiExplainedIds
            val stateJson = JSONObject()
                .put("isFavorite", question.questionId in snapshot.bookmarkedIds)
                .put("isMastered", question.questionId in masteredIds)
                .put("isWrongPending", question.questionId in wrongPendingIds)
                .put("note", notesByQuestion[question.questionId] ?: JSONObject.NULL)
                .put("lastAttempt", JSONObject.NULL)

            questionsArray.put(
                JSONObject()
                    .put("id", question.questionId)
                    .put("bankId", question.bankId)
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("displayType", question.displayType.name)
                    .put("stem", question.stem)
                    .put("options", encodeOptions(question.options))
                    .put("answer", question.correctAnswer)
                    .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
                    .put("explanation", question.explanation)
                    .put("knowledgePoint", JSONObject.NULL)
                    .put("tags", question.tags ?: JSONObject.NULL)
                    .put("chapterId", JSONObject.NULL)
                    .put("points", question.points)
                    .put("images", encodeImages(question.images))
                    .put("group", encodeQuizGroup(question, question.groupId?.let { siblingsMap[it] }))
                    .put("highlights", encodeHighlights(highlights))
                    .put("mistakeReason", mistakeReasonMap[question.questionId]?.name ?: JSONObject.NULL)
                    .put("recentHistory", encodeBooleanHistory(recentHistoryMap[question.questionId].orEmpty()))
                    .put("hasAiExplanation", hasAi)
                    .put("state", stateJson),
            )
        }

        val answersJson = JSONObject()
        snapshot.answers.forEach { (qid, answer) ->
            answersJson.put(qid.toString(), answer)
        }

        return JSONObject()
            .put("draftId", snapshot.draftId)
            .put("bankId", snapshot.bankId)
            .put("bankName", snapshot.bankName)
            .put("config", encodeExamConfig(snapshot.config))
            .put("questions", questionsArray)
            .put("answers", answersJson)
            .put("committedIds", encodeLongSet(snapshot.committedIds))
            .put("flaggedIds", encodeLongSet(snapshot.flaggedIds))
            .put("bookmarkedIds", encodeLongSet(snapshot.bookmarkedIds))
            .put("currentIndex", snapshot.currentIndex)
            .put("startedAt", snapshot.startedAt)
            .put("revision", snapshot.revision)
            .put("serverNow", now)
    }

    private fun encodeDraftSummary(snapshot: ExamDraftSnapshot, now: Long): JSONObject {
        val countdown = QuizCountdown.state(snapshot.startedAt, snapshot.config.durationMinutes, now)
        val answeredCount = snapshot.answers.count { (questionId, value) ->
            val question = snapshot.questions.firstOrNull { it.questionId == questionId }
            value.isNotBlank() && question != null &&
                (question.type != QuestionType.ESSAY || EssayAnswer.isAssessed(value))
        }
        return JSONObject()
            .put("draftId", snapshot.draftId)
            .put("bankId", snapshot.bankId)
            .put("bankName", snapshot.bankName)
            .put("questionCount", snapshot.questions.size)
            .put("answeredCount", answeredCount)
            .put("flaggedCount", snapshot.flaggedIds.size)
            .put("currentIndex", snapshot.currentIndex)
            .put("startedAt", snapshot.startedAt)
            .put("durationMinutes", snapshot.config.durationMinutes)
            .put("remainingMillis", countdown.remainingMillis)
            .put("expired", countdown.expired)
            .put("revision", snapshot.revision)
    }

    private suspend fun revisionConflictResponse(
        reason: String,
        message: String,
        latestDraft: ExamDraftSnapshot?,
        now: Long,
    ): HttpResponse {
        val payload = JSONObject()
            .put("code", "REVISION_CONFLICT")
            .put("reason", reason)
            .put("error", message)
            .put("latestDraft", latestDraft?.let { encodeDraftPayload(it, now) } ?: JSONObject.NULL)
        return HttpResponse.json(
            status = 409,
            reason = "Conflict",
            json = payload.toString(),
            extraHeaders = mapOf("Cache-Control" to "no-store"),
        )
    }

    private fun encodeExamConfig(config: ExamConfig): JSONObject = JSONObject()
        .put("singleCount", config.singleCount)
        .put("multiCount", config.multiCount)
        .put("xPairCount", config.xPairCount)
        .put("judgeCount", config.judgeCount)
        .put("fillCount", config.fillCount)
        .put("essayCount", config.essayCount)
        .put("singlePoints", config.singlePoints)
        .put("multiPoints", config.multiPoints)
        .put("xPairPoints", config.xPairPoints)
        .put("judgePoints", config.judgePoints)
        .put("fillPoints", config.fillPoints)
        .put("essayPoints", config.essayPoints)
        .put("durationMinutes", config.durationMinutes)
        .put("passScore", config.passScore)
        .put("shuffleOptions", config.shuffleOptions)
        .put("wrongFirst", config.wrongFirst)
        .put("unansweredFirst", config.unansweredFirst)
        .put("multiSelectRule", config.multiSelectRule.name)
        .put("showAnswerAfterAnswer", config.showAnswerAfterAnswer)

    private fun parseExamConfig(json: JSONObject): ExamConfig? {
        val singleCount = parseOptionalCount(json, "singleCount", 0) ?: return null
        val multiCount = parseOptionalCount(json, "multiCount", 0) ?: return null
        val xPairCount = parseOptionalCount(json, "xPairCount", 0) ?: return null
        val judgeCount = parseOptionalCount(json, "judgeCount", 0) ?: return null
        val fillCount = parseOptionalCount(json, "fillCount", 0) ?: return null
        val essayCount = parseOptionalCount(json, "essayCount", 0) ?: return null

        val singlePoints = parseOptionalPoints(json, "singlePoints", 2.0) ?: return null
        val multiPoints = parseOptionalPoints(json, "multiPoints", 2.0) ?: return null
        val xPairPoints = parseOptionalPoints(json, "xPairPoints", 2.0) ?: return null
        val judgePoints = parseOptionalPoints(json, "judgePoints", 2.0) ?: return null
        val fillPoints = parseOptionalPoints(json, "fillPoints", 2.0) ?: return null
        val essayPoints = parseOptionalPoints(json, "essayPoints", 2.0) ?: return null

        val durationMinutes = if (json.has("durationMinutes") && !json.isNull("durationMinutes")) {
            parseStrictInt(json, "durationMinutes")?.takeIf { it in 0..MAX_DURATION_MINUTES } ?: return null
        } else {
            60
        }
        val passScore = if (json.has("passScore") && !json.isNull("passScore")) {
            parseStrictDouble(json, "passScore")?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        } else {
            60.0
        }
        val shuffleOptions = parseOptionalBoolean(json, "shuffleOptions", false) ?: return null
        val wrongFirst = parseOptionalBoolean(json, "wrongFirst", false) ?: return null
        val unansweredFirst = parseOptionalBoolean(json, "unansweredFirst", false) ?: return null
        val showAnswerAfterAnswer = parseOptionalBoolean(json, "showAnswerAfterAnswer", false) ?: return null
        val multiSelectRule = if (json.has("multiSelectRule") && !json.isNull("multiSelectRule")) {
            val rawRule = (json.opt("multiSelectRule") as? String)?.trim()?.uppercase(Locale.ROOT) ?: return null
            MultiSelectRule.entries.firstOrNull { it.name == rawRule } ?: return null
        } else {
            MultiSelectRule.LESS_NO_SCORE
        }

        return ExamConfig(
            singleCount = singleCount,
            multiCount = multiCount,
            xPairCount = xPairCount,
            judgeCount = judgeCount,
            fillCount = fillCount,
            essayCount = essayCount,
            singlePoints = singlePoints,
            multiPoints = multiPoints,
            xPairPoints = xPairPoints,
            judgePoints = judgePoints,
            fillPoints = fillPoints,
            essayPoints = essayPoints,
            durationMinutes = durationMinutes,
            passScore = passScore,
            shuffleOptions = shuffleOptions,
            wrongFirst = wrongFirst,
            unansweredFirst = unansweredFirst,
            multiSelectRule = multiSelectRule,
            showAnswerAfterAnswer = showAnswerAfterAnswer,
        )
    }

    private fun encodeSectionBreakdown(stats: List<TypeStats>): JSONArray {
        val array = JSONArray()
        stats.forEach { stat ->
            val displayType = stat.effectiveDisplayType
            array.put(
                JSONObject()
                    .put("type", stat.type.name)
                    .put("displayType", displayType.name)
                    .put("label", displayType.label)
                    .put("total", stat.total)
                    .put("correct", stat.correct)
                    .put("wrong", stat.wrong)
                    .put("unanswered", stat.unanswered)
                    .put("score", stat.score)
                    .put("maxScore", stat.maxScore)
                    .put("accuracy", stat.accuracy),
            )
        }
        return array
    }

    private data class GroupSibling(
        val questionId: Long,
        val index: Int,
        val order: Int,
    )

    private fun buildGroupSiblingsForQuiz(questions: List<QuizQuestion>): Map<Long, List<GroupSibling>> {
        val grouped = mutableMapOf<Long, MutableList<GroupSibling>>()
        questions.forEachIndexed { index, q ->
            val gid = q.groupId ?: return@forEachIndexed
            grouped.getOrPut(gid) { mutableListOf() }.add(GroupSibling(q.questionId, index, q.groupOrder))
        }
        return grouped.mapValues { (_, list) ->
            list.sortedWith(compareBy<GroupSibling> { it.order }.thenBy { it.index })
        }
    }

    private fun buildGroupSiblingsForPaper(questions: List<ExamPaperQuestion>): Map<Long, List<GroupSibling>> {
        val grouped = mutableMapOf<Long, MutableList<GroupSibling>>()
        questions.forEachIndexed { index, q ->
            val gid = q.groupId ?: return@forEachIndexed
            grouped.getOrPut(gid) { mutableListOf() }.add(GroupSibling(q.questionId, index, q.groupOrder))
        }
        return grouped.mapValues { (_, list) ->
            list.sortedWith(compareBy<GroupSibling> { it.order }.thenBy { it.index })
        }
    }

    private fun encodeQuizGroup(question: QuizQuestion, siblings: List<GroupSibling>?): Any =
        if (question.groupId != null) {
            encodeGroupObject(
                groupId = question.groupId,
                groupOrder = question.groupOrder,
                groupType = question.groupType?.name ?: "SHARED_STEM",
                sharedStem = question.sharedStem.orEmpty(),
                sharedOptions = question.sharedOptions,
                questionId = question.questionId,
                siblings = siblings,
            )
        } else {
            JSONObject.NULL
        }

    private fun encodePaperGroup(question: ExamPaperQuestion, siblings: List<GroupSibling>?): Any =
        if (question.groupId != null) {
            encodeGroupObject(
                groupId = question.groupId,
                groupOrder = question.groupOrder,
                groupType = question.groupType?.name ?: "SHARED_STEM",
                sharedStem = question.sharedStem.orEmpty(),
                sharedOptions = question.sharedOptions,
                questionId = question.questionId,
                siblings = siblings,
            )
        } else {
            JSONObject.NULL
        }

    private fun encodeGroupObject(
        groupId: Long,
        groupOrder: Int,
        groupType: String,
        sharedStem: String,
        sharedOptions: List<QuestionOption>,
        questionId: Long,
        siblings: List<GroupSibling>?,
    ): JSONObject {
        val resolved = siblings?.takeIf { it.isNotEmpty() } ?: listOf(GroupSibling(questionId, 0, groupOrder))
        val siblingArray = JSONArray()
        resolved.forEach { entry ->
            siblingArray.put(
                JSONObject()
                    .put("questionId", entry.questionId)
                    .put("index", entry.index)
                    .put("order", entry.order),
            )
        }
        return JSONObject()
            .put("groupId", groupId)
            .put("groupOrder", groupOrder)
            .put("groupType", groupType)
            .put("sharedStem", sharedStem)
            .put("sharedOptions", encodeOptions(sharedOptions))
            .put("totalInGroup", resolved.size)
            .put("siblingIndices", siblingArray)
    }

    private fun encodeOptions(options: List<QuestionOption>): JSONArray {
        val array = JSONArray()
        options.forEach { option ->
            array.put(JSONObject().put("label", option.label).put("text", option.text))
        }
        return array
    }

    private fun encodeAcceptedAnswers(acceptedAnswers: List<List<String>>): JSONArray {
        val outer = JSONArray()
        acceptedAnswers.forEach { alts ->
            val inner = JSONArray()
            alts.forEach { inner.put(it) }
            outer.put(inner)
        }
        return outer
    }

    private fun encodeImages(images: List<QuestionImage>): JSONArray {
        val array = JSONArray()
        images.forEach { image ->
            array.put(
                JSONObject()
                    .put("fileName", image.fileName)
                    .put("url", "/api/images/${image.fileName}")
                    .put("width", image.width)
                    .put("height", image.height),
            )
        }
        return array
    }

    private fun encodeHighlights(spans: List<HighlightSpan>): JSONArray {
        val array = JSONArray()
        spans.forEach { span ->
            array.put(
                JSONObject()
                    .put("start", span.start)
                    .put("end", span.end)
                    .put("color", span.color.name),
            )
        }
        return array
    }

    private fun encodeBooleanHistory(history: List<Boolean>): JSONArray {
        val array = JSONArray()
        history.forEach { array.put(it) }
        return array
    }

    private fun encodeLongSet(ids: Set<Long>): JSONArray {
        val array = JSONArray()
        ids.sorted().forEach { array.put(it) }
        return array
    }

    private suspend fun <T> withDraftLock(bankId: Long, block: suspend () -> T): T {
        val idx = (bankId.hashCode() and Int.MAX_VALUE) % LOCK_STRIPE_COUNT
        return draftLockStripes[idx].withLock { block() }
    }

    private fun parseRequiredBankIdParam(raw: String?): Long? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.toLongOrNull()?.takeIf { it > 0L }

    private fun parseJsonObject(request: HttpRequest): JSONObject? {
        val text = request.bodyText().trim()
        if (text.isEmpty()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (_: JSONException) {
            null
        }
    }

    private fun parseStrictInt(body: JSONObject, key: String): Int? {
        if (!body.has(key) || body.isNull(key)) return null
        return when (val raw = body.opt(key)) {
            is Int -> raw
            is Long -> raw.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
            else -> null
        }
    }

    private fun parseStrictLong(body: JSONObject, key: String): Long? {
        if (!body.has(key) || body.isNull(key)) return null
        return when (val raw = body.opt(key)) {
            is Int -> raw.toLong()
            is Long -> raw
            else -> null
        }
    }

    private fun parseStrictDouble(body: JSONObject, key: String): Double? {
        if (!body.has(key) || body.isNull(key)) return null
        return when (val raw = body.opt(key)) {
            is Number -> raw.toDouble().takeIf { it.isFinite() }
            else -> null
        }
    }

    private fun parseOptionalCount(body: JSONObject, key: String, default: Int): Int? {
        if (!body.has(key) || body.isNull(key)) return default
        return parseStrictInt(body, key)?.takeIf { it in 0..MAX_EXAM_COUNT }
    }

    private fun parseOptionalPoints(body: JSONObject, key: String, default: Double): Double? {
        if (!body.has(key) || body.isNull(key)) return default
        return parseStrictDouble(body, key)?.takeIf { it.isFinite() && it in 0.0..MAX_EXAM_POINTS }
    }

    private fun parseOptionalBoolean(body: JSONObject, key: String, default: Boolean): Boolean? {
        if (!body.has(key) || body.isNull(key)) return default
        return body.opt(key) as? Boolean
    }

    private fun parseAnswersMap(raw: Any?, validQuestionIds: Set<Long>): Map<Long, String>? {
        val obj = raw as? JSONObject ?: return null
        val result = LinkedHashMap<Long, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val qid = key.toLongOrNull() ?: return null
            if (qid !in validQuestionIds) continue
            if (obj.isNull(key)) continue
            val value = obj.opt(key) as? String ?: return null
            if (value.isNotBlank()) {
                result[qid] = value
            }
        }
        return result
    }

    private fun parseIdSet(raw: Any?, validQuestionIds: Set<Long>): Set<Long>? {
        val array = raw as? JSONArray ?: return null
        val result = LinkedHashSet<Long>()
        for (i in 0 until array.length()) {
            val value = array.opt(i) ?: return null
            val id = when (value) {
                is Int -> value.toLong()
                is Long -> value
                else -> return null
            }
            if (id <= 0L) return null
            if (id in validQuestionIds) {
                result += id
            }
        }
        return result
    }

    private fun noStoreOkJson(json: String): HttpResponse = HttpResponse.json(
        status = 200,
        reason = "OK",
        json = json,
        extraHeaders = mapOf("Cache-Control" to "no-store"),
    )

    private companion object {
        const val LOCK_STRIPE_COUNT = 64
        const val MAX_EXAM_COUNT = 500
        const val MAX_EXAM_POINTS = 100.0
        const val MAX_DURATION_MINUTES = 600
        const val RECENT_HISTORY_LIMIT = 5
    }
}
