package com.xjb.linti.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionDeduplicatorTest {
    private fun draft(stem: String, number: String = "1") = DraftQuestion(
        sourceNumber = number,
        type = QuestionType.SINGLE,
        stem = stem,
        answer = "A",
    )

    @Test
    fun normalizeStemStripsPrefixesAndNormalizesWidthPunctuationAndCase() {
        assertEquals(
            "http status 404 means?",
            QuestionDeduplicator.normalizeStem("  1.  HTTP　Status  404  means？ "),
        )
        assertEquals(
            "关于心肌梗死的临床表现,下列说法正确的是()",
            QuestionDeduplicator.normalizeStem("（12）关于心肌梗死的临床表现，下列说法正确的是（）"),
        )
        assertEquals(
            "tcp协议提供可靠传输服务.",
            QuestionDeduplicator.normalizeStem("第 3 题：TCP协议提供可靠传输服务。"),
        )
        assertEquals(
            "下列选项中正确的是",
            QuestionDeduplicator.normalizeStem("１、下列选项中正确的是"),
        )
        // Genuine numeric starts without question-number punctuation must not be stripped
        assertEquals(
            "2024年我国gdp增长目标是?",
            QuestionDeduplicator.normalizeStem("2024年我国GDP增长目标是？"),
        )
    }

    @Test
    fun detectsExactAndHighSimilarityExistingBankDuplicates() {
        val existing = listOf(
            "1. 下列关于操作系统进程与线程区别的描述中，哪一项是正确的？",
            "2. 临床上诊断高血压的标准为收缩压大于等于140mmHg。",
        )
        val drafts = listOf(
            // Exact match after normalization (different numbering + half-width punctuation)
            draft("（5）下列关于操作系统进程与线程区别的描述中,哪一项是正确的?", "1"),
            // High similarity >= 0.88 (minor wording difference)
            draft("临床上诊断高血压的标准为收缩压大于等于140mmHg吗", "2"),
            // Distinct question
            draft("下列哪种数据结构遵循先进先出原则？", "3"),
        )

        val result = QuestionDeduplicator.findDuplicates(drafts, existing)

        assertTrue(result.hasDuplicates)
        assertEquals(2, result.duplicateCount)
        assertEquals(2, result.existingInBankCount)
        assertEquals(0, result.inBatchCount)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[0]?.reason)
        assertEquals(1.0, result.matches[0]!!.similarity, 1e-6)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[1]?.reason)
        assertTrue(result.matches[1]!!.similarity >= QuestionDeduplicator.DEFAULT_SIMILARITY_THRESHOLD)
        assertNull(result.matches[2])
    }

    @Test
    fun detectsInBatchExactAndFuzzyDuplicatesWhileKeepingFirstOccurrence() {
        val drafts = listOf(
            draft("1. 以下关于二叉树前序遍历顺序的描述正确的是？", "1"),
            draft("2. 栈和队列的共同特点是什么？", "2"),
            draft("（3）以下关于二叉树前序遍历顺序的描述正确的是?", "3"),
            draft("4. 以下关于二叉树前序遍历顺序的描述正确的是！", "4"),
        )

        val result = QuestionDeduplicator.findDuplicates(drafts, emptyList())

        assertEquals(setOf(2, 3), result.duplicateIndices)
        assertEquals(0, result.existingInBankCount)
        assertEquals(2, result.inBatchCount)
        assertEquals(DuplicateReason.IN_BATCH, result.matches[2]?.reason)
        assertEquals(0, result.matches[2]?.matchedIndex)
        assertEquals(DuplicateReason.IN_BATCH, result.matches[3]?.reason)
        assertEquals(0, result.matches[3]?.matchedIndex)
    }

    @Test
    fun existingBankMatchTakesPrecedenceOverInBatchMatch() {
        val existing = listOf("线性表采用顺序存储结构时的主要优点是什么？")
        val drafts = listOf(
            draft("1. 线性表采用顺序存储结构时的主要优点是什么？", "1"),
            draft("2. 线性表采用顺序存储结构时的主要优点是什么?", "2"),
        )

        val result = QuestionDeduplicator.findDuplicates(drafts, existing)

        assertEquals(setOf(0, 1), result.duplicateIndices)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[0]?.reason)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[1]?.reason)
    }

    @Test
    fun shortStemsOnlyMatchExactAndBlankStemsAreIgnored() {
        val drafts = listOf(
            draft("   ", "1"),
            draft("ABC", "2"),
            draft("ABD", "3"),
            draft("abc", "4"),
        )

        val result = QuestionDeduplicator.findDuplicates(drafts, emptyList())

        assertFalse(0 in result.duplicateIndices)
        assertFalse(2 in result.duplicateIndices)
        assertTrue(3 in result.duplicateIndices)
        assertEquals(DuplicateReason.IN_BATCH, result.matches[3]?.reason)
    }
}
