package com.xjb.linti.domain

import java.util.Locale
import kotlin.math.min

enum class DuplicateReason(val label: String) {
    EXISTING_IN_BANK("题库已有"),
    IN_BATCH("批次重复"),
}

data class DuplicateMatch(
    val draftIndex: Int,
    val reason: DuplicateReason,
    val similarity: Double,
    val matchedIndex: Int? = null,
    val matchedStem: String? = null,
)

data class DuplicateDetectionResult(
    val matches: Map<Int, DuplicateMatch> = emptyMap(),
) {
    val duplicateIndices: Set<Int> get() = matches.keys
    val duplicateCount: Int get() = matches.size
    val hasDuplicates: Boolean get() = matches.isNotEmpty()
    val existingInBankCount: Int get() = matches.values.count { it.reason == DuplicateReason.EXISTING_IN_BANK }
    val inBatchCount: Int get() = matches.values.count { it.reason == DuplicateReason.IN_BATCH }
}

/**
 * 导入题目智能去重引擎：
 * 1. 题干指纹规范化：去首尾空白、去题号前缀、全角转半角、统一标点与空白、忽略大小写；
 * 2. 同时检测「与目标题库已有题目重复」（完全一致 + Dice 相似度 >= 阈值）与「本批次内部重复」。
 */
object QuestionDeduplicator {
    const val DEFAULT_SIMILARITY_THRESHOLD = 0.88
    private const val MIN_FUZZY_LENGTH = 4

    private val LEADING_NUMBER_PREFIX = Regex(
        """^(?:第\s*\d+\s*题\s*[.:、)]*\s*|[(\[]\s*\d+\s*[)\]]\s*[.:、]*\s*|\d+\s*[.、):]\s*)""",
    )
    private val MULTI_WHITESPACE = Regex("""\s+""")

    fun normalizeStem(stem: String): String {
        if (stem.isBlank()) return ""
        val halfWidth = toHalfWidth(stem).trim()
        val withoutPrefix = stripLeadingQuestionNumber(halfWidth)
        return normalizePunctuation(withoutPrefix)
            .replace(MULTI_WHITESPACE, " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    fun diceSimilarity(first: String, second: String): Double {
        val a = compactForBigrams(first)
        val b = compactForBigrams(second)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0

        val bigramsA = buildBigramCounts(a)
        val bigramsB = buildBigramCounts(b)
        val totalSize = (a.length - 1) + (b.length - 1)
        var intersection = 0
        for ((bigram, countA) in bigramsA) {
            val countB = bigramsB[bigram]
            if (countB != null) {
                intersection += min(countA, countB)
            }
        }
        return (2.0 * intersection) / totalSize.toDouble()
    }

    fun findDuplicates(
        drafts: List<DraftQuestion>,
        existingStems: Collection<String>,
        similarityThreshold: Double = DEFAULT_SIMILARITY_THRESHOLD,
    ): DuplicateDetectionResult {
        if (drafts.isEmpty()) return DuplicateDetectionResult()
        val threshold = similarityThreshold.coerceIn(0.0, 1.0)

        val existingEntries = ArrayList<IndexedStem>(existingStems.size)
        val existingExact = HashMap<String, String>(existingStems.size)
        for (raw in existingStems) {
            val normalized = normalizeStem(raw)
            if (normalized.isEmpty()) continue
            if (normalized !in existingExact) {
                existingExact[normalized] = raw
                val compact = compactForBigrams(normalized)
                existingEntries += IndexedStem(
                    index = -1,
                    raw = raw,
                    normalized = normalized,
                    compact = compact,
                    bigrams = if (compact.length >= MIN_FUZZY_LENGTH) buildBigramCounts(compact) else null,
                )
            }
        }

        val batchSeenEntries = ArrayList<IndexedStem>(drafts.size)
        val batchSeenExact = HashMap<String, Int>(drafts.size)
        val matches = LinkedHashMap<Int, DuplicateMatch>()

        drafts.forEachIndexed { index, draft ->
            val normalized = normalizeStem(draft.stem)
            if (normalized.isEmpty()) return@forEachIndexed
            val compact = compactForBigrams(normalized)
            val bigrams = if (compact.length >= MIN_FUZZY_LENGTH) buildBigramCounts(compact) else null

            val existingExactMatch = existingExact[normalized]
            if (existingExactMatch != null) {
                matches[index] = DuplicateMatch(
                    draftIndex = index,
                    reason = DuplicateReason.EXISTING_IN_BANK,
                    similarity = 1.0,
                    matchedStem = existingExactMatch,
                )
            } else {
                val bestExisting = if (bigrams != null) {
                    findBestFuzzyMatch(compact, bigrams, existingEntries, threshold)
                } else {
                    null
                }
                if (bestExisting != null) {
                    matches[index] = DuplicateMatch(
                        draftIndex = index,
                        reason = DuplicateReason.EXISTING_IN_BANK,
                        similarity = bestExisting.second,
                        matchedStem = bestExisting.first.raw,
                    )
                } else {
                    val batchExactIdx = batchSeenExact[normalized]
                    if (batchExactIdx != null) {
                        matches[index] = DuplicateMatch(
                            draftIndex = index,
                            reason = DuplicateReason.IN_BATCH,
                            similarity = 1.0,
                            matchedIndex = batchExactIdx,
                            matchedStem = drafts[batchExactIdx].stem,
                        )
                    } else {
                        val bestBatch = if (bigrams != null) {
                            findBestFuzzyMatch(compact, bigrams, batchSeenEntries, threshold)
                        } else {
                            null
                        }
                        if (bestBatch != null) {
                            matches[index] = DuplicateMatch(
                                draftIndex = index,
                                reason = DuplicateReason.IN_BATCH,
                                similarity = bestBatch.second,
                                matchedIndex = bestBatch.first.index,
                                matchedStem = bestBatch.first.raw,
                            )
                        }
                    }
                }
            }

            if (normalized !in batchSeenExact) {
                batchSeenExact[normalized] = index
                batchSeenEntries += IndexedStem(
                    index = index,
                    raw = draft.stem,
                    normalized = normalized,
                    compact = compact,
                    bigrams = bigrams,
                )
            }
        }

        return DuplicateDetectionResult(matches = matches)
    }

    private data class IndexedStem(
        val index: Int,
        val raw: String,
        val normalized: String,
        val compact: String,
        val bigrams: Map<Int, Int>?,
    )

    private fun findBestFuzzyMatch(
        compact: String,
        bigrams: Map<Int, Int>,
        candidates: List<IndexedStem>,
        threshold: Double,
    ): Pair<IndexedStem, Double>? {
        val sizeA = compact.length - 1
        var bestEntry: IndexedStem? = null
        var bestScore = 0.0
        for (candidate in candidates) {
            val candBigrams = candidate.bigrams ?: continue
            val sizeB = candidate.compact.length - 1
            val upperBound = (2.0 * min(sizeA, sizeB)) / (sizeA + sizeB).toDouble()
            if (upperBound < threshold || upperBound <= bestScore) continue
            val score = diceFromCounts(bigrams, sizeA, candBigrams, sizeB)
            if (score >= threshold && score > bestScore) {
                bestScore = score
                bestEntry = candidate
            }
        }
        return bestEntry?.let { it to bestScore }
    }

    private fun diceFromCounts(
        bigramsA: Map<Int, Int>,
        sizeA: Int,
        bigramsB: Map<Int, Int>,
        sizeB: Int,
    ): Double {
        val (smaller, larger) = if (bigramsA.size <= bigramsB.size) bigramsA to bigramsB else bigramsB to bigramsA
        var intersection = 0
        for ((key, count) in smaller) {
            val other = larger[key]
            if (other != null) {
                intersection += min(count, other)
            }
        }
        return (2.0 * intersection) / (sizeA + sizeB).toDouble()
    }

    private fun compactForBigrams(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (!ch.isWhitespace()) sb.append(ch)
        }
        return sb.toString()
    }

    private fun buildBigramCounts(compact: String): Map<Int, Int> {
        val counts = HashMap<Int, Int>(compact.length)
        for (i in 0 until compact.length - 1) {
            val key = (compact[i].code shl 16) or compact[i + 1].code
            counts[key] = (counts[key] ?: 0) + 1
        }
        return counts
    }

    private fun stripLeadingQuestionNumber(text: String): String {
        var current = text
        repeat(2) {
            val match = LEADING_NUMBER_PREFIX.find(current) ?: return current
            val remainder = current.substring(match.range.last + 1).trimStart()
            if (remainder.isEmpty()) return current
            current = remainder
        }
        return current
    }

    private fun toHalfWidth(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val mapped = when (ch) {
                '\u3000', '\u00A0' -> ' '
                in '\uFF01'..'\uFF5E' -> (ch.code - 0xFEE0).toChar()
                '（' -> '('
                '）' -> ')'
                '【', '〔', '［' -> '['
                '】', '〕', '］' -> ']'
                '：' -> ':'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    private fun normalizePunctuation(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val mapped = when (ch) {
                '。' -> '.'
                '，', '、' -> ','
                '；' -> ';'
                '？' -> '?'
                '！' -> '!'
                '“', '”', '「', '」', '『', '』' -> '"'
                '‘', '’' -> '\''
                '—', '–', '－', '―' -> '-'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }
}
