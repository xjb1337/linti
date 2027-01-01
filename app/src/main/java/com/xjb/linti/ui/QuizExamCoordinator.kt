package com.xjb.linti.ui

import com.xjb.linti.data.db.SessionBackfill
import com.xjb.linti.data.db.ExamDraftSnapshot
import android.util.Log
import com.xjb.linti.data.prefs.PracticeSessionStore
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.PracticeCommit
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.AnswerNormalizer
import com.xjb.linti.domain.AnswerState
import com.xjb.linti.domain.AttemptStats
import com.xjb.linti.domain.CountdownState
import com.xjb.linti.domain.EssayAnswer
import com.xjb.linti.domain.ExamBuildResult
import com.xjb.linti.domain.ExamBuilder
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.GroupSelector
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.ExamEligibility
import com.xjb.linti.domain.ExamNavigationEvent
import com.xjb.linti.domain.ExamSubmissionCoordinator
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.GradingResult
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.OptionShuffler
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.displayType
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.domain.QuizCountdown
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.QuizSession
import com.xjb.linti.domain.TopicDrawResult
import com.xjb.linti.domain.TopicPractice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

private const val MASTERED_EMPTY_MESSAGE = "本题库所有题目均已斩完，可在题库详情中恢复"

internal data class NoteDraft(
    val text: String,
    val original: String,
)

/** 规范化排除法选项键：单/多选统一大写标签，判断题统一小写 true/false。 */
fun normalizeEliminationKey(optionKey: String): String {
    val trimmed = optionKey.trim()
    return when {
        trimmed.equals("true", ignoreCase = true) -> "true"
        trimmed.equals("false", ignoreCase = true) -> "false"
        else -> trimmed.uppercase()
    }
}

/** 切换某题某选项的排除态（纯函数，便于 UI 复用与单元测试）。 */
fun toggleEliminatedOption(
    eliminatedByQuestion: Map<Long, Set<String>>,
    questionId: Long,
    optionKey: String,
): Map<Long, Set<String>> {
    val key = normalizeEliminationKey(optionKey)
    if (key.isEmpty()) return eliminatedByQuestion
    val current = eliminatedByQuestion[questionId].orEmpty()
    val updated = if (key in current) current - key else current + key
    return if (updated.isEmpty()) {
        eliminatedByQuestion - questionId
    } else {
        eliminatedByQuestion + (questionId to updated)
    }
}

/** 选中某选项时自动取消其排除态。 */
fun clearEliminatedOption(
    eliminatedByQuestion: Map<Long, Set<String>>,
    questionId: Long,
    optionKey: String,
): Map<Long, Set<String>> {
    val key = normalizeEliminationKey(optionKey)
    val current = eliminatedByQuestion[questionId] ?: return eliminatedByQuestion
    if (key !in current) return eliminatedByQuestion
    val updated = current - key
    return if (updated.isEmpty()) {
        eliminatedByQuestion - questionId
    } else {
        eliminatedByQuestion + (questionId to updated)
    }
}

/** 重练本题时清空该题的全部排除态。 */
fun clearEliminatedForQuestion(
    eliminatedByQuestion: Map<Long, Set<String>>,
    questionId: Long,
): Map<Long, Set<String>> =
    if (questionId in eliminatedByQuestion) eliminatedByQuestion - questionId else eliminatedByQuestion

/** 练题、模拟考试、倒计时、交卷与历史记录协调器。 */
internal class QuizExamCoordinator(
    private val repository: LintiRepository,
    private val practiceSessionStore: PracticeSessionStore,
    private val clock: QuizClock,
    private val flashcardZone: ZoneId,
    private val scope: CoroutineScope,
    private val shouldShufflePractice: () -> Boolean = { false },
    private val shouldSkipMastered: () -> Boolean = { false },
    private val onMessage: (String) -> Unit,
) {
    private val examBuilder = ExamBuilder()
    private val examSubmissions = ExamSubmissionCoordinator(scope)
    private val examNavigation = ExamNavigationEvent()
    private var examCountdownJob: Job? = null
    private var autoSubmitRetryJob: Job? = null
    private var examDraftRevision = 0L
    private var leavingExamToken: Long? = null
    private val examDraftWrites = Channel<PendingExamDraftWrite>(Channel.CONFLATED)
    private val sequenceProgressMutex = Mutex()
    private val masteredMutex = Mutex()
    private val bookmarkMutex = Mutex()
    private val startExamGuard = AtomicBoolean(false)
    private val mistakeReasonSeq = ConcurrentHashMap<Long, AtomicLong>()
    private val masteredSeq = ConcurrentHashMap<Long, AtomicLong>()
    private val bookmarkSeq = ConcurrentHashMap<Long, AtomicLong>()
    private val examHistorySeq = AtomicLong(0L)
    private val examHistoryDetailSeq = AtomicLong(0L)
    private val examPaperReviewSeq = AtomicLong(0L)
    private val noteDrafts = ConcurrentHashMap<Long, NoteDraft>()
    private var sessionTokenCounter = 0L
    private val notifiedCommitted = mutableSetOf<Long>()
    private var examPaperReviewVisible = false

    private val _quizState = MutableStateFlow(QuizUiState())
    val quizState: StateFlow<QuizUiState> = _quizState.asStateFlow()

    private val _eliminatedOptions = MutableStateFlow<Map<Long, Set<String>>>(emptyMap())
    val eliminatedOptions: StateFlow<Map<Long, Set<String>>> = _eliminatedOptions.asStateFlow()

    private var dismissedPractice: PracticeSessionDescriptor? = null
    private val _lastPracticeSession = MutableStateFlow(practiceSessionStore.load())
    val lastPracticeSession: StateFlow<PracticeSessionDescriptor?> = _lastPracticeSession.asStateFlow()

    private val _lastResult = MutableStateFlow<ResultUiState?>(null)
    val lastResult: StateFlow<ResultUiState?> = _lastResult.asStateFlow()

    private val _submittingExamToken = MutableStateFlow<Long?>(null)
    val submittingExamToken: StateFlow<Long?> = _submittingExamToken.asStateFlow()

    val pendingExamNavigation: StateFlow<Long?> = examNavigation.pending

    private val _pagerJump = MutableStateFlow(0L)
    val pagerJump: StateFlow<Long> = _pagerJump.asStateFlow()

    private val _examHistory = MutableStateFlow(ExamHistoryState())
    val examHistory: StateFlow<ExamHistoryState> = _examHistory.asStateFlow()

    private val _examHistoryDetail = MutableStateFlow(ExamHistoryDetailState())
    val examHistoryDetail: StateFlow<ExamHistoryDetailState> = _examHistoryDetail.asStateFlow()

    private val _examPaperReview = MutableStateFlow(ExamPaperReviewState())
    val examPaperReview: StateFlow<ExamPaperReviewState> = _examPaperReview.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            for (write in examDraftWrites) {
                try {
                    if (!repository.saveExamDraft(write.snapshot)) {
                        reportExamDraftSaveFailure(write.token)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("QuizExamCoordinator", "Failed to persist exam draft", e)
                    reportExamDraftSaveFailure(write.token)
                }
            }
        }
    }

    fun consumeExamNavigation(token: Long): Boolean =
        examNavigation.consume(token, _quizState.value.sessionToken)

    private fun filterMasteredQuestions(questions: List<Question>, masteredIds: Set<Long>): List<Question> =
        if (shouldSkipMastered()) questions.filterNot { it.id in masteredIds } else questions

    private fun sequenceResumeIndex(
        allQuestions: List<Question>,
        quizQuestions: List<QuizQuestion>,
        savedIndex: Int,
    ): Int {
        val indexById = allQuestions.withIndex().associate { it.value.id to it.index }
        val first = quizQuestions.indexOfFirst { (indexById[it.questionId] ?: -1) >= savedIndex }
        return if (first >= 0) first else 0
    }

    fun getNoteDraft(questionId: Long): NoteDraft? = noteDrafts[questionId]

    fun updateNoteDraft(questionId: Long, text: String, original: String) {
        noteDrafts[questionId] = NoteDraft(text = text, original = original)
    }

    fun clearNoteDraft(questionId: Long) {
        noteDrafts.remove(questionId)
    }

    private var practiceSeed: Long? = null
    private var practiceVersions: Map<Long, Int> = emptyMap()
    private var practiceOrder: List<Long> = emptyList()
    private fun newPracticeSeed() = if (shouldShufflePractice()) Random.nextLong() else 0L

    private suspend fun launchPracticeQuiz(
        bankId: Long?,
        bankName: String,
        mode: PracticeMode,
        questions: List<Question>,
        masteredIds: Set<Long>,
        bookmarkedIds: Set<Long>? = null,
        startIndex: Int = 0,
        answers: Map<Long, String> = emptyMap(),
        committedIds: Set<Long> = emptySet(),
        answerViewedIds: Set<Long> = emptySet(),
        roundStartedAt: Long = 0,
        paperId: Long? = null,
        isStandaloneQuestion: Boolean = false,
        sequenceSourceIndexByQuestionId: Map<Long, Int> = emptyMap(),
        preBuiltQuizQuestions: List<QuizQuestion>? = null,
        resume: PracticeSessionDescriptor? = null,
        seed: Long = resume?.shuffleSeed ?: newPracticeSeed(),
    ): List<QuizQuestion> {
        val quizQuestions = preBuiltQuizQuestions ?: buildPracticeQuestions(questions, seed)
        val resolvedBookmarkedIds = bookmarkedIds ?: run {
            val batchIds = quizQuestions.mapTo(HashSet()) { it.questionId }
            if (batchIds.isEmpty()) {
                emptySet()
            } else if (bankId != null) {
                repository.getFavoriteIdsForBank(bankId).intersect(batchIds)
            } else {
                repository.getAllFavoriteIds().intersect(batchIds)
            }
        }
        // 题目被编辑后不把旧选项、旧作答套给新题面。仅记录版本值，不复制图片和正文。
        val versions = withContext(Dispatchers.Default) {
            quizQuestions.associate { q ->
                q.questionId to listOf(q.type.name, q.stem, q.sharedStem, q.options, q.correctAnswer,
                    q.acceptedAnswers, q.images, q.labelMap).hashCode()
            }
        }
        val valid = resume?.versions.orEmpty().filter { (id, version) -> versions[id] == version }.keys
        val restored = resume?.answers.orEmpty().filterKeys { it in valid }
        val savedCommitted = resume?.committedIds.orEmpty().intersect(restored.keys)
        if (resume != null && resume.versions.isEmpty() && mode != PracticeMode.SEQUENCE) {
            onMessage("旧版练习只记录了题目和位置，本轮将重新统计作答")
        }
        // 重练中的题目不能被较早的顺序作答记录重新标成已提交。
        val inRetry = resume?.viewedIds.orEmpty().intersect(valid) - savedCommitted
        val changed = resume?.versions.orEmpty().keys - valid
        val previous = versions.keys - changed - inRetry
        val stats = attemptStatsFor(quizQuestions)
        val recent = recentHistoryFor(quizQuestions)
        val reasons = mistakeReasonsFor(quizQuestions)
        practiceOrder = if (mode == PracticeMode.SEQUENCE) emptyList() else quizQuestions.map { it.questionId }
        practiceSeed = seed
        practiceVersions = versions
        startQuiz(
            bankId = bankId,
            bankName = bankName,
            mode = mode,
            questions = quizQuestions,
            config = ExamConfig(passScore = 0.0),
            bookmarkedIds = resolvedBookmarkedIds,
            startIndex = startIndex,
            answers = answers.filterKeys { it in previous } + restored,
            committedIds = committedIds.intersect(previous) + savedCommitted,
            answerViewedIds = answerViewedIds.intersect(previous) + resume?.viewedIds.orEmpty().intersect(valid),
            flaggedIds = resume?.flaggedIds.orEmpty().intersect(valid),
            eliminated = resume?.eliminated.orEmpty().filterKeys { it in valid },
            attemptStats = stats,
            roundStartedAt = roundStartedAt,
            paperId = paperId,
            isStandaloneQuestion = isStandaloneQuestion,
            masteredIds = masteredIds,
            sequenceSourceIndexByQuestionId = sequenceSourceIndexByQuestionId,
            recentHistory = recent,
            mistakeReasons = reasons,
        )
        return quizQuestions
    }

    suspend fun startSequenceQuiz(bankId: Long): QuizStartResult {
        val bank = repository.getBank(bankId)
            ?: return QuizStartResult(false, "题库不存在")
        val allQuestions = repository.getQuestions(bankId)
        if (allQuestions.isEmpty()) {
            return QuizStartResult(false, "题库中还没有题目，请先导入")
        }
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val progress = repository.getSequenceProgress(bankId)
        val roundStartedAt = progress?.roundStartedAt ?: 0L
        val resume = _lastPracticeSession.value?.takeIf {
            it.mode == PracticeMode.SEQUENCE && it.bankId == bankId && it.roundStartedAt == roundStartedAt
        }
        val seed = resume?.shuffleSeed ?: newPracticeSeed()
        val quizQuestions = buildPracticeQuestions(questions, seed)
        val savedIndex = progress?.currentIndex?.coerceIn(0, allQuestions.lastIndex) ?: 0
        val startIndex = quizQuestions.indexOfFirst { it.questionId == resume?.currentId }.takeIf { it >= 0 }
            ?: sequenceResumeIndex(allQuestions, quizQuestions, savedIndex)
        val favoriteIds = repository.getFavoriteIdsForBank(bankId)
        val roundAttempts = repository.getSequenceRoundAttempts(bankId, roundStartedAt)
        val latest = SessionBackfill.latestPerQuestion(roundAttempts)
        val questionById = quizQuestions.associateBy { it.questionId }
        val prefilledAnswers = latest.mapValues { (questionId, seed) ->
            val question = questionById[questionId]
            if (question != null) {
                OptionShuffler.mapOriginalAnswerToShuffled(seed.answer, question.labelMap)
            } else {
                seed.answer
            }
        }
        val sourceIndexById = allQuestions.withIndex().associate { it.value.id to it.index }
        launchPracticeQuiz(
            bankId = bankId,
            bankName = bank.name,
            mode = PracticeMode.SEQUENCE,
            questions = questions,
            masteredIds = masteredIds,
            bookmarkedIds = favoriteIds,
            startIndex = startIndex,
            answers = prefilledAnswers,
            committedIds = latest.keys,
            answerViewedIds = latest.filterValues { it.answerViewed }.keys,
            roundStartedAt = roundStartedAt,
            sequenceSourceIndexByQuestionId = quizQuestions.associate { quizQuestion ->
                quizQuestion.questionId to (sourceIndexById[quizQuestion.questionId] ?: 0)
            },
            resume = resume,
            seed = seed,
            preBuiltQuizQuestions = quizQuestions,
        )
        val sourceIndex = quizQuestions.getOrNull(startIndex)?.let { quizQuestion ->
            sourceIndexById[quizQuestion.questionId]
        } ?: 0
        sequenceProgressMutex.withLock {
            repository.saveSequencePosition(
                bankId = bankId,
                currentIndex = sourceIndex,
                now = clock.nowMillis(),
            )
        }
        return QuizStartResult(true)
    }

    suspend fun startPastPaperQuiz(paperId: Long, resumeFrom: PracticeSessionDescriptor? = null): QuizStartResult {
        val paper = repository.getPastPaper(paperId)
        if (paper == null) {
            if (resumeFrom != null && _lastPracticeSession.value == resumeFrom) dismissLastPractice()
            return QuizStartResult(false, "真题卷不存在")
        }
        val allQuestions = repository.getPastPaperQuestions(paperId)
        if (allQuestions.isEmpty()) return QuizStartResult(false, "卷中还没有题目")
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val seed = resumeFrom?.shuffleSeed ?: newPracticeSeed()
        val quizQuestions = buildPracticeQuestions(questions, seed)
        launchPracticeQuiz(
            bankId = paper.bankId,
            bankName = paper.name,
            mode = PracticeMode.PAPER,
            questions = questions,
            masteredIds = masteredIds,
            bookmarkedIds = repository.getFavoriteIdsForBank(paper.bankId),
            seed = seed,
            resume = resumeFrom,
            startIndex = resumeFrom?.resumeIndexIn(quizQuestions) ?: 0,
            paperId = paperId,
            preBuiltQuizQuestions = quizQuestions,
        )
        return QuizStartResult(true)
    }

    suspend fun startWrongQuiz(
        bankId: Long? = null,
        questionId: Long? = null,
        questionIds: Set<Long>? = null,
    ): QuizStartResult {
        val rows = repository.getPendingWrongRows(bankId, questionId, questionIds)
        if (rows.isEmpty()) return QuizStartResult(false, "当前筛选范围没有错题")
        val allQuestions = repository.getQuestionsByIds(rows.map { it.wrongItem.questionId })
        if (allQuestions.isEmpty()) return QuizStartResult(false, "错题对应的题目已被删除")
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val name = if (bankId != null) {
            repository.getBank(bankId)?.name ?: "错题重练"
        } else {
            "全部错题"
        }
        launchPracticeQuiz(
            bankId = bankId,
            bankName = name,
            mode = PracticeMode.WRONG,
            questions = questions,
            masteredIds = masteredIds,
        )
        return QuizStartResult(true)
    }

    suspend fun startWrongQuestionIdsQuiz(
        bankId: Long?,
        bankName: String,
        questionIds: List<Long>,
    ): QuizStartResult {
        val orderedIds = questionIds.distinct()
        if (orderedIds.isEmpty()) return QuizStartResult(false, "本轮没有需要重练的错题")
        val byId = repository.getQuestionsByIds(orderedIds).associateBy { it.id }
        val questions = orderedIds.mapNotNull { byId[it] }
        val skipped = orderedIds.size - questions.size
        if (questions.isEmpty()) {
            return QuizStartResult(false, "本轮错题对应的题目已失效")
        }
        val masteredIds = repository.getMasteredQuestionIds()
        val resolvedBankName = bankName.takeIf { it.isNotBlank() }
            ?: bankId?.let { repository.getBank(it)?.name }
            ?: "本轮错题"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = resolvedBankName,
            mode = PracticeMode.WRONG,
            questions = questions,
            masteredIds = masteredIds,
        )
        return QuizStartResult(
            started = true,
            message = if (skipped > 0) "已跳过 $skipped 道已失效题目" else null,
        )
    }

    suspend fun startFavoriteQuiz(
        bankId: Long? = null,
        questionId: Long? = null,
    ): QuizStartResult {
        val ids = if (questionId != null) {
            listOf(questionId).filter { repository.isFavorite(it) }
        } else if (bankId != null) {
            repository.getFavoriteIdsForBank(bankId).toList()
        } else {
            repository.getAllFavoriteIds().toList()
        }
        if (ids.isEmpty()) return QuizStartResult(false, "当前范围没有收藏题")
        val allQuestions = repository.getQuestionsByIds(ids)
        if (allQuestions.isEmpty()) return QuizStartResult(false, "收藏题已被删除")
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val name = bankId?.let { repository.getBank(it)?.name } ?: "收藏练习"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = name,
            mode = PracticeMode.FAVORITE,
            questions = questions,
            masteredIds = masteredIds,
        )
        return QuizStartResult(true)
    }

    suspend fun topicSetupData(): TopicSetupData = withContext(Dispatchers.IO) {
        val allQuestions = repository.getQuestionsForTopicSetup()
        val masteredIds = if (shouldSkipMastered()) repository.getMasteredQuestionIds() else emptySet()
        TopicSetupData(
            banks = repository.getBanks(),
            questions = filterMasteredQuestions(allQuestions, masteredIds),
            chapters = repository.getAllChapters(),
        )
    }

    suspend fun startChapterDrill(
        bankId: Long,
        chapterId: Long,
        count: Int = 15,
        random: Random = Random.Default,
    ): QuizStartResult {
        val allQuestions = repository.getQuestions(bankId)
        val candidates = TopicPractice.eligibleQuestions(
            allQuestions = allQuestions,
            bankIds = setOf(bankId),
            types = QuestionType.entries.toSet(),
            chapterIds = setOf(chapterId),
        )
        val masteredIds = repository.getMasteredQuestionIds()
        val filtered = filterMasteredQuestions(candidates, masteredIds)
        if (filtered.isEmpty()) return QuizStartResult(false, if (candidates.isEmpty()) "该章节暂无可练题" else MASTERED_EMPTY_MESSAGE)
        val wrongIds = repository.getPendingWrongRows(bankId = bankId).map { it.wrongItem.questionId }.toSet()
        val takeCount = minOf(count.coerceAtLeast(1), filtered.size)
        val drawn = GroupSelector.drawGroupedWithWrongFirst(
            candidates = filtered,
            wrongQuestionIds = wrongIds,
            count = takeCount,
            random = random,
        )
        if (drawn.isEmpty()) return QuizStartResult(false, "该章节暂无可练题")
        val bankName = repository.getBank(bankId)?.name?.let { "$it · 章节突击" } ?: "章节突击"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = bankName,
            mode = PracticeMode.TOPIC,
            questions = drawn,
            masteredIds = masteredIds,
            bookmarkedIds = repository.getFavoriteIdsForBank(bankId),
        )
        return QuizStartResult(true)
    }

    suspend fun startTopicQuiz(
        bankIds: Set<Long>,
        types: Set<QuestionType>,
        count: Int,
        random: Random = Random.Default,
        chapterIds: Set<Long?>? = null,
    ): QuizStartResult {
        if (bankIds.isEmpty()) return QuizStartResult(false, "请选择至少一个题库")
        if (types.isEmpty()) return QuizStartResult(false, "请选择至少一个题型")
        val candidates = TopicPractice.eligibleQuestions(
            allQuestions = repository.getQuestionsForTopicSetupByBanks(bankIds),
            bankIds = bankIds,
            types = types,
            chapterIds = chapterIds,
        )
        val masteredIds = repository.getMasteredQuestionIds()
        val filteredCandidates = filterMasteredQuestions(candidates, masteredIds)
        if (filteredCandidates.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val drawResult = when (val result = TopicPractice.drawQuestions(filteredCandidates, minOf(count, filteredCandidates.size), random)) {
            is TopicDrawResult.Failure -> return QuizStartResult(false, result.message)
            is TopicDrawResult.Success -> result
        }
        val drawn = repository.getQuestionsByIds(drawResult.questions.map { it.id })
        if (drawn.isEmpty()) return QuizStartResult(false, "所选题目已失效")
        val bankId = bankIds.singleOrNull()
        val bankName = bankId?.let { repository.getBank(it)?.name } ?: "专项练习"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = bankName,
            mode = PracticeMode.TOPIC,
            questions = drawn,
            masteredIds = masteredIds,
        )
        return QuizStartResult(true, warnings = listOfNotNull(drawResult.warning))
    }

    suspend fun startTopicQuizByDisplayType(
        bankIds: Set<Long>,
        displayTypes: Set<QuestionDisplayType>,
        count: Int,
        random: Random = Random.Default,
        chapterIds: Set<Long?>? = null,
    ): QuizStartResult {
        if (bankIds.isEmpty()) return QuizStartResult(false, "请选择至少一个题库")
        if (displayTypes.isEmpty()) return QuizStartResult(false, "请选择至少一个题型")
        val candidates = TopicPractice.eligibleQuestionsByDisplayType(
            allQuestions = repository.getQuestionsForTopicSetupByBanks(bankIds),
            bankIds = bankIds,
            displayTypes = displayTypes,
            chapterIds = chapterIds,
        )
        val masteredIds = repository.getMasteredQuestionIds()
        val filteredCandidates = filterMasteredQuestions(candidates, masteredIds)
        if (filteredCandidates.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val drawResult = when (val result = TopicPractice.drawQuestions(filteredCandidates, minOf(count, filteredCandidates.size), random)) {
            is TopicDrawResult.Failure -> return QuizStartResult(false, result.message)
            is TopicDrawResult.Success -> result
        }
        val drawn = repository.getQuestionsByIds(drawResult.questions.map { it.id })
        if (drawn.isEmpty()) return QuizStartResult(false, "所选题目已失效")
        val bankId = bankIds.singleOrNull()
        val bankName = bankId?.let { repository.getBank(it)?.name } ?: "专项练习"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = bankName,
            mode = PracticeMode.TOPIC,
            questions = drawn,
            masteredIds = masteredIds,
        )
        return QuizStartResult(true, warnings = listOfNotNull(drawResult.warning))
    }

    suspend fun startWeakPointQuiz(
        bankId: Long? = null,
        type: QuestionType? = null,
        tag: String? = null,
        maxCount: Int = 20,
        random: Random = Random.Default,
    ): QuizStartResult {
        val bankIds = bankId?.let(::setOf) ?: repository.getBanks().map { it.id }.toSet()
        if (bankIds.isEmpty()) return QuizStartResult(false, "请先导入题库")
        val types = type?.let(::setOf) ?: QuestionType.entries.toSet()
        val candidates = TopicPractice.eligibleQuestions(
            allQuestions = repository.getQuestionsForTopicSetupByBanks(bankIds),
            bankIds = bankIds,
            types = types,
            tag = tag,
        )
        val masteredIds = repository.getMasteredQuestionIds()
        val filteredCandidates = filterMasteredQuestions(candidates, masteredIds)
        if (filteredCandidates.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val drawResult = when (val result = TopicPractice.drawQuestions(filteredCandidates, minOf(filteredCandidates.size, maxCount), random)) {
            is TopicDrawResult.Failure -> return QuizStartResult(false, result.message)
            is TopicDrawResult.Success -> result
        }
        val drawn = repository.getQuestionsByIds(drawResult.questions.map { it.id })
        if (drawn.isEmpty()) return QuizStartResult(false, "所选题目已失效")
        val title = when {
            tag != null -> "薄弱练习 · $tag"
            type != null -> "薄弱练习 · ${type.label}题"
            else -> "专项练习"
        }
        launchPracticeQuiz(
            bankId = bankId,
            bankName = title,
            mode = PracticeMode.TOPIC,
            questions = drawn,
            masteredIds = masteredIds,
        )
        return QuizStartResult(true, warnings = listOfNotNull(drawResult.warning))
    }

    suspend fun startSingleQuestionQuiz(
        questionId: Long,
        mode: PracticeMode = PracticeMode.FAVORITE,
    ): QuizStartResult {
        val question = repository.getQuestion(questionId)
            ?: return QuizStartResult(false, "题目不存在")
        val masteredIds = repository.getMasteredQuestionIds()
        if (shouldSkipMastered() && question.id in masteredIds) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val bank = repository.getBank(question.bankId)
        launchPracticeQuiz(
            bankId = question.bankId,
            bankName = bank?.name ?: "单题练习",
            mode = mode,
            questions = listOf(question),
            masteredIds = masteredIds,
            bookmarkedIds = if (repository.isFavorite(questionId)) setOf(questionId) else emptySet(),
            isStandaloneQuestion = true,
        )
        return QuizStartResult(true)
    }

    suspend fun startFilteredBankQuiz(
        bankId: Long,
        questionIds: List<Long>,
    ): QuizStartResult {
        val orderedIds = questionIds.distinct()
        if (orderedIds.isEmpty()) return QuizStartResult(false, "当前筛选没有可练题")
        val byId = repository.getQuestionsByIds(orderedIds).associateBy { it.id }
        val allQuestions = orderedIds.mapNotNull { id ->
            byId[id]?.takeIf { it.bankId == bankId }
        }
        if (allQuestions.isEmpty()) return QuizStartResult(false, "当前筛选没有可练题")
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = GroupSelector.orderPreservingGroups(filterMasteredQuestions(allQuestions, masteredIds))
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val bankName = repository.getBank(bankId)?.name?.let { "$it · 筛选练习" } ?: "筛选练习"
        launchPracticeQuiz(
            bankId = bankId,
            bankName = bankName,
            mode = PracticeMode.TOPIC,
            questions = questions,
            masteredIds = masteredIds,
            bookmarkedIds = repository.getFavoriteIdsForBank(bankId),
        )
        return QuizStartResult(true)
    }

    suspend fun skippedMasteredExamCount(bankId: Long): Int {
        if (!shouldSkipMastered()) return 0
        val masteredIds = repository.getMasteredQuestionIds()
        if (masteredIds.isEmpty()) return 0
        val allQuestions = repository.getQuestionsForTopicSetup(bankId)
        return allQuestions.count { it.id in masteredIds && ExamEligibility.isEligible(it) }
    }

    suspend fun examSetupData(bankId: Long): ExamSetupData {
        val allQuestions = repository.getQuestionsForTopicSetup(bankId)
        val masteredIds = if (shouldSkipMastered()) repository.getMasteredQuestionIds() else emptySet()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        val available = ExamEligibility.availableCounts(questions)
        val eligible = questions.filter(ExamEligibility::isEligible)
        val availableByDisplayType = QuestionDisplayType.entries.associateWith { displayType ->
            eligible.count { it.displayType == displayType }
        }
        val config = ExamConfig(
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
                passScore = if (total > 0) (total * 0.6).toInt().coerceAtLeast(1).toDouble().coerceAtMost(total) else 0.0,
            )
        }
        return ExamSetupData(
            available = available,
            config = config,
            availableByDisplayType = availableByDisplayType,
        )
    }

    suspend fun startExam(bankId: Long, config: ExamConfig): QuizStartResult {
        if (!startExamGuard.compareAndSet(false, true)) {
            return QuizStartResult(false, "正在创建考试，请稍候")
        }
        return try {
            val bank = repository.getBank(bankId)
                ?: return QuizStartResult(false, "题库不存在")
            if (repository.hasExamDraft(bankId)) {
                return QuizStartResult(false, "请先继续或放弃本场考试")
            }
            val allQuestions = repository.getQuestions(bankId)
            if (allQuestions.isEmpty()) return QuizStartResult(false, "题库中没有可抽取的题目")
            val masteredIds = repository.getMasteredQuestionIds()
            val questions = filterMasteredQuestions(allQuestions, masteredIds)
            if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
            val wrongIds = repository.getWrongQuestionIdsForBank(bankId)
            val answeredIds = repository.getAnsweredQuestionIds(bankId)
            val built: ExamBuildResult = examBuilder.build(
                config = config,
                questions = questions,
                wrongQuestionIds = wrongIds,
                answeredQuestionIds = answeredIds,
            )
            if (built.error != null) return QuizStartResult(false, built.error)
            if (built.questions.isEmpty()) return QuizStartResult(false, "没有可开始的题目")
            val startedAt = clock.nowMillis()
            val draftId = UUID.randomUUID().toString()
            val bookmarks = repository.getFavoriteIdsForBank(bankId)
            repository.createExamDraft(
                ExamDraftSnapshot(
                    draftId = draftId,
                    bankId = bankId,
                    bankName = bank.name,
                    config = config,
                    questions = built.questions,
                    answers = emptyMap(),
                    committedIds = emptySet(),
                    flaggedIds = emptySet(),
                    bookmarkedIds = bookmarks.intersect(built.questions.map { it.questionId }.toSet()),
                    currentIndex = 0,
                    startedAt = startedAt,
                    revision = 0,
                ),
            )
            startQuiz(
                bankId = bankId,
                bankName = bank.name,
                mode = PracticeMode.EXAM,
                questions = built.questions,
                config = config,
                bookmarkedIds = bookmarks,
                startIndex = 0,
                startedAt = startedAt,
                examDraftId = draftId,
                masteredIds = masteredIds,
            )
            QuizStartResult(true, warnings = built.warnings)
        } finally {
            startExamGuard.set(false)
        }
    }

    suspend fun resumeExam(bankId: Long): QuizStartResult {
        return try {
            val draft = repository.getExamDraft(bankId)
                ?: return QuizStartResult(false, "未找到未完成的考试")
            startQuiz(
                bankId = draft.bankId,
                bankName = draft.bankName,
                mode = PracticeMode.EXAM,
                questions = draft.questions,
                config = draft.config,
                bookmarkedIds = draft.bookmarkedIds,
                flaggedIds = draft.flaggedIds,
                startIndex = draft.currentIndex,
                answers = draft.answers,
                committedIds = draft.committedIds,
                startedAt = draft.startedAt,
                examDraftId = draft.draftId,
                draftRevision = draft.revision,
                lockedAt = draft.lockedAt,
                autoSubmitted = draft.autoSubmitted,
            )
            QuizStartResult(true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            QuizStartResult(false, "无法继续考试：${error.message ?: "进度读取失败"}")
        }
    }

    suspend fun discardExamDraft(draftId: String): Boolean = repository.discardExamDraft(draftId)

    private suspend fun attemptStatsFor(
        questions: List<QuizQuestion>,
    ): Map<Long, AttemptStats> = repository.statsFor(questions.map { it.questionId })
        .mapValues { (_, row) -> AttemptStats(row.totalCount, row.correctCount) }

    private suspend fun recentHistoryFor(
        questions: List<QuizQuestion>,
    ): Map<Long, List<Boolean>> = repository.recentHistoryFor(questions.map { it.questionId })

    private suspend fun mistakeReasonsFor(
        questions: List<QuizQuestion>,
    ): Map<Long, MistakeReason> = repository.mistakeReasonsFor(questions.map { it.questionId })

    private fun startQuiz(
        bankId: Long?,
        bankName: String,
        mode: PracticeMode,
        questions: List<QuizQuestion>,
        config: ExamConfig,
        bookmarkedIds: Set<Long> = emptySet(),
        flaggedIds: Set<Long> = emptySet(),
        startIndex: Int = 0,
        answers: Map<Long, String> = emptyMap(),
        committedIds: Set<Long> = emptySet(),
        answerViewedIds: Set<Long> = emptySet(),
        attemptStats: Map<Long, AttemptStats> = emptyMap(),
        roundStartedAt: Long = 0,
        startedAt: Long = clock.nowMillis(),
        examDraftId: String? = null,
        draftRevision: Long = 0,
        lockedAt: Long? = null,
        autoSubmitted: Boolean = false,
        eliminated: Map<Long, Set<String>> = emptyMap(),
        paperId: Long? = null,
        isStandaloneQuestion: Boolean = false,
        masteredIds: Set<Long> = emptySet(),
        sequenceSourceIndexByQuestionId: Map<Long, Int> = emptyMap(),
        recentHistory: Map<Long, List<Boolean>> = emptyMap(),
        mistakeReasons: Map<Long, MistakeReason> = emptyMap(),
    ) {
        examCountdownJob?.cancel()
        examCountdownJob = null
        autoSubmitRetryJob?.cancel()
        autoSubmitRetryJob = null
        examNavigation.clear()
        examDraftRevision = draftRevision
        notifiedCommitted.clear()
        _eliminatedOptions.value = eliminated
        val questionById = questions.associateBy { it.questionId }
        val initialOutcomes = committedIds.mapNotNull { id ->
            val q = questionById[id] ?: return@mapNotNull null
            id to Grader.gradeQuestion(q, answers[id], config.multiSelectRule).outcome
        }.toMap()
        _quizState.value = QuizUiState(
            active = true,
            lockedAt = lockedAt,
            autoSubmitted = autoSubmitted,
            sessionToken = ++sessionTokenCounter,
            bankId = bankId,
            bankName = bankName,
            mode = mode,
            questions = questions,
            config = config,
            answers = answers,
            bookmarkedIds = bookmarkedIds.intersect(questionById.keys),
            flaggedIds = flaggedIds.intersect(questionById.keys),
            committedIds = committedIds,
            answerViewedIds = answerViewedIds,
            attemptStats = attemptStats,
            currentIndex = startIndex.coerceIn(0, questions.lastIndex.coerceAtLeast(0)),
            startedAt = startedAt,
            roundStartedAt = roundStartedAt,
            examDraftId = examDraftId,
            paperId = paperId,
            isStandaloneQuestion = isStandaloneQuestion,
            masteredIds = masteredIds,
            sequenceSourceIndexByQuestionId = sequenceSourceIndexByQuestionId,
            recentHistory = recentHistory,
            mistakeReasons = mistakeReasons,
            questionById = questionById,
            outcomesByQuestionId = initialOutcomes,
        )
        scheduleExamCountdown(_quizState.value.sessionToken)
        rememberPracticeSession()
    }

    private fun scheduleExamCountdown(token: Long) {
        val initial = _quizState.value
        if (initial.lockedAt != null || initial.mode != PracticeMode.EXAM || initial.config.durationMinutes <= 0) return
        examCountdownJob?.cancel()
        examCountdownJob = scope.launch {
            while (isActive) {
                val state = _quizState.value
                if (!state.active || state.sessionToken != token) break
                if (QuizCountdown.state(state.startedAt, state.config.durationMinutes, clock.nowMillis()).expired) {
                    submitQuiz(token, autoSubmitted = true)
                    break
                }
                delay(1000L)
            }
        }
    }

    private fun examDraftSnapshot(state: QuizUiState, revision: Long): ExamDraftSnapshot? {
        val draftId = state.examDraftId ?: return null
        val bankId = state.bankId ?: return null
        if (state.mode != PracticeMode.EXAM || !state.active) return null
        return ExamDraftSnapshot(
            draftId = draftId,
            bankId = bankId,
            bankName = state.bankName,
            config = state.config,
            questions = state.questions,
            answers = state.answers,
            committedIds = state.committedIds,
            flaggedIds = state.flaggedIds,
            bookmarkedIds = state.bookmarkedIds,
            currentIndex = state.currentIndex,
            startedAt = state.startedAt,
            revision = revision,
            lockedAt = state.lockedAt,
            autoSubmitted = state.autoSubmitted,
        )
    }

    private fun saveExamProgress() {
        val state = _quizState.value
        if (state.mode != PracticeMode.EXAM) return rememberPracticeSession()
        if (!state.active) return
        val snapshot = examDraftSnapshot(state, ++examDraftRevision) ?: return
        examDraftWrites.trySend(PendingExamDraftWrite(state.sessionToken, snapshot))
    }

    private fun reportExamDraftSaveFailure(token: Long) {
        val state = _quizState.value
        if (state.active && state.sessionToken == token &&
            _submittingExamToken.value != token && leavingExamToken != token
        ) {
            onMessage("考试进度保存失败，请重试")
        }
    }

    private fun examIsBusy(state: QuizUiState): Boolean =
        state.mode == PracticeMode.EXAM &&
            (_submittingExamToken.value == state.sessionToken || leavingExamToken == state.sessionToken)

    private fun submitIfExamExpired(state: QuizUiState): Boolean {
        if (state.mode != PracticeMode.EXAM || !state.active ||
            !QuizCountdown.state(state.startedAt, state.config.durationMinutes, clock.nowMillis()).expired
        ) return false
        submitQuiz(state.sessionToken, autoSubmitted = true)
        return true
    }

    private fun QuizUiState.examRecord(question: QuizQuestion, outcome: QuestionOutcome?): ExamRecord? {
        val answer = answers[question.questionId] ?: return null
        if (!hasResponse(question) || (question.type == QuestionType.ESSAY && !EssayAnswer.isAssessed(answer))) return null
        return ExamRecord(
            questionId = question.questionId,
            bankId = question.bankId,
            answer = QuizSession.mapAnswerToOriginal(answer, question.labelMap),
            isCorrect = outcome == QuestionOutcome.CORRECT,
        )
    }

    suspend fun leaveExam(): Boolean {
        val state = _quizState.value
        if (!state.active || state.mode != PracticeMode.EXAM || examIsBusy(state)) return false
        val snapshot = examDraftSnapshot(state, ++examDraftRevision) ?: return false
        val token = state.sessionToken
        leavingExamToken = token
        examCountdownJob?.cancel()
        examCountdownJob = null
        autoSubmitRetryJob?.cancel()
        autoSubmitRetryJob = null
        var left = false
        try {
            val lockedRecords = if (state.strictExam) emptyList() else state.questions.mapNotNull { question ->
                if (question.questionId !in state.committedIds) return@mapNotNull null
                state.examRecord(question, outcomeFor(question.questionId))
            }
            if (!repository.saveExamDraft(snapshot, lockedRecords, clock.nowMillis())) error("考试进度已不存在")
            if (_quizState.value.sessionToken != token) return false
            _quizState.update { it.copy(active = false) }
            left = true
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            onMessage("考试进度保存失败：${error.message ?: "请重试"}")
            return false
        } finally {
            leavingExamToken = null
            if (!left && _quizState.value.sessionToken == token && _quizState.value.active) {
                scheduleExamCountdown(token)
            }
        }
    }

    fun isRevealed(questionId: Long): Boolean = _quizState.value.revealed(questionId)

    fun setExamPaperReviewVisible(visible: Boolean) {
        examPaperReviewVisible = visible
    }

    fun setReciting(reciting: Boolean) {
        _quizState.update { state ->
            if (!state.canSwitchRecite || examPaperReviewVisible || state.reciting == reciting) return@update state
            val answerState = AnswerState(state.answers, state.committedIds, state.answerViewedIds)
            val viewed = if (reciting) {
                state.currentQuestion?.let { QuizSession.viewAnswer(answerState, it.questionId) } ?: answerState
            } else answerState
            state.copy(reciting = reciting, answerViewedIds = viewed.answerViewedIds)
        }
        rememberPracticeSession()
    }

    fun needsConfirm(questionId: Long): Boolean {
        val state = _quizState.value
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId } ?: return false
        return QuizSession.needsConfirm(question.type, state.mode, state.config)
    }

    fun canCommit(questionId: Long): Boolean {
        val state = _quizState.value
        if (state.reciting && state.canSwitchRecite) return false
        val question = state.questionById[questionId] ?: return false
        if (question.type == QuestionType.FILL && question.acceptedAnswers.size > 1) {
            val parts = AnswerNormalizer.fillParts(state.answers[questionId].orEmpty())
            if (parts.size != question.acceptedAnswers.size || parts.any { it.isBlank() }) return false
        }
        return QuizSession.canCommit(
            state = AnswerState(state.answers, state.committedIds, state.answerViewedIds),
            questionId = questionId,
            mode = state.mode,
            config = state.config,
        )
    }

    fun attemptStatsFor(questionId: Long): AttemptStats =
        _quizState.value.attemptStats[questionId] ?: AttemptStats()

    fun selectAnswer(questionId: Long, rawAnswer: String) {
        val state = _quizState.value
        if (state.reciting && state.canSwitchRecite) return
        if (state.lockedAt != null || examIsBusy(state) || submitIfExamExpired(state)) return
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId } ?: return
        val before = AnswerState(state.answers, state.committedIds, state.answerViewedIds)
        if (QuizSession.isRevealed(before, questionId, state.mode, state.config)) {
            notifyCommittedOnce(questionId)
            return
        }
        val after = QuizSession.select(
            state = before,
            questionId = questionId,
            type = question.type,
            rawAnswer = rawAnswer,
            mode = state.mode,
            config = state.config,
        )
        val committedNow = questionId in after.committedIds
        val updatedOutcome = if (committedNow) {
            Grader.gradeQuestion(question, after.answers[questionId], state.config.multiSelectRule).outcome
        } else null
        _quizState.update {
            it.copy(
                answers = after.answers,
                committedIds = after.committedIds,
                outcomesByQuestionId = if (updatedOutcome != null) {
                    it.outcomesByQuestionId + (questionId to updatedOutcome)
                } else {
                    it.outcomesByQuestionId
                },
            )
        }
        _eliminatedOptions.update { clearEliminatedOption(it, questionId, rawAnswer) }
        saveExamProgress()
        if (committedNow && questionId !in before.committedIds) {
            onCommitted(state, question, after.answers[questionId].orEmpty())
        }
    }

    fun setFillAnswer(questionId: Long, text: String) {
        val state = _quizState.value
        if (state.reciting && state.canSwitchRecite) return
        if (state.lockedAt != null || examIsBusy(state) || submitIfExamExpired(state)) return
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId } ?: return
        val before = AnswerState(state.answers, state.committedIds, state.answerViewedIds)
        if (QuizSession.isRevealed(before, questionId, state.mode, state.config) ||
            (question.type == QuestionType.ESSAY && (questionId in state.essayRevealedIds ||
                EssayAnswer.isAssessed(state.answers[questionId].orEmpty())))
        ) {
            notifyCommittedOnce(questionId)
            return
        }
        val storedText = if (question.type == QuestionType.ESSAY) EssayAnswer.pending(text) else text
        val after = QuizSession.setText(before, questionId, storedText, state.mode, state.config)
        _quizState.update { it.copy(answers = after.answers) }
        saveExamProgress()
    }

    fun commitAnswer(questionId: Long) {
        val state = _quizState.value
        if (state.reciting && state.canSwitchRecite) return
        if (state.lockedAt != null || examIsBusy(state) || submitIfExamExpired(state)) return
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId } ?: return
        if (question.type == QuestionType.ESSAY || !canCommit(questionId)) return
        val before = AnswerState(state.answers, state.committedIds, state.answerViewedIds)
        val after = QuizSession.commit(before, questionId, state.mode, state.config) ?: return
        val outcome = Grader.gradeQuestion(question, after.answers[questionId], state.config.multiSelectRule).outcome
        _quizState.update {
            it.copy(
                answers = after.answers,
                committedIds = after.committedIds,
                outcomesByQuestionId = it.outcomesByQuestionId + (questionId to outcome),
            )
        }
        saveExamProgress()
        onCommitted(state, question, after.answers[questionId].orEmpty())
    }

    fun revealEssay(questionId: Long) {
        val state = _quizState.value
        if (state.strictExam || state.lockedAt != null || state.reciting || examIsBusy(state) || submitIfExamExpired(state)) return
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId }
        if (question?.type != QuestionType.ESSAY) return
        _quizState.update { it.copy(essayRevealedIds = it.essayRevealedIds + questionId) }
    }

    fun assessEssay(questionId: Long, correct: Boolean) {
        val state = _quizState.value
        if (!state.active || state.reciting || questionId in state.committedIds || examIsBusy(state)) return
        if (state.lockedAt != null) {
            if (state.pendingEssays.firstOrNull()?.questionId != questionId) return
        } else if (state.strictExam || questionId !in state.essayRevealedIds || submitIfExamExpired(state)) return
        val question = (state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId })
            ?.takeIf { it.type == QuestionType.ESSAY } ?: return
        val answer = EssayAnswer.encode(EssayAnswer.text(state.answers[questionId].orEmpty()), correct)
        val outcome = if (correct) QuestionOutcome.CORRECT else QuestionOutcome.WRONG
        _quizState.update {
            it.copy(
                answers = it.answers + (questionId to answer),
                committedIds = it.committedIds + questionId,
                outcomesByQuestionId = it.outcomesByQuestionId + (questionId to outcome),
            )
        }
        saveExamProgress()
        onCommitted(state, question, answer)
    }

    fun retryQuestion(questionId: Long) {
        val state = _quizState.value
        if (state.mode == PracticeMode.EXAM) return
        val after = QuizSession.retry(AnswerState(state.answers, state.committedIds, state.answerViewedIds), questionId)
        _quizState.update {
            it.copy(
                answers = after.answers,
                committedIds = after.committedIds,
                answerViewedIds = after.answerViewedIds,
                essayRevealedIds = it.essayRevealedIds - questionId,
                outcomesByQuestionId = it.outcomesByQuestionId - questionId,
            )
        }
        notifiedCommitted.remove(questionId)
        _eliminatedOptions.update { clearEliminatedForQuestion(it, questionId) }
        rememberPracticeSession()
    }

    fun toggleEliminated(questionId: Long, optionKey: String) {
        val state = _quizState.value
        if (state.reciting && state.canSwitchRecite) return
        if (state.lockedAt != null || examIsBusy(state) || state.revealed(questionId)) return
        val key = normalizeEliminationKey(optionKey)
        val question = state.questionById[questionId] ?: return
        val answer = state.answers[questionId].orEmpty()
        if (key !in _eliminatedOptions.value[questionId].orEmpty()) {
            val remaining = when (question.type) {
                QuestionType.MULTI, QuestionType.SINGLE -> AnswerNormalizer.lettersIn(answer)
                    .filterNot { it == key }.sorted().joinToString("")
                QuestionType.JUDGE -> if (answer == key) "" else answer
                else -> return
            }
            if (remaining != answer) {
                _quizState.update { it.copy(answers = it.answers + (questionId to remaining)) }
            }
        }
        _eliminatedOptions.update { toggleEliminatedOption(it, questionId, key) }
        saveExamProgress()
    }

    fun replaceQuestionInSession(question: Question) {
        _quizState.update { state ->
            if (state.mode == PracticeMode.EXAM) return@update state
            val index = state.questions.indexOfFirst { it.questionId == question.id }
            if (index < 0) return@update state
            val old = state.questions[index]
            val replacement = OptionShuffler.toQuizQuestion(question, old.points, shuffleOptions = false)
            val answerChanged =
                AnswerNormalizer.normalizeForStorage(replacement.type, replacement.correctAnswer) !=
                    AnswerNormalizer.normalizeForStorage(old.type, old.correctAnswer) ||
                    replacement.type != old.type || replacement.acceptedAnswers != old.acceptedAnswers
            val questions = state.questions.toMutableList().also { it[index] = replacement }
            val updatedAnswers = if (answerChanged) {
                state.answers - question.id
            } else {
                val existing = state.answers[question.id]
                if (existing != null && old.labelMap.isNotEmpty()) {
                    state.answers + (question.id to QuizSession.mapAnswerToOriginal(existing, old.labelMap))
                } else {
                    state.answers
                }
            }
            val updatedCommitted = if (answerChanged) state.committedIds - question.id else state.committedIds
            val updatedOutcomes = when {
                answerChanged -> state.outcomesByQuestionId - question.id
                question.id in updatedCommitted -> state.outcomesByQuestionId + (
                    question.id to Grader.gradeQuestion(replacement, updatedAnswers[question.id], state.config.multiSelectRule).outcome
                    )
                else -> state.outcomesByQuestionId
            }
            state.copy(
                questions = questions,
                answers = updatedAnswers,
                committedIds = updatedCommitted,
                essayRevealedIds = if (answerChanged) state.essayRevealedIds - question.id else state.essayRevealedIds,
                answerViewedIds = when {
                    answerChanged && state.reciting && state.currentQuestion?.questionId == question.id -> state.answerViewedIds + question.id
                    answerChanged -> state.answerViewedIds - question.id
                    else -> state.answerViewedIds
                },
                questionById = state.questionById + (question.id to replacement),
                outcomesByQuestionId = updatedOutcomes,
            )
        }
        _eliminatedOptions.update { current ->
            if (question.id in current) current - question.id else current
        }
    }

    fun leaveQuiz() {
        examCountdownJob?.cancel()
        examCountdownJob = null
        autoSubmitRetryJob?.cancel()
        autoSubmitRetryJob = null
        val state = _quizState.value
        val bankId = state.bankId
        if (state.active && state.tracksSequencePosition && bankId != null) {
            val indexToSave = state.sequenceSourceIndex()
            val now = clock.nowMillis()
            scope.launch {
                try {
                    sequenceProgressMutex.withLock {
                        repository.saveSequencePosition(bankId, indexToSave, now)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("QuizExamCoordinator", "leaveQuiz failed to save sequence position", e)
                    onMessage("练习进度保存失败")
                }
            }
        }
        rememberPracticeSession()
        _quizState.update { it.copy(active = false) }
    }

    private fun rememberPracticeSession() {
        val state = _quizState.value
        if (!state.active || state.isStandaloneQuestion || state.mode == PracticeMode.EXAM || state.mode == PracticeMode.FLASHCARD) return
        val descriptor = PracticeSessionDescriptor(
            mode = state.mode,
            bankId = state.bankId,
            bankName = state.bankName,
            paperId = state.paperId,
            questionIds = practiceOrder,
            shuffleSeed = practiceSeed,
            currentId = state.currentQuestion?.questionId,
            roundStartedAt = state.roundStartedAt,
            answers = state.answers,
            committedIds = state.committedIds,
            viewedIds = state.answerViewedIds,
            flaggedIds = state.flaggedIds,
            eliminated = _eliminatedOptions.value,
            versions = practiceVersions,
            currentIndex = state.currentIndex,
            updatedAt = clock.nowMillis(),
        )
        dismissedPractice = null
        _lastPracticeSession.value = descriptor
        practiceSessionStore.save(descriptor)
    }

    fun undoDismissPractice() {
        val previous = dismissedPractice ?: return
        if (_lastPracticeSession.value != null) return
        dismissedPractice = null
        _lastPracticeSession.value = previous
        practiceSessionStore.save(previous)
    }

    fun dismissLastPractice() {
        dismissedPractice = _lastPracticeSession.value
        practiceSessionStore.clear()
        _lastPracticeSession.value = null
    }

    fun clearLastPracticeIfBank(bankId: Long) {
        if (_lastPracticeSession.value?.bankId == bankId) dismissLastPractice()
    }

    fun clearIfBank(bankId: Long) {
        val currentQuiz = _quizState.value
        if (currentQuiz.bankId == bankId) {
            examCountdownJob?.cancel()
            examCountdownJob = null
            autoSubmitRetryJob?.cancel()
            autoSubmitRetryJob = null
            examNavigation.clear()
            currentQuiz.questions.forEach { noteDrafts.remove(it.questionId) }
            _eliminatedOptions.value = emptyMap()
            _quizState.value = QuizUiState()
        }
        if (_lastResult.value?.bankId == bankId) {
            _lastResult.value = null
        }
        val detail = _examHistoryDetail.value.detail
        if (detail?.bankId == bankId) {
            examHistoryDetailSeq.incrementAndGet()
            _examHistoryDetail.value = ExamHistoryDetailState()
        }
        val reviewSessionId = _examPaperReview.value.sessionId
        if (reviewSessionId != 0L) {
            val matchesHistory = _examHistory.value.entries.any { it.sessionId == reviewSessionId && it.bankId == bankId }
            val matchesDetail = detail?.sessionId == reviewSessionId && detail.bankId == bankId
            if (matchesHistory || matchesDetail || detail == null) {
                examPaperReviewSeq.incrementAndGet()
                _examPaperReview.value = ExamPaperReviewState()
            }
        }
        clearLastPracticeIfBank(bankId)
    }

    suspend fun resumeLastPractice(): QuizStartResult {
        val descriptor = _lastPracticeSession.value
            ?: return QuizStartResult(false, "没有可继续的练习")
        return when (descriptor.mode) {
            PracticeMode.SEQUENCE -> {
                val bankId = descriptor.bankId
                if (bankId == null) QuizStartResult(false, "练习对应的题库不存在")
                else startSequenceQuiz(bankId)
            }
            PracticeMode.PAPER -> {
                val paperId = descriptor.paperId
                if (paperId == null) QuizStartResult(false, "真题卷不存在")
                else startPastPaperQuiz(paperId, resumeFrom = descriptor)
            }
            PracticeMode.WRONG, PracticeMode.FAVORITE, PracticeMode.TOPIC, PracticeMode.RECITE ->
                resumeQuestionSetPractice(descriptor)
            else -> QuizStartResult(false, "该练习不支持继续")
        }
    }

    private suspend fun resumeQuestionSetPractice(
        descriptor: PracticeSessionDescriptor,
    ): QuizStartResult {
        val rows = repository.getQuestionsByIds(descriptor.questionIds)
        val byId = rows.associateBy { it.id }
        val allQuestions = descriptor.questionIds.mapNotNull { byId[it] }
        if (allQuestions.isEmpty()) {
            dismissLastPractice()
            return QuizStartResult(false, "练习中的题目已被删除")
        }
        val masteredIds = repository.getMasteredQuestionIds()
        val questions = filterMasteredQuestions(allQuestions, masteredIds)
        if (questions.isEmpty()) return QuizStartResult(false, MASTERED_EMPTY_MESSAGE)
        val seed = descriptor.shuffleSeed ?: newPracticeSeed()
        val quizQuestions = buildPracticeQuestions(questions, seed)
        val favoriteIds = repository.getAllFavoriteIds()
        launchPracticeQuiz(
            bankId = descriptor.bankId,
            bankName = descriptor.bankName,
            mode = descriptor.mode,
            questions = questions,
            masteredIds = masteredIds,
            bookmarkedIds = favoriteIds,
            seed = seed,
            resume = descriptor,
            startIndex = descriptor.resumeIndexIn(quizQuestions),
            preBuiltQuizQuestions = quizQuestions,
        )
        return QuizStartResult(true)
    }

    private fun PracticeSessionDescriptor.resumeIndexIn(questions: List<QuizQuestion>): Int {
        val indexById = questions.mapIndexed { index, question -> question.questionId to index }.toMap()
        val savedIndex = currentIndex.coerceIn(0, questionIds.size)
        // 题目被删除时先找下一道仍存在的题，再回退到前一道。
        return questionIds.asSequence().drop(savedIndex).firstNotNullOfOrNull(indexById::get)
            ?: questionIds.subList(0, savedIndex).asReversed().firstNotNullOfOrNull(indexById::get)
            ?: currentIndex.coerceIn(0, questions.lastIndex)
    }

    suspend fun sequenceRoundComplete(bankId: Long): Boolean {
        val progress = repository.getSequenceProgress(bankId) ?: return false
        val mastered = if (shouldSkipMastered()) repository.getMasteredQuestionIds() else emptySet()
        val eligibleIds = repository.getQuestions(bankId).asSequence()
            .map { it.id }
            .filterNot { it in mastered }
            .toSet()
        if (eligibleIds.isEmpty()) return false
        val answeredEligible = repository.getSequenceRoundAttempts(bankId, progress.roundStartedAt)
            .asSequence()
            .map { it.questionId }
            .filter { it in eligibleIds }
            .distinct()
            .count()
        return answeredEligible >= eligibleIds.size
    }

    suspend fun restartSequenceRound(bankId: Long) {
        repository.startNewRound(bankId, clock.nowMillis())
        onMessage("已开始新一轮练习")
    }

    fun countdownState(): CountdownState {
        val state = _quizState.value
        return QuizCountdown.state(state.startedAt, state.config.durationMinutes, clock.nowMillis())
    }

    private fun notifyCommittedOnce(questionId: Long) {
        if (notifiedCommitted.add(questionId)) {
            onMessage("本题已作答")
        }
    }

    private fun onCommitted(state: QuizUiState, question: QuizQuestion, answer: String) {
        val isCorrect = Grader.gradeQuestion(
            question = question,
            answer = answer,
            multiSelectRule = state.config.multiSelectRule,
        ).outcome == QuestionOutcome.CORRECT
        val effectiveCorrect = isCorrect && question.questionId !in state.answerViewedIds
        _quizState.update { current ->
            if (current.sessionToken != state.sessionToken) return@update current
            val stats = current.attemptStats[question.questionId] ?: AttemptStats()
            val updatedHistory = (current.recentHistory[question.questionId].orEmpty() + effectiveCorrect).takeLast(5)
            current.copy(
                attemptStats = current.attemptStats + (
                    question.questionId to AttemptStats(
                        total = stats.total + 1,
                        correct = stats.correct + if (effectiveCorrect) 1 else 0,
                    )
                    ),
                recentHistory = current.recentHistory + (question.questionId to updatedHistory),
            )
        }
        if (state.mode == PracticeMode.EXAM) return
        val commit = PracticeCommit(
            bankId = state.bankId ?: question.bankId,
            mode = state.mode,
            questionId = question.questionId,
            questionBankId = question.bankId,
            answer = QuizSession.mapAnswerToOriginal(answer, question.labelMap),
            isCorrect = isCorrect,
            currentIndex = state.sequenceSourceIndex().takeIf { state.tracksSequencePosition },
            answeredAt = clock.nowMillis(),
            roundStartedAt = state.roundStartedAt,
            answerViewed = question.questionId in state.answerViewedIds,
            reviewZone = flashcardZone,
        )
        scope.launch {
            try {
                sequenceProgressMutex.withLock {
                    repository.commitPracticeAnswer(commit)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("QuizExamCoordinator", "onCommitted failed to persist answer", e)
                onMessage("作答记录保存失败")
            }
        }
    }

    fun toggleCurrentFlag() {
        val current = _quizState.value
        if (examIsBusy(current)) return
        val questionId = current.currentQuestion?.questionId ?: return
        _quizState.update { state ->
            val updated = if (questionId in state.flaggedIds) {
                state.flaggedIds - questionId
            } else {
                state.flaggedIds + questionId
            }
            state.copy(flaggedIds = updated)
        }
        saveExamProgress()
    }

    fun toggleCurrentBookmark() {
        val current = _quizState.value
        if (examIsBusy(current)) return
        val questionId = current.currentQuestion?.questionId ?: return
        val token = current.sessionToken
        val wasBookmarked = questionId in current.bookmarkedIds
        val targetBookmarked = !wasBookmarked
        val seq = bookmarkSeq.getOrPut(questionId) { AtomicLong(0L) }.incrementAndGet()
        _quizState.update { state ->
            if (state.sessionToken != token || examIsBusy(state)) return@update state
            state.copy(
                bookmarkedIds = if (targetBookmarked) {
                    state.bookmarkedIds + questionId
                } else {
                    state.bookmarkedIds - questionId
                },
            )
        }
        scope.launch {
            val isFavorite = try {
                bookmarkMutex.withLock {
                    repository.toggleFavorite(questionId, clock.nowMillis())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "toggleCurrentBookmark failed", error)
                if (bookmarkSeq[questionId]?.get() == seq) {
                    _quizState.update { state ->
                        if (state.sessionToken != token) return@update state
                        state.copy(
                            bookmarkedIds = if (wasBookmarked) {
                                state.bookmarkedIds + questionId
                            } else {
                                state.bookmarkedIds - questionId
                            },
                        )
                    }
                    onMessage("收藏操作失败，请重试")
                }
                return@launch
            }
            if (bookmarkSeq[questionId]?.get() != seq) return@launch
            _quizState.update { state ->
                if (state.sessionToken != token || examIsBusy(state)) return@update state
                state.copy(
                    bookmarkedIds = if (isFavorite) {
                        state.bookmarkedIds + questionId
                    } else {
                        state.bookmarkedIds - questionId
                    },
                )
            }
            if (_quizState.value.sessionToken == token) saveExamProgress()
            onMessage(if (isFavorite) "已收藏" else "已取消收藏")
        }
    }

    fun setMistakeReason(questionId: Long, reason: MistakeReason?) {
        val current = _quizState.value
        val token = current.sessionToken
        val previous = current.mistakeReasons[questionId]
        if (previous == reason) return
        val seq = mistakeReasonSeq.getOrPut(questionId) { AtomicLong(0L) }.incrementAndGet()
        _quizState.update { state ->
            if (state.sessionToken != token) return@update state
            val updated = if (reason == null) {
                state.mistakeReasons - questionId
            } else {
                state.mistakeReasons + (questionId to reason)
            }
            state.copy(mistakeReasons = updated)
        }
        scope.launch {
            val saved = try {
                // 串行等待同题的 commitPracticeAnswer 落库，避免 UPDATE 早于 INSERT 导致错因静默丢失
                sequenceProgressMutex.withLock {
                    repository.setMistakeReason(questionId, reason)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("QuizExamCoordinator", "setMistakeReason failed", e)
                false
            }
            if (!saved && mistakeReasonSeq[questionId]?.get() == seq) {
                _quizState.update { state ->
                    if (state.sessionToken != token) return@update state
                    val reverted = if (previous == null) {
                        state.mistakeReasons - questionId
                    } else {
                        state.mistakeReasons + (questionId to previous)
                    }
                    state.copy(mistakeReasons = reverted)
                }
                onMessage("错因保存失败，请重试")
            }
        }
    }

    fun toggleCurrentMastered() {
        val questionId = _quizState.value.currentQuestion?.questionId ?: return
        toggleMastered(questionId)
    }

    fun toggleMastered(questionId: Long) {
        val current = _quizState.value
        if (current.mode == PracticeMode.EXAM || examIsBusy(current)) return
        val wasMastered = questionId in current.masteredIds
        val targetMastered = !wasMastered
        val token = current.sessionToken
        val seq = masteredSeq.getOrPut(questionId) { AtomicLong(0L) }.incrementAndGet()
        _quizState.update { state ->
            if (state.sessionToken != token) return@update state
            state.copy(
                masteredIds = if (targetMastered) state.masteredIds + questionId else state.masteredIds - questionId,
            )
        }
        scope.launch {
            val saved = try {
                masteredMutex.withLock {
                    if (targetMastered) {
                        repository.markQuestionMastered(questionId, clock.nowMillis())
                    } else {
                        repository.unmarkQuestionMastered(questionId)
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("QuizExamCoordinator", "toggleMastered failed", e)
                false
            }
            if (masteredSeq[questionId]?.get() != seq) return@launch
            if (!saved) {
                _quizState.update { state ->
                    if (state.sessionToken != token) return@update state
                    state.copy(
                        masteredIds = if (wasMastered) state.masteredIds + questionId else state.masteredIds - questionId,
                    )
                }
                onMessage("操作失败，请重试")
                return@launch
            }
            val latest = _quizState.value
            if (latest.sessionToken == token) {
                onMessage(if (targetMastered) "已斩题，后续刷题自动跳过" else "已恢复练习")
                if (targetMastered && latest.currentQuestion?.questionId == questionId) {
                    nextQuestion()
                }
            }
        }
    }

    fun goToQuestion(index: Int, fromPager: Boolean = false) {
        val state = _quizState.value
        if (examIsBusy(state)) return
        if (state.questions.isEmpty()) return
        val target = index.coerceIn(0, state.questions.lastIndex)
        if (target == state.currentIndex) return
        _quizState.update { current ->
            val answerState = AnswerState(current.answers, current.committedIds, current.answerViewedIds)
            val viewed = if (current.canSwitchRecite && current.reciting) {
                QuizSession.viewAnswer(answerState, current.questions[target].questionId)
            } else answerState
            current.copy(currentIndex = target, answerViewedIds = viewed.answerViewedIds)
        }
        saveExamProgress()
        persistSequenceProgress()
        if (!fromPager) _pagerJump.update { it + 1 }
    }

    fun nextQuestion() {
        val state = _quizState.value
        if (state.currentIndex < state.questions.lastIndex) {
            goToQuestion(state.currentIndex + 1)
        }
    }

    fun previousQuestion() {
        val state = _quizState.value
        if (state.currentIndex > 0) {
            goToQuestion(state.currentIndex - 1)
        }
    }

    private fun persistSequenceProgress() {
        val state = _quizState.value
        val bankId = state.bankId ?: return
        if (!state.tracksSequencePosition) return
        val indexToSave = state.sequenceSourceIndex()
        val now = clock.nowMillis()
        scope.launch {
            try {
                sequenceProgressMutex.withLock {
                    repository.saveSequencePosition(bankId, indexToSave, now)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("QuizExamCoordinator", "persistSequenceProgress failed", e)
            }
        }
    }

    fun submitQuiz(sessionToken: Long, autoSubmitted: Boolean = false) {
        val state = _quizState.value
        if (!state.active || state.sessionToken != sessionToken || state.mode != PracticeMode.EXAM || examIsBusy(state)) return
        if (state.pendingEssays.isNotEmpty()) {
            if (state.lockedAt != null) return
            val now = clock.nowMillis().coerceAtLeast(state.startedAt)
            val expired = QuizCountdown.state(state.startedAt, state.config.durationMinutes, now).expired
            val locked = state.copy(lockedAt = now, autoSubmitted = autoSubmitted || expired)
            val snapshot = examDraftSnapshot(locked, ++examDraftRevision) ?: return
            // 收卷状态写入草稿后才允许看参考答案，恢复时也不能再修改原作答。
            _submittingExamToken.value = sessionToken
            scope.launch {
                try {
                    check(repository.saveExamDraft(snapshot))
                    if (_quizState.value.sessionToken == sessionToken) {
                        examCountdownJob?.cancel()
                        _quizState.value = locked
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w("QuizExamCoordinator", "无法保存收卷状态", e)
                    onMessage("收卷保存失败，原作答仍在，请重试交卷")
                } finally {
                    _submittingExamToken.compareAndSet(sessionToken, null)
                }
            }
            return
        }
        submitQuizInternal(sessionToken, autoSubmitted || state.autoSubmitted, retryAttempt = 0)
    }

    private fun submitQuizInternal(sessionToken: Long, autoSubmitted: Boolean, retryAttempt: Int) {
        val initial = _quizState.value
        if (!initial.active || initial.sessionToken != sessionToken ||
            initial.mode != PracticeMode.EXAM || initial.questions.isEmpty() || leavingExamToken == sessionToken
        ) return
        val initialDraftId = initial.examDraftId ?: run {
            onMessage("交卷失败：考试进度不存在")
            return
        }

        autoSubmitRetryJob?.cancel()
        autoSubmitRetryJob = null
        _submittingExamToken.value = sessionToken
        examSubmissions.submit(sessionToken) { markCommitted ->
            val current = _quizState.value
            if (!current.active || current.sessionToken != sessionToken ||
                current.mode != PracticeMode.EXAM || current.questions.isEmpty() || leavingExamToken == sessionToken
            ) return@submit
            val draftId = current.examDraftId ?: initialDraftId
            var submittedAutomatically = autoSubmitted
            try {
                val now = current.lockedAt ?: clock.nowMillis()
                val expired = QuizCountdown.state(current.startedAt, current.config.durationMinutes, now).expired
                submittedAutomatically = autoSubmitted || expired
                val elapsedMillis = (now - current.startedAt).coerceAtLeast(0L)
                val durationMillis = if (current.config.durationMinutes > 0) {
                    elapsedMillis.coerceAtMost(current.config.durationMinutes.toLong() * 60_000L)
                } else elapsedMillis
                val grading = Grader.grade(current.questions, current.answers, current.config)
                val records = current.questions.mapNotNull { question ->
                    current.examRecord(question, grading.outcomes[question.questionId]?.outcome)
                }
                withContext(NonCancellable) {
                    val sessionId = repository.submitExamSession(
                        SessionSnapshot(
                            bankId = current.bankId,
                            bankName = current.bankName,
                            mode = current.mode,
                            config = current.config,
                            questions = current.questions,
                            answers = current.answers,
                            flaggedIds = current.flaggedIds,
                            bookmarkedIds = current.bookmarkedIds,
                            startedAt = current.startedAt,
                            endedAt = now,
                            grading = grading,
                        ),
                        records,
                        draftId,
                        flashcardZone,
                    )
                    markCommitted()
                    if (_quizState.value.sessionToken == sessionToken) {
                        _lastResult.value = ResultUiState(
                            sessionId = sessionId,
                            grading = grading,
                            bankId = current.bankId,
                            bankName = current.bankName,
                            mode = current.mode,
                            durationSeconds = durationMillis / 1000,
                            config = current.config,
                            questions = current.questions,
                            answers = current.answers,
                            autoSubmitted = submittedAutomatically,
                        )
                        _quizState.update { it.copy(active = false, autoSubmitted = submittedAutomatically) }
                        examNavigation.publish(sessionToken)
                        examCountdownJob?.cancel()
                        examCountdownJob = null
                        autoSubmitRetryJob?.cancel()
                        autoSubmitRetryJob = null
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val latest = _quizState.value
                if (latest.sessionToken == sessionToken && latest.active) {
                    val detail = error.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                    if (submittedAutomatically && retryAttempt < MAX_AUTO_SUBMIT_RETRIES) {
                        onMessage("自动交卷失败，正在重试（${retryAttempt + 1}/$MAX_AUTO_SUBMIT_RETRIES）：$detail")
                        scheduleAutoSubmitRetry(sessionToken, retryAttempt + 1)
                    } else if (submittedAutomatically) {
                        onMessage("自动交卷失败，请手动点击交卷重试：$detail")
                    } else {
                        onMessage("交卷失败：$detail")
                    }
                }
            }
        }.invokeOnCompletion { _submittingExamToken.compareAndSet(sessionToken, null) }
    }

    private fun scheduleAutoSubmitRetry(sessionToken: Long, nextAttempt: Int) {
        autoSubmitRetryJob?.cancel()
        val backoffMs = (AUTO_SUBMIT_INITIAL_BACKOFF_MS shl (nextAttempt - 1).coerceAtMost(3))
            .coerceAtMost(AUTO_SUBMIT_MAX_BACKOFF_MS)
        autoSubmitRetryJob = scope.launch {
            delay(backoffMs)
            val state = _quizState.value
            if (!state.active || state.sessionToken != sessionToken || leavingExamToken == sessionToken) return@launch
            submitQuizInternal(sessionToken, autoSubmitted = true, retryAttempt = nextAttempt)
        }
    }

    fun clearLastResult() {
        _lastResult.value = null
    }

    fun refreshExamHistory() {
        if (_examHistory.value.loading) return
        val seq = examHistorySeq.incrementAndGet()
        _examHistory.update { it.copy(loading = true, failed = false) }
        scope.launch {
            try {
                val entries = repository.getExamHistory()
                if (examHistorySeq.get() == seq) {
                    _examHistory.value = ExamHistoryState(entries = entries)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "getExamHistory failed", error)
                if (examHistorySeq.get() == seq) {
                    _examHistory.update { state -> state.copy(loading = false, failed = true) }
                }
            }
        }
    }

    fun deleteExamHistory(sessionId: Long) {
        val seq = examHistorySeq.incrementAndGet()
        scope.launch {
            try {
                repository.deleteExamHistory(sessionId)
                val entries = repository.getExamHistory()
                if (examHistorySeq.get() == seq) {
                    _examHistory.value = ExamHistoryState(entries = entries)
                }
                if (_examHistoryDetail.value.sessionId == sessionId) {
                    examHistoryDetailSeq.incrementAndGet()
                    _examHistoryDetail.value = ExamHistoryDetailState()
                }
                if (_examPaperReview.value.sessionId == sessionId) {
                    examPaperReviewSeq.incrementAndGet()
                    _examPaperReview.value = ExamPaperReviewState()
                }
                onMessage("已删除该条模考记录")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "deleteExamHistory failed: sessionId=$sessionId", error)
                onMessage("删除模考记录失败：${error.message ?: "请重试"}")
            }
        }
    }

    fun clearExamHistory() {
        val seq = examHistorySeq.incrementAndGet()
        scope.launch {
            try {
                repository.clearExamHistory()
                val entries = repository.getExamHistory()
                if (examHistorySeq.get() == seq) {
                    _examHistory.value = ExamHistoryState(entries = entries)
                }
                examHistoryDetailSeq.incrementAndGet()
                _examHistoryDetail.value = ExamHistoryDetailState()
                examPaperReviewSeq.incrementAndGet()
                _examPaperReview.value = ExamPaperReviewState()
                onMessage("已清空模考历史")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "clearExamHistory failed", error)
                onMessage("清空模考历史失败：${error.message ?: "请重试"}")
            }
        }
    }

    fun loadExamHistoryDetail(sessionId: Long) {
        val current = _examHistoryDetail.value
        if (current.sessionId == sessionId && current.loading) return
        val seq = examHistoryDetailSeq.incrementAndGet()
        _examHistoryDetail.value = ExamHistoryDetailState(
            sessionId = sessionId,
            loading = true,
            detail = current.detail?.takeIf { current.sessionId == sessionId },
        )
        scope.launch {
            val state = try {
                ExamHistoryDetailState(sessionId = sessionId, detail = repository.getExamHistoryDetail(sessionId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "getExamHistoryDetail failed: sessionId=$sessionId", error)
                ExamHistoryDetailState(sessionId = sessionId, failed = true)
            }
            if (examHistoryDetailSeq.get() == seq && _examHistoryDetail.value.sessionId == sessionId) {
                _examHistoryDetail.value = state
            }
        }
    }

    fun loadExamPaperReview(sessionId: Long) {
        val current = _examPaperReview.value
        if (current.sessionId == sessionId && current.loading) return
        val seq = examPaperReviewSeq.incrementAndGet()
        _examPaperReview.value = ExamPaperReviewState(
            sessionId = sessionId,
            loading = true,
            review = current.review?.takeIf { current.sessionId == sessionId },
        )
        scope.launch {
            val state = try {
                ExamPaperReviewState(sessionId = sessionId, review = repository.getExamPaperReview(sessionId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("QuizExamCoordinator", "getExamPaperReview failed: sessionId=$sessionId", error)
                ExamPaperReviewState(sessionId = sessionId, failed = true)
            }
            if (examPaperReviewSeq.get() == seq && _examPaperReview.value.sessionId == sessionId) {
                _examPaperReview.value = state
            }
        }
    }

    private companion object {
        const val MAX_AUTO_SUBMIT_RETRIES = 4
        const val AUTO_SUBMIT_INITIAL_BACKOFF_MS = 2_000L
        const val AUTO_SUBMIT_MAX_BACKOFF_MS = 15_000L
    }

    fun outcomeFor(questionId: Long): QuestionOutcome {
        val state = _quizState.value
        if (questionId in state.committedIds) {
            state.outcomesByQuestionId[questionId]?.let { return it }
        }
        val question = state.questionById[questionId] ?: state.questions.firstOrNull { it.questionId == questionId }
            ?: return QuestionOutcome.UNANSWERED
        return Grader.gradeQuestion(
            question = question,
            answer = state.answers[questionId],
            multiSelectRule = state.config.multiSelectRule,
        ).outcome
    }

    fun gradeCurrent(): GradingResult? {
        val state = _quizState.value
        if (state.questions.isEmpty()) return null
        return Grader.grade(state.questions, state.answers, state.config)
    }

    private fun buildPracticeQuestions(questions: List<Question>, seed: Long): List<QuizQuestion> =
        questions.map { question ->
            if (seed == 0L) OptionShuffler.toQuizQuestion(question, 1.0)
            else OptionShuffler.shuffleDeterministic(question, 1.0, seed)
        }
}
