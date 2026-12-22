package com.xjb.linti.data.ocr

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeepSeekOcrClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: DeepSeekOcrClient
    private lateinit var uploadFile: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = DeepSeekOcrClient(
            apiKey = "test-key",
            endpoint = server.url("/v1/tools/ocr").toString(),
        )
        uploadFile = File.createTempFile("ocr_test_", ".pdf")
        uploadFile.writeText("%PDF-1.4 synthetic test payload")
    }

    @After
    fun tearDown() {
        server.shutdown()
        uploadFile.delete()
    }

    private fun successJson(
        pages: List<Triple<Int, String, String>>,
        pageCount: Int = pages.size,
        purpose: String = "text_recognition",
    ): String {
        val pagesArray = JSONArray()
        pages.forEach { (index, text, finishReason) ->
            pagesArray.put(
                JSONObject()
                    .put("index", index)
                    .put("text", text)
                    .put("finish_reason", finishReason),
            )
        }
        return JSONObject()
            .put("id", "ocr-test")
            .put("object", "ocr.result")
            .put("created", 1762790000)
            .put("purpose", purpose)
            .put("page_count", pageCount)
            .put("pages", pagesArray)
            .put("usage", JSONObject().put("input_tokens", 10).put("output_tokens", 20).put("total_tokens", 30))
            .toString()
    }

    private fun enqueueSuccess(body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(body),
        )
    }

    private fun recognize(
        knownPageCount: Int? = 1,
        fileName: String = "scan.pdf",
        file: File = uploadFile,
    ): OcrSuccess = runBlocking {
        client.recognizeFile(
            file = file,
            fileName = fileName,
            knownPageCount = knownPageCount,
        )
    }

    @Test
    fun `multipart carries purpose and named file only, with bearer auth and no model`() {
        enqueueSuccess(successJson(listOf(Triple(0, "第 1 页文字", "stop"))))
        recognize()

        val recorded = server.takeRequest()
        assertEquals("/v1/tools/ocr", recorded.path)
        assertEquals("POST", recorded.method)
        assertEquals("Bearer test-key", recorded.getHeader("Authorization"))
        assertTrue(
            "Content-Type 必须是 multipart/form-data",
            recorded.getHeader("Content-Type").orEmpty().startsWith("multipart/form-data"),
        )
        val body = recorded.body.readUtf8()
        assertTrue(body.contains("name=\"purpose\""))
        assertTrue(body.contains("text_recognition"))
        assertTrue(body.contains("name=\"file\""))
        assertTrue(body.contains("filename=\"scan.pdf\""))
        assertTrue(body.contains("%PDF-1.4 synthetic test payload"))
        // 只允许两个字段：不发 model、不走 /files 或 chat
        assertTrue(body.contains("name=\"purpose\"") && body.contains("name=\"file\""))
        assertTrue("不得包含 model 字段", !body.contains("name=\"model\"") && !body.contains("\"model\""))
        assertEquals(1, body.countOccurrences("name=\"purpose\""))
        assertEquals(1, body.countOccurrences("name=\"file\""))
    }

    @Test
    fun `image upload keeps filename and mime type`() {
        val image = File.createTempFile("ocr_test_", ".jpg")
        image.writeBytes(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64) { it.toByte() },
        )
        try {
            enqueueSuccess(successJson(listOf(Triple(0, "图片文字", "stop"))))
            recognize(knownPageCount = 1, fileName = "photo.jpg", file = image)

            val raw = server.takeRequest().body.readByteString()
            val body = raw.utf8()
            assertTrue(body.contains("filename=\"photo.jpg\""))
            assertTrue(body.contains("Content-Type: image/jpeg"))
            assertTrue(raw.indexOf(okio.ByteString.of(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) >= 0)
        } finally {
            image.delete()
        }
    }

    @Test
    fun `keepalive newlines before json body are ignored`() {
        enqueueSuccess("\n\n\n" + successJson(listOf(Triple(0, "第 1 页文字", "stop"))))
        val result = recognize()
        assertEquals(1, result.pageCount)
        assertEquals("第 1 页文字", result.pages.single().text)
        assertEquals("text_recognition", result.purpose)
    }

    @Test
    fun `happy path with multiple pages`() {
        enqueueSuccess(
            successJson(
                listOf(
                    Triple(0, "第 1 页", "stop"),
                    Triple(1, "第 2 页", "stop"),
                ),
            ),
        )
        val result = recognize(knownPageCount = 2)
        assertEquals(2, result.pageCount)
        assertEquals(listOf(0, 1), result.pages.map { it.index })
        assertEquals(listOf("第 1 页", "第 2 页"), result.pages.map { it.text })
    }

    @Test
    fun `non ocr result object is rejected`() {
        enqueueSuccess(successJson(listOf(Triple(0, "x", "stop"))).replace("ocr.result", "ocr.other"))
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)
        assertTrue((error as? OcrException)?.message.orEmpty().isNotEmpty())
    }

    @Test
    fun `purpose mismatch is rejected`() {
        enqueueSuccess(
            successJson(purpose = "rich_layout_recognition", pages = listOf(Triple(0, "x", "stop"))),
        )
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)
    }

    @Test
    fun `page_count mismatch with pages array is rejected`() {
        enqueueSuccess(successJson(listOf(Triple(0, "x", "stop")), pageCount = 3))
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)
    }

    @Test
    fun `non contiguous or duplicate page indexes are rejected`() {
        enqueueSuccess(
            successJson(
                listOf(Triple(0, "a", "stop"), Triple(2, "b", "stop")),
            ),
        )
        val error = runCatching { recognize(knownPageCount = 2) }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)

        enqueueSuccess(
            successJson(
                listOf(Triple(0, "a", "stop"), Triple(0, "b", "stop")),
            ),
        )
        val duplicate = runCatching { recognize(knownPageCount = 2) }.exceptionOrNull()
        assertTrue(duplicate is OcrException && duplicate.kind == OcrFailureKind.PROTOCOL)
    }

    @Test
    fun `known page count mismatch is rejected`() {
        enqueueSuccess(successJson(listOf(Triple(0, "a", "stop"), Triple(1, "b", "stop"))))
        val error = runCatching { recognize(knownPageCount = 3) }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PAGE_MISMATCH)
        assertTrue((error as? OcrException)?.message.orEmpty().contains("页数"))
    }

    @Test
    fun `truncated page finish reason is rejected with page number`() {
        enqueueSuccess(
            successJson(
                listOf(Triple(0, "完整页", "stop"), Triple(1, "被截断", "length")),
            ),
        )
        val error = runCatching { recognize(knownPageCount = 2) }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.TRUNCATED)
        assertTrue((error as? OcrException)?.message.orEmpty().contains("第 2 页"))
    }

    @Test
    fun `partial truncation keeps succeeded billed pages when enabled`() = runBlocking {
        enqueueSuccess(
            successJson(
                listOf(
                    Triple(0, "第 1 页完整", "stop"),
                    Triple(1, "第 2 页截断", "length"),
                    Triple(2, "第 3 页完整", "stop"),
                ),
            ),
        )
        val result = client.recognizeFile(
            file = uploadFile,
            fileName = "scan.pdf",
            knownPageCount = 3,
            allowPartialTruncation = true,
        )
        assertEquals(3, result.pages.size)
        assertEquals("第 1 页完整", result.pages[0].text)
        assertEquals("第 3 页完整", result.pages[2].text)
        assertEquals(listOf(1), result.truncatedPageIndices)
        assertTrue(result.warning.orEmpty().contains("第 2 页"))
        assertTrue(result.warning.orEmpty().contains("2 页"))
    }

    @Test
    fun `single page or all pages truncated still throws when partial truncation enabled`() = runBlocking {
        enqueueSuccess(successJson(listOf(Triple(0, "单页截断", "length"))))
        val singleErr = runCatching {
            client.recognizeFile(uploadFile, "scan.pdf", knownPageCount = 1, allowPartialTruncation = true)
        }.exceptionOrNull()
        assertTrue(singleErr is OcrException && singleErr.kind == OcrFailureKind.TRUNCATED)

        enqueueSuccess(
            successJson(
                listOf(Triple(0, "全截断1", "length"), Triple(1, "全截断2", "length")),
            ),
        )
        val allErr = runCatching {
            client.recognizeFile(uploadFile, "scan.pdf", knownPageCount = 2, allowPartialTruncation = true)
        }.exceptionOrNull()
        val ocrErr = allErr as OcrException
        assertEquals(OcrFailureKind.TRUNCATED, ocrErr.kind)
        assertTrue(ocrErr.message.orEmpty().contains("第 1 页"))
        assertTrue(ocrErr.message.orEmpty().contains("第 2 页"))
    }

    @Test
    fun `unknown finish reason is rejected`() {
        enqueueSuccess(successJson(listOf(Triple(0, "x", "max_tokens"))))
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)
    }

    @Test
    fun `http error codes map to actionable messages`() {
        val cases = listOf(
            401 to OcrFailureKind.AUTH,
            402 to OcrFailureKind.BALANCE,
            408 to OcrFailureKind.UPLOAD_TIMEOUT,
            413 to OcrFailureKind.TOO_LARGE,
            429 to OcrFailureKind.RATE_LIMIT,
            500 to OcrFailureKind.BUSY,
            503 to OcrFailureKind.BUSY,
            504 to OcrFailureKind.TIMEOUT,
        )
        cases.forEach { (code, expectedKind) ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(code)
                    .setBody(JSONObject().put("error", JSONObject().put("message", "boom")).toString()),
            )
            val error = runCatching { recognize() }.exceptionOrNull()
            assertTrue("HTTP $code 应映射到 $expectedKind", error is OcrException)
            assertEquals("HTTP $code", expectedKind, (error as OcrException).kind)
            assertTrue(error.message.orEmpty().contains(code.toString()))        }
    }

    @Test
    fun `200 with error object is recognition failure`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    JSONObject().put("error", JSONObject().put("message", "OCR did not finish in time")).toString(),
                ),
        )
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.RECOGNITION_FAILED)
        assertTrue((error as? OcrException)?.message.orEmpty().contains("识别未完成"))
    }

    @Test
    fun `redirects are not followed`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://evil.example.com/steal")
                .setBody(""),
        )
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.REDIRECT)
        // 密钥没有跟随重定向发出第二次请求
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `non json body is protocol error`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("not a json"))
        val error = runCatching { recognize() }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.PROTOCOL)
    }

    @Test
    fun `oversized file is rejected locally without any request`() {
        val big = File.createTempFile("ocr_big_", ".pdf")
        try {
            RandomAccessFile(big, "rw").use { it.setLength(OcrLimits.MAX_FILE_BYTES + 1) }
            val error = runCatching { recognize(file = big) }.exceptionOrNull()
            assertTrue(error is OcrException && error.kind == OcrFailureKind.TOO_LARGE)
            assertEquals(0, server.requestCount)
        } finally {
            big.delete()
        }
    }

    @Test
    fun `timeout maps to billing risk kind`() {
        val shortTimeoutClient = DeepSeekOcrClient(
            apiKey = "test-key",
            httpClient = OkHttpClient.Builder()
                .callTimeout(500, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .build(),
            endpoint = server.url("/v1/tools/ocr").toString(),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(successJson(listOf(Triple(0, "x", "stop"))))
                .setBodyDelay(5, TimeUnit.SECONDS),
        )
        val error = runCatching {
            runBlocking {
                shortTimeoutClient.recognizeFile(uploadFile, "scan.pdf", knownPageCount = 1)
            }
        }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.TIMEOUT)
    }

    @Test
    fun `cancelled request interrupts the call without user error`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(successJson(listOf(Triple(0, "x", "stop"))))
                .setBodyDelay(10, TimeUnit.SECONDS),
        )
        val job = launch {
            client.recognizeFile(uploadFile, "scan.pdf", knownPageCount = 1)
        }
        delay(300)
        job.cancelAndJoin()
        // 请求已发出且随后被中断；不产生导航/状态（协程层验证），服务端最多收到一次请求
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `blank api key fails fast`() {
        val error = runCatching {
            DeepSeekOcrClient(apiKey = "  ")
        }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.NO_KEY)
    }

    @Test
    fun `api key with whitespace or non ascii chars fails fast with AUTH`() {
        val withNewline = runCatching { DeepSeekOcrClient(apiKey = "sk-abc\ndef") }.exceptionOrNull()
        assertTrue(withNewline is OcrException && withNewline.kind == OcrFailureKind.AUTH)

        val withSpace = runCatching { DeepSeekOcrClient(apiKey = "sk-abc def") }.exceptionOrNull()
        assertTrue(withSpace is OcrException && withSpace.kind == OcrFailureKind.AUTH)

        val withCjk = runCatching { DeepSeekOcrClient(apiKey = "sk-中文") }.exceptionOrNull()
        assertTrue(withCjk is OcrException && withCjk.kind == OcrFailureKind.AUTH)
    }

    @Test
    fun `server error message redacts api key`() {
        val secretKey = "sk-secret-ocr-12345"
        val secretClient = DeepSeekOcrClient(
            apiKey = secretKey,
            endpoint = server.url("/v1/tools/ocr").toString(),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody(JSONObject().put("error", JSONObject().put("message", "bad key $secretKey")).toString()),
        )
        val error = runCatching {
            runBlocking { secretClient.recognizeFile(uploadFile, "scan.pdf", knownPageCount = 1) }
        }.exceptionOrNull()
        assertTrue(error is OcrException && error.kind == OcrFailureKind.BAD_REQUEST)
        assertTrue(!error!!.message.orEmpty().contains(secretKey))
        assertTrue(error.message.orEmpty().contains("[已隐藏]"))
    }

    private fun String.countOccurrences(pattern: String): Int =
        split(pattern).size - 1
}
