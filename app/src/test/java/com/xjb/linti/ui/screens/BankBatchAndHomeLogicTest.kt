package com.xjb.linti.ui.screens

import com.xjb.linti.data.repo.BankQuestionSummary
import com.xjb.linti.domain.BankSummary
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankBatchAndHomeLogicTest {
    private fun summary(
        id: Long,
        needsReview: Boolean = false,
        isWrong: Boolean = false,
        isFavorite: Boolean = false,
        isAnswered: Boolean = true,
    ) = BankQuestionSummary(
        id = id,
        bankId = 1L,
        sourceNumber = id.toString(),
        type = QuestionType.SINGLE,
        stem = "虚构题干$id",
        chapterId = null,
        chapterName = null,
        needsReview = needsReview,
        isAnswered = isAnswered,
        isWrongPending = isWrong,
        isFavorite = isFavorite,
    )

    @Test
    fun filterCountsAndRangeSelectionCoverBatchActions() {
        val items = listOf(
            summary(1, needsReview = true, isAnswered = false),
            summary(2, isWrong = true, isFavorite = true),
            summary(3, needsReview = true),
            summary(4, isAnswered = false),
        )
        val counts = bankQuestionFilterCounts(items, masteredIds = setOf(2L, 4L))
        assertEquals(4, counts[BankQuestionFilter.ALL])
        assertEquals(2, counts[BankQuestionFilter.UNANSWERED])
        assertEquals(1, counts[BankQuestionFilter.WRONG])
        assertEquals(1, counts[BankQuestionFilter.FAVORITE])
        assertEquals(2, counts[BankQuestionFilter.NEEDS_REVIEW])
        assertEquals(2, counts[BankQuestionFilter.MASTERED])

        val ordered = listOf(1L, 2L, 3L, 4L, 5L)
        assertEquals(setOf(2L, 3L, 4L, 5L), expandSelectionToRange(ordered, setOf(2L, 5L)))
        assertEquals(setOf(1L, 2L), expandSelectionToRange(ordered, setOf(2L, 1L)))
        assertEquals(setOf(3L), expandSelectionToRange(ordered, setOf(3L)))
        assertEquals(setOf(99L), expandSelectionToRange(ordered, setOf(99L)))
    }

    @Test
    fun bankSwitcherFiltersInRealtimeAndPinsFirst() {
        fun bank(id: Long, name: String) = BankSummary(
            id = id,
            name = name,
            note = null,
            createdAt = 1L,
            updatedAt = 1L,
            questionCount = 10,
            wrongCount = 0,
            sequenceAnsweredCount = 2,
            pendingWrongCount = 0,
            correctedWrongCount = 0,
            favoriteCount = 0,
            noteCount = 0,
            sequenceIndex = 2,
            lastOpenedAt = null,
        )
        val banks = listOf(bank(1, "数学"), bank(2, "英语阅读"), bank(3, "数学分析"), bank(4, "政治"))
        val groups = buildBankSwitcherGroups(banks, pinnedIds = setOf(3L), query = "数学")
        assertEquals(listOf("置顶", "全部题库"), groups.map { it.title })
        assertEquals(listOf(3L), groups[0].banks.map { it.id })
        assertEquals(listOf(1L), groups[1].banks.map { it.id })

        val all = buildBankSwitcherGroups(banks, pinnedIds = setOf(2L), query = " ")
        assertEquals(listOf(2L), all.first().banks.map { it.id })
        assertEquals(listOf(4L, 1L, 3L), all.last().banks.map { it.id })
        assertTrue(buildBankSwitcherGroups(banks, emptySet(), "不存在").isEmpty())
    }

    @Test
    fun scratchpadEmphasisFollowsQuestionTypeAndCalculationStem() {
        fun question(
            type: QuestionType,
            stem: String,
            groupType: QuestionGroupType? = null,
        ) = QuizQuestion(
            questionId = 1L,
            bankId = 1L,
            sourceNumber = "1",
            type = type,
            stem = stem,
            options = emptyList(),
            correctAnswer = "",
            explanation = "",
            groupType = groupType,
        )

        assertTrue(shouldEmphasizeScratchpad(question(QuestionType.FILL, "填空")))
        assertTrue(shouldEmphasizeScratchpad(question(QuestionType.ESSAY, "论述")))
        assertTrue(shouldEmphasizeScratchpad(question(QuestionType.MULTI, "配对", QuestionGroupType.SHARED_OPTIONS)))
        assertTrue(shouldEmphasizeScratchpad(question(QuestionType.SINGLE, "已知 x，求 2 + 3 的值")))
        assertFalse(shouldEmphasizeScratchpad(question(QuestionType.JUDGE, "地球是圆的")))
        assertFalse(shouldEmphasizeScratchpad(null))
    }

    @Test
    fun quizSheetToolsFormSymmetricGridForPracticeAndExam() {
        assertEquals(4, quizSheetGridColumns(1.0f))
        assertEquals(4, quizSheetGridColumns(1.34f))
        assertEquals(3, quizSheetGridColumns(1.35f))

        val practiceTools = quizSheetToolIds(
            isExam = false,
            hasCurrentQuestion = true,
            canOpenNote = true,
            canRetry = true,
            canEdit = true,
            canToggleEyeCare = true,
            canOpenShortcuts = true,
        )
        assertEquals(
            listOf(
                QuizToolActionId.SCRATCHPAD,
                QuizToolActionId.NOTE,
                QuizToolActionId.FLAG,
                QuizToolActionId.MASTERED,
                QuizToolActionId.RETRY,
                QuizToolActionId.EDIT,
                QuizToolActionId.EYE_CARE,
                QuizToolActionId.SHORTCUTS,
            ),
            practiceTools,
        )

        val examTools = quizSheetToolIds(
            isExam = true,
            hasCurrentQuestion = true,
            canOpenNote = true,
            canRetry = true,
            canEdit = true,
            canToggleEyeCare = true,
            canOpenShortcuts = true,
        )
        assertEquals(
            listOf(
                QuizToolActionId.SCRATCHPAD,
                QuizToolActionId.FLAG,
                QuizToolActionId.EYE_CARE,
                QuizToolActionId.SHORTCUTS,
            ),
            examTools,
        )

        val practiceWithoutQuestion = quizSheetToolIds(
            isExam = false,
            hasCurrentQuestion = false,
            canOpenNote = false,
            canRetry = false,
            canEdit = true,
            canToggleEyeCare = false,
            canOpenShortcuts = true,
        )
        assertEquals(
            listOf(
                QuizToolActionId.SCRATCHPAD,
                QuizToolActionId.FLAG,
                QuizToolActionId.MASTERED,
                QuizToolActionId.SHORTCUTS,
            ),
            practiceWithoutQuestion,
        )
    }

    @Test
    fun homeSecondaryGridCountBadgeFormatsZeroAndOverflow() {
        assertEquals(null, formatGridCountBadge(-1))
        assertEquals(null, formatGridCountBadge(0))
        assertEquals("1", formatGridCountBadge(1))
        assertEquals("99", formatGridCountBadge(99))
        assertEquals("99+", formatGridCountBadge(100))
    }
}
