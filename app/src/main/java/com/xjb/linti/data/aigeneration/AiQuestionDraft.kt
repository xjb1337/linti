package com.xjb.linti.data.aigeneration

import com.xjb.linti.data.db.AiQuestionDraftEntity
import com.xjb.linti.data.db.JsonCodec
import com.xjb.linti.data.import.SplitFileMatcher
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** 原始字段保留空值和无效值；只有用户修正后才能通过。 */
data class AiDraftFields(
    val type: String = "",
    val stem: String = "",
    val options: List<QuestionOption> = emptyList(),
    val answer: String = "",
    val explanation: String = "",
    val invalidOptions: Boolean = false,
    val expectedType: String = "",
    val sourceExcerpt: String = "",
    val materialText: String = "",
    val acceptedAnswers: List<List<String>> = emptyList(),
    val material: Boolean = false,
    val generationProblem: String = "",
    val draftGroupKey: String? = null,
    val groupType: String? = null,
    val sharedStem: String? = null,
    val sharedOptions: List<QuestionOption> = emptyList(),
    val groupOrder: Int = 0,
)

val AiDraftFields.isSharedOptions: Boolean
    get() = groupType == QuestionGroupType.SHARED_OPTIONS.name

data class AiQuestionDraft(val id: Long, val bankId: Long, val fields: AiDraftFields, val problems: List<String>, val createdAt: Long)

sealed interface AiDraftGroupReference {
    data object Unrelated : AiDraftGroupReference
    data object Unknown : AiDraftGroupReference
    data class SharedOptions(val key: String) : AiDraftGroupReference
}

data class AiQuestionDraftIssue(
    val id: Long,
    val category: String,
    val groupReference: AiDraftGroupReference = AiDraftGroupReference.Unknown,
    val bankId: Long = 0L,
)

data class AiQuestionDraftSnapshot(
    val drafts: List<AiQuestionDraft>,
    val invalid: List<AiQuestionDraftIssue>,
)

class AiDraftDecodeException(
    val category: String,
    cause: Throwable? = null,
) : IllegalArgumentException(category, cause)

object AiDraftValidator {
    fun validate(draft: AiDraftFields): List<String> = buildList {
        val type = QuestionType.entries.firstOrNull { it.name == draft.type }
        if (type == null) add("题型无效")
        if (draft.expectedType.isNotBlank() && draft.type != draft.expectedType) add("题型与所选题型不一致")
        if (draft.invalidOptions) add("选项格式无效")
        if (draft.generationProblem.isNotBlank()) add(draft.generationProblem)
        if (draft.material && (draft.sourceExcerpt.isBlank() || !draft.materialText.contains(draft.sourceExcerpt))) add("出处片段不在材料中")
        if (draft.stem.isBlank()) add("题干为空")
        if (draft.explanation.isBlank()) add("待补解析")
        if (type == QuestionType.SINGLE || type == QuestionType.MULTI) {
            val useSharedOptions = draft.isSharedOptions
            val candidateOptions = if (useSharedOptions) draft.sharedOptions else draft.options
            val optionPrefix = if (useSharedOptions) "共用选项" else "选项"
            if (candidateOptions.size !in 2..8) add("${optionPrefix}数量须为 2–8 个")
            val labels = candidateOptions.map { it.label.trim().uppercase() }
            if (labels.any { it.length != 1 || it[0] !in 'A'..'H' }) add("${optionPrefix}标签须为 A–H")
            if (labels.distinct().size != labels.size) add("${optionPrefix}标签重复")
            if (candidateOptions.any { it.text.isBlank() }) add("${optionPrefix}内容为空")
            val answer = draft.answer.trim().uppercase()
            val letters = SplitFileMatcher.strictLetters(answer)
            if (answer.isBlank()) add("待补答案")
            else if (letters == null || letters.isEmpty()) add("答案格式无效")
            else {
                // 重复答案不能通过 distinct 归一化掩盖。
                val rawLetters = java.text.Normalizer.normalize(answer, java.text.Normalizer.Form.NFKC).filter { it in 'A'..'H' }
                if (rawLetters.length != rawLetters.toSet().size) add("答案选项重复")
                if (type == QuestionType.SINGLE && letters.length != 1) add("单选题须有一个答案")
                if (type == QuestionType.MULTI && letters.length < 2) add("多选题须至少有两个答案")
                if (letters.any { it.toString() !in labels }) add(if (useSharedOptions) "答案不在共用选项中" else "答案不在选项中")
            }
        } else if (type == QuestionType.JUDGE) {
            if (draft.options.isNotEmpty()) add("判断题不能有选项")
            if (draft.answer.isBlank()) add("待补答案")
            else if (SplitFileMatcher.strictJudge(draft.answer) == null) add("判断题答案无效")
        } else if (type == QuestionType.FILL) {
            if (draft.options.isNotEmpty()) add("填空题不能有选项")
            val blanks = Regex("_{2,}|＿{2,}|（\\s*）|\\(\\s*\\)").findAll(draft.stem).count()
            if (blanks == 0 || blanks != draft.acceptedAnswers.size) add("空数与答案数不一致")
            if (draft.acceptedAnswers.any { it.isEmpty() || it.any(String::isBlank) }) add("待补填空答案")
        } else if (type == QuestionType.ESSAY) {
            if (draft.options.isNotEmpty()) add("问答题不能有选项")
            if (draft.answer.isBlank()) add("待补参考答案")
        } else if (draft.answer.isBlank()) add("待补答案")
    }.distinct()
}

object AiDraftCodec {
    fun groupReference(payload: String): AiDraftGroupReference {
        try {
            StrictJson.check(payload)
        } catch (_: IllegalArgumentException) {
            return AiDraftGroupReference.Unknown
        }
        val value = try {
            JSONObject(payload)
        } catch (_: JSONException) {
            return AiDraftGroupReference.Unknown
        }
        if (!value.has("groupType") || value.isNull("groupType")) return AiDraftGroupReference.Unrelated
        val rawGroupType = value.opt("groupType") as? String ?: return AiDraftGroupReference.Unknown
        if (rawGroupType.trim().uppercase() != QuestionGroupType.SHARED_OPTIONS.name) {
            return AiDraftGroupReference.Unrelated
        }
        if (!value.has("draftGroupKey") || value.isNull("draftGroupKey")) return AiDraftGroupReference.Unrelated
        val rawGroupKey = value.opt("draftGroupKey") as? String ?: return AiDraftGroupReference.Unknown
        val groupKey = rawGroupKey.trim()
        return if (groupKey.isEmpty()) {
            AiDraftGroupReference.Unrelated
        } else {
            AiDraftGroupReference.SharedOptions(groupKey)
        }
    }

    private fun encodeOptionsArray(options: List<QuestionOption>): JSONArray = JSONArray().apply {
        options.forEach { put(JSONObject().put("label", it.label).put("text", it.text)) }
    }

    private fun decodeOptionsArray(array: JSONArray?): List<QuestionOption> =
        if (array == null) {
            emptyList()
        } else {
            (0 until array.length()).map { index ->
                val option = array.optJSONObject(index)
                QuestionOption(option?.opt("label") as? String ?: "", option?.opt("text") as? String ?: "")
            }
        }

    fun encode(fields: AiDraftFields): String = JSONObject()
        .put("type", fields.type).put("stem", fields.stem)
        .put("options", encodeOptionsArray(fields.options))
        .put("answer", fields.answer).put("explanation", fields.explanation)
        .put("_invalidOptions", fields.invalidOptions).put("_expectedType", fields.expectedType)
        .put("sourceExcerpt", fields.sourceExcerpt).put("_materialText", fields.materialText)
        .put("acceptedAnswers", JSONArray(JsonCodec.encodeAnswerAlternatives(fields.acceptedAnswers)))
        .put("_material", fields.material).put("_generationProblem", fields.generationProblem)
        .apply {
            if (fields.draftGroupKey != null) put("draftGroupKey", fields.draftGroupKey)
            if (fields.groupType != null) put("groupType", fields.groupType)
            if (fields.sharedStem != null) put("sharedStem", fields.sharedStem)
            if (fields.sharedOptions.isNotEmpty()) put("sharedOptions", encodeOptionsArray(fields.sharedOptions))
            if (fields.groupOrder != 0) put("groupOrder", fields.groupOrder)
        }
        .toString()

    fun decode(payload: String): AiDraftFields {
        val value = JSONObject(payload)
        val groupType = (value.opt("groupType") as? String)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val isSharedOptions = groupType == QuestionGroupType.SHARED_OPTIONS.name
        val options = value.optJSONArray("options")
        val sharedOptionsArray = value.optJSONArray("sharedOptions")
        val optionsMissingOrNull = !value.has("options") || value.isNull("options")
        val invalidOptionsFlag = if (isSharedOptions) {
            val badRegularOptions = !optionsMissingOrNull && options == null
            val badSharedOptions = sharedOptionsArray == null
            badRegularOptions || badSharedOptions || value.optBoolean("_invalidOptions", false)
        } else {
            options == null || value.optBoolean("_invalidOptions", false)
        }
        val groupOrder = when (val raw = value.opt("groupOrder")) {
            is Int -> raw
            is Long -> raw.toInt()
            else -> 0
        }
        return AiDraftFields(
            type = value.opt("type") as? String ?: "",
            stem = value.opt("stem") as? String ?: "",
            options = decodeOptionsArray(options),
            answer = value.opt("answer") as? String ?: "",
            explanation = value.opt("explanation") as? String ?: "",
            invalidOptions = invalidOptionsFlag,
            expectedType = value.opt("_expectedType") as? String ?: "",
            sourceExcerpt = value.opt("sourceExcerpt") as? String ?: "",
            materialText = value.opt("_materialText") as? String ?: "",
            acceptedAnswers = JsonCodec.decodeAnswerAlternatives(value.optJSONArray("acceptedAnswers")?.toString()),
            material = value.optBoolean("_material", false),
            generationProblem = value.opt("_generationProblem") as? String ?: "",
            draftGroupKey = (value.opt("draftGroupKey") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            groupType = groupType,
            sharedStem = (value.opt("sharedStem") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            sharedOptions = decodeOptionsArray(sharedOptionsArray),
            groupOrder = groupOrder,
        )
    }

    fun decodeStored(payload: String, problemsJson: String): AiDraftFields {
        try {
            StrictJson.check(payload)
        } catch (error: IllegalArgumentException) {
            throw AiDraftDecodeException("内容不是有效 JSON", error)
        }
        val value = try {
            JSONObject(payload)
        } catch (error: JSONException) {
            throw AiDraftDecodeException("内容不是 JSON 对象", error)
        }
        validateStoredShape(value)
        try {
            StrictJson.check(problemsJson)
            val problems = JSONArray(problemsJson)
            require((0 until problems.length()).all { problems.opt(it) is String })
        } catch (error: IllegalArgumentException) {
            throw AiDraftDecodeException("问题列表格式无效", error)
        } catch (error: JSONException) {
            throw AiDraftDecodeException("问题列表格式无效", error)
        }
        return try {
            decode(payload)
        } catch (error: RuntimeException) {
            throw AiDraftDecodeException("内容无法解析", error)
        }
    }

    private fun validateStoredShape(value: JSONObject) {
        fun invalid(name: String): Nothing = throw AiDraftDecodeException("字段 $name 类型无效")
        fun optionalString(name: String, nullable: Boolean = false) {
            if (!value.has(name)) return
            if (value.isNull(name)) {
                if (!nullable) invalid(name)
                return
            }
            if (value.opt(name) !is String) invalid(name)
        }
        fun optionalBoolean(name: String) {
            if (value.has(name) && !value.isNull(name) && value.opt(name) !is Boolean) invalid(name)
        }
        fun optionalOptions(name: String) {
            if (!value.has(name) || value.isNull(name)) return
            val array = value.opt(name) as? JSONArray ?: invalid(name)
            for (index in 0 until array.length()) {
                val option = array.opt(index) as? JSONObject ?: invalid(name)
                if (option.opt("label") !is String || option.opt("text") !is String) invalid(name)
            }
        }

        listOf(
            "type", "stem", "answer", "explanation", "_expectedType", "sourceExcerpt", "_materialText",
            "_generationProblem",
        ).forEach { optionalString(it) }
        listOf("draftGroupKey", "groupType", "sharedStem").forEach { optionalString(it, nullable = true) }
        optionalBoolean("_invalidOptions")
        optionalBoolean("_material")
        optionalOptions("options")
        optionalOptions("sharedOptions")
        if (value.has("groupOrder") && !value.isNull("groupOrder")) {
            val raw = value.opt("groupOrder")
            val number = raw as? Number ?: invalid("groupOrder")
            val double = number.toDouble()
            if (!double.isFinite() || double % 1.0 != 0.0 ||
                double < Int.MIN_VALUE.toDouble() || double > Int.MAX_VALUE.toDouble()
            ) invalid("groupOrder")
        }
        if (value.has("acceptedAnswers") && !value.isNull("acceptedAnswers")) {
            val answers = value.opt("acceptedAnswers") as? JSONArray ?: invalid("acceptedAnswers")
            for (index in 0 until answers.length()) {
                val alternatives = answers.opt(index) as? JSONArray ?: invalid("acceptedAnswers")
                if ((0 until alternatives.length()).any { alternatives.opt(it) !is String }) {
                    invalid("acceptedAnswers")
                }
            }
        }
    }

    fun parseResponse(content: String, count: Int): List<AiDraftFields> {
        StrictJson.check(content)
        val tokener = JSONTokener(content)
        val root = tokener.nextValue() as? JSONObject ?: throw IllegalArgumentException("返回格式错误")
        if (tokener.nextClean() != '\u0000') throw IllegalArgumentException("返回格式错误")
        val questions = root.opt("questions") as? JSONArray ?: throw IllegalArgumentException("返回格式错误")
        if (questions.length() != count) throw IllegalArgumentException("返回格式错误")
        return (0 until questions.length()).map { index ->
            val obj = questions.optJSONObject(index) ?: JSONObject()
            decode(obj.toString())
        }
    }
}

fun AiQuestionDraftEntity.toDraft(): AiQuestionDraft = AiQuestionDraft(
    id = id,
    bankId = bankId,
    fields = AiDraftCodec.decodeStored(payload, problemsJson),
    problems = JsonCodec.decodeStrings(problemsJson),
    createdAt = createdAt,
)
