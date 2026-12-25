package com.xjb.linti.data.aigeneration

import com.xjb.linti.domain.QuestionType

data class MaterialBatch(val index: Int, val text: String, val counts: Map<QuestionType, Int>)

object MaterialChunks {
    const val MAX_CHARS = 3000
    private val headings = Regex("(?m)^[ \t]*(?:第[一二三四五六七八九十百千0-9]+(?:章|节|篇|部分)|#{1,6}[ \t]+|[一二三四五六七八九十]+[、.．])")
    private val paragraphBreak = Regex("\\r?\\n[ \t]*\\r?\\n+")

    fun split(text: String, maxChars: Int = MAX_CHARS): List<String> {
        require(maxChars >= 2)
        // 所有块直接截取原文，保证跨行引用也可在原材料中逐字找到。
        val boundaries = (headings.findAll(text).map { it.range.first } +
            paragraphBreak.findAll(text).map { it.range.last + 1 }).distinct().sorted().toList()
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var limit = minOf(start + maxChars, text.length)
            if (limit < text.length && Character.isHighSurrogate(text[limit - 1]) && Character.isLowSurrogate(text[limit])) limit--
            val boundary = if (limit == text.length) limit else boundaries.lastOrNull {
                it > start && it <= limit && text.substring(start, it).isNotBlank()
            } ?: limit
            text.substring(start, boundary).trim().takeIf { it.isNotEmpty() }?.let(chunks::add)
            start = boundary
        }
        return chunks
    }

    const val MAX_EFFECTIVE_CHARS = 12_000
    const val MAX_QUESTIONS_PER_BATCH = AiQuestionBatchPlanner.MAX_NORMAL_PER_BATCH
    const val MAX_TOTAL_QUESTIONS = AiQuestionBatchPlanner.MAX_TOTAL_NORMAL

    fun plan(text: String, counts: Map<QuestionType, Int>, maxChars: Int = MAX_CHARS): List<MaterialBatch> {
        require(counts.values.all { it >= 0 } && counts.values.sum() in 1..MAX_TOTAL_QUESTIONS)
        val total = counts.values.sum()
        val maxEffectiveChars = maxOf(maxChars, MAX_EFFECTIVE_CHARS)
        val mergeCap = minOf(text.length, maxEffectiveChars)
        var effectiveMaxChars = maxChars
        var chunks = split(text, effectiveMaxChars)
        require(chunks.isNotEmpty())
        // 题数比块少时在上限内合并相邻块；超过上限则均匀抽样，防止将超大文档压成单次无界请求。
        while (chunks.size > total && effectiveMaxChars < mergeCap) {
            effectiveMaxChars = minOf(mergeCap, effectiveMaxChars * 2)
            chunks = split(text, effectiveMaxChars)
        }
        val selectedChunks = if (chunks.size > total) {
            if (total == 1) {
                listOf(chunks.first())
            } else {
                List(total) { slot ->
                    val idx = ((slot.toLong() * (chunks.size - 1)) / (total - 1)).toInt()
                    chunks[idx]
                }
            }
        } else {
            chunks
        }
        val allocations = selectedChunks.map { mutableMapOf<QuestionType, Int>() }
        var offset = 0
        QuestionType.entries.forEach { type ->
            val count = counts[type] ?: 0
            repeat(count) { index ->
                val slot = (offset + index) % selectedChunks.size
                allocations[slot][type] = (allocations[slot][type] ?: 0) + 1
            }
            offset = (offset + count) % selectedChunks.size
        }
        val batches = mutableListOf<MaterialBatch>()
        selectedChunks.forEachIndexed { index, chunk ->
            val allocation = allocations[index]
            if (allocation.isEmpty()) return@forEachIndexed
            val subBatches = AiQuestionBatchPlanner.plan(allocation)
            subBatches.forEach { sub ->
                batches += MaterialBatch(batches.size + 1, chunk, sub.counts)
            }
        }
        return batches
    }
}
