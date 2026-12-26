package com.xjb.linti.data.images

import android.app.Application
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.ImportReviewCodec
import com.xjb.linti.data.db.ImportReviewDraftEntity
import com.xjb.linti.data.db.ImportReviewDraftStorage
import com.xjb.linti.data.db.ImportReviewSnapshot
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportJob
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ImportStatus
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuestionImageConcurrencyTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class Fixture(
        val db: LintiDatabase,
        val store: QuestionImageStore,
        val repo: LintiRepository,
    )

    private fun fixture(
        directory: File,
        hooks: QuestionImageStoreHooks = QuestionImageStoreHooks(),
    ): Fixture {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val store = QuestionImageStore(directory, hooks)
        return Fixture(db, store, LintiRepository(db, store))
    }

    private fun graphic(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(24, 18, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val output = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        bitmap.recycle()
        return output.toByteArray()
    }

    private suspend fun addQuestion(fixture: Fixture, bankId: Long, color: Int): Pair<Long, QuestionImage> {
        val image = fixture.store.import(ByteArrayInputStream(graphic(color)))
        val questionId = fixture.repo.saveQuestion(
            Question(
                bankId = bankId,
                sourceNumber = "1",
                stem = "虚构图片题",
                options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                answer = "A",
                sourceFileName = "测试",
                images = listOf(image),
            ),
        )
        fixture.store.release(image)
        return questionId to image
    }

    private suspend fun backupWithImage(directory: File, color: Int): Pair<ByteArray, QuestionImage> {
        val source = fixture(directory)
        try {
            val bankId = source.repo.createBank("来源题库")
            val (_, image) = addQuestion(source, bankId, color)
            val output = ByteArrayOutputStream()
            source.repo.exportBackup(output)
            return output.toByteArray() to image
        } finally {
            source.db.close()
        }
    }

    private suspend fun shareWithImage(directory: File, color: Int): Pair<ByteArray, QuestionImage> {
        val source = fixture(directory)
        try {
            val bankId = source.repo.createBank("来源题库")
            val (_, image) = addQuestion(source, bankId, color)
            val output = ByteArrayOutputStream()
            source.repo.exportBankShare(bankId, output)
            return output.toByteArray() to image
        } finally {
            source.db.close()
        }
    }

    @Test
    fun `cleanup is serialized with restore and cannot delete the committed image`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("restore-source"), Color.RED)
        val cleanPaused = CompletableDeferred<Unit>()
        val releaseClean = CompletableDeferred<Unit>()
        val restoreWaiting = CompletableDeferred<Unit>()
        val restoreInstalled = CompletableDeferred<Unit>()
        val watchRestore = AtomicBoolean(false)
        val firstClean = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterCleanupReferencesRead = {
                if (firstClean.compareAndSet(true, false)) {
                    cleanPaused.complete(Unit)
                    releaseClean.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchRestore.get()) restoreWaiting.complete(Unit)
            },
            afterStagedImagesInstalled = { restoreInstalled.complete(Unit) },
        )
        val destination = fixture(temporary.newFolder("restore-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val cleanJob = scope.launch { destination.repo.cleanImages() }
            cleanPaused.await()
            watchRestore.set(true)
            val restoreJob = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            val waited = select<Boolean> {
                restoreWaiting.onAwait { true }
                restoreInstalled.onAwait { false }
            }
            assertTrue("恢复必须等待正在清理同一图片目录的任务", waited)
            releaseClean.complete(Unit)
            cleanJob.join()
            restoreJob.join()
            assertTrue(destination.store.file(image).exists())
            assertEquals(listOf(image), destination.repo.getAllQuestions().single().images)
        } finally {
            releaseClean.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cleanup is serialized with bank share import and preserves the imported image`() = runBlocking {
        val (share, image) = shareWithImage(temporary.newFolder("share-source"), Color.GREEN)
        val cleanPaused = CompletableDeferred<Unit>()
        val releaseClean = CompletableDeferred<Unit>()
        val importWaiting = CompletableDeferred<Unit>()
        val importInstalled = CompletableDeferred<Unit>()
        val watchImport = AtomicBoolean(false)
        val firstClean = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterCleanupReferencesRead = {
                if (firstClean.compareAndSet(true, false)) {
                    cleanPaused.complete(Unit)
                    releaseClean.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchImport.get()) importWaiting.complete(Unit)
            },
            afterStagedImagesInstalled = { importInstalled.complete(Unit) },
        )
        val destination = fixture(temporary.newFolder("share-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val cleanJob = scope.launch { destination.repo.cleanImages() }
            cleanPaused.await()
            watchImport.set(true)
            val importJob = scope.launch {
                destination.repo.importBankShare(ByteArrayInputStream(share))
            }
            val waited = select<Boolean> {
                importWaiting.onAwait { true }
                importInstalled.onAwait { false }
            }
            assertTrue("分享导入必须等待正在清理同一图片目录的任务", waited)
            releaseClean.complete(Unit)
            cleanJob.join()
            importJob.join()
            assertTrue(destination.store.file(image).exists())
            assertEquals(listOf(image), destination.repo.getAllQuestions().single().images)
        } finally {
            releaseClean.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cleanup is serialized with pending review image publish`() = runBlocking {
        val cleanPaused = CompletableDeferred<Unit>()
        val releaseClean = CompletableDeferred<Unit>()
        val publishWaiting = CompletableDeferred<Unit>()
        val watchPublish = AtomicBoolean(false)
        val firstClean = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterCleanupReferencesRead = {
                if (firstClean.compareAndSet(true, false)) {
                    cleanPaused.complete(Unit)
                    releaseClean.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchPublish.get()) publishWaiting.complete(Unit)
            },
        )
        val destination = fixture(temporary.newFolder("review-publish-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val cleanJob = scope.launch { destination.repo.cleanImages() }
            cleanPaused.await()

            val image = destination.store.import(ByteArrayInputStream(graphic(Color.RED)))
            watchPublish.set(true)
            val publishDone = CompletableDeferred<Unit>()
            val publishJob = scope.launch {
                try {
                    val draft = DraftQuestion(
                        sourceNumber = "1",
                        type = QuestionType.SINGLE,
                        stem = "虚构校对题",
                        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                        answer = "A",
                        sourceFileName = "题目.pdf",
                        images = listOf(image),
                    )
                    destination.repo.insertImportReview(
                        ImportJob(
                            fileName = "题目.pdf",
                            mimeType = "application/pdf",
                            kind = "pdf",
                            method = ImportMethod.LOCAL_ONLY,
                            status = ImportStatus.REVIEW,
                            recognizedCount = 1,
                            confirmedCount = 1,
                            pendingCount = 0,
                            failedCount = 0,
                            createdAt = 100,
                        ),
                        ImportReviewSnapshot(
                            fileName = "题目.pdf",
                            method = ImportMethod.LOCAL_ONLY,
                            kind = DocumentKind.PDF,
                            drafts = listOf(draft),
                            warnings = emptyList(),
                            failedCount = 0,
                            targetBankId = null,
                            newBankName = "新题库",
                        ),
                    )
                    destination.store.release(image)
                } finally {
                    publishDone.complete(Unit)
                }
            }
            val waited = select<Boolean> {
                publishWaiting.onAwait { true }
                publishDone.onAwait { false }
            }
            assertTrue("发布校对草稿前必须等待正在清理同一图片目录的任务", waited)
            releaseClean.complete(Unit)
            cleanJob.join()
            publishJob.join()
            assertTrue(destination.store.file(image).exists())
        } finally {
            releaseClean.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cleanup is serialized with confirmed import image publish`() = runBlocking {
        val cleanPaused = CompletableDeferred<Unit>()
        val releaseClean = CompletableDeferred<Unit>()
        val confirmWaiting = CompletableDeferred<Unit>()
        val watchConfirm = AtomicBoolean(false)
        val firstClean = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterCleanupReferencesRead = {
                if (firstClean.compareAndSet(true, false)) {
                    cleanPaused.complete(Unit)
                    releaseClean.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchConfirm.get()) confirmWaiting.complete(Unit)
            },
        )
        val destination = fixture(temporary.newFolder("confirm-publish-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bankId = destination.repo.createBank("目标题库")
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val cleanJob = scope.launch { destination.repo.cleanImages() }
            cleanPaused.await()

            val image = destination.store.import(ByteArrayInputStream(graphic(Color.GREEN)))
            watchConfirm.set(true)
            val confirmDone = CompletableDeferred<Unit>()
            val confirmJob = scope.launch {
                try {
                    destination.repo.inImportTransaction {
                        destination.repo.insertImportQuestions(
                            listOf(
                                Question(
                                    bankId = bankId,
                                    sourceNumber = "1",
                                    stem = "虚构入库题",
                                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                                    answer = "A",
                                    sourceFileName = "题目.pdf",
                                    images = listOf(image),
                                ),
                            ),
                        )
                    }
                    destination.store.release(image)
                } finally {
                    confirmDone.complete(Unit)
                }
            }
            val waited = select<Boolean> {
                confirmWaiting.onAwait { true }
                confirmDone.onAwait { false }
            }
            assertTrue("发布正式题目图片前必须等待正在清理同一图片目录的任务", waited)
            releaseClean.complete(Unit)
            cleanJob.join()
            confirmJob.join()
            assertTrue(destination.store.file(image).exists())
            assertEquals(listOf(image), destination.repo.getQuestions(bankId).single().images)
        } finally {
            releaseClean.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cancellation after transaction commit does not roll back committed images`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("commit-source"), Color.RED)
        val committed = CompletableDeferred<Unit>()
        val holdAfterCommit = CompletableDeferred<Unit>()
        val hooks = QuestionImageStoreHooks(
            afterStagedTransactionCommitted = {
                committed.complete(Unit)
                holdAfterCommit.await()
            },
        )
        val destination = fixture(temporary.newFolder("commit-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            committed.await()
            job.cancelAndJoin()
            assertTrue(destination.store.file(image).exists())
            assertEquals(listOf(image), destination.repo.getAllQuestions().single().images)
        } finally {
            holdAfterCommit.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cancellation observed when transaction returns cannot roll back committed images`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("returned-source"), Color.MAGENTA)
        val returned = CompletableDeferred<Unit>()
        val continueReturn = CompletableDeferred<Unit>()
        val hooks = QuestionImageStoreHooks(
            afterStagedTransactionReturned = {
                returned.complete(Unit)
                continueReturn.await()
            },
        )
        val destination = fixture(temporary.newFolder("returned-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            returned.await()
            job.cancel()
            continueReturn.complete(Unit)
            job.join()
            assertTrue(destination.store.file(image).exists())
            assertEquals(listOf(image), destination.repo.getAllQuestions().single().images)
        } finally {
            continueReturn.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `sqlite commit failure rolls back staged images and preserves sentinel data`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("failed-commit-source"), Color.YELLOW)
        val destinationRoot = temporary.newFolder("failed-commit-dest")
        val dbFile = File(destinationRoot, "failed-commit.db")
        val context = ApplicationProvider.getApplicationContext<Application>()
        lateinit var db: LintiDatabase
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                val raw = db.openHelper.writableDatabase
                check(raw.query("PRAGMA foreign_keys").use { it.moveToFirst() && it.getInt(0) == 1 }) {
                    "测试需要启用 SQLite 外键约束"
                }
                raw.execSQL("PRAGMA defer_foreign_keys = ON")
                check(raw.query("PRAGMA defer_foreign_keys").use { it.moveToFirst() && it.getInt(0) == 1 }) {
                    "测试需要延迟外键检查到 COMMIT"
                }
                raw.execSQL(
                    "INSERT INTO question_images (question_id, position, file_name, width, height) VALUES (?, ?, ?, ?, ?)",
                    arrayOf<Any>(9_999_999L, 7, image.fileName, image.width, image.height),
                )
            },
        )
        db = Room.databaseBuilder(context, LintiDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        val store = QuestionImageStore(File(destinationRoot, "images").apply { mkdirs() }, hooks)
        val destination = Fixture(db, store, LintiRepository(db, store))
        try {
            val sentinelBank = destination.repo.createBank("提交失败哨兵题库")
            destination.db.openHelper.writableDatabase.execSQL("PRAGMA foreign_keys = ON")

            val error = runCatching {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }.exceptionOrNull()

            assertTrue("提交异常必须原样暴露，实际为 $error", error is SQLiteException)
            assertFalse("数据库回滚后不得遗留本次安装的图片", destination.store.file(image).exists())
            destination.db.close()
            db = Room.databaseBuilder(context, LintiDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val reopened = LintiRepository(db, store)
            assertEquals(listOf("提交失败哨兵题库"), reopened.getBanks().map { it.name })
        } finally {
            if (!db.isOpen) {
                db = Room.databaseBuilder(context, LintiDatabase::class.java, dbFile.absolutePath)
                    .allowMainThreadQueries()
                    .build()
            }
            db.close()
        }
    }

    @Test
    fun `rollback happens before the directory lock is released`() = runBlocking {
        val (backup, _) = backupWithImage(temporary.newFolder("rollback-lock-source"), Color.CYAN)
        val installed = CompletableDeferred<Unit>()
        val holdInstall = CompletableDeferred<Unit>()
        val rollbackReached = CountDownLatch(1)
        val releaseRollback = CountDownLatch(1)
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                installed.complete(Unit)
                holdInstall.await()
            },
            beforeRollback = {
                rollbackReached.countDown()
                check(releaseRollback.await(5, TimeUnit.SECONDS)) { "等待测试放行回滚超时" }
            },
        )
        val destination = fixture(temporary.newFolder("rollback-lock-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            installed.await()
            job.cancel()
            holdInstall.complete(Unit)
            assertTrue(rollbackReached.await(5, TimeUnit.SECONDS))
            assertTrue("回滚期间必须仍持有图片目录锁", destination.store.isDirectoryLocked())
            releaseRollback.countDown()
            job.join()
        } finally {
            holdInstall.complete(Unit)
            releaseRollback.countDown()
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `rollback preserves a concurrently imported and retained content addressed image`() = runBlocking {
        val sourceDir = temporary.newFolder("retained-rollback-source")
        val source = fixture(sourceDir)
        lateinit var backup: ByteArray
        lateinit var normalized: ByteArray
        try {
            val bankId = source.repo.createBank("来源题库")
            val (_, image) = addQuestion(source, bankId, Color.MAGENTA)
            normalized = source.store.file(image).readBytes()
            backup = ByteArrayOutputStream().also { source.repo.exportBackup(it) }.toByteArray()
        } finally {
            source.db.close()
        }
        val installed = CompletableDeferred<Unit>()
        val holdInstall = CompletableDeferred<Unit>()
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                installed.complete(Unit)
                holdInstall.await()
            },
        )
        val destination = fixture(temporary.newFolder("retained-rollback-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sentinelBank = destination.repo.createBank("哨兵题库")
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            installed.await()
            val retained = destination.store.import(ByteArrayInputStream(normalized))
            job.cancel()
            holdInstall.complete(Unit)
            job.join()

            assertTrue(destination.store.file(retained).exists())
            val savedId = destination.repo.saveQuestion(
                Question(
                    bankId = sentinelBank,
                    sourceNumber = "并发图片",
                    stem = "虚构并发保存题",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "测试",
                    images = listOf(retained),
                ),
            )
            destination.store.release(retained)
            destination.repo.cleanImages()
            assertTrue(destination.store.file(retained).exists())
            assertEquals(listOf(retained), destination.repo.getQuestion(savedId)!!.images)
        } finally {
            holdInstall.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `normal image import rechecks the target after cleanup deletes a reusable orphan`() = runBlocking {
        val importPaused = CountDownLatch(1)
        val releaseImport = CountDownLatch(1)
        val firstImport = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            beforeImportPublish = {
                if (!firstImport.getAndSet(false)) {
                    importPaused.countDown()
                    check(releaseImport.await(5, TimeUnit.SECONDS)) { "等待测试放行超时" }
                }
            },
        )
        val destination = fixture(temporary.newFolder("import-clean-race"), hooks)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.DKGRAY)))
            destination.store.release(orphan)
            val imported = executor.submit<QuestionImage> {
                destination.store.import(ByteArrayInputStream(graphic(Color.DKGRAY)))
            }
            assertTrue(importPaused.await(5, TimeUnit.SECONDS))
            destination.repo.cleanImages()
            assertFalse(destination.store.file(orphan).exists())
            releaseImport.countDown()
            val image = imported.get(5, TimeUnit.SECONDS)
            assertTrue("发布图片后文件必须仍可读取", destination.store.file(image).exists())
        } finally {
            releaseImport.countDown()
            executor.shutdownNow()
            destination.db.close()
        }
    }

    @Test
    fun `save question waits for cleanup and refuses to publish a missing image`() = runBlocking {
        val cleanPaused = CompletableDeferred<Unit>()
        val releaseClean = CompletableDeferred<Unit>()
        val saveWaiting = CompletableDeferred<Unit>()
        val watchSave = AtomicBoolean(false)
        val firstClean = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterCleanupReferencesRead = {
                if (firstClean.compareAndSet(true, false)) {
                    cleanPaused.complete(Unit)
                    releaseClean.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchSave.get()) saveWaiting.complete(Unit)
            },
        )
        val destination = fixture(temporary.newFolder("save-clean-race"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bankId = destination.repo.createBank("保存竞态题库")
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.YELLOW)))
            destination.store.release(orphan)
            val clean = scope.launch { destination.repo.cleanImages() }
            cleanPaused.await()
            watchSave.set(true)
            val save = scope.async {
                runCatching {
                    destination.repo.saveQuestion(
                        Question(
                            bankId = bankId,
                            sourceNumber = "1",
                            stem = "保存与清理并发题",
                            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                            answer = "A",
                            sourceFileName = "测试",
                            images = listOf(orphan),
                        ),
                    )
                }
            }
            val waited = select<Boolean> {
                saveWaiting.onAwait { true }
                save.onAwait { false }
            }
            releaseClean.complete(Unit)
            clean.join()
            val result = save.await()
            assertTrue("保存图片引用必须与清理共用目录协调器", waited)
            assertTrue("图片已被清理时不得提交悬空引用", result.isFailure)
            assertTrue("失败保存不得写入题目", destination.repo.getAllQuestions().isEmpty())
        } finally {
            releaseClean.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `rollback operation failure preserves the original image backup`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("rollback-error-source"), Color.RED)
        val installed = CompletableDeferred<Unit>()
        val holdInstall = CompletableDeferred<Unit>()
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                installed.complete(Unit)
                holdInstall.await()
            },
            beforeRollbackFileOperation = { target ->
                if (target.name == image.fileName) error("模拟回滚文件读取失败")
            },
        )
        val destinationDir = temporary.newFolder("rollback-error-dest")
        val destination = fixture(destinationDir, hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val originalBytes = byteArrayOf(9, 8, 7, 6)
        try {
            destination.store.directory.mkdirs()
            destination.store.file(image).writeBytes(originalBytes)
            destination.repo.createBank("哨兵题库")
            val restore = scope.async {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            installed.await()
            restore.cancel()
            holdInstall.complete(Unit)
            val result = runCatching { restore.await() }

            assertTrue(result.isFailure)
            val rollbackBackup = destination.store.directory.parentFile!!
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && it.name.startsWith("restore-rollback-") }
                .mapNotNull { dir -> File(dir, "original-${image.fileName}").takeIf(File::isFile) }
                .singleOrNull()
            assertArrayEquals(originalBytes, rollbackBackup?.readBytes())
        } finally {
            holdInstall.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cancellation before transaction commit restores the original image bytes and database`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("rollback-source"), Color.RED)
        val installed = CompletableDeferred<Unit>()
        val holdAfterInstall = CompletableDeferred<Unit>()
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                installed.complete(Unit)
                holdAfterInstall.await()
            },
        )
        val destination = fixture(temporary.newFolder("rollback-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val originalBytes = byteArrayOf(1, 2, 3, 4)
        try {
            destination.store.directory.mkdirs()
            destination.store.file(image).writeBytes(originalBytes)
            destination.repo.createBank("哨兵题库")
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            installed.await()
            job.cancel()
            holdAfterInstall.complete(Unit)
            job.join()
            assertArrayEquals(originalBytes, destination.store.file(image).readBytes())
            assertEquals(listOf("哨兵题库"), destination.repo.getBanks().map { it.name })
        } finally {
            holdAfterInstall.complete(Unit)
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `cancellation during blocking image install rolls back database and images`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("blocking-install-source"), Color.GREEN)
        val installStarted = CountDownLatch(1)
        val releaseInstall = CountDownLatch(1)
        val hooks = QuestionImageStoreHooks(
            afterStagedImagesInstalled = {
                installStarted.countDown()
                check(releaseInstall.await(5, TimeUnit.SECONDS)) { "等待安装放行超时" }
            },
        )
        val destination = fixture(temporary.newFolder("blocking-install-dest"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            destination.repo.createBank("哨兵题库")
            val job = scope.launch {
                destination.repo.restoreBackup(ByteArrayInputStream(backup))
            }
            assertTrue(installStarted.await(5, TimeUnit.SECONDS))
            job.cancel()
            releaseInstall.countDown()
            job.join()

            assertEquals(listOf("哨兵题库"), destination.repo.getBanks().map { it.name })
            assertFalse(destination.store.file(image).exists())
        } finally {
            releaseInstall.countDown()
            scope.cancel()
            destination.db.close()
        }
    }

    @Test
    fun `successful restore removes rollback backups created for invalid existing images`() = runBlocking {
        val (backup, image) = backupWithImage(temporary.newFolder("rollback-cleanup-source"), Color.BLUE)
        val destinationRoot = temporary.newFolder("rollback-cleanup-parent")
        val destination = fixture(File(destinationRoot, "images").apply { mkdirs() })
        try {
            destination.store.file(image).writeBytes(byteArrayOf(1, 2, 3))
            destination.repo.restoreBackup(ByteArrayInputStream(backup))

            assertTrue(destination.store.file(image).isFile)
            val leftovers = destinationRoot.listFiles().orEmpty()
                .filter { it.isDirectory && it.name.startsWith("restore-rollback-") }
            assertTrue("成功提交后不应保留旧图片回滚副本：$leftovers", leftovers.isEmpty())
            val staged = destinationRoot.listFiles().orEmpty()
                .filter { it.isDirectory && it.name.startsWith("backup-stage-") }
            assertTrue("恢复完成后不应保留暂存目录：$staged", staged.isEmpty())
        } finally {
            destination.db.close()
        }
    }

    @Test
    fun `malformed import draft image reference aborts cleanup instead of deleting orphans`() = runBlocking {
        val destination = fixture(temporary.newFolder("corrupt-reference"))
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val jobId = destination.repo.insertImportJob(
                ImportJob(
                    fileName = "损坏草稿.docx",
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    kind = "docx",
                    method = ImportMethod.LOCAL_ONLY,
                    status = ImportStatus.REVIEW,
                    recognizedCount = 0,
                    confirmedCount = 0,
                    pendingCount = 0,
                    failedCount = 0,
                    createdAt = 1L,
                ),
            )
            destination.db.importReviewDraftDao().upsert(
                ImportReviewDraftEntity(
                    jobId = jobId,
                    payloadJson = """{"drafts":[{"images":[{"fileName":"../escape"}]}]}""",
                    updatedAt = 1L,
                ),
            )
            destination.repo.cleanImages()
            assertTrue(destination.store.file(orphan).exists())
        } finally {
            destination.db.close()
        }
    }

    @Test
    fun `image reference scanner rejects malformed fields but allows legacy missing lists`() {
        assertEquals(emptyList<String>(), ImportReviewCodec.extractImageFileNames("{}"))
        assertEquals(emptyList<String>(), ImportReviewCodec.extractImageFileNames("""{"drafts":[{}]}"""))
        assertTrue(
            runCatching {
                ImportReviewCodec.extractImageFileNames(
                    """{"drafts":[{"images":[{"fileName":"../escape"}]}]}""",
                )
            }.isFailure,
        )
        assertFalse(
            runCatching {
                ImportReviewCodec.extractImageFileNames(
                    """{"drafts":[{"images":[{"fileName":"${"a".repeat(64)}.png"}]}]}""",
                )
            }.isFailure,
        )
    }

    @Test
    fun `cleanup aborts when a chunk placeholder has no manifest`() = runBlocking {
        val destination = fixture(temporary.newFolder("placeholder-without-manifest"))
        try {
            val orphan = destination.store.import(ByteArrayInputStream(graphic(Color.BLUE)))
            destination.store.release(orphan)
            val jobId = destination.repo.insertImportJob(
                ImportJob(
                    fileName = "broken.txt",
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
            destination.db.importReviewDraftDao().upsert(
                ImportReviewDraftEntity(
                    jobId = jobId,
                    payloadJson = ImportReviewDraftStorage.CHUNKED_PLACEHOLDER,
                    updatedAt = 100L,
                ),
            )

            destination.repo.cleanImages()

            assertTrue("缺少 manifest 的分块占位行必须中止清理并保留图片", destination.store.file(orphan).exists())
        } finally {
            destination.db.close()
        }
    }

    @Test
    fun `cleanup cannot delete an image while backup export is copying its snapshot`() = runBlocking {
        val paused = CompletableDeferred<Unit>()
        val resumeExport = CompletableDeferred<Unit>()
        val cleanWaiting = CompletableDeferred<Unit>()
        val watchClean = AtomicBoolean(false)
        val firstExport = AtomicBoolean(true)
        val hooks = QuestionImageStoreHooks(
            afterBackupPayloadRead = {
                if (firstExport.compareAndSet(true, false)) {
                    paused.complete(Unit)
                    resumeExport.await()
                }
            },
            beforeCoordinatorWait = {
                if (watchClean.get()) cleanWaiting.complete(Unit)
            },
        )
        val source = fixture(temporary.newFolder("export-source"), hooks)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val output = ByteArrayOutputStream()
        try {
            val bankId = source.repo.createBank("导出题库")
            val (questionId, image) = addQuestion(source, bankId, Color.RED)
            val export = scope.async { source.repo.exportBackup(output) }
            paused.await()
            source.db.questionDao().deleteById(questionId)
            watchClean.set(true)
            val cleanFinished = CompletableDeferred<Unit>()
            val clean = scope.launch {
                try {
                    source.repo.cleanImages()
                } finally {
                    cleanFinished.complete(Unit)
                }
            }
            val cleanWaited = select<Boolean> {
                cleanWaiting.onAwait { true }
                cleanFinished.onAwait { false }
            }
            resumeExport.complete(Unit)
            val exported = runCatching { export.await() }
            clean.join()
            assertTrue("导出期间清理任务必须等待目录锁", cleanWaited)
            assertTrue("导出快照中的图片必须在清理期间仍可读取", exported.isSuccess)
            assertTrue(output.size() > 0)
        } finally {
            resumeExport.complete(Unit)
            scope.cancel()
            source.db.close()
        }
    }
}
