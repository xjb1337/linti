package com.xjb.linti.data.backup

import com.xjb.linti.data.db.ExamPaperChunkEntity
import com.xjb.linti.data.db.ExamPaperEntity
import com.xjb.linti.data.db.ExamDraftChunkEntity
import com.xjb.linti.data.db.ExamDraftEntity
import com.xjb.linti.data.db.FavoriteEntity
import com.xjb.linti.data.db.ImportJobEntity
import com.xjb.linti.data.db.MasteredQuestionEntity
import com.xjb.linti.data.db.NoteEntity
import com.xjb.linti.data.db.PracticeProgressEntity
import com.xjb.linti.data.db.QuestionAttemptEntity
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.db.QuestionEntity
import com.xjb.linti.data.db.QuizSessionEntity
import com.xjb.linti.data.db.WrongItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {
    @Test
    fun `round trips exam drafts in current version`() {
        val payload = BackupPayload(
            exportedAt = 10,
            examDrafts = listOf(ExamDraftEntity("draft-1", 1, 7)),
            examDraftChunks = listOf(ExamDraftChunkEntity("draft-1", "metadata", 0, 0, "{}")),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(17, BackupCodec.CURRENT_VERSION)
        assertEquals(payload.examDrafts, decoded.examDrafts)
        assertEquals(payload.examDraftChunks, decoded.examDraftChunks)
        assertEquals(emptyList<com.xjb.linti.data.db.AiQuestionDraftEntity>(), decoded.aiQuestionDrafts)
    }

    @Test
    fun `round trips ai question drafts in v17 and defaults empty in v16`() {
        val draft = com.xjb.linti.data.db.AiQuestionDraftEntity(
            id = 5,
            bankId = 1,
            payload = """{"type":"SINGLE","stem":"草稿题干"}""",
            problemsJson = "[]",
            createdAt = 1234L,
        )
        val payload = BackupPayload(
            exportedAt = 10,
            banks = listOf(QuestionBankEntity(1, "题库甲", 10, 20, null)),
            aiQuestionDrafts = listOf(draft),
        )
        val encoded = BackupCodec.encode(payload)
        val decoded = BackupCodec.decode(encoded)
        assertEquals(listOf(draft), decoded.aiQuestionDrafts)

        val legacyJson = org.json.JSONObject(encoded).apply {
            put("version", 16)
            remove("aiQuestionDrafts")
        }
        val legacyDecoded = BackupCodec.decode(legacyJson.toString())
        assertTrue(legacyDecoded.aiQuestionDrafts.isEmpty())
    }

    @Test
    fun `round trips all local data tables including nullable fields`() {
        val payload = BackupPayload(
            exportedAt = 123456,
            banks = listOf(QuestionBankEntity(1, "题库甲", 10, 20, "备注")),
            questions = listOf(
                QuestionEntity(
                    id = 2,
                    bankId = 1,
                    sourceNumber = "1",
                    type = "SINGLE",
                    stem = "虚构题干",
                    optionsJson = """[{"label":"A","text":"甲"}]""",
                    answer = "A",
                    explanation = "虚构解析",
                    tags = null,
                    knowledgePoint = "考点",
                    confidence = 0.9,
                    needsReview = true,
                    reviewReasonsJson = """["待确认"]""",
                    sourceFileName = "a.txt",
                    rawSnippet = null,
                    createdAt = 10,
                    updatedAt = 20,
                ),
            ),
            importJobs = listOf(
                ImportJobEntity(
                    id = 3,
                    fileName = "a.txt",
                    mimeType = "text/plain",
                    kind = "txt",
                    method = "LOCAL",
                    status = "CONFIRMED",
                    recognizedCount = 1,
                    confirmedCount = 1,
                    pendingCount = 0,
                    failedCount = 0,
                    createdAt = 10,
                    targetBankId = 1,
                    warningsJson = "[]",
                ),
            ),
            favorites = listOf(FavoriteEntity(2, 30)),
            notes = listOf(NoteEntity(2, "笔记内容", 30, 40)),
            wrongItems = listOf(WrongItemEntity(2, 1, 3, 50, false, true)),
            progress = listOf(PracticeProgressEntity(1, "SEQUENCE", 5, 5, 60)),
            sessions = listOf(
                QuizSessionEntity(
                    id = 7,
                    bankId = 1,
                    bankName = "题库甲",
                    mode = "EXAM",
                    configJson = "{}",
                    questionIdsJson = "[2]",
                    answersJson = """{"2":"A"}""",
                    flagsJson = "[]",
                    bookmarksJson = "[2]",
                    startedAt = 70,
                    endedAt = 90,
                    score = 2.0,
                    passed = true,
                    statsJson = "[]",
                    status = "COMPLETED",
                    answeredCount = 1,
                    correctCount = 1,
                    wrongCount = 0,
                    unansweredCount = 0,
                ),
            ),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(1, decoded.banks.size)
        assertEquals("题库甲", decoded.banks.single().name)
        assertEquals(1, decoded.questions.size)
        assertTrue(decoded.questions.single().needsReview)
        assertEquals(1L, decoded.importJobs.single().targetBankId)
        assertEquals(1, decoded.favorites.size)
        assertEquals("笔记内容", decoded.notes.single().content)
        assertEquals(3, decoded.wrongItems.single().wrongCount)
        assertEquals(5, decoded.progress.single().currentIndex)
        assertEquals(2.0, decoded.sessions.single().score!!, 0.0)
        assertEquals(true, decoded.sessions.single().passed)
        assertNull(decoded.questions.single().tags)
        assertNull(decoded.questions.single().rawSnippet)
    }

    @Test
    fun `round trips mastered questions and mistake reason in version fifteen`() {
        val payload = BackupPayload(
            exportedAt = 1,
            banks = listOf(QuestionBankEntity(1, "题库甲", 1, 1, null)),
            questions = listOf(
                QuestionEntity(
                    id = 2, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "题干",
                    optionsJson = "[]", answer = "A", explanation = "", sourceFileName = "a.txt",
                    createdAt = 1, updatedAt = 1,
                ),
            ),
            wrongItems = listOf(WrongItemEntity(2, 1, 1, 1, false, true, mistakeReason = "CARELESS")),
            masteredQuestions = listOf(MasteredQuestionEntity(2, 5)),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals("CARELESS", decoded.wrongItems.single().mistakeReason)
        assertEquals(listOf(MasteredQuestionEntity(2, 5)), decoded.masteredQuestions)
    }

    @Test
    fun `version fourteen backups without new fields still decode`() {
        val payload = BackupPayload(
            version = 14,
            exportedAt = 1,
            banks = listOf(QuestionBankEntity(1, "题库甲", 1, 1, null)),
            questions = listOf(
                QuestionEntity(
                    id = 2, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "题干",
                    optionsJson = "[]", answer = "A", explanation = "", sourceFileName = "a.txt",
                    createdAt = 1, updatedAt = 1,
                ),
            ),
            wrongItems = listOf(WrongItemEntity(2, 1, 1, 1, false, true)),
        )

        val encoded = BackupCodec.encode(payload)
        assertFalse(encoded.contains("masteredQuestions"))
        assertFalse(encoded.contains("mistakeReason"))
        val decoded = BackupCodec.decode(encoded)
        assertTrue(decoded.masteredQuestions.isEmpty())
        assertNull(decoded.wrongItems.single().mistakeReason)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported backup version`() {
        BackupCodec.decode("""{"version":99,"exportedAt":0}""")
    }

    @Test
    fun `round trips question attempts and round started at for version two`() {
        val payload = BackupPayload(
            version = 2,
            exportedAt = 999,
            banks = listOf(QuestionBankEntity(1, "题库甲", 10, 20, null)),
            questions = listOf(
                QuestionEntity(
                    id = 2, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "题干",
                    optionsJson = "[]", answer = "A", explanation = "", tags = null,
                    knowledgePoint = null, confidence = 1.0, needsReview = false,
                    reviewReasonsJson = "[]", sourceFileName = "a.txt", rawSnippet = null,
                    createdAt = 1, updatedAt = 2,
                ),
            ),
            progress = listOf(PracticeProgressEntity(1, "SEQUENCE", 3, 2, 60, 777)),
            questionAttempts = listOf(
                QuestionAttemptEntity(
                    id = 5, questionId = 2, bankId = 1, mode = "SEQUENCE",
                    answer = "A", isCorrect = true, answeredAt = 800, sessionId = null,
                ),
                QuestionAttemptEntity(
                    id = 6, questionId = 2, bankId = 1, mode = "EXAM",
                    answer = "B", isCorrect = false, answeredAt = 900, sessionId = 42,
                ),
            ),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(2, decoded.version)
        assertEquals(2, decoded.questionAttempts.size)
        assertEquals(5L, decoded.questionAttempts[0].id)
        assertNull(decoded.questionAttempts[0].sessionId)
        assertEquals(42L, decoded.questionAttempts[1].sessionId)
        assertFalse(decoded.questionAttempts[1].isCorrect)
        assertEquals(777L, decoded.progress.single().roundStartedAt)
    }

    @Test
    fun `decodes version one backup with empty attempts and zero round started at`() {
        val v1 = """
            {
              "version": 1,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "progress": [
                {"bankId": 1, "mode": "SEQUENCE", "currentIndex": 5, "answeredCount": 5, "lastOpenedAt": 60}
              ]
            }
        """.trimIndent()

        val decoded = BackupCodec.decode(v1)

        assertEquals(1, decoded.version)
        assertTrue(decoded.questionAttempts.isEmpty())
        assertEquals(0L, decoded.progress.single().roundStartedAt)
        assertEquals(5, decoded.progress.single().answeredCount)
    }

    @Test
    fun `round trips exam paper snapshots in version three`() {
        val payload = BackupPayload(
            exportedAt = 1000,
            sessions = listOf(
                QuizSessionEntity(
                    id = 7, bankId = 1, bankName = "题库甲", mode = "EXAM", configJson = "{}",
                    questionIdsJson = "[2]", answersJson = "{}", flagsJson = "[]",
                    bookmarksJson = "[]", startedAt = 70, endedAt = 90, score = 2.0,
                    passed = true, statsJson = "[]", status = "COMPLETED",
                ),
            ),
            examPapers = listOf(ExamPaperEntity(sessionId = 7, formatVersion = 1, questionCount = 2)),
            examPaperChunks = listOf(
                ExamPaperChunkEntity(7, "metadata", 0, 0, """{"version":1,"questionCount":2}"""),
                ExamPaperChunkEntity(7, "question", 0, 0, """{"questionId":2}"""),
                ExamPaperChunkEntity(7, "question", 1, 0, """{"questionId":3}"""),
            ),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(BackupCodec.CURRENT_VERSION, decoded.version)
        assertEquals(1, decoded.examPapers.size)
        assertEquals(1, decoded.examPapers.single().formatVersion)
        assertEquals(2, decoded.examPapers.single().questionCount)
        assertEquals(3, decoded.examPaperChunks.size)
        assertEquals("""{"version":1,"questionCount":2}""", decoded.examPaperChunks.first().content)
    }

    @Test
    fun `decodes version two backup without exam papers`() {
        val v2 = """
            {
              "version": 2,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "progress": [],
              "questionAttempts": []
            }
        """.trimIndent()

        val decoded = BackupCodec.decode(v2)

        assertEquals(2, decoded.version)
        assertTrue(decoded.examPapers.isEmpty())
        assertTrue(decoded.examPaperChunks.isEmpty())
    }

    @Test
    fun `version three accepts explicit empty paper arrays`() {
        val v3 = """
            {
              "version": 3,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "progress": [],
              "questionAttempts": [],
              "examPapers": [],
              "examPaperChunks": []
            }
        """.trimIndent()

        val decoded = BackupCodec.decode(v3)

        assertEquals(3, decoded.version)
        assertTrue(decoded.examPapers.isEmpty())
        assertTrue(decoded.examPaperChunks.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `version three without exam papers array is rejected`() {
        BackupCodec.decode(
            """
            {
              "version": 3,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "examPaperChunks": []
            }
            """.trimIndent(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `version three with non array examPaperChunks is rejected`() {
        BackupCodec.decode(
            """
            {
              "version": 3,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "examPapers": [],
              "examPaperChunks": {"0": "不是数组"}
            }
            """.trimIndent(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `paper chunk missing content is rejected instead of defaulted`() {
        BackupCodec.decode(
            """
            {
              "version": 3,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "examPapers": [{"sessionId": 7, "formatVersion": 1, "questionCount": 1}],
              "examPaperChunks": [
                {"sessionId": 7, "kind": "metadata", "ordinal": 0, "part": 0}
              ]
            }
            """.trimIndent(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `paper chunk missing ordinal is rejected instead of defaulted`() {
        BackupCodec.decode(
            """
            {
              "version": 3,
              "exportedAt": 10,
              "banks": [],
              "questions": [],
              "examPapers": [{"sessionId": 7, "formatVersion": 1, "questionCount": 1}],
              "examPaperChunks": [
                {"sessionId": 7, "kind": "metadata", "part": 0, "content": "{}"}
              ]
            }
            """.trimIndent(),
        )
    }

    @Test
    fun `paper array elements that are not objects are rejected without skipping`() {
        val invalidElements = mapOf(
            "null" to """[null]""",
            "字符串" to """["字符串"]""",
            "数字" to """[42]""",
            "嵌套数组" to """[[{"sessionId": 7}]]""",
        )
        for ((label, invalidArray) in invalidElements) {
            for (arrayKey in listOf("examPapers", "examPaperChunks")) {
                val papersArray = if (arrayKey == "examPapers") invalidArray else "[]"
                val chunksArray = if (arrayKey == "examPaperChunks") invalidArray else "[]"
                val json = """
                    {
                      "version": 3,
                      "exportedAt": 10,
                      "banks": [],
                      "questions": [],
                      "examPapers": $papersArray,
                      "examPaperChunks": $chunksArray
                    }
                """.trimIndent()
                val rejected = runCatching { BackupCodec.decode(json) }
                assertTrue("$arrayKey 的 $label 元素应拒绝恢复", rejected.isFailure)
                val error = rejected.exceptionOrNull()
                assertTrue(
                    "$arrayKey 的 $label 元素应报「不是 JSON 对象」，实际：${error?.message}",
                    error?.message?.contains("不是 JSON 对象") == true,
                )
            }
        }
    }

    @Test
    fun `rejects non finite double fields in backup json`() {
        val payload = BackupPayload(
            exportedAt = 10,
            banks = listOf(QuestionBankEntity(1, "题库甲", 1, 1)),
            questions = listOf(
                QuestionEntity(
                    id = 2, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = "题干",
                    optionsJson = "[]", answer = "A", explanation = "", sourceFileName = "a.txt",
                    createdAt = 1, updatedAt = 1, confidence = 0.8,
                ),
            ),
            sessions = listOf(
                QuizSessionEntity(
                    id = 7, bankId = 1, bankName = "题库甲", mode = "EXAM", configJson = "{}",
                    questionIdsJson = "[2]", answersJson = "{}", flagsJson = "[]", bookmarksJson = "[]",
                    startedAt = 10, endedAt = 20, score = 10.0, passed = true, statsJson = "[]", status = "COMPLETED",
                ),
            ),
        )
        val encoded = BackupCodec.encode(payload)
        val badConfidence = encoded.replace("\"confidence\":0.8", "\"confidence\":\"NaN\"")
        assertTrue(runCatching { BackupCodec.decode(badConfidence) }.isFailure)
        val badScore = encoded.replace("\"score\":10.0", "\"score\":\"Infinity\"")
            .replace("\"score\":10,", "\"score\":\"Infinity\",")
            .replace("\"score\":10}", "\"score\":\"Infinity\"}")
        assertTrue(runCatching { BackupCodec.decode(badScore) }.isFailure)
    }

    @Test
    fun `stream writer preserves quotes backslashes controls and supplementary unicode`() {
        val stem = "引号\" 反斜杠\\ 换行\n 制表\t 控制\u0001 emoji🙂"
        val payload = BackupPayload(
            exportedAt = 10,
            banks = listOf(QuestionBankEntity(1, "题库甲", 1, 1)),
            questions = listOf(
                QuestionEntity(
                    id = 2, bankId = 1, sourceNumber = "1", type = "SINGLE", stem = stem,
                    optionsJson = "[]", answer = "A", explanation = "", sourceFileName = "a.txt",
                    createdAt = 1, updatedAt = 1,
                ),
            ),
        )

        val decoded = BackupCodec.decode(BackupCodec.encode(payload))

        assertEquals(stem, decoded.questions.single().stem)
    }
}
