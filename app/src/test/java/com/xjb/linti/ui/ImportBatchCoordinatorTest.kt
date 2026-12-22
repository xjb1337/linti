package com.xjb.linti.ui

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.LocalQuestionParser
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionType
import com.xjb.linti.ui.screens.PasteImportTemplates
import com.xjb.linti.ui.screens.estimateQuestionCount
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
class ImportBatchCoordinatorTest {
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var scope: CoroutineScope
    private lateinit var coordinator: ImportOcrCoordinator
    private val messages = mutableListOf<String>()

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        messages.clear()
        coordinator = ImportOcrCoordinator(
            application = app,
            container = container,
            scope = scope,
            ocrClientFactory = { null },
            ocrKeySourceOverride = null,
            queryDisplayName = { null },
            releaseQuestionImages = {},
            onSettingsChanged = {},
            onMessage = { messages += it },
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
    fun pasteTemplatesParseCleanlyWithLocalParserAndEstimateAccurately() {
        val sample = PasteImportTemplates.fullSampleText
        assertEquals(6, estimateQuestionCount(sample))

        val parsed = LocalQuestionParser().parse(sample)
        assertEquals(6, parsed.questions.size)
        assertEquals(
            listOf(
                QuestionType.SINGLE,
                QuestionType.MULTI,
                QuestionType.JUDGE,
                QuestionType.FILL,
                QuestionType.MULTI,
                QuestionType.MULTI,
            ),
            parsed.questions.map { it.type },
        )
        assertEquals("C", parsed.questions[0].answer)
        assertEquals("ABC", parsed.questions[1].answer)
        assertEquals("true", parsed.questions[2].answer)
        assertEquals("人民代表大会制度", parsed.questions[3].answer)
        assertEquals(com.xjb.linti.domain.QuestionGroupType.SHARED_OPTIONS, parsed.questions[4].groupType)
        assertEquals(com.xjb.linti.domain.QuestionGroupType.SHARED_OPTIONS, parsed.questions[5].groupType)
        assertEquals("ABCE", parsed.questions[4].answer)
        assertEquals("ABCDE", parsed.questions[5].answer)
        assertTrue(parsed.questions.none { it.needsReview })
    }

    @Test
    fun startPasteImportParsesPersistsDraftAndEmitsReviewNavigation() = runBlocking {
        coordinator.startPasteImport(PasteImportTemplates.fullSampleText, ImportMethod.LOCAL_ONLY)

        val navTarget = withTimeout(5_000) { coordinator.importNavigation.first() }
        assertEquals(ImportNavigationTarget.REVIEW, navTarget)

        val state = coordinator.importState.value
        assertEquals(6, state.drafts.size)
        assertNotNull(state.jobId)
        assertFalse(coordinator.importProgress.value.isImporting)

        val persisted = container.repository.getImportReviewDraft(state.jobId!!)
        assertNotNull(persisted)
        assertEquals(6, persisted!!.drafts.size)
    }

    @Test
    fun startPasteImportRejectsBlankTextWithoutLaunching() {
        coordinator.startPasteImport("   \n  ", ImportMethod.LOCAL_ONLY)

        assertTrue(coordinator.importState.value.drafts.isEmpty())
        assertTrue(messages.any { it.contains("输入或粘贴") })
    }

    @Test
    fun batchDeleteDraftsAndBatchChangeDraftTypeUpdateStateCleanly() = runBlocking {
        assertTrue(coordinator.importFromText(PasteImportTemplates.fullSampleText, ImportMethod.LOCAL_ONLY))
        assertEquals(6, coordinator.importState.value.drafts.size)

        // Batch change indices 0 (SINGLE) and 3 (FILL) to MULTI
        coordinator.batchChangeDraftType(setOf(0, 3), QuestionType.MULTI)
        val afterTypeChange = coordinator.importState.value.drafts
        assertEquals(QuestionType.MULTI, afterTypeChange[0].type)
        assertEquals(QuestionType.MULTI, afterTypeChange[3].type)
        assertEquals(4, afterTypeChange[3].options.size) // Default A-D options added for FILL -> MULTI
        assertEquals(QuestionType.JUDGE, afterTypeChange[2].type)

        // Change index 0 to JUDGE -> options cleared
        coordinator.batchChangeDraftType(setOf(0), QuestionType.JUDGE)
        assertEquals(QuestionType.JUDGE, coordinator.importState.value.drafts[0].type)
        assertTrue(coordinator.importState.value.drafts[0].options.isEmpty())

        // Batch delete indices 1 and 3
        val keptStem0 = coordinator.importState.value.drafts[0].stem
        val keptStem2 = coordinator.importState.value.drafts[2].stem
        val keptStem4 = coordinator.importState.value.drafts[4].stem
        val keptStem5 = coordinator.importState.value.drafts[5].stem
        coordinator.batchDeleteDrafts(setOf(1, 3))

        val afterDelete = coordinator.importState.value.drafts
        assertEquals(4, afterDelete.size)
        assertEquals(listOf(keptStem0, keptStem2, keptStem4, keptStem5), afterDelete.map { it.stem })
        // X-pair group metadata stays intact on surviving drafts
        assertEquals(com.xjb.linti.domain.QuestionGroupType.SHARED_OPTIONS, afterDelete[2].groupType)
        assertEquals(com.xjb.linti.domain.QuestionGroupType.SHARED_OPTIONS, afterDelete[3].groupType)

        // Deleting all remaining drafts clears jobId and drafts
        coordinator.batchDeleteDrafts(setOf(0, 1, 2, 3))
        assertTrue(coordinator.importState.value.drafts.isEmpty())
        assertNull(coordinator.importState.value.jobId)
        assertTrue(coordinator.draftLocalIds.value.isEmpty())
    }

    @Test
    fun draftLocalIdsRemainStableAcrossEditsAndRemapOnDelete() = runBlocking {
        assertTrue(coordinator.importFromText(PasteImportTemplates.fullSampleText, ImportMethod.LOCAL_ONLY))
        val initialIds = coordinator.draftLocalIds.value
        assertEquals(6, initialIds.size)
        assertEquals(6, initialIds.distinct().size)

        // Editing stem/answer and changing type must not change any draft local ID
        val first = coordinator.importState.value.drafts[0]
        coordinator.updateImportDraft(0, first.copy(stem = first.stem + "（修改后）", answer = "D"))
        coordinator.batchChangeDraftType(setOf(1, 3), QuestionType.ESSAY)
        assertEquals(initialIds, coordinator.draftLocalIds.value)

        // Deleting indices 1 and 3 preserves exact IDs for indices 0, 2, 4, 5
        coordinator.batchDeleteDrafts(setOf(1, 3))
        assertEquals(
            listOf(initialIds[0], initialIds[2], initialIds[4], initialIds[5]),
            coordinator.draftLocalIds.value,
        )
    }
}
