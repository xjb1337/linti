package com.xjb.linti.data.prefs

import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.PracticeSessionDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PracticeSessionCodecTest {
    @Test fun roundTripPreservesAllFields() {
        val descriptor = PracticeSessionDescriptor(
            mode = PracticeMode.TOPIC,
            bankId = 7,
            bankName = "虚构题库",
            paperId = null,
            questionIds = listOf(3L, 1L, 2L),
            currentIndex = 2,
            updatedAt = 123_456L,
            currentId = 2L,
            shuffleSeed = -198765432123456789L,
            answers = mapOf(3L to "AC", 1L to "待确认"),
            committedIds = setOf(3L),
            viewedIds = setOf(2L),
            flaggedIds = setOf(1L),
            eliminated = mapOf(1L to setOf("A", "B")),
            versions = mapOf(3L to 117, 1L to 123, 2L to 456),
        )
        assertEquals(descriptor, PrefsPracticeSessionStore.decode(PrefsPracticeSessionStore.encode(descriptor)))
    }

    @Test fun roundTripPreservesNullableFieldsAndPaperId() {
        val descriptor = PracticeSessionDescriptor(
            mode = PracticeMode.PAPER,
            bankId = null,
            bankName = "虚构真题卷",
            paperId = 9,
            questionIds = listOf(10L),
            currentIndex = 0,
            updatedAt = 1L,
        )
        val restored = PrefsPracticeSessionStore.decode(PrefsPracticeSessionStore.encode(descriptor))
        assertEquals(descriptor, restored)
        assertNull(restored.bankId)
    }

    @Test fun decodeRejectsInvalidVersionEmptyIdsAndOutOfBoundsIndex() {
        val badVersion = """{"version":2,"mode":"TOPIC","bankId":1,"bankName":"t","paperId":null,"questionIds":[1],"currentIndex":0,"updatedAt":1}"""
        val emptyIds = """{"version":1,"mode":"TOPIC","bankId":1,"bankName":"t","paperId":null,"questionIds":[],"currentIndex":0,"updatedAt":1}"""
        val badIndex = """{"version":1,"mode":"TOPIC","bankId":1,"bankName":"t","paperId":null,"questionIds":[1,2],"currentIndex":2,"updatedAt":1}"""
        val negativeIndex = """{"version":1,"mode":"TOPIC","bankId":1,"bankName":"t","paperId":null,"questionIds":[1,2],"currentIndex":-1,"updatedAt":1}"""
        val negativeSequenceIndex = """{"version":1,"mode":"SEQUENCE","bankId":1,"bankName":"t","paperId":null,"questionIds":[],"currentIndex":-1,"updatedAt":1}"""

        listOf(badVersion, emptyIds, badIndex, negativeIndex, negativeSequenceIndex).forEach { raw ->
            org.junit.Assert.assertTrue(runCatching { PrefsPracticeSessionStore.decode(raw) }.isFailure)
        }
    }

    @Test fun sequenceAllowsEmptyQuestionIds() {
        val descriptor = PracticeSessionDescriptor(
            mode = PracticeMode.SEQUENCE,
            bankId = 3,
            bankName = "顺序题库",
            paperId = null,
            questionIds = emptyList(),
            currentIndex = 4,
            updatedAt = 99L,
        )
        assertEquals(descriptor, PrefsPracticeSessionStore.decode(PrefsPracticeSessionStore.encode(descriptor)))
    }
}