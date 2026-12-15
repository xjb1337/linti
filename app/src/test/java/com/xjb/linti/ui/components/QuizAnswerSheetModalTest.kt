package com.xjb.linti.ui.components

import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import com.xjb.linti.ui.QuizUiState
import org.junit.Assert.assertEquals
import org.junit.Test

class QuizAnswerSheetModalTest {

    private fun sampleQuestion(
        id: Long,
        type: QuestionType = QuestionType.SINGLE,
    ): QuizQuestion = QuizQuestion(
        questionId = id,
        bankId = 1L,
        sourceNumber = id.toString(),
        type = type,
        stem = "题干 $id",
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        correctAnswer = "A",
        explanation = "解析 $id",
    )

    @Test
    fun practiceFiltersAndStatesWorkAsExpected() {
        assertEquals(
            listOf(
                AnswerSheetFilter.ALL,
                AnswerSheetFilter.UNANSWERED,
                AnswerSheetFilter.WRONG,
                AnswerSheetFilter.FLAGGED,
            ),
            availableAnswerSheetFilters(isExam = false),
        )

        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(sampleQuestion(1), sampleQuestion(2), sampleQuestion(3), sampleQuestion(4)),
            answers = mapOf(1L to "A", 2L to "B", 3L to "A"),
            committedIds = setOf(1L, 2L, 3L),
            answerViewedIds = setOf(3L),
            flaggedIds = setOf(2L),
            bookmarkedIds = setOf(4L),
            currentIndex = 1,
        )
        val outcomes = mapOf(
            1L to QuestionOutcome.CORRECT,
            2L to QuestionOutcome.WRONG,
            3L to QuestionOutcome.CORRECT,
            4L to QuestionOutcome.UNANSWERED,
        )

        val entries = buildAnswerSheetEntries(quiz) { outcomes[it] ?: QuestionOutcome.UNANSWERED }
        assertEquals(AnswerSheetCellState.CORRECT, entries[0].state)
        assertEquals(AnswerSheetCellState.WRONG, entries[1].state)
        assertEquals(true, entries[1].current)
        // 背题看答案后答对不计为纯答对，归入已答
        assertEquals(AnswerSheetCellState.ANSWERED, entries[2].state)
        assertEquals(AnswerSheetCellState.UNANSWERED, entries[3].state)

        assertEquals(4, countAnswerSheetFilter(entries, AnswerSheetFilter.ALL))
        assertEquals(listOf(4L), filterAnswerSheetEntries(entries, AnswerSheetFilter.UNANSWERED).map { it.questionId })
        assertEquals(listOf(2L), filterAnswerSheetEntries(entries, AnswerSheetFilter.WRONG).map { it.questionId })
        // 练习模式已标星/标记同时包含 flagged 和 bookmarked
        assertEquals(listOf(2L, 4L), filterAnswerSheetEntries(entries, AnswerSheetFilter.FLAGGED).map { it.questionId })
    }

    @Test
    fun examFiltersHideCorrectnessUnlessImmediateFeedbackEnabled() {
        assertEquals(
            listOf(
                AnswerSheetFilter.ALL,
                AnswerSheetFilter.EXAM_UNANSWERED,
                AnswerSheetFilter.EXAM_ANSWERED,
                AnswerSheetFilter.EXAM_FLAGGED,
            ),
            availableAnswerSheetFilters(isExam = true),
        )

        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.EXAM,
            config = ExamConfig(showAnswerAfterAnswer = false),
            questions = listOf(sampleQuestion(1), sampleQuestion(2), sampleQuestion(3)),
            answers = mapOf(1L to "A", 2L to "B"),
            committedIds = setOf(1L, 2L),
            flaggedIds = setOf(2L),
            bookmarkedIds = setOf(3L),
            currentIndex = 0,
        )

        val entries = buildAnswerSheetEntries(quiz) { QuestionOutcome.WRONG }
        assertEquals(AnswerSheetCellState.ANSWERED, entries[0].state)
        assertEquals(AnswerSheetCellState.ANSWERED, entries[1].state)
        assertEquals(AnswerSheetCellState.UNANSWERED, entries[2].state)

        assertEquals(listOf(3L), filterAnswerSheetEntries(entries, AnswerSheetFilter.EXAM_UNANSWERED).map { it.questionId })
        assertEquals(listOf(1L, 2L), filterAnswerSheetEntries(entries, AnswerSheetFilter.EXAM_ANSWERED).map { it.questionId })
        assertEquals(listOf(2L), filterAnswerSheetEntries(entries, AnswerSheetFilter.EXAM_FLAGGED).map { it.questionId })
    }

    @Test
    fun insertNoteQuickTagFormatsAndDeduplicates() {
        assertEquals("#易混点 ", insertNoteQuickTag("", "#易混点"))
        assertEquals("已有内容\n#必背口诀 ", insertNoteQuickTag("已有内容", "#必背口诀"))
        assertEquals("#易混点 #高频考点 ", insertNoteQuickTag("#易混点 ", "#高频考点"))
        assertEquals("已有 #审题陷阱 内容", insertNoteQuickTag("已有 #审题陷阱 内容", "#审题陷阱"))
    }

    @Test
    fun questionTypeSectionTitleCoversAllQuestionTypes() {
        assertEquals(
            mapOf(
                QuestionType.SINGLE to "单选题",
                QuestionType.MULTI to "多选题",
                QuestionType.JUDGE to "判断题",
                QuestionType.FILL to "填空题",
                QuestionType.ESSAY to "简答题",
            ),
            QuestionType.entries.associateWith { questionTypeSectionTitle(it) },
        )
    }

    @Test
    fun groupAnswerSheetEntriesByTypeFollowsStandardOrderSkipsEmptyAndPreservesIndices() {
        assertEquals(emptyList<AnswerSheetTypeSection>(), groupAnswerSheetEntriesByType(emptyList()))

        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(
                sampleQuestion(101L, QuestionType.ESSAY),
                sampleQuestion(102L, QuestionType.SINGLE),
                sampleQuestion(103L, QuestionType.JUDGE),
                sampleQuestion(104L, QuestionType.SINGLE),
                sampleQuestion(105L, QuestionType.MULTI),
            ),
            currentIndex = 2,
        )

        val entries = buildAnswerSheetEntries(quiz) { QuestionOutcome.UNANSWERED }
        assertEquals(
            listOf(
                QuestionType.ESSAY,
                QuestionType.SINGLE,
                QuestionType.JUDGE,
                QuestionType.SINGLE,
                QuestionType.MULTI,
            ),
            entries.map { it.type },
        )

        val sections = groupAnswerSheetEntriesByType(entries)
        assertEquals(
            listOf(QuestionType.SINGLE, QuestionType.MULTI, QuestionType.JUDGE, QuestionType.ESSAY),
            sections.map { it.type },
        )
        assertEquals(
            listOf("单选题", "多选题", "判断题", "简答题"),
            sections.map { it.title },
        )
        assertEquals(listOf(1, 3), sections[0].entries.map { it.index })
        assertEquals(listOf(102L, 104L), sections[0].entries.map { it.questionId })
        assertEquals(listOf(4), sections[1].entries.map { it.index })
        assertEquals(listOf(2), sections[2].entries.map { it.index })
        assertEquals(listOf(0), sections[3].entries.map { it.index })
    }

    @Test
    fun groupAnswerSheetEntriesByTypeUpdatesWithFilters() {
        val quiz = QuizUiState(
            active = true,
            mode = PracticeMode.SEQUENCE,
            questions = listOf(
                sampleQuestion(1L, QuestionType.SINGLE),
                sampleQuestion(2L, QuestionType.SINGLE),
                sampleQuestion(3L, QuestionType.MULTI),
                sampleQuestion(4L, QuestionType.JUDGE),
                sampleQuestion(5L, QuestionType.FILL),
            ),
            answers = mapOf(1L to "A", 2L to "B", 3L to "A"),
            committedIds = setOf(1L, 2L, 3L),
            flaggedIds = setOf(2L),
            bookmarkedIds = setOf(5L),
            currentIndex = 0,
        )
        val outcomes = mapOf(
            1L to QuestionOutcome.CORRECT,
            2L to QuestionOutcome.WRONG,
            3L to QuestionOutcome.WRONG,
            4L to QuestionOutcome.UNANSWERED,
            5L to QuestionOutcome.UNANSWERED,
        )
        val entries = buildAnswerSheetEntries(quiz) { outcomes[it] ?: QuestionOutcome.UNANSWERED }

        val wrongSections = groupAnswerSheetEntriesByType(
            filterAnswerSheetEntries(entries, AnswerSheetFilter.WRONG),
        )
        assertEquals(listOf(QuestionType.SINGLE, QuestionType.MULTI), wrongSections.map { it.type })
        assertEquals(listOf(1), wrongSections[0].entries.map { it.index })
        assertEquals(listOf(2), wrongSections[1].entries.map { it.index })

        val unansweredSections = groupAnswerSheetEntriesByType(
            filterAnswerSheetEntries(entries, AnswerSheetFilter.UNANSWERED),
        )
        assertEquals(listOf(QuestionType.JUDGE, QuestionType.FILL), unansweredSections.map { it.type })
        assertEquals(listOf(3), unansweredSections[0].entries.map { it.index })
        assertEquals(listOf(4), unansweredSections[1].entries.map { it.index })

        val flaggedSections = groupAnswerSheetEntriesByType(
            filterAnswerSheetEntries(entries, AnswerSheetFilter.FLAGGED),
        )
        assertEquals(listOf(QuestionType.SINGLE, QuestionType.FILL), flaggedSections.map { it.type })
        assertEquals(listOf(1), flaggedSections[0].entries.map { it.index })
        assertEquals(listOf(4), flaggedSections[1].entries.map { it.index })
    }
}
