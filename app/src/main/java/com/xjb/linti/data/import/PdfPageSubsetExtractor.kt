package com.xjb.linti.data.import

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File

data class PdfPageSubset(
    val file: File,
    val originalPageIndices: List<Int>,
)

/**
 * 将混合 PDF 中仅含扫描页（无可用文字层）的页面拆分为临时子 PDF，
 * 以便仅将扫描页发送给多模态 AI，避免为已有文字层的页面重复消耗 Token。
 */
object PdfPageSubsetExtractor {
    fun extractPageSubset(sourceFile: File, pageIndices: List<Int>, outputDir: File): PdfPageSubset? {
        if (pageIndices.isEmpty() || !sourceFile.exists()) return null
        val uniqueSorted = pageIndices.distinct().sorted()
        outputDir.mkdirs()
        var target: File? = null
        return try {
            PdfBoxLock.withLock {
                PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { src ->
                    val validIndices = uniqueSorted.filter { it in 0 until src.numberOfPages }
                    if (validIndices.isEmpty()) return@withLock null
                    PDDocument().use { dst ->
                        validIndices.forEach { idx ->
                            dst.importPage(src.getPage(idx))
                        }
                        val out = File.createTempFile("pdf_scan_subset_", ".pdf", outputDir)
                        target = out
                        dst.save(out)
                        target = null
                        PdfPageSubset(out, validIndices)
                    }
                }
            }
        } catch (_: Exception) {
            target?.delete()
            null
        }
    }

    fun extractPages(sourceFile: File, pageIndices: List<Int>, outputDir: File): File? =
        extractPageSubset(sourceFile, pageIndices, outputDir)?.file

    fun pageCount(sourceFile: File): Int? = try {
        PdfBoxLock.withLock {
            PDDocument.load(sourceFile, MemoryUsageSetting.setupTempFileOnly()).use { it.numberOfPages }
        }
    } catch (_: Exception) {
        null
    }
}
