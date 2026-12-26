package com.xjb.linti.data.db

import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.AiParseFailure
import com.xjb.linti.data.import.AiParseFailureKind
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.aigeneration.StrictJson
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import org.json.JSONArray
import org.json.JSONException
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
    val aiFailures: List<AiParseFailure> = emptyList(),
    val aiTruncated: Boolean = false,
)

class ImportReviewFormatException(
    val category: String,
    cause: Throwable? = null,
) : Exception(category, cause)

sealed interface ImportReviewDraftLookup {
    data class Available(val snapshot: ImportReviewSnapshot) : ImportReviewDraftLookup
    data object Missing : ImportReviewDraftLookup
    data class Corrupt(val category: String) : ImportReviewDraftLookup
}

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
            .put("aiTruncated", snapshot.aiTruncated)
            .put("aiFailures", JSONArray().apply {
                snapshot.aiFailures.forEach { failure ->
                    put(
                        JSONObject()
                            .put("kind", failure.kind.name)
                            .put("batchNumber", failure.batchNumber ?: JSONObject.NULL)
                            .put("itemNumber", failure.itemNumber ?: JSONObject.NULL)
                            .put("pageNumber", failure.pageNumber ?: JSONObject.NULL)
                            .put("reason", failure.reason),
                    )
                }
            })
            .put("drafts", JSONArray().apply { snapshot.drafts.forEach { put(encodeDraft(it)) } })
            .put("splitProblems", encodeSplitProblems(snapshot.splitProblems))
            .put("sourcePages", encodeIntMap(snapshot.sourcePages))
        return root.toString()
    }

    fun decode(json: String): ImportReviewSnapshot? =
        runCatching { decodeSnapshot(json, strict = true) }
            .recoverCatching { decodeSnapshot(json, strict = false) }
            .getOrNull()

    fun decodeStrict(json: String): ImportReviewSnapshot = decodeSnapshot(json, strict = true)

    private fun decodeSnapshot(json: String, strict: Boolean): ImportReviewSnapshot {
        val root = if (strict) {
            try {
                StrictJson.check(json)
            } catch (error: IllegalArgumentException) {
                throw ImportReviewFormatException("不是有效的标准 JSON", error)
            }
            try {
                JSONObject(json)
            } catch (error: JSONException) {
                throw ImportReviewFormatException("草稿根节点不是对象", error)
            }.also(::validateRootShape)
        } else {
            JSONObject(json)
        }
        val draftsValue = root.opt("drafts")
        if (draftsValue !is JSONArray) {
            throw ImportReviewFormatException("缺少题目列表")
        }
        val drafts = buildList {
            for (i in 0 until draftsValue.length()) {
                if (strict) {
                    val obj = draftsValue.opt(i) as? JSONObject
                        ?: throw ImportReviewFormatException("第 ${i + 1} 道草稿不是对象")
                    validateDraftShape(obj, i)
                    try {
                        add(decodeDraft(obj))
                    } catch (error: JSONException) {
                        throw ImportReviewFormatException("第 ${i + 1} 道草稿内容无效", error)
                    }
                } else {
                    val obj = draftsValue.opt(i) as? JSONObject ?: continue
                    runCatching { decodeDraft(obj) }.getOrNull()?.let(::add)
                }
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
        val aiFailuresArray = root.optJSONArray("aiFailures")
        val aiFailures = buildList {
            if (aiFailuresArray != null) {
                for (i in 0 until aiFailuresArray.length()) {
                    val item = aiFailuresArray.optJSONObject(i) ?: continue
                    val kind = AiParseFailureKind.entries.firstOrNull { it.name == item.optString("kind") } ?: continue
                    add(
                        AiParseFailure(
                            kind = kind,
                            batchNumber = item.optNullablePositiveInt("batchNumber"),
                            itemNumber = item.optNullablePositiveInt("itemNumber"),
                            pageNumber = item.optNullablePositiveInt("pageNumber"),
                            reason = item.optString("reason", ""),
                        ),
                    )
                }
            }
        }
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
        return ImportReviewSnapshot(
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
            aiFailures = aiFailures,
            aiTruncated = root.optBoolean("aiTruncated", false),
        )
    }

    private fun validateRootShape(root: JSONObject) {
        val path = "草稿"
        root.checkStringFieldIfPresent("fileName", path)
        root.checkStringFieldIfPresent("method", path)
        root.checkStringFieldIfPresent("kind", path)
        root.checkNonNegativeIntFieldIfPresent("failedCount", path)
        root.checkPositiveIntFieldIfPresent("targetBankId", path)
        root.checkPositiveIntFieldIfPresent("targetChapterId", path)
        root.checkStringFieldIfPresent("newBankName", path)
        root.checkBooleanFieldIfPresent("isSplitFile", path)
        root.checkStringFieldIfPresent("answerFileName", path)
        root.checkStringFieldIfPresent("ocrSourceName", path)
        root.checkBooleanFieldIfPresent("requiresValidAnswers", path)
        root.checkStringFieldIfPresent("originalPreviewPath", path)
        root.checkArrayFieldIfPresent("originalPreviewPaths", path) { value, itemPath ->
            requireJsonString(value, itemPath)
        }
        root.checkStringFieldIfPresent("pdfPreviewPath", path)
        root.checkBooleanFieldIfPresent("isManualEntry", path)
        root.checkArrayFieldIfPresent("warnings", path) { value, itemPath ->
            requireJsonString(value, itemPath)
        }
        root.checkBooleanFieldIfPresent("aiTruncated", path)
        root.checkArrayFieldIfPresent("aiFailures", path) { value, itemPath ->
            val item = value as? JSONObject ?: invalidDraftFormat("$itemPath 不是对象")
            val kind = item.opt("kind") as? String
            if (kind == null || AiParseFailureKind.entries.none { it.name == kind }) {
                invalidDraftFormat("$itemPath.kind 无效")
            }
            item.checkPositiveIntFieldIfPresent("batchNumber", itemPath)
            item.checkPositiveIntFieldIfPresent("itemNumber", itemPath)
            item.checkPositiveIntFieldIfPresent("pageNumber", itemPath)
            item.checkStringFieldIfPresent("reason", itemPath)
        }
        root.checkObjectFieldIfPresent("splitProblems", path) { problems, problemsPath ->
            problems.keys().forEach { key ->
                if (key.toIntOrNull()?.takeIf { it >= 0 } == null) {
                    invalidDraftFormat("$problemsPath 包含无效题目序号")
                }
                val item = problems.opt(key) as? JSONObject
                    ?: invalidDraftFormat("$problemsPath.$key 不是对象")
                val itemPath = "$problemsPath.$key"
                val kind = (item.opt("kind") as? String)?.takeIf {
                    it in setOf("CONFLICT", "DUP_Q", "DUP_A", "INVALID_EXT")
                } ?: invalidDraftFormat("$itemPath.kind 无效")
                when (kind) {
                    "CONFLICT" -> {
                        item.checkStringFieldIfPresent("inlineAnswer", itemPath)
                        item.checkStringFieldIfPresent("externalAnswer", itemPath)
                    }
                    "DUP_Q" -> item.checkPositiveIntFieldIfPresent("number", itemPath)
                    "DUP_A" -> {
                        item.checkPositiveIntFieldIfPresent("number", itemPath)
                        item.checkArrayFieldIfPresent("values", itemPath) { value, valuePath ->
                            requireJsonString(value, valuePath)
                        }
                    }
                    "INVALID_EXT" -> {
                        item.checkStringFieldIfPresent("externalAnswer", itemPath)
                        item.checkStringFieldIfPresent("reason", itemPath)
                    }
                    else -> invalidDraftFormat("$itemPath.kind 无效")
                }
            }
        }
        root.checkObjectFieldIfPresent("sourcePages", path) { pages, pagesPath ->
            pages.keys().forEach { key ->
                if (key.toIntOrNull()?.takeIf { it >= 0 } == null) {
                    invalidDraftFormat("$pagesPath 包含无效题目序号")
                }
                val value = pages.opt(key)
                if (!isPositiveIntJsonNumber(value)) {
                    invalidDraftFormat("$pagesPath.$key 不是正整数")
                }
            }
        }
    }

    private fun validateDraftShape(draft: JSONObject, index: Int) {
        val path = "第 ${index + 1} 道草稿"
        draft.checkStringFieldIfPresent("sourceNumber", path)
        draft.checkEnumFieldIfPresent(
            "type",
            path,
            QuestionType.entries.mapTo(mutableSetOf()) { it.name },
        )
        draft.checkEnumFieldIfPresent(
            "explicitType",
            path,
            QuestionType.entries.mapTo(mutableSetOf()) { it.name },
            allowBlank = true,
        )
        draft.checkStringFieldIfPresent("stem", path)
        validateOptionsShape(draft, "options", path)
        draft.checkStringFieldIfPresent("answer", path)
        draft.checkStringFieldIfPresent("explanation", path)
        draft.checkStringFieldIfPresent("tags", path)
        draft.checkStringFieldIfPresent("knowledgePoint", path)
        draft.checkFiniteNumberFieldIfPresent("confidence", path)
        draft.checkBooleanFieldIfPresent("needsReview", path)
        draft.checkArrayFieldIfPresent("reviewReasons", path) { value, itemPath ->
            requireJsonString(value, itemPath)
        }
        draft.checkStringFieldIfPresent("sourceFileName", path)
        draft.checkStringFieldIfPresent("rawSnippet", path)
        draft.checkArrayFieldIfPresent("acceptedAnswers", path) { value, itemPath ->
            val alternatives = value as? JSONArray
                ?: invalidDraftFormat("$itemPath 不是数组")
            for (answerIndex in 0 until alternatives.length()) {
                val answers = alternatives.opt(answerIndex) as? JSONArray
                    ?: invalidDraftFormat("$itemPath[$answerIndex] 不是数组")
                for (valueIndex in 0 until answers.length()) {
                    requireJsonString(answers.opt(valueIndex), "$itemPath[$answerIndex][$valueIndex]")
                }
            }
        }
        if (draft.has("images") && !draft.isNull("images")) {
            val images = draft.opt("images") as? JSONArray
                ?: invalidDraftFormat("$path.images 不是数组")
            if (images.length() > QuestionImageStore.MAX_IMAGES) {
                invalidDraftFormat("$path.images 数量超过上限")
            }
            for (imageIndex in 0 until images.length()) {
                val image = images.opt(imageIndex) as? JSONObject
                    ?: invalidDraftFormat("$path.images[$imageIndex] 不是对象")
                val fileName = image.opt("fileName") as? String
                    ?: invalidDraftFormat("$path.images[$imageIndex].fileName 不是字符串")
                if (!QuestionImageStore.FILE_NAME.matches(fileName)) {
                    invalidDraftFormat("$path.images[$imageIndex].fileName 无效")
                }
                val width = integralValue(image.opt("width"))
                val height = integralValue(image.opt("height"))
                if (width == null || width !in 1..QuestionImageStore.MAX_EDGE.toLong() ||
                    height == null || height !in 1..QuestionImageStore.MAX_EDGE.toLong()
                ) {
                    invalidDraftFormat("$path.images[$imageIndex] 尺寸无效")
                }
            }
        }
        draft.checkStringFieldIfPresent("draftGroupKey", path)
        draft.checkEnumFieldIfPresent(
            "groupType",
            path,
            QuestionGroupType.entries.mapTo(mutableSetOf()) { it.name },
            allowBlank = true,
        )
        draft.checkStringFieldIfPresent("sharedStem", path)
        validateOptionsShape(draft, "sharedOptions", path)
        draft.checkNonNegativeIntFieldIfPresent("groupOrder", path)
    }

    private fun validateOptionsShape(owner: JSONObject, key: String, path: String) {
        owner.checkArrayFieldIfPresent(key, path) { value, itemPath ->
            val option = value as? JSONObject ?: invalidDraftFormat("$itemPath 不是对象")
            option.checkStringFieldIfPresent("label", itemPath)
            option.checkStringFieldIfPresent("text", itemPath)
        }
    }

    private fun JSONObject.checkStringFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        if (opt(key) !is String) invalidDraftFormat("$path.$key 不是字符串")
    }

    private fun JSONObject.checkBooleanFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        if (opt(key) !is Boolean) invalidDraftFormat("$path.$key 不是布尔值")
    }

    private fun JSONObject.checkIntegralFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        if (!isIntegralJsonNumber(opt(key))) invalidDraftFormat("$path.$key 不是整数")
    }

    private fun JSONObject.checkNonNegativeIntFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        val value = integralValue(opt(key))
        if (value == null || value !in 0..Int.MAX_VALUE.toLong()) {
            invalidDraftFormat("$path.$key 不是非负整数")
        }
    }

    private fun JSONObject.checkPositiveIntFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        if (!isPositiveIntJsonNumber(opt(key))) invalidDraftFormat("$path.$key 不是正整数")
    }

    private fun JSONObject.checkFiniteNumberFieldIfPresent(key: String, path: String) {
        if (!has(key) || isNull(key)) return
        val value = opt(key) as? Number ?: invalidDraftFormat("$path.$key 不是数字")
        if (!value.toDouble().isFinite()) invalidDraftFormat("$path.$key 不是有限数字")
    }

    private fun JSONObject.checkEnumFieldIfPresent(
        key: String,
        path: String,
        allowed: Set<String>,
        allowBlank: Boolean = false,
    ) {
        if (!has(key) || isNull(key)) return
        val value = opt(key)
        if (value !is String || (!allowBlank && value.isBlank()) || (value.isNotBlank() && value !in allowed)) {
            invalidDraftFormat("$path.$key 无效")
        }
    }

    private fun JSONObject.checkArrayFieldIfPresent(
        key: String,
        path: String,
        validateItem: (Any?, String) -> Unit,
    ) {
        if (!has(key) || isNull(key)) return
        val array = opt(key) as? JSONArray ?: invalidDraftFormat("$path.$key 不是数组")
        for (index in 0 until array.length()) validateItem(array.opt(index), "$path.$key[$index]")
    }

    private fun JSONObject.checkObjectFieldIfPresent(
        key: String,
        path: String,
        validate: (JSONObject, String) -> Unit,
    ) {
        if (!has(key) || isNull(key)) return
        val value = opt(key) as? JSONObject ?: invalidDraftFormat("$path.$key 不是对象")
        validate(value, "$path.$key")
    }

    private fun requireJsonString(value: Any?, path: String) {
        if (value !is String) invalidDraftFormat("$path 不是字符串")
    }

    private fun isIntegralJsonNumber(value: Any?): Boolean = integralValue(value) != null

    private fun isPositiveIntJsonNumber(value: Any?): Boolean =
        integralValue(value)?.let { it in 1..Int.MAX_VALUE.toLong() } == true

    private fun integralValue(value: Any?): Long? = when (value) {
        is Byte -> value.toLong()
        is Short -> value.toLong()
        is Int -> value.toLong()
        is Long -> value
        is java.math.BigInteger -> value.toString().toLongOrNull()
        else -> null
    }

    private fun invalidDraftFormat(message: String): Nothing =
        throw ImportReviewFormatException(message)

    private fun JSONObject.optNullablePositiveInt(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return optInt(key).takeIf { it > 0 }
    }

    /**
     * 解析校对草稿引用的全部题图文件名。
     * 不吞异常：若草稿 JSON 损坏必须向上抛出，以便 cleanImages() 中止本轮清理，避免误删暂存图片。
     */
    fun extractImageFileNames(json: String): List<String> {
        StrictJson.check(json)
        val root = JSONObject(json)
        if (!root.has("drafts") || root.isNull("drafts")) return emptyList()
        val draftsArray = root.optJSONArray("drafts")
            ?: throw IllegalArgumentException("校对草稿题目列表格式无效")
        return buildList {
            for (i in 0 until draftsArray.length()) {
                val obj = draftsArray.optJSONObject(i)
                    ?: throw IllegalArgumentException("校对草稿第 ${i + 1} 项不是对象")
                if (!obj.has("images") || obj.isNull("images")) continue
                val imagesArray = obj.optJSONArray("images")
                    ?: throw IllegalArgumentException("校对草稿第 ${i + 1} 项图片列表格式无效")
                for (j in 0 until imagesArray.length()) {
                    val image = imagesArray.optJSONObject(j)
                        ?: throw IllegalArgumentException("校对草稿第 ${i + 1} 项第 ${j + 1} 张图片不是对象")
                    val fileName = image.opt("fileName")
                    if (fileName !is String || !QuestionImageStore.FILE_NAME.matches(fileName)) {
                        throw IllegalArgumentException("校对草稿第 ${i + 1} 项第 ${j + 1} 张图片文件名无效")
                    }
                    add(fileName)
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
