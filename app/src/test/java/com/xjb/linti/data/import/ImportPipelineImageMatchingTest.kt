package com.xjb.linti.data.import

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.DraftQuestion
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.domain.ParseResult
import com.xjb.linti.domain.QuestionOption
import com.xjb.linti.domain.QuestionType
import kotlinx.coroutines.test.runTest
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
import java.io.InputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportPipelineImageMatchingTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `reordered AI questions without matching number or stem do not receive local images`() = runTest {
        val store = QuestionImageStore(temporary.newFolder("images"))
        val png = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.RED)
        }.let { bitmap ->
            ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                bitmap.recycle()
            }.toByteArray()
        }
        val extractor = object : DocumentExtractor {
            override suspend fun extract(input: InputStream, fileName: String): ExtractionResult =
                ExtractionResult(
                    text = "本地图片题为 AI 重排后的完全改写提供来源",
                    kind = DocumentKind.DOCX,
                    embeddedImages = mapOf("image1" to png, "image2" to png),
                )
        }
        val parser = object : QuestionParser {
            override fun parse(text: String): ParseResult = ParseResult(
                questions = listOf(
                    localQuestion("1", "本地甲题", DocxImages.marker("image1")),
                    localQuestion("2", "本地乙题", DocxImages.marker("image2")),
                ),
            )
        }
        val ai = object : AiClient {
            override suspend fun parseQuestions(text: String): List<DraftQuestion> = listOf(
                aiQuestion("21", "模型重写甲题"),
                aiQuestion("22", "模型重写乙题"),
            )
        }
        val pipeline = ImportPipeline(
            extractorRegistry = DocumentExtractorRegistry(mapOf(DocumentKind.DOCX to extractor)),
            parser = parser,
            aiClientProvider = { ai },
            imageStore = store,
        )

        val run = pipeline.run(
            input = ByteArrayInputStream(ByteArray(1)),
            fileName = "虚构.docx",
            method = ImportMethod.AI_ONLY,
        )

        assertEquals(4, run.questions.size)
        assertTrue(run.questions.take(2).all { it.images.isEmpty() })
        assertEquals(listOf("本地甲题", "本地乙题"), run.questions.takeLast(2).map { it.stem })
        assertTrue(run.questions.takeLast(2).all { it.images.size == 1 })
        assertTrue(run.questions.takeLast(2).all { "无法可靠匹配" in it.reviewReasons.joinToString() })
        assertTrue(run.warnings.any { "2 道" in it && "图片" in it })
        assertFalse(run.questions.take(2).any { it.images.isNotEmpty() })
        run.questions.flatMap { it.images }.distinct().forEach(store::release)
    }

    private fun localQuestion(number: String, stem: String, marker: String): DraftQuestion =
        DraftQuestion(
            sourceNumber = number,
            type = QuestionType.SINGLE,
            stem = "$stem$marker",
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
        )

    private fun aiQuestion(number: String, stem: String): DraftQuestion =
        DraftQuestion(
            sourceNumber = number,
            type = QuestionType.SINGLE,
            stem = stem,
            options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            answer = "A",
        )
}
