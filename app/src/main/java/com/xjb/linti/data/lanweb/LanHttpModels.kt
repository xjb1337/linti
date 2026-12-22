package com.xjb.linti.data.lanweb

import org.json.JSONObject
import java.io.OutputStream
import java.util.Locale

data class HttpRequest(
    val method: String,
    val path: String,
    val rawPath: String,
    val queryParams: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
    val remoteAddress: String = "",
) {
    fun header(name: String): String? = headers[name.lowercase(Locale.ROOT)]

    fun cookie(name: String): String? {
        val cookieHeader = header("cookie") ?: return null
        for (part in cookieHeader.split(';')) {
            val eqIndex = part.indexOf('=')
            if (eqIndex <= 0) continue
            val key = part.substring(0, eqIndex).trim()
            if (key == name) {
                return part.substring(eqIndex + 1).trim()
            }
        }
        return null
    }

    fun bodyText(): String = body.toString(Charsets.UTF_8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HttpRequest) return false
        return method == other.method &&
            path == other.path &&
            rawPath == other.rawPath &&
            queryParams == other.queryParams &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            remoteAddress == other.remoteAddress
    }

    override fun hashCode(): Int {
        var result = method.hashCode()
        result = 31 * result + path.hashCode()
        result = 31 * result + rawPath.hashCode()
        result = 31 * result + queryParams.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        result = 31 * result + remoteAddress.hashCode()
        return result
    }
}

data class HttpResponse(
    val status: Int,
    val reason: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = ByteArray(0),
    val sseStream: (suspend (OutputStream) -> Unit)? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HttpResponse) return false
        return status == other.status &&
            reason == other.reason &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            sseStream === other.sseStream
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + reason.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }

    companion object {
        fun okJson(json: String): HttpResponse = json(200, "OK", json)

        fun json(
            status: Int,
            reason: String,
            json: String,
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpResponse = bytes(
            status = status,
            reason = reason,
            bytes = json.toByteArray(Charsets.UTF_8),
            contentType = "application/json; charset=utf-8",
            extraHeaders = extraHeaders,
        )

        fun text(
            status: Int,
            reason: String,
            text: String,
            contentType: String = "text/plain; charset=utf-8",
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpResponse = bytes(
            status = status,
            reason = reason,
            bytes = text.toByteArray(Charsets.UTF_8),
            contentType = contentType,
            extraHeaders = extraHeaders,
        )

        fun bytes(
            status: Int,
            reason: String,
            bytes: ByteArray,
            contentType: String,
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpResponse {
            val merged = LinkedHashMap<String, String>(extraHeaders.size + 1)
            merged["Content-Type"] = contentType
            merged.putAll(extraHeaders)
            return HttpResponse(
                status = status,
                reason = reason,
                headers = merged,
                body = bytes,
            )
        }

        fun notModified(extraHeaders: Map<String, String> = emptyMap()): HttpResponse =
            HttpResponse(
                status = 304,
                reason = "Not Modified",
                headers = extraHeaders,
                body = ByteArray(0),
            )

        fun sse(
            extraHeaders: Map<String, String> = emptyMap(),
            stream: suspend (OutputStream) -> Unit,
        ): HttpResponse {
            val merged = LinkedHashMap<String, String>(extraHeaders.size + 3)
            merged["Content-Type"] = "text/event-stream; charset=utf-8"
            merged["Cache-Control"] = "no-cache, no-store"
            merged["X-Accel-Buffering"] = "no"
            merged.putAll(extraHeaders)
            return HttpResponse(
                status = 200,
                reason = "OK",
                headers = merged,
                body = ByteArray(0),
                sseStream = stream,
            )
        }

        fun redirect(
            location: String,
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpResponse {
            val merged = LinkedHashMap<String, String>(extraHeaders.size + 1)
            merged["Location"] = location
            merged.putAll(extraHeaders)
            return HttpResponse(
                status = 302,
                reason = "Found",
                headers = merged,
                body = ByteArray(0),
            )
        }

        fun error(
            status: Int,
            reason: String,
            code: String,
            message: String,
            extraHeaders: Map<String, String> = emptyMap(),
        ): HttpResponse {
            val payload = JSONObject()
                .put("error", message)
                .put("code", code)
                .toString()
            return json(status, reason, payload, extraHeaders)
        }
    }
}

fun interface LanHttpHandler {
    suspend fun handle(request: HttpRequest): HttpResponse
}

data class LanAddressOption(
    val interfaceName: String,
    val ip: String,
    val label: String,
    val priority: Int,
)

data class LanClientSession(
    val token: String,
    val deviceLabel: String,
    val createdAt: Long,
    val lastSeenAt: Long,
    // Public pairing identifier for offline drafts. Never used as an authentication token.
    val sessionScope: String = java.util.UUID.randomUUID().toString(),
)

sealed interface PinVerifyResult {
    data class Success(val session: LanClientSession) : PinVerifyResult
    data class Invalid(val remainingAttempts: Int) : PinVerifyResult
    data class Locked(val retryAfterSeconds: Long) : PinVerifyResult
}
