package com.xjb.linti.data.import

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.xjb.linti.data.ocr.DeepSeekOcrClient
import com.xjb.linti.data.ocr.OcrPageData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfOcrMergerTest {

    private fun inspection(pages: List<Pair<String, Boolean>>): PdfPageInspection =
        PdfPageInspection(
            pageCount = pages.size,
            pages = pages.mapIndexed { index, (text, usable) ->
                PdfPageTextInfo(index = index, text = text, usable = usable)
            },
        )

    private fun ocrPages(texts: List<String>): List<OcrPageData> =
        texts.mapIndexed { index, text ->
            OcrPageData(index = index, text = text, finishReason = "stop")
        }

    @Test
    fun `scans only keeps local text for usable pages and ocr for scan pages`() {
        val merged = PdfOcrMerger.merge(
            inspection = inspection(
                listOf(
                    "1. 本地文字页题干是否完整？\n答案：A" to true,
                    "（无文字层）" to false,
                ),
            ),
            ocrPages = ocrPages(
                listOf(
                    "页眉噪声 1. 本地文字页题干是否完整？\n答案：A",
                    "2. 扫描页识别出的题干是否完整？\n答案：B",
                ),
            ),
            mode = PdfOcrMergeMode.SCANS_ONLY,
        )
        assertEquals(2, merged.pages.size)
        assertTrue(!merged.pages[0].fromOcr)
        assertEquals("1. 本地文字页题干是否完整？\n答案：A", merged.pages[0].text)
        assertTrue(merged.pages[1].fromOcr)
        assertTrue(merged.pages[1].text.contains("扫描页识别出的题干"))
        assertTrue(merged.warnings.any { it.contains("1 个文字页") && it.contains("1 个扫描页") })
    }

    @Test
    fun `full ocr replaces every page`() {
        val merged = PdfOcrMerger.merge(
            inspection = inspection(
                listOf(
                    "1. 本地文字页题干是否完整？" to true,
                    "2. 第二页题干是否完整？" to true,
                ),
            ),
            ocrPages = ocrPages(listOf("OCR 第一页", "OCR 第二页")),
            mode = PdfOcrMergeMode.FULL_OCR,
        )
        assertTrue(merged.pages.all { it.fromOcr })
        assertEquals("OCR 第一页\nOCR 第二页", merged.joinedText)
        assertTrue(merged.warnings.any { it.contains("整份") })
    }

    @Test
    fun `blank ocr page keeps slot with warning`() {
        val merged = PdfOcrMerger.merge(
            inspection = inspection(listOf("" to false)),
            ocrPages = ocrPages(listOf("   ")),
            mode = PdfOcrMergeMode.FULL_OCR,
        )
        assertEquals(1, merged.pages.size)
        assertEquals("", merged.pages[0].text)
        assertTrue(merged.warnings.any { it.contains("第 1 页未识别到文字") })
    }

    @Test
    fun `page count mismatch is rejected`() {
        val error = runCatching {
            PdfOcrMerger.merge(
                inspection = inspection(listOf("文字" to true, "文字" to true)),
                ocrPages = ocrPages(listOf("只识别出一页")),
                mode = PdfOcrMergeMode.SCANS_ONLY,
            )
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `joined text keeps page order`() {
        val merged = PdfOcrMerger.merge(
            inspection = inspection(listOf("第一页" to false, "第二页" to false, "第三页" to false)),
            ocrPages = ocrPages(listOf("OCR-3", "OCR-1", "OCR-2")),
            mode = PdfOcrMergeMode.FULL_OCR,
        )
        assertEquals("OCR-3\nOCR-1\nOCR-2", merged.joinedText)
    }

    @Test
    fun `extractPagesPdf extracts only requested pages and preserves count`() {
        val sourceFile = File.createTempFile("pdf_src_", ".pdf")
        val subsetFile = File.createTempFile("pdf_sub_", ".pdf")
        try {
            PDDocument().use { doc ->
                repeat(4) { doc.addPage(PDPage()) }
                doc.save(sourceFile)
            }
            PdfOcrMerger.extractPagesPdf(sourceFile, listOf(3, 1, 1), subsetFile)
            assertTrue(subsetFile.exists() && subsetFile.length() > 0L)
            PDDocument.load(subsetFile).use { extracted ->
                assertEquals(2, extracted.numberOfPages)
            }
        } finally {
            sourceFile.delete()
            subsetFile.delete()
        }
    }

    @Test
    fun `mergeSubset maps scan ocr back to original indices and warns on truncation`() {
        val insp = inspection(
            listOf(
                "本地第1页" to true,
                "" to false,
                "本地第3页" to true,
                "" to false,
            ),
        )
        val merged = PdfOcrMerger.mergeSubset(
            inspection = insp,
            scanPageIndices = listOf(1, 3),
            subsetOcrPages = listOf(
                OcrPageData(index = 0, text = "OCR第2页", finishReason = DeepSeekOcrClient.FINISH_STOP),
                OcrPageData(index = 1, text = "OCR第4页截断", finishReason = DeepSeekOcrClient.FINISH_LENGTH),
            ),
        )
        assertEquals(4, merged.pages.size)
        assertFalse(merged.pages[0].fromOcr)
        assertEquals("本地第1页", merged.pages[0].text)
        assertTrue(merged.pages[1].fromOcr)
        assertEquals("OCR第2页", merged.pages[1].text)
        assertFalse(merged.pages[2].fromOcr)
        assertEquals("本地第3页", merged.pages[2].text)
        assertTrue(merged.pages[3].fromOcr)
        assertEquals("OCR第4页截断", merged.pages[3].text)
        assertTrue(merged.warnings.any { it.contains("仅上传 2 个扫描页") })
        assertTrue(merged.warnings.any { it.contains("第 4 页识别被截断") })
    }
}
