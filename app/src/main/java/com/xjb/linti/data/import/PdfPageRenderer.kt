package com.xjb.linti.data.import

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CancellationException

data class PdfPageCacheKey(
    val path: String,
    val pageIndex: Int,
    val targetMaxSide: Int,
)

private class CachedBitmapEntry(
    val bitmap: Bitmap,
    val byteSize: Long,
)

internal class BoundedPdfPageCache(
    private val maxEntries: Int = 4,
    private val maxBytes: Long = 32L * 1024L * 1024L,
) {
    private val map = LinkedHashMap<PdfPageCacheKey, CachedBitmapEntry>(0, 0.75f, true)
    private var currentBytes: Long = 0L

    @Synchronized
    fun get(key: PdfPageCacheKey): Bitmap? {
        val entry = map[key] ?: return null
        if (entry.bitmap.isRecycled) {
            currentBytes -= entry.byteSize
            map.remove(key)
            return null
        }
        return entry.bitmap
    }

    @Synchronized
    fun put(key: PdfPageCacheKey, bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        val addedBytes = bitmap.allocationByteCount.toLong().coerceAtLeast(1L)
        map.remove(key)?.let { previous ->
            currentBytes -= previous.byteSize
        }
        map[key] = CachedBitmapEntry(bitmap, addedBytes)
        currentBytes += addedBytes
        evictIfNeeded()
    }

    @Synchronized
    fun clear(path: String? = null) {
        if (path == null) {
            map.clear()
            currentBytes = 0L
            return
        }
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.path == path) {
                currentBytes -= entry.value.byteSize
                iterator.remove()
            }
        }
    }

    private fun evictIfNeeded() {
        val iterator = map.entries.iterator()
        while (iterator.hasNext() && (map.size > maxEntries || currentBytes > maxBytes)) {
            val eldest = iterator.next()
            currentBytes -= eldest.value.byteSize
            iterator.remove()
        }
    }
}

/**
 * PDF 页面渲染器：
 * 1. 供校对页「查看原页」使用（内置精确字节计账的 LRU 缓存与按 key 串行渲染锁）；
 * 2. 供多模态 AI 导题在服务端不支持原生 PDF file 块时将扫描页渲染为压缩 JPEG。
 */
object PdfPageRenderer {
    private const val DEFAULT_RENDER_MAX_SIDE = 1600
    private val cache = BoundedPdfPageCache()
    private val keyLocks = ConcurrentHashMap<PdfPageCacheKey, Any>()

    fun peek(path: String, pageIndex: Int, targetMaxSide: Int = DEFAULT_RENDER_MAX_SIDE): Bitmap? =
        cache.get(PdfPageCacheKey(path, pageIndex, targetMaxSide))

    fun renderPage(path: String, pageIndex: Int, targetMaxSide: Int = DEFAULT_RENDER_MAX_SIDE): Bitmap? {
        peek(path, pageIndex, targetMaxSide)?.let { return it }
        val key = PdfPageCacheKey(path, pageIndex, targetMaxSide)
        val lock = keyLocks.computeIfAbsent(key) { Any() }
        return try {
            synchronized(lock) {
                cache.get(key)?.let { return it }
                val rendered = renderPageUncached(File(path), pageIndex, targetMaxSide) ?: return null
                cache.put(key, rendered)
                rendered
            }
        } finally {
            keyLocks.remove(key, lock)
        }
    }

    /** 将指定 0 起页序渲染并压缩为 JPEG 字节数组（调用完成后立即 recycle，不污染预览缓存）。 */
    fun renderPageToJpeg(
        file: File,
        pageIndex: Int,
        maxSide: Int = PdfLimits.UPLOAD_MAX_DIMENSION_PX,
        quality: Int = PdfLimits.UPLOAD_JPEG_QUALITY,
        maxBytes: Int = PdfLimits.MAX_UPLOAD_IMAGE_BYTES,
    ): ByteArray? {
        val bitmap = renderPageUncached(file, pageIndex, maxSide) ?: return null
        return try {
            compressBitmapToJpeg(bitmap, quality, maxBytes)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** 批量渲染指定 0 起页序为 JPEG：整个批次复用同一个 ParcelFileDescriptor 与 PdfRenderer 句柄。 */
    fun renderPagesToJpegBatch(
        file: File,
        pageIndices: List<Int>,
        maxSide: Int = PdfLimits.UPLOAD_MAX_DIMENSION_PX,
        quality: Int = PdfLimits.UPLOAD_JPEG_QUALITY,
        maxBytes: Int = PdfLimits.MAX_UPLOAD_IMAGE_BYTES,
    ): List<Pair<Int, ByteArray>> = renderPagesToJpegBatch(
        file = file,
        pageIndices = pageIndices,
        maxSide = maxSide,
        quality = quality,
        maxBytes = maxBytes,
        beforePageForTest = null,
    )

    internal fun renderPagesToJpegBatch(
        file: File,
        pageIndices: List<Int>,
        maxSide: Int,
        quality: Int,
        maxBytes: Int,
        beforePageForTest: ((Int) -> Unit)?,
    ): List<Pair<Int, ByteArray>> {
        if (pageIndices.isEmpty() || !file.exists()) return emptyList()
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    buildList {
                        addAll(
                            renderPagesIndependently(
                                pageIndices = pageIndices,
                                renderPage = { pageIndex -> renderPageFromRenderer(renderer, pageIndex, maxSide) },
                                encodePage = { bitmap -> compressBitmapToJpeg(bitmap, quality, maxBytes) },
                                recyclePage = { bitmap ->
                                    if (!bitmap.isRecycled) bitmap.recycle()
                                },
                                beforePage = beforePageForTest,
                            ),
                        )
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("PdfPageRenderer", "Failed to open PDF for batch rendering", error)
            emptyList()
        }
    }

    internal fun <T> renderPagesIndependently(
        pageIndices: List<Int>,
        renderPage: (Int) -> T?,
        encodePage: (T) -> ByteArray,
        recyclePage: (T) -> Unit,
        beforePage: ((Int) -> Unit)? = null,
    ): List<Pair<Int, ByteArray>> = buildList {
        pageIndices.forEach { pageIndex ->
            var rendered: T? = null
            try {
                beforePage?.invoke(pageIndex)
                rendered = renderPage(pageIndex) ?: return@forEach
                add(pageIndex to encodePage(rendered))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("PdfPageRenderer", "Failed to render PDF page $pageIndex", error)
            } finally {
                rendered?.let(recyclePage)
            }
        }
    }

    fun clearCache(path: String? = null) {
        cache.clear(path)
    }

    private fun renderPageUncached(file: File, pageIndex: Int, targetMaxSide: Int): Bitmap? = runCatching {
        if (!file.exists()) return null
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                renderPageFromRenderer(renderer, pageIndex, targetMaxSide)
            }
        }
    }.getOrNull()

    private fun renderPageFromRenderer(
        renderer: PdfRenderer,
        pageIndex: Int,
        targetMaxSide: Int,
    ): Bitmap? {
        if (pageIndex !in 0 until renderer.pageCount) return null
        return renderer.openPage(pageIndex).use { page ->
            val maxPageSide = maxOf(page.width, page.height).coerceAtLeast(1)
            val scale = targetMaxSide.toFloat() / maxPageSide
            val width = (page.width * scale).toInt().coerceAtLeast(1)
            val height = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        }
    }

    internal fun compressBitmapToJpeg(
        bitmap: Bitmap,
        initialQuality: Int = PdfLimits.UPLOAD_JPEG_QUALITY,
        maxBytes: Int = PdfLimits.MAX_UPLOAD_IMAGE_BYTES,
    ): ByteArray {
        val qualities = listOf(initialQuality, 68, 55, 42).distinct().sortedDescending()
        var lastBytes = ByteArray(0)
        for (q in qualities) {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)) {
                error("图片压缩失败")
            }
            lastBytes = out.toByteArray()
            if (lastBytes.size <= maxBytes) return lastBytes
        }
        return lastBytes
    }
}
