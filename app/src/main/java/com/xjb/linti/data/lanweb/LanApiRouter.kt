package com.xjb.linti.data.lanweb

import com.xjb.linti.data.explanation.AiExplanationError
import com.xjb.linti.data.explanation.AiExplanationException
import com.xjb.linti.data.explanation.AiExplanationRecord
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.explanation.AiFollowUpRole
import com.xjb.linti.data.explanation.AiFollowUpTurn
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FlashcardReview
import com.xjb.linti.domain.FlashcardSchedule
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.GroupSelector
import com.xjb.linti.domain.HighlightColor
import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.HighlightSpans
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.OptionShuffler
import com.xjb.linti.domain.PastPaper
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.StudyStatsCalculator
import com.xjb.linti.domain.TopicPractice
import com.xjb.linti.domain.WrongQuestionItem
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.parseKnowledgeTags
import com.xjb.linti.ui.AiFollowUpPreset
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPOutputStream
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class LanApiRouter(
    private val repository: LintiRepository,
    private val authManager: LanAuthManager,
    private val imageStore: QuestionImageStore,
    private val quizPreferences: QuizPreferences,
    private val assetProvider: (String) -> ByteArray?,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSessionChanged: () -> Unit = {},
    private val aiExplanationRepository: AiExplanationRepository? = null,
    private val allowedHostProvider: () -> Set<String> = { emptySet() },
) : LanHttpHandler {

    private class PracticeLabelEntry(
        val sessionToken: String,
        val labelMapByQuestion: ConcurrentHashMap<Long, Map<String, String>>,
        @Volatile var lastAccessAt: Long,
    )

    private class CachedStaticAsset(
        val bytes: ByteArray,
        val gzipBytes: ByteArray?,
        val etag: String,
        val contentType: String,
    )

    // Per-practice-session option shuffle mappings (newLabel -> originalLabel), isolated across tabs.
    private val labelMapLock = Any()
    private val practiceSessionLabelMaps = LinkedHashMap<String, PracticeLabelEntry>()

    // Fallback per-auth-session map for legacy callers that do not send practiceSessionId.
    private val legacySessionLabelMaps = ConcurrentHashMap<String, ConcurrentHashMap<Long, Map<String, String>>>()

    // Fixed striped mutexes serializing mistake-reason / favorite edits with answer commits / wrong resolves.
    private val questionLockStripes = Array(LOCK_STRIPE_COUNT) { Mutex() }

    // Cached static web assets with pre-computed ETag and optional gzip payload.
    private val staticAssetCache = ConcurrentHashMap<String, CachedStaticAsset>()

    private val examHandlers = LanExamHandlers(
        repository = repository,
        quizPreferences = quizPreferences,
        aiExplanationRepository = aiExplanationRepository,
    )

    override suspend fun handle(request: HttpRequest): HttpResponse {
        if (!authManager.isAllowedHost(request, allowedHostProvider())) {
            return HttpResponse.error(403, "Forbidden", "FORBIDDEN_HOST", "非法的访问域名")
        }

        val method = request.method.uppercase(Locale.ROOT)
        val path = request.path

        if (path == "/auth/qr") {
            return if (method == "GET") handleQrAuth(request) else methodNotAllowed()
        }

        if (path.startsWith("/api/")) {
            return handleApi(method, path, request)
        }

        return if (method == "GET") handleStaticAsset(path, request.rawPath, request) else methodNotAllowed()
    }

    private fun handleQrAuth(request: HttpRequest): HttpResponse {
        val now = clock()
        val token = request.queryParams["t"].orEmpty()
        val session = authManager.redeemQrToken(token, request.header("user-agent"), now)
        if (session != null) {
            onSessionChanged()
            return HttpResponse.redirect(
                location = "/",
                extraHeaders = mapOf(
                    "Set-Cookie" to authManager.sessionCookieHeader(session.token),
                    "Cache-Control" to "no-store",
                ),
            )
        }
        return HttpResponse.text(
            status = 401,
            reason = "Unauthorized",
            text = INVALID_QR_HTML,
            contentType = "text/html; charset=utf-8",
            extraHeaders = mapOf("Cache-Control" to "no-store"),
        )
    }

    private suspend fun handleApi(method: String, path: String, request: HttpRequest): HttpResponse {
        val now = clock()
        return when (path) {
            "/api/auth/pair" -> if (method == "POST") handlePair(request, now) else methodNotAllowed()
            "/api/auth/status" -> if (method == "GET") handleAuthStatus(request, now) else methodNotAllowed()
            "/api/auth/logout" -> if (method == "POST") handleLogout(request) else methodNotAllowed()
            else -> handleProtectedApi(method, path, request, now)
        }
    }

    private fun handlePair(request: HttpRequest, now: Long): HttpResponse {
        if (!authManager.isSameOrigin(request)) {
            return HttpResponse.error(403, "Forbidden", "FORBIDDEN_ORIGIN", "拒绝跨源请求")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val pin = body.optString("pin", "").trim()
        if (pin.isEmpty()) {
            return HttpResponse.error(400, "Bad Request", "MISSING_PIN", "请输入 6 位配对码")
        }
        val clientKey = request.remoteAddress.ifBlank { LanAuthManager.GLOBAL_CLIENT_KEY }
        return when (val result = authManager.verifyPin(pin, request.header("user-agent"), now, clientKey)) {
            is PinVerifyResult.Success -> {
                onSessionChanged()
                HttpResponse.json(
                    status = 200,
                    reason = "OK",
                    json = JSONObject().put("ok", true).toString(),
                    extraHeaders = mapOf(
                        "Set-Cookie" to authManager.sessionCookieHeader(result.session.token),
                        "Cache-Control" to "no-store",
                    ),
                )
            }
            is PinVerifyResult.Invalid -> {
                val payload = JSONObject()
                    .put("error", "配对码错误，还可尝试 ${result.remainingAttempts} 次")
                    .put("code", "INVALID_PIN")
                    .put("remainingAttempts", result.remainingAttempts)
                HttpResponse.json(
                    status = 401,
                    reason = "Unauthorized",
                    json = payload.toString(),
                    extraHeaders = mapOf("Cache-Control" to "no-store"),
                )
            }
            is PinVerifyResult.Locked -> {
                val payload = JSONObject()
                    .put("error", "错误次数过多，请 ${result.retryAfterSeconds} 秒后重试")
                    .put("code", "PIN_LOCKED")
                    .put("retryAfterSeconds", result.retryAfterSeconds)
                HttpResponse.json(
                    status = 429,
                    reason = "Too Many Requests",
                    json = payload.toString(),
                    extraHeaders = mapOf(
                        "Retry-After" to result.retryAfterSeconds.toString(),
                        "Cache-Control" to "no-store",
                    ),
                )
            }
        }
    }

    private fun handleAuthStatus(request: HttpRequest, now: Long): HttpResponse {
        val session = authManager.authenticate(request.cookie(LanAuthManager.COOKIE_NAME), now)
        val payload = JSONObject()
            .put("authenticated", session != null)
            .put("appVersion", appVersion)
        if (session != null) {
            val prefs = JSONObject()
                .put("autoAdvanceOnCorrect", quizPreferences.autoNextOnCorrect.value)
                .put("autoAdvanceDelayMs", quizPreferences.autoNextDelayMs.value)
                .put("eyeCarePaperMode", quizPreferences.eyeCarePaperMode.value)
                .put("masteryThreshold", quizPreferences.masteryThreshold.value ?: JSONObject.NULL)
                .put("skipMasteredInPractice", quizPreferences.skipMasteredInPractice.value)
                .put("shufflePracticeOptions", quizPreferences.shufflePracticeOptions.value)
            payload.put("sessionScope", session.sessionScope)
            payload.put("preferences", prefs)
        }
        return HttpResponse.json(
            status = 200,
            reason = "OK",
            json = payload.toString(),
            extraHeaders = mapOf("Cache-Control" to "no-store"),
        )
    }

    private fun handleLogout(request: HttpRequest): HttpResponse {
        if (!authManager.isSameOrigin(request)) {
            return HttpResponse.error(403, "Forbidden", "FORBIDDEN_ORIGIN", "拒绝跨源请求")
        }
        val token = request.cookie(LanAuthManager.COOKIE_NAME)
        if (token != null) {
            removeSessionLabelMaps(token)
        }
        authManager.revokeSession(token)
        onSessionChanged()
        return HttpResponse.json(
            status = 200,
            reason = "OK",
            json = JSONObject().put("ok", true).toString(),
            extraHeaders = mapOf(
                "Set-Cookie" to authManager.clearSessionCookieHeader(),
                "Cache-Control" to "no-store",
            ),
        )
    }

    private suspend fun handleProtectedApi(
        method: String,
        path: String,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val token = request.cookie(LanAuthManager.COOKIE_NAME)
        val session = authManager.authenticate(token, now)
        if (session == null) {
            if (token != null) removeSessionLabelMaps(token)
            return HttpResponse.error(401, "Unauthorized", "UNAUTHORIZED", "请先配对登录")
        }
        if (method != "GET" && !authManager.isSameOrigin(request)) {
            return HttpResponse.error(403, "Forbidden", "FORBIDDEN_ORIGIN", "拒绝跨源请求")
        }

        val expectedScope = request.header("X-Linti-Session-Scope")
        if (expectedScope != null && expectedScope != session.sessionScope) {
            return HttpResponse.error(401, "Unauthorized", "SESSION_CHANGED", "配对已变更，请重新连接")
        }

        return when {
            path == "/api/summary" ->
                if (method == "GET") handleGetSummary(now) else methodNotAllowed()

            path == "/api/stats" ->
                if (method == "GET") handleGetStats(request, now) else methodNotAllowed()

            path == "/api/banks" ->
                if (method == "GET") handleGetBanks() else methodNotAllowed()

            path == "/api/questions/browse" ->
                if (method == "GET") handleBrowseQuestions(request) else methodNotAllowed()

            path == "/api/wrong" ->
                if (method == "GET") handleGetWrong(request) else methodNotAllowed()

            path == "/api/wrong/batch-resolve" ->
                if (method == "POST") handleBatchResolveWrong(request, now) else methodNotAllowed()

            path == "/api/collections" ->
                if (method == "GET") handleGetCollections(request) else methodNotAllowed()

            path == "/api/mastered/batch-restore" ->
                if (method == "POST") handleBatchRestoreMastered(request) else methodNotAllowed()

            path == "/api/practice/questions" ->
                if (method == "GET") handleGetPracticeQuestions(request, session.token) else methodNotAllowed()

            path == "/api/practice/session" ->
                if (method == "POST") handleCreatePracticeSession(request, session.token) else methodNotAllowed()

            path == "/api/practice/submit" ->
                if (method == "POST") handleSubmitAnswer(request, session, now) else methodNotAllowed()

            path == "/api/exam/setup" ->
                if (method == "GET") examHandlers.handleGetExamSetup(request, now) else methodNotAllowed()

            path == "/api/exam/drafts" ->
                if (method == "GET") examHandlers.handleGetExamDrafts(now) else methodNotAllowed()

            path == "/api/exam/draft" ->
                if (method == "GET") examHandlers.handleGetExamDraft(request, now) else methodNotAllowed()

            path == "/api/exam/start" ->
                if (method == "POST") examHandlers.handleStartExam(request, now) else methodNotAllowed()

            path == "/api/exam/history" -> when (method) {
                "GET" -> examHandlers.handleGetExamHistory()
                "DELETE" -> examHandlers.handleClearExamHistory()
                else -> methodNotAllowed()
            }

            path == "/api/flashcards/due" ->
                if (method == "GET") handleGetDueFlashcards(request) else methodNotAllowed()

            path == "/api/papers" ->
                if (method == "GET") handleGetPapers(request) else methodNotAllowed()

            path == "/api/events" ->
                if (method == "GET") handleEvents(request) else methodNotAllowed()

            path.startsWith("/api/images/") ->
                if (method == "GET") handleGetImage(path.removePrefix("/api/images/"), request.rawPath, request)
                else methodNotAllowed()

            else -> dispatchParametricApi(method, path, request, now)
        }
    }

    private suspend fun dispatchParametricApi(
        method: String,
        path: String,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        BANK_META_REGEX.matchEntire(path)?.let { match ->
            if (method != "GET") return methodNotAllowed()
            val bankId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题库 ID")
            return handleGetBankMeta(bankId)
        }

        BANK_SEQUENCE_POS_REGEX.matchEntire(path)?.let { match ->
            if (method != "PUT") return methodNotAllowed()
            val bankId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题库 ID")
            return handleSaveSequencePosition(bankId, request, now)
        }

        QUESTION_FAVORITE_REGEX.matchEntire(path)?.let { match ->
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return when (method) {
                "POST" -> handleToggleFavorite(questionId, now)
                "PUT" -> handleSetFavorite(questionId, request, now)
                else -> methodNotAllowed()
            }
        }

        QUESTION_NOTE_REGEX.matchEntire(path)?.let { match ->
            if (method != "PUT") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleSaveNote(questionId, request, now)
        }

        QUESTION_MASTERED_REGEX.matchEntire(path)?.let { match ->
            if (method != "PUT") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleSetMastered(questionId, request, now)
        }

        QUESTION_REVIEW_REGEX.matchEntire(path)?.let { match ->
            if (method != "PUT") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleSetQuestionReview(questionId, request, now)
        }

        WRONG_RESOLVE_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleResolveWrong(questionId, now)
        }

        QUESTION_HIGHLIGHTS_REGEX.matchEntire(path)?.let { match ->
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return when (method) {
                "POST" -> handleAddHighlight(questionId, request, now)
                "PUT" -> handleReplaceHighlights(questionId, request, now)
                "DELETE" -> handleClearHighlights(questionId)
                else -> methodNotAllowed()
            }
        }

        QUESTION_MISTAKE_REASON_REGEX.matchEntire(path)?.let { match ->
            if (method != "PUT") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleSetMistakeReason(questionId, request)
        }

        QUESTION_AI_EXPLANATION_REGEX.matchEntire(path)?.let { match ->
            if (method != "GET") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleGetAiExplanation(questionId)
        }

        QUESTION_AI_GENERATE_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleGenerateAiExplanation(questionId)
        }

        QUESTION_AI_FOLLOWUP_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleAiFollowUp(questionId, request)
        }

        EXAM_DRAFT_SUBMIT_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            return examHandlers.handleSubmitExam(match.groupValues[1], request, now)
        }

        EXAM_DRAFT_REGEX.matchEntire(path)?.let { match ->
            val draftId = match.groupValues[1]
            return when (method) {
                "PUT" -> examHandlers.handleSaveExamDraft(draftId, request, now)
                "DELETE" -> examHandlers.handleDiscardExamDraft(draftId)
                else -> methodNotAllowed()
            }
        }

        EXAM_HISTORY_PAPER_REGEX.matchEntire(path)?.let { match ->
            if (method != "GET") return methodNotAllowed()
            val sessionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的会话 ID")
            return examHandlers.handleGetExamPaperReview(sessionId)
        }

        EXAM_HISTORY_DETAIL_REGEX.matchEntire(path)?.let { match ->
            val sessionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的会话 ID")
            return when (method) {
                "GET" -> examHandlers.handleGetExamHistoryDetail(sessionId)
                "DELETE" -> examHandlers.handleDeleteExamHistory(sessionId)
                else -> methodNotAllowed()
            }
        }

        FLASHCARD_REVIEW_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleReviewFlashcard(questionId, request)
        }

        return HttpResponse.error(404, "Not Found", "NOT_FOUND", "接口不存在")
    }

    private suspend fun handleGetSummary(now: Long): HttpResponse {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val aggregate = repository.studyAggregate(todayStart = todayStart, zone = zone, today = today)
        val pendingWrong = repository.getPendingWrongRows().size
        val dailyGoal = quizPreferences.dailyStudyGoal.value
        val payload = JSONObject()
            .put("todayAnswered", aggregate.todayAnswered)
            .put("dailyGoal", dailyGoal ?: JSONObject.NULL)
            .put("streakDays", aggregate.streakDays)
            .put("totalAnswered", aggregate.totalAnswered)
            .put("accuracy", if (aggregate.totalAnswered == 0) JSONObject.NULL else aggregate.accuracy)
            .put("pendingWrong", pendingWrong)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleGetStats(request: HttpRequest, now: Long): HttpResponse {
        val rawBankId = request.queryParams["bankId"]
        val bankId = parseOptionalBankId(rawBankId)
            ?: if (!rawBankId.isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val stats = repository.studyStatsData(bankId = bankId, today = today, zone = zone)
        val agg = stats.aggregate
        val aggGraded = (agg.totalAnswered - agg.viewedCount).coerceAtLeast(0)

        val trendArray = JSONArray()
        stats.trend14Days.forEach { point ->
            val graded = (point.answeredCount - point.viewedCount).coerceAtLeast(0)
            trendArray.put(
                JSONObject()
                    .put("date", point.date.toString())
                    .put("answeredCount", point.answeredCount)
                    .put("correctCount", point.correctCount)
                    .put("viewedCount", point.viewedCount)
                    .put("accuracy", if (graded == 0) JSONObject.NULL else point.accuracy),
            )
        }

        val typeArray = JSONArray()
        stats.typeStats.forEach { item ->
            val graded = (item.answeredCount - item.viewedCount).coerceAtLeast(0)
            typeArray.put(
                JSONObject()
                    .put("type", item.type.name)
                    .put("answeredCount", item.answeredCount)
                    .put("correctCount", item.correctCount)
                    .put("viewedCount", item.viewedCount)
                    .put("questionCount", item.questionCount)
                    .put("accuracy", if (graded == 0) JSONObject.NULL else item.accuracy),
            )
        }

        val weakTagArray = JSONArray()
        stats.weakTags.forEach { tag ->
            val graded = tag.correctCount + tag.wrongCount
            weakTagArray.put(
                JSONObject()
                    .put("tag", tag.tag)
                    .put("answeredCount", tag.answeredCount)
                    .put("correctCount", tag.correctCount)
                    .put("wrongCount", tag.wrongCount)
                    .put("viewedCount", tag.viewedCount)
                    .put("questionCount", tag.questionCount)
                    .put("accuracy", if (graded == 0) JSONObject.NULL else tag.accuracy),
            )
        }

        val weakChapterArray = JSONArray()
        stats.weakChapters.forEach { chapter ->
            weakChapterArray.put(
                JSONObject()
                    .put("chapterId", chapter.chapterId)
                    .put("name", chapter.name)
                    .put("accuracy", chapter.accuracy)
                    .put("answered", chapter.answered)
                    .put("total", chapter.total)
                    .put("weakScore", chapter.weakScore)
                    .put("attemptCount", chapter.attemptCount),
            )
        }

        val payload = JSONObject()
            .put("bankId", bankId ?: JSONObject.NULL)
            .put(
                "aggregate",
                JSONObject()
                    .put("totalAnswered", agg.totalAnswered)
                    .put("todayAnswered", agg.todayAnswered)
                    .put("totalCorrect", agg.totalCorrect)
                    .put("viewedCount", agg.viewedCount)
                    .put("streakDays", agg.streakDays)
                    .put("sessionCount", agg.sessionCount)
                    .put("accuracy", if (aggGraded == 0) JSONObject.NULL else agg.accuracy),
            )
            .put("pendingWrong", stats.pendingWrong)
            .put("totalQuestions", stats.totalQuestions)
            .put("trend14Days", trendArray)
            .put("typeStats", typeArray)
            .put("weakTags", weakTagArray)
            .put("weakChapters", weakChapterArray)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleBrowseQuestions(request: HttpRequest): HttpResponse {
        val bankId = parseOptionalBankId(request.queryParams["bankId"])
            ?: if (!request.queryParams["bankId"].isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val filter = request.queryParams["filter"]?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { "all" } ?: "all"
        if (filter !in SUPPORTED_BROWSE_FILTERS) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的筛选条件: $filter")
        }

        val rawType = request.queryParams["type"]?.trim()?.takeIf { it.isNotEmpty() }
        val typeFilter = if (rawType != null) {
            val upper = rawType.uppercase(Locale.ROOT)
            QuestionDisplayType.entries.firstOrNull { it.name == upper }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知题型: $rawType")
        } else {
            null
        }

        val rawChapterId = request.queryParams["chapterId"]?.trim()?.takeIf { it.isNotEmpty() }
        val chapterIdParam = if (rawChapterId != null) {
            rawChapterId.toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "chapterId 参数无效")
        } else {
            null
        }

        val pagination = parsePagination(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "分页参数无效")
        val (page, pageSize) = pagination
        val tokens = tokenizeQuery(request.queryParams["q"])

        val allQuestions = if (bankId == null) repository.getAllQuestions() else repository.getQuestions(bankId)
        val noteByQuestion = repository.noteQuestions.first().associate { it.questionId to it.content }
        val favoriteIds = if (bankId == null) repository.getAllFavoriteIds() else repository.getFavoriteIdsForBank(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val wrongByQuestion = repository.getWrongRows()
            .let { rows -> if (bankId == null) rows else rows.filter { it.wrongItem.bankId == bankId } }
            .associateBy { it.wrongItem.questionId }
        val answeredIds = if (filter == "unanswered") {
            computeAnsweredQuestionIds(bankId)
        } else {
            emptySet()
        }

        val filtered = allQuestions.filter { question ->
            val matchesType = typeFilter == null || question.displayType == typeFilter
            val matchesChapter = chapterIdParam == null ||
                question.chapterId == chapterIdParam.takeIf { it != UNCATEGORIZED_CHAPTER_ID }
            val matchesState = when (filter) {
                "all" -> true
                "unanswered" -> question.id !in answeredIds
                "wrong" -> wrongByQuestion[question.id]?.wrongItem?.pendingReview == true
                "favorite" -> question.id in favoriteIds
                "mastered" -> question.id in masteredIds
                "needs_review" -> question.needsReview
                else -> true
            }
            matchesType && matchesChapter && matchesState &&
                matchesKeywords(question, noteByQuestion[question.id], tokens)
        }

        val total = filtered.size
        val matchedIds = filtered.map { it.id }
        val pageItems = slicePage(filtered, page, pageSize)
        val itemsArray = buildRichQuestionArray(
            questions = pageItems,
            favoriteIds = favoriteIds,
            masteredIds = masteredIds,
            wrongByQuestion = wrongByQuestion,
            noteByQuestion = noteByQuestion,
        )

        val payload = JSONObject()
            .put("items", itemsArray)
            .put("total", total)
            .put("page", page)
            .put("pageSize", pageSize)
            .put("matchedIds", encodeLongArray(matchedIds))
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleGetWrong(request: HttpRequest): HttpResponse {
        val bankId = parseOptionalBankId(request.queryParams["bankId"])
            ?: if (!request.queryParams["bankId"].isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val sort = request.queryParams["sort"]?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { "recent" } ?: "recent"
        if (sort != "recent" && sort != "frequency") {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的排序方式: $sort")
        }

        val rawReason = request.queryParams["reason"]?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() && it != "ALL" }
        val filterUnmarked = rawReason == "UNMARKED"
        val reasonFilter = if (rawReason != null && !filterUnmarked) {
            MistakeReason.entries.firstOrNull { it.name == rawReason }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知错因: $rawReason")
        } else {
            null
        }

        val rawType = request.queryParams["type"]?.trim()?.takeIf { it.isNotEmpty() }
        val typeFilter = if (rawType != null) {
            val upper = rawType.uppercase(Locale.ROOT)
            QuestionDisplayType.entries.firstOrNull { it.name == upper }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知题型: $rawType")
        } else {
            null
        }

        val rawOffset = request.queryParams["offset"]?.trim()?.takeIf { it.isNotEmpty() }
        val offset = if (rawOffset != null) {
            rawOffset.toIntOrNull()?.takeIf { it >= 0 }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "offset 参数无效")
        } else {
            null
        }
        val rawLimit = request.queryParams["limit"]?.trim()?.takeIf { it.isNotEmpty() }
        val limit = if (rawLimit != null) {
            rawLimit.toIntOrNull()?.takeIf { it in 1..MAX_WRONG_LIMIT }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "limit 参数无效")
        } else {
            null
        }

        val tokens = tokenizeQuery(request.queryParams["q"])
        val wrongRows = repository.getPendingWrongRows(bankId = bankId)
        val questionsById = repository.getQuestionsByIds(wrongRows.map { it.wrongItem.questionId })
            .associateBy { it.id }
        val noteByQuestion = repository.noteQuestions.first().associate { it.questionId to it.content }

        val filteredRows = wrongRows
            .filter { row ->
                val reason = row.wrongItem.mistakeReason
                val matchesReason = when {
                    filterUnmarked -> reason == null
                    reasonFilter != null -> reason == reasonFilter
                    else -> true
                }
                val question = questionsById[row.wrongItem.questionId] ?: return@filter false
                val matchesType = typeFilter == null || question.displayType == typeFilter
                matchesReason && matchesType && matchesKeywords(question, noteByQuestion[question.id], tokens)
            }
            .sortedWith(
                if (sort == "frequency") {
                    compareByDescending<WrongQuestionItem> { it.wrongItem.wrongCount }
                        .thenByDescending { it.wrongItem.lastWrongAt }
                        .thenByDescending { it.wrongItem.questionId }
                } else {
                    compareByDescending<WrongQuestionItem> { it.wrongItem.lastWrongAt }
                        .thenByDescending { it.wrongItem.wrongCount }
                        .thenByDescending { it.wrongItem.questionId }
                },
            )

        val matchedIds = filteredRows.map { it.wrongItem.questionId }
        val effectiveOffset = offset ?: 0
        val pageRows = if (offset != null || limit != null) {
            val from = effectiveOffset.coerceAtMost(filteredRows.size)
            val to = if (limit != null) (from + limit).coerceAtMost(filteredRows.size) else filteredRows.size
            filteredRows.subList(from, to)
        } else {
            filteredRows
        }
        val pageIds = pageRows.map { it.wrongItem.questionId }

        val bankNameById = repository.getBanks().associate { it.id to it.name }
        val chapterNameById = repository.getAllChapters().associate { it.id to it.name }
        val favoriteIds = if (bankId == null) repository.getAllFavoriteIds() else repository.getFavoriteIdsForBank(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val recentHistoryMap = repository.recentHistoryFor(pageIds, RECENT_HISTORY_LIMIT)
        val highlightsByQuestion = repository.getQuestionHighlightsByIds(pageIds)
        val aiExplainedIds = repository.getAiExplainedQuestionIds(pageIds)

        val itemsArray = JSONArray()
        pageRows.forEach { row ->
            val question = questionsById.getValue(row.wrongItem.questionId)
            val highlights = highlightsByQuestion[question.id].orEmpty()
            val hasAi = question.id in aiExplainedIds
            itemsArray.put(
                JSONObject()
                    .put("id", question.id)
                    .put("bankId", question.bankId)
                    .put("bankName", bankNameById[question.bankId] ?: row.bankName)
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("displayType", question.displayType.name)
                    .put("stem", question.stem)
                    .put("options", encodeOptions(question.options))
                    .put("answer", question.answer)
                    .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
                    .put("explanation", question.explanation)
                    .put("tags", question.tags ?: JSONObject.NULL)
                    .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
                    .put("chapterId", question.chapterId ?: JSONObject.NULL)
                    .put("chapterName", question.chapterId?.let { chapterNameById[it] } ?: JSONObject.NULL)
                    .put("images", encodeImages(question.images))
                    .put("group", encodeGroup(question))
                    .put("wrongCount", row.wrongItem.wrongCount)
                    .put("mistakeReason", row.wrongItem.mistakeReason?.name ?: JSONObject.NULL)
                    .put("lastWrongAt", row.wrongItem.lastWrongAt)
                    .put("isFavorite", question.id in favoriteIds)
                    .put("isMastered", question.id in masteredIds)
                    .put("note", noteByQuestion[question.id] ?: JSONObject.NULL)
                    .put("recentHistory", encodeBooleanHistory(recentHistoryMap[question.id].orEmpty()))
                    .put("highlights", encodeHighlights(highlights))
                    .put("hasAiExplanation", hasAi),
            )
        }

        val payload = JSONObject()
            .put("items", itemsArray)
            .put("total", filteredRows.size)
            .put("offset", effectiveOffset)
            .put("limit", limit ?: JSONObject.NULL)
            .put("matchedIds", encodeLongArray(matchedIds))
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleBatchResolveWrong(request: HttpRequest, now: Long): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val questionIds = parseRequiredQuestionIdArray(body, "questionIds", MAX_PRACTICE_IDS)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "questionIds 必须为不超过 $MAX_PRACTICE_IDS 个正整数的数组")

        var resolvedCount = 0
        questionIds.distinct().forEach { questionId ->
            withQuestionLock(questionId) {
                val previous = repository.markWrongCorrectedWithPrevious(questionId, now)
                if (previous != null && previous.pendingReview) {
                    resolvedCount++
                }
            }
        }
        return noStoreOkJson(JSONObject().put("resolvedCount", resolvedCount).toString())
    }

    private suspend fun handleGetCollections(request: HttpRequest): HttpResponse {
        val tab = request.queryParams["tab"]?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { "favorite" } ?: "favorite"
        if (tab !in SUPPORTED_COLLECTION_TABS) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的收藏标签: $tab")
        }
        val bankId = parseOptionalBankId(request.queryParams["bankId"])
            ?: if (!request.queryParams["bankId"].isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val pagination = parsePagination(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "分页参数无效")
        val (page, pageSize) = pagination
        val tokens = tokenizeQuery(request.queryParams["q"])

        val noteByQuestion = repository.noteQuestions.first().associate { it.questionId to it.content }
        val favoriteIds = if (bankId == null) repository.getAllFavoriteIds() else repository.getFavoriteIdsForBank(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val wrongByQuestion = repository.getWrongRows()
            .let { rows -> if (bankId == null) rows else rows.filter { it.wrongItem.bankId == bankId } }
            .associateBy { it.wrongItem.questionId }

        val orderedQuestions = when (tab) {
            "favorite" -> {
                val ids = repository.favoriteQuestions.first()
                    .asSequence()
                    .filter { bankId == null || it.bankId == bankId }
                    .map { it.questionId }
                    .toList()
                repository.getQuestionsByIds(ids)
            }
            "note" -> {
                val ids = repository.noteQuestions.first()
                    .asSequence()
                    .filter { bankId == null || it.bankId == bankId }
                    .map { it.questionId }
                    .toList()
                repository.getQuestionsByIds(ids)
            }
            "mastered" -> {
                val ids = masteredIds.sortedDescending()
                repository.getQuestionsByIds(ids)
                    .filter { bankId == null || it.bankId == bankId }
            }
            else -> emptyList()
        }.filter { question -> matchesKeywords(question, noteByQuestion[question.id], tokens) }

        val total = orderedQuestions.size
        val matchedIds = orderedQuestions.map { it.id }
        val pageItems = slicePage(orderedQuestions, page, pageSize)
        val itemsArray = buildRichQuestionArray(
            questions = pageItems,
            favoriteIds = favoriteIds,
            masteredIds = masteredIds,
            wrongByQuestion = wrongByQuestion,
            noteByQuestion = noteByQuestion,
        )

        val payload = JSONObject()
            .put("tab", tab)
            .put("items", itemsArray)
            .put("total", total)
            .put("page", page)
            .put("pageSize", pageSize)
            .put("matchedIds", encodeLongArray(matchedIds))
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleBatchRestoreMastered(request: HttpRequest): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val questionIds = parseRequiredQuestionIdArray(body, "questionIds", MAX_PRACTICE_IDS)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "questionIds 必须为不超过 $MAX_PRACTICE_IDS 个正整数的数组")

        val masteredIds = repository.getMasteredQuestionIds()
        val toRestore = questionIds.distinct().filter { it in masteredIds }
        if (toRestore.isNotEmpty()) {
            repository.restoreMasteredQuestions(toRestore)
        }
        return noStoreOkJson(JSONObject().put("restoredCount", toRestore.size).toString())
    }

    private suspend fun handleGetBanks(): HttpResponse {
        val summaries = repository.bankSummaries.first()
        val masteredByBank = repository.getMasteredCountsByBank()
        val banksArray = JSONArray()
        summaries.forEach { summary ->
            banksArray.put(
                JSONObject()
                    .put("id", summary.id)
                    .put("name", summary.name)
                    .put("totalCount", summary.questionCount)
                    .put("answeredCount", summary.sequenceAnsweredCount)
                    .put("wrongCount", summary.pendingWrongCount)
                    .put("masteredCount", masteredByBank[summary.id] ?: 0)
                    .put("sequenceIndex", summary.sequenceIndex)
                    .put("lastOpenedAt", summary.lastOpenedAt ?: JSONObject.NULL),
            )
        }
        val payload = JSONObject()
            .put("activeBankId", quizPreferences.activeBankId.value ?: JSONObject.NULL)
            .put("banks", banksArray)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleGetBankMeta(bankId: Long): HttpResponse {
        if (repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }
        val questions = repository.getQuestions(bankId)
        val chapters = repository.getChapters(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val favoriteIds = repository.getFavoriteIdsForBank(bankId)
        val wrongCount = repository.getPendingWrongRows(bankId = bankId).size

        val countByChapter = questions.groupingBy { it.chapterId }.eachCount()
        val chaptersArray = JSONArray()
        chapters.forEach { chapter ->
            chaptersArray.put(
                JSONObject()
                    .put("id", chapter.id)
                    .put("name", chapter.name)
                    .put("count", countByChapter[chapter.id] ?: 0),
            )
        }
        val uncategorizedCount = countByChapter[null] ?: 0
        if (uncategorizedCount > 0) {
            chaptersArray.put(
                JSONObject()
                    .put("id", UNCATEGORIZED_CHAPTER_ID)
                    .put("name", "未分类")
                    .put("count", uncategorizedCount),
            )
        }

        val countByDisplayType = questions.groupingBy { it.displayType }.eachCount()
        val typeCounts = JSONObject()
        QuestionDisplayType.entries.forEach { displayType ->
            typeCounts.put(displayType.name, countByDisplayType[displayType] ?: 0)
        }

        val tagCounts = mutableMapOf<String, Int>()
        questions.forEach { question ->
            parseKnowledgeTags(question.knowledgePoint, question.tags).forEach { tag ->
                tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
            }
        }
        val tagsArray = JSONArray()
        tagCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .forEach { (tag, count) ->
                tagsArray.put(JSONObject().put("name", tag).put("count", count))
            }

        val payload = JSONObject()
            .put("bankId", bankId)
            .put("chapters", chaptersArray)
            .put("typeCounts", typeCounts)
            .put("tags", tagsArray)
            .put("wrongCount", wrongCount)
            .put("favoriteCount", questions.count { it.id in favoriteIds })
            .put("masteredCount", questions.count { it.id in masteredIds })
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleGetPracticeQuestions(
        request: HttpRequest,
        sessionToken: String,
    ): HttpResponse {
        val rawQuestionIds = request.queryParams["questionIds"]?.trim()?.takeIf { it.isNotEmpty() }
        val explicitQuestionIds = if (rawQuestionIds != null) {
            parseQueryQuestionIds(rawQuestionIds, MAX_PRACTICE_IDS)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "questionIds 参数无效或超过上限($MAX_PRACTICE_IDS)")
        } else {
            null
        }

        val rawBankId = request.queryParams["bankId"]?.trim()?.takeIf { it.isNotEmpty() }
        val bankId = if (rawBankId != null) {
            rawBankId.toLongOrNull()?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        } else {
            null
        }

        val rawPaperId = request.queryParams["paperId"]?.trim()?.takeIf { it.isNotEmpty() }
        val paperId = if (rawPaperId != null) {
            rawPaperId.toLongOrNull()?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "paperId 参数无效")
        } else {
            null
        }

        val mode = request.queryParams["mode"]?.trim()?.uppercase(Locale.ROOT)?.ifEmpty {
            if (explicitQuestionIds != null || paperId != null) "CUSTOM" else "SEQUENCE"
        } ?: if (explicitQuestionIds != null || paperId != null) "CUSTOM" else "SEQUENCE"

        val skipMastered = request.queryParams["skipMastered"]?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "true", "1" -> true
                "false", "0" -> false
                else -> return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "skipMastered 参数无效")
            }
        } ?: (explicitQuestionIds == null && paperId == null)

        val shuffleOptions = request.queryParams["shuffleOptions"]?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "true", "1" -> true
                "false", "0" -> false
                else -> return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "shuffleOptions 参数无效")
            }
        } ?: quizPreferences.shufflePracticeOptions.value

        val rawChapterId = request.queryParams["chapterId"]?.trim()?.takeIf { it.isNotEmpty() }
        val chapterIdParam = if (rawChapterId != null) {
            rawChapterId.toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "chapterId 参数无效")
        } else {
            null
        }

        val rawTypes = request.queryParams["types"]?.trim()?.takeIf { it.isNotEmpty() }
        val parsedTypes = if (rawTypes != null) {
            parseQuestionTypes(rawTypes.split(","))
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知题型")
        } else {
            null
        }

        val tagParam = request.queryParams["tag"]?.trim()?.takeIf { it.isNotEmpty() }
        val rawCount = request.queryParams["count"]?.trim()?.takeIf { it.isNotEmpty() }
        val countParam = if (rawCount != null) {
            rawCount.toIntOrNull()?.takeIf { it > 0 }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "count 参数无效")
        } else {
            null
        }
        val rawPracticeSessionId = request.queryParams["practiceSessionId"]?.trim()?.takeIf { it.isNotEmpty() }
        val rawShuffleSeed = request.queryParams["shuffleSeed"]?.trim()?.takeIf { it.isNotEmpty() }
        val shuffleSeed = if (rawShuffleSeed != null) {
            rawShuffleSeed.toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "shuffleSeed 参数无效")
        } else {
            null
        }

        return buildPracticeSessionResponse(
            bankId = bankId,
            mode = mode,
            explicitQuestionIds = explicitQuestionIds,
            skipMastered = skipMastered,
            shuffleOptions = shuffleOptions,
            chapterIdParam = chapterIdParam,
            parsedTypes = parsedTypes,
            tagParam = tagParam,
            countParam = countParam,
            sessionToken = sessionToken,
            requestedPracticeSessionId = rawPracticeSessionId,
            requestedShuffleSeed = shuffleSeed,
            paperId = paperId,
        )
    }

    private suspend fun handleCreatePracticeSession(
        request: HttpRequest,
        sessionToken: String,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")

        val explicitQuestionIds = if (body.has("questionIds") && !body.isNull("questionIds")) {
            parseRequiredQuestionIdArray(body, "questionIds", MAX_PRACTICE_IDS)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "questionIds 必须为不超过 $MAX_PRACTICE_IDS 个正整数的数组")
        } else {
            null
        }

        val bankId = if (body.has("bankId") && !body.isNull("bankId")) {
            parseStrictLong(body, "bankId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
        } else {
            null
        }

        val paperId = if (body.has("paperId") && !body.isNull("paperId")) {
            parseStrictLong(body, "paperId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "paperId 参数无效")
        } else {
            null
        }

        val mode = if (body.has("mode") && !body.isNull("mode")) {
            body.optString("mode", "").trim().uppercase(Locale.ROOT)
        } else {
            ""
        }.ifEmpty {
            if (explicitQuestionIds != null || paperId != null) "CUSTOM" else "SEQUENCE"
        }

        val skipMastered = if (body.has("skipMastered") && !body.isNull("skipMastered")) {
            parseStrictBoolean(body, "skipMastered")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "skipMastered 参数无效")
        } else {
            explicitQuestionIds == null && paperId == null
        }

        val shuffleOptions = if (body.has("shuffleOptions") && !body.isNull("shuffleOptions")) {
            parseStrictBoolean(body, "shuffleOptions")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "shuffleOptions 参数无效")
        } else {
            false
        }

        val chapterIdParam = if (body.has("chapterId") && !body.isNull("chapterId")) {
            parseStrictLong(body, "chapterId")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "chapterId 参数无效")
        } else {
            null
        }

        val parsedTypes = if (body.has("types") && !body.isNull("types")) {
            val rawTypes = body.opt("types")
            val tokens = when (rawTypes) {
                is JSONArray -> buildList {
                    for (i in 0 until rawTypes.length()) {
                        val value = rawTypes.optString(i, "")
                        add(value)
                    }
                }
                is String -> rawTypes.split(",")
                else -> return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "types 参数无效")
            }
            parseQuestionTypes(tokens)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知题型")
        } else {
            null
        }

        val tagParam = if (body.has("tag") && !body.isNull("tag")) {
            body.optString("tag", "").trim().takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val countParam = if (body.has("count") && !body.isNull("count")) {
            parseStrictInt(body, "count")?.takeIf { it > 0 }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "count 参数无效")
        } else {
            null
        }

        val rawPracticeSessionId = if (body.has("practiceSessionId") && !body.isNull("practiceSessionId")) {
            (body.opt("practiceSessionId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val shuffleSeed = if (body.has("shuffleSeed") && !body.isNull("shuffleSeed")) {
            when (val raw = body.opt("shuffleSeed")) {
                is Int -> raw.toLong()
                is Long -> raw
                is String -> raw.trim().toLongOrNull()
                else -> null
            } ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "shuffleSeed 参数无效")
        } else {
            null
        }

        return buildPracticeSessionResponse(
            bankId = bankId,
            mode = mode,
            explicitQuestionIds = explicitQuestionIds,
            skipMastered = skipMastered,
            shuffleOptions = shuffleOptions,
            chapterIdParam = chapterIdParam,
            parsedTypes = parsedTypes,
            tagParam = tagParam,
            countParam = countParam,
            sessionToken = sessionToken,
            requestedPracticeSessionId = rawPracticeSessionId,
            requestedShuffleSeed = shuffleSeed,
            paperId = paperId,
        )
    }

    private suspend fun buildPracticeSessionResponse(
        bankId: Long?,
        mode: String,
        explicitQuestionIds: List<Long>?,
        skipMastered: Boolean,
        shuffleOptions: Boolean,
        chapterIdParam: Long?,
        parsedTypes: Set<QuestionDisplayType>?,
        tagParam: String?,
        countParam: Int?,
        sessionToken: String,
        requestedPracticeSessionId: String? = null,
        requestedShuffleSeed: Long? = null,
        paperId: Long? = null,
    ): HttpResponse {
        if (mode !in SUPPORTED_PRACTICE_MODES) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的练习模式: $mode")
        }
        if (explicitQuestionIds == null && paperId == null && bankId == null) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val resolvedPaper = if (paperId != null) {
            val paper = repository.getPastPaper(paperId)
                ?: return HttpResponse.error(404, "Not Found", "PAPER_NOT_FOUND", "真题套卷不存在")
            if (bankId != null && paper.bankId != bankId) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "套卷不属于当前题库")
            }
            paper
        } else {
            null
        }

        val masteredIds = repository.getMasteredQuestionIds()
        val selectedQuestions: List<Question>
        val favoriteIds: Set<Long>
        val wrongPendingIds: Set<Long>
        val notesByQuestion: Map<Long, String>
        val sequenceProgress = if (explicitQuestionIds == null && resolvedPaper == null && bankId != null && mode == "SEQUENCE") {
            repository.getSequenceProgress(bankId)
        } else {
            null
        }
        val roundStartedAt = sequenceProgress?.roundStartedAt ?: 0L
        val lastAttemptByQuestion = if (explicitQuestionIds == null && resolvedPaper == null && bankId != null && mode == "SEQUENCE") {
            repository.getSequenceRoundAttempts(bankId, roundStartedAt)
                .groupBy { it.questionId }
                .mapValues { (_, seeds) ->
                    seeds.maxWith(compareBy({ it.answeredAt }, { it.id }))
                }
        } else {
            emptyMap()
        }

        if (resolvedPaper != null) {
            val loaded = repository.getPastPaperQuestions(resolvedPaper.id)
            selectedQuestions = if (skipMastered) loaded.filterNot { it.id in masteredIds } else loaded
            val selectedIds = selectedQuestions.map { it.id }.toSet()
            favoriteIds = repository.getFavoriteIdsForBank(resolvedPaper.bankId)
            wrongPendingIds = repository.getPendingWrongRows(questionIds = selectedIds)
                .map { it.wrongItem.questionId }
                .toSet()
            notesByQuestion = repository.noteQuestions.first()
                .asSequence()
                .filter { it.questionId in selectedIds }
                .associate { it.questionId to it.content }
        } else if (explicitQuestionIds != null) {
            val loaded = repository.getQuestionsByIds(explicitQuestionIds.distinct())
            selectedQuestions = if (skipMastered) loaded.filterNot { it.id in masteredIds } else loaded
            val selectedIds = selectedQuestions.map { it.id }.toSet()
            favoriteIds = repository.getAllFavoriteIds()
            wrongPendingIds = repository.getPendingWrongRows(questionIds = selectedIds)
                .map { it.wrongItem.questionId }
                .toSet()
            notesByQuestion = repository.noteQuestions.first()
                .asSequence()
                .filter { it.questionId in selectedIds }
                .associate { it.questionId to it.content }
        } else {
            val resolvedBankId = bankId
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
            val allQuestions = repository.getQuestions(resolvedBankId)
            favoriteIds = repository.getFavoriteIdsForBank(resolvedBankId)
            wrongPendingIds = repository.getPendingWrongRows(bankId = resolvedBankId)
                .map { it.wrongItem.questionId }
                .toSet()
            notesByQuestion = repository.noteQuestions.first()
                .asSequence()
                .filter { it.bankId == resolvedBankId }
                .associate { it.questionId to it.content }

            selectedQuestions = when (mode) {
                "SEQUENCE" -> {
                    val filtered = if (skipMastered) allQuestions.filterNot { it.id in masteredIds } else allQuestions
                    GroupSelector.orderPreservingGroups(filtered)
                }
                "CHAPTER" -> {
                    if (chapterIdParam == null) {
                        return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "章节模式缺少 chapterId")
                    }
                    val targetChapterId = chapterIdParam.takeIf { it != UNCATEGORIZED_CHAPTER_ID }
                    val filtered = allQuestions
                        .filter { it.chapterId == targetChapterId }
                        .let { if (skipMastered) it.filterNot { q -> q.id in masteredIds } else it }
                    GroupSelector.orderPreservingGroups(filtered)
                }
                "RANDOM" -> {
                    val filtered = allQuestions
                        .filter { q ->
                            (parsedTypes == null || q.displayType in parsedTypes) &&
                                (chapterIdParam == null || q.chapterId == chapterIdParam.takeIf { it != UNCATEGORIZED_CHAPTER_ID }) &&
                                (tagParam == null || tagParam in parseKnowledgeTags(q.knowledgePoint, q.tags)) &&
                                (!skipMastered || q.id !in masteredIds)
                        }
                    val takeCount = (countParam ?: filtered.size).coerceAtMost(filtered.size)
                    if (takeCount == 0) emptyList() else GroupSelector.drawGroupedQuestions(filtered, takeCount)
                }
                "TOPIC" -> {
                    val displayTypes = parsedTypes ?: QuestionDisplayType.entries.toSet()
                    val chapterFilter = chapterIdParam?.let { setOf(it.takeIf { id -> id != UNCATEGORIZED_CHAPTER_ID }) }
                    val eligible = TopicPractice.eligibleQuestionsByDisplayType(
                        allQuestions = allQuestions,
                        bankIds = setOf(resolvedBankId),
                        displayTypes = displayTypes,
                        chapterIds = chapterFilter,
                        tag = tagParam,
                    ).let { if (skipMastered) it.filterNot { q -> q.id in masteredIds } else it }
                    if (countParam != null) {
                        val takeCount = countParam.coerceAtMost(eligible.size)
                        if (takeCount == 0) emptyList() else GroupSelector.drawGroupedQuestions(eligible, takeCount)
                    } else {
                        GroupSelector.orderPreservingGroups(eligible)
                    }
                }
                "WRONG" -> {
                    val filtered = allQuestions
                        .filter { it.id in wrongPendingIds }
                        .let { if (skipMastered) it.filterNot { q -> q.id in masteredIds } else it }
                    GroupSelector.orderPreservingGroups(filtered)
                }
                "FAVORITE" -> {
                    val filtered = allQuestions
                        .filter { it.id in favoriteIds }
                        .let { if (skipMastered) it.filterNot { q -> q.id in masteredIds } else it }
                    GroupSelector.orderPreservingGroups(filtered)
                }
                "CUSTOM" -> {
                    val filtered = if (skipMastered) allQuestions.filterNot { it.id in masteredIds } else allQuestions
                    GroupSelector.orderPreservingGroups(filtered)
                }
                else -> emptyList()
            }
        }

        val selectedIds = selectedQuestions.map { it.id }
        val recentHistoryMap = repository.recentHistoryFor(selectedIds, RECENT_HISTORY_LIMIT)
        val mistakeReasonMap = repository.mistakeReasonsFor(selectedIds)
        val highlightsByQuestion = repository.getQuestionHighlightsByIds(selectedIds)
        val aiExplainedIds = repository.getAiExplainedQuestionIds(selectedIds)

        val now = clock()
        val practiceSessionId = requestedPracticeSessionId
            ?.takeIf { PRACTICE_SESSION_ID_REGEX.matches(it) }
            ?: UUID.randomUUID().toString()
        val practiceLabelStore = acquirePracticeLabelStore(practiceSessionId, sessionToken, now)
        val legacyLabelStore = if (requestedPracticeSessionId == null) {
            legacySessionLabelMaps.computeIfAbsent(sessionToken) { ConcurrentHashMap() }
        } else {
            null
        }
        val shuffleSeed = if (shuffleOptions) {
            requestedShuffleSeed ?: Random.nextLong()
        } else {
            null
        }
        val groupSiblingsMap = buildGroupSiblingsMap(selectedQuestions)
        val questionsArray = JSONArray()
        selectedQuestions.forEach { question ->
            val quizQuestion = if (shuffleSeed != null) {
                OptionShuffler.shuffleDeterministic(
                    question = question,
                    points = 1.0,
                    seed = shuffleSeed,
                )
            } else {
                OptionShuffler.toQuizQuestion(
                    question = question,
                    points = 1.0,
                    shuffleOptions = false,
                )
            }
            if (quizQuestion.labelMap.isNotEmpty()) {
                practiceLabelStore[question.id] = quizQuestion.labelMap
                legacyLabelStore?.put(question.id, quizQuestion.labelMap)
            } else {
                practiceLabelStore.remove(question.id)
                legacyLabelStore?.remove(question.id)
            }

            val lastSeed = lastAttemptByQuestion[question.id]
            val lastAttemptJson = if (lastSeed != null) {
                val displayAttemptAnswer = if (quizQuestion.labelMap.isNotEmpty()) {
                    OptionShuffler.mapOriginalAnswerToShuffled(lastSeed.answer, quizQuestion.labelMap)
                } else {
                    lastSeed.answer
                }
                JSONObject()
                    .put("answer", displayAttemptAnswer)
                    .put("isCorrect", lastSeed.isCorrect)
            } else {
                JSONObject.NULL
            }

            val highlights = highlightsByQuestion[question.id].orEmpty()
            val hasAiExplanation = question.id in aiExplainedIds

            questionsArray.put(
                encodeQuestionJson(
                    question = question,
                    quizQuestion = quizQuestion,
                    isFavorite = question.id in favoriteIds,
                    isMastered = question.id in masteredIds,
                    isWrongPending = question.id in wrongPendingIds,
                    note = notesByQuestion[question.id],
                    lastAttempt = lastAttemptJson,
                    highlights = highlights,
                    mistakeReason = mistakeReasonMap[question.id],
                    recentHistory = recentHistoryMap[question.id].orEmpty(),
                    hasAiExplanation = hasAiExplanation,
                    groupSiblings = question.groupId?.let { groupSiblingsMap[it] },
                ),
            )
        }

        val startIndex = if (explicitQuestionIds == null && resolvedPaper == null && mode == "SEQUENCE" && selectedQuestions.isNotEmpty()) {
            (sequenceProgress?.currentIndex ?: 0).coerceIn(0, selectedQuestions.lastIndex)
        } else {
            0
        }

        val responseBankId: Any = bankId ?: resolvedPaper?.bankId ?: selectedQuestions.firstOrNull()?.bankId ?: JSONObject.NULL
        val payload = JSONObject()
            .put("bankId", responseBankId)
            .put("mode", mode)
            .put("practiceSessionId", practiceSessionId)
            .put("shuffleSeed", shuffleSeed?.toString() ?: JSONObject.NULL)
            .put("startIndex", startIndex)
            .put("roundStartedAt", if (explicitQuestionIds == null && resolvedPaper == null && mode == "SEQUENCE") roundStartedAt else 0L)
            .put("questions", questionsArray)
        if (resolvedPaper != null) {
            payload.put("paperId", resolvedPaper.id)
            payload.put("paperTitle", resolvedPaper.name)
        }
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleSaveSequencePosition(
        bankId: Long,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        if (repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        if (!body.has("currentIndex")) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 currentIndex")
        }
        val currentIndex = try {
            body.getInt("currentIndex")
        } catch (_: JSONException) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "currentIndex 必须为整数")
        }
        if (currentIndex < 0) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "currentIndex 不能为负数")
        }
        val clientUpdatedAt = if (body.has("updatedAt") && !body.isNull("updatedAt")) {
            parseStrictLong(body, "updatedAt")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "updatedAt 参数无效")
        } else {
            null
        }
        val existing = repository.getSequenceProgress(bankId)
        if (clientUpdatedAt != null && existing != null && clientUpdatedAt < existing.lastOpenedAt) {
            return noStoreOkJson(
                JSONObject()
                    .put("ok", true)
                    .put("skippedStale", true)
                    .put("currentIndex", existing.currentIndex)
                    .put("lastOpenedAt", existing.lastOpenedAt)
                    .toString(),
            )
        }
        val effectiveNow = if (clientUpdatedAt != null && clientUpdatedAt > now) clientUpdatedAt else now
        repository.saveSequencePosition(bankId, currentIndex, effectiveNow)
        return noStoreOkJson(
            JSONObject()
                .put("ok", true)
                .put("skippedStale", false)
                .put("currentIndex", currentIndex)
                .put("lastOpenedAt", effectiveNow)
                .toString(),
        )
    }

    private suspend fun handleSubmitAnswer(
        request: HttpRequest,
        session: LanClientSession,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        if (body.has("sessionScope") && body.opt("sessionScope") != session.sessionScope) {
            return HttpResponse.error(401, "Unauthorized", "SESSION_CHANGED", "配对已变更，旧答案未提交")
        }
        val sessionToken = session.token
        val questionId = body.optLong("questionId", 0L).takeIf { it > 0L }
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 questionId")
        val question = repository.getQuestion(questionId)
            ?: return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        val bankId = body.optLong("bankId", question.bankId).takeIf { it > 0L } ?: question.bankId
        val rawMode = body.optString("mode", "SEQUENCE").trim().uppercase(Locale.ROOT)
        val practiceMode = mapPracticeMode(rawMode)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的练习模式: $rawMode")

        val submissionId = body.optString("submissionId", "").trim().ifEmpty { UUID.randomUUID().toString() }
        val rawAnswer = if (body.has("answer") && !body.isNull("answer")) body.optString("answer", "") else ""
        val currentIndex = if (body.has("currentIndex") && !body.isNull("currentIndex")) {
            body.optInt("currentIndex", 0).coerceAtLeast(0)
        } else {
            null
        }
        val roundStartedAt = if (body.has("roundStartedAt") && !body.isNull("roundStartedAt")) {
            body.optLong("roundStartedAt", 0L).coerceAtLeast(0L)
        } else {
            0L
        }
        val answerViewed = body.optBoolean("answerViewed", false)
        val practiceSessionId = if (body.has("practiceSessionId") && !body.isNull("practiceSessionId")) {
            (body.opt("practiceSessionId") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }

        val labelMap = lookupLabelMap(sessionToken, practiceSessionId, questionId, now)
        val canMapLabels = labelMap.isNotEmpty() &&
            (question.type == QuestionType.SINGLE || question.type == QuestionType.MULTI)
        val answerForGrading = if (canMapLabels) {
            mapShuffledAnswerToOriginal(rawAnswer, labelMap)
        } else {
            rawAnswer
        }

        val quizQuestion = OptionShuffler.toQuizQuestion(question = question, points = 1.0, shuffleOptions = false)
        val grade = Grader.gradeQuestion(
            question = quizQuestion,
            answer = answerForGrading,
            multiSelectRule = MultiSelectRule.LESS_NO_SCORE,
        )
        if (grade.outcome == QuestionOutcome.UNANSWERED) {
            return HttpResponse.error(400, "Bad Request", "INVALID_ANSWER", "答案不能为空或格式无效")
        }

        val isCorrect = grade.outcome == QuestionOutcome.CORRECT
        val storedAnswer = AnswerNormalizer.normalizeForStorage(question.type, answerForGrading)
            .ifEmpty { answerForGrading }

        withQuestionLock(question.id) {
            repository.commitPracticeAnswer(
                PracticeCommit(
                    bankId = bankId,
                    mode = practiceMode,
                    questionId = question.id,
                    questionBankId = question.bankId,
                    answer = storedAnswer,
                    isCorrect = isCorrect,
                    currentIndex = currentIndex,
                    answeredAt = now,
                    roundStartedAt = roundStartedAt,
                    answerViewed = answerViewed,
                    submissionId = submissionId,
                ),
            )
        }

        val isWrongPending = repository.getPendingWrongRows(questionId = question.id).isNotEmpty()
        val sequenceAnsweredCount = repository.getSequenceProgress(bankId)?.answeredCount ?: 0
        val displayCorrectAnswer = if (canMapLabels) {
            OptionShuffler.mapOriginalAnswerToShuffled(question.answer, labelMap)
        } else {
            question.answer
        }

        val payload = JSONObject()
            .put("isCorrect", isCorrect)
            .put("correctAnswer", displayCorrectAnswer)
            .put("explanation", question.explanation)
            .put("isWrongPending", isWrongPending)
            .put("sequenceAnsweredCount", sequenceAnsweredCount)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleToggleFavorite(questionId: Long, now: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val isFavorite = withQuestionLock(questionId) {
            repository.toggleFavorite(questionId, now)
        }
        return noStoreOkJson(JSONObject().put("isFavorite", isFavorite).toString())
    }

    private suspend fun handleSetFavorite(
        questionId: Long,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val desired = parseStrictBoolean(body, "favorite")
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 favorite 字段")
        val actual = withQuestionLock(questionId) {
            val current = repository.isFavorite(questionId)
            if (current != desired) {
                repository.toggleFavorite(questionId, now)
            } else {
                current
            }
        }
        return noStoreOkJson(JSONObject().put("isFavorite", actual).toString())
    }

    private suspend fun handleSaveNote(questionId: Long, request: HttpRequest, now: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val content = if (body.has("content") && !body.isNull("content")) body.optString("content", "") else ""
        repository.saveNote(questionId, content, now)
        return noStoreOkJson(
            JSONObject()
                .put("ok", true)
                .put("note", content.trim())
                .toString(),
        )
    }

    private suspend fun handleSetMastered(questionId: Long, request: HttpRequest, now: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        if (!body.has("mastered")) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 mastered 字段")
        }
        val mastered = body.optBoolean("mastered", false)
        if (mastered) {
            repository.markQuestionMastered(questionId, now)
        } else {
            repository.unmarkQuestionMastered(questionId)
        }
        return noStoreOkJson(JSONObject().put("isMastered", mastered).toString())
    }

    private suspend fun handleSetQuestionReview(
        questionId: Long,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        if (!body.has("needsReview") || body.isNull("needsReview")) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 needsReview 字段")
        }
        val needsReview = body.opt("needsReview") as? Boolean
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "needsReview 必须为布尔值")
        val rawReason = if (body.has("reason") && !body.isNull("reason")) {
            (body.opt("reason") as? String)?.trim()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "reason 参数无效")
        } else {
            null
        }
        if (rawReason != null && rawReason.length > 200) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "复核备注过长（最多 200 字）")
        }

        val updated = withQuestionLock(questionId) {
            val question = repository.getQuestion(questionId) ?: return@withQuestionLock null
            val nextReasons = if (needsReview) {
                listOf(rawReason?.takeIf { it.isNotEmpty() } ?: "局域网端标记待复核")
            } else {
                emptyList()
            }
            val nextQuestion = question.copy(
                needsReview = needsReview,
                reviewReasons = nextReasons,
                updatedAt = now,
            )
            repository.saveQuestion(nextQuestion)
            nextQuestion
        } ?: return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")

        val reasonsArray = JSONArray()
        updated.reviewReasons.forEach { reasonsArray.put(it) }
        return noStoreOkJson(
            JSONObject()
                .put("id", updated.id)
                .put("needsReview", updated.needsReview)
                .put("reviewReasons", reasonsArray)
                .toString(),
        )
    }

    private suspend fun handleResolveWrong(questionId: Long, now: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        withQuestionLock(questionId) {
            repository.markWrongCorrectedWithPrevious(questionId, now)
        }
        return noStoreOkJson(JSONObject().put("resolved", true).toString())
    }

    private suspend fun handleAddHighlight(
        questionId: Long,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val start = parseStrictInt(body, "start")
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "start 必须为整数")
        val end = parseStrictInt(body, "end")
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "end 必须为整数")
        val color = if (!body.has("color") || body.isNull("color")) {
            HighlightColor.YELLOW
        } else {
            val rawColor = (body.opt("color") as? String)?.trim()?.uppercase(Locale.ROOT)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "color 参数无效")
            HighlightColor.entries.firstOrNull { it.name == rawColor }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的高亮颜色: $rawColor")
        }
        val result = withQuestionLock(questionId) {
            val question = repository.getQuestion(questionId) ?: return@withQuestionLock null to false
            if (start < 0 || start >= end || end > question.stem.length) {
                return@withQuestionLock emptyList<HighlightSpan>() to true
            }
            repository.addQuestionHighlight(
                questionId = questionId,
                stemLength = question.stem.length,
                start = start,
                end = end,
                color = color,
                now = now,
            ) to false
        }
        val (updated, outOfBounds) = result
        if (updated == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        if (outOfBounds) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "高亮区间超出题干范围")
        }
        return noStoreOkJson(JSONObject().put("highlights", encodeHighlights(updated)).toString())
    }

    private suspend fun handleReplaceHighlights(
        questionId: Long,
        request: HttpRequest,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val rawArray = body.optJSONArray("highlights")
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "highlights 必须为数组")
        if (rawArray.length() > MAX_HIGHLIGHTS) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "高亮数量超过上限 ($MAX_HIGHLIGHTS)")
        }

        val parsed = mutableListOf<HighlightSpan>()
        for (i in 0 until rawArray.length()) {
            val item = rawArray.optJSONObject(i)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "高亮项必须为对象")
            val start = parseStrictInt(item, "start")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "start 必须为整数")
            val end = parseStrictInt(item, "end")
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "end 必须为整数")
            if (start < 0 || start >= end) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "高亮区间无效")
            }
            val color = if (!item.has("color") || item.isNull("color")) {
                HighlightColor.YELLOW
            } else {
                val rawColor = (item.opt("color") as? String)?.trim()?.uppercase(Locale.ROOT)
                    ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "color 参数无效")
                HighlightColor.entries.firstOrNull { it.name == rawColor }
                    ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的高亮颜色: $rawColor")
            }
            parsed += HighlightSpan(start, end, color)
        }

        val saved = withQuestionLock(questionId) {
            val question = repository.getQuestion(questionId) ?: return@withQuestionLock null
            if (parsed.any { it.end > question.stem.length }) {
                return@withQuestionLock emptyList<HighlightSpan>() to true
            }
            val normalized = HighlightSpans.trimToLength(parsed, question.stem.length)
            if (normalized.isEmpty()) {
                repository.clearQuestionHighlights(questionId)
            } else {
                repository.saveQuestionHighlights(questionId, normalized, now)
            }
            normalized to false
        } ?: return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")

        val (highlights, outOfBounds) = saved
        if (outOfBounds) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "高亮区间超出题干范围")
        }
        return noStoreOkJson(JSONObject().put("highlights", encodeHighlights(highlights)).toString())
    }

    private suspend fun handleClearHighlights(questionId: Long): HttpResponse {
        val exists = withQuestionLock(questionId) {
            if (repository.getQuestion(questionId) == null) return@withQuestionLock false
            repository.clearQuestionHighlights(questionId)
            true
        }
        if (!exists) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        return noStoreOkJson(JSONObject().put("highlights", JSONArray()).toString())
    }

    private suspend fun handleSetMistakeReason(
        questionId: Long,
        request: HttpRequest,
    ): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        if (!body.has("reason")) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少 reason 字段")
        }
        val reason = if (body.isNull("reason")) {
            null
        } else {
            val raw = (body.opt("reason") as? String)?.trim()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "reason 参数无效")
            if (raw.isEmpty()) {
                null
            } else {
                val upper = raw.uppercase(Locale.ROOT)
                MistakeReason.entries.firstOrNull { it.name == upper }
                    ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知错因: $raw")
            }
        }
        withQuestionLock(questionId) {
            repository.setMistakeReason(questionId, reason)
        }
        return noStoreOkJson(
            JSONObject().put("mistakeReason", reason?.name ?: JSONObject.NULL).toString(),
        )
    }

    private suspend fun handleGetAiExplanation(questionId: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val repo = aiExplanationRepository
        if (repo == null) {
            return noStoreOkJson(
                JSONObject()
                    .put("configured", false)
                    .put("configError", AiExplanationError.NOT_CONFIGURED.message)
                    .put("configErrorCode", AiExplanationError.NOT_CONFIGURED.name)
                    .put("cached", JSONObject.NULL)
                    .toString(),
            )
        }
        val configError = repo.configurationError()
        val cached = repo.observe(questionId).first()
        return noStoreOkJson(
            JSONObject()
                .put("configured", configError == null)
                .put("configError", configError?.message ?: JSONObject.NULL)
                .put("configErrorCode", configError?.name ?: JSONObject.NULL)
                .put("cached", encodeAiRecord(cached))
                .toString(),
        )
    }

    private suspend fun handleGenerateAiExplanation(questionId: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val repo = aiExplanationRepository
            ?: return aiErrorResponse(AiExplanationError.NOT_CONFIGURED)
        repo.configurationError()?.let { return aiErrorResponse(it) }
        try {
            repo.generate(questionId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiExplanationException) {
            return aiErrorResponse(e.reason)
        } catch (_: Exception) {
            return aiErrorResponse(AiExplanationError.SERVER)
        }
        val cached = repo.observe(questionId).first()
        return noStoreOkJson(
            JSONObject()
                .put("configured", true)
                .put("configError", JSONObject.NULL)
                .put("configErrorCode", JSONObject.NULL)
                .put("cached", encodeAiRecord(cached))
                .toString(),
        )
    }

    private suspend fun handleAiFollowUp(questionId: Long, request: HttpRequest): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")

        val preset = if (!body.has("preset") || body.isNull("preset")) {
            null
        } else {
            val rawPreset = (body.opt("preset") as? String)?.trim()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "preset 参数无效")
            if (rawPreset.isEmpty()) {
                null
            } else {
                val upper = rawPreset.uppercase(Locale.ROOT)
                AiFollowUpPreset.entries.firstOrNull { it.name == upper }
                    ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知追问预设: $rawPreset")
            }
        }

        val rawPrompt = if (body.has("prompt") && !body.isNull("prompt")) {
            (body.opt("prompt") as? String)?.trim().orEmpty()
        } else {
            ""
        }
        val userQuestion = preset?.prompt ?: rawPrompt
        if (userQuestion.isEmpty()) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "请输入追问内容或选择预设")
        }

        val historyTurns = if (!body.has("history") || body.isNull("history")) {
            emptyList()
        } else {
            parseFollowUpHistory(body.optJSONArray("history"))
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "history 参数无效")
        }

        val repo = aiExplanationRepository
            ?: return aiErrorResponse(AiExplanationError.NOT_CONFIGURED)
        repo.configurationError()?.let { return aiErrorResponse(it) }

        val providedBase = if (body.has("baseExplanation") && !body.isNull("baseExplanation")) {
            (body.opt("baseExplanation") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
        val resolvedBase = providedBase ?: repo.observe(questionId).first()?.explanation?.content

        val result = try {
            repo.askFollowUp(
                questionId = questionId,
                baseExplanation = resolvedBase,
                history = historyTurns,
                userQuestion = userQuestion,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiExplanationException) {
            return aiErrorResponse(e.reason)
        } catch (_: Exception) {
            return aiErrorResponse(AiExplanationError.SERVER)
        }

        return result.fold(
            onSuccess = { reply -> noStoreOkJson(JSONObject().put("reply", reply).toString()) },
            onFailure = { throwable ->
                val error = (throwable as? AiExplanationException)?.reason ?: AiExplanationError.SERVER
                aiErrorResponse(error)
            },
        )
    }

    private fun handleEvents(request: HttpRequest): HttpResponse {
        val rawSince = request.queryParams["sinceRev"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: request.header("last-event-id")?.trim()?.takeIf { it.isNotEmpty() }
        val sinceRev = rawSince?.toLongOrNull()
        val initialRev = repository.syncRevision.value
        val isStale = sinceRev != null && sinceRev < initialRev

        return HttpResponse.sse { output ->
            val writeMutex = Mutex()
            suspend fun sendFrame(frame: String) {
                val bytes = frame.toByteArray(Charsets.UTF_8)
                writeMutex.withLock {
                    output.write(bytes)
                    output.flush()
                }
            }

            val initJson = JSONObject()
                .put("rev", initialRev)
                .put("topic", "init")
                .put("stale", isStale)
                .toString()
            sendFrame("retry: 3000\nevent: sync\nid: $initialRev\ndata: $initJson\n\n")

            coroutineScope {
                val pingJob = launch {
                    sendEventHeartbeats(LanWebDiagnostics.screenOff) {
                        sendFrame(": ping\n\n")
                    }
                }
                try {
                    repository.lanSyncEvents.collect { topic ->
                        val rev = repository.syncRevision.value
                        val payload = JSONObject()
                            .put("rev", rev)
                            .put("topic", topic)
                            .toString()
                        sendFrame("event: sync\nid: $rev\ndata: $payload\n\n")
                    }
                } finally {
                    pingJob.cancel()
                }
            }
        }
    }

    private fun handleGetImage(fileName: String, rawPath: String, request: HttpRequest): HttpResponse {
        if (containsUnsafePathTokens(rawPath) || !QuestionImageStore.FILE_NAME.matches(fileName)) {
            return HttpResponse.error(400, "Bad Request", "INVALID_IMAGE_NAME", "图片文件名非法")
        }
        val etag = "\"$fileName\""
        val cacheHeaders = mapOf(
            "Cache-Control" to "private, max-age=31536000, immutable",
            "ETag" to etag,
        )
        if (etagMatches(request.header("if-none-match"), etag)) {
            return HttpResponse.notModified(cacheHeaders)
        }
        val imageFile = imageStore.file(QuestionImage(fileName, 0, 0))
        val rootCanonical = imageStore.directory.canonicalFile
        val fileCanonical = imageFile.canonicalFile
        if (!fileCanonical.isFile || fileCanonical.parentFile != rootCanonical) {
            return HttpResponse.error(404, "Not Found", "IMAGE_NOT_FOUND", "图片不存在")
        }
        val contentType = if (fileName.endsWith(".png")) "image/png" else "image/jpeg"
        return HttpResponse.bytes(
            status = 200,
            reason = "OK",
            bytes = fileCanonical.readBytes(),
            contentType = contentType,
            extraHeaders = cacheHeaders,
        )
    }

    private fun handleStaticAsset(path: String, rawPath: String, request: HttpRequest): HttpResponse {
        if (containsUnsafePathTokens(rawPath) || containsUnsafePathTokens(path)) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val relative = if (path == "/" || path.isEmpty()) "index.html" else path.removePrefix("/")
        if (relative.isEmpty() || relative.startsWith("/") || relative.contains("//")) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val segments = relative.split("/")
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it.startsWith(".") }) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val extension = relative.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        val contentType = STATIC_CONTENT_TYPES[extension]
            ?: return HttpResponse.text(404, "Not Found", "资源不存在")

        val asset = staticAssetCache[relative] ?: run {
            val rawBytes = assetProvider(relative)
                ?: return HttpResponse.text(404, "Not Found", "资源不存在")
            val etag = computeShortEtag(rawBytes)
            val gzipBytes = if (extension in COMPRESSIBLE_EXTENSIONS && rawBytes.size >= GZIP_MIN_BYTES) {
                compressGzip(rawBytes)?.takeIf { it.size < rawBytes.size }
            } else {
                null
            }
            CachedStaticAsset(
                bytes = rawBytes,
                gzipBytes = gzipBytes,
                etag = etag,
                contentType = contentType,
            ).also { staticAssetCache[relative] = it }
        }

        val commonHeaders = linkedMapOf(
            "Cache-Control" to "no-cache",
            "ETag" to asset.etag,
            "Vary" to "Accept-Encoding",
        )
        if (etagMatches(request.header("if-none-match"), asset.etag)) {
            return HttpResponse.notModified(commonHeaders)
        }

        val acceptsGzip = request.header("accept-encoding")?.lowercase(Locale.ROOT)?.contains("gzip") == true
        val payloadBytes = if (acceptsGzip && asset.gzipBytes != null) {
            commonHeaders["Content-Encoding"] = "gzip"
            asset.gzipBytes
        } else {
            asset.bytes
        }

        return HttpResponse.bytes(
            status = 200,
            reason = "OK",
            bytes = payloadBytes,
            contentType = asset.contentType,
            extraHeaders = commonHeaders,
        )
    }

    private fun computeShortEtag(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(18)
        sb.append('"')
        for (i in 0 until 8) {
            val v = digest[i].toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        sb.append('"')
        return sb.toString()
    }

    private fun etagMatches(ifNoneMatch: String?, currentEtag: String): Boolean {
        val header = ifNoneMatch?.trim().orEmpty()
        if (header.isEmpty()) return false
        if (header == "*") return true
        val normalizedCurrent = currentEtag.removePrefix("W/").trim()
        return header.split(',').any { candidate ->
            candidate.trim().removePrefix("W/").trim() == normalizedCurrent
        }
    }

    private fun compressGzip(raw: ByteArray): ByteArray? = try {
        val out = ByteArrayOutputStream(raw.size / 2)
        GZIPOutputStream(out).use { it.write(raw) }
        out.toByteArray()
    } catch (_: Exception) {
        null
    }

    private suspend fun buildRichQuestionArray(
        questions: List<Question>,
        favoriteIds: Set<Long>,
        masteredIds: Set<Long>,
        wrongByQuestion: Map<Long, WrongQuestionItem>,
        noteByQuestion: Map<Long, String>,
    ): JSONArray {
        val array = JSONArray()
        if (questions.isEmpty()) return array
        val bankNameById = repository.getBanks().associate { it.id to it.name }
        val chapterNameById = repository.getAllChapters().associate { it.id to it.name }
        val ids = questions.map { it.id }
        val recentHistoryMap = repository.recentHistoryFor(ids, RECENT_HISTORY_LIMIT)
        val highlightsByQuestion = repository.getQuestionHighlightsByIds(ids)
        val aiExplainedIds = repository.getAiExplainedQuestionIds(ids)

        questions.forEach { question ->
            val wrongState = wrongByQuestion[question.id]?.wrongItem
            val highlights = highlightsByQuestion[question.id].orEmpty()
            val hasAi = question.id in aiExplainedIds
            array.put(
                JSONObject()
                    .put("id", question.id)
                    .put("bankId", question.bankId)
                    .put("bankName", bankNameById[question.bankId].orEmpty())
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("displayType", question.displayType.name)
                    .put("stem", question.stem)
                    .put("options", encodeOptions(question.options))
                    .put("answer", question.answer)
                    .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
                    .put("explanation", question.explanation)
                    .put("tags", question.tags ?: JSONObject.NULL)
                    .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
                    .put("chapterId", question.chapterId ?: JSONObject.NULL)
                    .put("chapterName", question.chapterId?.let { chapterNameById[it] } ?: JSONObject.NULL)
                    .put("needsReview", question.needsReview)
                    .put("images", encodeImages(question.images))
                    .put("group", encodeGroup(question))
                    .put("isFavorite", question.id in favoriteIds)
                    .put("isMastered", question.id in masteredIds)
                    .put("isWrongPending", wrongState?.pendingReview == true)
                    .put("wrongCount", wrongState?.wrongCount ?: 0)
                    .put("mistakeReason", wrongState?.mistakeReason?.name ?: JSONObject.NULL)
                    .put("note", noteByQuestion[question.id] ?: JSONObject.NULL)
                    .put("recentHistory", encodeBooleanHistory(recentHistoryMap[question.id].orEmpty()))
                    .put("highlights", encodeHighlights(highlights))
                    .put("hasAiExplanation", hasAi),
            )
        }
        return array
    }

    private suspend fun computeAnsweredQuestionIds(bankId: Long?): Set<Long> {
        val attempts = repository.getAttemptStatRecords()
        val sessions = repository.getLegacySessionRecords()
        if (bankId != null) {
            return StudyStatsCalculator.answeredQuestionIds(attempts, sessions, bankId)
        }
        val backfilledIds = attempts.mapNotNull { it.sessionId }.toSet()
        val answered = mutableSetOf<Long>()
        attempts.forEach { answered += it.questionId }
        sessions.asSequence()
            .filter { it.status == "COMPLETED" && it.id !in backfilledIds }
            .flatMap { it.answeredQuestionIds.asSequence() }
            .forEach { answered += it }
        return answered
    }

    private suspend fun <T> withQuestionLock(questionId: Long, block: suspend () -> T): T {
        val idx = (questionId.hashCode() and Int.MAX_VALUE) % LOCK_STRIPE_COUNT
        return questionLockStripes[idx].withLock { block() }
    }

    private fun acquirePracticeLabelStore(
        practiceSessionId: String,
        sessionToken: String,
        now: Long,
    ): ConcurrentHashMap<Long, Map<String, String>> = synchronized(labelMapLock) {
        prunePracticeLabelMapsLocked(now)
        val existing = practiceSessionLabelMaps[practiceSessionId]
        if (existing != null && existing.sessionToken == sessionToken) {
            existing.lastAccessAt = now
            // Move to tail for LRU order
            practiceSessionLabelMaps.remove(practiceSessionId)
            practiceSessionLabelMaps[practiceSessionId] = existing
            return existing.labelMapByQuestion
        }
        val entry = PracticeLabelEntry(
            sessionToken = sessionToken,
            labelMapByQuestion = ConcurrentHashMap(),
            lastAccessAt = now,
        )
        practiceSessionLabelMaps[practiceSessionId] = entry
        while (practiceSessionLabelMaps.size > MAX_PRACTICE_SESSIONS) {
            val oldest = practiceSessionLabelMaps.keys.firstOrNull() ?: break
            practiceSessionLabelMaps.remove(oldest)
        }
        return entry.labelMapByQuestion
    }

    private fun lookupLabelMap(
        sessionToken: String,
        practiceSessionId: String?,
        questionId: Long,
        now: Long,
    ): Map<String, String> {
        if (practiceSessionId != null) {
            val entry = synchronized(labelMapLock) {
                prunePracticeLabelMapsLocked(now)
                val found = practiceSessionLabelMaps[practiceSessionId]
                if (found != null && found.sessionToken == sessionToken) {
                    found.lastAccessAt = now
                    practiceSessionLabelMaps.remove(practiceSessionId)
                    practiceSessionLabelMaps[practiceSessionId] = found
                    found
                } else {
                    null
                }
            }
            return entry?.labelMapByQuestion?.get(questionId).orEmpty()
        }
        return legacySessionLabelMaps[sessionToken]?.get(questionId).orEmpty()
    }

    private fun removeSessionLabelMaps(sessionToken: String) {
        legacySessionLabelMaps.remove(sessionToken)
        synchronized(labelMapLock) {
            val iterator = practiceSessionLabelMaps.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.sessionToken == sessionToken) {
                    iterator.remove()
                }
            }
        }
    }

    private fun prunePracticeLabelMapsLocked(now: Long) {
        val iterator = practiceSessionLabelMaps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (now - entry.lastAccessAt > PRACTICE_SESSION_TTL_MS) {
                iterator.remove()
            }
        }
    }

    private data class GroupSiblingEntry(
        val questionId: Long,
        val index: Int,
        val order: Int,
    )

    private fun buildGroupSiblingsMap(questions: List<Question>): Map<Long, List<GroupSiblingEntry>> {
        val grouped = mutableMapOf<Long, MutableList<GroupSiblingEntry>>()
        questions.forEachIndexed { index, question ->
            val groupId = question.groupId ?: return@forEachIndexed
            grouped.getOrPut(groupId) { mutableListOf() }
                .add(GroupSiblingEntry(questionId = question.id, index = index, order = question.groupOrder))
        }
        return grouped.mapValues { (_, list) ->
            list.sortedWith(compareBy<GroupSiblingEntry> { it.order }.thenBy { it.index })
        }
    }

    private fun encodeQuestionJson(
        question: Question,
        quizQuestion: QuizQuestion,
        isFavorite: Boolean,
        isMastered: Boolean,
        isWrongPending: Boolean,
        note: String?,
        lastAttempt: Any,
        highlights: List<HighlightSpan>,
        mistakeReason: MistakeReason?,
        recentHistory: List<Boolean>,
        hasAiExplanation: Boolean,
        groupSiblings: List<GroupSiblingEntry>? = null,
    ): JSONObject {
        val stateJson = JSONObject()
            .put("isFavorite", isFavorite)
            .put("isMastered", isMastered)
            .put("isWrongPending", isWrongPending)
            .put("note", note ?: JSONObject.NULL)
            .put("lastAttempt", lastAttempt)

        return JSONObject()
            .put("id", question.id)
            .put("bankId", question.bankId)
            .put("sourceNumber", question.sourceNumber)
            .put("type", question.type.name)
            .put("displayType", question.displayType.name)
            .put("stem", question.stem)
            .put("options", encodeOptions(quizQuestion.options))
            .put("answer", quizQuestion.correctAnswer)
            .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
            .put("explanation", question.explanation)
            .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
            .put("tags", question.tags ?: JSONObject.NULL)
            .put("chapterId", question.chapterId ?: JSONObject.NULL)
            .put("images", encodeImages(question.images))
            .put("group", encodeGroup(question, groupSiblings, quizQuestion.sharedOptions))
            .put("highlights", encodeHighlights(highlights))
            .put("mistakeReason", mistakeReason?.name ?: JSONObject.NULL)
            .put("recentHistory", encodeBooleanHistory(recentHistory))
            .put("hasAiExplanation", hasAiExplanation)
            .put("state", stateJson)
    }

    private fun encodeAcceptedAnswers(acceptedAnswers: List<List<String>>): JSONArray {
        val acceptedArray = JSONArray()
        acceptedAnswers.forEach { alternatives ->
            val altArray = JSONArray()
            alternatives.forEach { altArray.put(it) }
            acceptedArray.put(altArray)
        }
        return acceptedArray
    }

    private fun encodeImages(images: List<QuestionImage>): JSONArray {
        val imagesArray = JSONArray()
        images.forEach { image ->
            imagesArray.put(
                JSONObject()
                    .put("fileName", image.fileName)
                    .put("url", "/api/images/${image.fileName}")
                    .put("width", image.width)
                    .put("height", image.height),
            )
        }
        return imagesArray
    }

    private fun encodeGroup(
        question: Question,
        siblings: List<GroupSiblingEntry>? = null,
        sharedOptionsOverride: List<QuestionOption>? = null,
    ): Any = if (question.groupId != null) {
        val resolvedSiblings = siblings?.takeIf { it.isNotEmpty() }
            ?: listOf(GroupSiblingEntry(questionId = question.id, index = 0, order = question.groupOrder))
        val siblingArray = JSONArray()
        resolvedSiblings.forEach { entry ->
            siblingArray.put(
                JSONObject()
                    .put("questionId", entry.questionId)
                    .put("index", entry.index)
                    .put("order", entry.order),
            )
        }
        val effectiveSharedOptions = sharedOptionsOverride ?: question.sharedOptions
        JSONObject()
            .put("groupId", question.groupId)
            .put("groupOrder", question.groupOrder)
            .put("groupType", question.groupType?.name ?: "SHARED_STEM")
            .put("sharedStem", question.sharedStem.orEmpty())
            .put("sharedOptions", encodeOptions(effectiveSharedOptions))
            .put("totalInGroup", resolvedSiblings.size)
            .put("siblingIndices", siblingArray)
    } else {
        JSONObject.NULL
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

    private fun encodeLongArray(ids: List<Long>): JSONArray {
        val array = JSONArray()
        ids.forEach { array.put(it) }
        return array
    }

    private fun encodeAiRecord(record: AiExplanationRecord?): Any {
        if (record == null) return JSONObject.NULL
        val entity = record.explanation
        return JSONObject()
            .put("content", entity.content)
            .put("model", entity.model)
            .put("provider", entity.provider)
            .put("updatedAt", entity.createdAt)
            .put("stale", record.stale)
    }

    private fun aiErrorResponse(error: AiExplanationError): HttpResponse {
        val (status, reason) = when (error) {
            AiExplanationError.NOT_CONFIGURED,
            AiExplanationError.INVALID_CONFIGURATION,
            AiExplanationError.HTTPS_REQUIRED,
            -> 412 to "Precondition Failed"
            AiExplanationError.QUESTION_MISSING -> 404 to "Not Found"
            AiExplanationError.TIMEOUT -> 504 to "Gateway Timeout"
            AiExplanationError.UNAUTHORIZED,
            AiExplanationError.NETWORK,
            AiExplanationError.RESPONSE,
            AiExplanationError.SERVER,
            -> 502 to "Bad Gateway"
        }
        return HttpResponse.error(status, reason, error.name, error.message)
    }

    private fun parseFollowUpHistory(array: JSONArray?): List<AiFollowUpTurn>? {
        if (array == null || array.length() > MAX_FOLLOWUP_HISTORY) return null
        val turns = ArrayList<AiFollowUpTurn>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: return null
            val rawRole = (item.opt("role") as? String)?.trim()?.uppercase(Locale.ROOT) ?: return null
            val role = AiFollowUpRole.entries.firstOrNull { it.name == rawRole } ?: return null
            val content = (item.opt("content") as? String)?.trim() ?: return null
            if (content.isNotEmpty()) {
                turns += AiFollowUpTurn(role = role, content = content)
            }
        }
        return turns
    }

    private fun parseOptionalBankId(raw: String?): Long? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.toLongOrNull()?.takeIf { it > 0L }

    private fun parsePagination(request: HttpRequest): Pair<Int, Int>? {
        val rawPage = request.queryParams["page"]?.trim()?.takeIf { it.isNotEmpty() }
        val page = if (rawPage != null) {
            rawPage.toIntOrNull()?.takeIf { it >= 1 } ?: return null
        } else {
            1
        }
        val rawPageSize = request.queryParams["pageSize"]?.trim()?.takeIf { it.isNotEmpty() }
        val pageSize = if (rawPageSize != null) {
            rawPageSize.toIntOrNull()?.takeIf { it >= 1 }?.coerceAtMost(MAX_PAGE_SIZE) ?: return null
        } else {
            DEFAULT_PAGE_SIZE
        }
        return page to pageSize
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

    private fun parseStrictBoolean(body: JSONObject, key: String): Boolean? {
        if (!body.has(key) || body.isNull(key)) return null
        return body.opt(key) as? Boolean
    }

    private fun parseRequiredQuestionIdArray(
        body: JSONObject,
        key: String,
        maxCount: Int,
    ): List<Long>? {
        if (!body.has(key) || body.isNull(key)) return null
        val array = body.optJSONArray(key) ?: return null
        if (array.length() > maxCount) return null
        val ids = ArrayList<Long>(array.length())
        for (i in 0 until array.length()) {
            val raw = array.opt(i) ?: return null
            val id = when (raw) {
                is Int -> raw.toLong()
                is Long -> raw
                else -> return null
            }
            if (id <= 0L) return null
            ids += id
        }
        return ids
    }

    private fun parseQueryQuestionIds(raw: String, maxCount: Int): List<Long>? {
        val parts = raw.split(',')
        if (parts.size > maxCount) return null
        val ids = ArrayList<Long>(parts.size)
        for (part in parts) {
            val token = part.trim()
            if (token.isEmpty()) return null
            val id = token.toLongOrNull()?.takeIf { it > 0L } ?: return null
            ids += id
        }
        return ids.ifEmpty { null }
    }

    private fun parseQuestionTypes(tokens: List<String>): Set<QuestionDisplayType>? {
        val result = mutableSetOf<QuestionDisplayType>()
        for (token in tokens) {
            val name = token.trim().uppercase(Locale.ROOT)
            if (name.isEmpty()) continue
            val type = QuestionDisplayType.entries.firstOrNull { it.name == name } ?: return null
            result += type
        }
        return result.ifEmpty { null }
    }

    private fun tokenizeQuery(rawQuery: String?): List<String> =
        rawQuery?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.split(WHITESPACE_REGEX)
            ?.map { it.lowercase(Locale.ROOT) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    private fun matchesKeywords(question: Question, note: String?, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return true
        val haystack = buildString {
            append(question.sourceNumber).append('\n')
            append(question.stem).append('\n')
            question.sharedStem?.let { append(it).append('\n') }
            question.options.forEach { append(it.text).append('\n') }
            question.sharedOptions.forEach { append(it.text).append('\n') }
            append(question.answer).append('\n')
            append(question.explanation).append('\n')
            question.knowledgePoint?.let { append(it).append('\n') }
            question.tags?.let { append(it).append('\n') }
            note?.let { append(it).append('\n') }
        }.lowercase(Locale.ROOT)
        return tokens.all { it in haystack }
    }

    private fun <T> slicePage(items: List<T>, page: Int, pageSize: Int): List<T> {
        val from = (page - 1).toLong() * pageSize.toLong()
        if (from >= items.size.toLong()) return emptyList()
        val start = from.toInt()
        val end = (start + pageSize).coerceAtMost(items.size)
        return items.subList(start, end)
    }

    private fun encodeOptions(options: List<QuestionOption>): JSONArray {
        val array = JSONArray()
        options.forEach { option ->
            array.put(
                JSONObject()
                    .put("label", option.label)
                    .put("text", option.text),
            )
        }
        return array
    }

    private fun mapShuffledAnswerToOriginal(
        shuffledAnswer: String,
        labelMap: Map<String, String>,
    ): String {
        val letters = AnswerNormalizer.lettersIn(shuffledAnswer)
        if (letters.isEmpty()) return shuffledAnswer
        return letters
            .map { labelMap[it]?.uppercase(Locale.ROOT) ?: it }
            .sorted()
            .joinToString("")
    }

    private fun mapPracticeMode(rawMode: String): PracticeMode? = when (rawMode) {
        "SEQUENCE" -> PracticeMode.SEQUENCE
        "RANDOM", "CHAPTER", "TOPIC", "CUSTOM" -> PracticeMode.TOPIC
        "WRONG" -> PracticeMode.WRONG
        "FAVORITE" -> PracticeMode.FAVORITE
        "RECITE" -> PracticeMode.RECITE
        else -> null
    }

    private fun parseJsonObject(request: HttpRequest): JSONObject? {
        val text = request.bodyText().trim()
        if (text.isEmpty()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (_: JSONException) {
            null
        }
    }

    private fun containsUnsafePathTokens(path: String): Boolean {
        val lower = path.lowercase(Locale.ROOT)
        return lower.contains("..") ||
            lower.contains('\\') ||
            lower.contains('\u0000') ||
            lower.contains("%2e") ||
            lower.contains("%5c") ||
            lower.contains("%2f") ||
            lower.contains("%00")
    }

    private fun noStoreOkJson(json: String): HttpResponse = HttpResponse.json(
        status = 200,
        reason = "OK",
        json = json,
        extraHeaders = mapOf("Cache-Control" to "no-store"),
    )

    private suspend fun handleGetDueFlashcards(request: HttpRequest): HttpResponse {
        val rawBankId = request.queryParams["bankId"]
        val bankId = parseOptionalBankId(rawBankId)
            ?: if (!rawBankId.isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val rawTailIds = request.queryParams["tailIds"]?.trim()?.takeIf { it.isNotEmpty() }
        val tailIds = if (rawTailIds != null) {
            parseQueryQuestionIds(rawTailIds, MAX_PRACTICE_IDS)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "tailIds 参数无效")
        } else {
            emptyList()
        }

        val snapshot = repository.flashcardSnapshot(bankId)
        val dailyNewLimit = quizPreferences.dailyNewCards.value
        val zone = ZoneId.systemDefault()
        val quizClock = QuizClock { clock() }
        val queue = FlashcardSchedule.queue(
            questions = snapshot.questions,
            reviews = snapshot.reviews,
            dailyNewLimit = dailyNewLimit,
            clock = quizClock,
            zone = zone,
            sessionTail = tailIds,
        )
        val reviewByQuestionId: Map<Long, FlashcardReview> = snapshot.reviews.associateBy { it.questionId }
        val bankNameById = repository.getBanks().associate { it.id to it.name }

        val itemsArray = JSONArray()
        queue.questions.forEach { question ->
            val review = reviewByQuestionId[question.id]
            val step = review?.step ?: 0
            itemsArray.put(
                JSONObject()
                    .put("id", question.id)
                    .put("bankId", question.bankId)
                    .put("bankName", bankNameById[question.bankId] ?: "")
                    .put("sourceNumber", question.sourceNumber)
                    .put("type", question.type.name)
                    .put("displayType", question.displayType.name)
                    .put("stem", question.stem)
                    .put("options", encodeOptions(question.options))
                    .put("answer", question.answer)
                    .put("acceptedAnswers", encodeAcceptedAnswers(question.acceptedAnswers))
                    .put("explanation", question.explanation)
                    .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
                    .put("tags", question.tags ?: JSONObject.NULL)
                    .put("chapterId", question.chapterId ?: JSONObject.NULL)
                    .put("images", encodeImages(question.images))
                    .put("group", encodeGroup(question))
                    .put("step", step)
                    .put("dueAt", review?.dueAt ?: JSONObject.NULL)
                    .put("lastReviewedAt", review?.lastReviewedAt ?: JSONObject.NULL)
                    .put("reviewCount", review?.reviewCount ?: 0)
                    .put("lapseCount", review?.lapseCount ?: 0)
                    .put("isNew", review == null)
                    .put("intervals", encodeFlashcardIntervals(step)),
            )
        }

        val payload = JSONObject()
            .put("bankId", bankId ?: JSONObject.NULL)
            .put("dueCount", queue.questions.size)
            .put("totalQuestions", snapshot.questions.size)
            .put("reviewedCount", snapshot.questions.count { it.id in reviewByQuestionId })
            .put("introducedToday", queue.introducedToday)
            .put("dailyNewLimit", dailyNewLimit ?: JSONObject.NULL)
            .put("nextDueAt", queue.nextDueAt ?: JSONObject.NULL)
            .put("items", itemsArray)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleReviewFlashcard(
        questionId: Long,
        request: HttpRequest,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
        val rawRating = (body.opt("rating") as? String)?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val mappedRating = parseFlashcardRating(rawRating)
            ?: return HttpResponse.error(
                400,
                "Bad Request",
                "INVALID_PARAM",
                "rating 必须为 AGAIN/HARD/GOOD/EASY 或 FORGOT/FUZZY/REMEMBERED",
            )
        val bankId = if (body.has("bankId") && !body.isNull("bankId")) {
            parseStrictLong(body, "bankId")?.takeIf { it > 0L }
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
        } else {
            null
        }
        if (bankId != null && repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        val tailIds = if (body.has("tailIds") && !body.isNull("tailIds")) {
            parseRequiredQuestionIdArray(body, "tailIds", MAX_PRACTICE_IDS)
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "tailIds 参数无效")
        } else {
            emptyList()
        }

        val zone = ZoneId.systemDefault()
        val quizClock = QuizClock { clock() }
        val result = try {
            repository.reviewFlashcardWithUndo(
                questionId = questionId,
                rating = mappedRating,
                clock = quizClock,
                zone = zone,
                bankId = bankId,
            )
        } catch (_: IllegalArgumentException) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }

        val dailyNewLimit = quizPreferences.dailyNewCards.value
        val effectiveTail = if (mappedRating == FlashcardRating.FORGOT) {
            tailIds.filter { it != questionId } + questionId
        } else {
            tailIds.filter { it != questionId }
        }
        val queue = FlashcardSchedule.queue(
            questions = result.snapshot.questions,
            reviews = result.snapshot.reviews,
            dailyNewLimit = dailyNewLimit,
            clock = quizClock,
            zone = zone,
            sessionTail = effectiveTail,
        )
        val updatedReview = result.snapshot.reviews.firstOrNull { it.questionId == questionId }
        val reviewJson = if (updatedReview != null) {
            JSONObject()
                .put("step", updatedReview.step)
                .put("dueAt", updatedReview.dueAt)
                .put("lastReviewedAt", updatedReview.lastReviewedAt)
                .put("reviewCount", updatedReview.reviewCount)
                .put("lapseCount", updatedReview.lapseCount)
        } else {
            JSONObject.NULL
        }
        val queueJson = JSONObject()
            .put("bankId", bankId ?: JSONObject.NULL)
            .put("dueCount", queue.questions.size)
            .put("totalQuestions", result.snapshot.questions.size)
            .put("introducedToday", queue.introducedToday)
            .put("dailyNewLimit", dailyNewLimit ?: JSONObject.NULL)
            .put("nextDueAt", queue.nextDueAt ?: JSONObject.NULL)
        val payload = JSONObject()
            .put("ok", true)
            .put("questionId", questionId)
            .put("rating", rawRating)
            .put("mappedRating", mappedRating.name)
            .put("review", reviewJson)
            .put("queue", queueJson)
        return noStoreOkJson(payload.toString())
    }

    private suspend fun handleGetPapers(request: HttpRequest): HttpResponse {
        val rawBankId = request.queryParams["bankId"]
        val bankId = parseOptionalBankId(rawBankId)
            ?: if (!rawBankId.isNullOrBlank()) {
                return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "bankId 参数无效")
            } else {
                null
            }
        val allBanks = repository.getBanks()
        val targetBanks = if (bankId != null) {
            val matched = allBanks.firstOrNull { it.id == bankId }
                ?: return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
            listOf(matched)
        } else {
            allBanks
        }
        val bankNameById = targetBanks.associate { it.id to it.name }
        val papers = targetBanks
            .flatMap { bank -> repository.getPastPapers(bank.id) }
            .sortedWith(compareByDescending<PastPaper> { it.year }.thenBy { it.name }.thenBy { it.id })

        val papersArray = JSONArray()
        papers.forEach { paper ->
            papersArray.put(
                JSONObject()
                    .put("id", paper.id)
                    .put("bankId", paper.bankId)
                    .put("bankName", bankNameById[paper.bankId] ?: "")
                    .put("year", paper.year)
                    .put("title", paper.name)
                    .put("name", paper.name)
                    .put("source", paper.source.name)
                    .put("sourceLabel", paper.source.label)
                    .put("sourceNote", paper.sourceNote ?: JSONObject.NULL)
                    .put("questionCount", paper.questionCount)
                    .put("createdAt", paper.createdAt)
                    .put("updatedAt", paper.updatedAt),
            )
        }

        val payload = JSONObject()
            .put("bankId", bankId ?: JSONObject.NULL)
            .put("total", papers.size)
            .put("papers", papersArray)
        return noStoreOkJson(payload.toString())
    }

    private fun parseFlashcardRating(raw: String): FlashcardRating? = when (raw.trim().uppercase(Locale.ROOT)) {
        "AGAIN", "FORGOT" -> FlashcardRating.FORGOT
        "HARD", "FUZZY" -> FlashcardRating.FUZZY
        "GOOD", "EASY", "REMEMBERED" -> FlashcardRating.REMEMBERED
        else -> null
    }

    private fun encodeFlashcardIntervals(step: Int): JSONObject {
        val fuzzyLabel = "${FlashcardSchedule.fuzzyDays(step)} 天后"
        val rememberedLabel = "${FlashcardSchedule.rememberedDays(step)} 天后"
        return JSONObject()
            .put("AGAIN", "10 分钟后")
            .put("HARD", fuzzyLabel)
            .put("GOOD", rememberedLabel)
            .put("EASY", rememberedLabel)
    }

    private fun methodNotAllowed(): HttpResponse =
        HttpResponse.error(405, "Method Not Allowed", "METHOD_NOT_ALLOWED", "不支持的请求方法")

    private companion object {
        const val UNCATEGORIZED_CHAPTER_ID = -1L
        const val LOCK_STRIPE_COUNT = 64
        const val DEFAULT_PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 100
        const val MAX_WRONG_LIMIT = 500
        const val MAX_PRACTICE_IDS = 500
        const val MAX_FOLLOWUP_HISTORY = 40
        const val RECENT_HISTORY_LIMIT = 5
        const val MAX_HIGHLIGHTS = 200
        const val MAX_PRACTICE_SESSIONS = 64
        const val PRACTICE_SESSION_TTL_MS = 24L * 60L * 60L * 1000L
        const val GZIP_MIN_BYTES = 512
        val COMPRESSIBLE_EXTENSIONS = setOf("html", "css", "js", "json", "svg")

        val WHITESPACE_REGEX = Regex("\\s+")
        val PRACTICE_SESSION_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,128}$")
        val SUPPORTED_PRACTICE_MODES = setOf("SEQUENCE", "RANDOM", "CHAPTER", "TOPIC", "WRONG", "FAVORITE", "CUSTOM")
        val SUPPORTED_BROWSE_FILTERS = setOf("all", "unanswered", "wrong", "favorite", "mastered", "needs_review")
        val SUPPORTED_COLLECTION_TABS = setOf("favorite", "note", "mastered")

        val BANK_META_REGEX = Regex("^/api/banks/(\\d+)/meta$")
        val BANK_SEQUENCE_POS_REGEX = Regex("^/api/banks/(\\d+)/sequence-position$")
        val QUESTION_FAVORITE_REGEX = Regex("^/api/questions/(\\d+)/favorite$")
        val QUESTION_NOTE_REGEX = Regex("^/api/questions/(\\d+)/note$")
        val QUESTION_MASTERED_REGEX = Regex("^/api/questions/(\\d+)/mastered$")
        val QUESTION_REVIEW_REGEX = Regex("^/api/questions/(\\d+)/review$")
        val QUESTION_HIGHLIGHTS_REGEX = Regex("^/api/questions/(\\d+)/highlights$")
        val QUESTION_MISTAKE_REASON_REGEX = Regex("^/api/questions/(\\d+)/mistake-reason$")
        val QUESTION_AI_EXPLANATION_REGEX = Regex("^/api/questions/(\\d+)/ai-explanation$")
        val QUESTION_AI_GENERATE_REGEX = Regex("^/api/questions/(\\d+)/ai-explanation/generate$")
        val QUESTION_AI_FOLLOWUP_REGEX = Regex("^/api/questions/(\\d+)/ai-followup$")
        val WRONG_RESOLVE_REGEX = Regex("^/api/wrong/(\\d+)/resolve$")
        val EXAM_DRAFT_REGEX = Regex("^/api/exam/drafts/([A-Za-z0-9_-]{1,128})$")
        val EXAM_DRAFT_SUBMIT_REGEX = Regex("^/api/exam/drafts/([A-Za-z0-9_-]{1,128})/submit$")
        val EXAM_HISTORY_DETAIL_REGEX = Regex("^/api/exam/history/(\\d+)$")
        val EXAM_HISTORY_PAPER_REGEX = Regex("^/api/exam/history/(\\d+)/paper$")
        val FLASHCARD_REVIEW_REGEX = Regex("^/api/flashcards/(\\d+)/review$")

        val STATIC_CONTENT_TYPES = mapOf(
            "html" to "text/html; charset=utf-8",
            "css" to "text/css; charset=utf-8",
            "js" to "application/javascript; charset=utf-8",
            "json" to "application/json; charset=utf-8",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "ico" to "image/x-icon",
        )

        val INVALID_QR_HTML = """
            <!doctype html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1" />
              <title>临题 · 扫码链接已失效</title>
              <style>
                body { font-family: system-ui, -apple-system, sans-serif; background: #F3F5F8; color: #0F172A; display: grid; place-items: center; min-height: 100vh; margin: 0; padding: 24px; }
                .card { background: #fff; border: 1px solid #E2E8F0; border-radius: 16px; padding: 28px; max-width: 360px; width: 100%; box-sizing: border-box; text-align: center; }
                h1 { font-size: 18px; margin: 0 0 12px; }
                p { font-size: 14px; color: #475569; line-height: 1.6; margin: 0 0 20px; }
                a { display: inline-block; background: #1D4ED8; color: #fff; text-decoration: none; padding: 10px 20px; border-radius: 10px; font-size: 14px; font-weight: 600; }
              </style>
            </head>
            <body>
              <div class="card">
                <h1>扫码链接已失效</h1>
                <p>二维码已过期（3 分钟有效）或配对码已刷新，请刷新二维码或返回首页手动输入 6 位配对码。</p>
                <a href="/">输入配对码</a>
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
