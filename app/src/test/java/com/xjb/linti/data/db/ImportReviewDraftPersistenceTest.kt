package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xjb.linti.data.backup.BackupCodec
import com.xjb.linti.data.backup.BackupPayload
import com.xjb.linti.data.import.ConfirmImportResult
import com.xjb.linti.data.import.ConfirmImportUseCase
import com.xjb.linti.data.import.ConfirmTarget
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.import.SplitDraftProblem
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.QuestionGroupType
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class ImportReviewDraftPersistenceTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), LintiDatabase::class.java)

    @Before
    fun addSchemas() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val apk = requireNotNull(System.getProperty("linti.test.schemaApk"))
        listOf(instrumentation.context.assets, instrumentation.targetContext.assets).forEach { assets ->
            check(assets.javaClass.getMethod("addAssetPath", String::class.java).invoke(assets, apk) as Int != 0)
        }
    }

    @Test
    fun migrate13To14CreatesImportReviewDraftsAndCascadesOnDelete() {
        val name = "import-review-13-14.db"
        helper.createDatabase(name, 13).use { db ->
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (1, 'a.docx', 'docx', 'AI', 'REVIEW', 2, 1, 1, 0, 100, '[]')",
            )
        }
        helper.runMigrationsAndValidate(name, 14, true, MIGRATION_13_14).use { db ->
            db.execSQL("PRAGMA foreign_keys=ON")
            db.execSQL("INSERT INTO import_review_drafts (job_id, payload_json, updated_at) VALUES (1, '{}', 200)")
            db.execSQL("DELETE FROM import_jobs WHERE id = 1")
            db.query("SELECT * FROM import_review_drafts").use { assertEquals(0, it.count) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate13Through16PreservesImportReviewDrafts() {
        val name = "import-review-13-16.db"
        helper.createDatabase(name, 13).use { db ->
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (1, 'a.docx', 'docx', 'AI', 'REVIEW', 2, 1, 1, 0, 100, '[]')",
            )
        }
        helper.runMigrationsAndValidate(name, 14, true, MIGRATION_13_14).use { db ->
            db.execSQL("INSERT INTO import_review_drafts (job_id, payload_json, updated_at) VALUES (1, '{}', 200)")
        }
        helper.runMigrationsAndValidate(name, 16, true, MIGRATION_14_15, MIGRATION_15_16).use { db ->
            db.query("SELECT job_id, updated_at FROM import_review_drafts WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1L, c.getLong(0))
                assertEquals(200L, c.getLong(1))
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun codecRoundTripsDraftsAndSplitProblems() {
        val imageFileName = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef.png"
        val snapshot = ImportReviewSnapshot(
            fileName = "exam.pdf",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    explicitType = QuestionType.SINGLE,
                    stem = "下列哪项正确？",
                    options = listOf(QuestionOption("A", "选项一"), QuestionOption("B", "选项二")),
                    answer = "A",
                    explanation = "解析",
                    needsReview = true,
                    reviewReasons = listOf("AI 识别结果，请人工确认"),
                    sourceFileName = "exam.pdf",
                    images = listOf(QuestionImage(imageFileName, 100, 80)),
                    draftGroupKey = "grp-1",
                    groupType = QuestionGroupType.SHARED_OPTIONS,
                    sharedStem = "共用材料",
                    sharedOptions = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    groupOrder = 1,
                ),
            ),
            warnings = listOf("提示"),
            failedCount = 0,
            targetBankId = 42L,
            newBankName = "新题库",
            isSplitFile = true,
            answerFileName = "ans.txt",
            splitProblems = mapOf(0 to SplitDraftProblem.Conflict("A", "B")),
            ocrSourceName = "PDF",
            requiresValidAnswers = true,
            sourcePages = mapOf(0 to 2),
        )
        val decoded = ImportReviewCodec.decode(ImportReviewCodec.encode(snapshot))
        assertEquals(snapshot, decoded)
        assertEquals(listOf(imageFileName), ImportReviewCodec.extractImageFileNames(ImportReviewCodec.encode(snapshot)))
    }

    @Test
    fun codecRoundTripsAiFailuresAndTruncatedFlag() {
        val snapshot = ImportReviewSnapshot(
            fileName = "ai.pdf",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            drafts = emptyList(),
            warnings = emptyList(),
            failedCount = 2,
            targetBankId = null,
            newBankName = "AI 题库",
            aiFailures = listOf(
                com.xjb.linti.data.import.AiParseFailure(
                    kind = com.xjb.linti.data.import.AiParseFailureKind.ITEM,
                    batchNumber = 1,
                    itemNumber = 2,
                    pageNumber = 3,
                    reason = "缺少题干",
                ),
                com.xjb.linti.data.import.AiParseFailure(
                    kind = com.xjb.linti.data.import.AiParseFailureKind.BATCH,
                    batchNumber = 2,
                    reason = "批次失败",
                ),
            ),
            aiTruncated = true,
        )
        assertEquals(snapshot, ImportReviewCodec.decode(ImportReviewCodec.encode(snapshot)))
        val legacy = org.json.JSONObject(ImportReviewCodec.encode(snapshot)).apply {
            remove("aiFailures")
            remove("aiTruncated")
        }
        val legacyDecoded = ImportReviewCodec.decodeStrict(legacy.toString())
        assertTrue(legacyDecoded.aiFailures.isEmpty())
        assertTrue(!legacyDecoded.aiTruncated)
    }

    @Test
    fun codecRejectsWrongTypesInPresentNestedFieldsButAllowsMissingLegacyFields() {
        val imageFileName = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef.png"
        val snapshot = ImportReviewSnapshot(
            fileName = "strict.txt",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.TXT,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = "题干",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    images = listOf(QuestionImage(imageFileName, 100, 80)),
                    acceptedAnswers = listOf(listOf("甲")),
                    sharedOptions = listOf(QuestionOption("A", "甲")),
                    sourceFileName = "strict.txt",
                ),
            ),
            warnings = listOf("提示"),
            failedCount = 0,
            targetBankId = null,
            newBankName = "严格题库",
        )
        val encoded = ImportReviewCodec.encode(snapshot)
        val malformedCases = listOf<Pair<String, (JSONObject) -> Unit>>(
            "images 不是数组" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("images", "broken")
            },
            "images 元素不是对象" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("images", JSONArray().put(42))
            },
            "options 不是数组" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("options", "broken")
            },
            "option 元素不是对象" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("options", JSONArray().put(42))
            },
            "acceptedAnswers 形状错误" to { root ->
                root.getJSONArray("drafts").getJSONObject(0)
                    .put("acceptedAnswers", JSONArray().put("甲"))
            },
            "未知题型" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("type", "UNKNOWN")
            },
            "warnings 元素不是字符串" to { root ->
                root.put("warnings", JSONArray().put(42))
            },
            "confidence 不是数字" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put("confidence", "high")
            },
            "aiFailures 缺少 kind" to { root ->
                root.put("aiFailures", JSONArray().put(JSONObject()))
            },
            "images 超过上限" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put(
                    "images",
                    JSONArray().apply {
                        repeat(5) {
                            put(JSONObject().put("fileName", imageFileName).put("width", 100).put("height", 80))
                        }
                    },
                )
            },
            "image 尺寸无效" to { root ->
                root.getJSONArray("drafts").getJSONObject(0).put(
                    "images",
                    JSONArray().put(JSONObject().put("fileName", imageFileName).put("width", 0).put("height", 80)),
                )
            },
            "sourcePages 题目序号无效" to { root ->
                root.put("sourcePages", JSONObject().put("x", 2))
            },
            "splitProblems 缺少 kind" to { root ->
                root.put("splitProblems", JSONObject().put("0", JSONObject()))
            },
        )
        malformedCases.forEach { (label, mutate) ->
            val root = JSONObject(encoded)
            mutate(root)
            val failure = runCatching { ImportReviewCodec.decodeStrict(root.toString()) }.exceptionOrNull()
            assertTrue("$label 应被拒绝，实际结果：$failure", failure is ImportReviewFormatException)
        }

        val minimal = JSONObject().put(
            "drafts",
            JSONArray().put(JSONObject().put("stem", "旧版仅保存题干")),
        )
        val decoded = ImportReviewCodec.decodeStrict(minimal.toString())
        assertEquals("旧版仅保存题干", decoded.drafts.single().stem)
        assertEquals(QuestionType.SINGLE, decoded.drafts.single().type)
        assertTrue(decoded.drafts.single().images.isEmpty())
    }

    @Test
    fun repositoryClassifiesValidJsonWithMalformedNestedDraftAsCorrupt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LintiRepository(db)
            val jobId = repo.insertImportJob(
                ImportJob(
                    fileName = "migrated.txt",
                    mimeType = "text/plain",
                    kind = "txt",
                    method = ImportMethod.AI_ONLY,
                    status = ImportStatus.REVIEW,
                    recognizedCount = 1,
                    confirmedCount = 0,
                    pendingCount = 1,
                    failedCount = 0,
                    createdAt = 1L,
                ),
            )
            val malformed = JSONObject(
                ImportReviewCodec.encode(
                    ImportReviewSnapshot(
                        fileName = "migrated.txt",
                        method = ImportMethod.AI_ONLY,
                        kind = DocumentKind.TXT,
                        drafts = listOf(
                            DraftQuestion(
                                sourceNumber = "1",
                                type = QuestionType.SINGLE,
                                stem = "迁移草稿",
                                sourceFileName = "migrated.txt",
                            ),
                        ),
                        warnings = emptyList(),
                        failedCount = 0,
                        targetBankId = null,
                        newBankName = "迁移题库",
                    ),
                ),
            ).apply {
                getJSONArray("drafts").getJSONObject(0).put("images", "broken")
            }
            db.importReviewDraftDao().upsert(
                ImportReviewDraftEntity(jobId, malformed.toString(), 1L),
            )

            assertTrue(
                "合法 JSON 中的错误嵌套类型不能按可继续草稿加载",
                repo.lookupImportReviewDraft(jobId) is ImportReviewDraftLookup.Corrupt,
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun chunkAssemblyRejectsChecksumMismatchAndInvalidUtf8() {
        val validBytes = """{"drafts":[]}""".toByteArray(Charsets.UTF_8)
        val validManifest = ImportReviewDraftManifestEntity(
            jobId = 1L,
            formatVersion = ImportReviewDraftStorage.FORMAT_VERSION,
            chunkCount = 1,
            totalBytes = validBytes.size.toLong(),
            draftCount = 0,
            checksum = ImportReviewDraftStorage.sha256Hex(validBytes),
            updatedAt = 1L,
        )
        val corruptedBytes = validBytes.copyOf().also { it[0] = '['.code.toByte() }
        val checksumFailure = runCatching {
            ImportReviewDraftStorage.assemble(
                validManifest,
                listOf(ImportReviewDraftChunkEntity(1L, 0, corruptedBytes)),
            )
        }.exceptionOrNull()
        assertTrue(checksumFailure is ImportReviewFormatException)
        assertEquals("草稿校验值不一致", (checksumFailure as ImportReviewFormatException).category)

        val invalidUtf8 = byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28.toByte(), '}'.code.toByte())
        val invalidUtf8Manifest = validManifest.copy(
            totalBytes = invalidUtf8.size.toLong(),
            checksum = ImportReviewDraftStorage.sha256Hex(invalidUtf8),
        )
        val utf8Failure = runCatching {
            ImportReviewDraftStorage.assemble(
                invalidUtf8Manifest,
                listOf(ImportReviewDraftChunkEntity(1L, 0, invalidUtf8)),
            )
        }.exceptionOrNull()
        assertTrue(utf8Failure is ImportReviewFormatException)
        assertEquals("草稿内容不是有效 UTF-8", (utf8Failure as ImportReviewFormatException).category)
    }

    @Test
    fun repositorySavesRestoresAndCleansDraftOnConfirm() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LintiRepository(db)
            val jobId = repo.insertImportJob(
                ImportJob(
                    fileName = "ai.txt",
                    mimeType = "text/plain",
                    kind = "txt",
                    method = ImportMethod.AI_ONLY,
                    status = ImportStatus.REVIEW,
                    recognizedCount = 1,
                    confirmedCount = 0,
                    pendingCount = 1,
                    failedCount = 0,
                    createdAt = 100L,
                ),
            )
            val draft = DraftQuestion(
                sourceNumber = "1",
                type = QuestionType.SINGLE,
                stem = "题干",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                needsReview = true,
                reviewReasons = listOf("待核对"),
                sourceFileName = "ai.txt",
            )
            repo.saveImportReviewDraft(
                jobId = jobId,
                snapshot = ImportReviewSnapshot(
                    fileName = "ai.txt",
                    method = ImportMethod.AI_ONLY,
                    kind = DocumentKind.TXT,
                    drafts = listOf(draft),
                    warnings = emptyList(),
                    failedCount = 0,
                    targetBankId = null,
                    newBankName = "AI 题库",
                ),
            )

            // 模拟编辑后再次保存
            val editedDraft = draft.copy(stem = "修改后题干", needsReview = false, reviewReasons = emptyList())
            repo.saveImportReviewDraft(
                jobId = jobId,
                snapshot = ImportReviewSnapshot(
                    fileName = "ai.txt",
                    method = ImportMethod.AI_ONLY,
                    kind = DocumentKind.TXT,
                    drafts = listOf(editedDraft),
                    warnings = emptyList(),
                    failedCount = 0,
                    targetBankId = null,
                    newBankName = "AI 题库",
                ),
            )
            val restored = repo.getImportReviewDraft(jobId)
            assertNotNull(restored)
            assertEquals("修改后题干", restored!!.drafts.single().stem)
            val updatedJob = repo.getImportJob(jobId)!!
            assertEquals(0, updatedJob.pendingCount)
            assertEquals(1, updatedJob.confirmedCount)

            // 确认入库后，草稿应被清理且 job 关联到目标题库
            val result = ConfirmImportUseCase(repo).execute(
                drafts = restored.drafts,
                target = ConfirmTarget(bankId = null, newBankName = restored.newBankName),
                sourceFileName = restored.fileName,
                importJobId = jobId,
            )
            assertTrue(result is ConfirmImportResult.Success)
            assertNull(repo.getImportReviewDraft(jobId))
            assertNull(db.importReviewDraftDao().getManifest(jobId))
            assertTrue(db.importReviewDraftDao().getChunks(jobId).isEmpty())
            val confirmedJob = repo.getImportJob(jobId)!!
            assertEquals(ImportStatus.CONFIRMED, confirmedJob.status)
            assertNotNull(confirmedJob.targetBankId)

            // 离开页面时排队的保存不能恢复已入库草稿，也不能再次入库。
            repo.saveImportReviewDraft(jobId, restored)
            assertNull(repo.getImportReviewDraft(jobId))
            val retry = ConfirmImportUseCase(repo).execute(
                drafts = restored.drafts,
                target = ConfirmTarget(bankId = null, newBankName = "重复导入"),
                sourceFileName = restored.fileName,
                importJobId = jobId,
            )
            assertTrue(retry is ConfirmImportResult.Failure)
            assertEquals(1, repo.getBanks().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun pendingReviewsRequireADraftAndReactWhenItIsInsertedOrDeleted() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LintiRepository(db)
            val draftless = ImportJob(
                fileName = "legacy.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.AI_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = 100L,
            )
            val recoverable = ImportJob(
                fileName = "recoverable.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.AI_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 0,
                pendingCount = 1,
                failedCount = 0,
                createdAt = 200L,
            )
            val draftlessId = repo.insertImportJob(draftless)
            val recoverableId = repo.insertImportJob(recoverable)
            repo.saveImportReviewDraft(
                jobId = recoverableId,
                snapshot = ImportReviewSnapshot(
                    fileName = "recoverable.txt",
                    method = ImportMethod.AI_ONLY,
                    kind = DocumentKind.TXT,
                    drafts = listOf(
                        DraftQuestion(
                            sourceNumber = "1",
                            type = QuestionType.SINGLE,
                            stem = "可恢复题干",
                            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                            answer = "A",
                            sourceFileName = "recoverable.txt",
                        ),
                    ),
                    warnings = emptyList(),
                    failedCount = 0,
                    targetBankId = null,
                    newBankName = "虚构题库",
                ),
            )
            assertEquals(listOf(recoverableId), repo.pendingImportReviews.first().map { it.id })
            assertEquals(listOf(draftlessId), repo.unrecoverableImportReviews.first().map { it.id })

            db.importReviewDraftDao().deleteByJobId(recoverableId)
            assertTrue(repo.pendingImportReviews.first().isEmpty())
            assertEquals(
                listOf(recoverableId, draftlessId),
                repo.unrecoverableImportReviews.first().map { it.id },
            )
            assertNotNull(repo.getImportJob(recoverableId))
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate13ToLatestKeepsDraftlessReviewAsHistoryButNotPending() {
        val name = "import-review-history-13-latest.db"
        helper.createDatabase(name, 13).use { db ->
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (1, 'legacy.docx', 'docx', 'AI', 'REVIEW', 2, 1, 1, 0, 100, '[]')",
            )
        }
        helper.runMigrationsAndValidate(
            name,
            19,
            true,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
            MIGRATION_18_19,
        ).close()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val room = Room.databaseBuilder(context, LintiDatabase::class.java, name)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LintiRepository(room)
            runBlocking {
                assertNotNull(repo.getImportJob(1))
                assertTrue(repo.pendingImportReviews.first().isEmpty())
                assertEquals(listOf(1L), repo.unrecoverableImportReviews.first().map { it.id })
            }
        } finally {
            room.close()
        }
    }

    @Test
    fun versionTwelveBackupRestoresDraftlessReviewAsHistoryOnly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LintiRepository(db)
            val legacy = ImportJob(
                id = 9,
                fileName = "legacy-v12.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.AI_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 2,
                confirmedCount = 1,
                pendingCount = 1,
                failedCount = 0,
                createdAt = 50L,
            )
            val json = BackupCodec.encode(
                BackupPayload(
                    version = 12,
                    exportedAt = 1,
                    importJobs = listOf(legacy.toEntity()),
                ),
            )
            repo.restoreBackupJson(json)
            assertNotNull(repo.getImportJob(9))
            assertTrue(repo.pendingImportReviews.first().isEmpty())
            assertEquals(listOf(9L), repo.unrecoverableImportReviews.first().map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun invalidDraftChunksAreRejectedBeforeLoadingBlobs() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            val dao = db.importReviewDraftDao()
            val jobId = repo.insertImportJob(
                ImportJob(
                    fileName = "broken.txt", mimeType = "text/plain", kind = "txt",
                    method = ImportMethod.AI_ONLY, status = ImportStatus.REVIEW,
                    recognizedCount = 1, confirmedCount = 0, pendingCount = 1, failedCount = 0, createdAt = 1L,
                ),
            )
            dao.upsert(ImportReviewDraftEntity(jobId, ImportReviewDraftStorage.CHUNKED_PLACEHOLDER, 1L))
            val manifest = ImportReviewDraftManifestEntity(
                jobId = jobId, formatVersion = ImportReviewDraftStorage.FORMAT_VERSION, chunkCount = 1,
                totalBytes = 1L, draftCount = 1, checksum = ImportReviewDraftStorage.sha256Hex(byteArrayOf(1)),
                updatedAt = 1L,
            )
            dao.upsertManifest(manifest)
            val first = ImportReviewDraftChunkEntity(jobId, 0, byteArrayOf(1))
            dao.insertChunks(listOf(first))
            assertEquals(1, dao.getChunks(jobId).size)
            suspend fun assertRejected() {
                assertTrue("异常分块不应传出 SQLite", dao.getChunks(jobId).isEmpty())
                assertTrue(repo.lookupImportReviewDraft(jobId) is ImportReviewDraftLookup.Corrupt)
                assertTrue(runCatching { repo.exportBackupJson() }.isFailure)
            }
            dao.insertChunks(listOf(ImportReviewDraftChunkEntity(jobId, 0, ByteArray(ImportReviewDraftStorage.CHUNK_SIZE_BYTES + 1))))
            assertRejected()
            dao.insertChunks(listOf(first, ImportReviewDraftChunkEntity(jobId, 1, byteArrayOf(1))))
            assertRejected()
            dao.upsertManifest(
                manifest.copy(
                    chunkCount = ImportReviewDraftStorage.MAX_CHUNK_COUNT + 1,
                    totalBytes = ImportReviewDraftStorage.MAX_PAYLOAD_BYTES + 1,
                ),
            )
            dao.insertChunks((0..ImportReviewDraftStorage.MAX_CHUNK_COUNT).map { ImportReviewDraftChunkEntity(jobId, it, byteArrayOf(1)) })
            assertRejected()
        } finally {
            db.close()
        }
    }

    @Test
    fun concurrentSaveCannotMixManifestAndChunksDuringLookup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val manifestRead = CompletableDeferred<Unit>()
        val releaseLookup = CompletableDeferred<Unit>()
        val saveCompleted = CompletableDeferred<Unit>()
        val repo = LintiRepository(db)
        var interceptLookup = true
        repo.afterImportReviewManifestReadForTest = {
            if (interceptLookup) {
                interceptLookup = false
                manifestRead.complete(Unit)
                releaseLookup.await()
            }
        }
        fun snapshot(stem: String) = ImportReviewSnapshot(
            fileName = "concurrent.txt",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.TXT,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = stem,
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "concurrent.txt",
                ),
            ),
            warnings = emptyList(),
            failedCount = 0,
            targetBankId = null,
            newBankName = "并发题库",
        )
        val jobId = repo.insertImportReview(
            ImportJob(
                fileName = "concurrent.txt",
                mimeType = "text/plain",
                kind = "txt",
                method = ImportMethod.AI_ONLY,
                status = ImportStatus.REVIEW,
                recognizedCount = 1,
                confirmedCount = 1,
                pendingCount = 0,
                failedCount = 0,
                createdAt = 100L,
            ),
            snapshot("旧版本"),
        )
        val lookup = async(Dispatchers.Default) { repo.lookupImportReviewDraft(jobId) }
        val save = launch(Dispatchers.Default) {
            try {
                repo.saveImportReviewDraft(jobId, snapshot("新版本"))
            } finally {
                saveCompleted.complete(Unit)
            }
        }
        try {
            manifestRead.await()
            val committedDuringLookup = withTimeoutOrNull(500) {
                saveCompleted.await()
                true
            } ?: false
            releaseLookup.complete(Unit)
            val result = lookup.await()
            save.join()

            assertFalse("保存在查找事务结束前提交，可能拼出跨代草稿", committedDuringLookup)
            assertTrue("并发查找应返回一致的旧版本，实际为 $result", result is ImportReviewDraftLookup.Available)
            assertEquals(
                "旧版本",
                (result as ImportReviewDraftLookup.Available).snapshot.drafts.single().stem,
            )
            val latest = repo.lookupImportReviewDraft(jobId) as ImportReviewDraftLookup.Available
            assertEquals("新版本", latest.snapshot.drafts.single().stem)
        } finally {
            releaseLookup.complete(Unit)
            lookup.await()
            save.join()
            db.close()
        }
    }
}
