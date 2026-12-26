package com.xjb.linti.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalCoroutinesApi::class)
class QuestionEditImageLifecycleTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var viewModel: LintiViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        container.quizPreferences.setAutoCheckUpdates(false)
        viewModel = LintiViewModel(app, container)
    }

    @After
    fun tearDown(): Unit = runBlocking {
        viewModel.viewModelScope.cancel()
        container.appScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `leaving while save is in flight retains the image until the database commits`() = runBlocking {
        val bankId = container.repository.createBank("编辑生命周期题库")
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                stem = "待添加图片的虚构题",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "测试",
            ),
        )
        val key = questionId to null
        val sessionToken = "page-save-in-flight"
        viewModel.ensureQuestionEditSession(questionId, null, sessionToken)
        waitUntil { viewModel.questionEditSession.value?.draft != null }

        val file = temporary.newFile("edit-image.png")
        val bitmap = Bitmap.createBitmap(20, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.GREEN)
        ByteArrayOutputStream().also { output ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            file.writeBytes(output.toByteArray())
        }
        bitmap.recycle()

        viewModel.addQuestionEditImage(key, sessionToken, Uri.fromFile(file))
        waitUntil { viewModel.questionEditSession.value?.importedImages?.size == 1 }
        val imported = viewModel.questionEditSession.value!!.importedImages.single()
        assertTrue(container.imageStore.retainedNames().contains(imported.fileName))

        val blockerEntered = CompletableDeferred<Unit>()
        val releaseBlocker = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val blocker = scope.async {
            db.withTransaction {
                blockerEntered.complete(Unit)
                releaseBlocker.await()
            }
        }
        try {
            blockerEntered.await()
            viewModel.saveQuestionEditSession(key, sessionToken)
            viewModel.closeQuestionEditSession(key, sessionToken)

            assertTrue(
                "保存进行中关闭页面不得提前释放图片",
                container.imageStore.retainedNames().contains(imported.fileName),
            )
            releaseBlocker.complete(Unit)
            blocker.await()
            val saved = waitUntil {
                container.repository.getQuestions(bankId).singleOrNull()?.images?.singleOrNull()?.fileName == imported.fileName
            }
            assertTrue(saved)
            assertTrue(container.imageStore.file(imported).isFile)
            waitUntil { imported.fileName !in container.imageStore.retainedNames() }
            assertEquals(1, container.repository.getQuestions(bankId).size)
            assertFalse(imported.fileName in container.imageStore.retainedNames())
        } finally {
            releaseBlocker.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun `reopening the same question during save releases old images and does not notify the new session`() = runBlocking {
        val bankId = container.repository.createBank("编辑会话成功题库")
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                stem = "待编辑的虚构题",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "测试",
            ),
        )
        val key = questionId to null
        val oldToken = "page-before-reopen"
        viewModel.ensureQuestionEditSession(questionId, null, oldToken)
        waitUntil { viewModel.questionEditSession.value?.draft != null }
        viewModel.addQuestionEditImage(key, oldToken, Uri.fromFile(createImageFile("first.png", Color.RED)))
        waitUntil { viewModel.questionEditSession.value?.importedImages?.size == 1 }
        val oldImage = viewModel.questionEditSession.value!!.importedImages.single()

        val blockerEntered = CompletableDeferred<Unit>()
        val releaseBlocker = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val blocker = scope.async {
            db.withTransaction {
                blockerEntered.complete(Unit)
                releaseBlocker.await()
            }
        }
        try {
            blockerEntered.await()
            viewModel.saveQuestionEditSession(key, oldToken)
            assertTrue(viewModel.questionEditSession.value!!.saving)

            viewModel.addQuestionEditImage(key, oldToken, Uri.fromFile(createImageFile("second.png", Color.BLUE)))
            delay(50)
            assertEquals(1, viewModel.questionEditSession.value!!.importedImages.size)
            assertFalse(viewModel.questionEditSession.value!!.addingImage)

            viewModel.closeQuestionEditSession(key, oldToken)
            viewModel.ensureQuestionEditSession(questionId, null, "page-reopened")
            assertFalse(viewModel.questionEditSession.value!!.saving)
            releaseBlocker.complete(Unit)
            blocker.await()

            waitUntil { oldImage.fileName !in container.imageStore.retainedNames() }
            val reopened = viewModel.questionEditSession.value!!
            assertFalse(reopened.saved)
            assertEquals(0L, reopened.savedEventToken)
            assertTrue(reopened.importedImages.isEmpty())
            assertEquals(
                oldImage.fileName,
                container.repository.getQuestion(questionId)!!.images.single().fileName,
            )
        } finally {
            releaseBlocker.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun `save failure after reopening the same question releases old images without polluting the new session`() = runBlocking {
        val bankId = container.repository.createBank("编辑会话失败题库")
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                stem = "待编辑失败的虚构题",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "测试",
            ),
        )
        val key = questionId to null
        val oldToken = "page-before-failed-reopen"
        viewModel.ensureQuestionEditSession(questionId, null, oldToken)
        waitUntil { viewModel.questionEditSession.value?.draft != null }
        viewModel.addQuestionEditImage(key, oldToken, Uri.fromFile(createImageFile("failed.png", Color.GREEN)))
        waitUntil { viewModel.questionEditSession.value?.importedImages?.size == 1 }
        val oldImage = viewModel.questionEditSession.value!!.importedImages.single()
        viewModel.updateQuestionEditLocation(key, oldToken, bankId = 999_999L, chapterId = null)

        val blockerEntered = CompletableDeferred<Unit>()
        val releaseBlocker = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val blocker = scope.async {
            db.withTransaction {
                blockerEntered.complete(Unit)
                releaseBlocker.await()
            }
        }
        try {
            blockerEntered.await()
            viewModel.saveQuestionEditSession(key, oldToken)
            viewModel.closeQuestionEditSession(key, oldToken)
            viewModel.ensureQuestionEditSession(questionId, null, "page-after-failed-reopen")
            releaseBlocker.complete(Unit)
            blocker.await()

            waitUntil { oldImage.fileName !in container.imageStore.retainedNames() }
            val reopened = viewModel.questionEditSession.value!!
            assertFalse(reopened.saved)
            assertEquals(0L, reopened.savedEventToken)
            assertTrue(reopened.importedImages.isEmpty())
        } finally {
            releaseBlocker.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun `stale page close does not clear a reopened session or release its images`() = runBlocking {
        val bankId = container.repository.createBank("编辑页面令牌题库")
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                stem = "待重新打开并添加图片的虚构题",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "测试",
            ),
        )
        val key = questionId to null
        val oldToken = "page-old"
        viewModel.ensureQuestionEditSession(questionId, null, oldToken)
        waitUntil { viewModel.questionEditSession.value?.draft != null }

        val reopenedToken = "page-new"
        viewModel.ensureQuestionEditSession(questionId, null, reopenedToken)
        waitUntil { viewModel.questionEditSession.value?.draft != null }
        viewModel.addQuestionEditImage(key, reopenedToken, Uri.fromFile(createImageFile("reopened.png", Color.CYAN)))
        waitUntil { viewModel.questionEditSession.value?.importedImages?.size == 1 }
        val reopenedImage = viewModel.questionEditSession.value!!.importedImages.single()

        viewModel.closeQuestionEditSession(key, oldToken)

        val reopened = viewModel.questionEditSession.value
        assertTrue("旧页面延迟关闭不能清空重新打开的会话", reopened?.draft != null)
        assertTrue("旧页面延迟关闭不能删除新会话的图片", container.imageStore.file(reopenedImage).isFile)
        assertTrue(container.imageStore.retainedNames().contains(reopenedImage.fileName))
        assertTrue(reopened?.importedImages?.any { it.fileName == reopenedImage.fileName } == true)
        viewModel.closeQuestionEditSession(key, reopenedToken)
    }

    @Test
    fun `saving a deleted question fails without navigating away or losing edits`() = runBlocking {
        val bankId = container.repository.createBank("并发删除")
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                stem = "即将被删除",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
            ),
        )
        val key = questionId to null
        val token = "deleted-elsewhere"
        viewModel.ensureQuestionEditSession(questionId, null, token)
        waitUntil { viewModel.questionEditSession.value?.draft != null }
        val draft = viewModel.questionEditSession.value!!.draft!!.copy(stem = "保留我的修改")
        viewModel.updateQuestionEditDraft(key, token, draft)
        container.repository.deleteQuestionsInBank(bankId)
        viewModel.saveQuestionEditSession(key, token)
        waitUntil { viewModel.questionEditSession.value?.saving == false }
        val failed = viewModel.questionEditSession.value!!
        assertFalse(failed.saved)
        assertEquals(0L, failed.savedEventToken)
        assertEquals(draft, failed.draft)
        assertTrue(container.repository.getQuestions(bankId).isEmpty())
        val next = draft.copy(stem = "仍可继续编辑")
        viewModel.updateQuestionEditDraft(key, token, next)
        assertEquals(next, viewModel.questionEditSession.value!!.draft)
    }

    @Test
    fun `new question cannot be submitted or edited twice before navigation consumes success`() = runBlocking {
        val bankId = container.repository.createBank("新增题防重复")
        val key = 0L to bankId
        val token = "new-question"
        viewModel.ensureQuestionEditSession(0L, bankId, token)
        waitUntil { viewModel.questionEditSession.value?.draft != null }
        val draft = viewModel.questionEditSession.value!!.draft!!.copy(
            stem = "只保存一次",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
        )
        viewModel.updateQuestionEditDraft(key, token, draft)
        viewModel.saveQuestionEditSession(key, token)
        waitUntil { viewModel.questionEditSession.value?.saved == true }
        val saved = viewModel.questionEditSession.value!!
        viewModel.saveQuestionEditSession(key, token)
        waitUntil { viewModel.questionEditSession.value?.saving == false }
        assertEquals(1, container.repository.getQuestions(bankId).size)
        viewModel.updateQuestionEditDraft(key, token, draft.copy(stem = "迟到的输入"))
        viewModel.updateQuestionEditLocation(key, token, null, null)
        val camera = createImageFile("late.png", Color.RED)
        viewModel.addQuestionEditImage(key, token, Uri.fromFile(camera), camera)
        assertFalse(camera.exists())
        assertEquals(saved, viewModel.questionEditSession.value)
    }

    @Test
    fun `reopened session waits for an in-flight save before reading the question`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fileDb = Room.databaseBuilder(
            app,
            LintiDatabase::class.java,
            temporary.newFile("question-edit-order.db").absolutePath,
        )
            .allowMainThreadQueries()
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
        val fileContainer = AppContainer(app, fileDb)
        fileContainer.quizPreferences.setAutoCheckUpdates(false)
        val fileViewModel = LintiViewModel(app, fileContainer)
        val blockerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val blockerEntered = CompletableDeferred<Unit>()
        val releaseBlocker = CompletableDeferred<Unit>()
        try {
            val bankId = fileContainer.repository.createBank("WAL 读序题库")
            val questionId = fileContainer.repository.saveQuestion(
                Question(
                    bankId = bankId,
                    stem = "原始版本",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "测试",
                ),
            )
            val key = questionId to null
            val oldToken = "wal-old-page"
            fileViewModel.ensureQuestionEditSession(questionId, null, oldToken)
            waitUntil { fileViewModel.questionEditSession.value?.draft != null }
            val edited = fileViewModel.questionEditSession.value!!.draft!!.copy(stem = "旧页面已保存版本")
            fileViewModel.updateQuestionEditDraft(key, oldToken, edited)

            val blocker = blockerScope.async {
                fileDb.withTransaction {
                    blockerEntered.complete(Unit)
                    releaseBlocker.await()
                }
            }
            blockerEntered.await()
            fileViewModel.saveQuestionEditSession(key, oldToken)
            waitUntil { fileViewModel.questionEditSession.value?.saving == true }
            fileViewModel.updateQuestionEditDraft(key, oldToken, edited.copy(stem = "保存中迟到的编辑"))
            fileViewModel.updateQuestionEditLocation(key, oldToken, null, null)
            assertEquals(edited, fileViewModel.questionEditSession.value!!.draft)
            assertEquals(bankId, fileViewModel.questionEditSession.value!!.bankId)

            val reopenedToken = "wal-new-page"
            fileViewModel.ensureQuestionEditSession(questionId, null, reopenedToken)
            fileDb.questionBankDao().count()
            releaseBlocker.complete(Unit)
            blocker.await()

            waitUntil {
                fileViewModel.questionEditSession.value?.let {
                    it.key == key && it.sessionToken == reopenedToken && !it.loading
                } == true
            }
            val reopened = fileViewModel.questionEditSession.value!!
            assertEquals("旧页面已保存版本", reopened.draft?.stem)
            assertEquals("旧页面已保存版本", fileContainer.repository.getQuestion(questionId)?.stem)
        } finally {
            releaseBlocker.complete(Unit)
            blockerScope.cancel()
            fileViewModel.viewModelScope.cancel()
            fileContainer.appScope.cancel()
            fileDb.close()
        }
    }

    private fun createImageFile(name: String, color: Int): java.io.File {
        val file = temporary.newFile(name)
        val bitmap = Bitmap.createBitmap(20, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        ByteArrayOutputStream().also { output ->
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            file.writeBytes(output.toByteArray())
        }
        bitmap.recycle()
        return file
    }

    private suspend fun waitUntil(predicate: suspend () -> Boolean): Boolean {
        withTimeout(5_000) {
            while (!predicate()) delay(10)
        }
        return true
    }
}
