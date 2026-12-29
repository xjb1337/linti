package com.xjb.linti.data.lanweb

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
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
class LanImportApiTest {
    private class FakeImportQueue : LanImportQueue {
        var pasteCount = 0
        var uploadCount = 0
        var lastFileName: String? = null
        var lastBytes: ByteArray? = null
        var lastMethod: ImportMethod? = null
        var reloadCount = 0

        override fun enqueuePaste(rawText: String, method: ImportMethod): Long? {
            pasteCount += 1
            lastMethod = method
            return 100L + pasteCount
        }

        override fun enqueueUploadedFile(
            fileName: String,
            mimeType: String?,
            bytes: ByteArray,
            method: ImportMethod,
        ): Long? {
            uploadCount += 1
            lastFileName = fileName
            lastBytes = bytes
            lastMethod = method
            return 200L + uploadCount
        }

        override fun snapshotTasks(): List<LanImportTaskDto> = listOf(
            LanImportTaskDto(
                taskId = 100L,
                fileName = "文本粘贴导入",
                progressText = "正在解析粘贴文本…",
                method = "LOCAL",
                kind = "txt",
                status = "RUNNING",
                queuePosition = 0,
                error = null,
                createdAt = 1L,
            ),
        )

        override fun notifyExternalReviewChanged(jobId: Long) {
            reloadCount += 1
        }
    }

    private lateinit var app: Application
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer
    private lateinit var auth: LanAuthManager
    private lateinit var router: LanApiRouter
    private lateinit var service: LanImportService
    private lateinit var fakeQueue: FakeImportQueue
    private lateinit var previewDir: File
    private lateinit var token: String
    private var now = 1_000_000L

    @Before
    fun setUp() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
        previewDir = File(app.cacheDir, "ai_import_test").apply {
            deleteRecursively()
            mkdirs()
        }
        service = LanImportService(
            repository = container.repository,
            allowedPreviewRoots = listOf(previewDir),
            clock = { now },
        )
        fakeQueue = FakeImportQueue()
        service.attachQueue(fakeQueue)
        auth = LanAuthManager(nowProvider = { now })
        val session = (auth.verifyPin(auth.currentPin, "LanImportApiTest", now) as PinVerifyResult.Success).session
        token = session.token
        router = LanApiRouter(
            repository = container.repository,
            authManager = auth,
            imageStore = container.imageStore,
            quizPreferences = container.quizPreferences,
            assetProvider = { null },
            appVersion = "test",
            clock = { now },
            allowedHostProvider = { setOf("127.0.0.1") },
            importService = service,
        )
    }

    @After
    fun tearDown() {
        container.appScope.cancel()
        runCatching { db.close() }
        previewDir.deleteRecursively()
    }

    private fun request(
        method: String,
        path: String,
        body: ByteArray = ByteArray(0),
        authenticated: Boolean = true,
        origin: String? = "http://127.0.0.1:8088",
        clientHeader: Boolean = true,
        host: String = "127.0.0.1:8088",
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpRequest {
        val headers = LinkedHashMap<String, String>()
        headers["host"] = host
        if (origin != null) headers["origin"] = origin
        if (clientHeader) headers["x-linti-client"] = "1"
        if (authenticated) headers["cookie"] = "linti_sid=$token"
        headers.putAll(extraHeaders)
        return HttpRequest(
            method = method,
            path = path,
            rawPath = path,
            queryParams = emptyMap(),
            headers = headers,
            body = body,
            remoteAddress = "127.0.0.1",
        )
    }

    private fun jsonRequest(
        method: String,
        path: String,
        payload: JSONObject,
        authenticated: Boolean = true,
        clientHeader: Boolean = true,
    ): HttpRequest = request(
        method = method,
        path = path,
        body = payload.toString().toByteArray(Charsets.UTF_8),
        authenticated = authenticated,
        clientHeader = clientHeader,
        extraHeaders = mapOf("content-type" to "application/json"),
    )

    private fun json(response: HttpResponse): JSONObject =
        JSONObject(response.body.toString(Charsets.UTF_8))

    private fun singleDraft(stem: String, answer: String = "A"): DraftQuestion = DraftQuestion(
        sourceNumber = "1",
        type = QuestionType.SINGLE,
        explicitType = QuestionType.SINGLE,
        stem = stem,
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = answer,
    )

    private suspend fun insertPendingSession(
        fileName: String,
        drafts: List<DraftQuestion>,
        previewPaths: List<String> = emptyList(),
        targetBankId: Long? = null,
        newBankName: String = "默认题库",
    ): Long {
        val job = ImportJob(
            fileName = fileName,
            mimeType = null,
            kind = "txt",
            method = ImportMethod.LOCAL_ONLY,
            status = ImportStatus.REVIEW,
            recognizedCount = drafts.size,
            confirmedCount = drafts.count { !it.needsReview },
            pendingCount = drafts.count { it.needsReview },
            failedCount = 0,
            createdAt = now,
            targetBankId = targetBankId,
        )
        val snapshot = ImportReviewSnapshot(
            fileName = fileName,
            method = ImportMethod.LOCAL_ONLY,
            kind = DocumentKind.TXT,
            drafts = drafts,
            warnings = emptyList(),
            failedCount = 0,
            targetBankId = targetBankId,
            newBankName = newBankName,
            originalPreviewPath = previewPaths.firstOrNull(),
            originalPreviewPaths = previewPaths,
        )
        return container.repository.insertImportReview(job, snapshot)
    }

    @Test
    fun rejectsUnauthenticatedBadHostAndMissingClientHeader() = runBlocking {
        val unauth = router.handle(request("GET", "/api/import/sessions", authenticated = false))
        assertEquals(401, unauth.status)

        val badHost = router.handle(request("GET", "/api/import/sessions", host = "evil.example"))
        assertEquals(403, badHost.status)
        assertEquals("FORBIDDEN_HOST", json(badHost).getString("code"))

        val missingClient = router.handle(
            jsonRequest(
                "POST",
                "/api/import/paste",
                JSONObject().put("text", "1. 测试题干\n答案：A"),
                clientHeader = false,
            ),
        )
        assertEquals(403, missingClient.status)
        assertEquals("MISSING_CLIENT_HEADER", json(missingClient).getString("code"))

        val previewUnauth = router.handle(request("GET", "/api/import/sessions/1/preview/1", authenticated = false))
        assertEquals(401, previewUnauth.status)
    }

    @Test
    fun pasteAndUploadValidateAndEnqueueIntoSharedQueue() = runBlocking {
        val okPaste = router.handle(
            jsonRequest(
                "POST",
                "/api/import/paste",
                JSONObject()
                    .put("text", "1. 下列哪项正确？\nA. 甲\nB. 乙\n答案：A")
                    .put("method", "LOCAL"),
            ),
        )
        assertEquals(202, okPaste.status)
        assertEquals(101L, json(okPaste).getLong("taskId"))
        assertEquals(1, fakeQueue.pasteCount)

        val blankPaste = router.handle(
            jsonRequest("POST", "/api/import/paste", JSONObject().put("text", "   \n")),
        )
        assertEquals(400, blankPaste.status)
        assertEquals(1, fakeQueue.pasteCount)

        val longPaste = router.handle(
            jsonRequest(
                "POST",
                "/api/import/paste",
                JSONObject().put("text", "题".repeat(LanImportUploadValidator.MAX_PASTE_CHARS + 1)),
            ),
        )
        assertEquals(413, longPaste.status)
        assertEquals(1, fakeQueue.pasteCount)

        val txtBytes = "1. 上传题目\nA. 甲\nB. 乙\n答案：A".toByteArray(Charsets.UTF_8)
        val encodedName = URLEncoder.encode("试卷.txt", Charsets.UTF_8.name())
        val okUpload = router.handle(
            request(
                "POST",
                "/api/import/upload",
                body = txtBytes,
                extraHeaders = mapOf(
                    "content-type" to "text/plain",
                    "x-linti-file-name" to encodedName,
                    "x-linti-import-method" to "LOCAL",
                ),
            ),
        )
        assertEquals(202, okUpload.status)
        assertEquals("试卷.txt", fakeQueue.lastFileName)
        assertArrayEquals(txtBytes, fakeQueue.lastBytes)

        val fakePdf = router.handle(
            request(
                "POST",
                "/api/import/upload",
                body = "not a real pdf".toByteArray(),
                extraHeaders = mapOf(
                    "content-type" to "application/pdf",
                    "x-linti-file-name" to "fake.pdf",
                    "x-linti-import-method" to "LOCAL",
                ),
            ),
        )
        assertEquals(415, fakePdf.status)
        assertEquals("CONTENT_MISMATCH", json(fakePdf).getString("code"))

        val tooLargeTxt = ByteArray(LanImportUploadValidator.MAX_TEXT_BYTES + 1) { 'a'.code.toByte() }
        val tooLarge = router.handle(
            request(
                "POST",
                "/api/import/upload",
                body = tooLargeTxt,
                extraHeaders = mapOf(
                    "content-type" to "text/plain",
                    "x-linti-file-name" to "huge.txt",
                    "x-linti-import-method" to "LOCAL",
                ),
            ),
        )
        assertEquals(413, tooLarge.status)

        service.attachQueue(null)
        val noQueue = router.handle(
            jsonRequest("POST", "/api/import/paste", JSONObject().put("text", "1. 有效题目\n答案：A")),
        )
        assertEquals(503, noQueue.status)
    }

    @Test
    fun editRevisionConflictSkipConfirmAndBatchConfirmCreateQuestions() = runBlocking {
        val jobId = insertPendingSession(
            fileName = "试卷.txt",
            drafts = listOf(
                singleDraft("原始第一大题题干"),
                singleDraft("原始第二大题题干", answer = "B"),
            ),
        )
        val initial = router.handle(request("GET", "/api/import/sessions/$jobId"))
        assertEquals(200, initial.status)
        val initialJson = json(initial)
        val rev0 = initialJson.getLong("revision")
        assertEquals(2, initialJson.getJSONArray("drafts").length())

        val edited = router.handle(
            jsonRequest(
                "PUT",
                "/api/import/sessions/$jobId/drafts/0",
                JSONObject()
                    .put("baseRevision", rev0)
                    .put("stem", "修改后的第一题题干")
                    .put("type", "SINGLE")
                    .put("answer", "A")
                    .put(
                        "options",
                        org.json.JSONArray()
                            .put(JSONObject().put("label", "A").put("text", "甲"))
                            .put(JSONObject().put("label", "B").put("text", "乙")),
                    ),
            ),
        )
        assertEquals(200, edited.status)
        val editedSession = json(edited).getJSONObject("session")
        val rev1 = editedSession.getLong("revision")
        assertTrue(rev1 > rev0)
        assertEquals("修改后的第一题题干", editedSession.getJSONArray("drafts").getJSONObject(0).getString("stem"))

        val stale = router.handle(
            jsonRequest(
                "PUT",
                "/api/import/sessions/$jobId/drafts/0",
                JSONObject().put("baseRevision", rev0).put("stem", "过期写入"),
            ),
        )
        assertEquals(409, stale.status)
        assertEquals("REVISION_CONFLICT", json(stale).getString("code"))
        assertEquals(rev1, json(stale).getJSONObject("latest").getLong("revision"))

        val skipped = router.handle(
            jsonRequest(
                "POST",
                "/api/import/sessions/$jobId/drafts/1/skip",
                JSONObject().put("baseRevision", rev1),
            ),
        )
        assertEquals(200, skipped.status)
        val afterSkip = json(skipped)
        assertEquals(1, afterSkip.getInt("remainingCount"))
        val rev2 = afterSkip.getJSONObject("session").getLong("revision")

        val confirmed = router.handle(
            jsonRequest(
                "POST",
                "/api/import/sessions/$jobId/drafts/0/confirm",
                JSONObject()
                    .put("baseRevision", rev2)
                    .put("newBankName", "局域网单题题库"),
            ),
        )
        assertEquals(200, confirmed.status)
        val confirmedJson = json(confirmed)
        assertEquals(1, confirmedJson.getInt("confirmedCount"))
        assertEquals(0, confirmedJson.getInt("remainingCount"))
        assertTrue(confirmedJson.isNull("session"))
        val questionIds = confirmedJson.getJSONArray("questionIds")
        assertEquals(1, questionIds.length())
        assertEquals(1, confirmedJson.getJSONArray("questions").length())
        val bankId = confirmedJson.getLong("bankId")
        val questions = container.repository.getQuestions(bankId)
        assertEquals(1, questions.size)
        assertEquals("修改后的第一题题干", questions.single().stem)
        assertNull(container.repository.getImportJob(jobId))
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$jobId")).status)
        assertTrue(fakeQueue.reloadCount >= 1)

        val batchJobId = insertPendingSession(
            fileName = "批量.txt",
            drafts = listOf(singleDraft("批量题目一"), singleDraft("批量题目二", answer = "B")),
        )
        val batchInitial = json(router.handle(request("GET", "/api/import/sessions/$batchJobId")))
        val batchConfirm = router.handle(
            jsonRequest(
                "POST",
                "/api/import/sessions/$batchJobId/confirm",
                JSONObject()
                    .put("baseRevision", batchInitial.getLong("revision"))
                    .put("newBankName", "局域网批量题库"),
            ),
        )
        assertEquals(200, batchConfirm.status)
        val batchJson = json(batchConfirm)
        assertEquals(2, batchJson.getInt("confirmedCount"))
        assertEquals(2, batchJson.getJSONArray("questionIds").length())
        assertNull(container.repository.getImportJob(batchJobId))
    }

    @Test
    fun skipDuplicatesDeletesSessionAndOverviewListsSharedTasks() = runBlocking {
        val jobId = insertPendingSession(
            fileName = "重复.txt",
            drafts = listOf(
                singleDraft("完全相同的题干内容用于查重"),
                singleDraft("完全相同的题干内容用于查重"),
            ),
        )
        val initial = json(router.handle(request("GET", "/api/import/sessions/$jobId")))
        val skipDup = router.handle(
            jsonRequest(
                "POST",
                "/api/import/sessions/$jobId/skip-duplicates",
                JSONObject().put("baseRevision", initial.getLong("revision")),
            ),
        )
        assertEquals(200, skipDup.status)
        val dupJson = json(skipDup)
        assertTrue(dupJson.getInt("removedCount") >= 1)

        val afterDup = json(router.handle(request("GET", "/api/import/sessions/$jobId")))
        val deleted = router.handle(request("DELETE", "/api/import/sessions/$jobId"))
        assertEquals(200, deleted.status)
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$jobId")).status)

        val job2 = insertPendingSession("概览.txt", listOf(singleDraft("用于概览的题目")))
        val overview = router.handle(request("GET", "/api/import/overview"))
        assertEquals(200, overview.status)
        val overviewJson = json(overview)
        assertEquals(1, overviewJson.getJSONArray("tasks").length())
        assertEquals(1, overviewJson.getInt("activeCount"))
        assertTrue(overviewJson.getJSONArray("sessions").length() >= 1)
        assertNotNull(container.repository.getImportJob(job2))
        assertTrue(afterDup.getJSONArray("drafts").length() >= 1)
    }

    @Test
    fun previewRequiresPendingSessionScopeAndAllowedRoot() = runBlocking {
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        )
        val validFile = File(previewDir, "page1.png").apply { writeBytes(pngBytes) }
        val jobId = insertPendingSession(
            fileName = "图片.png",
            drafts = listOf(singleDraft("带原图的题目")),
            previewPaths = listOf(validFile.absolutePath),
        )
        val preview = router.handle(request("GET", "/api/import/sessions/$jobId/preview/1"))
        assertEquals(200, preview.status)
        assertEquals("image/png", preview.headers["Content-Type"])
        assertArrayEquals(pngBytes, preview.body)

        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$jobId/preview/2")).status)
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$jobId/preview/0")).status)
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/99999/preview/1")).status)

        val outsideFile = File(app.cacheDir, "outside-preview.png").apply { writeBytes(pngBytes) }
        val outsideJobId = insertPendingSession(
            fileName = "越界.png",
            drafts = listOf(singleDraft("越界路径题目")),
            previewPaths = listOf(outsideFile.absolutePath),
        )
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$outsideJobId/preview/1")).status)

        router.handle(request("DELETE", "/api/import/sessions/$jobId"))
        assertEquals(404, router.handle(request("GET", "/api/import/sessions/$jobId/preview/1")).status)
        assertTrue(outsideFile.delete())
    }

    @Test
    fun questionQuickEditMarkReviewedAndRecentImported() = runBlocking {
        val bankId = container.repository.createBank("快速编辑题库", null, now)
        val questionId = container.repository.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "旧题干内容",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                explanation = "旧解析",
                needsReview = true,
                reviewReasons = listOf("待复核"),
                sourceFileName = "test.txt",
                createdAt = now,
                updatedAt = now,
            ),
        )
        val fetched = router.handle(request("GET", "/api/questions/$questionId/edit"))
        assertEquals(200, fetched.status)
        assertEquals("旧题干内容", json(fetched).getString("stem"))

        val saved = router.handle(
            jsonRequest(
                "PUT",
                "/api/questions/$questionId/edit",
                JSONObject()
                    .put("stem", "快速编辑后的题干")
                    .put("type", "SINGLE")
                    .put("answer", "B")
                    .put("explanation", "新解析")
                    .put(
                        "options",
                        org.json.JSONArray()
                            .put(JSONObject().put("label", "A").put("text", "甲"))
                            .put(JSONObject().put("label", "B").put("text", "乙")),
                    ),
            ),
        )
        assertEquals(200, saved.status)
        val stored = container.repository.getQuestion(questionId)
        assertNotNull(stored)
        assertEquals("快速编辑后的题干", stored!!.stem)
        assertEquals("B", stored.answer)
        assertEquals("新解析", stored.explanation)

        val invalid = router.handle(
            jsonRequest(
                "PUT",
                "/api/questions/$questionId/edit",
                JSONObject()
                    .put("stem", "无效答案题干")
                    .put("type", "SINGLE")
                    .put("answer", "Z"),
            ),
        )
        assertEquals(422, invalid.status)

        val reviewed = router.handle(
            jsonRequest(
                "PUT",
                "/api/questions/$questionId/review",
                JSONObject().put("needsReview", false),
            ),
        )
        assertEquals(200, reviewed.status)
        assertFalse(container.repository.getQuestion(questionId)!!.needsReview)

        val recent = router.handle(request("GET", "/api/import/recent"))
        assertEquals(200, recent.status)
        val recentQuestions = json(recent).getJSONArray("questions")
        assertTrue((0 until recentQuestions.length()).any {
            recentQuestions.getJSONObject(it).getLong("id") == questionId
        })
    }
}
