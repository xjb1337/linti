package com.xjb.linti.data.repo

import androidx.room.withTransaction
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.images.QuestionImageCleaner
import com.xjb.linti.data.db.QuestionImageEntity
import com.xjb.linti.domain.QuestionImage
import kotlinx.coroutines.flow.combine
import com.xjb.linti.data.backup.BackupArchive
import com.xjb.linti.data.share.BankShareArchive
import com.xjb.linti.data.share.BankShareExportResult
import com.xjb.linti.data.share.BankShareImportResult
import com.xjb.linti.data.share.BankSharePayload
import com.xjb.linti.data.share.SharedChapter
import com.xjb.linti.data.share.SharedPastPaper
import com.xjb.linti.data.share.SharedPastPaperItem
import com.xjb.linti.data.share.SharedQuestion
import com.xjb.linti.data.share.SharedQuestionGroup
import com.xjb.linti.data.backup.backupImageReferences
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.io.File
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.backup.BackupImportReview
import com.xjb.linti.data.backup.BackupPayload
import com.xjb.linti.data.db.AttemptStatRow
import com.xjb.linti.data.db.AttemptSeed
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.BankQuestionSummaryRow
import com.xjb.linti.data.db.BankStatsRow
import com.xjb.linti.data.db.FlashcardReviewEntity
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.ExamDraftCodec
import com.xjb.linti.data.db.ExamDraftSnapshot
import com.xjb.linti.data.db.ExamPaperCodec
import com.xjb.linti.data.db.ImportJobEntity
import com.xjb.linti.data.db.ImportReviewCodec
import com.xjb.linti.data.db.ImportReviewDraftChunkEntity
import com.xjb.linti.data.db.ImportReviewDraftEntity
import com.xjb.linti.data.db.ImportReviewDraftLookup
import com.xjb.linti.data.db.ImportReviewDraftManifestEntity
import com.xjb.linti.data.db.ImportReviewDraftStorage
import com.xjb.linti.data.db.ImportReviewFormatException
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.db.JsonCodec
import com.xjb.linti.data.db.LegacyBackfillData
import com.xjb.linti.data.db.LegacyProgressRow
import com.xjb.linti.data.db.LegacyQuestionRow
import com.xjb.linti.data.db.LegacySessionRow
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.MasteredQuestionEntity
import com.xjb.linti.data.db.NoteEntity
import com.xjb.linti.data.db.PastPaperEntity
import com.xjb.linti.data.db.PastPaperItemEntity
import com.xjb.linti.data.db.PracticeProgressEntity
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.db.QuestionHighlightEntity
import com.xjb.linti.data.db.QuizSessionEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.QuestionHeaderRow
import com.xjb.linti.data.db.QuestionRelatedRow
import com.xjb.linti.data.db.QuestionStatRow
import com.xjb.linti.data.db.QuestionTopicRow
import com.xjb.linti.data.db.SessionBackfill
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.data.db.questionTypeFromStorage
import com.xjb.linti.data.db.toDomain
import com.xjb.linti.data.db.toEntity
import com.xjb.linti.data.db.toExamHistoryDetail
import com.xjb.linti.data.db.toExamHistoryEntry
import com.xjb.linti.data.db.toSeed
import com.xjb.linti.data.import.ImportPersistence
import com.xjb.linti.data.sample.SampleContent
import com.xjb.linti.domain.AttemptHistoryPoint
import com.xjb.linti.domain.AttemptStatRecord
import com.xjb.linti.domain.HighlightColor
import com.xjb.linti.domain.HighlightSpan
import com.xjb.linti.domain.HighlightSpans
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.TodayReviewSummary
import com.xjb.linti.domain.WeakChapterMetric
import com.xjb.linti.domain.QuestionDeduplicator
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.computeRecentHistory
import com.xjb.linti.domain.mistakeReasonFromStorage
import com.xjb.linti.domain.parseKnowledgeTags
import com.xjb.linti.domain.Chapter
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.ExamHistoryDetail
import com.xjb.linti.domain.ExamHistoryEntry
import com.xjb.linti.domain.ExamPaperReview
import com.xjb.linti.domain.FlashcardRating
import com.xjb.linti.domain.FlashcardReview
import com.xjb.linti.domain.FlashcardSchedule
import com.xjb.linti.domain.QuizClock
import com.xjb.linti.domain.FavoriteQuestionItem
import com.xjb.linti.domain.GradingResult
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.LegacySessionRecord
import com.xjb.linti.domain.NoteQuestionItem
import com.xjb.linti.domain.PastPaper
import com.xjb.linti.domain.PastPaperItem
import com.xjb.linti.domain.PastPaperSource
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionBank
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.domain.DailyStudyPoint
import com.xjb.linti.domain.QuestionTypeStat
import com.xjb.linti.domain.StudyAggregate
import com.xjb.linti.domain.StudyStatsCalculator
import com.xjb.linti.domain.WeakTagStat
import com.xjb.linti.domain.WrongItemState
import com.xjb.linti.domain.WrongItemStateMachine
import com.xjb.linti.domain.WrongQuestionItem
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

data class SessionSnapshot(
    val bankId: Long?,
    val bankName: String,
    val mode: PracticeMode,
    val config: ExamConfig,
    val questions: List<QuizQuestion>,
    val answers: Map<Long, String>,
    val flaggedIds: Set<Long>,
    val bookmarkedIds: Set<Long>,
    val startedAt: Long,
    val endedAt: Long,
    val grading: GradingResult,
)

data class SequencePositionResult(
    val progress: PracticeProgressEntity,
    val skippedStale: Boolean,
)

data class PracticeCommit(
    val bankId: Long,
    val mode: PracticeMode,
    val questionId: Long,
    val questionBankId: Long,
    val answer: String,
    val isCorrect: Boolean,
    val currentIndex: Int?,
    val answeredAt: Long,
    val roundStartedAt: Long,
    val answerViewed: Boolean = false,
    val submissionId: String = UUID.randomUUID().toString(),
    val reviewZone: ZoneId = ZoneId.systemDefault(),
)

data class ExamRecord(
    val questionId: Long,
    val bankId: Long,
    val answer: String,
    val isCorrect: Boolean,
)

data class ExamDraftSummary(val draftId: String, val bankId: Long)

data class StudyStatsData(
    val aggregate: StudyAggregate,
    val pendingWrong: Int,
    val totalQuestions: Int,
    val trend14Days: List<DailyStudyPoint>,
    val trend30Days: List<DailyStudyPoint>,
    val heatmap84Days: List<DailyStudyPoint> = emptyList(),
    val typeStats: List<QuestionTypeStat>,
    val weakTags: List<WeakTagStat>,
    val weakChapters: List<WeakChapterMetric> = emptyList(),
)

data class BankQuestionSummary(
    val id: Long,
    val bankId: Long,
    val sourceNumber: String,
    val type: QuestionType,
    val stem: String,
    val chapterId: Long?,
    val chapterName: String?,
    val needsReview: Boolean,
    val isAnswered: Boolean,
    val isWrongPending: Boolean,
    val isFavorite: Boolean,
)

class LintiRepository(
    private val database: LintiDatabase,
    val imageStore: QuestionImageStore? = null,
    private val masteryThreshold: () -> Int? = { 2 },
) : ImportPersistence {
    private val bankDao = database.questionBankDao()
    private val chapterDao = database.chapterDao()
    private val pastPaperDao = database.pastPaperDao()
    private val questionDao = database.questionDao()
    private val imageDao = database.questionImageDao()
    private val aiExplanationDao = database.aiExplanationDao()
    private val aiQuestionDraftDao = database.aiQuestionDraftDao()
    private val importJobDao = database.importJobDao()
    private val importReviewDraftDao = database.importReviewDraftDao()
    private val favoriteDao = database.favoriteDao()
    private val noteDao = database.noteDao()
    private val wrongDao = database.wrongItemDao()
    private val masteredQuestionDao = database.masteredQuestionDao()
    private val questionGroupDao = database.questionGroupDao()
    private val questionHighlightDao = database.questionHighlightDao()
    private val flashcardDao = database.flashcardReviewDao()
    private val progressDao = database.practiceProgressDao()
    private val sessionDao = database.quizSessionDao()
    private val attemptDao = database.questionAttemptDao()
    private val examDraftDao = database.examDraftDao()
    private val examPaperDao = database.examPaperDao()

    private val _syncRevision = MutableStateFlow(0L)
    val syncRevision: StateFlow<Long> = _syncRevision.asStateFlow()

    private val _lanSyncEvents = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val lanSyncEvents: SharedFlow<String> = _lanSyncEvents.asSharedFlow()

    private class ImportTxSyncContext : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ImportTxSyncContext>
        private val pendingTopics = linkedSetOf<String>()

        @Synchronized
        fun record(topic: String) {
            pendingTopics += topic
        }

        @Synchronized
        fun drain(): List<String> = pendingTopics.toList().also { pendingTopics.clear() }
    }

    private class ImageReferenceLockScope : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<ImageReferenceLockScope>
    }

    private suspend fun <T> withImageReferenceLock(block: suspend () -> T): T {
        if (coroutineContext[ImageReferenceLockScope] != null) return block()
        val guarded: suspend () -> T = {
            withContext(ImageReferenceLockScope()) { block() }
        }
        val store = imageStore ?: return guarded()
        return store.withDirectoryLock { guarded() }
    }

    private suspend fun emitSync(topic: String) {
        val txCtx = coroutineContext[ImportTxSyncContext]
        if (txCtx != null) {
            txCtx.record(topic)
        } else {
            emitSyncNow(topic)
        }
    }

    private fun emitSyncNow(topic: String) {
        _syncRevision.update { it + 1L }
        _lanSyncEvents.tryEmit(topic)
    }

    internal fun notifyDataChanged(topic: String) = emitSyncNow(topic)

    val examDrafts: Flow<List<ExamDraftSummary>> = examDraftDao.observeAll()
        .map { rows -> rows.map { ExamDraftSummary(it.draftId, it.bankId) } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val bankSummaries: Flow<List<BankSummary>> = bankDao.observeBankStats()
        .map { rows: List<BankStatsRow> -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val recentImportJobs: Flow<List<ImportJob>> = importJobDao.observeRecent()
        .map { rows -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val pendingImportReviews: Flow<List<ImportJob>> = importJobDao.observePendingReviews()
        .map { rows -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val unrecoverableImportReviews: Flow<List<ImportJob>> = importJobDao.observeUnrecoverableReviews()
        .map { rows -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val wrongQuestions: Flow<List<WrongQuestionItem>> = combine(wrongDao.observeRows(), imageDao.observeForWrongItems()) { rows, images ->
        val byQuestion = images.groupBy { it.questionId }
        rows.map { row -> row.toDomain().copy(images = byQuestion[row.questionId].orEmpty().map { QuestionImage(it.fileName, it.width, it.height) }) }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    val favoriteQuestions: Flow<List<FavoriteQuestionItem>> = favoriteDao.observeRows()
        .map { rows -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val noteQuestions: Flow<List<NoteQuestionItem>> = noteDao.observeRows()
        .map { rows -> rows.map { it.toDomain() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val flashcardReviews: Flow<List<FlashcardReview>> = flashcardDao.observeAll()
        .map { rows -> rows.map { it.toReview() } }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val attemptCount: Flow<Int> = attemptDao.observeCount()
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    val observableQuestionsByBank: (Long) -> Flow<List<Question>> = { bankId ->
        combine(
            questionDao.observeByBank(bankId),
            imageDao.observeByBank(bankId),
            questionGroupDao.observeByBank(bankId),
        ) { rows, images, groups ->
            val groupsById = groups.associateBy { it.id }
            attachImages(rows, images, groupsById)
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    suspend fun getBanks(): List<QuestionBank> =
        bankDao.getAll().map { it.toDomain() }

    suspend fun getBank(bankId: Long): QuestionBank? =
        bankDao.getById(bankId)?.toDomain()

    suspend fun createBank(name: String, note: String? = null, now: Long = System.currentTimeMillis()): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "题库名称不能为空" }
        val id = bankDao.insert(
            com.xjb.linti.data.db.QuestionBankEntity(
                name = trimmed,
                createdAt = now,
                updatedAt = now,
                note = note?.trim()?.ifEmpty { null },
            ),
        )
        emitSync("banks")
        return id
    }

    /** 修改题库名称与备注：名称必填并去除首尾空白，保留原创建时间。 */
    suspend fun updateBank(
        bankId: Long,
        name: String,
        note: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        database.withTransaction {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "题库名称不能为空" }
            val existing = requireNotNull(bankDao.getById(bankId)) { "题库不存在" }
            bankDao.update(
                existing.copy(
                    name = trimmed,
                    note = note?.trim()?.ifEmpty { null },
                    updatedAt = now,
                ),
            )
        }
        emitSync("banks")
    }

    private fun ChapterEntity.toChapter() = Chapter(id, bankId, name, sortOrder, createdAt, updatedAt)

    suspend fun getChapters(bankId: Long): List<Chapter> = chapterDao.getByBank(bankId).map { it.toChapter() }
    suspend fun getAllChapters(): List<Chapter> = chapterDao.getAll().map { it.toChapter() }
    fun observeChapters(bankId: Long): Flow<List<Chapter>> = chapterDao.observeByBank(bankId)
        .map { rows -> rows.map { it.toChapter() } }.flowOn(Dispatchers.IO)

    suspend fun createChapter(bankId: Long, name: String, now: Long = System.currentTimeMillis()): Long {
        val id = database.withTransaction {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "章节名称不能为空" }
            require(bankDao.getById(bankId) != null) { "题库不存在" }
            val chapters = chapterDao.getByBank(bankId)
            require(chapters.none { it.name == trimmed }) { "章节名称已存在" }
            chapterDao.insert(ChapterEntity(bankId = bankId, name = trimmed, sortOrder = (chapters.maxOfOrNull { it.sortOrder } ?: -1) + 1, createdAt = now, updatedAt = now))
        }
        emitSync("questions")
        return id
    }

    suspend fun renameChapter(chapterId: Long, name: String, now: Long = System.currentTimeMillis()) {
        database.withTransaction {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "章节名称不能为空" }
            val chapter = requireNotNull(chapterDao.getById(chapterId)) { "章节不存在" }
            require(chapterDao.getByBank(chapter.bankId).none { it.id != chapterId && it.name == trimmed }) { "章节名称已存在" }
            chapterDao.update(chapter.copy(name = trimmed, updatedAt = now))
        }
        emitSync("questions")
    }

    suspend fun deleteChapter(chapterId: Long) {
        database.withTransaction { chapterDao.deleteById(chapterId) }
        emitSync("questions")
    }

    suspend fun moveChapter(chapterId: Long, direction: Int, now: Long = System.currentTimeMillis()) {
        val moved = database.withTransaction {
            require(direction == -1 || direction == 1)
            val chapter = requireNotNull(chapterDao.getById(chapterId)) { "章节不存在" }
            val ordered = chapterDao.getByBank(chapter.bankId).toMutableList()
            val from = ordered.indexOfFirst { it.id == chapterId }
            val to = from + direction
            if (to in ordered.indices) {
                java.util.Collections.swap(ordered, from, to)
                ordered.forEachIndexed { index, item -> chapterDao.update(item.copy(sortOrder = index, updatedAt = now)) }
                true
            } else {
                false
            }
        }
        if (moved) emitSync("questions")
    }

    private fun PastPaperEntity.toPastPaper(count: Int = 0) = PastPaper(
        id, bankId, year, name, PastPaperSource.valueOf(sourceCategory), sourceNote, createdAt, updatedAt, count,
    )
    private fun PastPaperItemEntity.toPastPaperItem() = PastPaperItem(paperId, questionId, position, originalNumber)

    fun observePastPapers(bankId: Long): Flow<List<PastPaper>> = pastPaperDao.observeByBank(bankId)
        .map { rows -> rows.map { it.paper.toPastPaper(it.questionCount) } }.flowOn(Dispatchers.IO)
    fun observePastPaperItems(paperId: Long): Flow<List<PastPaperItem>> = pastPaperDao.observeItems(paperId)
        .map { rows -> rows.map { it.toPastPaperItem() } }.flowOn(Dispatchers.IO)
    suspend fun getPastPapers(bankId: Long): List<PastPaper> {
        val papers = pastPaperDao.getByBank(bankId)
        if (papers.isEmpty()) return emptyList()
        val countsByPaperId = papers.map { it.id }
            .chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { pastPaperDao.getItemsByPaperIds(it) }
            .groupingBy { it.paperId }
            .eachCount()
        return papers.map { it.toPastPaper(countsByPaperId[it.id] ?: 0) }
    }
    suspend fun getPastPaper(id: Long): PastPaper? = pastPaperDao.getById(id)?.let {
        it.toPastPaper(pastPaperDao.getItems(it.id).size)
    }
    suspend fun getPastPaperItems(paperId: Long): List<PastPaperItem> = pastPaperDao.getItems(paperId).map { it.toPastPaperItem() }
    suspend fun getPastPaperQuestions(paperId: Long): List<Question> = database.withTransaction {
        pastPaperDao.getItems(paperId).map { it.questionId }.chunked(500).flatMap { getQuestionsByIds(it) }
    }

    suspend fun createPastPaper(
        bankId: Long, year: Int, name: String, source: PastPaperSource = PastPaperSource.UNVERIFIED,
        sourceNote: String? = null, now: Long = System.currentTimeMillis(),
    ): Long {
        val id = database.withTransaction {
            require(bankDao.getById(bankId) != null) { "题库不存在" }
            require(year > 0) { "年份无效" }
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "卷名不能为空" }
            pastPaperDao.insert(PastPaperEntity(bankId = bankId, year = year, name = trimmed,
                sourceCategory = source.name, sourceNote = sourceNote?.trim()?.ifEmpty { null }, createdAt = now, updatedAt = now))
        }
        emitSync("questions")
        return id
    }

    suspend fun updatePastPaper(
        paperId: Long, year: Int, name: String, source: PastPaperSource, sourceNote: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        database.withTransaction {
            val paper = requireNotNull(pastPaperDao.getById(paperId)) { "真题卷不存在" }
            require(year > 0) { "年份无效" }
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "卷名不能为空" }
            pastPaperDao.update(paper.copy(year = year, name = trimmed, sourceCategory = source.name,
                sourceNote = sourceNote?.trim()?.ifEmpty { null }, updatedAt = now))
        }
        emitSync("questions")
    }

    suspend fun deletePastPaper(paperId: Long) {
        database.withTransaction { pastPaperDao.deleteById(paperId) }
        emitSync("questions")
    }

    suspend fun addQuestionsToPastPaper(paperId: Long, questionIds: List<Long>) {
        val changed = database.withTransaction {
            val paper = requireNotNull(pastPaperDao.getById(paperId)) { "真题卷不存在" }
            require(questionIds.distinct().size == questionIds.size) { "题目重复" }
            val questions = questionIds.chunked(SQL_IN_CHUNK_SIZE).flatMap { questionDao.getByIds(it) }.associateBy { it.id }
            require(questions.size == questionIds.size && questions.values.all { it.bankId == paper.bankId }) { "题目不属于该题库" }
            require(questions.values.all { it.origin == "IMPORTED" }) { "AI 出题不能加入真题卷" }
            val existing = pastPaperDao.getItems(paperId)
            val existingIds = existing.map { it.questionId }.toSet()
            require(questionIds.none { it in existingIds }) { "题目已在卷中" }
            val numbers = existing.map { it.originalNumber }.toMutableSet()
            val added = questionIds.mapIndexed { index, id ->
                val position = existing.size + index + 1
                val number = questions.getValue(id).sourceNumber.trim().ifEmpty { position.toString() }
                require(numbers.add(number)) { "原卷题号 $number 已存在" }
                PastPaperItemEntity(paperId, id, position, number)
            }
            if (added.isNotEmpty()) {
                pastPaperDao.insertItems(added)
                true
            } else {
                false
            }
        }
        if (changed) emitSync("questions")
    }

    private suspend fun renumberPastPaper(paperId: Long) {
        pastPaperDao.getItems(paperId).forEachIndexed { index, item ->
            if (item.position != index + 1) pastPaperDao.updateItem(item.copy(position = index + 1))
        }
    }

    suspend fun movePastPaperItem(paperId: Long, questionId: Long, direction: Int) {
        val moved = database.withTransaction {
            require(direction == -1 || direction == 1)
            val items = pastPaperDao.getItems(paperId).toMutableList()
            val from = items.indexOfFirst { it.questionId == questionId }
            require(from >= 0) { "题目不在卷中" }
            val to = from + direction
            if (to in items.indices) {
                java.util.Collections.swap(items, from, to)
                items.forEachIndexed { index, item -> pastPaperDao.updateItem(item.copy(position = index + 1)) }
                true
            } else {
                false
            }
        }
        if (moved) emitSync("questions")
    }

    suspend fun removePastPaperItem(paperId: Long, questionId: Long) {
        database.withTransaction {
            pastPaperDao.deleteItem(paperId, questionId)
            renumberPastPaper(paperId)
        }
        emitSync("questions")
    }

    suspend fun updatePastPaperNumber(paperId: Long, questionId: Long, originalNumber: String) {
        database.withTransaction {
            val number = originalNumber.trim()
            require(number.isNotEmpty()) { "原卷题号不能为空" }
            val items = pastPaperDao.getItems(paperId)
            val item = requireNotNull(items.firstOrNull { it.questionId == questionId }) { "题目不在卷中" }
            require(items.none { it.questionId != questionId && it.originalNumber == number }) { "原卷题号 $number 已存在" }
            pastPaperDao.updateItem(item.copy(originalNumber = number))
        }
        emitSync("questions")
    }

    suspend fun deleteQuestion(questionId: Long) {
        database.withTransaction {
            val papers = pastPaperDao.paperIdsForQuestion(questionId)
            questionDao.deleteById(questionId)
            papers.forEach { renumberPastPaper(it) }
        }
        emitSync("questions")
        cleanImages()
    }

    suspend fun deleteQuestions(ids: Set<Long>) {
        if (ids.isEmpty()) return
        database.withTransaction {
            val idList = ids.toList()
            val affectedPapers = idList.chunked(SQL_IN_CHUNK_SIZE)
                .flatMap { pastPaperDao.paperIdsForQuestions(it) }
                .distinct()
            val affectedBanks = idList.chunked(SQL_IN_CHUNK_SIZE)
                .flatMap { questionDao.getByIds(it) }
                .map { it.bankId }
                .distinct()
            idList.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
                questionDao.deleteByIds(chunk)
            }
            affectedPapers.forEach { renumberPastPaper(it) }
            val now = System.currentTimeMillis()
            affectedBanks.forEach { bankDao.touch(it, now) }
        }
        emitSync("questions")
        cleanImages()
    }

    suspend fun questionStemsForBank(bankId: Long): List<String> =
        questionDao.dedupRowsByBank(bankId).map { row ->
            val sharedOptions = row.sharedOptionsJson
                ?.takeIf { it.isNotBlank() && it != "[]" }
                ?.let(JsonCodec::decodeOptions)
                .orEmpty()
            if (row.sharedStem.isNullOrBlank() && sharedOptions.isEmpty()) {
                row.stem
            } else {
                val fingerprint = QuestionDeduplicator.fingerprintFor(
                    stem = row.stem,
                    sharedStem = row.sharedStem,
                    sharedOptions = sharedOptions,
                )
                QuestionDeduplicator.packExistingFingerprint(row.stem, fingerprint)
            }
        }

    suspend fun moveQuestionsToChapter(
        ids: Set<Long>,
        chapterId: Long?,
        now: Long = System.currentTimeMillis(),
    ) {
        if (ids.isEmpty()) return
        database.withTransaction {
            val idList = ids.toList()
            val rows = idList.chunked(SQL_IN_CHUNK_SIZE).flatMap { questionDao.getByIds(it) }
            require(rows.size == ids.size) { "部分题目不存在" }
            val bankIds = rows.map { it.bankId }.distinct()
            require(bankIds.size == 1) { "批量归类仅支持同一题库内的题目" }
            val bankId = bankIds.single()
            validateChapter(bankId, chapterId)
            idList.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
                questionDao.moveToChapter(chunk, bankId, chapterId, now)
            }
            bankDao.touch(bankId, now)
        }
        emitSync("questions")
    }

    /** 批量清除题目的待复核状态及核对理由，返回实际更新的题数。 */
    suspend fun markQuestionsReviewed(
        ids: Set<Long>,
        now: Long = System.currentTimeMillis(),
    ): Int {
        if (ids.isEmpty()) return 0
        var updatedCount = 0
        database.withTransaction {
            val idList = ids.toList()
            val affectedBanks = idList.chunked(SQL_IN_CHUNK_SIZE)
                .flatMap { questionDao.getByIds(it) }
                .filter { it.needsReview }
                .map { it.bankId }
                .distinct()
            idList.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
                updatedCount += questionDao.markReviewed(chunk, now)
            }
            affectedBanks.forEach { bankId ->
                bankDao.touch(bankId, now)
            }
        }
        if (updatedCount > 0) emitSync("questions")
        return updatedCount
    }

    /** 单题/批量跨题库移动：单事务内复用 saveQuestionLocked 的完整迁移逻辑（清旧章节、移出旧真题卷并重编号、同步作答记录），结束后统一清理孤立图片。 */
    suspend fun moveQuestionsToBank(
        ids: Set<Long>,
        targetBankId: Long,
        now: Long = System.currentTimeMillis(),
    ) {
        if (ids.isEmpty()) return
        val moved = database.withTransaction {
            require(bankDao.getById(targetBankId) != null) { "目标题库不存在" }
            val questions = getQuestionsByIds(ids.toList())
            require(questions.size == ids.size) { "部分题目不存在" }
            val toMove = questions.filter { it.bankId != targetBankId }
            val imagesByQuestion = if (toMove.isEmpty()) emptyMap() else {
                toMove.map { it.id }.distinct().chunked(SQL_IN_CHUNK_SIZE)
                    .flatMap { imageDao.getByQuestionIds(it) }
                    .groupBy { it.questionId }
            }
            toMove.forEach { question ->
                saveQuestionLocked(
                    question.copy(
                        bankId = targetBankId,
                        chapterId = null,
                        groupId = null,
                        groupOrder = 0,
                        updatedAt = now,
                    ),
                    preloadedExistingImages = imagesByQuestion[question.id].orEmpty(),
                )
            }
            toMove.isNotEmpty()
        }
        if (moved) {
            emitSync("questions")
            emitSync("banks")
            emitSync("wrong")
            emitSync("flashcards")
        }
    }

    private fun BankQuestionSummaryRow.toSummary() = BankQuestionSummary(
        id = id,
        bankId = bankId,
        sourceNumber = sourceNumber,
        type = questionTypeFromStorage(type),
        stem = stem,
        chapterId = chapterId,
        chapterName = chapterName,
        needsReview = needsReview,
        isAnswered = isAnswered,
        isWrongPending = isWrongPending,
        isFavorite = isFavorite,
    )

    suspend fun bankQuestionSummaries(bankId: Long): List<BankQuestionSummary> =
        questionDao.getBankQuestionSummaries(bankId).map { it.toSummary() }

    fun observeBankQuestionSummaries(bankId: Long): Flow<List<BankQuestionSummary>> =
        questionDao.observeBankQuestionSummaries(bankId)
            .map { rows -> rows.map { it.toSummary() } }
            .flowOn(Dispatchers.IO)

    private suspend fun validateChapter(bankId: Long, chapterId: Long?) {
        if (chapterId != null) {
            require(chapterDao.getById(chapterId)?.bankId == bankId) { "章节不属于该题库" }
        }
    }

    suspend fun moveQuestions(bankId: Long, questionIds: Set<Long>, chapterId: Long?, now: Long = System.currentTimeMillis()) {
        if (questionIds.isEmpty()) return
        database.withTransaction {
            validateChapter(bankId, chapterId)
            val idList = questionIds.toList()
            val rows = idList.chunked(SQL_IN_CHUNK_SIZE).flatMap { questionDao.getByIds(it) }
            require(rows.size == questionIds.size && rows.all { it.bankId == bankId }) { "题目不属于该题库" }
            idList.chunked(SQL_IN_CHUNK_SIZE).forEach { questionDao.moveToChapter(it, bankId, chapterId, now) }
            bankDao.touch(bankId, now)
        }
        emitSync("questions")
    }

    private suspend fun attachImages(rows: List<QuestionEntity>): List<Question> {
        if (rows.isEmpty()) return emptyList()
        val images = rows.map { it.id }.distinct().chunked(SQL_IN_CHUNK_SIZE).flatMap { imageDao.getByQuestionIds(it) }
        val groupIds = rows.mapNotNull { it.groupId }.distinct()
        val groupsById = if (groupIds.isEmpty()) emptyMap() else {
            groupIds.chunked(SQL_IN_CHUNK_SIZE)
                .flatMap { questionGroupDao.getByIds(it) }
                .associateBy { it.id }
        }
        return attachImages(rows, images, groupsById)
    }

    private fun attachImages(
        rows: List<QuestionEntity>,
        images: List<QuestionImageEntity>,
        groupsById: Map<Long, QuestionGroupEntity>,
    ): List<Question> {
        val byQuestion = images.groupBy { it.questionId }
        return rows.map { row ->
            val group = row.groupId?.let { groupsById[it] }
            row.toDomain(group).copy(
                images = byQuestion[row.id].orEmpty().sortedBy { it.position }
                    .map { QuestionImage(it.fileName, it.width, it.height) },
            )
        }
    }

    suspend fun getQuestions(bankId: Long): List<Question> = attachImages(questionDao.getByBank(bankId))
    suspend fun getAllQuestions(): List<Question> = attachImages(questionDao.getAll())
    suspend fun countAllQuestions(): Int = questionDao.countAll()
    suspend fun countPendingWrong(bankId: Long? = null): Int = wrongDao.countPending(bankId)
    suspend fun getWrongQuestionIdsForBank(bankId: Long): Set<Long> = wrongDao.getQuestionIdsByBank(bankId).toSet()

    suspend fun getQuestionsForTopicSetup(bankId: Long? = null): List<Question> = withContext(Dispatchers.IO) {
        val rows = if (bankId == null) questionDao.getTopicRowsAll() else questionDao.getTopicRowsByBank(bankId)
        rows.map { it.toTopicQuestion() }
    }

    suspend fun getQuestionsForTopicSetupByBanks(bankIds: Set<Long>): List<Question> = withContext(Dispatchers.IO) {
        if (bankIds.isEmpty()) return@withContext emptyList()
        val rows = if (bankIds.size == 1) {
            questionDao.getTopicRowsByBank(bankIds.first())
        } else {
            bankIds.toList().chunked(SQL_IN_CHUNK_SIZE).flatMap { questionDao.getTopicRowsByBanks(it) }
        }
        rows.map { it.toTopicQuestion() }
    }

    private fun QuestionTopicRow.toTopicQuestion(): Question = Question(
        id = id,
        bankId = bankId,
        type = questionTypeFromStorage(type),
        stem = stem,
        options = JsonCodec.decodeOptions(optionsJson),
        answer = answer,
        tags = tags,
        knowledgePoint = knowledgePoint,
        needsReview = needsReview,
        chapterId = chapterId,
        groupId = groupId,
        groupOrder = groupOrder,
        groupType = groupType?.let { name -> QuestionGroupType.entries.firstOrNull { it.name == name } },
        sharedOptions = sharedOptionsJson?.let(JsonCodec::decodeOptions).orEmpty(),
    )

    private fun QuestionStatRow.toStatQuestion(): Question = Question(
        id = id,
        bankId = bankId,
        type = questionTypeFromStorage(type),
        tags = tags,
        knowledgePoint = knowledgePoint,
        chapterId = chapterId,
    )
    suspend fun getQuestion(questionId: Long): Question? = questionDao.getById(questionId)?.let { attachImages(listOf(it)).first() }
    fun observeQuestion(questionId: Long): Flow<Question?> = combine(
        questionDao.observeById(questionId),
        imageDao.observeByQuestion(questionId),
        questionGroupDao.observeForQuestion(questionId),
    ) { row, images, group ->
        row?.let {
            val groups = if (group != null && group.id == it.groupId) mapOf(group.id to group) else emptyMap()
            attachImages(listOf(it), images, groups).first()
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun getQuestionsByIds(ids: List<Long>): List<Question> {
        if (ids.isEmpty()) return emptyList()
        val rows = ids.distinct().chunked(SQL_IN_CHUNK_SIZE).flatMap { questionDao.getByIds(it) }
        val byId = attachImages(rows).associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    suspend fun searchQuestions(bankId: Long?, query: String): List<Question> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return if (bankId == null) getAllQuestions() else getQuestions(bankId)
        val escaped = escapeLikeQuery(trimmed)
        return attachImages(if (bankId == null) questionDao.searchAll(escaped) else questionDao.searchInBank(bankId, escaped))
    }

    private fun escapeLikeQuery(query: String): String = query
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    private suspend fun replaceImages(
        questionId: Long,
        images: List<QuestionImage>,
        preloadedExisting: List<QuestionImageEntity>? = null,
    ): Boolean {
        require(images.size <= QuestionImageStore.MAX_IMAGES) { "每题最多 4 张图片" }
        images.forEach { image ->
            require(
                QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                    image.width in 1..QuestionImageStore.MAX_EDGE &&
                    image.height in 1..QuestionImageStore.MAX_EDGE,
            ) { "图片引用无效" }
        }
        val existing = preloadedExisting ?: imageDao.getByQuestion(questionId)
        val existingRefs = existing.sortedBy { it.position }
            .map { QuestionImage(it.fileName, it.width, it.height) }
        if (existingRefs == images) return false
        val newNames = images.mapTo(hashSetOf()) { it.fileName }
        val removedAny = existing.any { it.fileName !in newNames }
        imageDao.deleteByQuestion(questionId)
        if (images.isNotEmpty()) imageDao.insertAll(images.mapIndexed { index, image ->
            QuestionImageEntity(questionId, index, image.fileName, image.width, image.height)
        })
        return removedAny
    }

    private data class SaveQuestionOutcome(
        val id: Long,
        val bankChanged: Boolean,
        val imagesRemoved: Boolean,
    )

    suspend fun saveQuestion(question: Question): Long {
        val store = imageStore
        val outcome = if (store == null) {
            database.withTransaction { saveQuestionLocked(question) }
        } else {
            store.withDirectoryLock {
                val missingImage = question.images.firstOrNull { image -> !store.file(image).isFile }
                require(missingImage == null) { "图片文件不存在或已清理，请重新添加图片" }
                database.withTransaction { saveQuestionLocked(question) }
            }
        }
        emitSync("questions")
        if (outcome.bankChanged) {
            emitSync("banks")
            emitSync("wrong")
            emitSync("flashcards")
        }
        if (outcome.imagesRemoved) {
            cleanImages()
        }
        return outcome.id
    }

    private suspend fun saveQuestionLocked(
        question: Question,
        preloadedExistingImages: List<QuestionImageEntity>? = null,
    ): SaveQuestionOutcome {
        val old = if (question.id != 0L) {
            requireNotNull(questionDao.getById(question.id)) { "题目已删除，无法保存修改" }
        } else {
            null
        }
        val bankChanged = old != null && old.bankId != question.bankId
        val normalized = if (bankChanged) {
            question.copy(chapterId = null, groupId = null, groupOrder = 0)
        } else {
            question
        }
        validateChapter(normalized.bankId, normalized.chapterId)
        val savedId = if (normalized.id == 0L) questionDao.insert(normalized.toEntity()) else {
            if (bankChanged) {
                pastPaperDao.paperIdsForQuestion(normalized.id).forEach { paperId ->
                    pastPaperDao.deleteItem(paperId, normalized.id)
                    renumberPastPaper(paperId)
                }
            }
            questionDao.update(normalized.toEntity())
            if (old != null && old.stem.length > normalized.stem.length) {
                val existing = questionHighlightDao.getByQuestion(normalized.id)
                if (existing != null) {
                    val trimmed = HighlightSpans.trimToLength(
                        HighlightSpans.decode(existing.spansJson),
                        normalized.stem.length,
                    )
                    if (trimmed.isEmpty()) {
                        questionHighlightDao.delete(normalized.id)
                    } else {
                        questionHighlightDao.upsert(
                            existing.copy(spansJson = HighlightSpans.encode(trimmed), updatedAt = normalized.updatedAt),
                        )
                    }
                }
            }
            if (bankChanged) {
                flashcardDao.updateBank(normalized.id, normalized.bankId)
                wrongDao.updateBank(normalized.id, normalized.bankId)
                attemptDao.updateBank(normalized.id, normalized.bankId)
            }
            normalized.id
        }
        val imagesRemoved = replaceImages(
            questionId = savedId,
            images = normalized.images,
            preloadedExisting = if (normalized.id == 0L) emptyList() else preloadedExistingImages,
        )
        return SaveQuestionOutcome(savedId, bankChanged, imagesRemoved)
    }

    suspend fun cleanImages() {
        val store = imageStore ?: return
        withContext(Dispatchers.IO) {
            store.withDirectoryLock {
                val hasImageFiles = store.directory.listFiles()?.any {
                    it.isFile && QuestionImageStore.FILE_NAME.matches(it.name)
                } == true
                if (!hasImageFiles) return@withDirectoryLock
                val references = try {
                    database.withTransaction {
                        val collected = imageDao.getAll().mapTo(mutableSetOf()) { it.fileName }
                        val paperChunks = examPaperDao.getAllChunks().groupBy { it.sessionId }
                        examPaperDao.getAll().forEach { paper ->
                            ExamPaperCodec.decode(
                                paper,
                                paperChunks[paper.sessionId].orEmpty(),
                            ).forEach { question ->
                                question.images.forEach { image -> collected += image.fileName }
                            }
                        }
                        val draftChunks = examDraftDao.getAllChunks().groupBy { it.draftId }
                        examDraftDao.getAll().forEach { draft ->
                            ExamDraftCodec.decode(
                                draft,
                                draftChunks[draft.draftId].orEmpty(),
                            ).questions.forEach { question ->
                                question.images.forEach { image -> collected += image.fileName }
                            }
                        }
                        importReviewDraftDao.getAll().forEach { draft ->
                            val manifest = importReviewDraftDao.getManifest(draft.jobId)
                            val json = if (manifest == null) {
                                if (ImportReviewDraftStorage.isChunkedPlaceholder(draft.payloadJson)) {
                                    error("草稿分块清单缺失")
                                }
                                draft.payloadJson
                            } else {
                                ImportReviewDraftStorage.assemble(
                                    manifest,
                                    importReviewDraftDao.getChunks(draft.jobId),
                                )
                            }
                            collected.addAll(ImportReviewCodec.extractImageFileNames(json))
                        }
                        collected
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    // 宁留勿误删：任意引用源解码或分块校验失败时中止本轮清理，避免误删暂存图片或中断保存/删除主流程。
                    Log.w("LintiRepository", "cleanImages aborted due to reference decode failure", error)
                    return@withDirectoryLock
                }
                synchronized(store) {
                    references.addAll(store.retainedNames())
                    QuestionImageCleaner(store.directory).clean(references)
                }
            }
        }
    }

    /**
     * 收集所有待校对草稿引用的原始预览文件路径。
     * 不吞异常：若任一草稿 JSON 损坏或分块清单缺失/校验失败，必须向上抛出以便调用方中止清理。
     */
    suspend fun collectPendingImportReviewPreviewPaths(): Set<String> = withContext(Dispatchers.IO) {
        database.withTransaction {
            val paths = mutableSetOf<String>()
            importReviewDraftDao.getAll().forEach { draft ->
                val manifest = importReviewDraftDao.getManifest(draft.jobId)
                val json = if (manifest == null) {
                    if (ImportReviewDraftStorage.isChunkedPlaceholder(draft.payloadJson)) {
                        error("草稿分块清单缺失")
                    }
                    draft.payloadJson
                } else {
                    ImportReviewDraftStorage.assemble(
                        manifest,
                        importReviewDraftDao.getChunks(draft.jobId),
                    )
                }
                val snapshot = ImportReviewCodec.decodeStrict(json)
                snapshot.originalPreviewPath?.takeIf { it.isNotBlank() }?.let(paths::add)
                snapshot.originalPreviewPaths.forEach { if (it.isNotBlank()) paths += it }
                snapshot.pdfPreviewPath?.takeIf { it.isNotBlank() }?.let(paths::add)
            }
            paths
        }
    }

    data class FlashcardSnapshot(val questions: List<Question>, val reviews: List<FlashcardReview>)

    data class FlashcardReviewResult(val previous: FlashcardReview?, val snapshot: FlashcardSnapshot)

    suspend fun flashcardSnapshot(
        bankId: Long?,
        excludeMastered: Boolean = false,
    ): FlashcardSnapshot = database.withTransaction {
        val rawQuestions = if (bankId == null) questionDao.getAll() else questionDao.getByBank(bankId)
        val questions = if (excludeMastered) {
            val masteredIds = masteredQuestionDao.getAllIds().toSet()
            if (masteredIds.isEmpty()) rawQuestions else rawQuestions.filterNot { it.id in masteredIds }
        } else {
            rawQuestions
        }
        // 始终加载全库复习记录，保障跨题库共享每日新卡额度（introducedToday）。
        val reviews = flashcardDao.getAll()
        FlashcardSnapshot(attachImages(questions), reviews.map { it.toReview() })
    }

    suspend fun reviewFlashcard(questionId: Long, rating: FlashcardRating, clock: QuizClock, zone: ZoneId) {
        database.withTransaction {
            val question = requireNotNull(questionDao.getById(questionId)) { "题目不存在" }
            val previous = flashcardDao.get(questionId)?.toReview()
            val review = FlashcardSchedule.review(questionId, question.bankId, previous, rating, clock, zone)
            flashcardDao.upsert(review.toEntity())
        }
        emitSync("flashcards")
    }

    suspend fun reviewFlashcardWithUndo(
        questionId: Long,
        rating: FlashcardRating,
        clock: QuizClock,
        zone: ZoneId,
        bankId: Long?,
        excludeMastered: Boolean = false,
    ): FlashcardReviewResult {
        val result = database.withTransaction {
            val question = requireNotNull(questionDao.getById(questionId)) { "题目不存在" }
            val previous = flashcardDao.get(questionId)?.toReview()
            val review = FlashcardSchedule.review(questionId, question.bankId, previous, rating, clock, zone)
            flashcardDao.upsert(review.toEntity())
            FlashcardReviewResult(
                previous = previous,
                snapshot = flashcardSnapshot(bankId, excludeMastered = excludeMastered),
            )
        }
        emitSync("flashcards")
        return result
    }

    suspend fun restoreFlashcardReviewAndSnapshot(
        questionId: Long,
        previous: FlashcardReview?,
        bankId: Long?,
        excludeMastered: Boolean = false,
    ): FlashcardSnapshot {
        val snapshot = database.withTransaction {
            if (previous != null) {
                flashcardDao.upsert(previous.toEntity())
            } else {
                flashcardDao.delete(questionId)
            }
            flashcardSnapshot(bankId, excludeMastered = excludeMastered)
        }
        emitSync("flashcards")
        return snapshot
    }

    private fun FlashcardReviewEntity.toReview() = FlashcardReview(questionId, bankId, step, dueAt, firstReviewedAt, lastReviewedAt, reviewCount, lapseCount)
    private fun FlashcardReview.toEntity() = FlashcardReviewEntity(questionId, bankId, step, dueAt, firstReviewedAt, lastReviewedAt, reviewCount, lapseCount)

    suspend fun deleteQuestionsInBank(bankId: Long) {
        database.withTransaction {
            questionDao.deleteByBank(bankId)
            bankDao.touch(bankId, System.currentTimeMillis())
        }
        emitSync("questions")
        cleanImages()
    }

    /** 删除题库：外键级联清理题目/章节/错题/收藏/笔记/闪卡/进度/草稿/真题卷；模考会话历史保留（bank 置空）。 */
    suspend fun deleteBank(bankId: Long) {
        database.withTransaction {
            bankDao.deleteById(bankId)
        }
        emitSync("banks")
        cleanImages()
    }

    suspend fun insertImportJob(job: ImportJob): Long {
        val id = importJobDao.insert(job.toEntity())
        emitSync("imports")
        return id
    }

    suspend fun insertImportReview(job: ImportJob, snapshot: ImportReviewSnapshot): Long {
        val jobId = withImageReferenceLock {
            database.withTransaction {
                val id = importJobDao.insert(job.toEntity())
                saveImportReviewDraftLocked(id, snapshot, System.currentTimeMillis())
                id
            }
        }
        emitSync("imports")
        return jobId
    }

    suspend fun deleteImportJob(jobId: Long) {
        importJobDao.deleteById(jobId)
        emitSync("imports")
    }

    suspend fun deletePendingImportReview(jobId: Long): ImportReviewSnapshot? {
        val (deleted, snapshot) = database.withTransaction {
            if (getImportJob(jobId)?.status != ImportStatus.REVIEW) return@withTransaction false to null
            val draft = getImportReviewDraft(jobId)
            importJobDao.deleteById(jobId)
            true to draft
        }
        if (deleted) {
            emitSync("imports")
            cleanImages()
        }
        return snapshot
    }

    suspend fun updateImportJob(job: ImportJob) {
        importJobDao.update(job.toEntity())
        emitSync("imports")
    }

    suspend fun getImportJob(jobId: Long): ImportJob? =
        importJobDao.getById(jobId)?.toDomain()

    private suspend fun saveImportReviewDraftLocked(jobId: Long, snapshot: ImportReviewSnapshot, now: Long): Boolean {
        val job = importJobDao.getById(jobId)?.takeIf { it.status == ImportStatus.REVIEW.name }
            ?: return false
        writeImportReviewDraftStorageLocked(jobId, snapshot, now)
        importJobDao.update(
            job.copy(
                recognizedCount = snapshot.drafts.size,
                confirmedCount = snapshot.drafts.count { !it.needsReview },
                pendingCount = snapshot.drafts.count { it.needsReview },
            ),
        )
        return true
    }

    private suspend fun writeImportReviewDraftStorageLocked(
        jobId: Long,
        snapshot: ImportReviewSnapshot,
        updatedAt: Long,
    ) {
        val chunked = ImportReviewDraftStorage.split(ImportReviewCodec.encode(snapshot))
        importReviewDraftDao.upsert(
            ImportReviewDraftEntity(
                jobId = jobId,
                payloadJson = ImportReviewDraftStorage.CHUNKED_PLACEHOLDER,
                updatedAt = updatedAt,
            ),
        )
        importReviewDraftDao.deleteChunks(jobId)
        importReviewDraftDao.upsertManifest(
            ImportReviewDraftManifestEntity(
                jobId = jobId,
                formatVersion = ImportReviewDraftStorage.FORMAT_VERSION,
                chunkCount = chunked.chunks.size,
                totalBytes = chunked.totalBytes,
                draftCount = snapshot.drafts.size,
                checksum = chunked.checksum,
                updatedAt = updatedAt,
            ),
        )
        importReviewDraftDao.insertChunks(
            chunked.chunks.mapIndexed { index, bytes ->
                ImportReviewDraftChunkEntity(jobId, index, bytes)
            },
        )
    }

    suspend fun saveImportReviewDraft(jobId: Long, snapshot: ImportReviewSnapshot) {
        val now = System.currentTimeMillis()
        val updated = withImageReferenceLock {
            database.withTransaction { saveImportReviewDraftLocked(jobId, snapshot, now) }
        }
        if (updated) emitSync("imports")
    }

    suspend fun lookupImportReviewDraft(jobId: Long): ImportReviewDraftLookup {
        val stored = database.withTransaction {
            val entity = importReviewDraftDao.getByJobId(jobId) ?: return@withTransaction null
            val manifest = importReviewDraftDao.getManifest(jobId)
            val chunks = if (manifest == null) emptyList() else importReviewDraftDao.getChunks(jobId)
            StoredImportReviewDraft(entity, manifest, chunks)
        } ?: return ImportReviewDraftLookup.Missing
        return try {
            val json = if (stored.manifest == null) {
                if (ImportReviewDraftStorage.isChunkedPlaceholder(stored.entity.payloadJson)) {
                    throw ImportReviewFormatException("草稿分块清单缺失")
                }
                stored.entity.payloadJson
            } else {
                ImportReviewDraftStorage.assemble(stored.manifest, stored.chunks)
            }
            val snapshot = ImportReviewCodec.decodeStrict(json)
            if (
                stored.manifest != null &&
                stored.manifest.draftCount >= 0 &&
                stored.manifest.draftCount != snapshot.drafts.size
            ) {
                ImportReviewDraftLookup.Corrupt("草稿题数与清单不一致")
            } else {
                ImportReviewDraftLookup.Available(snapshot)
            }
        } catch (error: ImportReviewFormatException) {
            ImportReviewDraftLookup.Corrupt(error.category)
        }
    }

    private data class StoredImportReviewDraft(
        val entity: ImportReviewDraftEntity,
        val manifest: ImportReviewDraftManifestEntity?,
        val chunks: List<ImportReviewDraftChunkEntity>,
    )

    suspend fun getImportReviewDraft(jobId: Long): ImportReviewSnapshot? =
        when (val lookup = lookupImportReviewDraft(jobId)) {
            is ImportReviewDraftLookup.Available -> lookup.snapshot
            ImportReviewDraftLookup.Missing,
            is ImportReviewDraftLookup.Corrupt,
            -> null
        }

    suspend fun recordWrong(questionId: Long, bankId: Long, now: Long): WrongItemState {
        val updated = database.withTransaction {
            val existing = wrongDao.getByQuestion(questionId)?.toDomain()
            val next = WrongItemStateMachine.onWrong(existing, questionId, bankId, now)
            wrongDao.upsert(next.toEntity())
            next
        }
        emitSync("wrong")
        return updated
    }

    suspend fun markWrongCorrectedWithPrevious(questionId: Long, now: Long): WrongItemState? {
        val previous = database.withTransaction {
            val existing = wrongDao.getByQuestion(questionId)?.toDomain() ?: return@withTransaction null
            val updated = WrongItemStateMachine.markMastered(existing, now)
            wrongDao.upsert(updated.toEntity())
            existing
        }
        if (previous != null) emitSync("wrong")
        return previous
    }

    suspend fun restoreWrongItem(state: WrongItemState) {
        database.withTransaction {
            wrongDao.upsert(state.toEntity())
        }
        emitSync("wrong")
    }

    suspend fun getWrongRows(): List<WrongQuestionItem> {
        val images = imageDao.getForWrongItems().groupBy { it.questionId }
        return wrongDao.getRows().map { row -> row.toDomain().copy(images = images[row.questionId].orEmpty().map {
            QuestionImage(it.fileName, it.width, it.height)
        }) }
    }

    suspend fun getPendingWrongRows(bankId: Long? = null, questionId: Long? = null, questionIds: Set<Long>? = null): List<WrongQuestionItem> {
        if (questionIds != null && questionIds.isEmpty()) return emptyList()
        val rows = wrongDao.getPendingRows(bankId, questionId).let { pending ->
            if (questionIds == null) pending else pending.filter { it.questionId in questionIds }
        }
        if (rows.isEmpty()) return emptyList()
        val images = rows.map { it.questionId }.distinct()
            .chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { imageDao.getByQuestionIds(it) }
            .groupBy { it.questionId }
        return rows.map { row ->
            row.toDomain().copy(
                images = images[row.questionId].orEmpty().map { QuestionImage(it.fileName, it.width, it.height) },
            )
        }
    }

    suspend fun isFavorite(questionId: Long): Boolean = favoriteDao.count(questionId) > 0

    suspend fun getFavoriteIdsForBank(bankId: Long): Set<Long> =
        favoriteDao.getIdsForBank(bankId).toSet()

    suspend fun getAllFavoriteIds(): Set<Long> = favoriteDao.getAllIds().toSet()

    suspend fun getMasteredQuestionIds(): Set<Long> = masteredQuestionDao.getAllIds().toSet()

    suspend fun getMasteredCountsByBank(): Map<Long, Int> =
        masteredQuestionDao.getMasteredCountsByBank().associate { it.bankId to it.count }

    fun observeMasteredQuestionIds(): Flow<Set<Long>> =
        masteredQuestionDao.observeAllIds().map { it.toSet() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun markQuestionMastered(questionId: Long, masteredAt: Long) {
        require(questionId > 0 && masteredAt >= 0)
        var wrongUpdated = false
        database.withTransaction {
            masteredQuestionDao.upsert(MasteredQuestionEntity(questionId = questionId, masteredAt = masteredAt))
            val existingWrong = wrongDao.getByQuestion(questionId)?.toDomain()
            if (existingWrong != null) {
                val updatedWrong = WrongItemStateMachine.markMastered(existingWrong, masteredAt)
                if (updatedWrong != existingWrong) {
                    wrongDao.upsert(updatedWrong.toEntity())
                    wrongUpdated = true
                }
            }
        }
        emitSync("mastery")
        if (wrongUpdated) {
            emitSync("wrong")
        }
    }

    suspend fun unmarkQuestionMastered(questionId: Long) {
        masteredQuestionDao.delete(questionId)
        emitSync("mastery")
    }

    suspend fun restoreMasteredQuestions(questionIds: Collection<Long>) {
        if (questionIds.isNotEmpty()) {
            masteredQuestionDao.deleteByIds(questionIds)
            emitSync("mastery")
        }
    }

    fun observeQuestionHighlights(questionId: Long): Flow<List<HighlightSpan>> =
        questionHighlightDao.observeByQuestion(questionId)
            .map { row -> HighlightSpans.decode(row?.spansJson) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)

    suspend fun getQuestionHighlights(questionId: Long): List<HighlightSpan> =
        HighlightSpans.decode(questionHighlightDao.getByQuestion(questionId)?.spansJson)

    suspend fun getQuestionHighlightsByIds(questionIds: Collection<Long>): Map<Long, List<HighlightSpan>> {
        if (questionIds.isEmpty()) return emptyMap()
        return questionIds.distinct().chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { chunk -> questionHighlightDao.getByQuestionIds(chunk) }
            .associate { row -> row.questionId to HighlightSpans.decode(row.spansJson) }
    }

    suspend fun getAiExplainedQuestionIds(questionIds: Collection<Long>): Set<Long> {
        if (questionIds.isEmpty()) return emptySet()
        return questionIds.distinct().chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { chunk -> aiExplanationDao.getExplainedIds(chunk) }
            .toSet()
    }

    suspend fun saveQuestionHighlights(questionId: Long, spans: List<HighlightSpan>, updatedAt: Long) {
        require(questionId > 0 && updatedAt >= 0)
        if (spans.isEmpty()) {
            questionHighlightDao.delete(questionId)
        } else {
            questionHighlightDao.upsert(
                QuestionHighlightEntity(
                    questionId = questionId,
                    spansJson = HighlightSpans.encode(spans),
                    updatedAt = updatedAt,
                ),
            )
        }
        emitSync("highlights")
    }

    suspend fun addQuestionHighlight(
        questionId: Long,
        stemLength: Int,
        start: Int,
        end: Int,
        color: HighlightColor = HighlightColor.YELLOW,
        now: Long = System.currentTimeMillis(),
    ): List<HighlightSpan> {
        val merged = database.withTransaction {
            val current = HighlightSpans.decode(questionHighlightDao.getByQuestion(questionId)?.spansJson)
            val updated = HighlightSpans.merge(current, HighlightSpan(start, end, color), stemLength)
            saveQuestionHighlightsInternal(questionId, updated, now)
            updated
        }
        emitSync("highlights")
        return merged
    }

    private suspend fun saveQuestionHighlightsInternal(questionId: Long, spans: List<HighlightSpan>, updatedAt: Long) {
        require(questionId > 0 && updatedAt >= 0)
        if (spans.isEmpty()) {
            questionHighlightDao.delete(questionId)
        } else {
            questionHighlightDao.upsert(
                QuestionHighlightEntity(
                    questionId = questionId,
                    spansJson = HighlightSpans.encode(spans),
                    updatedAt = updatedAt,
                ),
            )
        }
    }

    suspend fun clearQuestionHighlights(questionId: Long) {
        questionHighlightDao.delete(questionId)
        emitSync("highlights")
    }

    suspend fun toggleFavorite(questionId: Long, now: Long): Boolean {
        val added = database.withTransaction {
            val exists = favoriteDao.count(questionId) > 0
            if (exists) {
                favoriteDao.delete(questionId)
                false
            } else {
                favoriteDao.upsert(FavoriteEntity(questionId = questionId, createdAt = now))
                true
            }
        }
        emitSync("favorites")
        return added
    }

    suspend fun getNote(questionId: Long): String? = noteDao.get(questionId)?.content

    suspend fun saveNote(questionId: Long, content: String, now: Long) {
        database.withTransaction {
            if (content.isBlank()) {
                noteDao.delete(questionId)
                return@withTransaction
            }
            val existing = noteDao.get(questionId)
            noteDao.upsert(
                NoteEntity(
                    questionId = questionId,
                    content = content.trim(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
        }
        emitSync("notes")
    }

    suspend fun saveSequencePosition(
        bankId: Long,
        currentIndex: Int,
        now: Long,
        clientUpdatedAt: Long? = null,
    ): SequencePositionResult {
        val result = database.withTransaction {
            val existing = progressDao.get(bankId, PracticeMode.SEQUENCE.name)
            // 比较与保存须处于同一事务。电脑时钟可能超前，不能将它写为手机的进度时间。
            val eventTime = minOf(now, clientUpdatedAt ?: now)
            // 旧版可能已记录未来时间。事务内读取手机当前时间，避免误把延迟到达的保存当成时钟回拨。
            if (existing != null && eventTime < existing.lastOpenedAt &&
                existing.lastOpenedAt <= System.currentTimeMillis()
            ) {
                return@withTransaction SequencePositionResult(existing, skippedStale = true)
            }
            val roundStartedAt = existing?.roundStartedAt ?: 0L
            val progress = PracticeProgressEntity(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE.name,
                currentIndex = currentIndex.coerceAtLeast(0),
                answeredCount = attemptDao.countSequenceAnswered(bankId, roundStartedAt),
                lastOpenedAt = now,
                roundStartedAt = roundStartedAt,
            )
            progressDao.upsert(progress)
            SequencePositionResult(progress, skippedStale = false)
        }
        if (!result.skippedStale) emitSync("progress")
        return result
    }

    suspend fun startNewRound(bankId: Long, now: Long) {
        progressDao.upsert(
            PracticeProgressEntity(
                bankId = bankId,
                mode = PracticeMode.SEQUENCE.name,
                currentIndex = 0,
                answeredCount = 0,
                lastOpenedAt = now,
                roundStartedAt = now,
            ),
        )
        emitSync("progress")
    }

    suspend fun getSequenceProgress(bankId: Long): PracticeProgressEntity? =
        progressDao.get(bankId, PracticeMode.SEQUENCE.name)

    suspend fun getSequenceRoundAttempts(bankId: Long, since: Long): List<AttemptSeed> =
        attemptDao.sequenceAttemptsSince(bankId, since).map { it.toSeed() }

    suspend fun statsFor(questionIds: List<Long>): Map<Long, AttemptStatRow> =
        if (questionIds.isEmpty()) emptyMap()
        else questionIds.distinct().chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { attemptDao.statsFor(it) }
            .associateBy { it.questionId }

    suspend fun findRelatedQuestionIds(
        question: Question,
        limit: Int = 15,
        excludeIds: Set<Long> = emptySet(),
    ): List<Long> {
        if (limit <= 0) return emptyList()
        val candidates = withContext(Dispatchers.IO) {
            questionDao.getRelatedCandidatesByBank(question.bankId)
        }
        return withContext(Dispatchers.Default) {
            rankRelatedCandidateIds(
                target = QuestionRelatedRow(
                    id = question.id,
                    bankId = question.bankId,
                    stem = question.stem,
                    tags = question.tags,
                    knowledgePoint = question.knowledgePoint,
                ),
                candidates = if (excludeIds.isEmpty()) candidates else candidates.filterNot { it.id in excludeIds },
                limit = limit,
            )
        }
    }

    suspend fun findRelatedQuestions(
        question: Question,
        limit: Int = 15,
        excludeIds: Set<Long> = emptySet(),
    ): List<Question> {
        val ids = findRelatedQuestionIds(question, limit, excludeIds)
        if (ids.isEmpty()) return emptyList()
        return getQuestionsByIds(ids)
    }

    suspend fun recentHistoryFor(questionIds: List<Long>, limit: Int = 5): Map<Long, List<Boolean>> {
        if (questionIds.isEmpty() || limit <= 0) return emptyMap()
        val points = buildList {
            questionIds.distinct().chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
                val rows = attemptDao.attemptsByQuestionIdsDesc(chunk)
                var currentQuestionId = Long.MIN_VALUE
                var countForQuestion = 0
                for (row in rows) {
                    if (row.questionId != currentQuestionId) {
                        currentQuestionId = row.questionId
                        countForQuestion = 0
                    }
                    if (countForQuestion >= limit) continue
                    countForQuestion++
                    add(
                        AttemptHistoryPoint(
                            id = row.id,
                            questionId = row.questionId,
                            isCorrect = row.isCorrect,
                            answerViewed = row.answerViewed,
                            answeredAt = row.answeredAt,
                        ),
                    )
                }
            }
        }
        return computeRecentHistory(points, limit)
    }

    suspend fun mistakeReasonsFor(questionIds: List<Long>): Map<Long, MistakeReason> {
        if (questionIds.isEmpty()) return emptyMap()
        return questionIds.distinct().chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { chunk -> wrongDao.getMistakeReasonsFor(chunk) }
            .mapNotNull { row ->
                mistakeReasonFromStorage(row.mistakeReason)?.let { reason -> row.questionId to reason }
            }
            .toMap()
    }

    suspend fun setMistakeReason(questionId: Long, reason: MistakeReason?) {
        require(questionId > 0)
        wrongDao.updateMistakeReason(questionId, reason?.name)
        emitSync("wrong")
    }

    suspend fun getAttemptStatRecords(bankId: Long? = null): List<AttemptStatRecord> =
        (if (bankId == null) attemptDao.getAll() else attemptDao.getByBank(bankId)).map {
            AttemptStatRecord(
                questionId = it.questionId,
                bankId = it.bankId,
                answeredAt = it.answeredAt,
                isCorrect = it.isCorrect,
                sessionId = it.sessionId,
                answerViewed = it.answerViewed,
            )
        }

    suspend fun getLegacySessionRecords(bankId: Long? = null): List<LegacySessionRecord> =
        (if (bankId == null) sessionDao.getAll() else sessionDao.getByBank(bankId)).map {
            LegacySessionRecord(
                id = it.id,
                bankId = it.bankId,
                answeredCount = it.answeredCount,
                correctCount = it.correctCount,
                at = it.endedAt ?: it.startedAt,
                answeredQuestionIds = JsonCodec.decodeAnswers(it.answersJson).keys,
                status = it.status,
            )
        }

    suspend fun commitPracticeAnswer(commit: PracticeCommit) {
        require(commit.mode != PracticeMode.EXAM) { "模考须交卷后计入" }
        val (committed, flashcardUpdated) = database.withTransaction {
            require(commit.submissionId.isNotBlank())
            val inserted = attemptDao.insertIfNew(
                QuestionAttemptEntity(
                    questionId = commit.questionId,
                    bankId = commit.questionBankId,
                    mode = commit.mode.name,
                    answer = commit.answer,
                    isCorrect = commit.isCorrect,
                    answeredAt = commit.answeredAt,
                    submissionId = commit.submissionId,
                    answerViewed = commit.answerViewed,
                ),
            )
            if (inserted == -1L) return@withTransaction false to false
            val scheduledFlashcard = applyOutcome(
                questionId = commit.questionId,
                bankId = commit.questionBankId,
                outcome = if (commit.isCorrect) QuestionOutcome.CORRECT else QuestionOutcome.WRONG,
                mode = commit.mode,
                now = commit.answeredAt,
                answerViewed = commit.answerViewed,
                reviewZone = commit.reviewZone,
            )
            if (commit.mode == PracticeMode.SEQUENCE) {
                val previous = progressDao.get(commit.bankId, PracticeMode.SEQUENCE.name)
                val roundStartedAt = previous?.roundStartedAt ?: commit.roundStartedAt
                val newerPositionSaved = previous != null && commit.answeredAt < previous.lastOpenedAt
                val resolvedIndex = if (newerPositionSaved) {
                    previous!!.currentIndex
                } else {
                    commit.currentIndex ?: previous?.currentIndex ?: 0
                }
                progressDao.upsert(
                    PracticeProgressEntity(
                        bankId = commit.bankId,
                        mode = PracticeMode.SEQUENCE.name,
                        currentIndex = resolvedIndex.coerceAtLeast(0),
                        answeredCount = attemptDao.countSequenceAnswered(commit.bankId, roundStartedAt),
                        lastOpenedAt = maxOf(commit.answeredAt, previous?.lastOpenedAt ?: 0L),
                        roundStartedAt = roundStartedAt,
                    ),
                )
            }
            true to scheduledFlashcard
        }
        if (committed) {
            emitSync("progress")
            if (commit.mode != PracticeMode.RECITE && commit.mode != PracticeMode.FLASHCARD) {
                emitSync("wrong")
            }
            if (flashcardUpdated) {
                emitSync("flashcards")
            }
        }
    }

    private suspend fun applyOutcome(
        questionId: Long,
        bankId: Long,
        outcome: QuestionOutcome,
        mode: PracticeMode,
        now: Long,
        answerViewed: Boolean = false,
        reviewZone: ZoneId = ZoneId.systemDefault(),
        scheduleEssay: Boolean? = null,
        wrongById: Map<Long, WrongItemEntity>? = null,
        flashcardsById: Map<Long, FlashcardReviewEntity>? = null,
    ): Boolean {
        val existing = (if (wrongById != null) wrongById[questionId] else wrongDao.getByQuestion(questionId))?.toDomain()
        val updated = WrongItemStateMachine.onAnswer(
            current = existing, questionId = questionId, bankId = bankId, mode = mode,
            isCorrect = outcome == QuestionOutcome.CORRECT, answerViewed = answerViewed,
            threshold = masteryThreshold(), now = now,
        )
        if (updated != null && updated != existing) wrongDao.upsert(updated.toEntity())
        if (!answerViewed && mode != PracticeMode.RECITE && mode != PracticeMode.FLASHCARD &&
            (scheduleEssay ?: (questionDao.getById(questionId)?.type == com.xjb.linti.domain.QuestionType.ESSAY.name))) {
            val prior = (if (flashcardsById != null) flashcardsById[questionId] else flashcardDao.get(questionId))?.toReview()
            val review = FlashcardSchedule.review(questionId, bankId, prior, outcome == QuestionOutcome.CORRECT, QuizClock { now }, reviewZone)
            val scheduled = if (prior == null) review.copy(firstReviewedAt = 0L) else review
            flashcardDao.upsert(scheduled.toEntity())
            return true
        }
        return false
    }

    private fun buildSessionEntity(snapshot: SessionSnapshot): QuizSessionEntity =
        QuizSessionEntity(
            bankId = snapshot.bankId,
            bankName = snapshot.bankName,
            mode = snapshot.mode.name,
            configJson = JsonCodec.encodeExamConfig(snapshot.config),
            questionIdsJson = JsonCodec.encodeLongList(snapshot.questions.map { it.questionId }),
            answersJson = JsonCodec.encodeAnswers(snapshot.answers),
            flagsJson = JsonCodec.encodeLongSet(snapshot.flaggedIds),
            bookmarksJson = JsonCodec.encodeLongSet(snapshot.bookmarkedIds),
            startedAt = snapshot.startedAt,
            endedAt = snapshot.endedAt,
            score = snapshot.grading.totalScore,
            passed = snapshot.grading.passed,
            statsJson = JsonCodec.encodeTypeStats(snapshot.grading.typeStats),
            status = "COMPLETED",
            answeredCount = snapshot.grading.answeredCount,
            correctCount = snapshot.grading.correctCount,
            wrongCount = snapshot.grading.wrongCount,
            unansweredCount = snapshot.grading.unansweredCount,
        )

    suspend fun createExamDraft(snapshot: ExamDraftSnapshot) {
        val (entity, chunks) = withContext(Dispatchers.Default) { ExamDraftCodec.encodeInitial(snapshot) }
        suspend fun insertDraft() = database.withTransaction {
            examDraftDao.insert(entity)
            examDraftDao.insertChunks(chunks)
        }
        val store = imageStore
        if (store == null || snapshot.questions.none { it.images.isNotEmpty() }) {
            insertDraft()
        } else {
            store.withDirectoryLock {
                require(snapshot.questions.all { question -> question.images.all { store.file(it).isFile } }) {
                    "考试题图已丢失，请重新选择题目"
                }
                insertDraft()
            }
        }
        emitSync("exams")
    }

    suspend fun hasExamDraft(bankId: Long): Boolean = examDraftDao.getByBank(bankId) != null

    suspend fun getExamDraft(bankId: Long): ExamDraftSnapshot? {
        val stored = database.withTransaction {
            val entity = examDraftDao.getByBank(bankId) ?: return@withTransaction null
            entity to examDraftDao.getChunks(entity.draftId)
        } ?: return null
        return withContext(Dispatchers.Default) { ExamDraftCodec.decode(stored.first, stored.second) }
    }

    private suspend fun validExamRecords(records: List<ExamRecord>): List<ExamRecord> {
        if (records.isEmpty()) return emptyList()
        val existingQuestions = records.map { it.questionId }.distinct().chunked(SQL_IN_CHUNK_SIZE)
            .flatMap { questionDao.getByIds(it) }.associateBy { it.id }
        return records
            .filter { it.answer.isNotBlank() && existingQuestions[it.questionId]?.bankId == it.bankId }
            .distinctBy { it.questionId }
    }

    private suspend fun saveExamAttempt(record: ExamRecord, draftId: String, now: Long, sessionId: Long? = null) {
        val submissionId = "exam:$draftId:${record.questionId}"
        val inserted = attemptDao.insertIfNew(
            QuestionAttemptEntity(
                questionId = record.questionId,
                bankId = record.bankId,
                mode = PracticeMode.EXAM.name,
                answer = record.answer,
                isCorrect = record.isCorrect,
                answeredAt = now,
                sessionId = sessionId,
                submissionId = submissionId,
            ),
        )
        if (inserted == -1L && sessionId != null) {
            attemptDao.attachExamSession(submissionId, sessionId)
        }
    }

    private suspend fun refreshSequenceAnsweredCount(
        bankIds: Collection<Long>,
        fallbackTimestamp: Long,
    ): Boolean {
        var changed = false
        bankIds.distinct().forEach { bankId ->
            val existing = progressDao.get(bankId, PracticeMode.SEQUENCE.name)
            val roundStartedAt = existing?.roundStartedAt ?: 0L
            val answeredCount = attemptDao.countSequenceAnswered(bankId, roundStartedAt)
            if (existing == null && answeredCount == 0) return@forEach
            if (existing != null && existing.answeredCount == answeredCount) return@forEach
            progressDao.upsert(
                PracticeProgressEntity(
                    bankId = bankId,
                    mode = PracticeMode.SEQUENCE.name,
                    currentIndex = existing?.currentIndex ?: 0,
                    answeredCount = answeredCount,
                    lastOpenedAt = existing?.lastOpenedAt ?: fallbackTimestamp,
                    roundStartedAt = roundStartedAt,
                ),
            )
            changed = true
        }
        return changed
    }

    suspend fun saveExamDraft(
        snapshot: ExamDraftSnapshot,
        lockedRecords: List<ExamRecord> = emptyList(),
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val progress = withContext(Dispatchers.Default) { ExamDraftCodec.encodeProgress(snapshot) }
        val (updated, progressUpdated) = database.withTransaction {
            if (examDraftDao.updateIfNewer(snapshot.draftId, snapshot.revision) == 1) {
                examDraftDao.deleteProgress(snapshot.draftId)
                examDraftDao.insertChunks(progress)
                // Only final submission updates mistakes and review schedules.
                val validLocked = validExamRecords(lockedRecords)
                validLocked.forEach { saveExamAttempt(it, snapshot.draftId, now) }
                val refreshed = if (validLocked.isNotEmpty()) {
                    refreshSequenceAnsweredCount(validLocked.map { it.bankId }, now)
                } else {
                    false
                }
                true to refreshed
            } else {
                val current = examDraftDao.getByBank(snapshot.bankId)
                (current?.draftId == snapshot.draftId && current.revision >= snapshot.revision) to false
            }
        }
        if (updated) emitSync("exams")
        if (progressUpdated) emitSync("progress")
        return updated
    }

    suspend fun discardExamDraft(draftId: String): Boolean {
        val deleted = examDraftDao.deleteById(draftId) == 1
        if (deleted) emitSync("exams")
        cleanImages()
        return deleted
    }

    suspend fun submitExamSession(
        snapshot: SessionSnapshot,
        records: List<ExamRecord>,
        draftId: String,
        reviewZone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val (sessionId, flashcardUpdated, progressUpdated) = database.withTransaction {
            check(examDraftDao.deleteById(draftId) == 1) { "考试进度已不存在" }
            val createdId = sessionDao.insert(buildSessionEntity(snapshot))
            // 原卷快照与成绩同事务写入：任一步失败整笔回滚，
            // 不会出现有成绩无原卷的半条记录，草稿仍可续考或重试。
            if (snapshot.mode == PracticeMode.EXAM) {
                val paper = ExamPaperCodec.encode(createdId, snapshot.questions, snapshot.grading)
                examPaperDao.insert(paper.first)
                examPaperDao.insertChunks(paper.second)
            }
            val validRecords = validExamRecords(records)
            val validIds = validRecords.map { it.questionId }
            val existingWrongById = if (validIds.isEmpty()) emptyMap() else {
                validIds.chunked(SQL_IN_CHUNK_SIZE)
                    .flatMap { wrongDao.getByQuestionIds(it) }
                    .associateBy { it.questionId }
            }
            val existingFlashcardsById = if (validIds.isEmpty()) emptyMap() else {
                validIds.chunked(SQL_IN_CHUNK_SIZE)
                    .flatMap { flashcardDao.getByQuestionIds(it) }
                    .associateBy { it.questionId }
            }
            val questionTypeById = snapshot.questions.associate { it.questionId to it.type }
            var scheduledFlashcard = false
            validRecords.forEach { record ->
                saveExamAttempt(record, draftId, snapshot.endedAt, createdId)
                if (applyOutcome(
                        questionId = record.questionId,
                        bankId = record.bankId,
                        outcome = if (record.isCorrect) QuestionOutcome.CORRECT else QuestionOutcome.WRONG,
                        mode = snapshot.mode,
                        now = snapshot.endedAt,
                        reviewZone = reviewZone,
                        scheduleEssay = questionTypeById[record.questionId] == com.xjb.linti.domain.QuestionType.ESSAY,
                        wrongById = existingWrongById,
                        flashcardsById = existingFlashcardsById,
                    )
                ) {
                    scheduledFlashcard = true
                }
            }
            val refreshed = if (validRecords.isNotEmpty()) {
                refreshSequenceAnsweredCount(validRecords.map { it.bankId }, snapshot.endedAt)
            } else {
                false
            }
            Triple(createdId, scheduledFlashcard, refreshed)
        }
        emitSync("exams")
        emitSync("wrong")
        if (progressUpdated) emitSync("progress")
        if (flashcardUpdated) emitSync("flashcards")
        return sessionId
    }

    suspend fun getExamHistory(): List<ExamHistoryEntry> =
        sessionDao.getCompletedExamSummaries().map { it.toExamHistoryEntry() }

    suspend fun getExamHistoryDetail(sessionId: Long): ExamHistoryDetail? =
        sessionDao.getById(sessionId)?.let { session ->
            session.toExamHistoryDetail(
                hasPaper = session.mode == PracticeMode.EXAM.name &&
                    session.status == SessionBackfill.COMPLETED &&
                    examPaperDao.hasPaper(sessionId),
            )
        }

    /** 删除一条已交卷的模考历史记录（原卷快照随会话级联删除）。 */
    suspend fun deleteExamHistory(sessionId: Long) {
        val deleted = database.withTransaction {
            val session = sessionDao.getById(sessionId) ?: return@withTransaction false
            if (session.mode == PracticeMode.EXAM.name && session.status == SessionBackfill.COMPLETED) {
                sessionDao.deleteById(sessionId)
                true
            } else {
                false
            }
        }
        if (deleted) emitSync("exams")
        cleanImages()
    }

    /** 清空全部已交卷的模考历史记录。 */
    suspend fun clearExamHistory() {
        database.withTransaction { sessionDao.deleteCompletedExamSessions() }
        emitSync("exams")
        cleanImages()
    }

    /**
     * 读取已交卷模考的原卷：只认 EXAM + COMPLETED 的场次，且必须有快照。
     * 快照缺块或损坏时抛错，由上层显示「试卷读取失败」；旧场次无快照返回 null。
     */
    suspend fun getExamPaperReview(sessionId: Long): ExamPaperReview? = withContext(Dispatchers.IO) {
        val session = sessionDao.getById(sessionId) ?: return@withContext null
        if (session.mode != PracticeMode.EXAM.name || session.status != SessionBackfill.COMPLETED) {
            return@withContext null
        }
        val entity = examPaperDao.getBySession(sessionId) ?: return@withContext null
        val questions = ExamPaperCodec.decode(entity, examPaperDao.getChunks(sessionId))
        ExamPaperReview(
            sessionId = sessionId,
            bankName = session.bankName,
            submittedAt = session.endedAt?.takeIf { it > 0 },
            questions = questions,
        )
    }

    suspend fun getAllSessions(): List<QuizSessionEntity> = sessionDao.getAll()

    suspend fun getSession(sessionId: Long): QuizSessionEntity? = sessionDao.getById(sessionId)

    suspend fun getAnsweredQuestionIds(bankId: Long): Set<Long> {
        val result = attemptDao.answeredQuestionIds(bankId).toMutableSet()
        val sessions = sessionDao.getCompletedForBank(bankId)
        if (sessions.isNotEmpty()) {
            val backfilledIds = attemptDao.sessionIdsForBank(bankId).toSet()
            sessions.asSequence()
                .filter { it.id !in backfilledIds }
                .flatMap { JsonCodec.decodeAnswers(it.answersJson).keys.asSequence() }
                .forEach { result += it }
        }
        return result
    }

    suspend fun studyAggregate(
        todayStart: Long,
        zone: java.time.ZoneId,
        today: LocalDate = LocalDate.now(zone),
    ) = StudyStatsCalculator.aggregateForScope(
        attempts = getAttemptStatRecords(),
        sessions = getLegacySessionRecords(),
        todayStart = todayStart,
        zone = zone,
        bankId = null,
        today = today,
    )

    private data class TodayReviewRaw(
        val pendingIds: List<Long>,
        val questionHeaders: List<QuestionHeaderRow>,
        val reviewEntities: List<FlashcardReviewEntity>,
        val masteredIdList: List<Long>,
    )

    fun observeTodayReviewSummary(
        now: () -> Long,
        zone: ZoneId = ZoneId.systemDefault(),
        dailyNewCards: () -> Int? = { null },
        excludeMastered: () -> Boolean = { false },
        clockTicker: Flow<Long> = kotlinx.coroutines.flow.flowOf(0L),
        excludeMasteredFlow: Flow<Boolean>? = null,
    ): Flow<TodayReviewSummary> {
        val skipMasteredFlow = excludeMasteredFlow ?: kotlinx.coroutines.flow.flowOf(false)
        val baseFlow = combine(
            wrongDao.observePendingIds(),
            questionDao.observeFlashcardHeaders(),
            flashcardDao.observeAll(),
            masteredQuestionDao.observeAllIds(),
        ) { pendingIds, questionHeaders, reviewEntities, masteredIdList ->
            TodayReviewRaw(pendingIds, questionHeaders, reviewEntities, masteredIdList)
        }
        return combine(baseFlow, clockTicker, skipMasteredFlow) { raw, _, flowSkipMastered ->
            val skipMastered = if (excludeMasteredFlow != null) flowSkipMastered else excludeMastered()
            val masteredIds = if (skipMastered) raw.masteredIdList.toSet() else emptySet()
            val pendingWrongIds = raw.pendingIds.asSequence()
                .filter { it !in masteredIds }
                .toSet()
            val questions = raw.questionHeaders
                .asSequence()
                .filter { it.id !in masteredIds }
                .map { Question(id = it.id, bankId = it.bankId) }
                .toList()
            val reviews = raw.reviewEntities.map { it.toReview() }
            val queue = FlashcardSchedule.queue(
                questions = questions,
                reviews = reviews,
                dailyNewLimit = dailyNewCards(),
                clock = QuizClock { now() },
                zone = zone,
            )
            TodayReviewSummary(
                dueFlashcardIds = queue.questions.map { it.id }.toSet(),
                pendingWrongIds = pendingWrongIds,
            )
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    suspend fun studyStatsData(
        bankId: Long?,
        today: LocalDate,
        zone: ZoneId,
    ): StudyStatsData = withContext(Dispatchers.IO) {
        val attempts = getAttemptStatRecords(bankId)
        val sessions = getLegacySessionRecords(bankId)
        val questions = (if (bankId == null) questionDao.getStatRowsAll() else questionDao.getStatRowsByBank(bankId))
            .map { it.toStatQuestion() }
        val weakChapters = if (bankId == null) emptyList() else {
            val chapters = chapterDao.getByBank(bankId).map { it.toChapter() }
            StudyStatsCalculator.computeWeakChapters(
                bankId = bankId,
                chapters = chapters,
                questions = questions,
                attempts = attempts,
                legacySessions = sessions,
            )
        }
        val todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val summaryAndTrends = StudyStatsCalculator.computeSummaryAndTrends(
            attempts = attempts,
            sessions = sessions,
            todayStart = todayStart,
            zone = zone,
            today = today,
            bankId = bankId,
            maxTrendDays = 84,
        )
        val pendingWrong = wrongDao.countPending(bankId)
        StudyStatsData(
            aggregate = summaryAndTrends.aggregate,
            pendingWrong = pendingWrong,
            totalQuestions = questions.size,
            trend14Days = summaryAndTrends.trend14Days,
            trend30Days = summaryAndTrends.trend30Days,
            heatmap84Days = summaryAndTrends.heatmap84Days,
            typeStats = StudyStatsCalculator.typeBreakdown(attempts, questions, bankId),
            weakTags = StudyStatsCalculator.weakTags(attempts, questions, bankId),
            weakChapters = weakChapters,
        )
    }

    private suspend fun buildBackupPayload(now: Long): BackupPayload = database.withTransaction {
        val examDrafts = examDraftDao.getAll()
        val payload = BackupPayload(
            exportedAt = now,
            banks = bankDao.getAll(),
            chapters = chapterDao.getAll(),
            pastPapers = pastPaperDao.getAll(),
            pastPaperItems = pastPaperDao.getAllItems(),
            questions = questionDao.getAll(),
            questionGroups = questionGroupDao.getAll(),
            questionHighlights = questionHighlightDao.getAll(),
            questionImages = imageDao.getAll(),
            aiExplanations = aiExplanationDao.getAll(),
            aiQuestionDrafts = aiQuestionDraftDao.getAll(),
            importJobs = importJobDao.getAll(),
            importReviewDrafts = readImportReviewDraftsForBackupLocked(),
            favorites = favoriteDao.getAll(),
            notes = noteDao.getAll(),
            wrongItems = wrongDao.getAll(),
            masteredQuestions = masteredQuestionDao.getAll(),
            flashcardReviews = flashcardDao.getAll(),
            progress = progressDao.getAll(),
            sessions = sessionDao.getAll(),
            questionAttempts = attemptDao.getAll(),
            examPapers = examPaperDao.getAll(),
            examPaperChunks = examPaperDao.getAllChunks(),
            examDrafts = examDrafts,
            examDraftChunks = examDraftDao.getAllChunks(),
        )
        ExamDraftCodec.validateBackup(
            drafts = payload.examDrafts,
            chunks = payload.examDraftChunks,
            bankIds = payload.banks.map { it.id }.toSet(),
        )
        payload.aiQuestionDrafts.forEach { draft ->
            try {
                com.xjb.linti.data.aigeneration.AiDraftCodec.decodeStored(draft.payload, draft.problemsJson)
            } catch (error: com.xjb.linti.data.aigeneration.AiDraftDecodeException) {
                throw IllegalStateException(
                    "AI 出题草稿 #${draft.id} ${error.category}，无法导出；请先修复或删除该草稿",
                    error,
                )
            }
        }
        payload
    }

    private suspend fun readImportReviewDraftsForBackupLocked(): List<BackupImportReview> {
        val drafts = importReviewDraftDao.getAll()
        val manifests = importReviewDraftDao.getAllManifests().associateBy { it.jobId }
        return drafts.map { draft ->
            val json = try {
                val manifest = manifests[draft.jobId]
                if (manifest == null) {
                    draft.payloadJson
                } else {
                    ImportReviewDraftStorage.assemble(manifest, importReviewDraftDao.getChunks(draft.jobId))
                }
            } catch (error: ImportReviewFormatException) {
                throw IllegalStateException(
                    "待校对草稿 #${draft.jobId} 无法读取（${error.category}），请先修复或删除该草稿",
                    error,
                )
            }
            val snapshot = try {
                ImportReviewCodec.decodeStrict(json)
            } catch (error: ImportReviewFormatException) {
                throw IllegalStateException(
                    "待校对草稿 #${draft.jobId} 无法读取（${error.category}），请先修复或删除该草稿",
                    error,
                )
            }
            BackupImportReview(draft.jobId, draft.updatedAt, snapshot)
        }
    }

    suspend fun exportBackupJson(now: Long = System.currentTimeMillis()): String {
        val payload = withContext(Dispatchers.IO) { buildBackupPayload(now) }
        return withContext(Dispatchers.Default) { BackupCodec.encode(payload) }
    }

    suspend fun exportBackup(output: OutputStream, now: Long = System.currentTimeMillis()) {
        val store = requireNotNull(imageStore) { "图片存储不可用" }
        store.withDirectoryLock {
            val payload = buildBackupPayload(now)
            withContext(Dispatchers.IO) {
                BackupArchive.write(output, payload, store)
            }
        }
    }

    suspend fun exportBankShare(
        bankId: Long,
        output: OutputStream,
        now: Long = System.currentTimeMillis(),
    ): BankShareExportResult {
        val store = requireNotNull(imageStore) { "图片存储不可用" }
        return store.withDirectoryLock {
            val payload = database.withTransaction {
                val bank = requireNotNull(bankDao.getById(bankId)) { "题库不存在" }
                val chapters = chapterDao.getByBank(bankId)
                val chapterRefById = chapters.mapIndexed { idx, ch -> ch.id to (idx + 1) }.toMap()
                val groupEntities = questionGroupDao.getByBank(bankId)
                val groupRefById = groupEntities.mapIndexed { idx, g -> g.id to (idx + 1) }.toMap()
                val questionEntities = questionDao.getByBank(bankId)
                val questionEntityById = questionEntities.associateBy { it.id }
                val questions = attachImages(questionEntities)
                val questionRefById = questions.mapIndexed { idx, q -> q.id to (idx + 1) }.toMap()
                val paperEntities = pastPaperDao.getByBank(bankId)
                val itemsByPaperId = if (paperEntities.isEmpty()) {
                    emptyMap()
                } else {
                    paperEntities.map { it.id }
                        .chunked(SQL_IN_CHUNK_SIZE)
                        .flatMap { pastPaperDao.getItemsByPaperIds(it) }
                        .groupBy { it.paperId }
                }
                val pastPapers = paperEntities.map { paper ->
                    val items = itemsByPaperId[paper.id].orEmpty().mapNotNull { item ->
                        val refId = questionRefById[item.questionId] ?: return@mapNotNull null
                        SharedPastPaperItem(
                            questionRefId = refId,
                            position = item.position,
                            originalNumber = item.originalNumber,
                        )
                    }
                    SharedPastPaper(
                        year = paper.year,
                        name = paper.name,
                        sourceCategory = PastPaperSource.entries.firstOrNull { it.name == paper.sourceCategory } ?: PastPaperSource.UNVERIFIED,
                        note = paper.sourceNote,
                        items = items,
                    )
                }
                BankSharePayload(
                    exportedAt = now,
                    bankName = bank.name,
                    bankNote = bank.note,
                    chapters = chapters.mapIndexed { idx, ch ->
                        SharedChapter(refId = idx + 1, name = ch.name, sortOrder = ch.sortOrder)
                    },
                    questionGroups = groupEntities.mapIndexed { idx, g ->
                        SharedQuestionGroup(
                            refId = idx + 1,
                            groupType = QuestionGroupType.entries.firstOrNull { it.name == g.groupType } ?: QuestionGroupType.SHARED_STEM,
                            sharedStem = g.sharedStem,
                            sharedOptions = JsonCodec.decodeOptions(g.sharedOptionsJson),
                        )
                    },
                    questions = questions.mapIndexed { idx, q ->
                        val entity = questionEntityById[q.id]
                        SharedQuestion(
                            refId = idx + 1,
                            chapterRefId = q.chapterId?.let { chapterRefById[it] },
                            groupRefId = entity?.groupId?.let { groupRefById[it] },
                            groupOrder = entity?.groupOrder ?: 0,
                            type = q.type,
                            stem = q.stem,
                            options = q.options,
                            answer = q.answer,
                            explanation = q.explanation,
                            tags = q.tags,
                            knowledgePoint = q.knowledgePoint,
                            sourceNumber = q.sourceNumber,
                            sourceFileName = q.sourceFileName,
                            origin = q.origin,
                            sourceExcerpt = q.sourceExcerpt,
                            acceptedAnswers = q.acceptedAnswers,
                            images = q.images,
                        )
                    },
                    pastPapers = pastPapers,
                )
            }
            withContext(Dispatchers.IO) {
                BankShareArchive.write(output, payload, store)
            }
        }
    }

    private fun preverifyExistingImages(
        store: QuestionImageStore,
        images: Map<String, QuestionImage>,
    ): Set<String> = images.entries.mapNotNull { (name, image) ->
        val target = File(store.directory, name)
        if (target.isFile && runCatching { BackupArchive.verifyImage(target, image) }.isSuccess) name else null
    }.toSet()

    private class RollbackTracker(private val parentDir: File) {
        val installed = mutableListOf<File>()
        data class Original(val backup: File, val target: File, val sha256: String)

        val originals = mutableListOf<Original>()
        var rollbackDir: File? = null
        var keepRollbackDir = false

        fun backupExisting(target: File, name: String): Original {
            val dir = rollbackDir ?: java.nio.file.Files.createTempDirectory(parentDir.toPath(), "restore-rollback-").toFile().also {
                rollbackDir = it
                keepRollbackDir = true
            }
            val backup = File(dir, "original-$name")
            val expected = sha256(target)
            java.nio.file.Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            check(sha256(backup) == expected) { "图片回滚备份校验失败" }
            return Original(backup, target, expected)
        }

        fun markConsistent() {
            keepRollbackDir = false
        }

        fun cleanup(stagedDir: File) {
            stagedDir.deleteRecursively()
            if (!keepRollbackDir) rollbackDir?.deleteRecursively()
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return QuestionImageStore.sha256Hex(digest)
        }
    }

    private fun installStagedImages(
        store: QuestionImageStore,
        stagedDir: File,
        images: Map<String, QuestionImage>,
        validExistingNames: Set<String>,
        tracker: RollbackTracker,
        errorMessage: String,
    ) {
        synchronized(store) {
            store.directory.mkdirs()
            images.keys.forEach { name ->
                val target = File(store.directory, name)
                val alreadyValid = name in validExistingNames && target.isFile
                if (!alreadyValid) {
                    if (target.exists()) {
                        val original = tracker.backupExisting(target, name)
                        tracker.originals += original
                        check(target.delete()) { errorMessage }
                    }
                    check(File(stagedDir, name).renameTo(target)) { errorMessage }
                    tracker.installed += target
                }
            }
        }
    }

    private fun rollbackStagedImages(
        store: QuestionImageStore,
        tracker: RollbackTracker,
        errorLabel: String,
        cause: Throwable,
    ) {
        val rollbackOk = try {
            synchronized(store) {
                val retained = runCatching { store.retainedNames() }.getOrNull() ?: return@synchronized false
                fun retainedFileIsValid(file: File): Boolean = runCatching {
                    file.isFile && sha256File(file) == file.name.substringBefore('.')
                }.getOrDefault(false)
                val removed = tracker.installed.map { target ->
                    runCatching {
                        if (target.name in retained) {
                            retainedFileIsValid(target)
                        } else {
                            !target.exists() || target.delete()
                        }
                    }.getOrDefault(false)
                }.all { it }
                val restored = tracker.originals.asReversed().map { original ->
                    runCatching {
                        if (original.target.name in retained) {
                            retainedFileIsValid(original.target)
                        } else {
                            if (original.target.exists() && !original.target.delete()) {
                                error("无法移除待回滚的新图片")
                            }
                            java.nio.file.Files.copy(
                                original.backup.toPath(),
                                original.target.toPath(),
                                StandardCopyOption.REPLACE_EXISTING,
                            )
                            sha256File(original.target) == original.sha256
                        }
                    }.getOrDefault(false)
                }.all { it }
                removed && restored
            }
        } catch (error: Exception) {
            Log.w("LintiRepository", "回滚图片时发生异常", error)
            false
        }
        if (!rollbackOk) {
            tracker.keepRollbackDir = tracker.rollbackDir != null
            val message = tracker.rollbackDir?.let { "$errorLabel，原文件保留在 ${it.name}" } ?: errorLabel
            Log.w("LintiRepository", message, cause)
            throw IllegalStateException(message, cause)
        }
        tracker.markConsistent()
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return QuestionImageStore.sha256Hex(digest)
    }

    private suspend fun <T> commitStagedImageTransaction(
        store: QuestionImageStore,
        tracker: RollbackTracker,
        rollbackErrorLabel: String,
        block: suspend () -> T,
    ): T {
        val callerJob = currentCoroutineContext()[Job]
        var committed = false
        val result = try {
            withContext(NonCancellable) {
                val value = database.withTransaction {
                    val blockResult = block()
                    if (callerJob?.isActive == false) {
                        throw CancellationException("操作已取消")
                    }
                    blockResult
                }
                committed = true
                tracker.markConsistent()
                value
            }
        } catch (error: Throwable) {
            if (!committed) {
                withContext(NonCancellable) {
                    rollbackStagedImages(store, tracker, rollbackErrorLabel, error)
                }
            }
            throw error
        }
        currentCoroutineContext().ensureActive()
        return result
    }

    suspend fun importBankShare(
        input: InputStream,
        now: Long = System.currentTimeMillis(),
    ): BankShareImportResult {
        val store = requireNotNull(imageStore) { "图片存储不可用" }
        val parentDir = requireNotNull(store.directory.parentFile)
        val result = withContext(Dispatchers.IO) {
            val staged = BankShareArchive.stage(input, parentDir)
            val tracker = RollbackTracker(parentDir)
            try {
                store.withDirectoryLock {
                    try {
                    // 在目录协调器内、事务外预校验本地已存在图片，避免持事务执行流式 SHA-256 与 Bitmap 解码。
                    val validExistingNames = preverifyExistingImages(store, staged.images)
                    commitStagedImageTransaction(store, tracker, "分享图片回滚失败") {
                            val payload = staged.payload
                            val existingNames = bankDao.getAll().map { it.name }.toSet()
                            val targetName = resolveSharedBankName(payload.bankName, existingNames)
                            val newBankId = bankDao.insert(
                                com.xjb.linti.data.db.QuestionBankEntity(
                                    name = targetName,
                                    note = payload.bankNote,
                                    createdAt = now,
                                    updatedAt = now,
                                ),
                            )
                            val chapterIdByRef = mutableMapOf<Int, Long>()
                            payload.chapters.sortedBy { it.sortOrder }.forEachIndexed { idx, ch ->
                                val cid = chapterDao.insert(
                                    ChapterEntity(
                                        bankId = newBankId,
                                        name = ch.name,
                                        sortOrder = idx,
                                        createdAt = now,
                                        updatedAt = now,
                                    ),
                                )
                                chapterIdByRef[ch.refId] = cid
                            }
                            val groupIdByRef = mutableMapOf<Int, Long>()
                            payload.questionGroups.forEach { g ->
                                val gid = questionGroupDao.insert(
                                    QuestionGroupEntity(
                                        bankId = newBankId,
                                        groupType = g.groupType.name,
                                        sharedStem = g.sharedStem,
                                        sharedOptionsJson = JsonCodec.encodeOptions(g.sharedOptions),
                                        createdAt = now,
                                    ),
                                )
                                groupIdByRef[g.refId] = gid
                            }
                            val questionIdByRef = mutableMapOf<Int, Long>()
                            val toInsert = payload.questions.map { q ->
                                Question(
                                    bankId = newBankId,
                                    chapterId = q.chapterRefId?.let { chapterIdByRef[it] },
                                    type = q.type,
                                    stem = q.stem,
                                    options = q.options,
                                    answer = q.answer,
                                    explanation = q.explanation,
                                    tags = q.tags,
                                    knowledgePoint = q.knowledgePoint,
                                    sourceNumber = q.sourceNumber,
                                    sourceFileName = q.sourceFileName.ifBlank { "分享导入" },
                                    origin = q.origin,
                                    sourceExcerpt = q.sourceExcerpt,
                                    acceptedAnswers = q.acceptedAnswers,
                                    images = q.images,
                                    createdAt = now,
                                    updatedAt = now,
                                ).toEntity().copy(
                                    groupId = q.groupRefId?.let { groupIdByRef[it] },
                                    groupOrder = q.groupOrder,
                                )
                            }
                            val insertedIds = questionDao.insertAll(toInsert)
                            val imageEntities = mutableListOf<QuestionImageEntity>()
                            insertedIds.zip(payload.questions).forEach { (newQid, sharedQ) ->
                                questionIdByRef[sharedQ.refId] = newQid
                                require(sharedQ.images.size <= QuestionImageStore.MAX_IMAGES) { "每题最多 4 张图片" }
                                sharedQ.images.forEachIndexed { index, image ->
                                    require(
                                        QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                                            image.width in 1..QuestionImageStore.MAX_EDGE &&
                                            image.height in 1..QuestionImageStore.MAX_EDGE,
                                    ) { "图片引用无效" }
                                    imageEntities += QuestionImageEntity(newQid, index, image.fileName, image.width, image.height)
                                }
                            }
                            if (imageEntities.isNotEmpty()) imageDao.insertAll(imageEntities)
                            payload.pastPapers.forEach { paper ->
                                val paperId = pastPaperDao.insert(
                                    PastPaperEntity(
                                        bankId = newBankId,
                                        year = paper.year,
                                        name = paper.name,
                                        sourceCategory = paper.sourceCategory.name,
                                        sourceNote = paper.note,
                                        createdAt = now,
                                        updatedAt = now,
                                    ),
                                )
                                val items = paper.items.mapIndexed { idx, item ->
                                    PastPaperItemEntity(
                                        paperId = paperId,
                                        questionId = questionIdByRef.getValue(item.questionRefId),
                                        position = idx + 1,
                                        originalNumber = item.originalNumber,
                                    )
                                }
                                if (items.isNotEmpty()) pastPaperDao.insertItems(items)
                            }
                            installStagedImages(store, staged.directory, staged.images, validExistingNames, tracker, "分享图片导入失败")
                            val imported = BankShareImportResult(
                                bankId = newBankId,
                                bankName = targetName,
                                questionCount = payload.questions.size,
                                chapterCount = payload.chapters.size,
                                pastPaperCount = payload.pastPapers.size,
                                imageCount = staged.images.size,
                            )
                            imported
                    }
                    } finally {
                        tracker.cleanup(staged.directory)
                    }
                }
            } finally {
                tracker.cleanup(staged.directory)
            }
        }
        emitSync("banks")
        return result
    }

    private fun resolveSharedBankName(rawName: String, existingNames: Set<String>): String {
        val base = rawName.trim().ifBlank { "分享题库" }
        if (base !in existingNames) return base
        val first = "$base（分享）"
        if (first !in existingNames) return first
        var index = 2
        while ("$base（分享 $index）" in existingNames) index++
        return "$base（分享 $index）"
    }

    suspend fun restoreBackup(input: InputStream) {
        val store = requireNotNull(imageStore) { "图片存储不可用" }
        val parentDir = requireNotNull(store.directory.parentFile)
        withContext(Dispatchers.IO) {
            PushbackInputStream(input.buffered(), 4).use { source ->
                val signature = ByteArray(4)
                val count = source.read(signature)
                if (count > 0) source.unread(signature, 0, count)
                if (count >= 2 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()) {
                    val staged = BackupArchive.stage(source, parentDir)
                    val tracker = RollbackTracker(parentDir)
                    try {
                        store.withDirectoryLock {
                            try {
                                // 在目录协调器内、事务外预校验本地已存在图片，并直接复用 staged.payload / staged.images。
                                val validExistingNames = preverifyExistingImages(store, staged.images)
                                commitStagedImageTransaction(store, tracker, "图片回滚失败") {
                                    restoreBackupPayloadInTransaction(staged.payload, allowImages = true, prevalidatedImageRefs = staged.images)
                                    installStagedImages(store, staged.directory, staged.images, validExistingNames, tracker, "图片恢复失败")
                                }
                            } finally {
                                tracker.cleanup(staged.directory)
                            }
                        }
                    } finally {
                        tracker.cleanup(staged.directory)
                    }
                } else {
                    val buffer = ByteArray(8192)
                    val content = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= BackupArchive.MAX_JSON_BYTES) { "备份文件过大" }
                        content.write(buffer, 0, read)
                    }
                    val json = content.toString(Charsets.UTF_8.name())
                    val payload = BackupCodec.decode(json)
                    require(payload.version < BackupCodec.FIRST_ZIP_VERSION) { "新版备份必须使用 ZIP" }
                    database.withTransaction {
                        restoreBackupPayloadInTransaction(payload, allowImages = false, prevalidatedImageRefs = null)
                    }
                }
            }
        }
        emitSync("banks")
        cleanImages()
    }

    suspend fun restoreBackupJson(json: String) {
        val payload = withContext(Dispatchers.Default) { BackupCodec.decode(json) }
        withContext(Dispatchers.IO) {
            database.withTransaction {
                restoreBackupPayloadInTransaction(payload, allowImages = false, prevalidatedImageRefs = null)
            }
        }
        emitSync("banks")
        cleanImages()
    }

    private suspend fun restoreBackupPayloadInTransaction(
        payload: BackupPayload,
        allowImages: Boolean,
        prevalidatedImageRefs: Map<String, QuestionImage>?,
    ) {
        // 校验先于任何删除：快照版本、归属已交卷模考、题序与分块完整性
        // 任一不通过即抛错回滚，设备原有数据原样保留，不会清空后恢复一半。
        ExamPaperCodec.validateBackup(
            papers = payload.examPapers,
            chunks = payload.examPaperChunks,
            sessions = payload.sessions,
        )
        val imageRefs = prevalidatedImageRefs ?: backupImageReferences(payload)
        require(allowImages || imageRefs.isEmpty()) { "含图片的备份必须使用 ZIP" }
        val questionsById = payload.questions.associateBy { it.id }
        payload.questionImages.groupBy { it.questionId }.forEach { (id, images) ->
            require(id in questionsById && images.size <= QuestionImageStore.MAX_IMAGES &&
                images.map { it.position }.sorted() == images.indices.toList()) { "备份图片顺序或题目引用无效" }
        }
        require(payload.masteredQuestions.map { it.questionId }.distinct().size == payload.masteredQuestions.size &&
            payload.masteredQuestions.all { it.questionId in questionsById && it.masteredAt >= 0 }) { "备份已斩题引用无效" }
        val bankIds = payload.banks.map { it.id }.toSet()
        require(bankIds.size == payload.banks.size && bankIds.all { it > 0 } &&
            questionsById.size == payload.questions.size && payload.questions.all { it.id > 0 && it.bankId in bankIds }) {
            "备份题库或题目引用无效"
        }
        val chaptersById = payload.chapters.associateBy { it.id }
        require(chaptersById.size == payload.chapters.size && payload.chapters.all {
            it.id > 0 && it.bankId in bankIds && it.name.isNotBlank() && it.name == it.name.trim()
        }) { "备份章节引用或名称无效" }
        require(payload.questions.all { q ->
            val cid = q.chapterId ?: return@all true
            val ch = chaptersById[cid]
            ch != null && ch.bankId == q.bankId
        }) { "备份题目章节引用无效" }
        val questionGroupsById = payload.questionGroups.associateBy { it.id }
        require(questionGroupsById.size == payload.questionGroups.size &&
            payload.questionGroups.all { it.id > 0 && it.bankId in bankIds }) {
            "备份题组引用无效"
        }
        require(payload.questions.all { q ->
            val gid = q.groupId ?: return@all true
            val g = questionGroupsById[gid]
            g != null && g.bankId == q.bankId && q.groupOrder >= 0
        }) { "备份题目题组引用无效" }
        require(payload.questionHighlights.map { it.questionId }.distinct().size == payload.questionHighlights.size &&
            payload.questionHighlights.all { it.questionId in questionsById && it.updatedAt >= 0 }) { "备份题干高亮引用无效" }
        require(payload.aiExplanations.map { it.questionId }.distinct().size == payload.aiExplanations.size &&
            payload.aiExplanations.all { it.questionId in questionsById }) { "备份 AI 解析题目引用无效" }
        require(payload.flashcardReviews.map { it.questionId }.distinct().size == payload.flashcardReviews.size) { "备份闪卡引用重复" }
        require(payload.flashcardReviews.all { questionsById[it.questionId]?.bankId == it.bankId }) { "备份闪卡题目引用无效" }
        require(payload.favorites.all { it.questionId in questionsById }) { "备份收藏题目引用无效" }
        require(payload.notes.all { it.questionId in questionsById }) { "备份笔记题目引用无效" }
        require(payload.wrongItems.all { questionsById[it.questionId]?.bankId == it.bankId }) { "备份错题题目引用无效" }
        require(payload.progress.all { it.bankId in bankIds }) { "备份练习进度题库引用无效" }
        require(payload.questionAttempts.all { questionsById[it.questionId]?.bankId == it.bankId }) { "备份答题记录题目引用无效" }
        val importJobIds = payload.importJobs.map { it.id }.toSet()
        require(payload.importJobs.all { it.targetBankId == null || it.targetBankId in bankIds }) { "备份导入记录题库引用无效" }
        require(payload.sessions.all { it.bankId == null || it.bankId in bankIds }) { "备份练习会话题库引用无效" }
        require(payload.aiQuestionDrafts.map { it.id }.distinct().size == payload.aiQuestionDrafts.size &&
            payload.aiQuestionDrafts.all { it.bankId in bankIds && it.createdAt >= 0 }) { "备份 AI 出题草稿引用无效" }
        require(payload.importReviewDrafts.all { it.jobId in importJobIds }) { "备份待校对草稿导入记录引用无效" }
        val decodedExamDrafts = ExamDraftCodec.validateBackup(
            drafts = payload.examDrafts,
            chunks = payload.examDraftChunks,
            bankIds = bankIds,
        )
        val papersById = payload.pastPapers.associateBy { it.id }
        require(papersById.size == payload.pastPapers.size && payload.pastPapers.all {
            it.id > 0 && it.bankId in bankIds && it.year > 0 &&
                it.name.isNotBlank() && it.name == it.name.trim() &&
                PastPaperSource.entries.any { source -> source.name == it.sourceCategory }
        }) { "备份真题卷无效" }
        require(payload.pastPaperItems.all { item ->
            val paper = papersById[item.paperId]
            paper != null && questionsById[item.questionId]?.bankId == paper.bankId &&
                questionsById[item.questionId]?.origin == "IMPORTED" &&
                item.originalNumber.isNotBlank() && item.originalNumber == item.originalNumber.trim()
        }) { "备份真题题目引用无效" }
        payload.pastPaperItems.groupBy { it.paperId }.values.forEach { items ->
            require(items.map { it.questionId }.distinct().size == items.size &&
                items.map { it.originalNumber }.distinct().size == items.size &&
                items.map { it.position }.sorted() == (1..items.size).toList()) { "备份真题题号或顺序无效" }
        }
        examPaperDao.deleteAll()
        examDraftDao.deleteAll()
        sessionDao.deleteAll()
        attemptDao.deleteAll()
        progressDao.deleteAll()
        wrongDao.deleteAll()
        noteDao.deleteAll()
        favoriteDao.deleteAll()
        importJobDao.deleteAll()
        aiQuestionDraftDao.deleteAll()
        masteredQuestionDao.deleteAll()
        questionHighlightDao.deleteAll()
        questionDao.deleteAll()
        questionGroupDao.deleteAll()
        bankDao.deleteAll()

        if (payload.banks.isNotEmpty()) bankDao.insertAll(payload.banks)
        if (payload.aiQuestionDrafts.isNotEmpty()) {
            aiQuestionDraftDao.insertAll(payload.aiQuestionDrafts.map { it.copy(id = 0) })
        }
        val groupIds = mutableMapOf<Long, Pair<Long, Long>>()
        payload.questionGroups.forEach { group ->
            val newId = questionGroupDao.insert(group.copy(id = 0))
            groupIds[group.id] = newId to group.bankId
        }
        val chapterIds = mutableMapOf<Long, Pair<Long, Long>>()
        payload.chapters.forEach { chapter ->
            val newId = chapterDao.insert(chapter.copy(id = 0))
            chapterIds[chapter.id] = newId to chapter.bankId
        }
        val restoredQuestions = payload.questions.map { question ->
            val chapterMapped = question.chapterId?.let { ref ->
                val (newId, _) = chapterIds.getValue(ref)
                newId
            }
            val groupMapped = question.groupId?.let { ref ->
                val (newId, _) = groupIds.getValue(ref)
                newId
            }
            question.copy(chapterId = chapterMapped, groupId = groupMapped)
        }
        val restoredQuestionIds = if (restoredQuestions.isNotEmpty()) questionDao.insertAll(restoredQuestions) else emptyList()
        require(restoredQuestionIds == restoredQuestions.map { it.id }) { "恢复题目编号冲突" }
        val questionIds = restoredQuestions.map { it.id }.zip(restoredQuestionIds).toMap()
        if (payload.questionHighlights.isNotEmpty()) {
            questionHighlightDao.insertAll(payload.questionHighlights.map { it.copy(questionId = questionIds.getValue(it.questionId)) })
        }
        if (payload.masteredQuestions.isNotEmpty()) {
            masteredQuestionDao.insertAll(payload.masteredQuestions.map { it.copy(questionId = questionIds.getValue(it.questionId)) })
        }
        if (payload.questionImages.isNotEmpty()) imageDao.insertAll(payload.questionImages.map {
            it.copy(questionId = questionIds.getValue(it.questionId))
        })
        if (payload.aiExplanations.isNotEmpty()) {
            aiExplanationDao.insertAll(payload.aiExplanations.map { it.copy(questionId = questionIds.getValue(it.questionId)) })
        }
        val pastPaperIds = payload.pastPapers.associate { paper ->
            paper.id to pastPaperDao.insert(paper.copy(id = 0))
        }
        if (payload.pastPaperItems.isNotEmpty()) pastPaperDao.insertItems(payload.pastPaperItems.map {
            it.copy(
                paperId = pastPaperIds.getValue(it.paperId),
                questionId = questionIds.getValue(it.questionId),
            )
        })
        if (payload.importJobs.isNotEmpty()) importJobDao.insertAll(payload.importJobs)
        payload.importReviewDrafts.forEach { review ->
            val remappedChapterId = review.snapshot.targetChapterId?.let { ref ->
                chapterIds[ref]
                    ?.takeIf { (_, bankId) -> review.snapshot.targetBankId == null || bankId == review.snapshot.targetBankId }
                    ?.first
            }
            val remappedSnapshot = if (remappedChapterId == review.snapshot.targetChapterId) {
                review.snapshot
            } else {
                review.snapshot.copy(targetChapterId = remappedChapterId)
            }
            writeImportReviewDraftStorageLocked(review.jobId, remappedSnapshot, review.updatedAt)
        }
        if (payload.favorites.isNotEmpty()) favoriteDao.insertAll(payload.favorites.map {
            it.copy(questionId = questionIds.getValue(it.questionId))
        })
        if (payload.notes.isNotEmpty()) noteDao.insertAll(payload.notes.map {
            it.copy(questionId = questionIds.getValue(it.questionId))
        })
        if (payload.wrongItems.isNotEmpty()) wrongDao.insertAll(payload.wrongItems.map {
            it.copy(questionId = questionIds.getValue(it.questionId))
        })
        if (payload.flashcardReviews.isNotEmpty()) flashcardDao.insertAll(payload.flashcardReviews.map {
            it.copy(questionId = questionIds.getValue(it.questionId))
        })

        val progressRows = if (payload.version < 2) {
            val data = LegacyBackfillData(
                sessions = payload.sessions.map {
                    LegacySessionRow(
                        id = it.id,
                        mode = it.mode,
                        startedAt = it.startedAt,
                        endedAt = it.endedAt,
                        questionIdsJson = it.questionIdsJson,
                        answersJson = it.answersJson,
                        status = it.status,
                    )
                },
                questions = payload.questions.map {
                    LegacyQuestionRow(
                        id = it.id,
                        bankId = it.bankId,
                        type = it.type,
                        answer = it.answer,
                        optionsJson = it.optionsJson,
                    )
                },
                progress = payload.progress.map {
                    LegacyProgressRow(
                        bankId = it.bankId,
                        mode = it.mode,
                        roundStartedAt = it.roundStartedAt,
                    )
                },
            )
            val backfill = SessionBackfill.backfillWithDiagnostics(data)
            if (backfill.diagnostics.hasFindings) {
                Log.w("LintiRepository", "v1 备份会话回填诊断: ${backfill.diagnostics.summary()}")
            }
            val seeds = backfill.attempts
            val counts = backfill.sequenceCounts
            if (seeds.isNotEmpty()) {
                seeds.map { it.toEntity() }.chunked(SQL_IN_CHUNK_SIZE).forEach { attemptDao.insertAll(it) }
            }
            val countsByBank = counts.toMap()
            payload.progress.map { row ->
                if (row.mode == SessionBackfill.SEQUENCE) {
                    row.copy(answeredCount = countsByBank[row.bankId] ?: row.answeredCount)
                } else row
            }
        } else {
            if (payload.questionAttempts.isNotEmpty()) {
                payload.questionAttempts
                    .map { it.copy(questionId = questionIds.getValue(it.questionId)) }
                    .chunked(SQL_IN_CHUNK_SIZE)
                    .forEach { attemptDao.insertAll(it) }
            }
            payload.progress
        }
        if (progressRows.isNotEmpty()) progressDao.insertAll(progressRows)
        if (payload.sessions.isNotEmpty()) sessionDao.insertAll(payload.sessions)
        // 原卷快照在会话之后写入（外键指向 quiz_sessions）
        if (payload.examPapers.isNotEmpty()) examPaperDao.insertAll(payload.examPapers)
        if (payload.examPaperChunks.isNotEmpty()) examPaperDao.insertAllChunks(payload.examPaperChunks)
        decodedExamDrafts.forEach { snapshot ->
            val (entity, rows) = ExamDraftCodec.encodeInitial(snapshot)
            examDraftDao.insert(entity)
            examDraftDao.insertChunks(rows)
        }
    }

    suspend fun seedSampleDataIfEmpty(): Long? {
        val bankId = database.withTransaction {
            if (bankDao.count() > 0) return@withTransaction null
            insertSampleContentLocked()
        }
        if (bankId != null) emitSync("banks")
        return bankId
    }

    suspend fun loadSampleDataIfMissing(): Long? {
        val bankId = database.withTransaction {
            val exists = bankDao.getAll().any { it.name == SampleContent.BANK_NAME }
            if (exists) return@withTransaction null
            insertSampleContentLocked()
        }
        if (bankId != null) emitSync("banks")
        return bankId
    }

    private suspend fun insertSampleContentLocked(): Long {
        val now = System.currentTimeMillis()
        val bankId = bankDao.insert(
            com.xjb.linti.data.db.QuestionBankEntity(
                name = SampleContent.BANK_NAME,
                createdAt = now,
                updatedAt = now,
                note = SampleContent.BANK_NOTE,
            ),
        )
        val entities = SampleContent.questions().map { question ->
            question.copy(
                bankId = bankId,
                sourceFileName = SampleContent.SOURCE_FILE_NAME,
                createdAt = now,
                updatedAt = now,
            ).toEntity()
        }
        questionDao.insertAll(entities)
        importJobDao.insert(
            ImportJobEntity(
                fileName = SampleContent.SOURCE_FILE_NAME,
                mimeType = "text/plain",
                kind = "txt",
                method = "LOCAL",
                status = ImportStatus.CONFIRMED.name,
                recognizedCount = entities.size,
                confirmedCount = entities.size,
                pendingCount = 0,
                failedCount = 0,
                createdAt = now,
                targetBankId = bankId,
                warningsJson = "[]",
            ),
        )
        return bankId
    }

    override suspend fun <T> inImportTransaction(block: suspend () -> T): T {
        val syncCtx = ImportTxSyncContext()
        val result = withImageReferenceLock {
            withContext(syncCtx) {
                database.withTransaction { block() }
            }
        }
        syncCtx.drain().forEach(::emitSyncNow)
        return result
    }

    override suspend fun getImportBank(bankId: Long): QuestionBank? = getBank(bankId)

    override suspend fun createImportBank(name: String, now: Long): Long =
        createBank(name = name, now = now)

    override suspend fun createImportGroup(
        bankId: Long,
        groupType: QuestionGroupType,
        sharedStem: String,
        sharedOptions: List<com.xjb.linti.domain.QuestionOption>,
        now: Long,
    ): Long = questionGroupDao.insert(
        QuestionGroupEntity(
            bankId = bankId,
            groupType = groupType.name,
            sharedStem = sharedStem,
            sharedOptionsJson = JsonCodec.encodeOptions(sharedOptions),
            createdAt = now,
        ),
    )

    override suspend fun insertImportQuestions(questions: List<Question>): List<Long> {
        if (coroutineContext[ImageReferenceLockScope] == null) {
            return withImageReferenceLock {
                database.withTransaction { insertImportQuestionsLocked(questions) }
            }
        }
        return insertImportQuestionsLocked(questions)
    }

    private suspend fun insertImportQuestionsLocked(questions: List<Question>): List<Long> {
        questions.map { it.bankId to it.chapterId }.distinct().forEach { (bankId, chapterId) ->
            validateChapter(bankId, chapterId)
        }
        questions.forEach { question ->
            require(question.images.size <= QuestionImageStore.MAX_IMAGES) { "每题最多 4 张图片" }
            question.images.forEach { image ->
                require(
                    QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                        image.width in 1..QuestionImageStore.MAX_EDGE &&
                        image.height in 1..QuestionImageStore.MAX_EDGE,
                ) { "图片引用无效" }
            }
        }
        val ids = questionDao.insertAll(questions.map { it.toEntity() })
        val imageEntities = buildList {
            ids.zip(questions).forEach { (id, question) ->
                question.images.forEachIndexed { index, image ->
                    add(QuestionImageEntity(id, index, image.fileName, image.width, image.height))
                }
            }
        }
        if (imageEntities.isNotEmpty()) imageDao.insertAll(imageEntities)
        return ids
    }

    override suspend fun getImportJobForConfirm(jobId: Long): ImportJob? = getImportJob(jobId)

    override suspend fun updateImportJobForConfirm(job: ImportJob) {
        updateImportJob(job)
        if (job.status != ImportStatus.REVIEW) {
            importReviewDraftDao.deleteChunks(job.id)
            importReviewDraftDao.deleteManifest(job.id)
            importReviewDraftDao.deleteByJobId(job.id)
        }
        if (job.status == ImportStatus.CONFIRMED) {
            emitSync("questions")
        }
    }

    internal companion object {
        const val SQL_IN_CHUNK_SIZE = com.xjb.linti.data.db.SQL_IN_CHUNK_SIZE
    }
}

/**
 * 同题库相似题排序（排除自身、去重）：
 * 1) 知识点 `knowledgePoint`（trim + 忽略大小写且非空）完全相同；
 * 2) `parseKnowledgeTags` 交集非空（按交集大小降序）；
 * 3) 题干 `QuestionDeduplicator.diceSimilarity >= 0.35`（按相似度降序）。
 */
internal fun rankRelatedCandidateIds(
    target: QuestionRelatedRow,
    candidates: List<QuestionRelatedRow>,
    limit: Int = 15,
): List<Long> {
    if (limit <= 0) return emptyList()
    val targetKp = target.knowledgePoint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val targetTags = parseKnowledgeTags(target.knowledgePoint, target.tags).toSet()
    data class Scored(val id: Long, val tier: Int, val tagOverlap: Int, val similarity: Double)
    return candidates
        .asSequence()
        .filter { it.id != target.id && it.bankId == target.bankId }
        .distinctBy { it.id }
        .mapNotNull { candidate ->
            val candKp = candidate.knowledgePoint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val sameKp = targetKp != null && targetKp == candKp
            val overlap = if (targetTags.isEmpty()) 0 else {
                parseKnowledgeTags(candidate.knowledgePoint, candidate.tags).count { it in targetTags }
            }
            val sim = QuestionDeduplicator.diceSimilarity(target.stem, candidate.stem)
            when {
                sameKp -> Scored(candidate.id, 0, overlap, sim)
                overlap > 0 -> Scored(candidate.id, 1, overlap, sim)
                sim >= 0.35 -> Scored(candidate.id, 2, 0, sim)
                else -> null
            }
        }
        .sortedWith(
            compareBy<Scored> { it.tier }
                .thenByDescending { it.tagOverlap }
                .thenByDescending { it.similarity }
                .thenBy { it.id },
        )
        .take(limit)
        .map { it.id }
        .toList()
}

internal fun rankRelatedQuestions(
    target: Question,
    candidates: List<Question>,
    limit: Int = 15,
): List<Question> {
    if (limit <= 0) return emptyList()
    val byId = candidates.associateBy { it.id }
    val ids = rankRelatedCandidateIds(
        target = QuestionRelatedRow(
            id = target.id,
            bankId = target.bankId,
            stem = target.stem,
            tags = target.tags,
            knowledgePoint = target.knowledgePoint,
        ),
        candidates = candidates.map {
            QuestionRelatedRow(
                id = it.id,
                bankId = it.bankId,
                stem = it.stem,
                tags = it.tags,
                knowledgePoint = it.knowledgePoint,
            )
        },
        limit = limit,
    )
    return ids.mapNotNull { byId[it] }
}
