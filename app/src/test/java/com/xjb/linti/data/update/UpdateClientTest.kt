package com.xjb.linti.data.update

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class UpdateClientTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var client: okhttp3.OkHttpClient

    @Before
    fun setup() {
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .build()
        val serverCerts = HandshakeCertificates.Builder()
            .heldCertificate(cert)
            .build()
        val clientCerts = HandshakeCertificates.Builder()
            .addTrustedCertificate(cert.certificate)
            .build()
        server = MockWebServer()
        server.useHttps(serverCerts.sslSocketFactory(), false)
        server.start()
        client = okhttp3.OkHttpClient.Builder()
            .sslSocketFactory(clientCerts.sslSocketFactory(), clientCerts.trustManager)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun parseAllowedCertSha256NormalizesValidAndRejectsInvalidEntries() {
        val valid = "a".repeat(64)
        val colonFormatted = valid.uppercase().chunked(2).joinToString(":")
        assertEquals(setOf(valid), UpdateClient.parseAllowedCertSha256(" $colonFormatted , "))
        assertTrue(UpdateClient.parseAllowedCertSha256("").isEmpty())
        assertTrue(UpdateClient.parseAllowedCertSha256("   ").isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            UpdateClient.parseAllowedCertSha256("invalid-hex")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateClient.parseAllowedCertSha256(" $colonFormatted , invalid-hex , ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateClient.parseAllowedCertSha256(" , , ")
        }
    }

    @Test
    fun downloadRejectsUntrustedSignerAndAcceptsTrustedSigner() = runBlocking {
        val payload = "fake-apk-payload".toByteArray()
        val apkSha256 = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val trustedCert = "b".repeat(64)
        val untrustedCert = "c".repeat(64)

        val release = UpdateRelease(
            version = SemanticVersion(2, 0, 0),
            notes = "test",
            apkUrl = server.url("/linti-2.0.0.apk").toString(),
            checksumUrl = server.url("/linti-2.0.0.apk.sha256").toString(),
            releaseUrl = server.url("/release").toString(),
            apkSize = payload.size.toLong(),
        )

        // 1. Untrusted signer must throw CHECKSUM and leave no target APK behind
        server.enqueue(MockResponse().setBody("$apkSha256  linti-2.0.0.apk\n"))
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        val rejectCacheDir = tempFolder.newFolder("cache-reject")
        val rejectClient = UpdateClient(
            cacheDirectory = rejectCacheDir,
            httpClient = client,
            allowedCertSha256 = setOf(trustedCert),
            apkSignerSha256Provider = { setOf(untrustedCert) },
        )
        val error = assertThrows(UpdateException::class.java) {
            runBlocking { rejectClient.download(release) { _, _ -> } }
        }
        assertEquals(UpdateFailure.CHECKSUM, error.failure)
        assertTrue(!File(rejectCacheDir, "updates/linti-2.0.0.apk").exists())
        assertTrue(!File(rejectCacheDir, "updates/linti-2.0.0.apk.part").exists())

        // 2. Trusted signer succeeds
        server.enqueue(MockResponse().setBody("$apkSha256  linti-2.0.0.apk\n"))
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        val acceptClient = UpdateClient(
            cacheDirectory = tempFolder.newFolder("cache-accept"),
            httpClient = client,
            allowedCertSha256 = setOf(trustedCert),
            apkSignerSha256Provider = { setOf(trustedCert.uppercase()) },
        )
        val downloaded = acceptClient.download(release) { _, _ -> }
        assertTrue(downloaded.exists())
        assertEquals(payload.size.toLong(), downloaded.length())
    }
}
