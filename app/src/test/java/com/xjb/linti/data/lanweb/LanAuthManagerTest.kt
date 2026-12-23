package com.xjb.linti.data.lanweb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanAuthManagerTest {

    @Test
    fun initialCredentialsHaveExpectedFormat() {
        val manager = LanAuthManager(nowProvider = { 1_000L })
        assertTrue(manager.currentPin.matches(Regex("\\d{6}")))
        assertTrue(manager.currentQrToken.matches(Regex("[0-9a-f]{32}")))
    }

    @Test
    fun verifyPinSuccessCreatesSessionAndRefreshesLastSeen() {
        var now = 10_000L
        val manager = LanAuthManager(nowProvider = { now })
        val pin = manager.currentPin

        val result = manager.verifyPin(
            pin = "  $pin  ",
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0.0.0 Safari/537.36",
            now = now,
        )
        assertTrue(result is PinVerifyResult.Success)
        val session = (result as PinVerifyResult.Success).session
        assertTrue(session.token.matches(Regex("[0-9a-f]{64}")))
        assertEquals("Chrome (Windows)", session.deviceLabel)
        assertEquals(now, session.createdAt)
        assertEquals(now, session.lastSeenAt)

        now = 25_000L
        val refreshed = manager.authenticate(session.token, now = now)
        assertNotNull(refreshed)
        assertEquals(25_000L, refreshed?.lastSeenAt)
        assertEquals(1, manager.activeSessions(now).size)
    }

    @Test
    fun verifyPinLocksAfterFiveFailedAttemptsAndUnlocksAfterDuration() {
        var now = 1_000L
        val manager = LanAuthManager(nowProvider = { now })
        val validPin = manager.currentPin
        val wrongPin = if (validPin == "000000") "999999" else "000000"

        for (expectedRemaining in listOf(4, 3, 2, 1)) {
            val res = manager.verifyPin(wrongPin, null, now)
            assertEquals(PinVerifyResult.Invalid(expectedRemaining), res)
        }

        val fifth = manager.verifyPin(wrongPin, null, now)
        assertEquals(PinVerifyResult.Locked(60L), fifth)

        // Even correct PIN is rejected while locked
        now += 15_500L
        val duringLock = manager.verifyPin(validPin, null, now)
        assertEquals(PinVerifyResult.Locked(45L), duringLock)

        // Unlocks once LOCK_DURATION_MS has elapsed
        now = 1_000L + LanAuthManager.LOCK_DURATION_MS
        val afterUnlock = manager.verifyPin(validPin, null, now)
        assertTrue(afterUnlock is PinVerifyResult.Success)
    }

    @Test
    fun redeemQrTokenSupportsMultipleDevicesAndRejectsInvalid() {
        val manager = LanAuthManager(nowProvider = { 5_000L })
        val token = manager.currentQrToken

        assertNull(manager.redeemQrToken("", null))
        assertNull(manager.redeemQrToken("deadbeef", null))

        val s1 = manager.redeemQrToken(token, "Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) Version/17.0 Safari/604.1")
        val s2 = manager.redeemQrToken(token, "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Edg/130.0.0.0")
        assertNotNull(s1)
        assertNotNull(s2)
        assertEquals("iPad Safari", s1?.deviceLabel)
        assertEquals("Edge (macOS)", s2?.deviceLabel)
        assertEquals(2, manager.activeSessions().size)
    }

    @Test
    fun rotateCredentialsClearsSessionsAndResetsLock() {
        var now = 1_000L
        val manager = LanAuthManager(nowProvider = { now })
        val oldPin = manager.currentPin
        val oldToken = manager.currentQrToken
        val session = manager.redeemQrToken(oldToken, null, now)!!

        val wrongPin = if (oldPin == "123456") "654321" else "123456"
        repeat(LanAuthManager.MAX_FAILED_ATTEMPTS) {
            manager.verifyPin(wrongPin, null, now)
        }
        assertTrue(manager.verifyPin(oldPin, null, now) is PinVerifyResult.Locked)

        now = 2_000L
        manager.rotateCredentials(now)
        assertEquals(2_000L, manager.lastRotatedAt)
        assertNull(manager.authenticate(session.token, now))
        assertTrue(manager.activeSessions(now).isEmpty())

        val newPinResult = manager.verifyPin(manager.currentPin, null, now)
        assertTrue(newPinResult is PinVerifyResult.Success)
    }

    @Test
    fun expiredSessionsArePrunedAndRevokeClearAllWork() {
        var now = 1_000L
        val manager = LanAuthManager(nowProvider = { now })
        val s1 = manager.redeemQrToken(manager.currentQrToken, null, now)!!
        val s2 = manager.redeemQrToken(manager.currentQrToken, null, now)!!

        manager.revokeSession(s1.token)
        assertNull(manager.authenticate(s1.token, now))
        assertNotNull(manager.authenticate(s2.token, now))

        now += LanAuthManager.SESSION_MAX_AGE_SECONDS * 1000L + 1L
        assertNull(manager.authenticate(s2.token, now))
        assertTrue(manager.activeSessions(now).isEmpty())

        manager.rotateCredentials(now)
        val s3 = manager.redeemQrToken(manager.currentQrToken, null, now)!!
        manager.clearAll()
        assertNull(manager.authenticate(s3.token, now))
    }

    @Test
    fun qrTokenExpiresAfterTtl() {
        var now = 10_000L
        val manager = LanAuthManager(nowProvider = { now })
        val token = manager.currentQrToken

        assertFalse(manager.isQrTokenExpired(now))
        assertNotNull(manager.redeemQrToken(token, "iPad", now + LanAuthManager.QR_TOKEN_TTL_MS))

        now += LanAuthManager.QR_TOKEN_TTL_MS + 1L
        assertTrue(manager.isQrTokenExpired(now))
        assertNull(manager.redeemQrToken(token, "iPad", now))
    }

    @Test
    fun verifyPinLocksPerClientIpWithoutBlockingOtherClients() {
        val now = 1_000L
        val manager = LanAuthManager(nowProvider = { now })
        val validPin = manager.currentPin
        val wrongPin = if (validPin == "000000") "999999" else "000000"

        repeat(LanAuthManager.MAX_FAILED_ATTEMPTS - 1) {
            assertTrue(manager.verifyPin(wrongPin, null, now, clientKey = "192.168.1.10") is PinVerifyResult.Invalid)
        }
        assertTrue(manager.verifyPin(wrongPin, null, now, clientKey = "192.168.1.10") is PinVerifyResult.Locked)

        // Different LAN client can still authenticate immediately.
        assertTrue(manager.verifyPin(validPin, null, now, clientKey = "192.168.1.20") is PinVerifyResult.Success)

        // Distributed failures across distinct IPs must NOT lock out the owner's device.
        for (i in 1..25) {
            val res = manager.verifyPin(wrongPin, null, now, clientKey = "10.0.0.$i")
            assertTrue(res is PinVerifyResult.Invalid)
        }
        assertTrue(manager.verifyPin(validPin, null, now, clientKey = "192.168.1.99") is PinVerifyResult.Success)
    }

    @Test
    fun createSessionCapsActiveSessionsAndEvictsOldest() {
        var now = 1_000L
        val manager = LanAuthManager(nowProvider = { now })
        val token = manager.currentQrToken
        val created = (1..(LanAuthManager.MAX_ACTIVE_SESSIONS + 2)).map {
            now += 100L
            manager.redeemQrToken(token, "iPad", now)!!
        }

        assertEquals(LanAuthManager.MAX_ACTIVE_SESSIONS, manager.activeSessions(now).size)
        assertNull(manager.authenticate(created[0].token, now))
        assertNull(manager.authenticate(created[1].token, now))
        assertNotNull(manager.authenticate(created[2].token, now))
        assertNotNull(manager.authenticate(created.last().token, now))
    }

    @Test
    fun cookieHeaderFormatsAreCorrect() {
        val manager = LanAuthManager()
        assertEquals(
            "linti_sid=abc123; HttpOnly; SameSite=Lax; Path=/; Max-Age=86400",
            manager.sessionCookieHeader("abc123"),
        )
        assertEquals(
            "linti_sid=; HttpOnly; SameSite=Lax; Path=/; Max-Age=0",
            manager.clearSessionCookieHeader(),
        )
    }

    @Test
    fun isSameOriginValidatesOriginAndRefererAgainstHost() {
        val manager = LanAuthManager()
        fun req(
            host: String?,
            origin: String? = null,
            referer: String? = null,
            clientHeader: String? = null,
        ): HttpRequest {
            val headers = buildMap {
                if (host != null) put("host", host)
                if (origin != null) put("origin", origin)
                if (referer != null) put("referer", referer)
                if (clientHeader != null) put(LanAuthManager.CLIENT_HEADER_NAME, clientHeader)
            }
            return HttpRequest("POST", "/api/auth/pair", "/api/auth/pair", emptyMap(), headers, ByteArray(0))
        }

        assertFalse(manager.isSameOrigin(req(host = "192.168.1.5:8088")))
        assertTrue(manager.isSameOrigin(req(host = "192.168.1.5:8088", clientHeader = LanAuthManager.CLIENT_HEADER_VALUE)))
        assertTrue(manager.isSameOrigin(req(host = "192.168.1.5:8088", origin = "http://192.168.1.5:8088")))
        assertTrue(manager.isSameOrigin(req(host = "192.168.1.5:8088", referer = "http://192.168.1.5:8088/")))
        assertTrue(manager.isSameOrigin(req(host = "192.168.1.5", origin = "http://192.168.1.5:80")))
        assertFalse(manager.isSameOrigin(req(host = "192.168.1.5:8088", origin = "http://evil.example")))
        assertFalse(manager.isSameOrigin(req(host = "192.168.1.5:8088", referer = "http://evil.example/page")))
        assertFalse(manager.isSameOrigin(req(host = "192.168.1.5:8088", origin = "null")))
        assertFalse(manager.isSameOrigin(req(host = null, origin = "http://192.168.1.5:8088")))
    }

    @Test
    fun isAllowedHostAllowsLanAndBlocksDnsRebindingDomains() {
        val manager = LanAuthManager()
        fun req(host: String?): HttpRequest {
            val headers = if (host != null) mapOf("host" to host) else emptyMap()
            return HttpRequest("GET", "/api/summary", "/api/summary", emptyMap(), headers, ByteArray(0))
        }

        assertTrue(manager.isAllowedHost(req("127.0.0.1:8088")))
        assertTrue(manager.isAllowedHost(req("localhost:8088")))
        assertTrue(manager.isAllowedHost(req("[::1]:8088")))
        assertTrue(manager.isAllowedHost(req("[fe80::1]:8088")))
        assertTrue(manager.isAllowedHost(req("[fd12:3456::1]:8088")))
        assertTrue(manager.isAllowedHost(req("[fc00::1]:8088")))
        assertTrue(manager.isAllowedHost(req("192.168.1.5:8088")))
        assertTrue(manager.isAllowedHost(req("10.0.0.8:8088")))
        assertTrue(manager.isAllowedHost(req("172.16.0.5:8088")))
        assertTrue(manager.isAllowedHost(req("100.64.0.1:8088")))
        assertTrue(manager.isAllowedHost(req("linti.local:8088"), allowedHosts = setOf("linti.local")))
        assertFalse(manager.isAllowedHost(req("[fe80:::1]:8088")))
        assertFalse(manager.isAllowedHost(req("[fe80::1::2]:8088")))
        assertFalse(manager.isAllowedHost(req("[fc99999::1]:8088")))
        assertFalse(manager.isAllowedHost(req("[fc::1]:8088")))
        assertFalse(manager.isAllowedHost(req("[2001:db8::1]:8088")))
        assertFalse(manager.isAllowedHost(req("evil.example:8088")))
        assertFalse(manager.isAllowedHost(req("attacker.com")))
        assertFalse(manager.isAllowedHost(req(null)))
        assertFalse(manager.isAllowedHost(req("192.168.1.5:notaport")))
    }

    @Test
    fun describeUserAgentCoversCommonDevices() {
        val manager = LanAuthManager()
        assertEquals("未知设备", manager.describeUserAgent(null))
        assertEquals("未知设备", manager.describeUserAgent("   "))
        assertEquals("iPad Safari", manager.describeUserAgent("Mozilla/5.0 (iPad; CPU OS 17_0) Safari/604.1"))
        assertEquals("iPhone Safari", manager.describeUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0) Safari/604.1"))
        assertEquals("Chrome (Windows)", manager.describeUserAgent("Mozilla/5.0 (Windows NT 10.0) Chrome/128.0 Safari/537.36"))
        assertEquals("Edge (macOS)", manager.describeUserAgent("Mozilla/5.0 (Macintosh; Intel Mac OS X) Chrome/128.0 Edg/128.0"))
        assertEquals("Firefox (Linux)", manager.describeUserAgent("Mozilla/5.0 (X11; Linux x86_64) Firefox/129.0"))
    }
}
