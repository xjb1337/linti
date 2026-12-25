package com.xjb.linti.data.lanweb

import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

class LanAuthManager(
    private val nowProvider: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private class AttemptBucket(
        var failedAttempts: Int = 0,
        var lockedUntilMs: Long = 0L,
        var lastAttemptAt: Long = 0L,
    )

    private val lock = Any()
    private var pin: String = generatePin()
    private var qrToken: String = generateHexToken(16)
    private var qrIssuedAt: Long = nowProvider()
    private val ipAttempts = LinkedHashMap<String, AttemptBucket>()
    var lastRotatedAt: Long = nowProvider()
        private set
    private val sessions = LinkedHashMap<String, LanClientSession>()

    val currentPin: String
        get() = synchronized(lock) { pin }

    val currentQrToken: String
        get() = synchronized(lock) { qrToken }

    fun isQrTokenExpired(now: Long = nowProvider()): Boolean =
        synchronized(lock) { now - qrIssuedAt > QR_TOKEN_TTL_MS }

    fun rotateCredentials(now: Long = nowProvider()) {
        synchronized(lock) {
            pin = generatePin()
            qrToken = generateHexToken(16)
            qrIssuedAt = now
            ipAttempts.clear()
            lastRotatedAt = now
            sessions.clear()
        }
    }

    fun verifyPin(
        pin: String,
        userAgent: String?,
        now: Long = nowProvider(),
        clientKey: String = GLOBAL_CLIENT_KEY,
    ): PinVerifyResult {
        synchronized(lock) {
            pruneExpiredLocked(now)
            pruneAttemptBucketsLocked(now)

            val normalizedClient = clientKey.trim().ifEmpty { GLOBAL_CLIENT_KEY }
            val bucket = ipAttempts.getOrPut(normalizedClient) { AttemptBucket() }
            if (ipAttempts.size > MAX_TRACKED_CLIENT_BUCKETS) {
                val oldestKey = ipAttempts.keys.firstOrNull { it != normalizedClient }
                if (oldestKey != null) ipAttempts.remove(oldestKey)
            }

            if (bucket.lockedUntilMs > now) {
                val retryAfterSeconds = ((bucket.lockedUntilMs - now + 999L) / 1000L).coerceAtLeast(1L)
                return PinVerifyResult.Locked(retryAfterSeconds)
            }
            if (bucket.lockedUntilMs != 0L) {
                bucket.lockedUntilMs = 0L
                bucket.failedAttempts = 0
            }

            val candidate = pin.trim()
            if (constantTimeEquals(candidate, this.pin)) {
                bucket.failedAttempts = 0
                bucket.lockedUntilMs = 0L
                bucket.lastAttemptAt = now
                ipAttempts.remove(normalizedClient)
                val session = createSessionLocked(userAgent, now)
                return PinVerifyResult.Success(session)
            }

            bucket.failedAttempts += 1
            bucket.lastAttemptAt = now

            if (bucket.failedAttempts >= MAX_FAILED_ATTEMPTS) {
                bucket.lockedUntilMs = now + LOCK_DURATION_MS
                bucket.failedAttempts = 0
                val retryAfterSeconds = (LOCK_DURATION_MS / 1000L).coerceAtLeast(1L)
                return PinVerifyResult.Locked(retryAfterSeconds)
            }
            return PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS - bucket.failedAttempts)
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
            if (now - qrIssuedAt > QR_TOKEN_TTL_MS || now < qrIssuedAt - QR_CLOCK_SKEW_MS) {
                return null
            }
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

    /**
     * Read-only session validity check for passive SSE streams.
     * Deliberately does not update lastSeenAt.
     */
    fun isSessionValid(
        sessionToken: String?,
        now: Long = nowProvider(),
    ): Boolean {
        if (sessionToken.isNullOrBlank()) return false
        synchronized(lock) {
            pruneExpiredLocked(now)
            return sessions.containsKey(sessionToken)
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
            return request.header(CLIENT_HEADER_NAME)?.trim() == CLIENT_HEADER_VALUE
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

    /**
     * Validates the HTTP Host header against loopback, local interface IPs, and
     * private/link-local numeric IP literals to block DNS rebinding attacks.
     */
    fun isAllowedHost(request: HttpRequest, allowedHosts: Set<String> = emptySet()): Boolean {
        val rawHost = request.header("host")?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (rawHost.isEmpty()) return false
        val hostname = extractHostname(rawHost) ?: return false
        if (hostname == "localhost" || hostname == "127.0.0.1" || hostname == "::1") return true
        if (allowedHosts.any { it.lowercase(Locale.ROOT) == hostname }) return true
        return isAllowedLanIpLiteral(hostname)
    }

    private fun extractHostname(rawHost: String): String? {
        if (rawHost.startsWith("[")) {
            val closeBracket = rawHost.indexOf(']')
            if (closeBracket <= 1) return null
            val tail = rawHost.substring(closeBracket + 1)
            if (tail.isNotEmpty() && (!tail.startsWith(":") || tail.substring(1).toIntOrNull() == null)) {
                return null
            }
            return rawHost.substring(1, closeBracket).substringBefore('%')
        }
        val colonIdx = rawHost.indexOf(':')
        if (colonIdx >= 0) {
            // Multiple colons without brackets is invalid HTTP Host syntax.
            if (rawHost.indexOf(':', colonIdx + 1) >= 0) return null
            val portPart = rawHost.substring(colonIdx + 1)
            if (portPart.isEmpty() || portPart.toIntOrNull() == null) return null
            return rawHost.substring(0, colonIdx).takeIf { it.isNotEmpty() }
        }
        return rawHost
    }

    private fun isAllowedLanIpLiteral(hostname: String): Boolean {
        val ipv4Parts = hostname.split('.')
        if (ipv4Parts.size == 4) {
            val octets = ipv4Parts.map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            val a = octets[0]
            val b = octets[1]
            return when {
                a == 127 -> true
                a == 10 -> true
                a == 192 && b == 168 -> true
                a == 172 && b in 16..31 -> true
                a == 100 && b in 64..127 -> true // Tailscale / CGNAT LAN
                a == 169 && b == 254 -> true // Link-local
                else -> false
            }
        }
        // Strict IPv6 literal check for loopback / ULA (fc00::/7) / link-local (fe80::/10)
        if (':' in hostname) {
            return isAllowedLanIpv6Literal(hostname)
        }
        return false
    }

    private fun isAllowedLanIpv6Literal(hostname: String): Boolean {
        if (!isValidIpv6Literal(hostname)) return false
        if (hostname == "::1" || hostname == "0:0:0:0:0:0:0:1") return true
        val firstGroup = hostname.substringBefore(':').ifEmpty { return false }
        if ('.' in firstGroup) return false
        val firstHextet = firstGroup.toIntOrNull(16) ?: return false
        return firstHextet in 0xfc00..0xfdff || firstHextet in 0xfe80..0xfebf
    }

    private fun isValidIpv6Literal(hostname: String): Boolean {
        if (!hostname.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) return false
        if (hostname.contains(":::")) return false
        val doubleColonSplit = hostname.split("::")
        if (doubleColonSplit.size > 2) return false
        val hasCompression = doubleColonSplit.size == 2
        val leftGroups = if (doubleColonSplit[0].isEmpty()) emptyList() else doubleColonSplit[0].split(':')
        val rightGroups = if (hasCompression && doubleColonSplit[1].isNotEmpty()) doubleColonSplit[1].split(':') else emptyList()
        val allGroups = leftGroups + rightGroups
        var hextetCount = 0
        for ((idx, group) in allGroups.withIndex()) {
            if (group.isEmpty()) return false
            if ('.' in group) {
                if (idx != allGroups.lastIndex) return false
                val octets = group.split('.')
                if (octets.size != 4 || octets.any { it.isEmpty() || it.length > 3 || it.toIntOrNull() !in 0..255 }) {
                    return false
                }
                hextetCount += 2
            } else {
                if (group.length > 4) return false
                hextetCount += 1
            }
        }
        return if (hasCompression) hextetCount < 8 else hextetCount == 8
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
        while (sessions.size >= MAX_ACTIVE_SESSIONS) {
            val oldestToken = sessions.entries.minByOrNull { it.value.lastSeenAt }?.key ?: break
            sessions.remove(oldestToken)
        }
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

    private fun pruneAttemptBucketsLocked(now: Long) {
        val iterator = ipAttempts.entries.iterator()
        while (iterator.hasNext()) {
            val bucket = iterator.next().value
            val lockExpired = bucket.lockedUntilMs in 1..now
            val staleIdle = bucket.lockedUntilMs == 0L && now - bucket.lastAttemptAt > ATTEMPT_BUCKET_TTL_MS
            if (lockExpired || staleIdle) {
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
        const val CLIENT_HEADER_NAME = "x-linti-client"
        const val CLIENT_HEADER_VALUE = "1"
        const val GLOBAL_CLIENT_KEY = "__global__"
        const val SESSION_MAX_AGE_SECONDS = 86400
        const val MAX_ACTIVE_SESSIONS = 32
        const val MAX_FAILED_ATTEMPTS = 5
        const val LOCK_DURATION_MS = 60_000L
        const val QR_TOKEN_TTL_MS = 3L * 60L * 1000L

        private const val QR_CLOCK_SKEW_MS = 5_000L
        private const val ATTEMPT_BUCKET_TTL_MS = 10L * 60L * 1000L
        private const val MAX_TRACKED_CLIENT_BUCKETS = 64
        private const val SESSION_MAX_AGE_MS = SESSION_MAX_AGE_SECONDS * 1000L
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
    }
}
