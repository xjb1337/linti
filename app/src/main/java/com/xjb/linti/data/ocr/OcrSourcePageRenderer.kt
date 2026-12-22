package com.xjb.linti.data.ocr

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * 校对页「查看原页」的 PDF 页渲染：用系统 PdfRenderer 渲染临时 PDF 的指定页（0 起）。
 * 内置小容量 LRU 缓存（上限 4 页且 ≤32 MB），避免重复打开 PdfRenderer 与重复分配大位图；
 * 不在驱逐时调用 recycle()，防止正在绘制的帧出现 recycled bitmap 异常。
 */
data class OcrPageCacheKey(
    val path: String,
    val pageIndex: Int,
    val targetMaxSide: Int,
)

internal class BoundedOcrPageCache<V>(
    private val maxEntries: Int = 4,
    private val maxBytes: Long = 32L * 1024L * 1024L,
    private val sizeOf: (V) -> Long,
) {
    private val map = LinkedHashMap<OcrPageCacheKey, V>(0, 0.75f, true)
    private var currentBytes: Long = 0L

    @Synchronized
    fun get(key: OcrPageCacheKey): V? = map[key]

    @Synchronized
    fun put(key: OcrPageCacheKey, value: V) {
        val addedSize = sizeOf(value).coerceAtLeast(1L)
        map.remove(key)?.let { previous ->
            currentBytes -= sizeOf(previous).coerceAtLeast(1L)
        }
        map[key] = value
        currentBytes += addedSize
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
                currentBytes -= sizeOf(entry.value).coerceAtLeast(1L)
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun totalBytes(): Long = currentBytes

    private fun evictIfNeeded() {
        val iterator = map.entries.iterator()
        while (iterator.hasNext() && (map.size > maxEntries || currentBytes > maxBytes)) {
            val eldest = iterator.next()
            currentBytes -= sizeOf(eldest.value).coerceAtLeast(1L)
            iterator.remove()
        }
    }
}

object OcrSourcePageRenderer {
    private const val DEFAULT_RENDER_MAX_SIDE = 1600
    private const val MAX_CACHE_ENTRIES = 4
    private const val MAX_CACHE_BYTES = 32L * 1024L * 1024L

    private val cache = BoundedOcrPageCache<Bitmap>(
        maxEntries = MAX_CACHE_ENTRIES,
        maxBytes = MAX_CACHE_BYTES,
        sizeOf = { bmp -> if (bmp.isRecycled) 1L else bmp.allocationByteCount.toLong() },
    )

    fun peek(path: String, pageIndex: Int, targetMaxSide: Int = DEFAULT_RENDER_MAX_SIDE): Bitmap? {
        val cached = cache.get(OcrPageCacheKey(path, pageIndex, targetMaxSide)) ?: return null
        return cached.takeIf { !it.isRecycled }
    }

    fun renderPage(path: String, pageIndex: Int, targetMaxSide: Int = DEFAULT_RENDER_MAX_SIDE): Bitmap? {
        peek(path, pageIndex, targetMaxSide)?.let { return it }
        val key = OcrPageCacheKey(path, pageIndex, targetMaxSide)
        val rendered = runCatching {
            val file = File(path)
            if (!file.exists()) return null
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (pageIndex !in 0 until renderer.pageCount) return null
                    renderer.openPage(pageIndex).use { page ->
                        val scale = targetMaxSide.toFloat() / maxOf(page.width, page.height)
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        }.getOrNull() ?: return null
        cache.put(key, rendered)
        return rendered
    }

    fun clearCache(path: String? = null) {
        cache.clear(path)
    }
}
