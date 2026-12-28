package com.xjb.linti.data.import

/**
 * Process-wide monitor serializing pdfbox-android 2.0.27.0 calls.
 *
 * PDFBox 2.0.x relies on shared static caches/font mappers and is not guaranteed
 * thread-safe under concurrent execution. Callers must only perform synchronous
 * PDFBox work inside [withLock] and never invoke suspending or network calls.
 */
object PdfBoxLock {
    inline fun <T> withLock(block: () -> T): T = synchronized(this) { block() }
}
