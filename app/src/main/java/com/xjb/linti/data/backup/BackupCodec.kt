package com.xjb.linti.data.backup

import com.xjb.linti.data.aigeneration.AiDraftCodec
import com.xjb.linti.data.aigeneration.AiDraftDecodeException
import com.xjb.linti.data.db.AiExplanationEntity
import com.xjb.linti.data.db.AiQuestionDraftEntity
import com.xjb.linti.data.db.ChapterEntity
import com.xjb.linti.data.db.ExamDraftChunkEntity
import com.xjb.linti.data.db.ExamDraftEntity
import com.xjb.linti.data.db.ExamPaperChunkEntity
import com.xjb.linti.data.db.ExamPaperEntity
import com.xjb.linti.data.db.FlashcardReviewEntity
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.ImportJobEntity
import com.xjb.linti.data.db.ImportReviewCodec
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.db.ImportReviewFormatException
import com.xjb.linti.data.db.MasteredQuestionEntity
import com.xjb.linti.data.db.NoteEntity
import com.xjb.linti.data.db.PastPaperEntity
import com.xjb.linti.data.db.PastPaperItemEntity
import com.xjb.linti.data.db.PracticeProgressEntity
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.db.QuestionHighlightEntity
import com.xjb.linti.data.db.QuestionImageEntity
import com.xjb.linti.data.db.QuizSessionEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.MistakeReason
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.ImportStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringWriter
import java.io.Writer

data class BackupPayload(
    val version: Int = BackupCodec.CURRENT_VERSION,
    val exportedAt: Long,
    val banks: List<QuestionBankEntity> = emptyList(),
    val chapters: List<ChapterEntity> = emptyList(),
    val pastPapers: List<PastPaperEntity> = emptyList(),
    val pastPaperItems: List<PastPaperItemEntity> = emptyList(),
    val questions: List<QuestionEntity> = emptyList(),
    val questionGroups: List<QuestionGroupEntity> = emptyList(),
    val questionHighlights: List<QuestionHighlightEntity> = emptyList(),
    val questionImages: List<QuestionImageEntity> = emptyList(),
    val aiExplanations: List<AiExplanationEntity> = emptyList(),
    val aiQuestionDrafts: List<AiQuestionDraftEntity> = emptyList(),
    val importJobs: List<ImportJobEntity> = emptyList(),
    val favorites: List<FavoriteEntity> = emptyList(),
    val notes: List<NoteEntity> = emptyList(),
    val wrongItems: List<WrongItemEntity> = emptyList(),
    val masteredQuestions: List<MasteredQuestionEntity> = emptyList(),
    val flashcardReviews: List<FlashcardReviewEntity> = emptyList(),
    val progress: List<PracticeProgressEntity> = emptyList(),
    val sessions: List<QuizSessionEntity> = emptyList(),
    val questionAttempts: List<QuestionAttemptEntity> = emptyList(),
    val examPapers: List<ExamPaperEntity> = emptyList(),
    val examPaperChunks: List<ExamPaperChunkEntity> = emptyList(),
    val examDrafts: List<ExamDraftEntity> = emptyList(),
    val examDraftChunks: List<ExamDraftChunkEntity> = emptyList(),
    val importReviewDrafts: List<BackupImportReview> = emptyList(),
)

data class BackupImportReview(val jobId: Long, val updatedAt: Long, val snapshot: ImportReviewSnapshot)

internal data class BackupRecordLimits(
    val perSection: Int,
    val total: Int,
) {
    init {
        require(perSection > 0 && total > 0) { "备份记录上限无效" }
    }

    companion object {
        val DEFAULT = BackupRecordLimits(perSection = 250_000, total = 1_000_000)
    }
}

object BackupCodec {
    const val CURRENT_VERSION = 17
    const val FIRST_ZIP_VERSION = 12

    fun encode(payload: BackupPayload): String {
        val output = StringWriter()
        write(payload, output)
        return output.toString()
    }

    internal fun write(payload: BackupPayload, output: Writer) {
        validateRecordLimits(payload, BackupRecordLimits.DEFAULT)
        val writer = BackupJsonWriter(output)
        writer.beginObject()
        writer.name("version").number(payload.version)
        writer.name("exportedAt").number(payload.exportedAt)
        writer.name("banks").beginArray().also { array ->
            payload.banks.forEach { bank ->
                array.beginObject()
                    .name("id").number(bank.id)
                    .name("name").string(bank.name)
                    .name("createdAt").number(bank.createdAt)
                    .name("updatedAt").number(bank.updatedAt)
                    .name("note").nullableString(bank.note)
                    .endObject()
            }
        }.endArray()
        writer.name("chapters").beginArray().also { array ->
            payload.chapters.forEach { chapter ->
                array.beginObject()
                    .name("id").number(chapter.id)
                    .name("bankId").number(chapter.bankId)
                    .name("name").string(chapter.name)
                    .name("sortOrder").number(chapter.sortOrder)
                    .name("createdAt").number(chapter.createdAt)
                    .name("updatedAt").number(chapter.updatedAt)
                    .endObject()
            }
        }.endArray()
        writer.name("pastPapers").beginArray().also { array ->
            payload.pastPapers.forEach { paper ->
                array.beginObject()
                    .name("id").number(paper.id)
                    .name("bankId").number(paper.bankId)
                    .name("year").number(paper.year)
                    .name("name").string(paper.name)
                    .name("sourceCategory").string(paper.sourceCategory)
                    .name("sourceNote").nullableString(paper.sourceNote)
                    .name("createdAt").number(paper.createdAt)
                    .name("updatedAt").number(paper.updatedAt)
                    .endObject()
            }
        }.endArray()
        writer.name("pastPaperItems").beginArray().also { array ->
            payload.pastPaperItems.forEach { item ->
                array.beginObject()
                    .name("paperId").number(item.paperId)
                    .name("questionId").number(item.questionId)
                    .name("position").number(item.position)
                    .name("originalNumber").string(item.originalNumber)
                    .endObject()
            }
        }.endArray()
        writer.name("questions").beginArray().also { array ->
            payload.questions.forEach { question ->
                array.beginObject()
                    .name("id").number(question.id)
                    .name("bankId").number(question.bankId)
                    .name("chapterId").nullableNumber(question.chapterId)
                    .name("sourceNumber").string(question.sourceNumber)
                    .name("type").string(question.type)
                    .name("stem").string(question.stem)
                    .name("optionsJson").string(question.optionsJson)
                    .name("answer").string(question.answer)
                    .name("explanation").string(question.explanation)
                    .name("tags").nullableString(question.tags)
                    .name("knowledgePoint").nullableString(question.knowledgePoint)
                    .name("confidence").number(question.confidence)
                    .name("needsReview").bool(question.needsReview)
                    .name("reviewReasonsJson").string(question.reviewReasonsJson)
                    .name("sourceFileName").string(question.sourceFileName)
                    .name("rawSnippet").nullableString(question.rawSnippet)
                    .name("createdAt").number(question.createdAt)
                    .name("updatedAt").number(question.updatedAt)
                    .name("origin").string(question.origin)
                    .name("sourceExcerpt").nullableString(question.sourceExcerpt)
                    .name("acceptedAnswersJson").string(question.acceptedAnswersJson)
                if (payload.version >= 16) {
                    array.name("groupId").nullableNumber(question.groupId)
                        .name("groupOrder").number(question.groupOrder)
                }
                array.endObject()
            }
        }.endArray()
        if (payload.version >= 16) {
            writer.name("questionGroups").beginArray().also { array ->
                payload.questionGroups.forEach { group ->
                    array.beginObject()
                        .name("id").number(group.id)
                        .name("bankId").number(group.bankId)
                        .name("groupType").string(group.groupType)
                        .name("sharedStem").string(group.sharedStem)
                        .name("sharedOptionsJson").string(group.sharedOptionsJson)
                        .name("createdAt").number(group.createdAt)
                        .endObject()
                }
            }.endArray()
            writer.name("questionHighlights").beginArray().also { array ->
                payload.questionHighlights.forEach { highlight ->
                    array.beginObject()
                        .name("questionId").number(highlight.questionId)
                        .name("spansJson").string(highlight.spansJson)
                        .name("updatedAt").number(highlight.updatedAt)
                        .endObject()
                }
            }.endArray()
        }
        writer.name("questionImages").beginArray().also { array ->
            payload.questionImages.forEach { image ->
                array.beginObject()
                    .name("questionId").number(image.questionId)
                    .name("position").number(image.position)
                    .name("fileName").string(image.fileName)
                    .name("width").number(image.width)
                    .name("height").number(image.height)
                    .endObject()
            }
        }.endArray()
        writer.name("aiExplanations").beginArray().also { array ->
            payload.aiExplanations.forEach { explanation ->
                array.beginObject()
                    .name("questionId").number(explanation.questionId)
                    .name("content").string(explanation.content)
                    .name("model").string(explanation.model)
                    .name("provider").string(explanation.provider)
                    .name("questionUpdatedAt").number(explanation.questionUpdatedAt)
                    .name("createdAt").number(explanation.createdAt)
                    .endObject()
            }
        }.endArray()
        if (payload.version >= 17) {
            writer.name("aiQuestionDrafts").beginArray().also { array ->
                payload.aiQuestionDrafts.forEach { draft ->
                    array.beginObject()
                        .name("id").number(draft.id)
                        .name("bankId").number(draft.bankId)
                        .name("payload").string(draft.payload)
                        .name("problemsJson").string(draft.problemsJson)
                        .name("createdAt").number(draft.createdAt)
                        .endObject()
                }
            }.endArray()
        }
        writer.name("importJobs").beginArray().also { array ->
            payload.importJobs.forEach { job ->
                array.beginObject()
                    .name("id").number(job.id)
                    .name("fileName").string(job.fileName)
                    .name("mimeType").nullableString(job.mimeType)
                    .name("kind").string(job.kind)
                    .name("method").string(job.method)
                    .name("status").string(job.status)
                    .name("recognizedCount").number(job.recognizedCount)
                    .name("confirmedCount").number(job.confirmedCount)
                    .name("pendingCount").number(job.pendingCount)
                    .name("failedCount").number(job.failedCount)
                    .name("createdAt").number(job.createdAt)
                    .name("targetBankId").nullableNumber(job.targetBankId)
                    .name("warningsJson").string(job.warningsJson)
                    .endObject()
            }
        }.endArray()
        if (payload.version >= 13) {
            writer.name("importReviewDrafts").beginArray().also { array ->
                payload.importReviewDrafts.forEach { review ->
                    val portable = review.snapshot.copy(
                        originalPreviewPath = null,
                        originalPreviewPaths = emptyList(),
                        pdfPreviewPath = null,
                    )
                    array.beginObject()
                        .name("jobId").number(review.jobId)
                        .name("updatedAt").number(review.updatedAt)
                        .name("snapshot").rawJson(ImportReviewCodec.encode(portable))
                        .endObject()
                }
            }.endArray()
        }
        writer.name("favorites").beginArray().also { array ->
            payload.favorites.forEach { favorite ->
                array.beginObject()
                    .name("questionId").number(favorite.questionId)
                    .name("createdAt").number(favorite.createdAt)
                    .endObject()
            }
        }.endArray()
        writer.name("notes").beginArray().also { array ->
            payload.notes.forEach { note ->
                array.beginObject()
                    .name("questionId").number(note.questionId)
                    .name("content").string(note.content)
                    .name("createdAt").number(note.createdAt)
                    .name("updatedAt").number(note.updatedAt)
                    .endObject()
            }
        }.endArray()
        writer.name("wrongItems").beginArray().also { array ->
            payload.wrongItems.forEach { item ->
                array.beginObject()
                    .name("questionId").number(item.questionId)
                    .name("bankId").number(item.bankId)
                    .name("wrongCount").number(item.wrongCount)
                    .name("lastWrongAt").number(item.lastWrongAt)
                    .name("corrected").bool(item.corrected)
                    .name("pendingReview").bool(item.pendingReview)
                    .name("correctStreak").number(item.correctStreak)
                    .name("masteredAt").nullableNumber(item.masteredAt)
                if (payload.version >= 15) {
                    array.name("mistakeReason").nullableString(item.mistakeReason)
                }
                array.endObject()
            }
        }.endArray()
        if (payload.version >= 15) {
            writer.name("masteredQuestions").beginArray().also { array ->
                payload.masteredQuestions.forEach { item ->
                    array.beginObject()
                        .name("questionId").number(item.questionId)
                        .name("masteredAt").number(item.masteredAt)
                        .endObject()
                }
            }.endArray()
        }
        writer.name("flashcardReviews").beginArray().also { array ->
            payload.flashcardReviews.forEach { review ->
                array.beginObject()
                    .name("questionId").number(review.questionId)
                    .name("bankId").number(review.bankId)
                    .name("step").number(review.step)
                    .name("dueAt").number(review.dueAt)
                    .name("firstReviewedAt").number(review.firstReviewedAt)
                    .name("lastReviewedAt").number(review.lastReviewedAt)
                    .name("reviewCount").number(review.reviewCount)
                    .name("lapseCount").number(review.lapseCount)
                    .endObject()
            }
        }.endArray()
        writer.name("progress").beginArray().also { array ->
            payload.progress.forEach { progress ->
                array.beginObject()
                    .name("bankId").number(progress.bankId)
                    .name("mode").string(progress.mode)
                    .name("currentIndex").number(progress.currentIndex)
                    .name("answeredCount").number(progress.answeredCount)
                    .name("lastOpenedAt").number(progress.lastOpenedAt)
                    .name("roundStartedAt").number(progress.roundStartedAt)
                    .endObject()
            }
        }.endArray()
        writer.name("sessions").beginArray().also { array ->
            payload.sessions.forEach { session ->
                array.beginObject()
                    .name("id").number(session.id)
                    .name("bankId").nullableNumber(session.bankId)
                    .name("bankName").string(session.bankName)
                    .name("mode").string(session.mode)
                    .name("configJson").string(session.configJson)
                    .name("questionIdsJson").string(session.questionIdsJson)
                    .name("answersJson").string(session.answersJson)
                    .name("flagsJson").string(session.flagsJson)
                    .name("bookmarksJson").string(session.bookmarksJson)
                    .name("startedAt").number(session.startedAt)
                    .name("endedAt").nullableNumber(session.endedAt)
                    .name("score").nullableNumber(session.score)
                    .name("passed").nullableBool(session.passed)
                    .name("statsJson").nullableString(session.statsJson)
                    .name("status").string(session.status)
                    .name("answeredCount").number(session.answeredCount)
                    .name("correctCount").number(session.correctCount)
                    .name("wrongCount").number(session.wrongCount)
                    .name("unansweredCount").number(session.unansweredCount)
                    .endObject()
            }
        }.endArray()
        writer.name("questionAttempts").beginArray().also { array ->
            payload.questionAttempts.forEach { attempt ->
                array.beginObject()
                    .name("id").number(attempt.id)
                    .name("questionId").number(attempt.questionId)
                    .name("bankId").number(attempt.bankId)
                    .name("mode").string(attempt.mode)
                    .name("answer").string(attempt.answer)
                    .name("isCorrect").bool(attempt.isCorrect)
                    .name("answerViewed").bool(attempt.answerViewed)
                    .name("answeredAt").number(attempt.answeredAt)
                    .name("sessionId").nullableNumber(attempt.sessionId)
                    .name("submissionId").nullableString(attempt.submissionId)
                    .endObject()
            }
        }.endArray()
        writer.name("examPapers").beginArray().also { array ->
            payload.examPapers.forEach { paper ->
                array.beginObject()
                    .name("sessionId").number(paper.sessionId)
                    .name("formatVersion").number(paper.formatVersion)
                    .name("questionCount").number(paper.questionCount)
                    .endObject()
            }
        }.endArray()
        writer.name("examPaperChunks").beginArray().also { array ->
            payload.examPaperChunks.forEach { chunk ->
                array.beginObject()
                    .name("sessionId").number(chunk.sessionId)
                    .name("kind").string(chunk.kind)
                    .name("ordinal").number(chunk.ordinal)
                    .name("part").number(chunk.part)
                    .name("content").string(chunk.content)
                    .endObject()
            }
        }.endArray()
        writer.name("examDrafts").beginArray().also { array ->
            payload.examDrafts.forEach { draft ->
                array.beginObject()
                    .name("draftId").string(draft.draftId)
                    .name("bankId").number(draft.bankId)
                    .name("revision").number(draft.revision)
                    .endObject()
            }
        }.endArray()
        writer.name("examDraftChunks").beginArray().also { array ->
            payload.examDraftChunks.forEach { chunk ->
                array.beginObject()
                    .name("draftId").string(chunk.draftId)
                    .name("kind").string(chunk.kind)
                    .name("ordinal").number(chunk.ordinal)
                    .name("part").number(chunk.part)
                    .name("content").string(chunk.content)
                    .endObject()
            }
        }.endArray()
        writer.endObject()
        writer.flush()
    }

    internal fun validateRecordLimits(
        payload: BackupPayload,
        limits: BackupRecordLimits = BackupRecordLimits.DEFAULT,
    ) {
        var total = 0L
        listOf(
            "banks" to payload.banks.size,
            "chapters" to payload.chapters.size,
            "pastPapers" to payload.pastPapers.size,
            "pastPaperItems" to payload.pastPaperItems.size,
            "questions" to payload.questions.size,
            "questionGroups" to payload.questionGroups.size,
            "questionHighlights" to payload.questionHighlights.size,
            "questionImages" to payload.questionImages.size,
            "aiExplanations" to payload.aiExplanations.size,
            "aiQuestionDrafts" to payload.aiQuestionDrafts.size,
            "importJobs" to payload.importJobs.size,
            "favorites" to payload.favorites.size,
            "notes" to payload.notes.size,
            "wrongItems" to payload.wrongItems.size,
            "masteredQuestions" to payload.masteredQuestions.size,
            "flashcardReviews" to payload.flashcardReviews.size,
            "progress" to payload.progress.size,
            "sessions" to payload.sessions.size,
            "questionAttempts" to payload.questionAttempts.size,
            "examPapers" to payload.examPapers.size,
            "examPaperChunks" to payload.examPaperChunks.size,
            "examDrafts" to payload.examDrafts.size,
            "examDraftChunks" to payload.examDraftChunks.size,
            "importReviewDrafts" to payload.importReviewDrafts.size,
        ).forEach { (name, size) ->
            require(size <= limits.perSection) { "备份的 $name 记录数量超过上限" }
            total += size
            require(total <= limits.total) { "备份记录总数量超过上限" }
        }
    }

    fun decode(json: String): BackupPayload = decode(json, BackupRecordLimits.DEFAULT)

    internal fun decode(json: String, limits: BackupRecordLimits): BackupPayload {
        val root = JSONObject(json)
        val version = root.optInt("version", -1)
        require(version in 1..CURRENT_VERSION) { "不支持的备份版本：$version" }
        if (version >= 8) require(root.opt("version") is Number && root.opt("exportedAt") is Number) { "备份头部无效" }
        return decodeRows(version, limits) { sections ->
            sections.forEach { (name, consume) ->
                // v8 以前部分集合允许缺失或包含非对象。原卷快照从 v3 起始终严格检查。
                val required = version >= 8 || name in setOf("banks", "questions", "examPapers", "examPaperChunks") ||
                    (name == "wrongItems" && version >= 5) || (name == "questionAttempts" && version >= 7)
                val array = if (required) root.requiredArray(name) else root.optJSONArray(name) ?: return@forEach
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index)
                    if (obj != null) consume(obj) else require(!required) { "备份的 $name[$index] 不是 JSON 对象" }
                }
            }
            root.optLong("exportedAt", 0)
        }
    }

    internal fun decodeArchive(file: java.io.File): BackupPayload =
        decodeArchive(file, BackupRecordLimits.DEFAULT)

    internal fun decodeArchive(file: java.io.File, limits: BackupRecordLimits): BackupPayload {
        val reader = BackupJsonReader(file)
        val version = reader.version()
        require(version in FIRST_ZIP_VERSION..CURRENT_VERSION) { "不支持的 ZIP 备份版本：$version" }
        return decodeRows(version, limits) { reader.read(version, it) }
    }

    // 字符串和 ZIP 共用同一份版本、字段、实体和跨表检查。每条记录转换后即可释放 JSON 对象。
    private fun decodeRows(
        version: Int,
        limits: BackupRecordLimits,
        read: (Map<String, (JSONObject) -> Unit>) -> Long,
    ): BackupPayload {
        val fields = if (version >= 8) currentFields(version) else emptyMap()
        val sections = linkedMapOf<String, (JSONObject) -> Unit>()
        val sectionCounts = mutableMapOf<String, Int>()
        var totalCount = 0
        fun <T> rows(name: String, since: Int = 1, decode: (JSONObject) -> T): List<T> {
            if (version < since) return emptyList()
            val result = mutableListOf<T>()
            val spec = fields[name]
            sections[name] = { obj ->
                val sectionCount = (sectionCounts[name] ?: 0) + 1
                require(sectionCount <= limits.perSection) { "备份的 $name 记录数量超过上限" }
                require(totalCount < limits.total) { "备份记录总数量超过上限" }
                sectionCounts[name] = sectionCount
                totalCount++
                if (spec != null) validateRow(name, spec, obj)
                result.add(decode(obj))
            }
            return result
        }

        val banks = rows("banks", decode = ::bankFromJson)
        val chapters = rows("chapters", decode = ::chapterFromJson)
        val pastPapers = rows("pastPapers", 8, decode = ::pastPaperFromJson)
        val pastPaperItems = rows("pastPaperItems", 8, decode = ::pastPaperItemFromJson)
        val questions = rows("questions") { obj ->
            val question = questionFromJson(obj, version)
            if (version < 4) question.copy(chapterId = null) else question
        }
        val questionGroups = rows("questionGroups", 16, decode = ::questionGroupFromJson)
        val questionHighlights = rows("questionHighlights", 16, decode = ::questionHighlightFromJson)
        val questionImages = rows("questionImages", 12) {
            QuestionImageEntity(it.backupLong("questionId"), it.backupInt("position"), it.backupString("fileName"), it.backupInt("width"), it.backupInt("height"))
        }
        val aiExplanations = rows("aiExplanations", 9, decode = ::aiExplanationFromJson)
        val aiQuestionDrafts = rows("aiQuestionDrafts", 17, decode = ::aiQuestionDraftFromJson)
        val importJobs = rows("importJobs", decode = ::importJobFromJson)
        val favorites = rows("favorites", decode = ::favoriteFromJson)
        val notes = rows("notes", decode = ::noteFromJson)
        val wrongItems = rows("wrongItems") { wrongFromJson(it, version) }
        val masteredQuestions = rows("masteredQuestions", 15, decode = ::masteredQuestionFromJson)
        val flashcardReviews = rows("flashcardReviews", 6, decode = ::flashcardFromJson)
        val progress = rows("progress", decode = ::progressFromJson)
        val sessions = rows("sessions", decode = ::sessionFromJson)
        val questionAttempts = rows("questionAttempts") { attemptFromJson(it, version) }
        val examPapers = rows("examPapers", 3, decode = ::examPaperFromJson)
        val examPaperChunks = rows("examPaperChunks", 3, decode = ::examPaperChunkFromJson)
        val examDrafts = rows("examDrafts", 14, decode = ::examDraftFromJson)
        val examDraftChunks = rows("examDraftChunks", 14, decode = ::examDraftChunkFromJson)
        val importReviewDrafts = rows("importReviewDrafts", 13, decode = ::importReviewFromJson)

        val exportedAt = read(sections)
        if (importReviewDrafts.isNotEmpty()) {
            val jobsById = importJobs.associateBy { it.id }
            require(importReviewDrafts.map { it.jobId }.distinct().size == importReviewDrafts.size && importReviewDrafts.all {
                val job = jobsById[it.jobId]
                job?.status == ImportStatus.REVIEW.name && job.recognizedCount == it.snapshot.drafts.size
            }) { "备份校对草稿的导入记录无效" }
        }
        return BackupPayload(
            version = version,
            exportedAt = exportedAt,
            banks = banks,
            chapters = chapters,
            pastPapers = pastPapers,
            pastPaperItems = pastPaperItems,
            questions = questions,
            questionGroups = questionGroups,
            questionHighlights = questionHighlights,
            questionImages = questionImages,
            aiExplanations = aiExplanations,
            aiQuestionDrafts = aiQuestionDrafts,
            importJobs = importJobs,
            favorites = favorites,
            notes = notes,
            wrongItems = wrongItems,
            masteredQuestions = masteredQuestions,
            flashcardReviews = flashcardReviews,
            progress = progress,
            sessions = sessions,
            questionAttempts = questionAttempts,
            examPapers = examPapers,
            examPaperChunks = examPaperChunks,
            examDrafts = examDrafts,
            examDraftChunks = examDraftChunks,
            importReviewDrafts = importReviewDrafts,
        )
    }

    private fun importReviewFromJson(json: JSONObject): BackupImportReview {
        val jobId = json.backupLong("jobId")
        val updatedAt = json.backupLong("updatedAt")
        val snapshotJson = requireNotNull(json.optJSONObject("snapshot")) { "备份校对草稿无效" }
        val drafts = snapshotJson.requiredArray("drafts").requiredObjects("drafts")
        require(jobId > 0 && updatedAt >= 0 && drafts.isNotEmpty()) { "备份校对草稿无效" }
        val snapshot = try {
            ImportReviewCodec.decodeStrict(snapshotJson.toString())
        } catch (error: ImportReviewFormatException) {
            throw IllegalArgumentException("备份校对草稿无效", error)
        }
        require(snapshot.drafts.size == drafts.size) { "备份校对草稿无效" }
        drafts.zip(snapshot.drafts).forEach { (encoded, decoded) ->
            encoded.backupString("stem")
            encoded.backupString("answer")
            val images = encoded.requiredArray("images").requiredObjects("images")
            require(images.size == decoded.images.size) { "备份校对草稿的题图无效" }
        }
        return BackupImportReview(jobId, updatedAt, snapshot.copy(originalPreviewPath = null, originalPreviewPaths = emptyList(), pdfPreviewPath = null))
    }

    // v8 是完整备份：缺少集合或字段不能当作空值恢复，否则会静默清除设备上的数据。
    // 旧版本继续使用各自的兼容解码规则。
    private class BackupFields(
        strings: String = "", numbers: String = "", booleans: String = "",
        nullableStrings: String = "", nullableNumbers: String = "", nullableBooleans: String = "",
    ) {
        val strings = strings.split(' ').filter { it.isNotEmpty() }
        val numbers = numbers.split(' ').filter { it.isNotEmpty() }
        val booleans = booleans.split(' ').filter { it.isNotEmpty() }
        val nullableStrings = nullableStrings.split(' ').filter { it.isNotEmpty() }
        val nullableNumbers = nullableNumbers.split(' ').filter { it.isNotEmpty() }
        val nullableBooleans = nullableBooleans.split(' ').filter { it.isNotEmpty() }
    }

    private fun currentFields(version: Int): Map<String, BackupFields> {
        val fields = mapOf(
            "banks" to BackupFields(strings = "name", numbers = "id createdAt updatedAt", nullableStrings = "note"),
            "chapters" to BackupFields(strings = "name", numbers = "id bankId sortOrder createdAt updatedAt"),
            "questions" to BackupFields(
                strings = "sourceNumber type stem optionsJson answer explanation reviewReasonsJson sourceFileName",
                numbers = "id bankId confidence createdAt updatedAt", booleans = "needsReview",
                nullableStrings = "tags knowledgePoint rawSnippet", nullableNumbers = "chapterId",
            ),
            "importJobs" to BackupFields(
                strings = "fileName kind method status warningsJson", numbers = "id recognizedCount confirmedCount pendingCount failedCount createdAt",
                nullableStrings = "mimeType", nullableNumbers = "targetBankId",
            ),
            "favorites" to BackupFields(numbers = "questionId createdAt"),
            "notes" to BackupFields(strings = "content", numbers = "questionId createdAt updatedAt"),
            "wrongItems" to BackupFields(numbers = "questionId bankId wrongCount lastWrongAt correctStreak",
                booleans = "corrected pendingReview", nullableNumbers = "masteredAt"),
            "flashcardReviews" to BackupFields(numbers = "questionId bankId step dueAt firstReviewedAt lastReviewedAt reviewCount lapseCount"),
            "progress" to BackupFields(strings = "mode", numbers = "bankId currentIndex answeredCount lastOpenedAt roundStartedAt"),
            "sessions" to BackupFields(
                strings = "bankName mode configJson questionIdsJson answersJson flagsJson bookmarksJson status",
                numbers = "id startedAt answeredCount correctCount wrongCount unansweredCount",
                nullableStrings = "statsJson", nullableNumbers = "bankId endedAt score", nullableBooleans = "passed",
            ),
            "questionAttempts" to BackupFields(strings = "mode answer", numbers = "id questionId bankId answeredAt",
                booleans = "isCorrect answerViewed", nullableStrings = "submissionId", nullableNumbers = "sessionId"),
            "pastPapers" to BackupFields(strings = "name sourceCategory", numbers = "id bankId year createdAt updatedAt", nullableStrings = "sourceNote"),
            "pastPaperItems" to BackupFields(strings = "originalNumber", numbers = "paperId questionId position"),
        ).toMutableMap()
        if (version >= 15) {
            fields["wrongItems"] = BackupFields(
                numbers = "questionId bankId wrongCount lastWrongAt correctStreak",
                booleans = "corrected pendingReview",
                nullableNumbers = "masteredAt",
                nullableStrings = "mistakeReason",
            )
            fields["masteredQuestions"] = BackupFields(numbers = "questionId masteredAt")
        }
        if (version >= 16) {
            fields["questions"] = BackupFields(
                strings = "sourceNumber type stem optionsJson answer explanation reviewReasonsJson sourceFileName",
                numbers = "id bankId confidence createdAt updatedAt groupOrder", booleans = "needsReview",
                nullableStrings = "tags knowledgePoint rawSnippet", nullableNumbers = "chapterId groupId",
            )
            fields["questionGroups"] = BackupFields(
                strings = "groupType sharedStem sharedOptionsJson",
                numbers = "id bankId createdAt",
            )
            fields["questionHighlights"] = BackupFields(
                strings = "spansJson",
                numbers = "questionId updatedAt",
            )
        }
        if (version >= 17) {
            fields["aiQuestionDrafts"] = BackupFields(
                strings = "payload problemsJson",
                numbers = "id bankId createdAt",
            )
        }
        return fields
    }

    private fun validateRow(arrayName: String, spec: BackupFields, obj: JSONObject) {
        fun checkFields(names: List<String>, nullable: Boolean, valid: (Any?) -> Boolean) {
            names.forEach { name ->
                require(obj.has(name) && ((nullable && obj.isNull(name)) || (!obj.isNull(name) && valid(obj.opt(name))))) {
                    "备份的 $arrayName.$name 无效"
                }
            }
        }
        checkFields(spec.strings, false) { it is String }
        checkFields(spec.numbers, false) { it is Number && it.toDouble().isFinite() }
        checkFields(spec.booleans, false) { it is Boolean }
        checkFields(spec.nullableStrings, true) { it is String }
        checkFields(spec.nullableNumbers, true) { it is Number && it.toDouble().isFinite() }
        checkFields(spec.nullableBooleans, true) { it is Boolean }
    }

    private fun aiQuestionDraftFromJson(json: JSONObject): AiQuestionDraftEntity {
        val item = AiQuestionDraftEntity(
            id = json.backupLong("id"),
            bankId = json.backupLong("bankId"),
            payload = json.backupString("payload"),
            problemsJson = json.backupString("problemsJson"),
            createdAt = json.backupLong("createdAt"),
        )
        require(item.id >= 0 && item.bankId > 0 && item.createdAt >= 0) { "备份 AI 出题草稿无效" }
        try {
            AiDraftCodec.decodeStored(item.payload, item.problemsJson)
        } catch (error: AiDraftDecodeException) {
            throw IllegalArgumentException("备份 AI 出题草稿 #${item.id} ${error.category}", error)
        }
        return item
    }

    private fun aiExplanationFromJson(json: JSONObject): AiExplanationEntity {
        val item = AiExplanationEntity(
            questionId = json.backupLong("questionId"), content = json.backupString("content"),
            model = json.backupString("model"), provider = json.backupString("provider"),
            questionUpdatedAt = json.backupLong("questionUpdatedAt"), createdAt = json.backupLong("createdAt"),
        )
        require(item.questionId > 0 && item.content.isNotBlank() && item.model.isNotBlank() &&
            item.provider.isNotBlank() && item.questionUpdatedAt >= 0 && item.createdAt >= 0) { "备份 AI 解析无效" }
        return item
    }

    private fun bankFromJson(json: JSONObject) = QuestionBankEntity(
        id = json.optLong("id"),
        name = json.optString("name"),
        createdAt = json.optLong("createdAt"),
        updatedAt = json.optLong("updatedAt"),
        note = json.nullableString("note"),
    )

    // id 是备份文件内的引用；恢复时会重新生成并映射。
    private fun chapterFromJson(json: JSONObject) = ChapterEntity(
        id = json.optLong("id"), bankId = json.optLong("bankId"), name = json.optString("name"),
        sortOrder = json.optInt("sortOrder"), createdAt = json.optLong("createdAt"), updatedAt = json.optLong("updatedAt"),
    )

    private fun JSONObject.backupLong(key: String): Long {
        val value = opt(key)
        require(value is Number) { "备份真题字段 $key 无效" }
        return value.toString().toLongOrNull() ?: throw IllegalArgumentException("备份真题字段 $key 无效")
    }
    private fun JSONObject.backupInt(key: String): Int {
        val value = backupLong(key)
        require(value in Int.MIN_VALUE..Int.MAX_VALUE) { "备份真题字段 $key 无效" }
        return value.toInt()
    }
    private fun JSONObject.backupString(key: String): String {
        val value = opt(key)
        require(value is String) { "备份真题字段 $key 无效" }
        return value
    }
    private fun pastPaperFromJson(json: JSONObject): PastPaperEntity {
        require(json.has("sourceNote") && (json.isNull("sourceNote") || json.opt("sourceNote") is String)) { "备份真题来源备注无效" }
        return PastPaperEntity(
            id = json.backupLong("id"), bankId = json.backupLong("bankId"),
            year = json.backupInt("year"), name = json.backupString("name"),
            sourceCategory = json.backupString("sourceCategory"), sourceNote = json.nullableString("sourceNote"),
            createdAt = json.backupLong("createdAt"), updatedAt = json.backupLong("updatedAt"),
        )
    }
    private fun pastPaperItemFromJson(json: JSONObject) = PastPaperItemEntity(
        paperId = json.backupLong("paperId"), questionId = json.backupLong("questionId"),
        position = json.backupInt("position"), originalNumber = json.backupString("originalNumber"),
    )

    private fun questionFromJson(json: JSONObject, version: Int) = QuestionEntity(
        id = json.optLong("id"),
        bankId = json.optLong("bankId"),
        chapterId = json.nullableLong("chapterId"),
        sourceNumber = json.optString("sourceNumber"),
        type = json.optString("type").also { type ->
            if (version >= 11) require(com.xjb.linti.domain.QuestionType.entries.any { it.name == type }) { "备份题型无效" }
        },
        stem = json.optString("stem"),
        optionsJson = json.optString("optionsJson", "[]").also { if (version >= 11) JSONArray(it) },
        answer = json.optString("answer"),
        explanation = json.optString("explanation"),
        tags = json.nullableString("tags"),
        knowledgePoint = json.nullableString("knowledgePoint"),
        confidence = json.optDouble("confidence", 1.0).let { value ->
            if (version >= 8) {
                require(value.isFinite()) { "备份题目置信度无效" }
                value
            } else {
                if (value.isFinite()) value else 1.0
            }
        },
        needsReview = json.optBoolean("needsReview", false),
        reviewReasonsJson = json.optString("reviewReasonsJson", "[]").also { if (version >= 11) JSONArray(it) },
        sourceFileName = json.optString("sourceFileName"),
        rawSnippet = json.nullableString("rawSnippet"),
        createdAt = json.optLong("createdAt"),
        updatedAt = json.optLong("updatedAt"),
        sourceExcerpt = if (version >= 11) { require(json.has("sourceExcerpt") && (json.isNull("sourceExcerpt") || json.opt("sourceExcerpt") is String)) { "备份出处无效" }; json.nullableString("sourceExcerpt") } else null,
        acceptedAnswersJson = if (version >= 11) json.backupString("acceptedAnswersJson").also { raw ->
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val choices = array.getJSONArray(i)
                require((0 until choices.length()).all { choices.opt(it) is String }) { "备份填空答案无效" }
            }
        } else "[]",
        origin = if (version >= 10) json.backupString("origin").also { require(it in setOf("IMPORTED", "AI_GENERATED")) { "备份题目来源无效" } } else "IMPORTED",
        groupId = if (version >= 16) json.nullableLong("groupId") else null,
        groupOrder = if (version >= 16) json.backupInt("groupOrder").also { require(it >= 0) { "备份题组序号无效" } } else 0,
    )

    private fun questionGroupFromJson(json: JSONObject): QuestionGroupEntity {
        val id = json.backupLong("id")
        val bankId = json.backupLong("bankId")
        val groupType = json.backupString("groupType")
        require(QuestionGroupType.entries.any { it.name == groupType }) { "备份题组类型无效" }
        val sharedStem = json.backupString("sharedStem")
        val sharedOptionsJson = json.backupString("sharedOptionsJson").also { JSONArray(it) }
        val createdAt = json.backupLong("createdAt")
        require(id > 0 && bankId > 0 && createdAt >= 0) { "备份题组字段无效" }
        return QuestionGroupEntity(
            id = id,
            bankId = bankId,
            groupType = groupType,
            sharedStem = sharedStem,
            sharedOptionsJson = sharedOptionsJson,
            createdAt = createdAt,
        )
    }

    private fun questionHighlightFromJson(json: JSONObject): QuestionHighlightEntity {
        val questionId = json.backupLong("questionId")
        val spansJson = json.backupString("spansJson").also { JSONArray(it) }
        val updatedAt = json.backupLong("updatedAt")
        require(questionId > 0 && updatedAt >= 0) { "备份题干高亮无效" }
        return QuestionHighlightEntity(questionId = questionId, spansJson = spansJson, updatedAt = updatedAt)
    }

    private fun importJobFromJson(json: JSONObject) = ImportJobEntity(
        id = json.optLong("id"),
        fileName = json.optString("fileName"),
        mimeType = json.nullableString("mimeType"),
        kind = json.optString("kind"),
        method = json.optString("method"),
        status = json.optString("status"),
        recognizedCount = json.optInt("recognizedCount"),
        confirmedCount = json.optInt("confirmedCount"),
        pendingCount = json.optInt("pendingCount"),
        failedCount = json.optInt("failedCount"),
        createdAt = json.optLong("createdAt"),
        targetBankId = json.nullableLong("targetBankId"),
        warningsJson = json.optString("warningsJson", "[]"),
    )

    private fun favoriteFromJson(json: JSONObject) = FavoriteEntity(
        questionId = json.optLong("questionId"),
        createdAt = json.optLong("createdAt"),
    )

    private fun noteFromJson(json: JSONObject) = NoteEntity(
        questionId = json.optLong("questionId"),
        content = json.optString("content"),
        createdAt = json.optLong("createdAt"),
        updatedAt = json.optLong("updatedAt"),
    )

    private fun wrongFromJson(json: JSONObject, version: Int): WrongItemEntity {
        if (version < 5) return WrongItemEntity(
            questionId = json.optLong("questionId"), bankId = json.optLong("bankId"),
            wrongCount = json.optInt("wrongCount"), lastWrongAt = json.optLong("lastWrongAt"),
            corrected = false, pendingReview = true,
        )
        fun integer(key: String): Long {
            val value = json.opt(key)
            require(value is Int || value is Long) { "备份错题字段 $key 无效" }
            return (value as Number).toLong()
        }
        val questionId = integer("questionId")
        val bankId = integer("bankId")
        val wrongCount = integer("wrongCount")
        val lastWrongAt = integer("lastWrongAt")
        val streak = integer("correctStreak")
        require(questionId > 0 && bankId > 0 && wrongCount in 1..Int.MAX_VALUE && streak in 0..Int.MAX_VALUE && lastWrongAt >= 0) { "备份错题数据无效" }
        require(json.has("masteredAt")) { "备份缺少 masteredAt" }
        val masteredAt = if (json.isNull("masteredAt")) null else integer("masteredAt").also { require(it >= 0) }
        require(json.opt("corrected") is Boolean && json.opt("pendingReview") is Boolean) { "备份错题状态无效" }
        require(json.getBoolean("corrected") == (masteredAt != null) && json.getBoolean("pendingReview") == (masteredAt == null)) { "备份错题状态不一致" }
        val mistakeReason = if (version >= 15) json.nullableString("mistakeReason") else null
        if (mistakeReason != null) {
            require(MistakeReason.entries.any { it.name == mistakeReason }) { "备份错题错因无效" }
        }
        return WrongItemEntity(
            questionId = questionId, bankId = bankId, wrongCount = wrongCount.toInt(), lastWrongAt = lastWrongAt,
            corrected = masteredAt != null, pendingReview = masteredAt == null,
            correctStreak = streak.toInt(), masteredAt = masteredAt,
            mistakeReason = mistakeReason,
        )
    }

    private fun masteredQuestionFromJson(json: JSONObject): MasteredQuestionEntity {
        val questionId = json.backupLong("questionId")
        val masteredAt = json.backupLong("masteredAt")
        require(questionId > 0 && masteredAt >= 0) { "备份已斩题记录无效" }
        return MasteredQuestionEntity(questionId = questionId, masteredAt = masteredAt)
    }

    private fun flashcardFromJson(json: JSONObject): FlashcardReviewEntity {
        fun integer(key: String): Long {
            val value = json.opt(key)
            require(value is Int || value is Long) { "备份闪卡字段 $key 无效" }
            return (value as Number).toLong()
        }
        val questionId = integer("questionId")
        val bankId = integer("bankId")
        val step = integer("step")
        val dueAt = integer("dueAt")
        val first = integer("firstReviewedAt")
        val last = integer("lastReviewedAt")
        val count = integer("reviewCount")
        val lapses = integer("lapseCount")
        require(questionId > 0 && bankId > 0 && step in 0..Int.MAX_VALUE && dueAt >= 0 && first >= 0 && last >= 0 && count in 1..Int.MAX_VALUE && lapses in 0..count) { "备份闪卡数据无效" }
        return FlashcardReviewEntity(questionId, bankId, step.toInt(), dueAt, first, last, count.toInt(), lapses.toInt())
    }

    private fun progressFromJson(json: JSONObject) = PracticeProgressEntity(
        bankId = json.optLong("bankId"),
        mode = json.optString("mode"),
        currentIndex = json.optInt("currentIndex"),
        answeredCount = json.optInt("answeredCount"),
        lastOpenedAt = json.optLong("lastOpenedAt"),
        roundStartedAt = json.optLong("roundStartedAt", 0),
    )

    private fun sessionFromJson(json: JSONObject) = QuizSessionEntity(
        id = json.optLong("id"),
        bankId = json.nullableLong("bankId"),
        bankName = json.optString("bankName"),
        mode = json.optString("mode"),
        configJson = json.optString("configJson"),
        questionIdsJson = json.optString("questionIdsJson"),
        answersJson = json.optString("answersJson"),
        flagsJson = json.optString("flagsJson"),
        bookmarksJson = json.optString("bookmarksJson"),
        startedAt = json.optLong("startedAt"),
        endedAt = json.nullableLong("endedAt"),
        score = json.nullableDouble("score"),
        passed = json.nullableBoolean("passed"),
        statsJson = json.nullableString("statsJson"),
        status = json.optString("status"),
        answeredCount = json.optInt("answeredCount"),
        correctCount = json.optInt("correctCount"),
        wrongCount = json.optInt("wrongCount"),
        unansweredCount = json.optInt("unansweredCount"),
    )

    // v3 新增：已交卷模考原卷快照。内容分块原样导出，校验交给 ExamPaperCodec；
    // 字段一律必填，不用默认 0/空字符串补齐缺失
    private fun examPaperFromJson(json: JSONObject) = ExamPaperEntity(
        sessionId = json.requiredLong("sessionId"),
        formatVersion = json.requiredInt("formatVersion"),
        questionCount = json.requiredInt("questionCount"),
    )

    private fun examPaperChunkFromJson(json: JSONObject) = ExamPaperChunkEntity(
        sessionId = json.requiredLong("sessionId"),
        kind = json.requiredString("kind"),
        ordinal = json.requiredInt("ordinal"),
        part = json.requiredInt("part"),
        content = json.requiredString("content"),
    )

    private fun examDraftFromJson(json: JSONObject) = ExamDraftEntity(
        draftId = json.requiredString("draftId"),
        bankId = json.requiredLong("bankId"),
        revision = json.requiredLong("revision"),
    )

    private fun examDraftChunkFromJson(json: JSONObject) = ExamDraftChunkEntity(
        draftId = json.requiredString("draftId"),
        kind = json.requiredString("kind"),
        ordinal = json.requiredInt("ordinal"),
        part = json.requiredInt("part"),
        content = json.requiredString("content"),
    )

    private fun attemptFromJson(json: JSONObject, version: Int) = QuestionAttemptEntity(
        id = json.optLong("id"),
        questionId = json.optLong("questionId"),
        bankId = json.optLong("bankId"),
        mode = json.optString("mode"),
        answer = json.optString("answer"),
        isCorrect = json.optBoolean("isCorrect"),
        answeredAt = json.optLong("answeredAt"),
        sessionId = json.nullableLong("sessionId"),
        submissionId = json.nullableString("submissionId"),
        answerViewed = if (version >= 7) {
            require(json.opt("answerViewed") is Boolean) { "备份答题记录缺少有效的 answerViewed" }
            json.getBoolean("answerViewed")
        } else false,
    )

    private fun JSONObject.nullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key)

    // 原卷快照字段必填：缺失即损坏，不允许默认值补齐
    private fun JSONObject.requiredString(key: String): String {
        if (!has(key) || isNull(key)) throw IllegalArgumentException("原卷快照缺少字段 $key")
        return getString(key)
    }

    private fun JSONObject.requiredLong(key: String): Long {
        if (!has(key) || isNull(key)) throw IllegalArgumentException("原卷快照缺少字段 $key")
        return getLong(key)
    }

    private fun JSONObject.requiredInt(key: String): Int {
        if (!has(key) || isNull(key)) throw IllegalArgumentException("原卷快照缺少字段 $key")
        return getInt(key)
    }

    private fun JSONObject.requiredArray(key: String): JSONArray {
        if (!has(key)) throw IllegalArgumentException("备份缺少 $key")
        val value = opt(key)
        if (value !is JSONArray) throw IllegalArgumentException("备份的 $key 不是数组")
        return value
    }

    // v3 原卷快照数组的元素必须是 JSON 对象：
    // null、字符串、数字、嵌套数组立即报错，不静默跳过（与旧表的宽松解码不同）
    private fun JSONArray.requiredObjects(key: String): List<JSONObject> =
        List(length()) { index ->
            val element = opt(index)
            if (element !is JSONObject) {
                throw IllegalArgumentException("备份的 $key[$index] 不是 JSON 对象")
            }
            element
        }

    private fun JSONObject.nullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun JSONObject.nullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).also {
            require(it.isFinite()) { "备份字段 $key 不是有限数值" }
        }

    private fun JSONObject.nullableBoolean(key: String): Boolean? =
        if (!has(key) || isNull(key)) null else optBoolean(key)
}
