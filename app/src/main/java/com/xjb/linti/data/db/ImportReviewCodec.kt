package com.xjb.linti.data.db

import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import org.json.JSONArray
import org.json.JSONObject

data class ImportReviewSnapshot(
    val fileName: String,
    val method: ImportMethod,
    val kind: DocumentKind?,
    val drafts: List<DraftQuestion>,
    val warnings: List<String>,
    val failedCount: Int,
    val targetBankId: Long?,
    val newBankName: String,
    val isSplitFile: Boolean = false,
    val answerFileName: String = "",
    val splitProblems: Map<Int, SplitDraftProblem> = emptyMap(),
    val ocrSourceName: String? = null,
    val requiresValidAnswers: Boolean = false,
    val sourcePages: Map<Int, Int> = emptyMap(),
    val originalPreviewPath: String? = null,
    val originalPreviewPaths: List<String> = emptyList(),
    val pdfPreviewPath: String? = null,
    val targetChapterId: Long? = null,
    val isManualEntry: Boolean = false,
)

/** 校对草稿会话的 JSON 编解码，用于未入库前退出后的断点恢复与重复编辑。 */
object ImportReviewCodec {
    fun encode(snapshot: ImportReviewSnapshot): String {
        val root = JSONObject()
            .put("fileName", snapshot.fileName)
            .put("method", snapshot.method.storageValue)
            .put("kind", snapshot.kind?.storageValue ?: JSONObject.NULL)
            .put("failedCount", snapshot.failedCount)
            .put("targetBankId", snapshot.targetBankId ?: JSONObject.NULL)
            .put("targetChapterId", snapshot.targetChapterId ?: JSONObject.NULL)
            .put("newBankName", snapshot.newBankName)
            .put("isSplitFile", snapshot.isSplitFile)
            .put("answerFileName", snapshot.answerFileName)
            .put("ocrSourceName", snapshot.ocrSourceName ?: JSONObject.NULL)
            .put("requiresValidAnswers", snapshot.requiresValidAnswers)
            .put("originalPreviewPath", snapshot.originalPreviewPath ?: JSONObject.NULL)
            .put("originalPreviewPaths", JSONArray(snapshot.originalPreviewPaths))
            .put("pdfPreviewPath", snapshot.pdfPreviewPath ?: JSONObject.NULL)
            .put("isManualEntry", snapshot.isManualEntry)
            .put("warnings", JSONArray(snapshot.warnings))
            .put("drafts", JSONArray().apply { snapshot.drafts.forEach { put(encodeDraft(it)) } })
            .put("splitProblems", encodeSplitProblems(snapshot.splitProblems))
            .put("sourcePages", encodeIntMap(snapshot.sourcePages))
        return root.toString()
    }

    fun decode(json: String): ImportReviewSnapshot? = runCatching {
        val root = JSONObject(json)
        val draftsArray = root.optJSONArray("drafts") ?: return@runCatching null
        val drafts = buildList {
            for (i in 0 until draftsArray.length()) {
                val obj = draftsArray.optJSONObject(i) ?: continue
                runCatching { decodeDraft(obj) }.getOrNull()?.let(::add)
            }
        }
        val warningsArray = root.optJSONArray("warnings")
        val warnings = buildList {
            if (warningsArray != null) {
                for (i in 0 until warningsArray.length()) {
                    warningsArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val kindStorage = root.optString("kind", "").takeIf { it.isNotBlank() && !root.isNull("kind") }
        val targetBankId = if (root.isNull("targetBankId")) null else root.optLong("targetBankId").takeIf { it > 0 }
        val targetChapterId = if (root.isNull("targetChapterId")) null else root.optLong("targetChapterId").takeIf { it > 0 }
        val previewPathsArray = root.optJSONArray("originalPreviewPaths")
        val previewPaths = buildList {
            if (previewPathsArray != null) {
                for (i in 0 until previewPathsArray.length()) {
                    previewPathsArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val singlePreview = root.optString("originalPreviewPath", "").takeIf { it.isNotBlank() && !root.isNull("originalPreviewPath") }
        ImportReviewSnapshot(
            fileName = root.optString("fileName", ""),
            method = ImportMethod.fromStorage(root.optString("method")),
            kind = DocumentKind.fromStorage(kindStorage),
            drafts = drafts,
            warnings = warnings,
            failedCount = root.optInt("failedCount", 0).coerceAtLeast(0),
            targetBankId = targetBankId,
            targetChapterId = targetChapterId,
            newBankName = root.optString("newBankName", ""),
            isSplitFile = root.optBoolean("isSplitFile", false),
            answerFileName = root.optString("answerFileName", ""),
            splitProblems = decodeSplitProblems(root.optJSONObject("splitProblems")),
            ocrSourceName = root.optString("ocrSourceName", "").takeIf { it.isNotBlank() && !root.isNull("ocrSourceName") },
            requiresValidAnswers = root.optBoolean("requiresValidAnswers", false),
            sourcePages = decodeIntMap(root.optJSONObject("sourcePages")),
            originalPreviewPath = singlePreview ?: previewPaths.firstOrNull(),
            originalPreviewPaths = previewPaths.ifEmpty { listOfNotNull(singlePreview) },
            pdfPreviewPath = root.optString("pdfPreviewPath", "").takeIf { it.isNotBlank() && !root.isNull("pdfPreviewPath") },
            isManualEntry = root.optBoolean("isManualEntry", false),
        )
    }.getOrNull()

    /**
     * 解析校对草稿引用的全部题图文件名。
     * 不吞异常：若草稿 JSON 损坏必须向上抛出，以便 cleanImages() 中止本轮清理，避免误删暂存图片。
     */
    fun extractImageFileNames(json: String): List<String> {
        val root = JSONObject(json)
        if (!root.has("drafts") || root.isNull("drafts")) return emptyList()
        val draftsArray = root.getJSONArray("drafts")
        return buildList {
            for (i in 0 until draftsArray.length()) {
                val obj = draftsArray.getJSONObject(i)
                if (!obj.has("images") || obj.isNull("images")) continue
                val imagesArray = obj.getJSONArray("images")
                for (j in 0 until imagesArray.length()) {
                    val fileName = imagesArray.getJSONObject(j).optString("fileName").orEmpty()
                    if (fileName.isNotBlank()) add(fileName)
                }
            }
        }
    }

    private fun encodeDraft(draft: DraftQuestion): JSONObject = JSONObject()
        .put("sourceNumber", draft.sourceNumber)
        .put("type", draft.type.name)
        .put("explicitType", draft.explicitType?.name ?: JSONObject.NULL)
        .put("stem", draft.stem)
        .put("options", JSONArray(JsonCodec.encodeOptions(draft.options)))
        .put("answer", draft.answer)
        .put("explanation", draft.explanation)
        .put("tags", draft.tags ?: JSONObject.NULL)
        .put("knowledgePoint", draft.knowledgePoint ?: JSONObject.NULL)
        .put("confidence", draft.confidence)
        .put("needsReview", draft.needsReview)
        .put("reviewReasons", JSONArray(draft.reviewReasons))
        .put("sourceFileName", draft.sourceFileName)
        .put("rawSnippet", draft.rawSnippet ?: JSONObject.NULL)
        .put("acceptedAnswers", JSONArray(JsonCodec.encodeAnswerAlternatives(draft.acceptedAnswers)))
        .put("images", JsonCodec.encodeImages(draft.images))
        .put("draftGroupKey", draft.draftGroupKey ?: JSONObject.NULL)
        .put("groupType", draft.groupType?.name ?: JSONObject.NULL)
        .put("sharedStem", draft.sharedStem ?: JSONObject.NULL)
        .put("sharedOptions", JSONArray(JsonCodec.encodeOptions(draft.sharedOptions)))
        .put("groupOrder", draft.groupOrder)

    private fun decodeDraft(obj: JSONObject): DraftQuestion {
        val explicitTypeStr = obj.optString("explicitType", "").takeIf { it.isNotBlank() && !obj.isNull("explicitType") }
        val groupTypeStr = obj.optString("groupType", "").takeIf { it.isNotBlank() && !obj.isNull("groupType") }
        val reasonsArray = obj.optJSONArray("reviewReasons")
        val reasons = buildList {
            if (reasonsArray != null) {
                for (i in 0 until reasonsArray.length()) {
                    reasonsArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val acceptedJson = obj.optJSONArray("acceptedAnswers")?.toString() ?: "[]"
        val images = decodeImagesLenient(obj.optJSONArray("images"))
        return DraftQuestion(
            sourceNumber = obj.optString("sourceNumber", ""),
            type = QuestionType.entries.firstOrNull { it.name == obj.optString("type") } ?: QuestionType.SINGLE,
            explicitType = explicitTypeStr?.let { name -> QuestionType.entries.firstOrNull { it.name == name } },
            stem = obj.optString("stem", ""),
            options = decodeOptionsRaw(obj.optJSONArray("options")),
            answer = obj.optString("answer", ""),
            explanation = obj.optString("explanation", ""),
            tags = obj.optString("tags", "").takeIf { it.isNotBlank() && !obj.isNull("tags") },
            knowledgePoint = obj.optString("knowledgePoint", "").takeIf { it.isNotBlank() && !obj.isNull("knowledgePoint") },
            confidence = obj.optDouble("confidence", 1.0).takeIf { it.isFinite() } ?: 1.0,
            needsReview = obj.optBoolean("needsReview", false),
            reviewReasons = reasons,
            sourceFileName = obj.optString("sourceFileName", ""),
            rawSnippet = obj.optString("rawSnippet", "").takeIf { it.isNotBlank() && !obj.isNull("rawSnippet") },
            acceptedAnswers = JsonCodec.decodeAnswerAlternatives(acceptedJson),
            images = images,
            draftGroupKey = obj.optString("draftGroupKey", "").takeIf { it.isNotBlank() && !obj.isNull("draftGroupKey") },
            groupType = groupTypeStr?.let { name -> QuestionGroupType.entries.firstOrNull { it.name == name } },
            sharedStem = obj.optString("sharedStem", "").takeIf { it.isNotBlank() && !obj.isNull("sharedStem") },
            sharedOptions = decodeOptionsRaw(obj.optJSONArray("sharedOptions")),
            groupOrder = obj.optInt("groupOrder", 0).coerceAtLeast(0),
        )
    }

    private fun decodeImagesLenient(array: JSONArray?): List<com.xjb.linti.domain.QuestionImage> {
        if (array == null) return emptyList()
        val maxImages = com.xjb.linti.data.images.QuestionImageStore.MAX_IMAGES
        val maxEdge = com.xjb.linti.data.images.QuestionImageStore.MAX_EDGE
        val pattern = com.xjb.linti.data.images.QuestionImageStore.FILE_NAME
        return buildList {
            for (i in 0 until minOf(array.length(), maxImages)) {
                val item = array.optJSONObject(i) ?: continue
                val fileName = item.optString("fileName", "")
                val width = item.optInt("width", -1)
                val height = item.optInt("height", -1)
                if (pattern.matches(fileName) && width in 1..maxEdge && height in 1..maxEdge) {
                    add(com.xjb.linti.domain.QuestionImage(fileName, width, height))
                }
            }
        }
    }

    // 保留空文本选项（手动或半成品编辑中可能出现未填完的选项）
    private fun decodeOptionsRaw(array: JSONArray?): List<QuestionOption> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(QuestionOption(item.optString("label"), item.optString("text")))
            }
        }
    }

    private fun encodeSplitProblems(map: Map<Int, SplitDraftProblem>): JSONObject = JSONObject().apply {
        map.forEach { (index, problem) ->
            val obj = when (problem) {
                is SplitDraftProblem.Conflict -> JSONObject()
                    .put("kind", "CONFLICT")
                    .put("inlineAnswer", problem.inlineAnswer)
                    .put("externalAnswer", problem.externalAnswer)
                is SplitDraftProblem.DuplicateQuestionNumber -> JSONObject()
                    .put("kind", "DUP_Q")
                    .put("number", problem.number)
                is SplitDraftProblem.DuplicateAnswerNumber -> JSONObject()
                    .put("kind", "DUP_A")
                    .put("number", problem.number)
                    .put("values", JSONArray(problem.values))
                is SplitDraftProblem.InvalidExternal -> JSONObject()
                    .put("kind", "INVALID_EXT")
                    .put("externalAnswer", problem.externalAnswer)
                    .put("reason", problem.reason)
            }
            put(index.toString(), obj)
        }
    }

    private fun decodeSplitProblems(obj: JSONObject?): Map<Int, SplitDraftProblem> {
        if (obj == null) return emptyMap()
        return buildMap {
            obj.keys().forEach { key ->
                val index = key.toIntOrNull() ?: return@forEach
                val item = obj.optJSONObject(key) ?: return@forEach
                val problem = when (item.optString("kind")) {
                    "CONFLICT" -> SplitDraftProblem.Conflict(
                        inlineAnswer = item.optString("inlineAnswer"),
                        externalAnswer = item.optString("externalAnswer"),
                    )
                    "DUP_Q" -> SplitDraftProblem.DuplicateQuestionNumber(item.optInt("number"))
                    "DUP_A" -> {
                        val arr = item.optJSONArray("values")
                        val values = buildList {
                            if (arr != null) {
                                for (i in 0 until arr.length()) add(arr.optString(i))
                            }
                        }
                        SplitDraftProblem.DuplicateAnswerNumber(item.optInt("number"), values)
                    }
                    "INVALID_EXT" -> SplitDraftProblem.InvalidExternal(
                        externalAnswer = item.optString("externalAnswer"),
                        reason = item.optString("reason"),
                    )
                    else -> null
                }
                if (problem != null) put(index, problem)
            }
        }
    }

    private fun encodeIntMap(map: Map<Int, Int>): JSONObject = JSONObject().apply {
        map.forEach { (k, v) -> put(k.toString(), v) }
    }

    private fun decodeIntMap(obj: JSONObject?): Map<Int, Int> {
        if (obj == null) return emptyMap()
        return buildMap {
            obj.keys().forEach { key ->
                val k = key.toIntOrNull() ?: return@forEach
                put(k, obj.optInt(key))
            }
        }
    }
}
