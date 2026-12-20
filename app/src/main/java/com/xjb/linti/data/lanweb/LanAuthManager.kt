package com.xjb.linti.data.lanweb

import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

class LanAuthManager(
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val lock = Any()
    private var pin: String = generatePin()
    private var qrToken: String = generateHexToken(16)
    private var failedAttempts: Int = 0
    private var lockedUntilMs: Long = 0L
    var lastRotatedAt: Long = nowProvider()
        private set
    private val sessions = LinkedHashMap<String, LanClientSession>()

    val currentPin: String
        get() = synchronized(lock) { pin }

    val currentQrToken: String
        get() = synchronized(lock) { qrToken }

    fun rotateCredentials(now: Long = nowProvider()) {
        synchronized(lock) {
            pin = generatePin()
            qrToken = generateHexToken(16)
            failedAttempts = 0
            lockedUntilMs = 0L
            lastRotatedAt = now
            sessions.clear()
        }
    }

    fun verifyPin(
        pin: String,
        userAgent: String?,
        now: Long = nowProvider(),
    ): PinVerifyResult {
        synchronized(lock) {
            pruneExpiredLocked(now)
            if (lockedUntilMs > now) {
                val retryAfterSeconds = ((lockedUntilMs - now + 999L) / 1000L).coerceAtLeast(1L)
                return PinVerifyResult.Locked(retryAfterSeconds)
            }
            if (lockedUntilMs != 0L) {
                lockedUntilMs = 0L
                failedAttempts = 0
            }

            val candidate = pin.trim()
            if (constantTimeEquals(candidate, this.pin)) {
                failedAttempts = 0
                lockedUntilMs = 0L
                val session = createSessionLocked(userAgent, now)
                return PinVerifyResult.Success(session)
            }

            failedAttempts += 1
            if (failedAttempts >= MAX_FAILED_ATTEMPTS) {
                lockedUntilMs = now + LOCK_DURATION_MS
                failedAttempts = 0
                val retryAfterSeconds = (LOCK_DURATION_MS / 1000L).coerceAtLeast(1L)
                return PinVerifyResult.Locked(retryAfterSeconds)
            }
            return PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS - failedAttempts)
        }
    }

    fun redeemQrToken(
        token: String,
        userAgent: String?,
        now: Long = nowProvider(),
    ): LanClientSession? {
        val candidate = token.trim()
        if (candidate.isEmpty()) return null
        synchronized(lock) {
            pruneExpiredLocked(now)
            if (!constantTimeEquals(candidate, qrToken)) {
                return null
            }
            return createSessionLocked(userAgent, now)
        }
    }

    fun authenticate(
        sessionToken: String?,
        now: Long = nowProvider(),
    ): LanClientSession? {
        if (sessionToken.isNullOrBlank()) return null
        synchronized(lock) {
            pruneExpiredLocked(now)
            val existing = sessions[sessionToken] ?: return null
            val updated = existing.copy(lastSeenAt = now)
            sessions[sessionToken] = updated
            return updated
        }
    }

    fun revokeSession(token: String?) {
        if (token.isNullOrBlank()) return
        synchronized(lock) {
            sessions.remove(token)
        }
    }

    fun activeSessions(now: Long = nowProvider()): List<LanClientSession> {
        synchronized(lock) {
            pruneExpiredLocked(now)
            return sessions.values.sortedByDescending { it.lastSeenAt }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            sessions.clear()
        }
    }

    fun sessionCookieHeader(token: String): String =
        "$COOKIE_NAME=$token; HttpOnly; SameSite=Lax; Path=/; Max-Age=$SESSION_MAX_AGE_SECONDS"

    fun clearSessionCookieHeader(): String =
        "$COOKIE_NAME=; HttpOnly; SameSite=Lax; Path=/; Max-Age=0"

    fun isSameOrigin(request: HttpRequest): Boolean {
        val origin = request.header("origin")?.trim().orEmpty()
        val referer = request.header("referer")?.trim().orEmpty()
        if (origin.isEmpty() && referer.isEmpty()) {
            return true
        }
        val host = request.header("host")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) {
            return false
        }
        if (origin.isNotEmpty() && !urlMatchesHost(origin, host)) {
            return false
        }
        if (referer.isNotEmpty() && !urlMatchesHost(referer, host)) {
            return false
        }
        return true
    }

    fun describeUserAgent(userAgent: String?): String {
        val ua = userAgent?.trim().orEmpty()
        if (ua.isEmpty()) return "未知设备"
        val lower = ua.lowercase(Locale.ROOT)

        val browser = when {
            "edg/" in lower || "edga/" in lower || "edgios/" in lower -> "Edge"
            "opr/" in lower || "opera" in lower -> "Opera"
            "firefox/" in lower || "fxios/" in lower -> "Firefox"
            "micromessenger" in lower -> "微信"
            "chrome/" in lower || "crios/" in lower -> "Chrome"
            "safari/" in lower -> "Safari"
            else -> null
        }

        val os = when {
            "ipad" in lower -> "iPad"
            "iphone" in lower -> "iPhone"
            "android" in lower -> "Android"
            "windows" in lower -> "Windows"
            "macintosh" in lower || "mac os x" in lower -> "macOS"
            "cros" in lower -> "ChromeOS"
            "linux" in lower -> "Linux"
            else -> null
        }

        return when {
            (os == "iPad" || os == "iPhone") && browser == "Safari" -> "$os Safari"
            browser != null && os != null -> "$browser ($os)"
            browser != null -> browser
            os != null -> os
            else -> "浏览器设备"
        }
    }

    private fun createSessionLocked(userAgent: String?, now: Long): LanClientSession {
        val session = LanClientSession(
            token = generateHexToken(32),
            deviceLabel = describeUserAgent(userAgent),
            createdAt = now,
            lastSeenAt = now,
        )
        sessions[session.token] = session
        return session
    }

    private fun pruneExpiredLocked(now: Long) {
        val iterator = sessions.entries.iterator()
        while (iterator.hasNext()) {
            val session = iterator.next().value
            if (now - session.createdAt > SESSION_MAX_AGE_MS ||
                now - session.lastSeenAt > SESSION_MAX_AGE_MS
            ) {
                iterator.remove()
            }
        }
    }

    private fun generatePin(): String {
        val value = random.nextInt(1_000_000)
        return value.toString().padStart(6, '0')
    }

    private fun generateHexToken(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        val out = CharArray(byteCount * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8),
            b.toByteArray(Charsets.UTF_8),
        )

    private fun urlMatchesHost(urlValue: String, expectedHost: String): Boolean {
        val uri = try {
            URI(urlValue)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val rawAuthority = uri.rawAuthority?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return false
        if (rawAuthority == expectedHost) return true

        val uriHost = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return false
        val defaultPort = if (scheme == "https") 443 else 80
        val effectivePort = if (uri.port != -1) uri.port else defaultPort
        val formattedHost = if (':' in uriHost && !uriHost.startsWith("[")) "[$uriHost]" else uriHost
        if ("$formattedHost:$effectivePort" == expectedHost) return true
        if (effectivePort == defaultPort && formattedHost == expectedHost) return true
        return false
    }

    companion object {
        const val COOKIE_NAME = "linti_sid"
        const val SESSION_MAX_AGE_SECONDS = 86400
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCK_DURATION_MS = 60_000L

        private const val SESSION_MAX_AGE_MS = SESSION_MAX_AGE_SECONDS * 1000L
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
