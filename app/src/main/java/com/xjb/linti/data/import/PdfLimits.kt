package com.xjb.linti.data.import

/** PDF 与图片多模态 AI 导入的大小、页数与压缩上限。 */
object PdfLimits {
    const val MAX_FILE_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_PAGES: Int = 1000
    const val MAX_MULTIMODAL_PDF_BYTES: Long = 20L * 1024L * 1024L
    const val MAX_RENDERED_PAGES_PER_BATCH: Int = 4
    const val MAX_IMAGE_FILE_BYTES: Long = 20L * 1024L * 1024L
    const val MAX_UPLOAD_IMAGE_BYTES: Int = 4 * 1024 * 1024
    const val UPLOAD_MAX_DIMENSION_PX: Int = 1600
    const val UPLOAD_JPEG_QUALITY: Int = 80
    const val PREVIEW_MAX_PIXELS: Long = 16_000_000L
}
