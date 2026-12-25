package com.xjb.linti.domain

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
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
 *    对含 `sharedStem` / `sharedOptions` 的题组题（A3/A4/B/X 型）将题组上下文纳入指纹，
 *    避免不同材料/备选答案下相同短问句（如「最可能的诊断是？」）被误判为重复。
 * 2. 使用基于 bigram 倒排索引 + 长度分桶 + 精确前缀过滤 + 原始数组紧凑计数的检索，
 *    替代 O(D*(E+D)) 装箱 Map 全表两两比对，显著降低大题库校对耗时。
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

    private const val PACKED_PREFIX = "\u0000LINTI_FP\u0000"
    private const val PACKED_SEP = '\u0000'

    data class ExistingFingerprint(
        val displayStem: String,
        val fingerprint: String,
    )

    /** 将题组完整指纹与展示题干打包进既有 `List<String>` 接口，普通题仍保持原题干不变。 */
    fun packExistingFingerprint(displayStem: String, fingerprint: String): String =
        "$PACKED_PREFIX${fingerprint.replace(PACKED_SEP, ' ')}$PACKED_SEP${displayStem.replace(PACKED_SEP, ' ')}"

    private fun unpackExistingEntry(raw: String): ExistingFingerprint {
        if (raw.startsWith(PACKED_PREFIX)) {
            val rest = raw.removePrefix(PACKED_PREFIX)
            val sep = rest.indexOf(PACKED_SEP)
            if (sep > 0) {
                return ExistingFingerprint(
                    displayStem = rest.substring(sep + 1),
                    fingerprint = rest.substring(0, sep),
                )
            }
        }
        return ExistingFingerprint(displayStem = raw, fingerprint = normalizeStem(raw))
    }

    /** 计算题干用于查重的归一化指纹（普通题仅题干；题组题包含共享题干/共享选项摘要）。 */
    fun fingerprintFor(
        stem: String,
        sharedStem: String? = null,
        sharedOptions: List<QuestionOption> = emptyList(),
    ): String {
        val stemNorm = normalizeStem(stem)
        if (stemNorm.isEmpty()) return ""
        val sharedStemNorm = sharedStem?.let(::normalizeStem).orEmpty()
        val sharedOptionsNorm = if (sharedOptions.isNotEmpty()) {
            sharedOptions
                .sortedBy { it.label.trim().uppercase(Locale.ROOT) }
                .joinToString("|") { opt ->
                    "${opt.label.trim().uppercase(Locale.ROOT)}:${normalizeStem(opt.text)}"
                }
        } else {
            ""
        }
        return when {
            sharedStemNorm.isEmpty() && sharedOptionsNorm.isEmpty() -> stemNorm
            sharedOptionsNorm.isEmpty() -> "$sharedStemNorm\n$stemNorm"
            sharedStemNorm.isEmpty() -> "$sharedOptionsNorm\n$stemNorm"
            else -> "$sharedStemNorm\n$sharedOptionsNorm\n$stemNorm"
        }
    }

    /** 计算草稿用于查重的归一化指纹（普通题仅题干；题组题包含共享题干/共享选项摘要）。 */
    fun fingerprintFor(draft: DraftQuestion): String =
        fingerprintFor(draft.stem, draft.sharedStem, draft.sharedOptions)

    fun diceSimilarity(first: String, second: String): Double {
        val a = compactForBigrams(first)
        val b = compactForBigrams(second)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0

        val bigramsA = buildSortedBigrams(a)
        val bigramsB = buildSortedBigrams(b)
        return diceFromSortedBigrams(bigramsA, bigramsB)
    }

    fun findDuplicates(
        drafts: List<DraftQuestion>,
        existingStems: Collection<String>,
        similarityThreshold: Double = DEFAULT_SIMILARITY_THRESHOLD,
    ): DuplicateDetectionResult = findDuplicatesWithEntries(
        drafts = drafts,
        existingEntries = existingStems.map(::unpackExistingEntry),
        similarityThreshold = similarityThreshold,
    )

    fun findDuplicatesWithEntries(
        drafts: List<DraftQuestion>,
        existingEntries: Collection<ExistingFingerprint>,
        similarityThreshold: Double = DEFAULT_SIMILARITY_THRESHOLD,
    ): DuplicateDetectionResult {
        if (drafts.isEmpty()) return DuplicateDetectionResult()
        val threshold = similarityThreshold.coerceIn(0.0, 1.0)

        val existingIndex = InvertedBigramIndex(expectedCapacity = existingEntries.size)
        val existingExact = HashMap<String, String>(maxOf(16, existingEntries.size))
        for (entry in existingEntries) {
            val normalized = entry.fingerprint
            if (normalized.isEmpty()) continue
            if (normalized !in existingExact) {
                existingExact[normalized] = entry.displayStem
                val compact = compactForBigrams(normalized)
                if (compact.length >= MIN_FUZZY_LENGTH) {
                    existingIndex.add(
                        IndexedStem(
                            index = -1,
                            raw = entry.displayStem,
                            totalBigrams = compact.length - 1,
                            bigrams = buildSortedBigrams(compact),
                        ),
                    )
                }
            }
        }

        val batchIndex = InvertedBigramIndex(expectedCapacity = drafts.size)
        val batchSeenExact = HashMap<String, Int>(maxOf(16, drafts.size))
        val matches = LinkedHashMap<Int, DuplicateMatch>()

        drafts.forEachIndexed { index, draft ->
            val normalized = fingerprintFor(draft)
            if (normalized.isEmpty()) return@forEachIndexed
            val compact = compactForBigrams(normalized)
            val bigrams = if (compact.length >= MIN_FUZZY_LENGTH) buildSortedBigrams(compact) else null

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
                    existingIndex.findBestMatch(bigrams, threshold)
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
                            batchIndex.findBestMatch(bigrams, threshold)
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
                if (bigrams != null) {
                    batchIndex.add(
                        IndexedStem(
                            index = index,
                            raw = draft.stem,
                            totalBigrams = compact.length - 1,
                            bigrams = bigrams,
                        ),
                    )
                }
            }
        }

        return DuplicateDetectionResult(matches = matches)
    }

    private class SortedBigrams(
        val keys: IntArray,
        val counts: IntArray,
        val totalCount: Int,
    )

    private class IndexedStem(
        val index: Int,
        val raw: String,
        val totalBigrams: Int,
        val bigrams: SortedBigrams,
    )

    private class IntList(initialCapacity: Int = 4) {
        var data = IntArray(initialCapacity)
        var size = 0

        fun add(value: Int) {
            if (size == data.size) {
                data = data.copyOf(maxOf(4, data.size * 2))
            }
            data[size++] = value
        }
    }

    private class InvertedBigramIndex(expectedCapacity: Int) {
        private val entries = ArrayList<IndexedStem>(maxOf(0, expectedCapacity))
        private val postings = HashMap<Int, IntList>()
        private var stamps = IntArray(maxOf(16, expectedCapacity))
        private var currentStamp = 0

        fun add(entry: IndexedStem) {
            val id = entries.size
            entries.add(entry)
            if (entries.size > stamps.size) {
                stamps = stamps.copyOf(stamps.size * 2)
            }
            val keys = entry.bigrams.keys
            for (i in keys.indices) {
                val list = postings.getOrPut(keys[i]) { IntList() }
                list.add(id)
            }
        }

        fun findBestMatch(query: SortedBigrams, threshold: Double): Pair<IndexedStem, Double>? {
            if (entries.isEmpty()) return null
            val sizeA = query.totalCount
            if (sizeA <= 0) return null

            if (threshold <= 0.0) {
                return findBestLinear(query, threshold)
            }

            // 精确长度界：2 * min(A, B) / (A + B) >= T
            val minLen = maxOf(MIN_FUZZY_LENGTH - 1, ceil(threshold * sizeA / (2.0 - threshold) - 1e-9).toInt())
            val maxLen = floor((2.0 - threshold) * sizeA / threshold + 1e-9).toInt()
            if (minLen > maxLen) return null

            // 精确前缀过滤（考虑多重集合频次）：
            // 按倒排链从短到长选取前缀，直至前缀频次和 > sizeA - minRequired。
            // 若候选未命中该前缀中任意 bigram，则其与 query 的交集上界必然 < minRequired。
            val minRequired = ceil(threshold * (sizeA + minLen) / 2.0 - 1e-9).toInt()
            val maxAllowedMiss = sizeA - minRequired
            if (maxAllowedMiss < 0) return null

            val keys = query.keys
            val counts = query.counts
            val order = IntArray(keys.size) { it }
            // 按 posting 链长度升序做简单排序（仅几十个元素，插入排序极快且无装箱）
            for (i in 1 until order.size) {
                val cur = order[i]
                val curFreq = postings[keys[cur]]?.size ?: 0
                var j = i - 1
                while (j >= 0 && (postings[keys[order[j]]]?.size ?: 0) > curFreq) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = cur
            }

            val stamp = nextStamp()
            var bestEntry: IndexedStem? = null
            var bestScore = 0.0
            var cumulativePrefixCount = 0

            for (pos in order.indices) {
                val idx = order[pos]
                val posting = postings[keys[idx]]
                if (posting != null) {
                    val data = posting.data
                    val pSize = posting.size
                    for (k in 0 until pSize) {
                        val candId = data[k]
                        if (stamps[candId] == stamp) continue
                        stamps[candId] = stamp
                        val candidate = entries[candId]
                        val sizeB = candidate.totalBigrams
                        if (sizeB < minLen || sizeB > maxLen) continue
                        val upperBound = (2.0 * min(sizeA, sizeB)) / (sizeA + sizeB).toDouble()
                        if (upperBound < threshold || upperBound <= bestScore) continue
                        val score = diceFromSortedBigrams(query, candidate.bigrams)
                        if (score >= threshold && score > bestScore) {
                            bestScore = score
                            bestEntry = candidate
                        }
                    }
                }
                cumulativePrefixCount += counts[idx]
                if (cumulativePrefixCount > maxAllowedMiss) break
            }
            return bestEntry?.let { it to bestScore }
        }

        private fun findBestLinear(query: SortedBigrams, threshold: Double): Pair<IndexedStem, Double>? {
            var bestEntry: IndexedStem? = null
            var bestScore = -1.0
            for (candidate in entries) {
                val score = diceFromSortedBigrams(query, candidate.bigrams)
                if (score >= threshold && score > bestScore) {
                    bestScore = score
                    bestEntry = candidate
                }
            }
            return bestEntry?.let { it to bestScore }
        }

        private fun nextStamp(): Int {
            currentStamp++
            if (currentStamp == Int.MAX_VALUE) {
                stamps.fill(0)
                currentStamp = 1
            }
            return currentStamp
        }
    }

    private fun diceFromSortedBigrams(a: SortedBigrams, b: SortedBigrams): Double {
        val totalSize = a.totalCount + b.totalCount
        if (totalSize <= 0) return 0.0
        val keysA = a.keys
        val countsA = a.counts
        val keysB = b.keys
        val countsB = b.counts
        var i = 0
        var j = 0
        var intersection = 0
        while (i < keysA.size && j < keysB.size) {
            val ka = keysA[i]
            val kb = keysB[j]
            when {
                ka == kb -> {
                    intersection += min(countsA[i], countsB[j])
                    i++
                    j++
                }
                ka < kb -> i++
                else -> j++
            }
        }
        return (2.0 * intersection) / totalSize.toDouble()
    }

    private fun compactForBigrams(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (!ch.isWhitespace()) sb.append(ch)
        }
        return sb.toString()
    }

    private fun buildSortedBigrams(compact: String): SortedBigrams {
        val total = compact.length - 1
        val raw = IntArray(total)
        for (i in 0 until total) {
            raw[i] = (compact[i].code shl 16) or compact[i + 1].code
        }
        raw.sort()
        val keys = IntArray(total)
        val counts = IntArray(total)
        var unique = 0
        var i = 0
        while (i < total) {
            val k = raw[i]
            var c = 1
            i++
            while (i < total && raw[i] == k) {
                c++
                i++
            }
            keys[unique] = k
            counts[unique] = c
            unique++
        }
        return if (unique == total) {
            SortedBigrams(keys, counts, total)
        } else {
            SortedBigrams(keys.copyOf(unique), counts.copyOf(unique), total)
        }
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
