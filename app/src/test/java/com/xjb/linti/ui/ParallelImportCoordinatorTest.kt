package com.xjb.linti.ui

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.ImportJobEntity
import com.xjb.linti.data.db.ImportReviewDraftEntity
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.AiClient
import com.xjb.linti.data.import.AiConfigurationException
import com.xjb.linti.data.import.AiParseResult
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ParallelImportCoordinatorTest {
    private lateinit var app: Application
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: ImportOcrCoordinator
    private lateinit var fakeAiClient: ControllableAiClient
    private lateinit var tempDir: File
    private lateinit var aiImportDir: File
    private val messageHistory = MutableStateFlow<List<String>>(emptyList())
    private var aiClientProviderOverride: (() -> AiClient?)? = null

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        aiImportDir = File(app.cacheDir, "ai_import")
        aiImportDir.deleteRecursively()
        tempDir = createTempDirectory("linti-parallel-import-test-").toFile()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fakeAiClient = ControllableAiClient()
        aiClientProviderOverride = null
        messageHistory.value = emptyList()
        coordinator = ImportOcrCoordinator(
            application = app,
            container = container,
            scope = scope,
            aiClientProvider = {
                val override = aiClientProviderOverride
                if (override != null) override() else fakeAiClient
            },
            queryDisplayName = { uri -> uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\') },
            releaseQuestionImages = {},
            onMessage = { msg -> messageHistory.update { it + msg } },
        )
    }

    @After
    fun tearDown(): Unit = runBlocking {
        fakeAiClient.releaseAll()
        coordinator.onCleared()
        scope.cancel()
        scope.coroutineContext[Job]?.join()
        container.appScope.cancel()
        container.appScope.coroutineContext[Job]?.join()
        db.close()
        aiImportDir.deleteRecursively()
        tempDir.deleteRecursively()
    }

    private fun pdfUri(name: String): Uri {
        val file = File(tempDir, name).apply {
            parentFile?.mkdirs()
            writeText("not-a-valid-pdf-header-$name")
        }
        return Uri.fromFile(file)
    }

    private suspend fun awaitTasks(predicate: (ImportTasksUiState) -> Boolean): ImportTasksUiState =
        withTimeout(TIMEOUT_MS) {
            coordinator.importTasks.first(predicate)
        }

    private suspend fun awaitMessage(predicate: (String) -> Boolean): String =
        withTimeout(TIMEOUT_MS) {
            messageHistory.first { list -> list.any(predicate) }.last(predicate)
        }

    private fun clearMessages() {
        messageHistory.value = emptyList()
    }

    private val messages: List<String>
        get() = messageHistory.value

    // ===== 1. ImportTasksUiState helpers & toLegacyProgress priority =====

    @Test
    fun importTasksUiStateHelpersAndLegacyProgressPriority() {
        val empty = ImportTasksUiState()
        assertTrue(empty.runningTasks.isEmpty())
        assertTrue(empty.queuedTasks.isEmpty())
        assertTrue(empty.failedTasks.isEmpty())
        assertEquals(0, empty.inFlightCount)
        assertFalse(empty.hasInFlight)
        assertNull(empty.foregroundTask)
        assertEquals("", empty.summaryText)
        assertEquals(ImportProgressUiState(), empty.toLegacyProgress())

        val failed = ImportTaskUiState(
            taskId = 1L,
            fileName = "failed.pdf",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            status = ImportTaskStatus.FAILED,
            isBackgrounded = false,
            error = "网络超时",
            failureType = ImportFailureType.NETWORK,
            canRetryFile = true,
            activeOcrSource = OcrImportSource.PDF,
        )
        val queuedWithPos = ImportTaskUiState(
            taskId = 2L,
            fileName = "queued2.pdf",
            progressText = "",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            status = ImportTaskStatus.QUEUED,
            isBackgrounded = true,
            queuePosition = 2,
        )
        val queuedWithoutPos = ImportTaskUiState(
            taskId = 3L,
            fileName = "queued0.pdf",
            progressText = "",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            status = ImportTaskStatus.QUEUED,
            isBackgrounded = true,
            queuePosition = 0,
        )
        val runningBg = ImportTaskUiState(
            taskId = 4L,
            fileName = "running-bg.pdf",
            progressText = "识别第 1/3 页…",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            status = ImportTaskStatus.RUNNING,
            isBackgrounded = true,
            error = "should-be-ignored",
            failureType = ImportFailureType.NETWORK,
            canRetryFile = true,
        )
        val runningFg = ImportTaskUiState(
            taskId = 5L,
            fileName = "running-fg.pdf",
            progressText = "识别第 2/2 页…",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            status = ImportTaskStatus.RUNNING,
            isBackgrounded = false,
            activeOcrSource = OcrImportSource.PDF,
        )

        // All present -> foregroundTask wins
        val all = ImportTasksUiState(listOf(failed, queuedWithPos, queuedWithoutPos, runningBg, runningFg))
        assertEquals(listOf(runningBg, runningFg), all.runningTasks)
        assertEquals(listOf(queuedWithPos, queuedWithoutPos), all.queuedTasks)
        assertEquals(listOf(failed), all.failedTasks)
        assertEquals(4, all.inFlightCount)
        assertTrue(all.hasInFlight)
        assertEquals(runningFg, all.foregroundTask)
        assertEquals("正在导入 2 个 · 排队 2 个 · 失败 1 个", all.summaryText)
        all.toLegacyProgress().let { legacy ->
            assertTrue(legacy.isImporting)
            assertFalse(legacy.isBackgrounded)
            assertEquals("running-fg.pdf", legacy.fileName)
            assertEquals("识别第 2/2 页…", legacy.progressText)
            assertEquals(OcrImportSource.PDF, legacy.activeOcrSource)
            assertNull(legacy.error)
            assertEquals(ImportFailureType.NONE, legacy.failureType)
            assertFalse(legacy.canRetryFile)
            assertFalse(legacy.awaitingPdfDecision)
        }

        // No foreground -> runningTasks.first() wins
        val noFg = ImportTasksUiState(listOf(failed, queuedWithPos, runningBg))
        assertNull(noFg.foregroundTask)
        assertEquals("正在导入 1 个 · 排队 1 个 · 失败 1 个", noFg.summaryText)
        noFg.toLegacyProgress().let { legacy ->
            assertTrue(legacy.isImporting)
            assertTrue(legacy.isBackgrounded)
            assertEquals("running-bg.pdf", legacy.fileName)
            assertEquals("识别第 1/3 页…", legacy.progressText)
            assertNull(legacy.error)
            assertEquals(ImportFailureType.NONE, legacy.failureType)
            assertFalse(legacy.canRetryFile)
        }

        // Only queued + failed -> queuedTasks.first() wins with position text fallback
        val queuedAndFailed = ImportTasksUiState(listOf(failed, queuedWithPos))
        assertEquals("排队 1 个 · 失败 1 个", queuedAndFailed.summaryText)
        queuedAndFailed.toLegacyProgress().let { legacy ->
            assertTrue(legacy.isImporting)
            assertTrue(legacy.isBackgrounded)
            assertEquals("queued2.pdf", legacy.fileName)
            assertEquals("排队中（第 2 位）", legacy.progressText)
            assertNull(legacy.error)
        }

        // Queued with queuePosition == 0 and blank progressText
        ImportTasksUiState(listOf(queuedWithoutPos)).toLegacyProgress().let { legacy ->
            assertEquals("排队等待中…", legacy.progressText)
        }

        // Queued with explicit non-blank progressText preserves it
        ImportTasksUiState(listOf(queuedWithPos.copy(progressText = "准备上传…"))).toLegacyProgress().let { legacy ->
            assertEquals("准备上传…", legacy.progressText)
        }

        // Only failed -> failedTasks.first() wins and foregroundTask ignores failed tasks
        val onlyFailed = ImportTasksUiState(listOf(failed))
        assertNull(onlyFailed.foregroundTask)
        assertEquals(0, onlyFailed.inFlightCount)
        assertFalse(onlyFailed.hasInFlight)
        assertEquals("失败 1 个", onlyFailed.summaryText)
        onlyFailed.toLegacyProgress().let { legacy ->
            assertFalse(legacy.isImporting)
            assertEquals("failed.pdf", legacy.fileName)
            assertEquals("网络超时", legacy.error)
            assertEquals(ImportFailureType.NETWORK, legacy.failureType)
            assertTrue(legacy.canRetryFile)
            assertEquals(OcrImportSource.PDF, legacy.activeOcrSource)
        }
    }

    // ===== 2. Parallel execution & concurrency cap (MAX_CONCURRENT_IMPORTS = 2) =====

    @Test
    fun concurrencyCapRunsAtMostTwoAndUpdatesQueuePositionsDynamically() = runBlocking {
        assertEquals(2, ImportOcrCoordinator.MAX_CONCURRENT_IMPORTS)
        val gateA = fakeAiClient.hold("a.pdf")
        val gateB = fakeAiClient.hold("b.pdf")
        val gateC = fakeAiClient.hold("c.pdf")
        val gateD = fakeAiClient.hold("d.pdf")

        coordinator.startImport(pdfUri("a.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("a.pdf").await() }

        coordinator.startImport(pdfUri("b.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("b.pdf").await() }

        coordinator.startImport(pdfUri("c.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        coordinator.startImport(pdfUri("d.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)

        val whileFull = awaitTasks { state ->
            state.runningTasks.size == 2 && state.queuedTasks.size == 2
        }
        assertEquals(setOf("a.pdf", "b.pdf"), whileFull.runningTasks.map { it.fileName }.toSet())
        assertTrue(whileFull.runningTasks.all { it.queuePosition == 0 })
        assertEquals(listOf("c.pdf", "d.pdf"), whileFull.queuedTasks.map { it.fileName })
        assertEquals(listOf(1, 2), whileFull.queuedTasks.map { it.queuePosition })
        assertFalse(fakeAiClient.hasEntered("c.pdf"))
        assertFalse(fakeAiClient.hasEntered("d.pdf"))
        assertEquals(2, fakeAiClient.activeCount.get())
        assertEquals(2, fakeAiClient.maxActiveCount.get())

        // Finishing a.pdf promotes c.pdf to RUNNING and shifts d.pdf to queuePosition = 1
        gateA.complete(Unit)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("c.pdf").await() }

        val afterA = awaitTasks { state ->
            state.runningTasks.any { it.fileName == "c.pdf" } &&
                state.queuedTasks.size == 1
        }
        assertEquals(setOf("b.pdf", "c.pdf"), afterA.runningTasks.map { it.fileName }.toSet())
        assertEquals("d.pdf", afterA.queuedTasks.single().fileName)
        assertEquals(1, afterA.queuedTasks.single().queuePosition)
        assertEquals(2, fakeAiClient.maxActiveCount.get())

        // Finishing b.pdf promotes d.pdf to RUNNING
        gateB.complete(Unit)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("d.pdf").await() }

        val afterB = awaitTasks { state ->
            state.runningTasks.size == 2 && state.queuedTasks.isEmpty()
        }
        assertEquals(setOf("c.pdf", "d.pdf"), afterB.runningTasks.map { it.fileName }.toSet())
        assertEquals(2, fakeAiClient.maxActiveCount.get())

        gateC.complete(Unit)
        gateD.complete(Unit)
        awaitTasks { !it.hasInFlight }
        assertEquals(2, fakeAiClient.maxActiveCount.get())
    }

    // ===== 3. Queue capacity cap (MAX_IN_FLIGHT_IMPORTS = 6) =====

    @Test
    fun queueCapacityCapRejectsSeventhTaskExplicitly(): Unit = runBlocking {
        assertEquals(6, ImportOcrCoordinator.MAX_IN_FLIGHT_IMPORTS)
        val gates = (1..6).map { idx -> fakeAiClient.hold("q$idx.pdf") }

        coordinator.startImport(pdfUri("q1.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("q1.pdf").await() }
        coordinator.startImport(pdfUri("q2.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("q2.pdf").await() }
        for (idx in 3..6) {
            coordinator.startImport(pdfUri("q$idx.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        }

        val fullState = awaitTasks { it.inFlightCount == 6 && it.runningTasks.size == 2 }
        assertEquals(4, fullState.queuedTasks.size)
        assertEquals(listOf(1, 2, 3, 4), fullState.queuedTasks.map { it.queuePosition })

        clearMessages()
        coordinator.startImport(pdfUri("q7.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        assertEquals(6, coordinator.importTasks.value.inFlightCount)
        assertTrue(coordinator.importTasks.value.tasks.none { it.fileName == "q7.pdf" })
        assertTrue(
            "Expected explicit queue cap message containing 6, got: $messages",
            messages.any { it.contains("6") },
        )

        // Suspend entry point also rejects explicitly with message containing "6"
        val decision = coordinator.importPdfFromUri(pdfUri("q8.pdf"), ImportMethod.AI_ONLY)
        assertTrue(decision is PdfImportDecision.Failed)
        assertTrue((decision as PdfImportDecision.Failed).message.contains("6"))
        assertEquals(6, coordinator.importTasks.value.inFlightCount)

        gates.forEach { it.complete(Unit) }
        awaitTasks { !it.hasInFlight }
    }

    // ===== 4. Foreground vs background mode & completion anti-clobber =====

    @Test
    fun backgroundTaskStartAndCompletionNeverClobberStateOrNavigate() = runBlocking {
        val navEvents = CopyOnWriteArrayList<ImportNavigationTarget>()
        val navJob = scope.launch(Dispatchers.Unconfined) {
            coordinator.importNavigation.collect { navEvents += it }
        }
        try {
            val gateFirst = fakeAiClient.hold("first.pdf")
            val gateSecond = fakeAiClient.hold("second.pdf")
            val gateThird = fakeAiClient.hold("third.pdf")

            coordinator.startImport(pdfUri("first.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
            withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("first.pdf").await() }
            val firstTask = coordinator.importTasks.value.tasks.single { it.fileName == "first.pdf" }
            assertFalse(firstTask.isBackgrounded)
            assertEquals(firstTask.taskId, coordinator.importTasks.value.foregroundTask?.taskId)

            coordinator.startImport(pdfUri("second.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
            withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("second.pdf").await() }
            val secondTask = coordinator.importTasks.value.tasks.single { it.fileName == "second.pdf" }
            assertTrue(secondTask.isBackgrounded)
            assertTrue(messages.any { it.contains("后台导入") && it.contains("second.pdf") })

            coordinator.startImport(pdfUri("third.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
            val thirdTask = coordinator.importTasks.value.tasks.single { it.fileName == "third.pdf" }
            assertTrue(thirdTask.isBackgrounded)
            assertEquals(ImportTaskStatus.QUEUED, thirdTask.status)
            assertTrue(messages.any { it.contains("队列") && it.contains("third.pdf") })

            // Complete background task second.pdf while first.pdf is still running
            clearMessages()
            gateSecond.complete(Unit)
            awaitTasks { state -> state.tasks.none { it.fileName == "second.pdf" } }

            awaitMessage { it.contains("second.pdf") && it.contains("待校对") }
            assertNull(coordinator.importState.value.jobId)
            assertTrue(coordinator.importState.value.drafts.isEmpty())
            assertTrue(navEvents.isEmpty())
            assertTrue(messages.none { it.contains("最近导入") })

            val pendingAfterSecond = withTimeout(TIMEOUT_MS) {
                container.repository.pendingImportReviews.first { jobs -> jobs.any { it.fileName == "second.pdf" } }
            }
            assertEquals(ImportStatus.REVIEW, pendingAfterSecond.single { it.fileName == "second.pdf" }.status)

            // Wait for third.pdf to start, then release remaining tasks
            withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("third.pdf").await() }
            gateThird.complete(Unit)
            awaitTasks { state -> state.tasks.none { it.fileName == "third.pdf" } }
            assertTrue(navEvents.isEmpty())

            // Clean up first.pdf (background it first so test ends without clobbering)
            coordinator.backgroundImportTask(firstTask.taskId)
            gateFirst.complete(Unit)
            awaitTasks { !it.hasInFlight }
            assertTrue(navEvents.isEmpty())
        } finally {
            navJob.cancel()
        }
    }

    @Test
    fun foregroundTaskCompletionDoesNotClobberActiveReviewDraft() = runBlocking {
        val navEvents = CopyOnWriteArrayList<ImportNavigationTarget>()
        val navJob = scope.launch(Dispatchers.Unconfined) {
            coordinator.importNavigation.collect { navEvents += it }
        }
        try {
            val gate = fakeAiClient.hold("fg-later-clobber.pdf")
            coordinator.startImport(pdfUri("fg-later-clobber.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
            withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("fg-later-clobber.pdf").await() }
            val fgTask = coordinator.importTasks.value.foregroundTask
            assertNotNull(fgTask)
            assertFalse(fgTask!!.isBackgrounded)

            // User opens an active review draft after the foreground task started
            assertTrue(coordinator.importFromText(SINGLE_QUESTION_TEXT, ImportMethod.LOCAL_ONLY))
            val pendingJobId = db.importJobDao().getAll().first { it.status == ImportStatus.REVIEW.name }.id
            assertTrue(coordinator.openImportJobForReview(pendingJobId))
            val activeJobId = coordinator.importState.value.jobId
            val activeStem = coordinator.importState.value.drafts.single().stem
            assertNotNull(activeJobId)

            clearMessages()
            gate.complete(Unit)
            awaitTasks { !it.hasInFlight }

            awaitMessage { it.contains("fg-later-clobber.pdf") && it.contains("待校对") }
            assertEquals(activeJobId, coordinator.importState.value.jobId)
            assertEquals(activeStem, coordinator.importState.value.drafts.single().stem)
            assertTrue(navEvents.isEmpty())
            assertTrue(messages.none { it.contains("最近导入") })

            val pending = withTimeout(TIMEOUT_MS) {
                container.repository.pendingImportReviews.first { jobs ->
                    jobs.any { it.fileName == "fg-later-clobber.pdf" }
                }
            }
            assertTrue(pending.any { it.fileName == "fg-later-clobber.pdf" && it.status == ImportStatus.REVIEW })
        } finally {
            navJob.cancel()
        }
    }

    // ===== 5. Per-task cancel, cancelAll, background, dismiss, clearError =====

    @Test
    fun perTaskControlsManageRunningQueuedAndFailedTasksIndependently(): Unit = runBlocking {
        val gate1 = fakeAiClient.hold("c1.pdf")
        val gate2 = fakeAiClient.hold("c2.pdf")
        val gate3 = fakeAiClient.hold("c3.pdf")
        val gate4 = fakeAiClient.hold("c4.pdf")
        fakeAiClient.failWith("fail-keep.pdf", IOException("network down"))

        // Start a task that fails immediately, leaving it in failedTasks
        coordinator.startImport(pdfUri("fail-keep.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        val failedState = awaitTasks { state -> state.failedTasks.any { it.fileName == "fail-keep.pdf" } }
        val failedId = failedState.failedTasks.single().taskId

        // backgroundImportTask & cancelImportTask on FAILED task are no-ops
        coordinator.backgroundImportTask(failedId)
        coordinator.cancelImportTask(failedId)
        assertTrue(coordinator.importTasks.value.failedTasks.any { it.taskId == failedId })

        // Start c1, c2 (running), c3, c4 (queued)
        coordinator.startImport(pdfUri("c1.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("c1.pdf").await() }
        coordinator.startImport(pdfUri("c2.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("c2.pdf").await() }
        coordinator.startImport(pdfUri("c3.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        coordinator.startImport(pdfUri("c4.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)

        val loaded = awaitTasks { it.runningTasks.size == 2 && it.queuedTasks.size == 2 }
        val c1Id = loaded.tasks.single { it.fileName == "c1.pdf" }.taskId
        val c3Id = loaded.tasks.single { it.fileName == "c3.pdf" }.taskId
        val c4Id = loaded.tasks.single { it.fileName == "c4.pdf" }.taskId

        // dismissImportTask on RUNNING task is a no-op
        coordinator.dismissImportTask(c1Id)
        assertTrue(coordinator.importTasks.value.runningTasks.any { it.taskId == c1Id })

        // backgroundImportTask marks c1 backgrounded without canceling it
        coordinator.backgroundImportTask(c1Id)
        assertTrue(coordinator.importTasks.value.tasks.single { it.taskId == c1Id }.isBackgrounded)

        // Cancel queued c3 -> c4 shifts to queuePosition 1
        coordinator.cancelImportTask(c3Id)
        val afterCancelQueued = coordinator.importTasks.value
        assertTrue(afterCancelQueued.tasks.none { it.taskId == c3Id })
        assertEquals(1, afterCancelQueued.tasks.single { it.taskId == c4Id }.queuePosition)

        // Cancel running c1 -> c1 coroutine is canceled and c4 is promoted to RUNNING
        coordinator.cancelImportTask(c1Id)
        withTimeout(TIMEOUT_MS) { fakeAiClient.canceledFor("c1.pdf").await() }
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("c4.pdf").await() }
        awaitTasks { state ->
            state.runningTasks.any { it.fileName == "c4.pdf" } &&
                state.tasks.none { it.taskId == c1Id }
        }

        // cancelAllImports cancels remaining RUNNING/QUEUED tasks but keeps FAILED tasks
        coordinator.cancelAllImports()
        withTimeout(TIMEOUT_MS) { fakeAiClient.canceledFor("c2.pdf").await() }
        withTimeout(TIMEOUT_MS) { fakeAiClient.canceledFor("c4.pdf").await() }
        val afterCancelAll = coordinator.importTasks.value
        assertFalse(afterCancelAll.hasInFlight)
        assertEquals(listOf(failedId), afterCancelAll.failedTasks.map { it.taskId })

        // Add a second failed task and test dismissImportTask vs clearImportProgressError
        fakeAiClient.failWith("fail-two.pdf", IOException("timeout"))
        coordinator.startImport(pdfUri("fail-two.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        val twoFailed = awaitTasks { it.failedTasks.size == 2 }
        val failedTwoId = twoFailed.failedTasks.single { it.fileName == "fail-two.pdf" }.taskId

        coordinator.dismissImportTask(failedId)
        assertEquals(listOf(failedTwoId), coordinator.importTasks.value.failedTasks.map { it.taskId })

        fakeAiClient.failWith("fail-three.pdf", IOException("reset"))
        coordinator.startImport(pdfUri("fail-three.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        awaitTasks { it.failedTasks.size == 2 }

        coordinator.clearImportProgressError()
        assertTrue(coordinator.importTasks.value.failedTasks.isEmpty())

        gate1.complete(Unit)
        gate2.complete(Unit)
        gate3.complete(Unit)
        gate4.complete(Unit)
    }

    // ===== 6. Per-task failure & retry =====

    @Test
    fun perTaskFailureIsolatesRetryAndQueueFullRetryPreservesFailedEntry(): Unit = runBlocking {
        val gateKeep = fakeAiClient.hold("keep.pdf")
        fakeAiClient.failWith("fail1.pdf", IOException("timeout 1"), attempt = 1)
        fakeAiClient.failWith("fail2.pdf", IOException("timeout 2"), attempt = 1)
        fakeAiClient.failWith("non-retryable.pdf", IllegalStateException("bad payload"), attempt = 1)

        // keep.pdf occupies slot 1 and remains RUNNING across other failures
        coordinator.startImport(pdfUri("keep.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        withTimeout(TIMEOUT_MS) { fakeAiClient.enteredFor("keep.pdf").await() }

        coordinator.startImport(pdfUri("fail1.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        awaitTasks { state -> state.failedTasks.any { it.fileName == "fail1.pdf" } }

        coordinator.startImport(pdfUri("fail2.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        awaitTasks { state -> state.failedTasks.any { it.fileName == "fail2.pdf" } }

        coordinator.startImport(pdfUri("non-retryable.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        val afterFails = awaitTasks { it.failedTasks.size == 3 }

        assertTrue(afterFails.runningTasks.any { it.fileName == "keep.pdf" })
        val fail1 = afterFails.failedTasks.single { it.fileName == "fail1.pdf" }
        val fail2 = afterFails.failedTasks.single { it.fileName == "fail2.pdf" }
        val nonRetryable = afterFails.failedTasks.single { it.fileName == "non-retryable.pdf" }

        assertEquals(ImportFailureType.NETWORK, fail1.failureType)
        assertTrue(fail1.canRetryFile)
        assertEquals(ImportFailureType.NETWORK, fail2.failureType)
        assertTrue(fail2.canRetryFile)
        assertEquals(ImportFailureType.UNKNOWN, nonRetryable.failureType)
        assertFalse(nonRetryable.canRetryFile)

        // Retrying a non-NETWORK failure notifies user and leaves failed task intact
        clearMessages()
        coordinator.retryImportTask(nonRetryable.taskId)
        assertTrue(messages.any { it.contains("重新选择源文件") })
        assertTrue(coordinator.importTasks.value.failedTasks.any { it.taskId == nonRetryable.taskId })

        // Retrying fail1.pdf succeeds on attempt 2 without wiping fail2.pdf or nonRetryable
        coordinator.retryImportTask(fail1.taskId)
        val afterRetry = awaitTasks { state ->
            state.failedTasks.none { it.fileName == "fail1.pdf" } &&
                state.tasks.none { it.fileName == "fail1.pdf" }
        }
        assertTrue(afterRetry.failedTasks.any { it.taskId == fail2.taskId && it.canRetryFile })
        assertTrue(afterRetry.failedTasks.any { it.taskId == nonRetryable.taskId })
        assertTrue(afterRetry.runningTasks.any { it.fileName == "keep.pdf" })

        val pending = withTimeout(TIMEOUT_MS) {
            container.repository.pendingImportReviews.first { jobs -> jobs.any { it.fileName == "fail1.pdf" } }
        }
        assertTrue(pending.any { it.fileName == "fail1.pdf" && it.status == ImportStatus.REVIEW })

        // Fill queue to MAX_IN_FLIGHT_IMPORTS (keep.pdf + 5 more)
        val fillerGates = (1..5).map { idx -> fakeAiClient.hold("fill$idx.pdf") }
        for (idx in 1..5) {
            coordinator.startImport(pdfUri("fill$idx.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        }
        awaitTasks { it.inFlightCount == ImportOcrCoordinator.MAX_IN_FLIGHT_IMPORTS }

        // Queue-full retry preserves fail2.pdf in failedTasks and reports explicit message
        clearMessages()
        coordinator.retryImportTask(fail2.taskId)
        assertEquals(ImportOcrCoordinator.MAX_IN_FLIGHT_IMPORTS, coordinator.importTasks.value.inFlightCount)
        assertTrue(messages.any { it.contains("6") })
        assertTrue(
            coordinator.importTasks.value.failedTasks.any {
                it.taskId == fail2.taskId && it.fileName == "fail2.pdf" && it.canRetryFile
            },
        )

        gateKeep.complete(Unit)
        fillerGates.forEach { it.complete(Unit) }
        awaitTasks { !it.hasInFlight }
    }

    @Test
    fun aiConfigurationFailureIsNotRetryable() = runBlocking {
        aiClientProviderOverride = { throw AiConfigurationException("API Key 无效") }
        coordinator.startImport(pdfUri("bad-config.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        val state = awaitTasks { it.failedTasks.any { t -> t.fileName == "bad-config.pdf" } }
        val task = state.failedTasks.single { it.fileName == "bad-config.pdf" }
        assertEquals(ImportFailureType.AI_SETTINGS, task.failureType)
        assertFalse(task.canRetryFile)
    }

    // ===== 7. startManualEntry() and matchSplitFiles() draft protection =====

    @Test
    fun startManualEntrySavesExistingDraftBeforeSwitchingAndDeletesBlankManualEntry() = runBlocking {
        assertTrue(coordinator.importFromText(SINGLE_QUESTION_TEXT, ImportMethod.LOCAL_ONLY))
        val originalJobId = coordinator.importState.value.jobId!!
        val originalDraft = coordinator.importState.value.drafts.single()
        coordinator.updateImportDraft(0, originalDraft.copy(stem = "已编辑的待校对题干"))

        clearMessages()
        assertTrue(coordinator.startManualEntry())
        val manualJobId = coordinator.importState.value.jobId!!
        assertNotEquals(originalJobId, manualJobId)
        assertTrue(coordinator.importState.value.isManualEntry)
        assertTrue(messages.any { it.contains("已自动保存当前校对草稿") })

        val savedOriginal = container.repository.getImportReviewDraft(originalJobId)
        assertNotNull(savedOriginal)
        assertEquals("已编辑的待校对题干", savedOriginal!!.drafts.single().stem)

        // Switching away from a blank manual entry deletes that blank entry
        assertTrue(coordinator.startManualEntry())
        val secondManualJobId = coordinator.importState.value.jobId!!
        assertNotEquals(manualJobId, secondManualJobId)
        assertNull(container.repository.getImportJob(manualJobId))
    }

    @Test
    fun matchSplitFilesPersistsToPendingReviewWithoutOverwritingActiveDraft() = runBlocking {
        assertTrue(coordinator.importFromText(SINGLE_QUESTION_TEXT, ImportMethod.LOCAL_ONLY))
        val activeJobId = coordinator.importState.value.jobId!!
        val activeStem = coordinator.importState.value.drafts.single().stem

        val questionFile = File(tempDir, "questions.txt").apply {
            writeText(
                """
                1. 分文件试题一？
                A. 甲
                B. 乙
                C. 丙
                D. 丁
                2. 分文件试题二？
                A. 甲
                B. 乙
                C. 丙
                D. 丁
                """.trimIndent(),
            )
        }
        val answerFile = File(tempDir, "answers.csv").apply {
            writeText(
                """
                正确答案,原题号
                A,1
                B,2
                """.trimIndent(),
            )
        }
        coordinator.selectSplitQuestionFile(Uri.fromFile(questionFile))
        coordinator.selectSplitAnswerFile(Uri.fromFile(answerFile))
        assertTrue(coordinator.splitImportState.value.canMatch)

        clearMessages()
        val shouldNavigate = coordinator.matchSplitFiles()
        assertFalse(shouldNavigate)
        assertEquals(activeJobId, coordinator.importState.value.jobId)
        assertEquals(activeStem, coordinator.importState.value.drafts.single().stem)
        assertTrue(messages.any { it.contains("待校对") && it.contains("未受影响") })

        val pending = withTimeout(TIMEOUT_MS) {
            container.repository.pendingImportReviews.first { jobs ->
                jobs.any { it.id != activeJobId && it.fileName.contains("questions.txt") }
            }
        }
        val splitJob = pending.single { it.id != activeJobId && it.fileName.contains("questions.txt") }
        assertEquals(ImportStatus.REVIEW, splitJob.status)
        assertEquals(2, splitJob.recognizedCount)
    }

    // ===== 8. cleanStaleAiImportFiles =====

    @Test
    fun cleanStaleAiImportFilesDeletesOnlyUnreferencedStaleFilesAndAbortsOnCorruptDraft(): Unit = runBlocking {
        // Wait for init's async cleanup (on missing ai_import) so it cannot race file creation or cleanupRunning.
        withTimeout(TIMEOUT_MS) {
            scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
        }
        aiImportDir.mkdirs()
        val now = System.currentTimeMillis()
        val twoHoursAgo = now - 2L * 60L * 60L * 1000L
        val tenMinutesAgo = now - 10L * 60L * 1000L

        val staleUnreferenced = File(aiImportDir, "stale_unreferenced.pdf").apply {
            writeText("stale")
            assertTrue(setLastModified(twoHoursAgo))
        }
        val recentUnreferenced = File(aiImportDir, "recent_unreferenced.pdf").apply {
            writeText("recent")
            assertTrue(setLastModified(tenMinutesAgo))
        }
        val dbOriginal = File(aiImportDir, "stale_db_original.jpg").apply {
            writeText("orig")
            assertTrue(setLastModified(twoHoursAgo))
        }
        val dbMulti = File(aiImportDir, "stale_db_multi.jpg").apply {
            writeText("multi")
            assertTrue(setLastModified(twoHoursAgo))
        }
        val dbPdf = File(aiImportDir, "stale_db_pdf.pdf").apply {
            writeText("pdf")
            assertTrue(setLastModified(twoHoursAgo))
        }

        // Persist a pending review draft referencing all three preview fields
        container.repository.insertImportReview(
            ImportJob(
                fileName = "referenced.pdf",
                mimeType = "application/pdf",
                kind = DocumentKind.PDF.storageValue,
                method = ImportMethod.AI_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = twoHoursAgo,
            ),
            ImportReviewSnapshot(
                fileName = "referenced.pdf",
                method = ImportMethod.AI_ONLY,
                kind = DocumentKind.PDF,
                drafts = listOf(sampleDraft("referenced.pdf", 1)),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = null,
                newBankName = "referenced",
                originalPreviewPath = dbOriginal.absolutePath,
                originalPreviewPaths = listOf(dbOriginal.absolutePath, dbMulti.absolutePath),
                pdfPreviewPath = dbPdf.absolutePath,
            ),
        )

        // Start an active PDF import task so its copied temp PDF is protected via taskPreviewPaths
        val gateActive = fakeAiClient.hold("active.pdf")
        coordinator.startImport(pdfUri("active.pdf"), DocumentKind.PDF, ImportMethod.AI_ONLY)
        val activeTempPdf = withTimeout(TIMEOUT_MS) { fakeAiClient.capturedPdfFor("active.pdf").await() }
        assertTrue(activeTempPdf.exists())
        assertTrue(activeTempPdf.setLastModified(twoHoursAgo))

        val deletedCount = coordinator.cleanStaleAiImportFiles(nowMillis = now, force = true)
        assertEquals(1, deletedCount)
        assertFalse(staleUnreferenced.exists())
        assertTrue(recentUnreferenced.exists())
        assertTrue(dbOriginal.exists())
        assertTrue(dbMulti.exists())
        assertTrue(dbPdf.exists())
        assertTrue(activeTempPdf.exists())

        // Corrupt draft must abort cleanup without deleting any stale unreferenced files
        val staleVictim = File(aiImportDir, "stale_victim.pdf").apply {
            writeText("victim")
            assertTrue(setLastModified(twoHoursAgo))
        }
        val corruptJobId = db.importJobDao().insert(
            ImportJobEntity(
                fileName = "corrupt.pdf",
                mimeType = "application/pdf",
                kind = DocumentKind.PDF.storageValue,
                method = ImportMethod.AI_ONLY.storageValue,
                status = ImportStatus.REVIEW.name,
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = twoHoursAgo,
            ),
        )
        db.importReviewDraftDao().upsert(
            ImportReviewDraftEntity(
                jobId = corruptJobId,
                payloadJson = "{corrupt-json",
                updatedAt = twoHoursAgo,
            ),
        )

        val abortedDeleted = coordinator.cleanStaleAiImportFiles(nowMillis = now, force = true)
        assertEquals(0, abortedDeleted)
        assertTrue(staleVictim.exists())

        gateActive.complete(Unit)
        awaitTasks { !it.hasInFlight }
    }

    private class ControllableAiClient : AiClient {
        private val attempts = ConcurrentHashMap<String, AtomicInteger>()
        private val entered = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        private val gates = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        private val canceled = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
        private val capturedPdfs = ConcurrentHashMap<String, CompletableDeferred<File>>()
        private val failures = ConcurrentHashMap<String, Throwable>()
        val activeCount = AtomicInteger(0)
        val maxActiveCount = AtomicInteger(0)

        private fun key(fileName: String, attempt: Int) = "$fileName#$attempt"

        fun hold(fileName: String, attempt: Int = 1): CompletableDeferred<Unit> =
            gates.computeIfAbsent(key(fileName, attempt)) { CompletableDeferred() }

        fun enteredFor(fileName: String, attempt: Int = 1): CompletableDeferred<Unit> =
            entered.computeIfAbsent(key(fileName, attempt)) { CompletableDeferred() }

        fun hasEntered(fileName: String, attempt: Int = 1): Boolean =
            entered[key(fileName, attempt)]?.isCompleted == true

        fun canceledFor(fileName: String, attempt: Int = 1): CompletableDeferred<Unit> =
            canceled.computeIfAbsent(key(fileName, attempt)) { CompletableDeferred() }

        fun capturedPdfFor(fileName: String, attempt: Int = 1): CompletableDeferred<File> =
            capturedPdfs.computeIfAbsent(key(fileName, attempt)) { CompletableDeferred() }

        fun failWith(fileName: String, error: Throwable, attempt: Int = 1) {
            failures[key(fileName, attempt)] = error
        }

        fun releaseAll() {
            gates.values.forEach { it.complete(Unit) }
        }

        override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()

        override suspend fun parsePdfWithMultimodal(
            pdfFile: File,
            scanPageIndices: List<Int>?,
            fileName: String,
            onProgress: (String) -> Unit,
        ): AiParseResult {
            val attempt = attempts.computeIfAbsent(fileName) { AtomicInteger(0) }.incrementAndGet()
            val callKey = key(fileName, attempt)
            val active = activeCount.incrementAndGet()
            maxActiveCount.updateAndGet { prev -> maxOf(prev, active) }
            try {
                capturedPdfFor(fileName, attempt).complete(pdfFile)
                enteredFor(fileName, attempt).complete(Unit)
                gates[callKey]?.await()
                val failure = failures[callKey]
                if (failure != null) throw failure
                return AiParseResult(questions = listOf(sampleDraft(fileName, attempt)))
            } catch (e: CancellationException) {
                canceledFor(fileName, attempt).complete(Unit)
                throw e
            } finally {
                activeCount.decrementAndGet()
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        val SINGLE_QUESTION_TEXT = """
            1. 测试题干一
            A. 选项甲
            B. 选项乙
            答案：A
        """.trimIndent()

        fun sampleDraft(fileName: String, attempt: Int): DraftQuestion = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "来自 $fileName 第 $attempt 次识别的题干",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
            needsReview = true,
            reviewReasons = listOf("AI 识别结果，请人工确认"),
            sourceFileName = fileName,
        )
    }
}
