package com.xjb.linti.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

internal const val SQL_IN_CHUNK_SIZE = 500

@Dao
interface AiExplanationDao {
    @Query("SELECT * FROM ai_explanations WHERE question_id = :questionId")
    fun observe(questionId: Long): Flow<AiExplanationEntity?>

    @Query("SELECT * FROM ai_explanations WHERE question_id = :questionId")
    suspend fun get(questionId: Long): AiExplanationEntity?

    @Query("SELECT * FROM ai_explanations")
    suspend fun getAll(): List<AiExplanationEntity>

    @Query("SELECT question_id FROM ai_explanations WHERE question_id IN (:questionIds)")
    suspend fun getExplainedIds(questionIds: List<Long>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(explanation: AiExplanationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(explanations: List<AiExplanationEntity>)

    @Query("DELETE FROM ai_explanations WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)
}

@Dao
interface QuestionBankDao {
    @Insert
    suspend fun insert(bank: QuestionBankEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(banks: List<QuestionBankEntity>)

    @Update
    suspend fun update(bank: QuestionBankEntity)

    @Query("SELECT * FROM question_banks WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuestionBankEntity?

    @Query("SELECT * FROM question_banks ORDER BY updated_at DESC, id DESC")
    suspend fun getAll(): List<QuestionBankEntity>

    @Query("SELECT * FROM question_banks ORDER BY updated_at DESC, id DESC")
    fun observeAll(): Flow<List<QuestionBankEntity>>

    @Query(
        """
        SELECT
            b.id AS id,
            b.name AS name,
            b.note AS note,
            b.created_at AS createdAt,
            b.updated_at AS updatedAt,
            (SELECT COUNT(*) FROM questions q WHERE q.bank_id = b.id) AS questionCount,
            (SELECT COUNT(*) FROM wrong_items w WHERE w.bank_id = b.id) AS wrongCount,
            (SELECT COUNT(*) FROM wrong_items w WHERE w.bank_id = b.id AND w.pending_review = 1 AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)) AS pendingWrongCount,
            (SELECT COUNT(*) FROM wrong_items w WHERE w.bank_id = b.id AND w.corrected = 1) AS correctedWrongCount,
            (SELECT COUNT(*) FROM favorites f INNER JOIN questions q ON q.id = f.question_id WHERE q.bank_id = b.id) AS favoriteCount,
            (SELECT COUNT(*) FROM notes n INNER JOIN questions q ON q.id = n.question_id WHERE q.bank_id = b.id) AS noteCount,
            COALESCE((SELECT p.current_index FROM practice_progress p WHERE p.bank_id = b.id AND p.mode = 'SEQUENCE'), 0) AS sequenceIndex,
            COALESCE((SELECT p.answered_count FROM practice_progress p WHERE p.bank_id = b.id AND p.mode = 'SEQUENCE'), 0) AS sequenceAnsweredCount,
            (SELECT p.last_opened_at FROM practice_progress p WHERE p.bank_id = b.id AND p.mode = 'SEQUENCE') AS lastOpenedAt,
            COALESCE(attempts.answeredCount, 0) AS answeredCount,
            COALESCE(MAX(progress.lastOpened, attempts.lastAnswered), progress.lastOpened, attempts.lastAnswered) AS lastPracticedAt
        FROM question_banks b
        LEFT JOIN (
            SELECT bank_id, MAX(last_opened_at) AS lastOpened FROM practice_progress GROUP BY bank_id
        ) progress ON progress.bank_id = b.id
        LEFT JOIN (
            SELECT q.bank_id, COUNT(DISTINCT a.question_id) AS answeredCount, MAX(a.answered_at) AS lastAnswered
            FROM question_attempts a JOIN questions q ON q.id = a.question_id AND q.bank_id = a.bank_id
            WHERE TRIM(a.answer) <> ''
            GROUP BY q.bank_id
        ) attempts ON attempts.bank_id = b.id
        ORDER BY b.updated_at DESC, b.id DESC
        """,
    )
    fun observeBankStats(): Flow<List<BankStatsRow>>

    @Query("UPDATE question_banks SET updated_at = :timestamp WHERE id = :bankId")
    suspend fun touch(bankId: Long, timestamp: Long)

    @Query("SELECT COUNT(*) FROM question_banks")
    suspend fun count(): Int

    @Query("DELETE FROM question_banks WHERE id = :bankId")
    suspend fun deleteById(bankId: Long)

    @Query("DELETE FROM question_banks")
    suspend fun deleteAll()
}

@Dao
interface ChapterDao {
    @Insert suspend fun insert(chapter: ChapterEntity): Long
    @Update suspend fun update(chapter: ChapterEntity)
    @Query("SELECT * FROM chapters WHERE id = :id") suspend fun getById(id: Long): ChapterEntity?
    @Query("SELECT * FROM chapters WHERE bank_id = :bankId ORDER BY sort_order, id") suspend fun getByBank(bankId: Long): List<ChapterEntity>
    @Query("SELECT * FROM chapters ORDER BY bank_id, sort_order, id") suspend fun getAll(): List<ChapterEntity>
    @Query("SELECT * FROM chapters WHERE bank_id = :bankId ORDER BY sort_order, id") fun observeByBank(bankId: Long): Flow<List<ChapterEntity>>
    @Query("DELETE FROM chapters WHERE id = :id") suspend fun deleteById(id: Long)
}

data class PastPaperCountRow(
    @androidx.room.Embedded val paper: PastPaperEntity,
    val questionCount: Int,
)

@Dao
interface PastPaperDao {
    @Insert suspend fun insert(paper: PastPaperEntity): Long
    @Update suspend fun update(paper: PastPaperEntity)
    @Query("SELECT * FROM past_papers WHERE id = :id") suspend fun getById(id: Long): PastPaperEntity?
    @Query("SELECT * FROM past_papers ORDER BY bank_id, year DESC, name, id") suspend fun getAll(): List<PastPaperEntity>
    @Query("SELECT * FROM past_papers WHERE bank_id = :bankId ORDER BY year DESC, name, id") suspend fun getByBank(bankId: Long): List<PastPaperEntity>
    @Query("SELECT p.*, (SELECT COUNT(*) FROM past_paper_items i WHERE i.paper_id = p.id) AS questionCount FROM past_papers p WHERE p.bank_id = :bankId ORDER BY p.year DESC, p.name, p.id")
    fun observeByBank(bankId: Long): Flow<List<PastPaperCountRow>>
    @Query("DELETE FROM past_papers WHERE id = :id") suspend fun deleteById(id: Long)
    @Insert suspend fun insertItems(items: List<PastPaperItemEntity>)
    @Update suspend fun updateItem(item: PastPaperItemEntity)
    @Query("SELECT * FROM past_paper_items WHERE paper_id = :paperId ORDER BY position, question_id") suspend fun getItems(paperId: Long): List<PastPaperItemEntity>
    @Query("SELECT * FROM past_paper_items WHERE paper_id IN (:paperIds) ORDER BY paper_id, position, question_id") suspend fun getItemsByPaperIds(paperIds: List<Long>): List<PastPaperItemEntity>
    @Query("SELECT * FROM past_paper_items WHERE paper_id = :paperId ORDER BY position, question_id") fun observeItems(paperId: Long): Flow<List<PastPaperItemEntity>>
    @Query("SELECT * FROM past_paper_items ORDER BY paper_id, position, question_id") suspend fun getAllItems(): List<PastPaperItemEntity>
    @Query("SELECT DISTINCT paper_id FROM past_paper_items WHERE question_id = :questionId") suspend fun paperIdsForQuestion(questionId: Long): List<Long>
    @Query("SELECT DISTINCT paper_id FROM past_paper_items WHERE question_id IN (:questionIds)") suspend fun paperIdsForQuestions(questionIds: List<Long>): List<Long>
    @Query("DELETE FROM past_paper_items WHERE paper_id = :paperId AND question_id = :questionId") suspend fun deleteItem(paperId: Long, questionId: Long)
}

data class BankQuestionSummaryRow(
    val id: Long,
    val bankId: Long,
    val sourceNumber: String,
    val type: String,
    val stem: String,
    val chapterId: Long?,
    val chapterName: String?,
    val needsReview: Boolean,
    val isAnswered: Boolean,
    val isWrongPending: Boolean,
    val isFavorite: Boolean,
)

data class QuestionHeaderRow(
    val id: Long,
    val bankId: Long,
)

data class QuestionStatRow(
    val id: Long,
    val bankId: Long,
    val type: String,
    val tags: String?,
    val knowledgePoint: String?,
    val chapterId: Long?,
)

data class QuestionRelatedRow(
    val id: Long,
    val bankId: Long,
    val stem: String,
    val tags: String?,
    val knowledgePoint: String?,
)

data class QuestionTopicRow(
    val id: Long,
    val bankId: Long,
    val type: String,
    val stem: String,
    val optionsJson: String,
    val answer: String,
    val tags: String?,
    val knowledgePoint: String?,
    val needsReview: Boolean,
    val chapterId: Long?,
    val groupId: Long?,
    val groupOrder: Int,
    val groupType: String?,
    val sharedOptionsJson: String?,
)

@Dao
interface QuestionDao {
    @Query("SELECT * FROM questions WHERE id = :id")
    fun observeById(id: Long): Flow<QuestionEntity?>
    @Insert
    suspend fun insert(question: QuestionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(questions: List<QuestionEntity>): List<Long>

    @Update
    suspend fun update(question: QuestionEntity)

    @Query("SELECT * FROM questions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuestionEntity?

    @Query("SELECT * FROM questions ORDER BY id ASC")
    fun observeAll(): Flow<List<QuestionEntity>>

    @Query("SELECT id, bank_id AS bankId FROM questions ORDER BY id ASC")
    fun observeFlashcardHeaders(): Flow<List<QuestionHeaderRow>>

    @Query("SELECT * FROM questions WHERE bank_id = :bankId ORDER BY id ASC")
    suspend fun getByBank(bankId: Long): List<QuestionEntity>

    @Query("SELECT * FROM questions WHERE bank_id = :bankId ORDER BY id ASC")
    fun observeByBank(bankId: Long): Flow<List<QuestionEntity>>

    @Query("SELECT * FROM questions WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<QuestionEntity>

    @Query("SELECT * FROM questions ORDER BY id ASC")
    suspend fun getAll(): List<QuestionEntity>

    @Query(
        """
        SELECT * FROM questions
        WHERE bank_id = :bankId
          AND (
            stem LIKE '%' || :query || '%' ESCAPE '\'
            OR answer LIKE '%' || :query || '%' ESCAPE '\'
            OR explanation LIKE '%' || :query || '%' ESCAPE '\'
            OR options_json LIKE '%' || :query || '%' ESCAPE '\'
            OR COALESCE(tags, '') LIKE '%' || :query || '%' ESCAPE '\'
            OR COALESCE(knowledge_point, '') LIKE '%' || :query || '%' ESCAPE '\'
            OR source_number LIKE '%' || :query || '%' ESCAPE '\'
          )
        ORDER BY id ASC
        """,
    )
    suspend fun searchInBank(bankId: Long, query: String): List<QuestionEntity>

    @Query(
        """
        SELECT * FROM questions
        WHERE stem LIKE '%' || :query || '%' ESCAPE '\'
           OR answer LIKE '%' || :query || '%' ESCAPE '\'
           OR explanation LIKE '%' || :query || '%' ESCAPE '\'
           OR options_json LIKE '%' || :query || '%' ESCAPE '\'
           OR COALESCE(tags, '') LIKE '%' || :query || '%' ESCAPE '\'
           OR COALESCE(knowledge_point, '') LIKE '%' || :query || '%' ESCAPE '\'
           OR source_number LIKE '%' || :query || '%' ESCAPE '\'
        ORDER BY bank_id ASC, id ASC
        """,
    )
    suspend fun searchAll(query: String): List<QuestionEntity>

    @Query("UPDATE questions SET chapter_id = :chapterId, updated_at = :updatedAt WHERE id IN (:ids) AND bank_id = :bankId")
    suspend fun moveToChapter(ids: List<Long>, bankId: Long, chapterId: Long?, updatedAt: Long)

    @Query("UPDATE questions SET needs_review = 0, review_reasons_json = '[]', updated_at = :updatedAt WHERE id IN (:ids) AND needs_review = 1")
    suspend fun markReviewed(ids: List<Long>, updatedAt: Long): Int

    @Query("SELECT COUNT(*) FROM questions WHERE bank_id = :bankId")
    suspend fun countByBank(bankId: Long): Int

    @Query("SELECT COUNT(*) FROM questions")
    suspend fun countAll(): Int

    @Query(
        """
        SELECT id, bank_id AS bankId, type, tags, knowledge_point AS knowledgePoint, chapter_id AS chapterId
        FROM questions
        ORDER BY id ASC
        """,
    )
    suspend fun getStatRowsAll(): List<QuestionStatRow>

    @Query(
        """
        SELECT id, bank_id AS bankId, type, tags, knowledge_point AS knowledgePoint, chapter_id AS chapterId
        FROM questions
        WHERE bank_id = :bankId
        ORDER BY id ASC
        """,
    )
    suspend fun getStatRowsByBank(bankId: Long): List<QuestionStatRow>

    @Query(
        """
        SELECT id, bank_id AS bankId, stem, tags, knowledge_point AS knowledgePoint
        FROM questions
        WHERE bank_id = :bankId
        ORDER BY id ASC
        """,
    )
    suspend fun getRelatedCandidatesByBank(bankId: Long): List<QuestionRelatedRow>

    @Query(
        """
        SELECT
            q.id AS id,
            q.bank_id AS bankId,
            q.type AS type,
            q.stem AS stem,
            q.options_json AS optionsJson,
            q.answer AS answer,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint,
            q.needs_review AS needsReview,
            q.chapter_id AS chapterId,
            q.group_id AS groupId,
            q.group_order AS groupOrder,
            g.group_type AS groupType,
            g.shared_options_json AS sharedOptionsJson
        FROM questions q
        LEFT JOIN question_groups g ON g.id = q.group_id
        ORDER BY q.id ASC
        """,
    )
    suspend fun getTopicRowsAll(): List<QuestionTopicRow>

    @Query(
        """
        SELECT
            q.id AS id,
            q.bank_id AS bankId,
            q.type AS type,
            q.stem AS stem,
            q.options_json AS optionsJson,
            q.answer AS answer,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint,
            q.needs_review AS needsReview,
            q.chapter_id AS chapterId,
            q.group_id AS groupId,
            q.group_order AS groupOrder,
            g.group_type AS groupType,
            g.shared_options_json AS sharedOptionsJson
        FROM questions q
        LEFT JOIN question_groups g ON g.id = q.group_id
        WHERE q.bank_id = :bankId
        ORDER BY q.id ASC
        """,
    )
    suspend fun getTopicRowsByBank(bankId: Long): List<QuestionTopicRow>

    @Query(
        """
        SELECT
            q.id AS id,
            q.bank_id AS bankId,
            q.type AS type,
            q.stem AS stem,
            q.options_json AS optionsJson,
            q.answer AS answer,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint,
            q.needs_review AS needsReview,
            q.chapter_id AS chapterId,
            q.group_id AS groupId,
            q.group_order AS groupOrder,
            g.group_type AS groupType,
            g.shared_options_json AS sharedOptionsJson
        FROM questions q
        LEFT JOIN question_groups g ON g.id = q.group_id
        WHERE q.bank_id IN (:bankIds)
        ORDER BY q.id ASC
        """,
    )
    suspend fun getTopicRowsByBanks(bankIds: List<Long>): List<QuestionTopicRow>

    @Query("DELETE FROM questions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM questions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT stem FROM questions WHERE bank_id = :bankId ORDER BY id ASC")
    suspend fun stemsByBank(bankId: Long): List<String>

    @Query(
        """
        SELECT q.stem AS stem,
               g.group_type AS groupType,
               g.shared_stem AS sharedStem,
               g.shared_options_json AS sharedOptionsJson
        FROM questions q
        LEFT JOIN question_groups g ON g.id = q.group_id
        WHERE q.bank_id = :bankId
        ORDER BY q.id ASC
        """,
    )
    suspend fun dedupRowsByBank(bankId: Long): List<QuestionDedupRow>

    @Query(
        """
        SELECT
            q.id AS id,
            q.bank_id AS bankId,
            q.source_number AS sourceNumber,
            q.type AS type,
            q.stem AS stem,
            q.chapter_id AS chapterId,
            c.name AS chapterName,
            q.needs_review AS needsReview,
            EXISTS(SELECT 1 FROM question_attempts a WHERE a.question_id = q.id) AS isAnswered,
            EXISTS(SELECT 1 FROM wrong_items w WHERE w.question_id = q.id AND w.pending_review = 1 AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)) AS isWrongPending,
            EXISTS(SELECT 1 FROM favorites f WHERE f.question_id = q.id) AS isFavorite
        FROM questions q
        LEFT JOIN chapters c ON c.id = q.chapter_id
        WHERE q.bank_id = :bankId
        ORDER BY q.id ASC
        """,
    )
    suspend fun getBankQuestionSummaries(bankId: Long): List<BankQuestionSummaryRow>

    @Query(
        """
        SELECT
            q.id AS id,
            q.bank_id AS bankId,
            q.source_number AS sourceNumber,
            q.type AS type,
            q.stem AS stem,
            q.chapter_id AS chapterId,
            c.name AS chapterName,
            q.needs_review AS needsReview,
            EXISTS(SELECT 1 FROM question_attempts a WHERE a.question_id = q.id) AS isAnswered,
            EXISTS(SELECT 1 FROM wrong_items w WHERE w.question_id = q.id AND w.pending_review = 1 AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)) AS isWrongPending,
            EXISTS(SELECT 1 FROM favorites f WHERE f.question_id = q.id) AS isFavorite
        FROM questions q
        LEFT JOIN chapters c ON c.id = q.chapter_id
        WHERE q.bank_id = :bankId
        ORDER BY q.id ASC
        """,
    )
    fun observeBankQuestionSummaries(bankId: Long): Flow<List<BankQuestionSummaryRow>>

    @Query("DELETE FROM questions WHERE bank_id = :bankId")
    suspend fun deleteByBank(bankId: Long)

    @Query("DELETE FROM questions")
    suspend fun deleteAll()
}

@Dao
interface FlashcardReviewDao {
    @Query("SELECT * FROM flashcard_reviews ORDER BY question_id")
    suspend fun getAll(): List<FlashcardReviewEntity>

    @Query("SELECT * FROM flashcard_reviews WHERE bank_id = :bankId ORDER BY question_id")
    suspend fun getByBank(bankId: Long): List<FlashcardReviewEntity>

    @Query("SELECT * FROM flashcard_reviews ORDER BY question_id")
    fun observeAll(): Flow<List<FlashcardReviewEntity>>

    @Query("SELECT * FROM flashcard_reviews WHERE question_id = :questionId")
    suspend fun get(questionId: Long): FlashcardReviewEntity?

    @Query("SELECT * FROM flashcard_reviews WHERE question_id IN (:questionIds)")
    suspend fun getByQuestionIds(questionIds: List<Long>): List<FlashcardReviewEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(review: FlashcardReviewEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(reviews: List<FlashcardReviewEntity>)

    @Query("UPDATE flashcard_reviews SET bank_id = :bankId WHERE question_id = :questionId")
    suspend fun updateBank(questionId: Long, bankId: Long)

    @Query("DELETE FROM flashcard_reviews WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)
}

@Dao
interface ImportJobDao {
    @Insert
    suspend fun insert(job: ImportJobEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(jobs: List<ImportJobEntity>)

    @Update
    suspend fun update(job: ImportJobEntity)

    @Query("SELECT * FROM import_jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ImportJobEntity?

    @Query("SELECT * FROM import_jobs ORDER BY created_at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 20): Flow<List<ImportJobEntity>>

    @Query(
        "SELECT * FROM import_jobs WHERE status = 'REVIEW' AND EXISTS (" +
            "SELECT 1 FROM import_review_drafts WHERE import_review_drafts.job_id = import_jobs.id" +
            ") ORDER BY created_at DESC, id DESC",
    )
    fun observePendingReviews(): Flow<List<ImportJobEntity>>

    @Query(
        "SELECT * FROM import_jobs WHERE status = 'REVIEW' AND NOT EXISTS (" +
            "SELECT 1 FROM import_review_drafts WHERE import_review_drafts.job_id = import_jobs.id" +
            ") ORDER BY created_at DESC, id DESC",
    )
    fun observeUnrecoverableReviews(): Flow<List<ImportJobEntity>>

    @Query("SELECT * FROM import_jobs ORDER BY created_at DESC, id DESC")
    suspend fun getAll(): List<ImportJobEntity>

    @Query("DELETE FROM import_jobs WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM import_jobs")
    suspend fun deleteAll()
}

@Dao
interface ImportReviewDraftDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(draft: ImportReviewDraftEntity)

    @Query("SELECT * FROM import_review_drafts WHERE job_id = :jobId LIMIT 1")
    suspend fun getByJobId(jobId: Long): ImportReviewDraftEntity?

    @Query("SELECT * FROM import_review_drafts")
    suspend fun getAll(): List<ImportReviewDraftEntity>

    @Query("DELETE FROM import_review_drafts WHERE job_id = :jobId")
    suspend fun deleteByJobId(jobId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertManifest(manifest: ImportReviewDraftManifestEntity)

    @Query("SELECT * FROM import_review_draft_manifests WHERE job_id = :jobId LIMIT 1")
    suspend fun getManifest(jobId: Long): ImportReviewDraftManifestEntity?

    @Query("SELECT * FROM import_review_draft_manifests")
    suspend fun getAllManifests(): List<ImportReviewDraftManifestEntity>

    @Query("DELETE FROM import_review_draft_manifests WHERE job_id = :jobId")
    suspend fun deleteManifest(jobId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<ImportReviewDraftChunkEntity>)

    // 先在 SQLite 内检查完整集合，避免异常 BLOB 进入 CursorWindow。拒绝时返回零行，
    // 由 assemble 按清单报告损坏。不能仅过滤坏块或 LIMIT，否则额外分块可能被静默忽略。
    @Query(
        """
        SELECT * FROM import_review_draft_chunks
        WHERE job_id = (
            SELECT m.job_id FROM import_review_draft_manifests m
            JOIN import_review_draft_chunks c ON c.job_id = m.job_id
            WHERE m.job_id = :jobId
              AND m.format_version = ${ImportReviewDraftStorage.FORMAT_VERSION}
              AND m.chunk_count BETWEEN 1 AND ${ImportReviewDraftStorage.MAX_CHUNK_COUNT}
              AND m.total_bytes BETWEEN 1 AND ${ImportReviewDraftStorage.MAX_PAYLOAD_BYTES}
            GROUP BY m.job_id
            HAVING COUNT(*) = m.chunk_count
               AND MIN(c.part) = 0 AND MAX(c.part) = m.chunk_count - 1
               AND MIN(typeof(c.content) = 'blob') = 1
               AND MIN(length(c.content)) > 0
               AND MAX(length(c.content)) <= ${ImportReviewDraftStorage.CHUNK_SIZE_BYTES}
               AND SUM(length(c.content)) = m.total_bytes
        )
        ORDER BY part ASC
        """,
    )
    suspend fun getChunks(jobId: Long): List<ImportReviewDraftChunkEntity>

    @Query("DELETE FROM import_review_draft_chunks WHERE job_id = :jobId")
    suspend fun deleteChunks(jobId: Long)
}

@Dao
interface FavoriteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(favorite: FavoriteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(favorites: List<FavoriteEntity>)

    @Query("DELETE FROM favorites WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)

    @Query("SELECT * FROM favorites WHERE question_id = :questionId LIMIT 1")
    suspend fun get(questionId: Long): FavoriteEntity?

    @Query("SELECT COUNT(*) FROM favorites WHERE question_id = :questionId")
    suspend fun count(questionId: Long): Int

    @Query(
        """
        SELECT
            f.question_id AS questionId,
            q.bank_id AS bankId,
            b.name AS bankName,
            q.type AS type,
            q.stem AS stem,
            q.answer AS answer,
            f.created_at AS createdAt
        FROM favorites f
        INNER JOIN questions q ON q.id = f.question_id
        INNER JOIN question_banks b ON b.id = q.bank_id
        ORDER BY f.created_at DESC
        """,
    )
    fun observeRows(): Flow<List<FavoriteQuestionRow>>

    @Query("SELECT * FROM favorites")
    suspend fun getAll(): List<FavoriteEntity>

    @Query(
        """
        SELECT f.question_id FROM favorites f
        INNER JOIN questions q ON q.id = f.question_id
        WHERE q.bank_id = :bankId
        """,
    )
    suspend fun getIdsForBank(bankId: Long): List<Long>

    @Query("SELECT question_id FROM favorites")
    suspend fun getAllIds(): List<Long>

    @Query("DELETE FROM favorites")
    suspend fun deleteAll()
}

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(notes: List<NoteEntity>)

    @Query("SELECT * FROM notes WHERE question_id = :questionId LIMIT 1")
    suspend fun get(questionId: Long): NoteEntity?

    @Query("DELETE FROM notes WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)

    @Query(
        """
        SELECT
            n.question_id AS questionId,
            q.bank_id AS bankId,
            b.name AS bankName,
            q.type AS type,
            q.stem AS stem,
            n.content AS content,
            n.created_at AS createdAt,
            n.updated_at AS updatedAt
        FROM notes n
        INNER JOIN questions q ON q.id = n.question_id
        INNER JOIN question_banks b ON b.id = q.bank_id
        ORDER BY n.updated_at DESC
        """,
    )
    fun observeRows(): Flow<List<NoteQuestionRow>>

    @Query("SELECT * FROM notes")
    suspend fun getAll(): List<NoteEntity>

    @Query("DELETE FROM notes")
    suspend fun deleteAll()
}

@Dao
interface WrongItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: WrongItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<WrongItemEntity>)

    @Query("SELECT * FROM wrong_items WHERE question_id = :questionId LIMIT 1")
    suspend fun getByQuestion(questionId: Long): WrongItemEntity?

    @Query("SELECT * FROM wrong_items WHERE question_id IN (:questionIds)")
    suspend fun getByQuestionIds(questionIds: List<Long>): List<WrongItemEntity>

    @Query(
        """
        SELECT
            w.question_id AS questionId,
            w.bank_id AS bankId,
            b.name AS bankName,
            w.wrong_count AS wrongCount,
            w.last_wrong_at AS lastWrongAt,
            w.corrected AS corrected,
            w.pending_review AS pendingReview,
            w.correct_streak AS correctStreak,
            w.mastered_at AS masteredAt,
            w.mistake_reason AS mistakeReason,
            q.source_number AS sourceNumber,
            q.type AS type,
            q.stem AS stem,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint
        FROM wrong_items w
        INNER JOIN questions q ON q.id = w.question_id
        INNER JOIN question_banks b ON b.id = w.bank_id
        WHERE NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
        ORDER BY w.pending_review DESC, w.last_wrong_at DESC
        """,
    )
    fun observeRows(): Flow<List<WrongQuestionRow>>

    @Query(
        """
        SELECT
            w.question_id AS questionId,
            w.bank_id AS bankId,
            b.name AS bankName,
            w.wrong_count AS wrongCount,
            w.last_wrong_at AS lastWrongAt,
            w.corrected AS corrected,
            w.pending_review AS pendingReview,
            w.correct_streak AS correctStreak,
            w.mastered_at AS masteredAt,
            w.mistake_reason AS mistakeReason,
            q.source_number AS sourceNumber,
            q.type AS type,
            q.stem AS stem,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint
        FROM wrong_items w
        INNER JOIN questions q ON q.id = w.question_id
        INNER JOIN question_banks b ON b.id = w.bank_id
        WHERE NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
        ORDER BY w.pending_review DESC, w.last_wrong_at DESC
        """,
    )
    suspend fun getRows(): List<WrongQuestionRow>

    @Query(
        """
        SELECT w.question_id FROM wrong_items w
        WHERE w.pending_review = 1
          AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
        """,
    )
    fun observePendingIds(): Flow<List<Long>>

    @Query(
        """
        SELECT
            w.question_id AS questionId,
            w.bank_id AS bankId,
            b.name AS bankName,
            w.wrong_count AS wrongCount,
            w.last_wrong_at AS lastWrongAt,
            w.corrected AS corrected,
            w.pending_review AS pendingReview,
            w.correct_streak AS correctStreak,
            w.mastered_at AS masteredAt,
            w.mistake_reason AS mistakeReason,
            q.source_number AS sourceNumber,
            q.type AS type,
            q.stem AS stem,
            q.tags AS tags,
            q.knowledge_point AS knowledgePoint
        FROM wrong_items w
        INNER JOIN questions q ON q.id = w.question_id
        INNER JOIN question_banks b ON b.id = w.bank_id
        WHERE w.pending_review = 1
          AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
          AND (:bankId IS NULL OR w.bank_id = :bankId)
          AND (:questionId IS NULL OR w.question_id = :questionId)
        ORDER BY w.last_wrong_at DESC
        """,
    )
    suspend fun getPendingRows(bankId: Long? = null, questionId: Long? = null): List<WrongQuestionRow>

    @Query("SELECT * FROM wrong_items")
    suspend fun getAll(): List<WrongItemEntity>

    @Query("UPDATE wrong_items SET bank_id = :bankId WHERE question_id = :questionId")
    suspend fun updateBank(questionId: Long, bankId: Long)

    @Query("UPDATE wrong_items SET mistake_reason = :reason WHERE question_id = :questionId")
    suspend fun updateMistakeReason(questionId: Long, reason: String?)

    @Query(
        """
        SELECT question_id AS questionId, mistake_reason AS mistakeReason
        FROM wrong_items
        WHERE question_id IN (:questionIds) AND mistake_reason IS NOT NULL
        """,
    )
    suspend fun getMistakeReasonsFor(questionIds: List<Long>): List<WrongMistakeReasonRow>

    @Query(
        """
        SELECT COUNT(*) FROM wrong_items w
        WHERE w.pending_review = 1
          AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
          AND (:bankId IS NULL OR w.bank_id = :bankId)
        """,
    )
    suspend fun countPending(bankId: Long?): Int

    @Query(
        """
        SELECT w.question_id FROM wrong_items w
        WHERE w.bank_id = :bankId
          AND NOT EXISTS (SELECT 1 FROM mastered_questions m WHERE m.question_id = w.question_id)
        """,
    )
    suspend fun getQuestionIdsByBank(bankId: Long): List<Long>

    @Query("DELETE FROM wrong_items")
    suspend fun deleteAll()
}

data class BankCountRow(
    val bankId: Long,
    val count: Int,
)

@Dao
interface MasteredQuestionDao {
    @Query("SELECT question_id FROM mastered_questions ORDER BY question_id")
    fun observeAllIds(): Flow<List<Long>>

    @Query("SELECT question_id FROM mastered_questions ORDER BY question_id")
    suspend fun getAllIds(): List<Long>

    @Query("SELECT * FROM mastered_questions ORDER BY question_id")
    suspend fun getAll(): List<MasteredQuestionEntity>

    @Query(
        """
        SELECT q.bank_id AS bankId, COUNT(*) AS count
        FROM mastered_questions m
        INNER JOIN questions q ON q.id = m.question_id
        GROUP BY q.bank_id
        """,
    )
    suspend fun getMasteredCountsByBank(): List<BankCountRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MasteredQuestionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<MasteredQuestionEntity>)

    @Query("DELETE FROM mastered_questions WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)

    @Query("DELETE FROM mastered_questions WHERE question_id IN (:questionIds)")
    suspend fun deleteByIdsChunk(questionIds: List<Long>)

    suspend fun deleteByIds(ids: Collection<Long>) {
        ids.distinct().chunked(SQL_IN_CHUNK_SIZE).forEach { deleteByIdsChunk(it) }
    }

    @Query("DELETE FROM mastered_questions")
    suspend fun deleteAll()
}

@Dao
interface QuestionGroupDao {
    @Query("SELECT * FROM question_groups ORDER BY id")
    suspend fun getAll(): List<QuestionGroupEntity>

    @Query("SELECT * FROM question_groups WHERE bank_id = :bankId ORDER BY id")
    suspend fun getByBank(bankId: Long): List<QuestionGroupEntity>

    @Query("SELECT * FROM question_groups WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<QuestionGroupEntity>

    @Query("SELECT * FROM question_groups WHERE bank_id = :bankId ORDER BY id")
    fun observeByBank(bankId: Long): Flow<List<QuestionGroupEntity>>

    @Query(
        """
        SELECT g.* FROM question_groups g
        INNER JOIN questions q ON q.group_id = g.id
        WHERE q.id = :questionId
        LIMIT 1
        """,
    )
    fun observeForQuestion(questionId: Long): Flow<QuestionGroupEntity?>

    @Insert
    suspend fun insert(group: QuestionGroupEntity): Long

    @Insert
    suspend fun insertAll(groups: List<QuestionGroupEntity>): List<Long>

    @Update
    suspend fun update(group: QuestionGroupEntity)

    @Query("DELETE FROM question_groups WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM question_groups")
    suspend fun deleteAll()
}

@Dao
interface QuestionHighlightDao {
    @Query("SELECT * FROM question_highlights ORDER BY question_id")
    suspend fun getAll(): List<QuestionHighlightEntity>

    @Query("SELECT * FROM question_highlights WHERE question_id = :questionId LIMIT 1")
    suspend fun getByQuestion(questionId: Long): QuestionHighlightEntity?

    @Query("SELECT * FROM question_highlights WHERE question_id = :questionId LIMIT 1")
    fun observeByQuestion(questionId: Long): Flow<QuestionHighlightEntity?>

    @Query("SELECT * FROM question_highlights WHERE question_id IN (:questionIds)")
    suspend fun getByQuestionIds(questionIds: List<Long>): List<QuestionHighlightEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: QuestionHighlightEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<QuestionHighlightEntity>)

    @Query("DELETE FROM question_highlights WHERE question_id = :questionId")
    suspend fun delete(questionId: Long)

    @Query("DELETE FROM question_highlights")
    suspend fun deleteAll()
}

@Dao
interface PracticeProgressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: PracticeProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(progress: List<PracticeProgressEntity>)

    @Query("SELECT * FROM practice_progress WHERE bank_id = :bankId AND mode = :mode LIMIT 1")
    suspend fun get(bankId: Long, mode: String): PracticeProgressEntity?

    @Query("SELECT * FROM practice_progress")
    suspend fun getAll(): List<PracticeProgressEntity>

    @Query("DELETE FROM practice_progress")
    suspend fun deleteAll()
}

@Dao
interface QuizSessionDao {
    @Insert
    suspend fun insert(session: QuizSessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(sessions: List<QuizSessionEntity>)

    @Update
    suspend fun update(session: QuizSessionEntity)

    @Query("SELECT * FROM quiz_sessions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuizSessionEntity?

    @Query("SELECT * FROM quiz_sessions ORDER BY started_at DESC, id DESC")
    suspend fun getAll(): List<QuizSessionEntity>

    @Query("SELECT * FROM quiz_sessions WHERE bank_id = :bankId ORDER BY started_at DESC, id DESC")
    suspend fun getByBank(bankId: Long): List<QuizSessionEntity>

    @Query(
        """
        SELECT * FROM quiz_sessions
        WHERE bank_id = :bankId AND status = 'COMPLETED'
        ORDER BY ended_at DESC, id DESC
        """,
    )
    suspend fun getCompletedForBank(bankId: Long): List<QuizSessionEntity>

    @Query(
        """
        SELECT * FROM quiz_sessions
        WHERE mode = 'EXAM' AND status = 'COMPLETED'
        ORDER BY ended_at DESC, id DESC
        """,
    )
    suspend fun getCompletedExamSessions(): List<QuizSessionEntity>

    @Query(
        """
        SELECT
            id,
            bank_id AS bankId,
            bank_name AS bankName,
            ended_at AS endedAt,
            score,
            passed,
            stats_json AS statsJson,
            question_ids_json AS questionIdsJson,
            correct_count AS correctCount,
            wrong_count AS wrongCount,
            unanswered_count AS unansweredCount
        FROM quiz_sessions
        WHERE mode = 'EXAM' AND status = 'COMPLETED'
        ORDER BY ended_at DESC, id DESC
        """,
    )
    suspend fun getCompletedExamSummaries(): List<ExamHistorySummaryRow>

    @Query("DELETE FROM quiz_sessions")
    suspend fun deleteAll()

    @Query("DELETE FROM quiz_sessions WHERE id = :sessionId")
    suspend fun deleteById(sessionId: Long)

    @Query("DELETE FROM quiz_sessions WHERE mode = 'EXAM' AND status = 'COMPLETED'")
    suspend fun deleteCompletedExamSessions()
}

data class ExamHistorySummaryRow(
    val id: Long,
    val bankId: Long?,
    val bankName: String,
    val endedAt: Long?,
    val score: Double?,
    val passed: Boolean?,
    val statsJson: String?,
    val questionIdsJson: String,
    val correctCount: Int,
    val wrongCount: Int,
    val unansweredCount: Int,
)

@Dao
interface ExamDraftDao {
    @Insert
    suspend fun insert(draft: ExamDraftEntity)

    @Insert
    suspend fun insertChunks(chunks: List<ExamDraftChunkEntity>)

    @Query("SELECT * FROM exam_drafts WHERE bank_id = :bankId LIMIT 1")
    suspend fun getByBank(bankId: Long): ExamDraftEntity?

    @Query("SELECT * FROM exam_drafts")
    suspend fun getAll(): List<ExamDraftEntity>

    @Query("SELECT draft_id, bank_id FROM exam_drafts ORDER BY bank_id")
    fun observeAll(): Flow<List<ExamDraftSummaryRow>>

    @Query("UPDATE exam_drafts SET revision = :revision WHERE draft_id = :draftId AND revision < :revision")
    suspend fun updateIfNewer(draftId: String, revision: Long): Int

    @Query("SELECT * FROM exam_draft_chunks WHERE draft_id = :draftId ORDER BY kind, ordinal, part")
    suspend fun getChunks(draftId: String): List<ExamDraftChunkEntity>

    @Query("SELECT * FROM exam_draft_chunks ORDER BY draft_id, kind, ordinal, part")
    suspend fun getAllChunks(): List<ExamDraftChunkEntity>

    @Query("DELETE FROM exam_draft_chunks WHERE draft_id = :draftId AND kind = 'progress'")
    suspend fun deleteProgress(draftId: String)

    @Query("DELETE FROM exam_drafts WHERE draft_id = :draftId")
    suspend fun deleteById(draftId: String): Int

    @Query("DELETE FROM exam_drafts")
    suspend fun deleteAll()
}

@Dao
interface ExamPaperDao {
    @Insert
    suspend fun insert(paper: ExamPaperEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(papers: List<ExamPaperEntity>)

    @Insert
    suspend fun insertChunks(chunks: List<ExamPaperChunkEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAllChunks(chunks: List<ExamPaperChunkEntity>)

    @Query("SELECT * FROM exam_papers WHERE session_id = :sessionId LIMIT 1")
    suspend fun getBySession(sessionId: Long): ExamPaperEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM exam_papers WHERE session_id = :sessionId)")
    suspend fun hasPaper(sessionId: Long): Boolean

    @Query("SELECT * FROM exam_paper_chunks WHERE session_id = :sessionId ORDER BY kind, ordinal, part")
    suspend fun getChunks(sessionId: Long): List<ExamPaperChunkEntity>

    @Query("SELECT * FROM exam_papers ORDER BY session_id")
    suspend fun getAll(): List<ExamPaperEntity>

    @Query("SELECT * FROM exam_paper_chunks ORDER BY session_id, kind, ordinal, part")
    suspend fun getAllChunks(): List<ExamPaperChunkEntity>

    @Query("DELETE FROM exam_papers")
    suspend fun deleteAll()
}

@Dao
interface QuestionAttemptDao {
    @Insert
    suspend fun insert(attempt: QuestionAttemptEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(attempt: QuestionAttemptEntity): Long

    @Query("UPDATE question_attempts SET session_id = :sessionId WHERE submission_id = :submissionId")
    suspend fun attachExamSession(submissionId: String, sessionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(attempts: List<QuestionAttemptEntity>)

    @Query("SELECT * FROM question_attempts ORDER BY answered_at DESC, id DESC")
    suspend fun getAll(): List<QuestionAttemptEntity>

    @Query("SELECT * FROM question_attempts WHERE bank_id = :bankId ORDER BY answered_at DESC, id DESC")
    suspend fun getByBank(bankId: Long): List<QuestionAttemptEntity>

    @Query("SELECT COUNT(*) FROM question_attempts")
    fun observeCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM question_attempts
        WHERE bank_id = :bankId AND mode IN ('SEQUENCE', 'EXAM') AND answered_at >= :since AND TRIM(answer) <> ''
        ORDER BY answered_at DESC, id DESC
        """,
    )
    suspend fun sequenceAttemptsSince(bankId: Long, since: Long): List<QuestionAttemptEntity>

    @Query("SELECT DISTINCT question_id FROM question_attempts WHERE bank_id = :bankId")
    suspend fun answeredQuestionIds(bankId: Long): List<Long>

    @Query("SELECT DISTINCT session_id FROM question_attempts WHERE bank_id = :bankId AND session_id IS NOT NULL")
    suspend fun sessionIdsForBank(bankId: Long): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT a.question_id) FROM question_attempts a
        INNER JOIN questions q ON q.id = a.question_id AND q.bank_id = a.bank_id
        WHERE a.bank_id = :bankId AND a.mode IN ('SEQUENCE', 'EXAM') AND a.answered_at >= :since AND TRIM(a.answer) <> ''
        """,
    )
    suspend fun countSequenceAnswered(bankId: Long, since: Long): Int

    @Query(
        """
        SELECT question_id AS questionId,
               COUNT(*) AS totalCount,
               SUM(CASE WHEN is_correct = 1 AND answer_viewed = 0 THEN 1 ELSE 0 END) AS correctCount
        FROM question_attempts
        WHERE question_id IN (:questionIds)
        GROUP BY question_id
        """,
    )
    suspend fun statsFor(questionIds: List<Long>): List<AttemptStatRow>

    @Query(
        """
        SELECT id, question_id AS questionId, is_correct AS isCorrect, answer_viewed AS answerViewed, answered_at AS answeredAt
        FROM question_attempts
        WHERE question_id IN (:questionIds)
        ORDER BY question_id ASC, answered_at DESC, id DESC
        """,
    )
    suspend fun attemptsByQuestionIdsDesc(questionIds: List<Long>): List<AttemptHistoryRow>

    @Query("UPDATE question_attempts SET bank_id = :bankId WHERE question_id = :questionId")
    suspend fun updateBank(questionId: Long, bankId: Long)

    @Query("DELETE FROM question_attempts")
    suspend fun deleteAll()
}

data class AttemptHistoryRow(
    val id: Long,
    val questionId: Long,
    val isCorrect: Boolean,
    val answerViewed: Boolean,
    val answeredAt: Long,
)

data class QuestionDedupRow(
    val stem: String,
    val groupType: String?,
    val sharedStem: String?,
    val sharedOptionsJson: String?,
)

@Dao
interface AiQuestionDraftDao {
    @Query("SELECT * FROM ai_question_drafts ORDER BY created_at, id")
    suspend fun getAll(): List<AiQuestionDraftEntity>
    @Query("SELECT * FROM ai_question_drafts WHERE bank_id = :bankId ORDER BY created_at, id")
    fun observeByBank(bankId: Long): Flow<List<AiQuestionDraftEntity>>
    @Query("SELECT * FROM ai_question_drafts WHERE bank_id = :bankId ORDER BY created_at, id")
    suspend fun getByBank(bankId: Long): List<AiQuestionDraftEntity>
    @Query("SELECT * FROM ai_question_drafts WHERE id = :id")
    suspend fun get(id: Long): AiQuestionDraftEntity?
    @Insert suspend fun insertAll(drafts: List<AiQuestionDraftEntity>): List<Long>
    @Update suspend fun update(draft: AiQuestionDraftEntity)
    @Query("DELETE FROM ai_question_drafts WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM ai_question_drafts") suspend fun deleteAll()
}

@Dao
interface QuestionImageDao {
    @Query("SELECT * FROM question_images ORDER BY question_id, position")
    suspend fun getAll(): List<QuestionImageEntity>
    @Query("SELECT * FROM question_images WHERE question_id = :questionId ORDER BY position")
    suspend fun getByQuestion(questionId: Long): List<QuestionImageEntity>
    @Query("SELECT * FROM question_images WHERE question_id IN (:questionIds) ORDER BY question_id, position")
    suspend fun getByQuestionIds(questionIds: List<Long>): List<QuestionImageEntity>
    @Query("SELECT * FROM question_images WHERE question_id = :questionId ORDER BY position")
    fun observeByQuestion(questionId: Long): Flow<List<QuestionImageEntity>>
    @Query("SELECT qi.* FROM question_images qi INNER JOIN questions q ON q.id = qi.question_id WHERE q.bank_id = :bankId ORDER BY qi.question_id, qi.position")
    fun observeByBank(bankId: Long): Flow<List<QuestionImageEntity>>
    @Query("SELECT qi.* FROM question_images qi INNER JOIN wrong_items w ON w.question_id = qi.question_id ORDER BY qi.question_id, qi.position")
    fun observeForWrongItems(): Flow<List<QuestionImageEntity>>
    @Query("SELECT qi.* FROM question_images qi INNER JOIN wrong_items w ON w.question_id = qi.question_id ORDER BY qi.question_id, qi.position")
    suspend fun getForWrongItems(): List<QuestionImageEntity>
    @Query("SELECT * FROM question_images ORDER BY question_id, position")
    fun observeAll(): Flow<List<QuestionImageEntity>>
    @Insert suspend fun insertAll(images: List<QuestionImageEntity>)
    @Query("DELETE FROM question_images WHERE question_id = :questionId")
    suspend fun deleteByQuestion(questionId: Long)
}
