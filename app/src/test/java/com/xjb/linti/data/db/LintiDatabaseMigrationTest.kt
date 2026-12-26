package com.xjb.linti.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 统一覆盖 LintiDatabase 全部 schema 迁移路径（1→2 … 18→19 及 1→19 全链 Room 打开；
 * 13→14 另由 ImportReviewDraftPersistenceTest 覆盖）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LintiDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), LintiDatabase::class.java)

    @Before
    fun addSchemasToRobolectricAssets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val apk = requireNotNull(System.getProperty("linti.test.schemaApk"))
        listOf(instrumentation.context.assets, instrumentation.targetContext.assets).forEach { assets ->
            val cookie = assets.javaClass.getMethod("addAssetPath", String::class.java).invoke(assets, apk) as Int
            check(cookie != 0) { "无法加载测试 schema 资源" }
        }
    }

    @Test
    fun migrate1To2KeepsOldDataAndBackfillsNonExamSessions() {
        val name = "linti-migration-1-2.db"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at, note) VALUES (1, '题库甲', 10, 20, '备注')")
            listOf(1L, 2L, 3L).forEach { id ->
                db.execSQL(
                    "INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, tags, knowledge_point, confidence, needs_review, review_reasons_json, source_file_name, raw_snippet, created_at, updated_at) " +
                        "VALUES ($id, 1, '$id', 'SINGLE', '题干$id', '[{\"label\":\"A\",\"text\":\"甲\"},{\"label\":\"B\",\"text\":\"乙\"}]', 'A', '', NULL, NULL, 1.0, 0, '[]', 'a.txt', NULL, 1, 2)",
                )
            }
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, mime_type, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, target_bank_id, warnings_json) " +
                    "VALUES (1, 'a.txt', 'text/plain', 'txt', 'LOCAL', 'CONFIRMED', 1, 1, 0, 0, 10, 1, '[]')",
            )
            db.execSQL("INSERT INTO favorites (question_id, created_at) VALUES (1, 30)")
            db.execSQL("INSERT INTO notes (question_id, content, created_at, updated_at) VALUES (1, '笔记', 30, 40)")
            db.execSQL("INSERT INTO wrong_items (question_id, bank_id, wrong_count, last_wrong_at, corrected, pending_review) VALUES (2, 1, 1, 50, 0, 1)")
            db.execSQL("INSERT INTO practice_progress (bank_id, mode, current_index, answered_count, last_opened_at) VALUES (1, 'SEQUENCE', 7, 0, 60)")
            db.execSQL(
                "INSERT INTO quiz_sessions (id, bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, ended_at, score, passed, stats_json, status, answered_count, correct_count, wrong_count, unanswered_count) " +
                    "VALUES (100, 1, '题库甲', 'SEQUENCE', '{}', '[1,2,3]', '{\"1\":\"A\",\"2\":\"B\",\"3\":\"\"}', '[]', '[]', 1000, 2000, 2.0, 1, '[]', 'COMPLETED', 2, 1, 1, 1)",
            )
            db.execSQL(
                "INSERT INTO quiz_sessions (id, bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, ended_at, score, passed, stats_json, status, answered_count, correct_count, wrong_count, unanswered_count) " +
                    "VALUES (101, 1, '题库甲', 'EXAM', '{}', '[1,2]', '{\"1\":\"A\",\"2\":\"A\"}', '[]', '[]', 3000, 4000, 2.0, 1, '[]', 'COMPLETED', 2, 2, 0, 0)",
            )
        }

        helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2).use { migrated ->
            migrated.query("SELECT name, note FROM question_banks WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst()); assertEquals("题库甲", c.getString(0)); assertEquals("备注", c.getString(1))
            }
            migrated.query("SELECT COUNT(*) FROM questions").use { c -> assertTrue(c.moveToFirst()); assertEquals(3, c.getInt(0)) }
            migrated.query("SELECT COUNT(*) FROM import_jobs").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
            migrated.query("SELECT COUNT(*) FROM favorites").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
            migrated.query("SELECT COUNT(*) FROM notes").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
            migrated.query("SELECT COUNT(*) FROM wrong_items").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
            migrated.query("SELECT COUNT(*) FROM quiz_sessions").use { c -> assertTrue(c.moveToFirst()); assertEquals(2, c.getInt(0)) }
            migrated.query("SELECT question_id, mode, answer, is_correct, answered_at, session_id FROM question_attempts ORDER BY question_id").use { c ->
                val rows = buildList {
                    while (c.moveToNext()) {
                        add(listOf(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4), if (c.isNull(5)) null else c.getLong(5)))
                    }
                }
                assertEquals(2, rows.size)
                assertEquals(listOf(1L, "SEQUENCE", "A", 1, 2_000L, 100L), rows[0])
                assertEquals(listOf(2L, "SEQUENCE", "B", 0, 2_000L, 100L), rows[1])
            }
            migrated.query("SELECT current_index, answered_count, round_started_at FROM practice_progress WHERE bank_id = 1 AND mode = 'SEQUENCE'").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(7, c.getInt(0)); assertEquals(2, c.getInt(1)); assertEquals(0L, c.getLong(2))
            }
        }
    }

    @Test
    fun migrate1To2KeepsSessionsWithCorruptLegacyAnswersWithoutCrashing() {
        val name = "linti-migration-1-2-corrupt-answers.db"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at, note) VALUES (1, '题库甲', 10, 20, NULL)")
            listOf(1L, 2L).forEach { id ->
                db.execSQL(
                    "INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, tags, knowledge_point, confidence, needs_review, review_reasons_json, source_file_name, raw_snippet, created_at, updated_at) " +
                        "VALUES ($id, 1, '$id', 'SINGLE', '题干$id', '[{\"label\":\"A\",\"text\":\"甲\"}]', 'A', '', NULL, NULL, 1.0, 0, '[]', 'a.txt', NULL, 1, 2)",
                )
            }
            db.execSQL("INSERT INTO practice_progress (bank_id, mode, current_index, answered_count, last_opened_at) VALUES (1, 'SEQUENCE', 0, 0, 1)")
            fun insertSession(
                id: Long,
                mode: String,
                status: String,
                questionIds: String,
                answers: String,
            ) {
                db.execSQL(
                    "INSERT INTO quiz_sessions (id, bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, ended_at, score, passed, stats_json, status, answered_count, correct_count, wrong_count, unanswered_count) " +
                        "VALUES ($id, 1, '题库甲', '$mode', '{}', '$questionIds', '$answers', '[]', '[]', 1000, 2000, 0.0, 0, '[]', '$status', 0, 0, 0, 0)",
                )
            }
            insertSession(200, "SEQUENCE", "COMPLETED", "[1,2]", "{broken")
            insertSession(201, "SEQUENCE", "COMPLETED", "[1,2]", """{"1":"A","2":null,"abc":"B","3":""}""")
            insertSession(202, "EXAM", "COMPLETED", "[1]", """{"1":"A"}""")
            insertSession(203, "SEQUENCE", "IN_PROGRESS", "[1]", """{"1":"A"}""")
            insertSession(204, "SEQUENCE", "COMPLETED", "[1]", "{}")
        }

        helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2).use { migrated ->
            migrated.query("SELECT COUNT(*) FROM quiz_sessions").use { c -> assertTrue(c.moveToFirst()); assertEquals(5, c.getInt(0)) }
            migrated.query("SELECT question_id, session_id FROM question_attempts ORDER BY id").use { c ->
                val rows = buildList {
                    while (c.moveToNext()) add(c.getLong(0) to c.getLong(1))
                }
                assertEquals(listOf(1L to 201L), rows)
            }
            migrated.query("SELECT current_index, answered_count FROM practice_progress WHERE bank_id = 1 AND mode = 'SEQUENCE'").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)); assertEquals(1, c.getInt(1))
            }
        }
    }

    @Test
    fun migrate2To3KeepsExistingDataAndCreatesDraftTables() {
        val name = "linti-migration-2-3.db"
        helper.createDatabase(name, 2).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at, note) VALUES (1, '题库', 10, 20, NULL)")
        }
        helper.runMigrationsAndValidate(name, 3, true, MIGRATION_2_3).use { db ->
            db.query("SELECT name FROM question_banks WHERE id = 1").use { c -> assertTrue(c.moveToFirst()); assertEquals("题库", c.getString(0)) }
            db.query("SELECT COUNT(*) FROM exam_drafts").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
            db.query("SELECT COUNT(*) FROM exam_draft_chunks").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        }
    }

    @Test
    fun migrate3To4KeepsSessionsAndCreatesEmptyPaperTables() {
        val name = "linti-migration-3-4.db"
        helper.createDatabase(name, 3).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '旧题库', 1, 1)")
            db.execSQL(
                "INSERT INTO quiz_sessions (bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, score, status, answered_count, correct_count, wrong_count, unanswered_count) " +
                    "VALUES (1, '旧题库', 'EXAM', '{}', '[]', '{}', '[]', '[]', 1, 2.0, 'COMPLETED', 2, 1, 1, 0)",
            )
        }
        helper.runMigrationsAndValidate(name, 4, true, MIGRATION_3_4).use { db ->
            db.query("SELECT COUNT(*) FROM quiz_sessions").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
            db.query("SELECT COUNT(*) FROM exam_papers").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
            db.query("SELECT COUNT(*) FROM exam_paper_chunks").use { c -> assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0)) }
        }
    }

    @Test
    fun migrate4To5AndFullChainToLatestPreservesData() = runBlocking {
        val name = "linti-migration-4-5-to-19.db"
        val tables = listOf("question_banks", "questions", "wrong_items", "quiz_sessions", "question_attempts", "exam_papers", "exam_paper_chunks")
        val before = mutableMapOf<String, List<Map<String, String?>>>()
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, tags, knowledge_point, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '虚构解析', '虚构标签', '虚构知识点', 1.0, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL("INSERT INTO wrong_items (question_id, bank_id, wrong_count, last_wrong_at, corrected, pending_review) VALUES (1, 1, 2, 3, 0, 1)")
            db.execSQL("INSERT INTO quiz_sessions (id, bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, score, status, answered_count, correct_count, wrong_count, unanswered_count) VALUES (2, 1, '虚构题库', 'EXAM', '{}', '[1]', '{}', '[]', '[]', 1, 2.0, 'COMPLETED', 1, 0, 1, 0)")
            db.execSQL("INSERT INTO question_attempts (id, question_id, bank_id, mode, answer, is_correct, answered_at, session_id) VALUES (3, 1, 1, 'EXAM', 'B', 0, 4, 2)")
            db.execSQL("INSERT INTO exam_papers (session_id, format_version, question_count) VALUES (2, 1, 1)")
            db.execSQL("INSERT INTO exam_paper_chunks (session_id, kind, ordinal, part, content) VALUES (2, 'fixture', 0, 0, '虚构内容')")
            tables.forEach { before[it] = readRows(db, it) }
        }
        helper.runMigrationsAndValidate(name, 5, true, MIGRATION_4_5).use { db ->
            tables.forEach { table -> assertEquals(table, before.getValue(table), readRows(db, table)) }
            db.query("SELECT chapter_id, knowledge_point, tags, stem FROM questions").use { c ->
                c.moveToFirst(); assertTrue(c.isNull(0)); assertEquals("虚构知识点", c.getString(1)); assertEquals("虚构标签", c.getString(2)); assertEquals("虚构题", c.getString(3))
            }
            db.query("SELECT COUNT(*) FROM chapters").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext<Context>(), LintiDatabase::class.java, name)
            .addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6,
                MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11,
                MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19,
            ).allowMainThreadQueries().build()
        try {
            assertEquals("虚构题", room.questionDao().getById(1)!!.stem)
            assertNull(room.questionDao().getById(1)!!.chapterId)
            assertEquals(1, room.questionAttemptDao().getAll().size)
            assertEquals(1, room.examPaperDao().getAll().size)
        } finally {
            room.close()
        }
    }

    @Test
    fun migrate18To19KeepsChunksWithImmediateForeignKeys() {
        helper.createDatabase("linti-migration-18-19-fk.db", 18).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            db.query("PRAGMA foreign_keys").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (1, 'a.docx', 'docx', 'AI', 'REVIEW', 1, 0, 1, 0, 100, '[]')",
            )
            val payload = "a".repeat(ImportReviewDraftStorage.CHUNK_SIZE_BYTES) + "题"
            db.execSQL(
                "INSERT INTO import_review_drafts (job_id, payload_json, updated_at) VALUES (1, ?, 200)",
                arrayOf(payload),
            )
            db.beginTransaction()
            try {
                MIGRATION_18_19.migrate(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            db.query("SELECT checksum FROM import_review_draft_manifests WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(ImportReviewDraftStorage.sha256Hex(payload.toByteArray()), c.getString(0))
            }
            db.query("SELECT COUNT(*) FROM import_review_draft_chunks WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(2, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate18To19ChunksLegacyReviewDraftsWithoutCursorWindowRead() {
        val name = "linti-migration-18-19.db"
        val bigStem = "题干🙂中文".repeat(140_000)
        val bigSnapshot = ImportReviewSnapshot(
            fileName = "大草稿.pdf",
            method = ImportMethod.AI_ONLY,
            kind = DocumentKind.PDF,
            drafts = listOf(
                DraftQuestion(
                    sourceNumber = "1",
                    type = QuestionType.SINGLE,
                    stem = bigStem,
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    sourceFileName = "大草稿.pdf",
                ),
            ),
            warnings = listOf("提示"),
            failedCount = 0,
            targetBankId = null,
            newBankName = "大草稿题库",
        )
        val bigJson = ImportReviewCodec.encode(bigSnapshot)
        val bigBytes = bigJson.toByteArray(Charsets.UTF_8)
        assertTrue(bigBytes.size > 2 * 1024 * 1024)
        helper.createDatabase(name, 18).use { db ->
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (1, 'a.docx', 'docx', 'AI', 'REVIEW', 1, 0, 1, 0, 100, '[]')",
            )
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, warnings_json) " +
                    "VALUES (2, 'b.docx', 'docx', 'AI', 'REVIEW', 1, 0, 1, 0, 100, '[]')",
            )
            db.execSQL(
                "INSERT INTO import_review_drafts (job_id, payload_json, updated_at) VALUES (?, ?, ?)",
                arrayOf<Any>(1L, bigJson, 200L),
            )
            db.execSQL(
                "INSERT INTO import_review_drafts (job_id, payload_json, updated_at) VALUES (?, ?, ?)",
                arrayOf<Any>(2L, "{broken", 201L),
            )
        }
        helper.runMigrationsAndValidate(name, 19, true, MIGRATION_18_19).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT payload_json FROM import_review_drafts WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(ImportReviewDraftStorage.CHUNKED_PLACEHOLDER, c.getString(0))
            }
            db.query(
                "SELECT format_version, chunk_count, total_bytes, draft_count, checksum FROM import_review_draft_manifests WHERE job_id = 1",
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(ImportReviewDraftStorage.FORMAT_VERSION, c.getInt(0))
                assertEquals((bigBytes.size + ImportReviewDraftStorage.CHUNK_SIZE_BYTES - 1) / ImportReviewDraftStorage.CHUNK_SIZE_BYTES, c.getInt(1))
                assertEquals(bigBytes.size.toLong(), c.getLong(2))
                assertEquals(-1, c.getInt(3))
                assertEquals(ImportReviewDraftStorage.sha256Hex(bigBytes), c.getString(4))
            }
            val assembled = java.io.ByteArrayOutputStream()
            db.query("SELECT part, content FROM import_review_draft_chunks WHERE job_id = 1 ORDER BY part ASC").use { c ->
                var expectedPart = 0
                while (c.moveToNext()) {
                    assertEquals(expectedPart, c.getInt(0))
                    val content = c.getBlob(1)
                    assertTrue(content.size <= ImportReviewDraftStorage.CHUNK_SIZE_BYTES)
                    assembled.write(content)
                    expectedPart++
                }
            }
            assertTrue(java.util.Arrays.equals(bigBytes, assembled.toByteArray()))
            assertEquals(bigSnapshot, ImportReviewCodec.decodeStrict(assembled.toString(Charsets.UTF_8.name())))
            db.query("SELECT COUNT(*) FROM import_review_draft_chunks WHERE job_id = 2").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
            db.execSQL("DELETE FROM import_jobs WHERE id = 1")
            db.query("SELECT COUNT(*) FROM import_review_draft_manifests WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM import_review_draft_chunks WHERE job_id = 1").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate5To6PreservesHistoryAndReopensOldCorrectedItems() {
        val name = "linti-migration-5-6.db"
        helper.createDatabase(name, 5).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            for (id in 1..2) db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES ($id, 1, '$id', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL("INSERT INTO wrong_items (question_id, bank_id, wrong_count, last_wrong_at, corrected, pending_review) VALUES (1, 1, 4, 123, 1, 0), (2, 1, 7, 456, 0, 1)")
            db.execSQL("INSERT INTO question_attempts (id, question_id, bank_id, mode, answer, is_correct, answered_at, session_id) VALUES (11, 1, 1, 'WRONG', 'B', 0, 100, NULL), (12, 1, 1, 'WRONG', 'A', 1, 200, NULL)")
        }
        helper.runMigrationsAndValidate(name, 6, true, MIGRATION_5_6).use { db ->
            db.query("SELECT question_id, wrong_count, last_wrong_at, corrected, pending_review, correct_streak, mastered_at FROM wrong_items ORDER BY question_id").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)); assertEquals(4, c.getInt(1)); assertEquals(123, c.getInt(2)); assertEquals(0, c.getInt(3)); assertEquals(1, c.getInt(4)); assertEquals(0, c.getInt(5)); assertTrue(c.isNull(6))
                assertTrue(c.moveToNext()); assertEquals(2, c.getInt(0)); assertEquals(7, c.getInt(1)); assertEquals(456, c.getInt(2)); assertEquals(0, c.getInt(3)); assertEquals(1, c.getInt(4)); assertEquals(0, c.getInt(5)); assertTrue(c.isNull(6)); assertFalse(c.moveToNext())
            }
            db.query("SELECT id, answer, is_correct, answered_at, submission_id FROM question_attempts ORDER BY id").use { c ->
                assertEquals(2, c.count); assertTrue(c.moveToFirst()); assertEquals(11, c.getInt(0)); assertEquals("B", c.getString(1)); assertEquals(0, c.getInt(2)); assertEquals(100, c.getInt(3)); assertTrue(c.isNull(4))
                assertTrue(c.moveToNext()); assertEquals(12, c.getInt(0)); assertEquals("A", c.getString(1)); assertEquals(1, c.getInt(2)); assertEquals(200, c.getInt(3)); assertTrue(c.isNull(4))
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate6To7PreservesQuestionsAndCascadesFlashcards() {
        val name = "linti-migration-6-7.db"
        helper.createDatabase(name, 6).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 7, true, MIGRATION_6_7).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            db.query("SELECT * FROM flashcard_reviews").use { assertEquals(0, it.count) }
            db.query("SELECT stem FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("虚构题", it.getString(0)) }
            db.execSQL("INSERT INTO flashcard_reviews VALUES (1, 1, 0, 100, 10, 10, 1, 1)")
            db.execSQL("DELETE FROM questions WHERE id = 1")
            db.query("SELECT * FROM flashcard_reviews").use { assertEquals(0, it.count) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate7To8PreservesAttemptsAndDefaultsAnswerViewedToZero() {
        val name = "linti-migration-7-8.db"
        helper.createDatabase(name, 7).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'MULTI', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL("INSERT INTO question_attempts (id, question_id, bank_id, mode, answer, is_correct, answered_at, submission_id) VALUES (11, 1, 1, 'SEQUENCE', 'A', 1, 100, '虚构提交一'), (12, 1, 1, 'WRONG', 'B', 0, 200, '虚构提交二')")
        }
        helper.runMigrationsAndValidate(name, 8, true, MIGRATION_7_8).use { db ->
            db.query("SELECT id, answer, is_correct, submission_id, answer_viewed FROM question_attempts ORDER BY id").use { c ->
                assertTrue(c.moveToNext()); assertEquals(11L, c.getLong(0)); assertEquals("A", c.getString(1))
                assertEquals(1, c.getInt(2)); assertEquals("虚构提交一", c.getString(3)); assertEquals(0, c.getInt(4))
                assertTrue(c.moveToNext()); assertEquals(12L, c.getLong(0)); assertEquals(0, c.getInt(2))
                assertEquals("虚构提交二", c.getString(3)); assertEquals(0, c.getInt(4)); assertFalse(c.moveToNext())
            }
            db.execSQL("INSERT INTO question_attempts (question_id, bank_id, mode, answer, is_correct, answered_at) VALUES (1, 1, 'TOPIC', 'A', 1, 300)")
            db.query("SELECT answer_viewed FROM question_attempts WHERE answered_at = 300").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(0, c.getInt(0))
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate8To9PreservesDataAndCreatesPastPaperTablesWithConstraints() {
        val name = "linti-migration-8-9.db"
        helper.createDatabase(name, 8).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构官方题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构官方发布.pdf', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 9, true, MIGRATION_8_9).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT stem FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("虚构题", it.getString(0)) }
            db.query("SELECT COUNT(*) FROM past_papers").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM past_paper_items").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (2, 1, '2', 'SINGLE', '虚构题二', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL("INSERT INTO past_papers (id, bank_id, year, name, created_at, updated_at) VALUES (1, 1, 2024, '虚构甲卷', 1, 2), (2, 1, 2023, '虚构乙卷', 1, 2)")
            db.query("SELECT source_category FROM past_papers WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("UNVERIFIED", it.getString(0)) }
            db.execSQL("INSERT INTO past_paper_items VALUES (1, 1, 1, '一'), (2, 1, 1, '一')")
            assertTrue(runCatching { db.execSQL("INSERT INTO past_paper_items VALUES (1, 1, 2, '二')") }.isFailure)
            assertTrue(runCatching { db.execSQL("INSERT INTO past_paper_items VALUES (1, 2, 2, '一')") }.isFailure)
            db.execSQL("DELETE FROM past_papers WHERE id = 1")
            db.query("SELECT COUNT(*) FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.execSQL("DELETE FROM question_banks WHERE id = 1")
            db.query("SELECT COUNT(*) FROM past_papers").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM past_paper_items").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate9To10CreatesAiExplanationsAndCascadesOnQuestionDelete() {
        val name = "linti-migration-9-10.db"
        helper.createDatabase(name, 9).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '原解析', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 10, true, MIGRATION_9_10).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT COUNT(*) FROM ai_explanations").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("SELECT explanation FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("原解析", it.getString(0)) }
            assertTrue(runCatching { db.execSQL("INSERT INTO ai_explanations VALUES (2, '解析', '模型', 'provider', 2, 3)") }.isFailure)
            db.execSQL("INSERT INTO ai_explanations VALUES (1, '解析', '模型', 'provider', 2, 3)")
            db.execSQL("DELETE FROM questions WHERE id = 1")
            db.query("SELECT COUNT(*) FROM ai_explanations").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate10To11PreservesQuestionsAndCascadesAiDrafts() {
        val name = "linti-migration-10-11.db"
        helper.createDatabase(name, 10).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '解析', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 11, true, MIGRATION_10_11).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT origin FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("IMPORTED", it.getString(0)) }
            db.execSQL("INSERT INTO ai_question_drafts (bank_id, payload, problems_json, created_at) VALUES (1, '{}', '[]', 3)")
            assertTrue(runCatching { db.execSQL("INSERT INTO ai_question_drafts (bank_id, payload, problems_json, created_at) VALUES (999, '{}', '[]', 3)") }.isFailure)
            db.execSQL("DELETE FROM question_banks WHERE id = 1")
            db.query("SELECT COUNT(*) FROM ai_question_drafts").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate11To12PreservesQuestionsWithDefaultMaterialColumns() {
        val name = "linti-migration-11-12.db"
        helper.createDatabase(name, 11).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'FILL', '虚构题', '[]', '甲', '解析', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 12, true, MIGRATION_11_12).use { db ->
            db.query("SELECT answer, origin, source_excerpt, accepted_answers_json FROM questions WHERE id = 1").use {
                assertTrue(it.moveToFirst()); assertEquals("甲", it.getString(0)); assertEquals("IMPORTED", it.getString(1))
                assertTrue(it.isNull(2)); assertEquals("[]", it.getString(3))
            }
        }
    }

    @Test
    fun migrate12To13PreservesRowsAndCascadesQuestionImages() {
        val name = "linti-migration-12-13.db"
        helper.createDatabase(name, 12).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 13, true, MIGRATION_12_13).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT stem FROM questions WHERE id = 1").use { assertTrue(it.moveToFirst()); assertEquals("虚构题", it.getString(0)) }
            db.execSQL("INSERT INTO question_images (question_id, position, file_name, width, height) VALUES (1, 0, 'example.png', 4, 3)")
            db.execSQL("DELETE FROM questions WHERE id = 1")
            db.query("SELECT * FROM question_images").use { assertEquals(0, it.count) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate14To15AddsMasteredQuestionsAndMistakeReason() {
        val name = "linti-migration-14-15.db"
        helper.createDatabase(name, 14).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL("INSERT INTO wrong_items (question_id, bank_id, wrong_count, last_wrong_at, corrected, pending_review) VALUES (1, 1, 2, 10, 0, 1)")
        }
        helper.runMigrationsAndValidate(name, 15, true, MIGRATION_14_15).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT stem FROM questions WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("虚构题", c.getString(0))
            }
            db.query("SELECT wrong_count, last_wrong_at, pending_review FROM wrong_items WHERE question_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(2, c.getInt(0))
                assertEquals(10L, c.getLong(1))
                assertEquals(1, c.getInt(2))
            }
            db.query("SELECT mistake_reason FROM wrong_items WHERE question_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
            db.query("SELECT COUNT(*) FROM mastered_questions").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.execSQL("INSERT INTO mastered_questions (question_id, mastered_at) VALUES (1, 123)")
            db.query("SELECT mastered_at FROM mastered_questions WHERE question_id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(123L, c.getLong(0))
            }
            assertTrue(runCatching { db.execSQL("INSERT INTO mastered_questions (question_id, mastered_at) VALUES (999, 1)") }.isFailure)
            db.execSQL("DELETE FROM questions WHERE id = 1")
            db.query("SELECT COUNT(*) FROM mastered_questions").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.query("PRAGMA index_list('question_attempts')").use { c ->
                val names = buildList { while (c.moveToNext()) add(c.getString(1)) }
                assertTrue(
                    "missing composite index: $names",
                    "index_question_attempts_question_id_answered_at" in names,
                )
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate15To16AddsQuestionGroupsAndHighlights() {
        val name = "linti-migration-15-16.db"
        helper.createDatabase(name, 15).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
        }
        helper.runMigrationsAndValidate(name, 16, true, MIGRATION_15_16).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT stem, group_id, group_order FROM questions WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("虚构题", c.getString(0))
                assertTrue(c.isNull(1))
                assertEquals(0, c.getInt(2))
            }
            db.execSQL("INSERT INTO question_groups (id, bank_id, group_type, shared_stem, shared_options_json, created_at) VALUES (10, 1, 'SHARED_STEM', '共享题干', '[]', 99)")
            db.execSQL("UPDATE questions SET group_id = 10, group_order = 1 WHERE id = 1")
            db.execSQL("INSERT INTO question_highlights (question_id, spans_json, updated_at) VALUES (1, '[]', 99)")
            db.execSQL("DELETE FROM question_groups WHERE id = 10")
            db.query("SELECT group_id FROM questions WHERE id = 1").use { c ->
                assertTrue(c.moveToFirst())
                assertTrue(c.isNull(0))
            }
            db.execSQL("DELETE FROM questions WHERE id = 1")
            db.query("SELECT COUNT(*) FROM question_highlights").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate16To17PreservesDataAndCreatesIndexes() {
        val name = "linti-migration-16-17.db"
        helper.createDatabase(name, 16).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '虚构题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '虚构题', '[]', 'A', '', 1, 0, '[]', '虚构来源', 1, 2)")
            db.execSQL(
                "INSERT INTO question_attempts (id, question_id, bank_id, mode, answer, is_correct, answered_at, session_id, submission_id, answer_viewed) " +
                    "VALUES (11, 1, 1, 'SEQUENCE', 'A', 1, 1000, NULL, 'sub-1', 0)",
            )
            db.execSQL(
                "INSERT INTO import_jobs (id, file_name, mime_type, kind, method, status, recognized_count, confirmed_count, pending_count, failed_count, created_at, target_bank_id, warnings_json) " +
                    "VALUES (21, 'sample.txt', 'text/plain', 'txt', 'LOCAL', 'REVIEW', 3, 1, 2, 0, 2000, 1, '[]')",
            )
        }
        helper.runMigrationsAndValidate(name, 17, true, MIGRATION_16_17).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.query("SELECT id, question_id, bank_id, mode, answer, is_correct, answered_at, submission_id FROM question_attempts WHERE id = 11").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(11L, c.getLong(0))
                assertEquals(1L, c.getLong(1))
                assertEquals(1L, c.getLong(2))
                assertEquals("SEQUENCE", c.getString(3))
                assertEquals("A", c.getString(4))
                assertEquals(1, c.getInt(5))
                assertEquals(1000L, c.getLong(6))
                assertEquals("sub-1", c.getString(7))
            }
            db.query("SELECT id, file_name, status, recognized_count, pending_count, created_at, target_bank_id FROM import_jobs WHERE id = 21").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(21L, c.getLong(0))
                assertEquals("sample.txt", c.getString(1))
                assertEquals("REVIEW", c.getString(2))
                assertEquals(3, c.getInt(3))
                assertEquals(2, c.getInt(4))
                assertEquals(2000L, c.getLong(5))
                assertEquals(1L, c.getLong(6))
            }
            db.query("PRAGMA index_list('question_attempts')").use { c ->
                val names = buildList { while (c.moveToNext()) add(c.getString(1)) }
                assertTrue(
                    "missing composite index: $names",
                    "index_question_attempts_bank_id_mode_answered_at" in names,
                )
            }
            db.query("PRAGMA index_info('index_question_attempts_bank_id_mode_answered_at')").use { c ->
                val cols = buildList { while (c.moveToNext()) add(c.getString(2)) }
                assertEquals(listOf("bank_id", "mode", "answered_at"), cols)
            }
            db.query("PRAGMA index_list('import_jobs')").use { c ->
                val names = buildList { while (c.moveToNext()) add(c.getString(1)) }
                assertTrue(
                    "missing composite index: $names",
                    "index_import_jobs_status_created_at" in names,
                )
            }
            db.query("PRAGMA index_info('index_import_jobs_status_created_at')").use { c ->
                val cols = buildList { while (c.moveToNext()) add(c.getString(2)) }
                assertEquals(listOf("status", "created_at"), cols)
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun migrate17To18UpdatesIndicesAndPreservesData() {
        val name = "linti-migration-17-18.db"
        helper.createDatabase(name, 17).use { db ->
            db.execSQL("INSERT INTO question_banks (id, name, created_at, updated_at) VALUES (1, '题库', 1, 2)")
            db.execSQL("INSERT INTO questions (id, bank_id, source_number, type, stem, options_json, answer, explanation, confidence, needs_review, review_reasons_json, source_file_name, created_at, updated_at) VALUES (1, 1, '1', 'SINGLE', '题干', '[]', 'A', '', 1, 0, '[]', 'a.txt', 1, 2)")
            db.execSQL("INSERT INTO favorites (question_id, created_at) VALUES (1, 10)")
            db.execSQL("INSERT INTO notes (question_id, content, created_at, updated_at) VALUES (1, '笔记', 10, 20)")
            db.execSQL("INSERT INTO practice_progress (bank_id, mode, current_index, answered_count, last_opened_at, round_started_at) VALUES (1, 'SEQUENCE', 0, 1, 30, 0)")
            db.execSQL("INSERT INTO wrong_items (question_id, bank_id, wrong_count, last_wrong_at, corrected, pending_review, correct_streak) VALUES (1, 1, 2, 40, 0, 1, 0)")
            db.execSQL("INSERT INTO quiz_sessions (id, bank_id, bank_name, mode, config_json, question_ids_json, answers_json, flags_json, bookmarks_json, started_at, ended_at, score, passed, stats_json, status, answered_count, correct_count, wrong_count, unanswered_count) VALUES (5, 1, '题库', 'EXAM', '{}', '[1]', '{}', '[]', '[]', 10, 50, 2.0, 1, '[]', 'COMPLETED', 1, 1, 0, 0)")
            db.execSQL("INSERT INTO question_attempts (id, question_id, bank_id, mode, answer, is_correct, answered_at, session_id, submission_id, answer_viewed) VALUES (7, 1, 1, 'SEQUENCE', 'A', 1, 50, NULL, 'sub-18', 0)")
        }
        helper.runMigrationsAndValidate(name, 18, true, MIGRATION_17_18).use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            fun indexNames(table: String): Set<String> = db.query("PRAGMA index_list('$table')").use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(1)) }
            }
            fun indexCols(index: String): List<String> = db.query("PRAGMA index_info('$index')").use { c ->
                buildList { while (c.moveToNext()) add(c.getString(2)) }
            }
            assertFalse("index_favorites_question_id" in indexNames("favorites"))
            assertFalse("index_notes_question_id" in indexNames("notes"))
            assertFalse("index_practice_progress_bank_id" in indexNames("practice_progress"))
            val attemptIndices = indexNames("question_attempts")
            assertFalse("index_question_attempts_question_id" in attemptIndices)
            assertFalse("index_question_attempts_bank_id" in attemptIndices)
            assertTrue("index_question_attempts_question_id_answered_at" in attemptIndices)
            assertTrue("index_question_attempts_bank_id_mode_answered_at" in attemptIndices)

            assertTrue("index_quiz_sessions_mode_status_ended_at" in indexNames("quiz_sessions"))
            assertEquals(listOf("mode", "status", "ended_at"), indexCols("index_quiz_sessions_mode_status_ended_at"))
            assertTrue("index_wrong_items_pending_review_bank_id" in indexNames("wrong_items"))
            assertEquals(listOf("pending_review", "bank_id"), indexCols("index_wrong_items_pending_review_bank_id"))

            db.query("SELECT COUNT(*) FROM favorites").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM notes").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM wrong_items").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM quiz_sessions").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.query("SELECT COUNT(*) FROM question_attempts").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    private fun readRows(db: SupportSQLiteDatabase, table: String): List<Map<String, String?>> =
        db.query("SELECT * FROM `$table` ORDER BY rowid").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.columnNames.mapIndexedNotNull { index, name ->
                        if (name == "chapter_id") null else name to if (cursor.isNull(index)) null else cursor.getString(index)
                    }.toMap())
                }
            }
        }
}
