package com.xjb.linti.ui.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.QuestionGroupEntity
import com.xjb.linti.data.db.WrongItemEntity
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionDisplayType
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class QuizBookmarkAndSetupTest {
    private lateinit var fixture: QuizToggleTestFixture

    @Before
    fun setUp() = runBlocking {
        fixture = QuizToggleTestFixture()
        fixture.setup()
    }

    @After
    fun tearDown() = fixture.close()

    @Test
    fun allSixPracticeEntryPointsPopulateBookmarkedIds() = runBlocking {
        val repo = fixture.container.repository
        repo.toggleFavorite(1L, 100L)
        repo.toggleFavorite(3L, 101L)
        fixture.db.wrongItemDao().upsert(WrongItemEntity(1L, 1L, 1, 200L, false, true))
        fixture.db.wrongItemDao().upsert(WrongItemEntity(2L, 1L, 1, 201L, false, true))

        // 1. startFavoriteQuiz (single bank & cross-bank)
        assertTrue(fixture.viewModel.startFavoriteQuiz(bankId = 1L).started)
        assertEquals(setOf(1L, 3L), fixture.viewModel.quizState.value.bookmarkedIds)
        assertTrue(fixture.viewModel.quizState.value.currentBookmarked)

        assertTrue(fixture.viewModel.startFavoriteQuiz(bankId = null).started)
        assertEquals(setOf(1L, 3L), fixture.viewModel.quizState.value.bookmarkedIds)

        // 2. startWrongQuiz
        assertTrue(fixture.viewModel.startWrongQuiz(bankId = 1L).started)
        assertEquals(setOf(1L), fixture.viewModel.quizState.value.bookmarkedIds)

        // 3. startWrongQuestionIdsQuiz
        assertTrue(fixture.viewModel.startWrongQuestionIdsQuiz(1L, "虚构题库", listOf(1L, 2L)).started)
        assertEquals(setOf(1L), fixture.viewModel.quizState.value.bookmarkedIds)

        // 4. startTopicQuiz
        assertTrue(fixture.viewModel.startTopicQuiz(setOf(1L), setOf(QuestionType.MULTI), 3).started)
        assertEquals(setOf(1L, 3L), fixture.viewModel.quizState.value.bookmarkedIds)

        // 5. startTopicQuizByDisplayType
        assertTrue(
            fixture.viewModel.startTopicQuizByDisplayType(
                setOf(1L),
                setOf(QuestionDisplayType.MULTI),
                3,
            ).started,
        )
        assertEquals(setOf(1L, 3L), fixture.viewModel.quizState.value.bookmarkedIds)

        // 6. startWeakPointQuiz
        assertTrue(fixture.viewModel.startWeakPointQuiz(bankId = 1L, type = QuestionType.MULTI, maxCount = 3).started)
        assertEquals(setOf(1L, 3L), fixture.viewModel.quizState.value.bookmarkedIds)
    }

    @Test
    fun examAndTopicSetupSubtractMasteredQuestionsAndAvoidPassScoreDeadlock() = runBlocking {
        val repo = fixture.container.repository
        repo.markQuestionMastered(1L, 100L)
        repo.markQuestionMastered(2L, 101L)

        val examSetup = fixture.viewModel.examSetupData(1L)
        assertEquals(1, examSetup.countAvailable(QuestionDisplayType.MULTI))
        assertEquals(1, examSetup.config.multiCount)
        assertTrue(examSetup.config.passScore <= examSetup.config.totalPoints)
        assertEquals(2, fixture.viewModel.skippedMasteredExamCount(1L))

        val started = fixture.viewModel.startExam(1L, examSetup.config)
        assertTrue(started.message ?: "", started.started)

        val topicSetup = fixture.viewModel.topicSetupData()
        assertEquals(listOf(3L), topicSetup.questions.map { it.id })

        // 关闭跳过已斩题后，恢复为全部 3 题
        fixture.container.quizPreferences.setSkipMasteredInPractice(false)
        assertEquals(3, fixture.viewModel.examSetupData(1L).countAvailable(QuestionDisplayType.MULTI))
        assertEquals(0, fixture.viewModel.skippedMasteredExamCount(1L))
        assertEquals(3, fixture.viewModel.topicSetupData().questions.size)
    }

    @Test
    fun topicDrawWarningIsPropagatedToQuizStartResult() = runBlocking {
        val groupId = fixture.db.questionGroupDao().insert(
            QuestionGroupEntity(
                bankId = 1L,
                groupType = "SHARED_STEM",
                sharedStem = "共用病例题干",
                sharedOptionsJson = "[]",
                createdAt = 10L,
            ),
        )
        // 清空原题并插入 1 组 3 题的题组 + 1 道散题，共 4 题；抽 2 题时题组放不下，只能抽 1 题并产生 warning
        fixture.db.questionDao().deleteByBank(1L)
        (10L..12L).forEachIndexed { idx, id ->
            fixture.db.questionDao().insert(
                QuestionEntity(
                    id = id,
                    bankId = 1L,
                    sourceNumber = "$id",
                    type = "SINGLE",
                    stem = "组题 $id",
                    optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                    answer = "A",
                    explanation = "",
                    sourceFileName = "t",
                    createdAt = id,
                    updatedAt = id,
                    groupId = groupId,
                    groupOrder = idx,
                ),
            )
        }
        fixture.db.questionDao().insert(
            QuestionEntity(
                id = 20L,
                bankId = 1L,
                sourceNumber = "20",
                type = "SINGLE",
                stem = "散题 20",
                optionsJson = """[{"label":"A","text":"甲"},{"label":"B","text":"乙"}]""",
                answer = "A",
                explanation = "",
                sourceFileName = "t",
                createdAt = 20L,
                updatedAt = 20L,
            ),
        )

        val result = fixture.viewModel.startTopicQuizByDisplayType(
            bankIds = setOf(1L),
            displayTypes = setOf(QuestionDisplayType.SINGLE),
            count = 2,
        )
        assertTrue(result.started)
        assertEquals(1, fixture.viewModel.quizState.value.questions.size)
        assertTrue(result.warnings.any { it.contains("保持题组完整") })
    }

    @Test
    fun relatedQuestionsCacheAndStudySummaryUseLightweightPaths() = runBlocking {
        fixture.db.questionDao().update(
            fixture.db.questionDao().getById(1L)!!.copy(knowledgePoint = "心血管"),
        )
        fixture.db.questionDao().update(
            fixture.db.questionDao().getById(2L)!!.copy(knowledgePoint = "心血管"),
        )
        fixture.db.questionDao().update(
            fixture.db.questionDao().getById(3L)!!.copy(stem = "完全无关的光学折射问题"),
        )

        assertNull(fixture.viewModel.peekCachedRelatedQuestionIds(1L))
        val first = fixture.viewModel.findRelatedQuestionIds(1L)
        assertEquals(listOf(2L), first)
        assertEquals(listOf(2L), fixture.viewModel.peekCachedRelatedQuestionIds(1L))

        // 触发数据变更后缓存按 syncRevision 自动失效
        fixture.container.repository.markQuestionMastered(2L, 500L)
        assertNull(fixture.viewModel.peekCachedRelatedQuestionIds(1L))
        assertEquals(emptyList<Long>(), fixture.viewModel.findRelatedQuestionIds(1L))

        // studySummary 计数走 SQL 且排除已斩错题
        fixture.db.wrongItemDao().upsert(WrongItemEntity(1L, 1L, 1, 200L, false, true))
        fixture.db.wrongItemDao().upsert(WrongItemEntity(2L, 1L, 1, 201L, false, true))
        val summary = fixture.viewModel.studySummary()
        assertEquals(3, summary.totalQuestions)
        assertEquals(1, summary.pendingWrong)
    }

    @Test
    fun importDraftDebounceCoalescesAndFlushesOnLeaveWithoutResurrectingDeleted() = runBlocking {
        val repo = fixture.container.repository
        val jobId = repo.insertImportReview(
            ImportJob(
                fileName = "draft.txt",
                mimeType = "text/plain",
                kind = "TXT",
                method = ImportMethod.LOCAL_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 1,
                pendingCount = 0,
                failedCount = 0,
                createdAt = 100L,
            ),
            com.xjb.linti.data.db.ImportReviewSnapshot(
                fileName = "draft.txt",
                method = ImportMethod.LOCAL_ONLY,
                kind = null,
                drafts = listOf(
                    DraftQuestion(
                        sourceNumber = "1",
                        type = QuestionType.SINGLE,
                        stem = "初始题干",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                    ),
                ),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = 1L,
                newBankName = "",
            ),
        )
        assertTrue(fixture.viewModel.openImportJobForReview(jobId))
        val base = fixture.viewModel.importState.value.drafts.single()
        repeat(5) { idx ->
            fixture.viewModel.updateImportDraft(0, base.copy(stem = "防抖题干 $idx"))
        }
        // 离开校对页应立即触发 flush 落盘最新一次编辑
        fixture.viewModel.onReviewScreenLeft()
        var savedStem: String? = null
        repeat(30) {
            val lookup = repo.lookupImportReviewDraft(jobId)
            if (lookup is com.xjb.linti.data.db.ImportReviewDraftLookup.Available) {
                savedStem = lookup.snapshot.drafts.single().stem
                if (savedStem == "防抖题干 4") return@repeat
            }
            delay(30)
        }
        assertEquals("防抖题干 4", savedStem)

        // 重新打开后编辑并立即删除，不应被防抖写回复活
        assertTrue(fixture.viewModel.openImportJobForReview(jobId))
        fixture.viewModel.updateImportDraft(0, base.copy(stem = "将被删除"))
        fixture.viewModel.deleteImportJob(jobId)
        delay(550)
        val afterDelete = repo.lookupImportReviewDraft(jobId)
        assertTrue(afterDelete is com.xjb.linti.data.db.ImportReviewDraftLookup.Missing)
        assertNotNull(afterDelete)
    }
}
