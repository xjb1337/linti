package com.xjb.linti.data.import

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.File

/**
 * 拍照 / 相册图片多模态上传压缩器（无网络）：
 * - 先仅解码边界估算采样率，避免大图 OOM；
 * - 按 EXIF 扶正（含镜像翻转）；
 * - 限制最长边并编码为受控体积的 JPEG，供多模态 AI 直接识别或校对页原图对照。
 */
object ImageUploadCompressor {

    fun compressToJpegBytes(
        sourceFile: File,
        maxSide: Int = PdfLimits.UPLOAD_MAX_DIMENSION_PX,
        quality: Int = PdfLimits.UPLOAD_JPEG_QUALITY,
        maxBytes: Int = PdfLimits.MAX_UPLOAD_IMAGE_BYTES,
    ): ByteArray {
        val bitmap = decodeOrientedBounded(sourceFile.absolutePath, maxSide)
        return try {
            PdfPageRenderer.compressBitmapToJpeg(bitmap, quality, maxBytes)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** 生成 EXIF 扶正并压缩后的 JPEG 临时文件（可用于上传与校对页预览对照）。 */
    fun compressToJpegFile(
        sourceFile: File,
        outputDir: File,
        maxSide: Int = PdfLimits.UPLOAD_MAX_DIMENSION_PX,
        quality: Int = PdfLimits.UPLOAD_JPEG_QUALITY,
        maxBytes: Int = PdfLimits.MAX_UPLOAD_IMAGE_BYTES,
    ): File {
        val bytes = compressToJpegBytes(sourceFile, maxSide, quality, maxBytes)
        outputDir.mkdirs()
        val created = File.createTempFile("ai_img_", ".jpg", outputDir)
        return try {
            created.writeBytes(bytes)
            created
        } catch (e: Exception) {
            created.delete()
            throw e
        }
    }

    private fun decodeOrientedBounded(path: String, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("图片无法解码，请重拍或更换图片")
        }
        val sample = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(path, options)
            ?: throw IllegalArgumentException("图片无法解码，请重拍或更换图片")
        val orientation = readExifOrientation(path)
        val matrix = Matrix().apply { applyExifTransform(this, orientation) }
        val mapped = RectF(0f, 0f, decoded.width.toFloat(), decoded.height.toFloat())
        matrix.mapRect(mapped)
        val mappedMaxSide = maxOf(mapped.width(), mapped.height())
        val needsScale = mappedMaxSide > maxSide
        if (matrix.isIdentity && !needsScale) return decoded
        if (needsScale) {
            val scale = maxSide.toFloat() / mappedMaxSide
            matrix.postScale(scale, scale)
        }
        val transformed = try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        } catch (e: RuntimeException) {
            decoded.recycle()
            throw e
        }
        if (transformed !== decoded && !decoded.isRecycled) {
            decoded.recycle()
        }
        return transformed
    }

    private fun computeSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (width.toLong() * height.toLong() / (sample.toLong() * sample) > PdfLimits.PREVIEW_MAX_PIXELS) {
            sample *= 2
        }
        while (maxOf(width, height) / (sample * 2) >= maxSide) {
            sample *= 2
        }
        return sample
    }

    private fun readExifOrientation(path: String): Int = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifTransform(matrix: Matrix, orientation: Int) {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }
    }
}
