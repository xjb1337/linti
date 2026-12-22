package com.xjb.linti.data.import

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.xjb.linti.data.ocr.DeepSeekOcrClient
import com.xjb.linti.data.ocr.OcrPageData
import java.io.File

/** 混合 PDF 合并模式：只把扫描页换成 OCR 文字，或整份采用 OCR。 */
enum class PdfOcrMergeMode(val label: String) {
    SCANS_ONLY("识别扫描页并保留文字页"),
    FULL_OCR("整份采用在线识别"),
}

data class MergedPdfPage(
    val index: Int,
    val text: String,
    val fromOcr: Boolean,
)

data class PdfOcrMergeResult(
    val pages: List<MergedPdfPage>,
    val warnings: List<String>,
) {
    /** 供统一解析的整份文本：每页只取一份文字，按页序拼接。 */
    val joinedText: String get() = pages.joinToString("\n") { it.text }
}

/**
 * 把 OCR 逐页结果与本地逐页文字按页序合并：
 * - SCANS_ONLY：可用文字页保留本地提取，扫描页/页码水印页采用 OCR；
 * - FULL_OCR：全部页面采用 OCR；
 * - OCR 返回的页数必须与本地页数一致（客户端已校验，这里兜底）；
 * - 真实空白页允许保留页位并提示；缺页在上传前已按 PAGE_MISMATCH 拒绝。
 */
object PdfOcrMerger {
    /**
     * 使用 PDFBox 从源 PDF 提取指定 0 起页索引生成仅含目标页的临时子 PDF。
     * 保持源文档打开直至目标文档保存完成，确保页面资源引用完整。
     */
    fun extractPagesPdf(
        sourceFile: File,
        pageIndices: List<Int>,
        outputFile: File,
    ): File {
        require(pageIndices.isNotEmpty()) { "待提取页列表不能为空" }
        val sortedUnique = pageIndices.distinct().sorted()
        PDDocument.load(sourceFile).use { source ->
            val maxIndex = source.numberOfPages - 1
            require(sortedUnique.all { it in 0..maxIndex }) {
                "页索引越界（共 ${source.numberOfPages} 页，请求 $sortedUnique）"
            }
            PDDocument().use { target ->
                sortedUnique.forEach { index ->
                    target.importPage(source.getPage(index))
                }
                outputFile.parentFile?.mkdirs()
                target.save(outputFile)
            }
        }
        return outputFile
    }

    /**
     * 将仅包含扫描页的子 PDF OCR 结果按原始 0 起页索引回填合并到整份检查结果中。
     */
    fun mergeSubset(
        inspection: PdfPageInspection,
        scanPageIndices: List<Int>,
        subsetOcrPages: List<OcrPageData>,
    ): PdfOcrMergeResult {
        require(scanPageIndices.size == subsetOcrPages.size) {
            "扫描页 OCR 返回页数（${subsetOcrPages.size}）与上传扫描页数（${scanPageIndices.size}）不一致"
        }
        val ocrByOriginalIndex = scanPageIndices.withIndex().associate { (position, originalIndex) ->
            val page = subsetOcrPages.firstOrNull { it.index == position } ?: subsetOcrPages[position]
            originalIndex to page
        }
        val warnings = mutableListOf<String>()
        val pages = inspection.pages.map { localPage ->
            val ocrPage = ocrByOriginalIndex[localPage.index]
            val useOcr = !localPage.usable && ocrPage != null
            if (useOcr && ocrPage.finishReason == DeepSeekOcrClient.FINISH_LENGTH) {
                warnings += "第 ${localPage.index + 1} 页识别被截断（达到输出上限），已保留其余页结果，请核对补录"
            }
            val text = (if (useOcr) ocrPage.text else localPage.text).trim()
            if (text.isEmpty()) {
                warnings += "第 ${localPage.index + 1} 页未识别到文字（可能为空白页），已保留页位"
            }
            MergedPdfPage(
                index = localPage.index,
                text = text,
                fromOcr = useOcr,
            )
        }
        val ocrCount = pages.count { it.fromOcr }
        val localCount = pages.count { !it.fromOcr }
        if (localCount > 0) {
            warnings += "已保留 $localCount 个文字页的本地提取，仅上传 $ocrCount 个扫描页采用在线识别"
        } else {
            warnings += "全部 ${pages.size} 页均为扫描页，已采用在线识别文字"
        }
        return PdfOcrMergeResult(pages = pages, warnings = warnings.distinct())
    }

    fun merge(
        inspection: PdfPageInspection,
        ocrPages: List<OcrPageData>,
        mode: PdfOcrMergeMode,
    ): PdfOcrMergeResult {
        require(inspection.pageCount == ocrPages.size) {
            "OCR 页数（${ocrPages.size}）与本地页数（${inspection.pageCount}）不一致"
        }
        val warnings = mutableListOf<String>()
        val pages = inspection.pages.map { localPage ->
            val ocrPage = ocrPages[localPage.index]
            val useOcr = mode == PdfOcrMergeMode.FULL_OCR || !localPage.usable
            if (useOcr && ocrPage.finishReason == DeepSeekOcrClient.FINISH_LENGTH) {
                warnings += "第 ${localPage.index + 1} 页识别被截断（达到输出上限），已保留其余页结果，请核对补录"
            }
            val text = (if (useOcr) ocrPage.text else localPage.text).trim()
            if (text.isEmpty()) {
                warnings += "第 ${localPage.index + 1} 页未识别到文字（可能为空白页），已保留页位"
            }
            MergedPdfPage(
                index = localPage.index,
                text = text,
                fromOcr = useOcr,
            )
        }
        when (mode) {
            PdfOcrMergeMode.SCANS_ONLY -> {
                val ocrCount = pages.count { it.fromOcr }
                val localCount = pages.count { !it.fromOcr }
                if (localCount > 0) {
                    warnings += "已保留 $localCount 个文字页的本地提取，$ocrCount 个扫描页采用在线识别"
                } else {
                    warnings += "全部 ${pages.size} 页均为扫描页，已采用在线识别文字"
                }
            }
            PdfOcrMergeMode.FULL_OCR -> warnings += "整份 PDF（${pages.size} 页）已采用在线识别文字"
        }
        return PdfOcrMergeResult(pages = pages, warnings = warnings.distinct())
    }
}
