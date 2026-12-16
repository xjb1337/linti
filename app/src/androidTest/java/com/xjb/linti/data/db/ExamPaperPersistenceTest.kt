package com.xjb.linti.data.db

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.ExamPaperReview
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.MultiSelectRule
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionOutcome
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExamPaperPersistenceTest {
    @Test
    fun submitStoresReadablePaperExactlyOnceWithRollbackOnSnapshotFailure() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "linti-exam-paper-test.db"
        context.deleteDatabase(name)
        val database = Room.databaseBuilder(context, LintiDatabase::class.java, name).build()
        try {
            val repository = LintiRepository(database)
            database.questionBankDao().insert(QuestionBankEntity(id = 1, name = "题库", createdAt = 1, updatedAt = 1))
            listOf(1L, 2L).forEach { id ->
                database.questionDao().insert(
                    QuestionEntity(
                        id = id,
                        bankId = 1,
                        sourceNumber = id.toString(),
                        type = "SINGLE",
                        stem = "题干$id",
                        optionsJson = "[]",
                        answer = "A",
                        explanation = "",
                        sourceFileName = "test",
                        createdAt = 1,
                        updatedAt = 1,
                    ),
                )
            }
            // 考场字母与题库相反：正确答案是考场的 B
            val question = QuizQuestion(
                questionId = 1,
                bankId = 1,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "考场原题",
                options = listOf(QuestionOption("A", "原乙"), QuestionOption("B", "原甲")),
                correctAnswer = "B",
                explanation = "原解析",
                labelMap = mapOf("A" to "B", "B" to "A"),
            )
            val questions = listOf(question, question.copy(questionId = 2))
            val config = ExamConfig(singleCount = 2, durationMinutes = 5, passScore = 2.0)
            val answers = mapOf(1L to "B") // 2 未做
            val grading = Grader.grade(questions, answers, config)
            val snapshot = SessionSnapshot(
                bankId = 1,
                bankName = "题库",
                mode = PracticeMode.EXAM,
                config = config,
                questions = questions,
                answers = answers,
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                startedAt = 1_000,
                endedAt = 2_000,
                grading = grading,
            )
            val draft = ExamDraftSnapshot(
                draftId = "exam-1",
                bankId = 1,
                bankName = "题库",
                config = config,
                questions = questions,
                answers = answers,
                committedIds = emptySet(),
                flaggedIds = emptySet(),
                bookmarkedIds = emptySet(),
                currentIndex = 0,
                startedAt = 1_000,
                revision = 0,
            )
            repository.createExamDraft(draft)

            // 交卷：成绩、原卷、答题记录同事务写入
            val sessionId = repository.submitExamSession(
                snapshot,
                listOf(ExamRecord(1, 1, "A", true)), // ExamRecord.answer 已映射回题库字母
                "exam-1",
            )
            assertNull(repository.getExamDraft(1))

            // 原卷逐题与考场现场一致；未做不出现在错题里
            val review = repository.getExamPaperReview(sessionId)
            assertNotNull(review)
            assertEquals(2, review!!.questions.size)
            assertEquals("B", review.questions[0].userAnswer)
            assertEquals("B", review.questions[0].correctAnswer)
            assertEquals(QuestionOutcome.CORRECT, review.questions[0].outcome)
            assertEquals("原解析", review.questions[0].explanation)
            assertNull(review.questions[1].userAnswer)
            assertEquals(QuestionOutcome.UNANSWERED, review.questions[1].outcome)
            assertEquals(review.questions.filter { it.outcome == QuestionOutcome.WRONG }.size, 0)
            assertEquals(1, database.questionAttemptDao().getAll().size)

            // 同一场考试只能提交一次：草稿已删，再次提交必须失败且不产生新成绩/新原卷
            val duplicate = runCatching {
                repository.submitExamSession(snapshot, emptyList(), "exam-1")
            }
            assertTrue(duplicate.isFailure)
            assertEquals(1, repository.getAllSessions().size)
            assertEquals(1, database.examPaperDao().getAll().size)

            // 普通练习场次与不存在的场次都读不出试卷
            val practiceId = database.quizSessionDao().insert(
                QuizSessionEntity(
                    bankId = 1,
                    bankName = "题库",
                    mode = "SEQUENCE",
                    configJson = "{}",
                    questionIdsJson = "[]",
                    answersJson = "{}",
                    flagsJson = "[]",
                    bookmarksJson = "[]",
                    startedAt = 3_000,
                    status = "COMPLETED",
                ),
            )
            assertNull(repository.getExamPaperReview(practiceId))
            assertNull(repository.getExamPaperReview(9999L))

            // 注入快照写入失败（NaN 分值编码时抛错）：整笔回滚，草稿保留，可重试
            repository.createExamDraft(draft.copy(draftId = "exam-2"))
            val broken = snapshot.copy(
                questions = listOf(question.copy(points = Double.NaN), question.copy(questionId = 2)),
                grading = Grader.grade(
                    listOf(question.copy(points = Double.NaN), question.copy(questionId = 2)),
                    answers,
                    config,
                ),
            )
            val rollback = runCatching {
                repository.submitExamSession(broken, emptyList(), "exam-2")
            }
            assertTrue("快照写入失败应使交卷失败", rollback.isFailure)
            assertNotNull("回滚后草稿仍可续考或重试", repository.getExamDraft(1))
            assertEquals(2, repository.getAllSessions().size)
            assertEquals("失败交卷不留下半条原卷", 1, database.examPaperDao().getAll().size)

            // 重试成功：只补上这一场的一条成绩与一份原卷
            val retryId = repository.submitExamSession(snapshot.copy(startedAt = 4_000), emptyList(), "exam-2")
            assertEquals(3, repository.getAllSessions().size)
            assertEquals(2, database.examPaperDao().getAll().size)
            assertNotNull(repository.getExamPaperReview(retryId))

            // 导出 v3 备份并恢复：原卷逐题一致
            val backup = repository.exportBackupJson()
            assertTrue(backup.contains("examPapers"))
            repository.restoreBackupJson(backup)
            assertEquals(3, repository.getAllSessions().size)
            assertEquals(2, database.examPaperDao().getAll().size)
            val restored = repository.getExamPaperReview(sessionId)!!
            assertEquals(review, restored)

            // 损坏的 v3 快照：恢复报错且设备原有数据原样保留，不会清空后只恢复一半
            val corrupted = JSONObject(backup)
                .put(
                    "examPaperChunks",
                    org.json.JSONArray()
                        .put(JSONObject().put("sessionId", sessionId).put("kind", "metadata").put("ordinal", 0).put("part", 0).put("content", "不是快照内容")),
                )
                .toString()
            val damaged = runCatching { repository.restoreBackupJson(corrupted) }
            assertTrue("损坏备份必须报错", damaged.isFailure)
            assertEquals(3, repository.getAllSessions().size)
            assertEquals(1, database.questionBankDao().getAll().size)
            assertNotNull(repository.getExamPaperReview(sessionId))

            // v1/v2 旧备份恢复：旧成绩照常可看，明确没有原卷
            val legacy = """
                {
                  "version": 2,
                  "exportedAt": 10,
                  "banks": [{"id": 5, "name": "旧备份题库", "createdAt": 1, "updatedAt": 1}],
                  "questions": [],
                  "progress": [],
                  "questionAttempts": []
                }
            """.trimIndent()
            repository.restoreBackupJson(legacy)
            assertEquals(0, repository.getAllSessions().size)
            assertEquals(0, database.examPaperDao().getAll().size)
            assertNull(repository.getExamPaperReview(sessionId))

            // 删除会话级联清理原卷，不外挂到题库或题目
            database.questionBankDao().insert(QuestionBankEntity(id = 2, name = "另一题库", createdAt = 1, updatedAt = 1))
            val examId = database.quizSessionDao().insert(
                QuizSessionEntity(
                    bankId = 2,
                    bankName = "另一题库",
                    mode = "EXAM",
                    configJson = "{}",
                    questionIdsJson = "[]",
                    answersJson = "{}",
                    flagsJson = "[]",
                    bookmarksJson = "[]",
                    startedAt = 5_000,
                    status = "COMPLETED",
                ),
            )
            database.examPaperDao().insert(ExamPaperEntity(examId, ExamPaperCodec.FORMAT_VERSION, 1))
            assertEquals(1, database.examPaperDao().getAll().size)
            database.quizSessionDao().deleteAll()
            assertEquals("会话删除应级联删除原卷", 0, database.examPaperDao().getAll().size)
            assertEquals("题库仍存在", 2, database.questionBankDao().getAll().size)
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }
}
