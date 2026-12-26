package com.xjb.linti.ui

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.AiClient
import com.xjb.linti.data.import.AiParseFailure
import com.xjb.linti.data.import.AiParseFailureKind
import com.xjb.linti.data.import.AiParseResult
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.screens.hasOcrOriginal
import com.xjb.linti.ui.screens.ocrPreviewImages
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ImportPdfPartialSuccessTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: ImportOcrCoordinator
    private var fakeClient: AiClient? = null
    private val messages = mutableListOf<String>()

    private val textLayer = """
        1. 文字层虚构题干是否保留？
        A. 保留
        B. 丢失
        答案：A
    """.trimIndent()

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        PDFBoxResourceLoader.init(app)
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        coordinator = ImportOcrCoordinator(
            application = app,
            container = container,
            scope = scope,
            aiClientProvider = { fakeClient },
            queryDisplayName = { null },
            releaseQuestionImages = {},
            onMessage = { messages += it },
        )
    }

    @After
    fun tearDown(): Unit = runBlocking {
        scope.cancel()
        scope.coroutineContext[kotlinx.coroutines.Job]?.join()
        container.appScope.cancel()
        container.appScope.coroutineContext[kotlinx.coroutines.Job]?.join()
        db.close()
    }

    @Test
    fun `mixed PDF keeps text layer when scanned recognition fails completely`() = runBlocking {
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult = error("模拟视觉服务不可用")
        }

        val ok = coordinator.importScannedOrMixedPdf(
            pdfFile = temporary.newFile("mixed-failure.pdf"),
            fileName = "mixed-failure.pdf",
            scanPages = listOf(1),
            usableText = textLayer,
            method = ImportMethod.LOCAL_ONLY,
            navigateOnSuccess = false,
        )

        assertTrue(ok)
        val state = coordinator.importState.value
        assertEquals(listOf("文字层虚构题干是否保留？"), state.drafts.map { it.stem })
        assertEquals(1, state.failedCount)
        assertTrue(state.warnings.any { "扫描页 AI 识别失败" in it })
    }

    @Test
    fun `empty scan result prioritizes the concrete failure and keeps billing risk`() = runBlocking {
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult = AiParseResult(
                questions = emptyList(),
                warnings = listOf("可能重复计费，请核对账单", "AI 返回的题目列表为空，未识别出题目"),
            )
        }

        val ok = coordinator.importScannedOrMixedPdf(
            pdfFile = temporary.newFile("empty-scan.pdf"),
            fileName = "empty-scan.pdf",
            scanPages = listOf(0),
            usableText = "",
            method = ImportMethod.AI_ONLY,
            navigateOnSuccess = false,
        )

        assertFalse(ok)
        val error = coordinator.importProgress.value.error.orEmpty()
        val concreteIndex = error.indexOf("题目列表为空")
        val billingIndex = error.indexOf("重复计费")
        assertTrue(error, concreteIndex >= 0)
        assertTrue(error, billingIndex >= 0)
        assertTrue(error, concreteIndex < billingIndex)
    }

    @Test
    fun `unmapped multi image drafts expose every preview without inventing a page`() {
        val draft = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "未定位原图的虚构题干",
        )
        val state = ImportUiState(
            drafts = listOf(draft),
            ocrSource = com.xjb.linti.ui.OcrImportSource.IMAGE,
            originalPreviewPaths = listOf("/虚构/第一张.png", "/虚构/第二张.png"),
        )

        assertNull(state.originalImagePreviewPathFor(0))
        assertEquals(
            listOf("/虚构/第一张.png", "/虚构/第二张.png"),
            state.ocrPreviewImages(0),
        )
        assertTrue(state.hasOcrOriginal(0))
    }

    @Test
    fun `mixed PDF merges partial scanned questions and preserves failure statistics`() = runBlocking {
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult = AiParseResult(
                questions = listOf(
                    DraftQuestion(
                        sourceNumber = "2",
                        type = QuestionType.SINGLE,
                        stem = "扫描页成功识别题干",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        rawSnippet = "扫描页识别文字",
                    ),
                ),
                warnings = listOf("第 2 项无法解析，已跳过"),
                sourcePages = mapOf(0 to 2),
                failures = listOf(
                    AiParseFailure(
                        kind = AiParseFailureKind.ITEM,
                        batchNumber = 1,
                        itemNumber = 2,
                        pageNumber = 2,
                        reason = "不是题目对象",
                    ),
                ),
            )
        }

        val ok = coordinator.importScannedOrMixedPdf(
            pdfFile = temporary.newFile("mixed-partial.pdf"),
            fileName = "mixed-partial.pdf",
            scanPages = listOf(1),
            usableText = textLayer,
            method = ImportMethod.LOCAL_ONLY,
            navigateOnSuccess = false,
        )

        assertTrue(ok)
        val state = coordinator.importState.value
        assertEquals(listOf("文字层虚构题干是否保留？", "扫描页成功识别题干"), state.drafts.map { it.stem })
        assertEquals(2, state.sourcePages[1])
        assertEquals(1, state.failedCount)
        assertTrue(state.warnings.any { "第 2 项无法解析" in it })
        assertFalse(messages.any { it.contains("成功") && it.contains("0 题") })
    }

    @Test
    fun `deleting a draft remaps source pages across persistence and reopen`() = runBlocking {
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult = AiParseResult(
                questions = listOf(
                    DraftQuestion(
                        sourceNumber = "2",
                        type = QuestionType.SINGLE,
                        stem = "原第 2 页题目",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                    ),
                    DraftQuestion(
                        sourceNumber = "5",
                        type = QuestionType.SINGLE,
                        stem = "原第 5 页题目",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                    ),
                ),
                sourcePages = mapOf(0 to 2, 1 to 5),
            )
        }

        val ok = coordinator.importScannedOrMixedPdf(
            pdfFile = temporary.newFile("remap-source.pdf"),
            fileName = "remap-source.pdf",
            scanPages = listOf(1, 2),
            usableText = textLayer,
            method = ImportMethod.LOCAL_ONLY,
            navigateOnSuccess = false,
        )
        assertTrue(ok)
        val jobId = requireNotNull(coordinator.importState.value.jobId)
        assertEquals(mapOf(1 to 2, 2 to 5), coordinator.importState.value.sourcePages)

        coordinator.batchDeleteDrafts(setOf(0))
        assertEquals(mapOf(0 to 2, 1 to 5), coordinator.importState.value.sourcePages)
        withTimeout(5_000) {
            while (true) {
                val persisted = container.repository.getImportReviewDraft(jobId)
                if (persisted?.sourcePages == mapOf(0 to 2, 1 to 5) &&
                    persisted.drafts.map { it.stem } == listOf("原第 2 页题目", "原第 5 页题目")
                ) {
                    break
                }
                delay(10)
            }
        }

        coordinator.clearImport()
        assertTrue(coordinator.openImportJobForReview(jobId))
        val reopened = coordinator.importState.value
        assertEquals(listOf("原第 2 页题目", "原第 5 页题目"), reopened.drafts.map { it.stem })
        assertEquals(mapOf(0 to 2, 1 to 5), reopened.sourcePages)
    }

    @Test
    fun `all-scanned failure from uri deletes the temporary pdf`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = temporary.newFile("scan-only.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(source)
        }
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult = error("模拟扫描页全部失败")
        }
        val tempDir = File(app.cacheDir, "ai_import").apply { mkdirs() }
        val before = tempDir.listFiles().orEmpty().map { it.name }.toSet()

        val result = coordinator.importPdfFromUri(
            uri = Uri.fromFile(source),
            method = ImportMethod.AI_ONLY,
        )

        assertTrue(result is PdfImportDecision.Failed)
        assertEquals(before, tempDir.listFiles().orEmpty().map { it.name }.toSet())
    }

    @Test
    fun `cancellation after scanned pdf review commit keeps the persisted preview file`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = temporary.newFile("commit-cancel.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(source)
        }
        val aiEntered = CompletableDeferred<Unit>()
        val releaseAi = CompletableDeferred<Unit>()
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult {
                aiEntered.complete(Unit)
                releaseAi.await()
                return AiParseResult(
                    questions = listOf(
                        DraftQuestion(
                            sourceNumber = "1",
                            type = QuestionType.SINGLE,
                            stem = "提交后取消仍应保留的题目",
                            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                            answer = "A",
                            sourceFileName = "commit-cancel.pdf",
                        ),
                    ),
                    sourcePages = mapOf(0 to 1),
                )
            }
        }
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val localCoordinator = ImportOcrCoordinator(
            application = app,
            container = container,
            scope = localScope,
            aiClientProvider = { fakeClient },
            queryDisplayName = { null },
            releaseQuestionImages = {},
            onMessage = { messages += it },
        )
        lateinit var importJob: Job
        var cancelOnCommit = false
        container.repository.afterImportReviewCommitForTest = {
            if (cancelOnCommit) importJob.cancel()
        }
        try {
            importJob = localScope.launch {
                localCoordinator.importPdfFromUri(
                    uri = Uri.fromFile(source),
                    method = ImportMethod.AI_ONLY,
                )
            }
            aiEntered.await()
            cancelOnCommit = true
            releaseAi.complete(Unit)
            importJob.join()

            val persistedJob = db.importJobDao().getAll().single { it.status == "REVIEW" }
            val lookup = container.repository.lookupImportReviewDraft(persistedJob.id)
            assertTrue(lookup is com.xjb.linti.data.db.ImportReviewDraftLookup.Available)
            val previewPath = (lookup as com.xjb.linti.data.db.ImportReviewDraftLookup.Available)
                .snapshot
                .pdfPreviewPath
            assertTrue("提交后的校对草稿必须保留 PDF 预览", previewPath != null && File(previewPath).exists())
        } finally {
            container.repository.afterImportReviewCommitForTest = null
            releaseAi.complete(Unit)
            localScope.cancel()
            localScope.coroutineContext[Job]?.join()
        }
    }

    @Test
    fun `cancelling while checking camera configuration still deletes the camera file`() = runBlocking {
        val source = temporary.newFile("camera-before-upload.jpg")
        val local = ImportOcrCoordinator(
            application = ApplicationProvider.getApplicationContext(),
            container = container,
            scope = scope,
            aiClientProvider = {
                scope.cancel()
                null
            },
            queryDisplayName = { null },
            releaseQuestionImages = {},
            onMessage = {},
        )
        local.startImageImport(Uri.fromFile(source), DocumentKind.CAMERA, source)
        withTimeout(5_000) { requireNotNull(scope.coroutineContext[Job]).join() }
        assertFalse(source.exists())
    }

    @Test
    fun `blank material retains the billing warning alongside the error`() = runBlocking {
        val source = temporary.newFile("material.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(source)
        }
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun extractTextFromPdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ) = com.xjb.linti.data.import.PdfMultimodalTextResult(
                text = "",
                warnings = listOf("可能重复计费", "AI 未返回识别文字"),
            )
        }
        val local = ImportOcrCoordinator(
            application = ApplicationProvider.getApplicationContext(),
            container = container,
            scope = scope,
            aiClientProvider = { fakeClient },
            queryDisplayName = { source.name },
            releaseQuestionImages = {},
            onMessage = {},
        )
        assertTrue(local.readMaterial(Uri.fromFile(source)) is MaterialFileResult.NeedsOcr)
        val result = local.recognizeMaterialPdf() as MaterialFileResult.Failed
        local.clearMaterialFile()
        assertTrue("未返回" in result.message)
        assertTrue("重复计费" in result.message)
    }

    @Test
    fun `cancelling during pdf copy leaves no unowned file`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = temporary.newFile("copy-cancel.pdf").apply { writeText("copy") }
        val tempDir = File(app.cacheDir, "ai_import").apply { mkdirs() }
        fun files() = tempDir.listFiles().orEmpty().map { it.name }.toSet()
        val before = files()
        // Hold the caller dispatcher until cancellation so the IO result cannot be delivered.
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher()
        val job = scope.launch(dispatcher) {
            coordinator.importPdfFromUri(Uri.fromFile(source), ImportMethod.AI_ONLY)
        }
        dispatcher.scheduler.runCurrent()
        withTimeout(5_000) {
            while (files() == before) delay(10)
        }
        job.cancel()
        withTimeout(5_000) {
            while (!job.isCompleted) {
                dispatcher.scheduler.runCurrent()
                delay(10)
            }
        }
        assertEquals(before, files())
    }

    @Test
    fun `cancelling pdf import deletes the copied temporary pdf`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = temporary.newFile("cancel-scan-only.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.save(source)
        }
        val started = CompletableDeferred<Unit>()
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parsePdfWithMultimodal(
                pdfFile: File,
                scanPageIndices: List<Int>?,
                fileName: String,
                onProgress: (String) -> Unit,
            ): AiParseResult {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val tempDir = File(app.cacheDir, "ai_import").apply { mkdirs() }
        val before = tempDir.listFiles().orEmpty().map { it.name }.toSet()
        val importJob = scope.async {
            coordinator.importPdfFromUri(
                uri = Uri.fromFile(source),
                method = ImportMethod.AI_ONLY,
            )
        }
        withTimeout(5_000) { started.await() }

        importJob.cancelAndJoin()

        assertEquals(before, tempDir.listFiles().orEmpty().map { it.name }.toSet())
    }

    @Test
    fun `cancelling image import deletes camera and preview temporary files`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val source = temporary.newFile("cancel-image.png")
        source.writeBytes(
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
                Base64.DEFAULT,
            ),
        )
        val cameraFile = temporary.newFile("camera-cancel.jpg").apply { writeBytes(ByteArray(16)) }
        val started = CompletableDeferred<Unit>()
        fakeClient = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = emptyList()
            override suspend fun parseImagesWithMultimodal(
                images: List<com.xjb.linti.data.import.MultimodalImageInput>,
                onProgress: (String) -> Unit,
            ): AiParseResult {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val tempDir = File(app.cacheDir, "ai_import").apply { mkdirs() }
        val before = tempDir.listFiles().orEmpty().map { it.name }.toSet()

        coordinator.startImageImport(
            uri = Uri.fromFile(source),
            kind = DocumentKind.IMAGE,
            tempFileToDelete = cameraFile,
        )
        withTimeout(5_000) { started.await() }
        val activeJob = requireNotNull(scope.coroutineContext[kotlinx.coroutines.Job])
            .children
            .single { it.isActive }

        coordinator.cancelActiveImport()
        activeJob.join()

        assertFalse("拍照临时文件应在取消后删除", cameraFile.exists())
        assertEquals("取消后不应遗留压缩预览文件", before, tempDir.listFiles().orEmpty().map { it.name }.toSet())
    }
}
