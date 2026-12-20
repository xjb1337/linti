package com.xjb.linti.data.lanweb

import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.GroupSelector
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.OptionShuffler
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.TopicPractice
import com.xjb.linti.domain.parseKnowledgeTags
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first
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
) : LanHttpHandler {

    // Per-session option shuffle mappings (newLabel -> originalLabel) so submit grades accurately.
    private val sessionLabelMaps = ConcurrentHashMap<String, ConcurrentHashMap<Long, Map<String, String>>>()

    override suspend fun handle(request: HttpRequest): HttpResponse {
        val method = request.method.uppercase(Locale.ROOT)
        val path = request.path

        if (path == "/auth/qr") {
            return if (method == "GET") handleQrAuth(request) else methodNotAllowed()
        }

        if (path.startsWith("/api/")) {
            return handleApi(method, path, request)
        }

        return if (method == "GET") handleStaticAsset(path, request.rawPath) else methodNotAllowed()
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
        return when (val result = authManager.verifyPin(pin, request.header("user-agent"), now)) {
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
            sessionLabelMaps.remove(token)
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
            if (token != null) sessionLabelMaps.remove(token)
            return HttpResponse.error(401, "Unauthorized", "UNAUTHORIZED", "请先配对登录")
        }
        if (method != "GET" && !authManager.isSameOrigin(request)) {
            return HttpResponse.error(403, "Forbidden", "FORBIDDEN_ORIGIN", "拒绝跨源请求")
        }

        return when {
            path == "/api/banks" ->
                if (method == "GET") handleGetBanks() else methodNotAllowed()

            path == "/api/practice/questions" ->
                if (method == "GET") handleGetPracticeQuestions(request, session.token) else methodNotAllowed()

            path == "/api/practice/submit" ->
                if (method == "POST") handleSubmitAnswer(request, session.token, now) else methodNotAllowed()

            path.startsWith("/api/images/") ->
                if (method == "GET") handleGetImage(path.removePrefix("/api/images/"), request.rawPath)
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
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleToggleFavorite(questionId, now)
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

        WRONG_RESOLVE_REGEX.matchEntire(path)?.let { match ->
            if (method != "POST") return methodNotAllowed()
            val questionId = match.groupValues[1].toLongOrNull()
                ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "无效的题目 ID")
            return handleResolveWrong(questionId, now)
        }

        return HttpResponse.error(404, "Not Found", "NOT_FOUND", "接口不存在")
    }

    private suspend fun handleGetBanks(): HttpResponse {
        val summaries = repository.bankSummaries.first()
        val masteredIds = repository.getMasteredQuestionIds()
        val masteredByBank = if (masteredIds.isEmpty()) {
            emptyMap()
        } else {
            repository.getAllQuestions()
                .asSequence()
                .filter { it.id in masteredIds }
                .groupingBy { it.bankId }
                .eachCount()
        }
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

        val countByType = questions.groupingBy { it.type }.eachCount()
        val typeCounts = JSONObject()
        QuestionType.entries.forEach { type ->
            typeCounts.put(type.name, countByType[type] ?: 0)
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
        val bankId = request.queryParams["bankId"]?.toLongOrNull()?.takeIf { it > 0L }
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "缺少或无效的 bankId")
        if (repository.getBank(bankId) == null) {
            return HttpResponse.error(404, "Not Found", "BANK_NOT_FOUND", "题库不存在")
        }

        val mode = request.queryParams["mode"]?.trim()?.uppercase(Locale.ROOT)?.ifEmpty { "SEQUENCE" } ?: "SEQUENCE"
        if (mode !in SUPPORTED_PRACTICE_MODES) {
            return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "不支持的练习模式: $mode")
        }

        val skipMastered = request.queryParams["skipMastered"]?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "true", "1" -> true
                "false", "0" -> false
                else -> return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "skipMastered 参数无效")
            }
        } ?: true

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
            val result = mutableSetOf<QuestionType>()
            for (token in rawTypes.split(",")) {
                val name = token.trim().uppercase(Locale.ROOT)
                if (name.isEmpty()) continue
                val type = QuestionType.entries.firstOrNull { it.name == name }
                    ?: return HttpResponse.error(400, "Bad Request", "INVALID_PARAM", "未知题型: $name")
                result += type
            }
            result.ifEmpty { null }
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

        val allQuestions = repository.getQuestions(bankId)
        val masteredIds = repository.getMasteredQuestionIds()
        val favoriteIds = repository.getFavoriteIdsForBank(bankId)
        val wrongPendingIds = repository.getPendingWrongRows(bankId = bankId).map { it.wrongItem.questionId }.toSet()
        val notesByQuestion = repository.noteQuestions.first()
            .asSequence()
            .filter { it.bankId == bankId }
            .associate { it.questionId to it.content }

        val sequenceProgress = repository.getSequenceProgress(bankId)
        val roundStartedAt = sequenceProgress?.roundStartedAt ?: 0L
        val lastAttemptByQuestion = if (mode == "SEQUENCE") {
            repository.getSequenceRoundAttempts(bankId, roundStartedAt)
                .groupBy { it.questionId }
                .mapValues { (_, seeds) ->
                    seeds.maxWith(compareBy({ it.answeredAt }, { it.id }))
                }
        } else {
            emptyMap()
        }

        val selectedQuestions: List<Question> = when (mode) {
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
                        (parsedTypes == null || q.type in parsedTypes) &&
                            (chapterIdParam == null || q.chapterId == chapterIdParam.takeIf { it != UNCATEGORIZED_CHAPTER_ID }) &&
                            (tagParam == null || tagParam in parseKnowledgeTags(q.knowledgePoint, q.tags)) &&
                            (!skipMastered || q.id !in masteredIds)
                    }
                val takeCount = (countParam ?: filtered.size).coerceAtMost(filtered.size)
                if (takeCount == 0) emptyList() else GroupSelector.drawGroupedQuestions(filtered, takeCount)
            }
            "TOPIC" -> {
                val types = parsedTypes ?: QuestionType.entries.toSet()
                val chapterFilter = chapterIdParam?.let { setOf(it.takeIf { id -> id != UNCATEGORIZED_CHAPTER_ID }) }
                val eligible = TopicPractice.eligibleQuestions(
                    allQuestions = allQuestions,
                    bankIds = setOf(bankId),
                    types = types,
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
            else -> emptyList()
        }

        val labelMapStore = sessionLabelMaps.computeIfAbsent(sessionToken) { ConcurrentHashMap() }
        val questionsArray = JSONArray()
        selectedQuestions.forEach { question ->
            val quizQuestion = OptionShuffler.toQuizQuestion(
                question = question,
                points = 1.0,
                shuffleOptions = shuffleOptions,
            )
            if (quizQuestion.labelMap.isNotEmpty()) {
                labelMapStore[question.id] = quizQuestion.labelMap
            } else {
                labelMapStore.remove(question.id)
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

            questionsArray.put(
                encodeQuestionJson(
                    question = question,
                    quizQuestion = quizQuestion,
                    isFavorite = question.id in favoriteIds,
                    isMastered = question.id in masteredIds,
                    isWrongPending = question.id in wrongPendingIds,
                    note = notesByQuestion[question.id],
                    lastAttempt = lastAttemptJson,
                ),
            )
        }

        val startIndex = if (mode == "SEQUENCE" && selectedQuestions.isNotEmpty()) {
            (sequenceProgress?.currentIndex ?: 0).coerceIn(0, selectedQuestions.lastIndex)
        } else {
            0
        }

        val payload = JSONObject()
            .put("bankId", bankId)
            .put("mode", mode)
            .put("startIndex", startIndex)
            .put("roundStartedAt", if (mode == "SEQUENCE") roundStartedAt else 0L)
            .put("questions", questionsArray)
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
        repository.saveSequencePosition(bankId, currentIndex, now)
        return noStoreOkJson(
            JSONObject()
                .put("ok", true)
                .put("currentIndex", currentIndex)
                .toString(),
        )
    }

    private suspend fun handleSubmitAnswer(
        request: HttpRequest,
        sessionToken: String,
        now: Long,
    ): HttpResponse {
        val body = parseJsonObject(request)
            ?: return HttpResponse.error(400, "Bad Request", "INVALID_JSON", "请求体不是合法 JSON")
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

        val labelMap = sessionLabelMaps[sessionToken]?.get(questionId).orEmpty()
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
        val isFavorite = repository.toggleFavorite(questionId, now)
        return noStoreOkJson(JSONObject().put("isFavorite", isFavorite).toString())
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

    private suspend fun handleResolveWrong(questionId: Long, now: Long): HttpResponse {
        if (repository.getQuestion(questionId) == null) {
            return HttpResponse.error(404, "Not Found", "QUESTION_NOT_FOUND", "题目不存在")
        }
        repository.markWrongCorrectedWithPrevious(questionId, now)
        return noStoreOkJson(JSONObject().put("resolved", true).toString())
    }

    private fun handleGetImage(fileName: String, rawPath: String): HttpResponse {
        if (containsUnsafePathTokens(rawPath) || !QuestionImageStore.FILE_NAME.matches(fileName)) {
            return HttpResponse.error(400, "Bad Request", "INVALID_IMAGE_NAME", "图片文件名非法")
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
            extraHeaders = mapOf("Cache-Control" to "private, max-age=86400"),
        )
    }

    private fun handleStaticAsset(path: String, rawPath: String): HttpResponse {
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
        val bytes = assetProvider(relative)
            ?: return HttpResponse.text(404, "Not Found", "资源不存在")
        return HttpResponse.bytes(
            status = 200,
            reason = "OK",
            bytes = bytes,
            contentType = contentType,
            extraHeaders = mapOf("Cache-Control" to "no-cache"),
        )
    }

    private fun encodeQuestionJson(
        question: Question,
        quizQuestion: QuizQuestion,
        isFavorite: Boolean,
        isMastered: Boolean,
        isWrongPending: Boolean,
        note: String?,
        lastAttempt: Any,
    ): JSONObject {
        val optionsArray = encodeOptions(quizQuestion.options)
        val acceptedArray = JSONArray()
        question.acceptedAnswers.forEach { alternatives ->
            val altArray = JSONArray()
            alternatives.forEach { altArray.put(it) }
            acceptedArray.put(altArray)
        }
        val imagesArray = JSONArray()
        question.images.forEach { image ->
            imagesArray.put(
                JSONObject()
                    .put("fileName", image.fileName)
                    .put("url", "/api/images/${image.fileName}")
                    .put("width", image.width)
                    .put("height", image.height),
            )
        }
        val groupJson: Any = if (question.groupId != null) {
            JSONObject()
                .put("groupId", question.groupId)
                .put("groupOrder", question.groupOrder)
                .put("groupType", question.groupType?.name ?: "SHARED_STEM")
                .put("sharedStem", question.sharedStem.orEmpty())
                .put("sharedOptions", encodeOptions(question.sharedOptions))
        } else {
            JSONObject.NULL
        }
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
            .put("stem", question.stem)
            .put("options", optionsArray)
            .put("answer", quizQuestion.correctAnswer)
            .put("acceptedAnswers", acceptedArray)
            .put("explanation", question.explanation)
            .put("knowledgePoint", question.knowledgePoint ?: JSONObject.NULL)
            .put("tags", question.tags ?: JSONObject.NULL)
            .put("chapterId", question.chapterId ?: JSONObject.NULL)
            .put("images", imagesArray)
            .put("group", groupJson)
            .put("state", stateJson)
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
        "RANDOM", "CHAPTER", "TOPIC" -> PracticeMode.TOPIC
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

    private fun methodNotAllowed(): HttpResponse =
        HttpResponse.error(405, "Method Not Allowed", "METHOD_NOT_ALLOWED", "不支持的请求方法")

    private companion object {
        const val UNCATEGORIZED_CHAPTER_ID = -1L

        val SUPPORTED_PRACTICE_MODES = setOf("SEQUENCE", "RANDOM", "CHAPTER", "TOPIC", "WRONG", "FAVORITE")

        val BANK_META_REGEX = Regex("^/api/banks/(\\d+)/meta$")
        val BANK_SEQUENCE_POS_REGEX = Regex("^/api/banks/(\\d+)/sequence-position$")
        val QUESTION_FAVORITE_REGEX = Regex("^/api/questions/(\\d+)/favorite$")
        val QUESTION_NOTE_REGEX = Regex("^/api/questions/(\\d+)/note$")
        val QUESTION_MASTERED_REGEX = Regex("^/api/questions/(\\d+)/mastered$")
        val WRONG_RESOLVE_REGEX = Regex("^/api/wrong/(\\d+)/resolve$")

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
                <p>配对码可能已刷新，请返回首页手动输入手机上显示的 6 位配对码。</p>
                <a href="/">输入配对码</a>
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}
