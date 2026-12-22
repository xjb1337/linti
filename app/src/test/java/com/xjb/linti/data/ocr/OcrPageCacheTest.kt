package com.xjb.linti.data.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OcrPageCacheTest {

    @Test
    fun evictsLeastRecentlyUsedEntryWhenExceedingMaxEntries() {
        val cache = BoundedOcrPageCache<Int>(
            maxEntries = 3,
            maxBytes = 100L,
            sizeOf = { it.toLong() },
        )
        val k1 = OcrPageCacheKey("/a.pdf", 0, 1600)
        val k2 = OcrPageCacheKey("/a.pdf", 1, 1600)
        val k3 = OcrPageCacheKey("/a.pdf", 2, 1600)
        val k4 = OcrPageCacheKey("/a.pdf", 3, 1600)

        cache.put(k1, 10)
        cache.put(k2, 10)
        cache.put(k3, 10)
        // Touch k1 so k2 becomes least recently used
        assertEquals(10, cache.get(k1))

        cache.put(k4, 10)

        assertEquals(3, cache.size())
        assertNull(cache.get(k2))
        assertNotNull(cache.get(k1))
        assertNotNull(cache.get(k3))
        assertNotNull(cache.get(k4))
    }

    @Test
    fun evictsEntriesWhenExceedingMaxBytes() {
        val cache = BoundedOcrPageCache<Long>(
            maxEntries = 10,
            maxBytes = 25L,
            sizeOf = { it },
        )
        val k1 = OcrPageCacheKey("/b.pdf", 0, 1600)
        val k2 = OcrPageCacheKey("/b.pdf", 1, 1600)
        val k3 = OcrPageCacheKey("/b.pdf", 2, 1600)

        cache.put(k1, 10L)
        cache.put(k2, 10L)
        assertEquals(20L, cache.totalBytes())

        cache.put(k3, 10L)
        assertEquals(2, cache.size())
        assertEquals(20L, cache.totalBytes())
        assertNull(cache.get(k1))
        assertEquals(10L, cache.get(k2))
        assertEquals(10L, cache.get(k3))
    }

    @Test
    fun clearWithPathRemovesOnlyMatchingEntriesAndClearAllEmptiesCache() {
        val cache = BoundedOcrPageCache<Int>(
            maxEntries = 4,
            maxBytes = 100L,
            sizeOf = { 10L },
        )
        val a0 = OcrPageCacheKey("/a.pdf", 0, 1600)
        val a1 = OcrPageCacheKey("/a.pdf", 1, 1600)
        val b0 = OcrPageCacheKey("/b.pdf", 0, 1600)

        cache.put(a0, 1)
        cache.put(a1, 2)
        cache.put(b0, 3)

        cache.clear("/a.pdf")
        assertEquals(1, cache.size())
        assertEquals(10L, cache.totalBytes())
        assertNull(cache.get(a0))
        assertNull(cache.get(a1))
        assertEquals(3, cache.get(b0))

        cache.clear(null)
        assertEquals(0, cache.size())
        assertEquals(0L, cache.totalBytes())
    }

    @Test
    fun replacingSameKeyUpdatesByteAccounting() {
        val cache = BoundedOcrPageCache<Long>(
            maxEntries = 4,
            maxBytes = 100L,
            sizeOf = { it },
        )
        val key = OcrPageCacheKey("/c.pdf", 0, 1600)
        cache.put(key, 12L)
        cache.put(key, 20L)

        assertEquals(1, cache.size())
        assertEquals(20L, cache.totalBytes())
        assertEquals(20L, cache.get(key))
    }
}
