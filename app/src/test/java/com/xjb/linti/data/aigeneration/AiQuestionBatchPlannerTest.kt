package com.xjb.linti.data.aigeneration

import com.xjb.linti.domain.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiQuestionBatchPlannerTest {
    @Test fun splitsSingleTypeOverTenIntoSequentialBatches() {
        val batches = AiQuestionBatchPlanner.plan(mapOf(QuestionType.SINGLE to 25), xPairGroups = 0)
        assertEquals(3, batches.size)
        assertEquals(listOf(10, 10, 5), batches.map { it.normalCount })
        assertEquals(listOf(1, 2, 3), batches.map { it.index })
        assertTrue(batches.all { it.xPairGroups == 0 })
    }

    @Test fun packsMixedCountsAndSeparatesXPairGroups() {
        val batches = AiQuestionBatchPlanner.plan(
            counts = mapOf(
                QuestionType.SINGLE to 6,
                QuestionType.MULTI to 7,
                QuestionType.JUDGE to 4,
            ),
            xPairGroups = 7,
        )
        assertEquals(4, batches.size)
        assertEquals(mapOf(QuestionType.SINGLE to 6, QuestionType.MULTI to 4), batches[0].counts)
        assertEquals(mapOf(QuestionType.MULTI to 3, QuestionType.JUDGE to 4), batches[1].counts)
        assertEquals(5, batches[2].xPairGroups)
        assertEquals(2, batches[3].xPairGroups)
    }

    @Test fun enforcesAntiTypoCapsAndRejectsEmpty() {
        assertTrue(runCatching { AiQuestionBatchPlanner.plan(emptyMap(), 0) }.isFailure)
        assertTrue(runCatching { AiQuestionBatchPlanner.plan(mapOf(QuestionType.SINGLE to 201), 0) }.isFailure)
        assertTrue(runCatching { AiQuestionBatchPlanner.plan(emptyMap(), 51) }.isFailure)
        assertEquals(20, AiQuestionBatchPlanner.plan(mapOf(QuestionType.SINGLE to 200), 0).size)
        assertEquals(10, AiQuestionBatchPlanner.plan(emptyMap(), 50).size)
    }

    @Test fun requiresConfirmationOnlyWhenMultiBatchAboveThreshold() {
        assertFalse(AiQuestionBatchPlanner.requiresConfirmation(mapOf(QuestionType.SINGLE to 10), 0))
        assertFalse(AiQuestionBatchPlanner.requiresConfirmation(mapOf(QuestionType.SINGLE to 20), 0))
        assertTrue(AiQuestionBatchPlanner.requiresConfirmation(mapOf(QuestionType.SINGLE to 21), 0))
        assertTrue(AiQuestionBatchPlanner.requiresConfirmation(emptyMap(), 7))
        assertFalse(AiQuestionBatchPlanner.requiresConfirmation(emptyMap(), 5))
    }

    @Test fun summarizeAvoidStemsDedupesTrimsAndCapsToLastThirty() {
        val inputs = listOf("  ", "重复题\n干", "重复题 干") + (1..35).map { "题干$it " + "字".repeat(80) }
        val result = AiQuestionBatchPlanner.summarizeAvoidStems(inputs)
        assertEquals(AiQuestionBatchPlanner.MAX_AVOID_STEMS, result.size)
        assertTrue(result.all { it.length <= AiQuestionBatchPlanner.MAX_AVOID_STEM_CHARS && !it.contains('\n') })
        assertTrue(result.last().startsWith("题干35"))
    }
}
