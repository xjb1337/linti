package com.xjb.linti.data.db

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.repo.ExamRecord
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.data.repo.SessionSnapshot
import com.xjb.linti.domain.ExamConfig
import com.xjb.linti.domain.Grader
import com.xjb.linti.domain.PracticeMode
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.domain.QuizQuestion
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExamDraftBackupRestoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Environment(
        val db: LintiDatabase,
        val store: QuestionImageStore,
        val repo: LintiRepository,
        val directory: File,
    ) {
        fun close() = db.close()
    }

    private fun newEnvironment(name: String): Environment {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = tempFolder.newFolder("$name-images")
        val store = QuestionImageStore(directory)
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        return Environment(db, store, LintiRepository(db, store), directory)
    }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            .toByteArray()
            .also { bitmap.recycle() }
    }

    private fun archive(entries: Map<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private fun entries(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes())
                zip.closeEntry()
            }
        }
    }

    @Test
    fun `restores resumes and submits exam draft after question deletion move or bank clear`() = runBlocking {
        for (variant in listOf("DELETE", "MOVE", "CLEAR")) {
            val source = newEnvironment("source-$variant")
            val destination = newEnvironment("destination-$variant")
            try {
                val bankA = source.repo.createBank("考试题库 A", now = 10L)
                val bankB = source.repo.createBank("考试题库 B", now = 10L)
                val picture = source.store.import(ByteArrayInputStream(png(Color.RED)))
                val q1 = source.repo.saveQuestion(
                    Question(
                        bankId = bankA,
                        sourceNumber = "1",
                        type = QuestionType.SINGLE,
                        stem = "原始题干一",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        explanation = "原始解析一",
                        sourceFileName = "exam.txt",
                        images = listOf(picture),
                        createdAt = 20L,
                        updatedAt = 20L,
                    ),
                )
                val q2 = source.repo.saveQuestion(
                    Question(
                        bankId = bankA,
                        sourceNumber = "2",
                        type = QuestionType.SINGLE,
                        stem = "原始题干二",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        explanation = "原始解析二",
                        sourceFileName = "exam.txt",
                        createdAt = 21L,
                        updatedAt = 21L,
                    ),
                )
                val quizQ1 = QuizQuestion(
                    questionId = q1,
                    bankId = bankA,
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "原始题干一",
                    options = listOf(QuestionOption("A", "乙"), QuestionOption("B", "甲")),
                    correctAnswer = "B",
                    explanation = "原始解析一",
                    points = 2.0,
                    labelMap = mapOf("A" to "B", "B" to "A"),
                    images = listOf(picture),
                )
                val quizQ2 = QuizQuestion(
                    questionId = q2,
                    bankId = bankA,
                    sourceNumber = "2",
                    type = QuestionType.SINGLE,
                    stem = "原始题干二",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    correctAnswer = "A",
                    explanation = "原始解析二",
                    points = 2.0,
                )
                val config = ExamConfig(
                    singleCount = 2,
                    singlePoints = 2.0,
                    durationMinutes = 30,
                    passScore = 2.0,
                )
                val snapshot = ExamDraftSnapshot(
                    draftId = "draft-${variant.lowercase()}",
                    bankId = bankA,
                    bankName = "考试题库 A",
                    config = config,
                    questions = listOf(quizQ1, quizQ2),
                    answers = mapOf(q1 to "B", q2 to "A"),
                    committedIds = setOf(q1),
                    flaggedIds = setOf(q2),
                    bookmarkedIds = setOf(q1),
                    currentIndex = 1,
                    startedAt = 123L,
                    revision = 7L,
                )
                val stalePicture = picture.copy(fileName = "a".repeat(64) + ".png")
                val staleSnapshot = snapshot.copy(
                    questions = listOf(quizQ1.copy(images = listOf(stalePicture)), quizQ2),
                )
                val failure = runCatching { source.repo.createExamDraft(staleSnapshot) }.exceptionOrNull()
                assertTrue("丢失题图时不能创建不可备份的草稿", failure is IllegalArgumentException)
                assertFalse(source.repo.hasExamDraft(bankA))
                source.repo.createExamDraft(snapshot)
                source.store.release(picture)
                when (variant) {
                    "DELETE" -> source.repo.deleteQuestions(setOf(q1))
                    "MOVE" -> source.repo.moveQuestionsToBank(setOf(q1), bankB, now = 50L)
                    "CLEAR" -> source.repo.deleteQuestionsInBank(bankA)
                }
                source.repo.cleanImages()
                assertTrue("草稿题图必须仍存在: $variant", source.store.file(picture).isFile)

                val zip = ByteArrayOutputStream().also { source.repo.exportBackup(it, now = 100L) }.toByteArray()

                val sentinelBank = destination.repo.createBank("哨兵题库", now = 1L)
                destination.repo.saveQuestion(
                    Question(
                        bankId = sentinelBank,
                        sourceNumber = "S",
                        type = QuestionType.JUDGE,
                        stem = "哨兵题",
                        answer = "对",
                        sourceFileName = "sentinel.txt",
                        createdAt = 1L,
                        updatedAt = 1L,
                    ),
                )
                destination.repo.restoreBackup(ByteArrayInputStream(zip))

                val restoredBank = destination.repo.getBanks().single { it.name == "考试题库 A" }
                val restored = requireNotNull(destination.repo.getExamDraft(restoredBank.id))
                assertEquals(snapshot.draftId, restored.draftId)
                assertEquals(snapshot.revision, restored.revision)
                assertEquals(snapshot.currentIndex, restored.currentIndex)
                assertEquals(snapshot.answers, restored.answers)
                assertEquals(snapshot.committedIds, restored.committedIds)
                assertEquals(snapshot.flaggedIds, restored.flaggedIds)
                assertEquals(snapshot.bookmarkedIds, restored.bookmarkedIds)
                assertEquals(listOf(quizQ1, quizQ2), restored.questions)
                assertTrue("恢复后草稿题图必须存在: $variant", destination.store.file(picture).isFile)

                when (variant) {
                    "DELETE", "CLEAR" -> assertNull(destination.repo.getQuestion(q1))
                    "MOVE" -> assertEquals(
                        destination.repo.getBanks().single { it.name == "考试题库 B" }.id,
                        destination.repo.getQuestion(q1)?.bankId,
                    )
                }

                assertTrue(
                    destination.repo.saveExamDraft(
                        restored.copy(currentIndex = 1, revision = restored.revision + 1),
                    ),
                )
                val resumed = requireNotNull(destination.repo.getExamDraft(restoredBank.id))
                assertEquals(restored.revision + 1, resumed.revision)
                assertEquals(snapshot.answers, resumed.answers)

                val grading = Grader.grade(resumed.questions, resumed.answers, resumed.config)
                val records = listOf(
                    ExamRecord(q1, restoredBank.id, "B", isCorrect = false),
                    ExamRecord(q2, restoredBank.id, "A", isCorrect = true),
                )
                val sessionId = destination.repo.submitExamSession(
                    snapshot = SessionSnapshot(
                        bankId = restoredBank.id,
                        bankName = restoredBank.name,
                        mode = PracticeMode.EXAM,
                        config = resumed.config,
                        questions = resumed.questions,
                        answers = resumed.answers,
                        flaggedIds = resumed.flaggedIds,
                        bookmarkedIds = resumed.bookmarkedIds,
                        startedAt = resumed.startedAt,
                        endedAt = 500L,
                        grading = grading,
                    ),
                    records = records,
                    draftId = resumed.draftId,
                )
                val paper = requireNotNull(destination.repo.getExamPaperReview(sessionId))
                assertEquals(
                    "原卷题目编号应保留: $variant",
                    listOf(q1, q2),
                    paper.questions.map { it.questionId },
                )
                assertEquals(snapshot.questions.map { it.stem }, paper.questions.map { it.stem })
                assertEquals(snapshot.questions.map { it.options }, paper.questions.map { it.options })
                assertEquals(snapshot.questions.map { it.correctAnswer }, paper.questions.map { it.correctAnswer })
                assertEquals(listOf(picture), paper.questions.first().images)
                assertFalse(destination.db.questionAttemptDao().getAll().any { it.questionId == q1 })
                if (variant == "CLEAR") {
                    assertFalse(destination.db.questionAttemptDao().getAll().any { it.questionId == q2 })
                } else {
                    assertTrue(destination.db.questionAttemptDao().getAll().any { it.questionId == q2 })
                }
                assertFalse(destination.db.wrongItemDao().getAll().any { it.questionId == q1 })
                assertFalse(destination.db.flashcardReviewDao().getAll().any { it.questionId == q1 })
                destination.repo.cleanImages()
                assertTrue("原卷回看题图必须保留: $variant", destination.store.file(picture).isFile)
            } finally {
                source.close()
                destination.close()
            }
        }
    }

    @Test
    fun `malformed exam draft backup is rejected without changing existing data or images`() = runBlocking {
        val source = newEnvironment("malformed-source")
        val destination = newEnvironment("malformed-destination")
        try {
            val bankA = source.repo.createBank("题库甲", now = 1L)
            val bankB = source.repo.createBank("题库乙", now = 1L)
            val q1 = source.repo.saveQuestion(
                Question(
                    bankId = bankA,
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "题一",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "a.txt",
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            val q2 = source.repo.saveQuestion(
                Question(
                    bankId = bankA,
                    sourceNumber = "2",
                    type = QuestionType.SINGLE,
                    stem = "题二",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "a.txt",
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            val quiz = { id: Long, stem: String ->
                QuizQuestion(
                    questionId = id,
                    bankId = bankA,
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = stem,
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    correctAnswer = "A",
                    explanation = "",
                )
            }
            source.repo.createExamDraft(
                ExamDraftSnapshot(
                    draftId = "draft-valid",
                    bankId = bankA,
                    bankName = "题库甲",
                    config = ExamConfig(singleCount = 2),
                    questions = listOf(quiz(q1, "题一"), quiz(q2, "题二")),
                    answers = mapOf(q1 to "A"),
                    committedIds = emptySet(),
                    flaggedIds = emptySet(),
                    bookmarkedIds = emptySet(),
                    currentIndex = 0,
                    startedAt = 1L,
                    revision = 1L,
                ),
            )
            val validZip = ByteArrayOutputStream().also { source.repo.exportBackup(it, now = 2L) }.toByteArray()
            val originalEntries = entries(validZip)
            val originalJson = JSONObject(originalEntries.getValue("backup.json").toString(Charsets.UTF_8))

            val crossBank = JSONObject(originalJson.toString()).apply {
                getJSONArray("examDrafts").getJSONObject(0).put("bankId", bankB)
            }
            val duplicateQuestionId = JSONObject(originalJson.toString()).apply {
                val chunks = getJSONArray("examDraftChunks")
                for (index in 0 until chunks.length()) {
                    val chunk = chunks.getJSONObject(index)
                    if (chunk.getString("kind") == "question" && chunk.getInt("ordinal") == 1) {
                        val content = JSONObject(chunk.getString("content")).put("questionId", q1)
                        chunk.put("content", content.toString())
                    }
                }
            }
            val orphanAnswer = JSONObject(originalJson.toString()).apply {
                val chunks = getJSONArray("examDraftChunks")
                for (index in 0 until chunks.length()) {
                    val chunk = chunks.getJSONObject(index)
                    if (chunk.getString("kind") == "progress") {
                        val content = JSONObject(chunk.getString("content"))
                        content.getJSONObject("answers").put("999999", "A")
                        chunk.put("content", content.toString())
                    }
                }
            }
            val missingChunk = JSONObject(originalJson.toString()).apply {
                val chunks = getJSONArray("examDraftChunks")
                for (index in chunks.length() - 1 downTo 0) {
                    val chunk = chunks.getJSONObject(index)
                    if (chunk.getString("kind") == "question" && chunk.getInt("ordinal") == 1) {
                        chunks.remove(index)
                    }
                }
            }
            fun mutateFirstQuestion(transform: (JSONObject) -> Unit): JSONObject =
                JSONObject(originalJson.toString()).apply {
                    val chunks = getJSONArray("examDraftChunks")
                    for (index in 0 until chunks.length()) {
                        val chunk = chunks.getJSONObject(index)
                        if (chunk.getString("kind") == "question" && chunk.getInt("ordinal") == 0) {
                            val content = JSONObject(chunk.getString("content"))
                            transform(content)
                            chunk.put("content", content.toString())
                        }
                    }
                }
            val malformedAcceptedAnswers = mutateFirstQuestion { question ->
                question.put("acceptedAnswers", "not-an-array")
            }
            val malformedSharedOptions = mutateFirstQuestion { question ->
                question.put("sharedOptions", org.json.JSONArray().put(42))
            }
            val variants = listOf(
                originalEntries + ("backup.json" to crossBank.toString().toByteArray()),
                originalEntries + ("backup.json" to duplicateQuestionId.toString().toByteArray()),
                originalEntries + ("backup.json" to orphanAnswer.toString().toByteArray()),
                originalEntries + ("backup.json" to missingChunk.toString().toByteArray()),
                originalEntries + ("backup.json" to malformedAcceptedAnswers.toString().toByteArray()),
                originalEntries + ("backup.json" to malformedSharedOptions.toString().toByteArray()),
            )

            val sentinelBank = destination.repo.createBank("哨兵题库", now = 5L)
            val sentinelImage = destination.store.import(ByteArrayInputStream(png(Color.BLUE)))
            destination.store.release(sentinelImage)
            val sentinelQuestion = destination.repo.saveQuestion(
                Question(
                    bankId = sentinelBank,
                    sourceNumber = "S",
                    type = QuestionType.SINGLE,
                    stem = "哨兵题目",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "sentinel.txt",
                    images = listOf(sentinelImage),
                    createdAt = 5L,
                    updatedAt = 5L,
                ),
            )
            val imageBytes = destination.store.file(sentinelImage).readBytes()

            variants.forEach { broken ->
                assertTrue(
                    "损坏考试草稿必须拒绝",
                    runCatching { destination.repo.restoreBackup(ByteArrayInputStream(archive(broken))) }.isFailure,
                )
                assertEquals(listOf("哨兵题库"), destination.repo.getBanks().map { it.name })
                assertEquals("哨兵题目", destination.repo.getQuestion(sentinelQuestion)?.stem)
                assertTrue(destination.store.file(sentinelImage).isFile)
                assertTrue(imageBytes.contentEquals(destination.store.file(sentinelImage).readBytes()))
                assertNull(destination.repo.getExamDraft(sentinelBank))
            }
        } finally {
            source.close()
            destination.close()
        }
    }

    @Test
    fun `cleanup keeps exam draft image referenced through a valid JSON unicode escape`() = runBlocking {
        val source = newEnvironment("escaped-image-source")
        val destination = newEnvironment("escaped-image-destination")
        try {
            val bankId = source.repo.createBank("转义题图题库", now = 1L)
            val image = source.store.import(ByteArrayInputStream(png(Color.CYAN)))
            val questionId = source.repo.saveQuestion(
                Question(
                    bankId = bankId,
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "带题图的考试题",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "exam.txt",
                    images = listOf(image),
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )
            source.repo.createExamDraft(
                ExamDraftSnapshot(
                    draftId = "escaped-image-draft",
                    bankId = bankId,
                    bankName = "转义题图题库",
                    config = ExamConfig(singleCount = 1),
                    questions = listOf(
                        QuizQuestion(
                            questionId = questionId,
                            bankId = bankId,
                            sourceNumber = "1",
                            type = QuestionType.SINGLE,
                            stem = "带题图的考试题",
                            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                            correctAnswer = "A",
                            explanation = "",
                            images = listOf(image),
                        ),
                    ),
                    answers = emptyMap(),
                    committedIds = emptySet(),
                    flaggedIds = emptySet(),
                    bookmarkedIds = emptySet(),
                    currentIndex = 0,
                    startedAt = 1L,
                    revision = 1L,
                ),
            )
            val validZip = ByteArrayOutputStream().also { source.repo.exportBackup(it, now = 2L) }.toByteArray()
            val backupEntries = entries(validZip)
            val backupJson = JSONObject(backupEntries.getValue("backup.json").toString(Charsets.UTF_8))
            val chunk = backupJson.getJSONArray("examDraftChunks").let { chunks ->
                (0 until chunks.length()).map { chunks.getJSONObject(it) }
                    .single { it.getString("kind") == "question" && it.getInt("ordinal") == 0 }
            }
            val fileName = image.fileName
            val escapedFileName = "\\u${fileName.first().code.toString(16).padStart(4, '0')}${fileName.drop(1)}"
            val raw = chunk.getString("content")
            val mutated = raw.replace("\"fileName\":\"$fileName\"", "\"fileName\":\"$escapedFileName\"")
            assertTrue("测试必须确实写入 JSON Unicode 转义", mutated != raw)
            chunk.put("content", mutated)

            val modified = backupEntries + (
                "backup.json" to backupJson.toString().toByteArray(Charsets.UTF_8)
                )
            destination.repo.restoreBackup(ByteArrayInputStream(archive(modified)))
            destination.repo.cleanImages()

            assertTrue(destination.store.file(image).isFile)
            assertEquals(listOf(image), destination.repo.getExamDraft(bankId)?.questions?.single()?.images)
        } finally {
            source.close()
            destination.close()
        }
    }

    @Test
    fun `local corrupt exam draft blocks export without touching output or deleting the record`() = runBlocking {
        val source = newEnvironment("corrupt-export")
        try {
            val bankId = source.repo.createBank("损坏导出题库", now = 1L)
            source.db.examDraftDao().insert(
                ExamDraftEntity(draftId = "broken-local-draft", bankId = bankId, revision = 1L),
            )
            val output = ByteArrayOutputStream()
            assertTrue(runCatching { source.repo.exportBackup(output, now = 2L) }.isFailure)
            assertEquals(0, output.size())
            assertEquals(
                listOf("broken-local-draft"),
                source.db.examDraftDao().getAll().map { it.draftId },
            )
        } finally {
            source.close()
        }
    }
}
