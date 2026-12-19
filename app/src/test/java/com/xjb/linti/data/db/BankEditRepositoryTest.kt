package com.xjb.linti.data.db

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.AppContainer
import com.xjb.linti.domain.Question
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class BankEditRepositoryTest {
    private lateinit var db: LintiDatabase
    private lateinit var container: AppContainer

    @Before
    fun setup() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, LintiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(app, db)
    }

    @After
    fun tearDown() = db.close()

    private fun question(bankId: Long, number: String = "1") = Question(
        bankId = bankId,
        sourceNumber = number,
        type = QuestionType.SINGLE,
        stem = "题干$number",
        options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
        answer = "A",
        createdAt = 1L,
        updatedAt = 1L,
    )

    @Test
    fun createBankTrimsNameAndNote() = runBlocking {
        val id = container.repository.createBank("  新题库  ", "  备注  ", now = 100L)
        val bank = container.repository.getBank(id)!!
        assertEquals("新题库", bank.name)
        assertEquals("备注", bank.note)
        assertTrue(runCatching { container.repository.createBank("   ") }.isFailure)
    }

    @Test
    fun updateBankTrimsNameUpdatesTimeAndKeepsCreatedAt() = runBlocking {
        val id = container.repository.createBank("旧名", "旧备注", now = 100L)
        container.repository.updateBank(id, "  新名  ", "  新备注  ", now = 200L)
        val bank = container.repository.getBank(id)!!
        assertEquals("新名", bank.name)
        assertEquals("新备注", bank.note)
        assertEquals(100L, bank.createdAt)
        assertEquals(200L, bank.updatedAt)
        assertTrue(runCatching { container.repository.updateBank(id, "   ", null, now = 300L) }.isFailure)
        assertTrue(runCatching { container.repository.updateBank(999L, "名字", null, now = 300L) }.isFailure)
    }

    @Test
    fun moveQuestionsToBankClearsChapterAndMovesBothSingleAndBatch() = runBlocking {
        val from = container.repository.createBank("来源", now = 1L)
        val to = container.repository.createBank("目标", now = 1L)
        val chapter = container.repository.createChapter(from, "旧章", now = 1L)
        val q1 = container.repository.saveQuestion(question(from, "1").copy(chapterId = chapter))
        val q2 = container.repository.saveQuestion(question(from, "2"))

        container.repository.moveQuestionsToBank(setOf(q1, q2), to, now = 50L)
        val moved1 = container.repository.getQuestion(q1)!!
        val moved2 = container.repository.getQuestion(q2)!!
        assertEquals(to, moved1.bankId)
        assertEquals(to, moved2.bankId)
        assertNull(moved1.chapterId)
        assertNull(moved2.chapterId)
    }

    @Test
    fun moveQuestionsToBankIsAtomicWhenIdMissing() = runBlocking {
        val from = container.repository.createBank("来源", now = 1L)
        val to = container.repository.createBank("目标", now = 1L)
        val q1 = container.repository.saveQuestion(question(from, "1"))

        assertTrue(runCatching { container.repository.moveQuestionsToBank(setOf(q1, 9999L), to, now = 50L) }.isFailure)
        assertEquals(from, container.repository.getQuestion(q1)!!.bankId)
        assertTrue(container.repository.getQuestions(to).isEmpty())
    }

    @Test
    fun deleteQuestionsInBankClearsAllQuestionsOfThatBankOnly() = runBlocking {
        val a = container.repository.createBank("清空库", now = 1L)
        val b = container.repository.createBank("保留库", now = 1L)
        container.repository.saveQuestion(question(a, "1"))
        container.repository.saveQuestion(question(a, "2"))
        container.repository.saveQuestion(question(b, "1"))

        container.repository.deleteQuestionsInBank(a)
        assertTrue(container.repository.getQuestions(a).isEmpty())
        assertEquals(1, container.repository.getQuestions(b).size)
    }
}
