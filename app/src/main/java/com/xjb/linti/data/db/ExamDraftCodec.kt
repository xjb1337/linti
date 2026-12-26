package com.xjb.linti.data.db

import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOrigin
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.data.images.QuestionImageStore
import org.json.JSONArray
import org.json.JSONObject

data class ExamDraftSnapshot(
    val draftId: String,
    val bankId: Long,
    val bankName: String,
    val config: ExamConfig,
    val questions: List<QuizQuestion>,
    val answers: Map<Long, String>,
    val committedIds: Set<Long>,
    val flaggedIds: Set<Long>,
    val bookmarkedIds: Set<Long>,
    val currentIndex: Int,
    val startedAt: Long,
    val revision: Long,
    val lockedAt: Long? = null,
    val autoSubmitted: Boolean = false,
)

object ExamDraftCodec {
    private const val CHUNK_SIZE = 16_000
    private const val KIND_METADATA = "metadata"
    private const val KIND_QUESTION = "question"
    private const val KIND_PROGRESS = "progress"

    fun encodeInitial(snapshot: ExamDraftSnapshot): Pair<ExamDraftEntity, List<ExamDraftChunkEntity>> {
        validateSnapshot(snapshot)
        val metadata = JSONObject()
            .put("version", 1)
            .put("bankName", snapshot.bankName)
            .put("config", JSONObject(JsonCodec.encodeExamConfig(snapshot.config)))
            .put("questionCount", snapshot.questions.size)
            .put("startedAt", snapshot.startedAt)
        val rows = chunks(snapshot.draftId, KIND_METADATA, 0, metadata.toString()).toMutableList()
        snapshot.questions.forEachIndexed { index, question ->
            val options = JSONArray()
            question.options.forEach { option ->
                options.put(JSONObject().put("label", option.label).put("text", option.text))
            }
            val labelMap = JSONObject()
            question.labelMap.forEach { (label, original) -> labelMap.put(label, original) }
            val json = JSONObject()
                .put("questionId", question.questionId)
                .put("bankId", question.bankId)
                .put("sourceNumber", question.sourceNumber)
                .put("type", question.type.name)
                .put("origin", question.origin.name)
                .put("stem", question.stem)
                .put("images", JsonCodec.encodeImages(question.images))
                .put("options", options)
                .put("correctAnswer", question.correctAnswer)
                .put("acceptedAnswers", JSONArray(JsonCodec.encodeAnswerAlternatives(question.acceptedAnswers)))
                .put("explanation", question.explanation)
                .put("tags", question.tags ?: JSONObject.NULL)
                .put("points", question.points)
                .put("labelMap", labelMap)
                .apply {
                    put("groupId", question.groupId ?: JSONObject.NULL)
                    put("groupOrder", question.groupOrder)
                    put("sharedStem", question.sharedStem ?: JSONObject.NULL)
                    put("groupType", question.groupType?.name ?: JSONObject.NULL)
                    put("sharedOptions", JSONObject(JsonCodec.encodeOptions(question.sharedOptions).let { """{"items":$it}""" }).getJSONArray("items"))
                }
            rows += chunks(snapshot.draftId, KIND_QUESTION, index, json.toString())
        }
        rows += encodeProgress(snapshot)
        return ExamDraftEntity(snapshot.draftId, snapshot.bankId, snapshot.revision) to rows
    }

    fun encodeProgress(snapshot: ExamDraftSnapshot): List<ExamDraftChunkEntity> {
        val answers = JSONObject()
        snapshot.answers.forEach { (id, answer) -> answers.put(id.toString(), answer) }
        val json = JSONObject()
            .put("lockedAt", snapshot.lockedAt)
            .put("autoSubmitted", snapshot.autoSubmitted)
            .put("answers", answers)
            .put("committedIds", JSONArray(JsonCodec.encodeLongSet(snapshot.committedIds)))
            .put("flaggedIds", JSONArray(JsonCodec.encodeLongSet(snapshot.flaggedIds)))
            .put("bookmarkedIds", JSONArray(JsonCodec.encodeLongSet(snapshot.bookmarkedIds)))
            .put("currentIndex", snapshot.currentIndex)
        return chunks(snapshot.draftId, KIND_PROGRESS, 0, json.toString())
    }

    fun decode(entity: ExamDraftEntity, rows: List<ExamDraftChunkEntity>): ExamDraftSnapshot {
        require(entity.draftId.isNotBlank() && entity.bankId > 0 && entity.revision >= 0) {
            "考试进度无效"
        }
        require(rows.all { it.draftId == entity.draftId }) { "考试进度归属无效" }
        val chunkKeys = rows.map { Triple(it.kind, it.ordinal, it.part) }
        require(chunkKeys.size == chunkKeys.distinct().size) { "考试进度分块编号重复" }
        rows.forEach { row ->
            when (row.kind) {
                KIND_METADATA -> require(row.ordinal == 0) { "考试进度包含多余的元数据分块" }
                KIND_QUESTION -> require(row.ordinal >= 0) { "考试进度题目序号无效" }
                KIND_PROGRESS -> require(row.ordinal == 0) { "考试进度包含多余的作答分块" }
                else -> require(false) { "考试进度包含未知的分块类型" }
            }
        }
        val grouped = rows.groupBy { it.kind to it.ordinal }
        val metadata = JSONObject(assemble(grouped, KIND_METADATA, 0))
        require(metadata.getInt("version") == 1) { "不支持的考试进度格式" }
        val questionCount = metadata.getInt("questionCount")
        require(questionCount > 0 && questionCount <= rows.size) { "考试题数无效" }
        val questionOrdinals = grouped.keys
            .filter { (kind, _) -> kind == KIND_QUESTION }
            .map { (_, ordinal) -> ordinal }
        require(
            questionOrdinals.size == questionCount &&
                questionOrdinals.all { it in 0 until questionCount },
        ) { "考试进度题目分块不完整" }
        val configJson = metadata.getJSONObject("config")
        val config = ExamConfig(
            singleCount = configJson.getInt("singleCount"),
            multiCount = configJson.getInt("multiCount"),
            xPairCount = configJson.optInt("xPairCount", 0),
            judgeCount = configJson.getInt("judgeCount"),
            fillCount = configJson.getInt("fillCount"),
            essayCount = configJson.optInt("essayCount", 0),
            singlePoints = configJson.getDouble("singlePoints"),
            multiPoints = configJson.getDouble("multiPoints"),
            xPairPoints = configJson.optDouble("xPairPoints", 2.0),
            judgePoints = configJson.getDouble("judgePoints"),
            fillPoints = configJson.getDouble("fillPoints"),
            essayPoints = configJson.optDouble("essayPoints", 2.0),
            durationMinutes = configJson.getInt("durationMinutes"),
            passScore = configJson.getDouble("passScore"),
            shuffleOptions = configJson.getBoolean("shuffleOptions"),
            wrongFirst = configJson.getBoolean("wrongFirst"),
            unansweredFirst = configJson.getBoolean("unansweredFirst"),
            multiSelectRule = MultiSelectRule.valueOf(configJson.getString("multiSelectRule")),
            showAnswerAfterAnswer = configJson.getBoolean("showAnswerAfterAnswer"),
        )
        val questions = List(questionCount) { index ->
            val question = JSONObject(assemble(grouped, KIND_QUESTION, index))
            val optionArray = question.getJSONArray("options")
            val options = List(optionArray.length()) { optionIndex ->
                val option = optionArray.getJSONObject(optionIndex)
                QuestionOption(option.getString("label"), option.getString("text"))
            }
            val mapJson = question.getJSONObject("labelMap")
            val labelMap = buildMap {
                mapJson.keys().forEach { key -> put(key, mapJson.getString(key)) }
            }
            QuizQuestion(
                questionId = question.getLong("questionId"),
                bankId = question.getLong("bankId"),
                sourceNumber = question.getString("sourceNumber"),
                type = QuestionType.valueOf(question.getString("type")),
                origin = if (question.has("origin")) QuestionOrigin.valueOf(question.getString("origin")) else QuestionOrigin.IMPORTED,
                stem = question.getString("stem"),
                images = if (question.has("images")) JsonCodec.decodeImages(question.getJSONArray("images")) else emptyList(),
                options = options,
                correctAnswer = question.getString("correctAnswer"),
                acceptedAnswers = if (question.has("acceptedAnswers") && !question.isNull("acceptedAnswers")) {
                    JsonCodec.decodeAnswerAlternativesStrict(question.getJSONArray("acceptedAnswers"))
                } else {
                    emptyList()
                },
                explanation = question.getString("explanation"),
                tags = if (question.isNull("tags")) null else question.getString("tags"),
                points = question.getDouble("points"),
                labelMap = labelMap,
                groupId = if (question.has("groupId") && !question.isNull("groupId")) question.getLong("groupId") else null,
                groupOrder = question.optInt("groupOrder", 0),
                sharedStem = if (question.has("sharedStem") && !question.isNull("sharedStem")) question.getString("sharedStem") else null,
                groupType = if (question.has("groupType") && !question.isNull("groupType")) {
                    QuestionGroupType.entries.firstOrNull { it.name == question.getString("groupType") }
                } else null,
                sharedOptions = if (question.has("sharedOptions") && !question.isNull("sharedOptions")) {
                    JsonCodec.decodeOptionsStrict(question.getJSONArray("sharedOptions"))
                } else emptyList(),
            )
        }
        val progress = JSONObject(assemble(grouped, KIND_PROGRESS, 0))
        val currentIndex = progress.getInt("currentIndex")
        require(currentIndex in questions.indices) { "考试位置无效" }
        val answersJson = progress.getJSONObject("answers")
        val answers = buildMap {
            answersJson.keys().forEach { key -> put(key.toLong(), answersJson.getString(key)) }
        }
        val snapshot = ExamDraftSnapshot(
            draftId = entity.draftId,
            bankId = entity.bankId,
            bankName = metadata.getString("bankName"),
            config = config,
            questions = questions,
            answers = answers,
            committedIds = readIds(progress.getJSONArray("committedIds")),
            flaggedIds = readIds(progress.getJSONArray("flaggedIds")),
            bookmarkedIds = readIds(progress.getJSONArray("bookmarkedIds")),
            currentIndex = currentIndex,
            startedAt = metadata.getLong("startedAt"),
            revision = entity.revision,
            lockedAt = if (progress.isNull("lockedAt")) null else progress.getLong("lockedAt"),
            autoSubmitted = progress.optBoolean("autoSubmitted"),
        )
        validateSnapshot(snapshot)
        return snapshot
    }

    fun validateBackup(
        drafts: List<ExamDraftEntity>,
        chunks: List<ExamDraftChunkEntity>,
        bankIds: Set<Long>,
    ): List<ExamDraftSnapshot> {
        val draftIds = drafts.map { it.draftId }
        require(
            draftIds.size == draftIds.distinct().size &&
                drafts.map { it.bankId }.distinct().size == drafts.size &&
                drafts.all { it.draftId.isNotBlank() && it.bankId in bankIds && it.revision >= 0 },
        ) { "备份考试进度无效" }
        val chunksByDraft = chunks.groupBy { it.draftId }
        val expectedIds = draftIds.toSet()
        require(chunksByDraft.keys == expectedIds) { "备份考试进度归属不一致" }
        return drafts.map { draft ->
            decode(draft, chunksByDraft[draft.draftId].orEmpty())
        }
    }

    private fun validateSnapshot(snapshot: ExamDraftSnapshot) {
        require(snapshot.draftId.isNotBlank() && snapshot.bankId > 0 && snapshot.revision >= 0) {
            "考试进度无效"
        }
        require(snapshot.questions.isNotEmpty() && snapshot.currentIndex in snapshot.questions.indices) {
            "考试题目或位置无效"
        }
        require(snapshot.lockedAt == null || snapshot.lockedAt >= snapshot.startedAt) { "收卷时间无效" }
        val questionIds = snapshot.questions.map { it.questionId }
        require(
            questionIds.size == questionIds.distinct().size &&
                questionIds.all { it > 0 } &&
                snapshot.questions.all { it.bankId == snapshot.bankId },
        ) { "考试进度题目引用无效" }
        snapshot.questions.forEach { question ->
            require(question.images.size <= QuestionImageStore.MAX_IMAGES) { "考试进度题图无效" }
            question.images.forEach { image ->
                require(
                    QuestionImageStore.FILE_NAME.matches(image.fileName) &&
                        image.width in 1..QuestionImageStore.MAX_EDGE &&
                        image.height in 1..QuestionImageStore.MAX_EDGE,
                ) { "考试进度题图无效" }
            }
        }
        val validIds = questionIds.toSet()
        require(snapshot.answers.keys.all { it in validIds }) { "考试作答包含未知题目" }
        require(snapshot.committedIds.all { it in validIds }) { "考试提交状态包含未知题目" }
        require(snapshot.flaggedIds.all { it in validIds }) { "考试标记包含未知题目" }
        require(snapshot.bookmarkedIds.all { it in validIds }) { "考试收藏包含未知题目" }
    }

    private fun readIds(array: JSONArray): Set<Long> =
        (0 until array.length()).map { array.getLong(it) }.toSet()

    private fun chunks(id: String, kind: String, ordinal: Int, text: String): List<ExamDraftChunkEntity> =
        ChunkedText.split(text, CHUNK_SIZE) { part, content ->
            ExamDraftChunkEntity(id, kind, ordinal, part, content)
        }

    private fun assemble(
        rows: Map<Pair<String, Int>, List<ExamDraftChunkEntity>>,
        kind: String,
        ordinal: Int,
    ): String = ChunkedText.assemble(
        parts = rows[kind to ordinal].orEmpty(),
        partIndex = { it.part },
        content = { it.content },
        errorMessage = "考试进度不完整",
    )
}
