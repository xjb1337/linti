package com.xjb.linti.data.lanweb

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPOutputStream

internal class LanStaticHandler(
    private val assetProvider: (String) -> ByteArray?,
) {
    private class CachedStaticAsset(
        val bytes: ByteArray,
        val gzipBytes: ByteArray?,
        val etag: String,
        val contentType: String,
    )

    private val staticAssetCache = ConcurrentHashMap<String, CachedStaticAsset>()

    fun handle(path: String, rawPath: String, request: HttpRequest): HttpResponse {
        if (containsUnsafePathTokens(rawPath) || containsUnsafePathTokens(path)) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val relative = if (path == "/" || path.isEmpty()) "index.html" else path.removePrefix("/")
        if (relative.isEmpty() || relative.startsWith("/") || relative.contains("//")) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val segments = relative.split("/")
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it.startsWith(".") }) {
            return HttpResponse.text(400, "Bad Request", "非法路径")
        }
        val extension = relative.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.ROOT)
        val contentType = STATIC_CONTENT_TYPES[extension]
            ?: return HttpResponse.text(404, "Not Found", "资源不存在")

        val asset = staticAssetCache[relative] ?: run {
            val rawBytes = assetProvider(relative)
                ?: return HttpResponse.text(404, "Not Found", "资源不存在")
            val etag = computeShortEtag(rawBytes)
            val gzipBytes = if (extension in COMPRESSIBLE_EXTENSIONS && rawBytes.size >= GZIP_MIN_BYTES) {
                compressGzip(rawBytes)?.takeIf { it.size < rawBytes.size }
            } else {
                null
            }
            CachedStaticAsset(
                bytes = rawBytes,
                gzipBytes = gzipBytes,
                etag = etag,
                contentType = contentType,
            ).also { staticAssetCache[relative] = it }
        }

        val commonHeaders = linkedMapOf(
            "Cache-Control" to "no-cache",
            "ETag" to asset.etag,
            "Vary" to "Accept-Encoding",
        )
        if (etagMatches(request.header("if-none-match"), asset.etag)) {
            return HttpResponse.notModified(commonHeaders)
        }

        val acceptsGzip = request.header("accept-encoding")?.lowercase(Locale.ROOT)?.contains("gzip") == true
        val payloadBytes = if (acceptsGzip && asset.gzipBytes != null) {
            commonHeaders["Content-Encoding"] = "gzip"
            asset.gzipBytes
        } else {
            asset.bytes
        }

        return HttpResponse.bytes(
            status = 200,
            reason = "OK",
            bytes = payloadBytes,
            contentType = asset.contentType,
            extraHeaders = commonHeaders,
        )
    }

    private fun computeShortEtag(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(18)
        sb.append('"')
        for (i in 0 until 8) {
            val v = digest[i].toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        sb.append('"')
        return sb.toString()
    }

    private fun compressGzip(raw: ByteArray): ByteArray? = try {
        val out = ByteArrayOutputStream(raw.size / 2)
        GZIPOutputStream(out).use { it.write(raw) }
        out.toByteArray()
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val GZIP_MIN_BYTES = 512
        private val COMPRESSIBLE_EXTENSIONS = setOf("html", "css", "js", "json", "svg")
        val STATIC_CONTENT_TYPES = mapOf(
            "html" to "text/html; charset=utf-8",
            "css" to "text/css; charset=utf-8",
            "js" to "application/javascript; charset=utf-8",
            "json" to "application/json; charset=utf-8",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "ico" to "image/x-icon",
        )

        fun etagMatches(ifNoneMatch: String?, currentEtag: String): Boolean {
            val header = ifNoneMatch?.trim().orEmpty()
            if (header.isEmpty()) return false
            if (header == "*") return true
            val normalizedCurrent = currentEtag.removePrefix("W/").trim()
            return header.split(',').any { candidate ->
                candidate.trim().removePrefix("W/").trim() == normalizedCurrent
            }
        }

        fun containsUnsafePathTokens(path: String): Boolean {
            val lower = path.lowercase(Locale.ROOT)
            return lower.contains("..") ||
                lower.contains('\\') ||
                lower.contains('\u0000') ||
                lower.contains("%2e") ||
                lower.contains("%5c") ||
                lower.contains("%2f") ||
                lower.contains("%00")
        }
    }
}
