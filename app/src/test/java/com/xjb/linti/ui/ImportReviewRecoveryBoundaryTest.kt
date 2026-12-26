package com.xjb.linti.ui

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ImportReviewRecoveryBoundaryTest {
    private lateinit var app: Application
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: ImportOcrCoordinator
    private val messages = mutableListOf<String>()
    private var failDraftLookup = false

    private val snapshot = ImportReviewSnapshot(
        fileName = "虚构导入.txt",
        method = ImportMethod.AI_ONLY,
        kind = DocumentKind.TXT,
        drafts = listOf(
            DraftQuestion(
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "有效校对题干",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "虚构导入.txt",
            ),
        ),
        warnings = emptyList(),
        failedCount = 0,
        targetBankId = null,
        newBankName = "校对题库",
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        coordinator = ImportOcrCoordinator(
            application = app,
            container = container,
            scope = scope,
            aiClientProvider = { null },
            queryDisplayName = { null },
            releaseQuestionImages = {},
            onMessage = { messages += it },
            importReviewDraftLookup = { jobId ->
                if (failDraftLookup) throw SQLiteException("虚构数据库读取故障")
                container.repository.lookupImportReviewDraft(jobId)
            },
        )
    }

    @After
    fun tearDown(): Unit = runBlocking {
        scope.cancel()
        scope.coroutineContext[kotlinx.coroutines.Job]?.join()
        container.appScope.cancel()
        container.appScope.coroutineContext[kotlinx.coroutines.Job]?.join()
        runCatching { db.close() }
        Unit
    }

    private suspend fun insertJob(): Long = container.repository.insertImportReview(
        ImportJob(
            fileName = snapshot.fileName,
            mimeType = "text/plain",
            kind = "txt",
            method = ImportMethod.AI_ONLY,
            status = ImportStatus.REVIEW,
            recognizedCount = 1,
            confirmedCount = 0,
            pendingCount = 1,
            failedCount = 0,
            createdAt = 10L,
        ),
        snapshot,
    )

    @Test
    fun `corrupt and missing drafts preserve the current state and remain retryable`() = runBlocking {
        val jobId = insertJob()
        assertTrue(coordinator.openImportJobForReview(jobId))
        val before = coordinator.importState.value

        db.importReviewDraftDao().deleteChunks(jobId)
        assertFalse(coordinator.openImportJobForReview(jobId))
        assertTrue(messages.last().contains("损坏"))
        assertEquals(before, coordinator.importState.value)

        container.repository.saveImportReviewDraft(jobId, snapshot)
        assertTrue(coordinator.openImportJobForReview(jobId))
        assertEquals(before, coordinator.importState.value)

        db.importReviewDraftDao().deleteChunks(jobId)
        db.importReviewDraftDao().deleteManifest(jobId)
        db.importReviewDraftDao().deleteByJobId(jobId)
        assertFalse(coordinator.openImportJobForReview(jobId))
        assertTrue(messages.last().contains("缺少"))
        assertEquals(before, coordinator.importState.value)
    }

    @Test
    fun `database read failure returns false keeps the current state and reports retry`() = runBlocking {
        val jobId = insertJob()
        assertTrue(coordinator.openImportJobForReview(jobId))
        val before = coordinator.importState.value

        failDraftLookup = true

        val result = runCatching { coordinator.openImportJobForReview(jobId) }
        assertTrue(result.isSuccess)
        assertFalse(result.getOrThrow())
        assertEquals(before, coordinator.importState.value)
        assertTrue(messages.toString(), messages.last().contains("读取失败"))
        assertTrue(messages.last().contains("重试"))

        failDraftLookup = false
        assertTrue(coordinator.openImportJobForReview(jobId))
        assertEquals(before, coordinator.importState.value)
    }
}
