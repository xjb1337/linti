package com.xjb.linti.data.aigeneration

import com.xjb.linti.domain.QuestionType
import org.junit.Assert.*
import org.junit.Test

class MaterialChunksTest {
    @Test fun splitAtParagraphsAndRespectsBound() {
        val text = "第一章 植物\n虚构叶片生长。\n\n第二章 光照\n" + "日".repeat(75)
        val chunks = MaterialChunks.split(text, 20)
        assertTrue(chunks.size > 3)
        assertTrue(chunks.all { it.length <= 20 && text.contains(it) })
        assertEquals(text.filterNot(Char::isWhitespace), chunks.joinToString("").filterNot(Char::isWhitespace))
    }

    @Test fun distributesRemaindersAcrossTypes() {
        val counts = mapOf(QuestionType.SINGLE to 5, QuestionType.MULTI to 2, QuestionType.JUDGE to 0, QuestionType.FILL to 3, QuestionType.ESSAY to 1)
        val batches = MaterialChunks.plan("甲".repeat(90), counts, 20)
        assertEquals(5, batches.size)
        counts.forEach { (type, count) -> assertEquals(count, batches.sumOf { it.counts[type] ?: 0 }) }
        assertTrue(batches.maxOf { it.counts.values.sum() } - batches.minOf { it.counts.values.sum() } <= 1)
        assertTrue(runCatching { MaterialChunks.plan("甲", mapOf(QuestionType.SINGLE to 0)) }.isFailure)
        val split = MaterialChunks.plan("甲", mapOf(QuestionType.SINGLE to 21))
        assertEquals(3, split.size)
        assertEquals(listOf(10, 10, 1), split.map { it.counts[QuestionType.SINGLE] })
        assertTrue(runCatching { MaterialChunks.plan("甲", mapOf(QuestionType.SINGLE to 201)) }.isFailure)
    }

    @Test fun mergesChunksWhenThereAreFewerQuestionsThanChunks() {
        val text = "甲".repeat(200)
        val counts = mapOf(QuestionType.SINGLE to 5)

        val batches = MaterialChunks.plan(text, counts, 20)

        assertEquals(5, batches.size)
        assertEquals(200, batches.sumOf { it.text.length })
        assertTrue(batches.all { it.counts.values.sum() > 0 })
    }
}
