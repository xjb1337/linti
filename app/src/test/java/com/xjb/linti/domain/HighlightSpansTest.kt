package com.xjb.linti.domain

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.db.LintiDatabase
import com.xjb.linti.data.db.QuestionBankEntity
import com.xjb.linti.data.repo.LintiRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class HighlightSpansTest {
    @Test
    fun mergeHandlesOverlapAdjacentDifferentColorsAndOutOfBounds() {
        val len = 20
        val s1 = HighlightSpans.merge(emptyList(), HighlightSpan(2, 6, HighlightColor.YELLOW), len)
        assertEquals(listOf(HighlightSpan(2, 6, HighlightColor.YELLOW)), s1)

        // 相邻同色合并
        val s2 = HighlightSpans.merge(s1, HighlightSpan(6, 10, HighlightColor.YELLOW), len)
        assertEquals(listOf(HighlightSpan(2, 10, HighlightColor.YELLOW)), s2)

        // 异色重叠：新覆盖旧
        val s3 = HighlightSpans.merge(s2, HighlightSpan(4, 7, HighlightColor.GREEN), len)
        assertEquals(
            listOf(
                HighlightSpan(2, 4, HighlightColor.YELLOW),
                HighlightSpan(4, 7, HighlightColor.GREEN),
                HighlightSpan(7, 10, HighlightColor.YELLOW),
            ),
            s3,
        )

        // 越界裁切
        val s4 = HighlightSpans.merge(s3, HighlightSpan(-5, 99, HighlightColor.BLUE), len)
        assertEquals(listOf(HighlightSpan(0, 20, HighlightColor.BLUE)), s4)
        assertTrue(HighlightSpans.merge(emptyList(), HighlightSpan(5, 5), len).isEmpty())
        assertTrue(HighlightSpans.trimToLength(s1, 0).isEmpty())
    }

    @Test
    fun updatingQuestionShorterStemTrimsOrDeletesHighlights() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, LintiDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = LintiRepository(db)
            db.questionBankDao().insert(QuestionBankEntity(id = 1, name = "b", createdAt = 1, updatedAt = 1))
            val qid = repo.saveQuestion(
                Question(
                    bankId = 1, sourceNumber = "1", type = QuestionType.SINGLE,
                    stem = "0123456789ABCDEF", options = emptyList(), answer = "A",
                    sourceFileName = "t.txt", createdAt = 1, updatedAt = 1,
                ),
            )
            repo.addQuestionHighlight(qid, stemLength = 16, start = 2, end = 12, color = HighlightColor.YELLOW, now = 10)
            val saved = repo.getQuestion(qid)!!
            repo.saveQuestion(saved.copy(stem = "0123456", updatedAt = 20))
            assertEquals(listOf(HighlightSpan(2, 7, HighlightColor.YELLOW)), repo.getQuestionHighlights(qid))

            repo.saveQuestion(saved.copy(stem = "0", updatedAt = 30))
            assertTrue(repo.getQuestionHighlights(qid).isEmpty())
            assertEquals(null, db.questionHighlightDao().getByQuestion(qid))
        } finally {
            db.close()
        }
    }
}
