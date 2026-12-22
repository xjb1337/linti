package com.xjb.linti.data.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.File

/**
 * OCR 图片的本地位图处理（无网络）：
 * - 预览解码：限制解码像素并扶正 EXIF（含翻转）；
 * - 上传副本：按原图（EXIF 扶正 + 用户旋转）坐标裁切，限制解码像素，
 *   压缩只作用于上传副本，且一律编码为 JPEG——文件名/MIME 由 OcrUploadNaming 统一为 .jpg。
 * 抽离成独立对象以便设备测试直接驱动（PNG 输入 → multipart 一致性回归）。
 */
object ImageOcrBitmaps {

    /** 解码预览图：限制解码像素并扶正 EXIF（含翻转）；不做网络与压缩。 */
    fun decodeExifCorrectedPreview(path: String): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            error("图片无法解码，请重拍或更换图片")
        }
        val sample = previewSampleSize(bounds.outWidth, bounds.outHeight, PREVIEW_TARGET_SIDE)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(path, options)
            ?: error("图片无法解码，请重拍或更换图片")
        val matrix = Matrix()
        applyExifTransform(matrix, readExifOrientation(path))
        if (matrix.isIdentity) return decoded
        val corrected = try {
            Bitmap.createBitmap(
                decoded, 0, 0, decoded.width, decoded.height, matrix, true,
            )
        } catch (e: RuntimeException) {
            decoded.recycle()
            throw e
        }
        if (corrected != decoded) decoded.recycle()
        return corrected
    }

    /**
     * 生成上传副本：按原图（EXIF 扶正 + 用户旋转）坐标裁切，限制解码像素，
     * 压缩只作用于该副本（JPEG）。返回临时文件，调用方负责清理。
     */
    fun prepareUploadCopy(
        sourcePath: String,
        rotationDegrees: Int,
        previewCropRect: CropRect,
        previewWidth: Float,
        previewHeight: Float,
        outputDir: File,
    ): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourcePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw OcrException(OcrFailureKind.BAD_REQUEST, "图片无法解码，请重拍或更换图片")
        }
        val orientation = readExifOrientation(sourcePath)
        val normalizedRotation = ((rotationDegrees % 360) + 360) % 360

        val preOrientMatrix = Matrix().apply {
            applyExifTransform(this, orientation)
            if (normalizedRotation != 0) postRotate(normalizedRotation.toFloat())
        }
        val fullBounds = RectF(0f, 0f, bounds.outWidth.toFloat(), bounds.outHeight.toFloat())
        val fullMappedBounds = RectF()
        preOrientMatrix.mapRect(fullMappedBounds, fullBounds)
        val fullDisplayWidth = fullMappedBounds.width()
        val fullDisplayHeight = fullMappedBounds.height()
        val estimatedCrop = ImageCropMath.normalize(
            ImageCropMath.scaleRect(
                rect = previewCropRect,
                previewWidth = previewWidth,
                previewHeight = previewHeight,
                fullWidth = fullDisplayWidth,
                fullWidthHeight = fullDisplayHeight,
            ),
            fullDisplayWidth,
            fullDisplayHeight,
        )
        val sample = uploadSampleSize(
            rawWidth = bounds.outWidth,
            rawHeight = bounds.outHeight,
            cropDisplayWidth = estimatedCrop.width,
            cropDisplayHeight = estimatedCrop.height,
        )
        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(sourcePath, decodeOptions)
            ?: throw OcrException(OcrFailureKind.BAD_REQUEST, "图片无法解码，请重拍或更换图片")
        var upload: Bitmap? = null
        try {
            // 与预览完全一致的顺序：先 EXIF 扶正（含翻转），再顺时针应用用户旋转。
            val orientMatrix = Matrix().apply {
                applyExifTransform(this, orientation)
                if (normalizedRotation != 0) postRotate(normalizedRotation.toFloat())
            }
            val srcBounds = RectF(0f, 0f, decoded.width.toFloat(), decoded.height.toFloat())
            val mappedBounds = RectF()
            orientMatrix.mapRect(mappedBounds, srcBounds)
            val displayWidth = mappedBounds.width()
            val displayHeight = mappedBounds.height()
            if (displayWidth <= 0f || displayHeight <= 0f) {
                throw OcrException(OcrFailureKind.BAD_REQUEST, "图片变换失败，请重试")
            }

            // 平移到与 Bitmap.createBitmap 一致的 (0, 0) 原点坐标系，确保逆映射不出现负坐标截断。
            val forwardToDisplay = Matrix(orientMatrix).apply {
                postTranslate(-mappedBounds.left, -mappedBounds.top)
            }
            val displayCrop = ImageCropMath.normalize(
                ImageCropMath.scaleRect(
                    rect = previewCropRect,
                    previewWidth = previewWidth,
                    previewHeight = previewHeight,
                    fullWidth = displayWidth,
                    fullWidthHeight = displayHeight,
                ),
                displayWidth,
                displayHeight,
            )
            if (displayCrop.width < 1f || displayCrop.height < 1f) {
                throw OcrException(OcrFailureKind.BAD_REQUEST, "裁切区域无效，请重新调整后上传")
            }

            val inverse = Matrix()
            if (!forwardToDisplay.invert(inverse)) {
                throw OcrException(OcrFailureKind.BAD_REQUEST, "图片变换失败，请重试")
            }
            val sourceRect = RectF(
                displayCrop.left, displayCrop.top, displayCrop.right, displayCrop.bottom,
            )
            inverse.mapRect(sourceRect)
            val cropLeft = kotlin.math.floor(sourceRect.left.toDouble()).toInt().coerceIn(0, decoded.width - 1)
            val cropTop = kotlin.math.floor(sourceRect.top.toDouble()).toInt().coerceIn(0, decoded.height - 1)
            val cropRight = kotlin.math.ceil(sourceRect.right.toDouble()).toInt().coerceIn(cropLeft + 1, decoded.width)
            val cropBottom = kotlin.math.ceil(sourceRect.bottom.toDouble()).toInt().coerceIn(cropTop + 1, decoded.height)
            val cropWidth = cropRight - cropLeft
            val cropHeight = cropBottom - cropTop

            val cropMapped = RectF(0f, 0f, cropWidth.toFloat(), cropHeight.toFloat())
            orientMatrix.mapRect(cropMapped)
            val mappedMaxSide = maxOf(cropMapped.width(), cropMapped.height())
            val needsScale = mappedMaxSide > OcrLimits.UPLOAD_MAX_DIMENSION_PX
            val isFullIdentity = orientMatrix.isIdentity &&
                !needsScale &&
                ImageCropMath.isFullImage(displayCrop, displayWidth, displayHeight)

            // 合并正交旋转/翻转与降采样到单次 createBitmap，避免中间 cropped 位图双倍占用内存。
            upload = if (isFullIdentity) {
                decoded
            } else {
                val combinedMatrix = Matrix(orientMatrix).apply {
                    if (needsScale) {
                        val scale = OcrLimits.UPLOAD_MAX_DIMENSION_PX.toFloat() / mappedMaxSide
                        postScale(scale, scale)
                    }
                }
                Bitmap.createBitmap(
                    decoded, cropLeft, cropTop, cropWidth, cropHeight, combinedMatrix, true,
                )
            }
            // 生成 upload 后立即释放 decoded，避免 JPEG 压缩期间双份位图同时驻留内存。
            if (upload !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            var file: File? = null
            try {
                val created = File.createTempFile("ocr_upload_", ".jpg", outputDir)
                file = created
                created.outputStream().use { output ->
                    if (!upload.compress(Bitmap.CompressFormat.JPEG, OcrLimits.UPLOAD_JPEG_QUALITY, output)) {
                        throw OcrException(OcrFailureKind.BAD_REQUEST, "上传副本生成失败，请重试")
                    }
                }
                file = null
                return created
            } finally {
                file?.delete()
            }
        } finally {
            if (upload != null && upload !== decoded && !upload.isRecycled) upload.recycle()
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    fun readExifOrientation(path: String): Int = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    /** EXIF 扶正矩阵（含翻转）；变换顺序按 orientation 常量的标准定义。 */
    fun applyExifTransform(matrix: Matrix, orientation: Int) {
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

    private fun previewSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > maxSide) sample *= 2
        return sample
    }

    internal fun uploadSampleSize(
        rawWidth: Int,
        rawHeight: Int,
        cropDisplayWidth: Float,
        cropDisplayHeight: Float,
    ): Int {
        var sample = 1
        while (rawWidth.toLong() * rawHeight.toLong() / (sample.toLong() * sample) >
            OcrLimits.PREVIEW_MAX_PIXELS.toLong()
        ) {
            sample *= 2
        }
        val cropMaxSide = maxOf(cropDisplayWidth, cropDisplayHeight)
        if (cropMaxSide > OcrLimits.UPLOAD_MAX_DIMENSION_PX) {
            while (cropMaxSide / (sample * 2) >= OcrLimits.UPLOAD_MAX_DIMENSION_PX) {
                sample *= 2
            }
        }
        return sample
    }

    private const val PREVIEW_TARGET_SIDE = 2048
}
