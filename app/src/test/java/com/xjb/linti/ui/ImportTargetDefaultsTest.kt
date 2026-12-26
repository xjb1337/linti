package com.xjb.linti.ui

import android.app.Application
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
import com.xjb.linti.ui.screens.ocrSourceLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
@Config(sdk = [34], application = Application::class)
class ImportTargetDefaultsTest {
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: ImportOcrCoordinator

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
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
            onMessage = {},
        )
    }

    @After
    fun tearDown() = runBlocking {
        scope.cancel()
        scope.coroutineContext[kotlinx.coroutines.Job]?.join()
        container.appScope.cancel()
        container.appScope.coroutineContext[kotlinx.coroutines.Job]?.join()
        db.close()
    }

    @Test
    fun defaultImportBankNameStripsExtensionAndHandlesBlank() {
        assertEquals("病理学 第1-3章", defaultImportBankName("病理学 第1-3章.pdf"))
        assertEquals("病理学 第1-3章", defaultImportBankName("C:\\docs\\病理学 第1-3章.docx"))
        assertEquals("v1.0 练习", defaultImportBankName("v1.0 练习.txt"))
        assertEquals("导入题库", defaultImportBankName("   "))
    }

    @Test
    fun manualEntryContentDetectsKnowledgePointAndTags() {
        val draft = DraftQuestion(sourceNumber = "1", type = QuestionType.SINGLE, stem = "")
        assertFalse(ImportUiState(drafts = listOf(draft)).hasManualEntryContent())
        assertTrue(ImportUiState(drafts = listOf(draft.copy(tags = "重点"))).hasManualEntryContent())
        assertTrue(ImportUiState(drafts = listOf(draft.copy(knowledgePoint = "生理"))).hasManualEntryContent())
    }

    @Test
    fun unknownImageSourceNeverFallsBackToTheFirstPreview() {
        val multiple = ImportUiState(
            originalPreviewPaths = listOf("/虚构/第一张.png", "/虚构/第二张.png"),
            sourcePages = mapOf(0 to 2),
        )
        assertEquals("/虚构/第二张.png", multiple.originalImagePreviewPathFor(0))
        assertNull(multiple.originalImagePreviewPathFor(1))

        val single = ImportUiState(originalPreviewPath = "/虚构/唯一一张.png")
        assertEquals("/虚构/唯一一张.png", single.originalImagePreviewPathFor(0))
    }

    @Test
    fun missingPageHintNeverClaimsTheFirstImageOrPage() {
        assertEquals("来源：未定位原图", ocrSourceLabel(OcrImportSource.IMAGE, null))
        assertEquals("来源：未定位原页", ocrSourceLabel(OcrImportSource.PDF, null))
        assertNull(
            ImportUiState(
                originalPreviewPaths = listOf("/虚构/第一张.png", "/虚构/第二张.png"),
            ).originalImagePreviewPathFor(0),
        )
    }

    @Test
    fun pasteImportDefaultsToNewBankWithPrefilledName() = runBlocking {
        container.repository.createBank("旧题库", now = 1L)
        val ok = coordinator.importFromText("1. 题干\nA. 甲\nB. 乙\n答案：A", ImportMethod.LOCAL_ONLY)
        assertTrue(ok)
        val state = coordinator.importState.value
        assertNull(state.targetBankId)
        assertEquals("文本粘贴导入", state.newBankName)
        assertNotNull(state.jobId)
    }

    @Test
    fun restoredDraftPrefillsNewBankNameWhenOriginalBankWasDeleted() = runBlocking {
        val draft = DraftQuestion(
            sourceNumber = "1",
            type = QuestionType.SINGLE,
            stem = "题干",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
        )
        val jobId = container.repository.insertImportReview(
            ImportJob(
                fileName = "高数复习.pdf",
                mimeType = "application/pdf",
                kind = "pdf",
                method = ImportMethod.LOCAL_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = 1L,
            ),
            ImportReviewSnapshot(
                fileName = "高数复习.pdf",
                method = ImportMethod.LOCAL_ONLY,
                kind = DocumentKind.PDF,
                drafts = listOf(draft),
                warnings = emptyList(),
                failedCount = 0,
                targetBankId = 999L,
                newBankName = "",
            ),
        )
        assertTrue(coordinator.openImportJobForReview(jobId))
        val state = coordinator.importState.value
        assertNull(state.targetBankId)
        assertEquals("高数复习", state.newBankName)
    }

    @Test
    fun manualEntryLeavingPersistsDraftAndBlankLeaveCleansUp() = runBlocking {
        assertTrue(coordinator.startManualEntry())
        val jobId = coordinator.importState.value.jobId
        assertNotNull(jobId)
        val draft = coordinator.importState.value.drafts.single().copy(stem = "手动录入题干")
        coordinator.updateImportDraft(0, draft)
        coordinator.onReviewScreenLeft()
        val review = withTimeout(5_000) {
            container.repository.pendingImportReviews.first { jobs -> jobs.any { it.id == jobId } }
        }
        assertTrue(review.any { it.id == jobId })
        assertEquals("手动录入题干", container.repository.getImportReviewDraft(jobId!!)!!.drafts.single().stem)

        // Re-open the saved manual-entry draft, clear its content, and confirm leaving cleans it up.
        assertTrue(coordinator.openImportJobForReview(jobId))
        assertTrue(coordinator.importState.value.isManualEntry)
        coordinator.updateImportDraft(0, draft.copy(stem = ""))
        coordinator.onReviewScreenLeft()
        withTimeout(5_000) {
            container.repository.pendingImportReviews.first { jobs -> jobs.none { it.id == jobId } }
        }
        assertNull(container.repository.getImportJob(jobId))
    }

    @Test
    fun blankManualEntryLeaveCleansUpImmediately() = runBlocking {
        assertTrue(coordinator.startManualEntry())
        val jobId = coordinator.importState.value.jobId
        assertNotNull(jobId)
        coordinator.onReviewScreenLeft()
        withTimeout(5_000) {
            container.repository.pendingImportReviews.first { jobs -> jobs.none { it.id == jobId } }
        }
        assertNull(container.repository.getImportJob(jobId!!))
    }
}
