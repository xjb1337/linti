package com.xjb.linti.domain

import java.text.Normalizer
import java.util.Locale

object AnswerNormalizer {
    val ANSWER_LETTERS: CharRange = 'A'..'Z'
    const val MAX_OPTION_COUNT: Int = 26

    fun normalizeLetters(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC).uppercase(Locale.ROOT)
        return normalized
            .filter { it in ANSWER_LETTERS }
            .toList()
            .distinct()
            .sorted()
            .joinToString("")
    }

    val JUDGE_FALSE_ALIASES: Set<String> = setOf(
        "错误", "错", "×", "x", "f", "false", "否", "不正确", "非正确", "不对", "不准确", "有误", "不完全正确",
    )
    val JUDGE_TRUE_ALIASES: Set<String> = setOf(
        "正确", "对", "√", "t", "true", "是",
    )

    private fun normalizeJudgeToken(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .trim()
            .lowercase(Locale.ROOT)
            .trim('。', '.', '！', '!', '；', ';', ' ')
    }

    fun normalizeJudgeExact(raw: String?): String? {
        val value = normalizeJudgeToken(raw) ?: return null
        return when (value) {
            in JUDGE_FALSE_ALIASES -> "false"
            in JUDGE_TRUE_ALIASES -> "true"
            else -> null
        }
    }

    fun normalizeJudge(raw: String?): String? {
        val value = normalizeJudgeToken(raw) ?: return null
        return when {
            value in JUDGE_FALSE_ALIASES -> "false"
            value in JUDGE_TRUE_ALIASES -> "true"
            value.contains("不正确") || value.contains("非正确") || value.contains("不完全正确") ||
                value.contains("不准确") || value.contains("错误") || value.contains("不对") ||
                value.contains("有误") -> "false"
            value.contains("正确") -> "true"
            else -> null
        }
    }

    fun normalizeFillForStorage(raw: String?): String =
        Normalizer.normalize(raw.orEmpty(), Normalizer.Form.NFKC).trim()

    fun normalizeFillForComparison(raw: String?): String =
        normalizeFillForStorage(raw)
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()

    fun normalizeForStorage(type: QuestionType, raw: String?): String = when (type) {
        QuestionType.SINGLE, QuestionType.MULTI -> normalizeLetters(raw)
        QuestionType.JUDGE -> normalizeJudge(raw).orEmpty()
        QuestionType.FILL, QuestionType.ESSAY -> normalizeFillForStorage(raw)
    }

    fun displayAnswer(type: QuestionType, raw: String): String = when (type) {
        QuestionType.JUDGE -> when (normalizeJudge(raw)) {
            "true" -> "正确"
            "false" -> "错误"
            else -> raw
        }
        else -> raw
    }

    fun lettersIn(raw: String?): Set<String> =
        normalizeLetters(raw).map { it.toString() }.toSet()

    fun judgeMatches(userAnswer: String?, correctAnswer: String): Boolean {
        val user = normalizeJudge(userAnswer) ?: return false
        val correct = normalizeJudge(correctAnswer) ?: return false
        return user == correct
    }

    fun fillParts(raw: String): List<String> = raw.split(';', '；', '\n')

    fun fillMatches(userAnswer: String?, correctAnswer: String, acceptedAnswers: List<List<String>> = emptyList()): Boolean {
        if (acceptedAnswers.isEmpty()) {
            val expected = normalizeFillForComparison(correctAnswer)
            return expected.isNotEmpty() && normalizeFillForComparison(userAnswer) == expected
        }
        val parts = if (acceptedAnswers.size == 1) {
            listOf(userAnswer.orEmpty())
        } else {
            fillParts(userAnswer.orEmpty()).dropLastWhile { it.isBlank() }
        }
        return parts.size == acceptedAnswers.size && parts.zip(acceptedAnswers).all { (actual, alternatives) ->
            val normalized = normalizeFillForComparison(actual)
            normalized.isNotEmpty() && alternatives.any { normalizeFillForComparison(it) == normalized }
        }
    }
}
