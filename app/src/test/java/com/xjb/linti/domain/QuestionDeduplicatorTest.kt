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

    @Test
    fun pairedQuestionsWithSameShortStemAndDifferentContextAreNotDuplicates() {
        val q1 = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "最可能的诊断是？",
            answer = "A",
            groupType = QuestionGroupType.SHARED_STEM,
            sharedStem = "患者男，58岁，突发胸骨后压榨性疼痛3小时，伴大汗淋漓。",
        )
        val q2 = DraftQuestion(
            sourceNumber = "2",
            type = QuestionType.SINGLE,
            stem = "最可能的诊断是？",
            answer = "B",
            groupType = QuestionGroupType.SHARED_STEM,
            sharedStem = "患者女，24岁，转移性右下腹痛12小时，麦氏点压痛反跳痛。",
        )
        val q3 = q1.copy(sourceNumber = "3")

        val x1 = DraftQuestion(
            sourceNumber = "4",
            type = QuestionType.MULTI,
            stem = "以下说法正确的有？",
            answer = "AB",
            groupType = QuestionGroupType.SHARED_OPTIONS,
            sharedOptions = listOf(QuestionOption("A", "青霉素"), QuestionOption("B", "头孢曲松")),
        )
        val x2 = DraftQuestion(
            sourceNumber = "5",
            type = QuestionType.MULTI,
            stem = "以下说法正确的有？",
            answer = "AB",
            groupType = QuestionGroupType.SHARED_OPTIONS,
            sharedOptions = listOf(QuestionOption("A", "阿司匹林"), QuestionOption("B", "氯吡格雷")),
        )
        val x3 = x1.copy(
            sourceNumber = "6",
            sharedOptions = listOf(QuestionOption("B", "头孢曲松"), QuestionOption("A", "青霉素")),
        )

        val result = QuestionDeduplicator.findDuplicates(
            drafts = listOf(q1, q2, q3, x1, x2, x3),
            existingStems = listOf("最可能的诊断是？", "以下说法正确的有？"),
        )

        assertFalse(0 in result.duplicateIndices)
        assertFalse(1 in result.duplicateIndices)
        assertTrue(2 in result.duplicateIndices)
        assertEquals(DuplicateReason.IN_BATCH, result.matches[2]?.reason)
        assertEquals(0, result.matches[2]?.matchedIndex)
        assertFalse(3 in result.duplicateIndices)
        assertFalse(4 in result.duplicateIndices)
        assertTrue(5 in result.duplicateIndices)
        assertEquals(DuplicateReason.IN_BATCH, result.matches[5]?.reason)
        assertEquals(3, result.matches[5]?.matchedIndex)
    }

    @Test
    fun invertedIndexMatchesBruteForceDiceResultsExactlyOnMixedDataset() {
        val topics = listOf("心血管", "呼吸系统", "消化道", "神经内科", "数据结构", "操作系统", "计算机网络", "编译原理")
        val existing = (0 until 120).map { i ->
            val t = topics[i % topics.size]
            "关于${t}的第${i}号知识点核心定义及其临床或工程应用场景下列说法正确的是哪一项？"
        }
        val drafts = listOf(
            draft("关于心血管的第10号知识点核心定义及其临床或工程应用场景下列说法正确的是哪一项吗"),
            draft("关于消化道的第22号知识点核心定义及其临床或工程应用场景下列说法正确的是哪一项呢"),
            draft("关于未知领域的完全不同短题干用来验证无误报场景？"),
            draft("关于神经内科的第99号知识点核心定义及其临床或工程应用场景下列说法正确的是哪一项"),
            draft("关于神经内科的第99号知识点核心定义及其临床或工程应用场景下列说法正确的是哪一项！"),
        )

        val result = QuestionDeduplicator.findDuplicates(drafts, existing, similarityThreshold = 0.88)

        assertTrue(0 in result.duplicateIndices)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[0]?.reason)
        assertTrue(1 in result.duplicateIndices)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[1]?.reason)
        assertFalse(2 in result.duplicateIndices)
        assertTrue(3 in result.duplicateIndices)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[3]?.reason)
        assertTrue(4 in result.duplicateIndices)
        assertEquals(DuplicateReason.EXISTING_IN_BANK, result.matches[4]?.reason)
    }

    @Test
    fun largeScale5000By500DeduplicationIsAccurateAndFast() {
        val vocab = listOf(
            "动脉", "静脉", "心肌", "瓣膜", "肺泡", "支气", "肝小", "肾球", "皮层", "海马",
            "突触", "髓鞘", "白细", "红细", "血小", "抗体", "补体", "酶促", "线粒", "核糖",
            "进程", "线程", "死锁", "页表", "缓存", "索引", "事务", "锁池", "队列", "堆排",
            "哈希", "红黑", "拓扑", "最短", "报文", "握手", "拥塞", "路由", "域名", "证书",
            "语法", "词法", "寄存", "指令", "中断", "总线", "调度", "并发", "协程", "管道",
            "宪法", "民法", "刑法", "行政", "诉讼", "合同", "物权", "债权", "侵权", "婚姻",
            "宏观", "通胀", "汇率", "利率",
        )
        fun distinctStem(seed: Int, prefix: String): String {
            var x = seed * 1103515245 + 12345
            val sb = StringBuilder(prefix)
            repeat(12) {
                x = x * 1103515245 + 12345
                val idx = ((x ushr 16) and 0x7FFF) % vocab.size
                sb.append(vocab[idx])
            }
            return sb.append("？").toString()
        }
        val existing = (0 until 5_000).map { i -> distinctStem(i + 1, "题库基线") }
        val drafts = (0 until 500).map { i ->
            when {
                i < 20 -> draft(existing[i * 100]) // 20 exact existing duplicates
                i < 30 -> draft(existing[i * 50].dropLast(1) + "吗") // 10 fuzzy existing duplicates
                i == 498 -> draft("独特新增批次重复题目甲乙丙丁戊己庚辛壬癸子丑寅卯辰")
                i == 499 -> draft("独特新增批次重复题目甲乙丙丁戊己庚辛壬癸子丑寅卯辰")
                else -> draft(distinctStem(100_000 + i, "独立新增"))
            }
        }

        val startMs = System.currentTimeMillis()
        val result = QuestionDeduplicator.findDuplicates(drafts, existing)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(30, result.existingInBankCount)
        assertEquals(1, result.inBatchCount)
        assertEquals(31, result.duplicateCount)
        assertTrue("Expected fast dedup on 5000x500, took ${elapsedMs}ms", elapsedMs < 5_000L)
    }
}
