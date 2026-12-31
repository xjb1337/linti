package com.xjb.linti.data.images

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/** 按目标长边分档降采样 + 内存缓存：缩略图不解原图，离屏回滚不重解，并发同 key 解码去重。 */
object ImageBitmaps {
    const val THUMB_MAX_EDGE = 512
    const val DIALOG_MAX_EDGE = 1280
    const val FULL_MAX_EDGE = 2048

    private const val MIN_CACHE_BYTES = 8 * 1024 * 1024
    private const val MAX_CACHE_BYTES = 32 * 1024 * 1024

    private val cacheMaxBytes: Int = (Runtime.getRuntime().maxMemory() / 8L)
        .coerceIn(MIN_CACHE_BYTES.toLong(), MAX_CACHE_BYTES.toLong())
        .toInt()

    private val cache = object : LruCache<String, Bitmap>(cacheMaxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.allocationByteCount.coerceAtLeast(1)
    }

    private val keyLocks = ConcurrentHashMap<String, Any>()

    fun peek(path: String, maxEdge: Int): Bitmap? = cache.get("$path@$maxEdge")

    fun decode(path: String, maxEdge: Int): Bitmap? {
        require(maxEdge > 0) { "maxEdge must be positive" }
        val key = "$path@$maxEdge"
        cache.get(key)?.let { return it }
        val lock = keyLocks.computeIfAbsent(key) { Any() }
        return try {
            synchronized(lock) {
                cache.get(key)?.let { return it }
                val bitmap = decodeUncached(path, maxEdge) ?: return null
                // 淘汰不 recycle：被淘汰的 bitmap 可能仍被界面持有，回收交给 GC
                cache.put(key, bitmap)
                bitmap
            }
        } finally {
            keyLocks.remove(key, lock)
        }
    }

    private fun decodeUncached(path: String, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun trimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.trimToSize(cache.maxSize() / 2)
        }
    }

    fun clear() {
        cache.evictAll()
    }
}