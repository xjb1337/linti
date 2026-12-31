package com.xjb.linti.data.lanweb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class SseSocketContextElement(val socket: Socket) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SseSocketContextElement>
}

class LanHttpServer(
    private val handler: LanHttpHandler,
    private val onActivity: (Long) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val shouldRecordActivity: (HttpRequest) -> Boolean = { !isPassiveProbePath(it.path) },
) {
    private val lifecycleLock = Any()
    private val runningFlag = AtomicBoolean(false)
    private val received = AtomicLong(0L)
    internal val receivedRequests: Long get() = received.get()
    private val lastActivityRef = AtomicLong(0L)
    private val activeRequestsRef = AtomicInteger(0)
    private val aiSemaphore = Semaphore(MAX_CONCURRENT_AI_REQUESTS)
    @Volatile
    private var sseSemaphore = Semaphore(MAX_CONCURRENT_SSE_CONNECTIONS)
    private val connectionsPerIp = ConcurrentHashMap<String, AtomicInteger>()
    private val activeSockets: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var boundPort: Int = 0
    private var serverSocket: ServerSocket? = null
    private var serverScope: CoroutineScope? = null

    val isRunning: Boolean
        get() = runningFlag.get()

    val port: Int
        get() = boundPort

    val lastActivityAt: Long
        get() = lastActivityRef.get()

    val activeRequests: Int
        get() = activeRequestsRef.get()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(preferredPort: Int = DEFAULT_PORT): Int {
        synchronized(lifecycleLock) {
            if (runningFlag.get()) {
                return boundPort
            }
            val socket = bindServerSocket(preferredPort)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val connectionDispatcher = Dispatchers.IO.limitedParallelism(MAX_CONCURRENT_CONNECTIONS)
            val aiDispatcher = Dispatchers.IO.limitedParallelism(MAX_CONCURRENT_AI_REQUESTS)

            sseSemaphore = Semaphore(MAX_CONCURRENT_SSE_CONNECTIONS)
            serverSocket = socket
            serverScope = scope
            boundPort = socket.localPort
            lastActivityRef.set(clock())
            runningFlag.set(true)

            scope.launch {
                acceptLoop(socket, scope, connectionDispatcher, aiDispatcher)
            }
            return boundPort
        }
    }

    fun stop() {
        val socketToClose: ServerSocket?
        val scopeToCancel: CoroutineScope?
        synchronized(lifecycleLock) {
            if (!runningFlag.compareAndSet(true, false)) {
                return
            }
            socketToClose = serverSocket
            scopeToCancel = serverScope
            serverSocket = null
            serverScope = null
            boundPort = 0
        }
        try {
            socketToClose?.close()
        } catch (_: IOException) {
            // Ignored while shutting down.
        }
        activeSockets.forEach { socket ->
            try {
                socket.close()
            } catch (_: IOException) {
                // Ignored while shutting down.
            }
        }
        activeSockets.clear()
        connectionsPerIp.clear()
        scopeToCancel?.cancel()
    }

    private fun bindServerSocket(preferredPort: Int): ServerSocket {
        val wildcard = InetAddress.getByName("0.0.0.0")
        val candidates = if (preferredPort == 0) {
            listOf(0)
        } else {
            buildList {
                add(preferredPort)
                for (p in DEFAULT_PORT..PORT_RANGE_END) {
                    if (p != preferredPort) add(p)
                }
                add(0)
            }
        }

        var lastError: IOException? = null
        for (candidate in candidates) {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(wildcard, candidate), BACKLOG)
                return socket
            } catch (e: IOException) {
                lastError = e
                try {
                    socket.close()
                } catch (_: IOException) {
                    // Ignored.
                }
            }
        }
        throw lastError ?: IOException("Unable to bind LAN HTTP server socket")
    }

    private fun acceptLoop(
        socket: ServerSocket,
        scope: CoroutineScope,
        connectionDispatcher: CoroutineDispatcher,
        aiDispatcher: CoroutineDispatcher,
    ) {
        while (runningFlag.get() && !socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                if (!runningFlag.get()) break
                continue
            }

            scope.launch(connectionDispatcher) {
                handleConnection(client, scope, aiDispatcher)
            }
        }
    }

    private suspend fun handleConnection(
        socket: Socket,
        scope: CoroutineScope,
        aiDispatcher: CoroutineDispatcher,
    ) {
        val remoteAddress = socket.inetAddress?.hostAddress.orEmpty().ifBlank { "unknown" }
        var allowed = false
        connectionsPerIp.compute(remoteAddress) { _, existing ->
            val current = existing?.get() ?: 0
            if (current >= MAX_CONCURRENT_CONNECTIONS_PER_IP) {
                existing
            } else {
                allowed = true
                (existing ?: AtomicInteger(0)).also { it.incrementAndGet() }
            }
        }
        if (!allowed) {
            try {
                socket.soTimeout = HEADER_READ_TIMEOUT_MS
                writeResponse(
                    output = socket.getOutputStream(),
                    response = HttpResponse.error(429, "Too Many Requests", "TOO_MANY_CONNECTIONS", "并发连接过多"),
                    isHead = false,
                    keepAlive = false,
                )
            } catch (_: IOException) {
                // Ignored while rejecting over-limit socket.
            } finally {
                try {
                    socket.close()
                } catch (_: IOException) {
                    // Ignored.
                }
            }
            return
        }

        activeSockets.add(socket)
        var handedOffToSse = false

        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            var requestCount = 0
            while (runningFlag.get() && !socket.isClosed && requestCount < MAX_REQUESTS_PER_CONNECTION) {
                socket.soTimeout = if (requestCount == 0) HEADER_READ_TIMEOUT_MS else KEEP_ALIVE_IDLE_TIMEOUT_MS
                val parseResult = readRequest(input, output, remoteAddress)
                when (parseResult) {
                    is ParseResult.Error -> {
                        writeResponse(output, parseResult.response, isHead = false, keepAlive = false)
                        break
                    }
                    is ParseResult.Empty -> break
                    is ParseResult.Success -> {
                        received.incrementAndGet()
                        requestCount += 1
                        val request = parseResult.request
                        val isHead = request.method.equals("HEAD", ignoreCase = true)
                        val keepAlive = requestCount < MAX_REQUESTS_PER_CONNECTION &&
                            wantsKeepAlive(request, parseResult.httpVersion)
                        val isAiRequest = isAiSlowPath(request.path)

                        activeRequestsRef.incrementAndGet()
                        val response = try {
                            if (isAiRequest) {
                                socket.soTimeout = AI_SOCKET_TIMEOUT_MS
                                aiSemaphore.withPermit {
                                    withContext(aiDispatcher) {
                                        withTimeoutOrNull(AI_SOCKET_TIMEOUT_MS.toLong()) {
                                            handler.handle(request)
                                        } ?: HttpResponse.error(
                                            status = 504,
                                            reason = "Gateway Timeout",
                                            code = "TIMEOUT",
                                            message = "AI 请求超时",
                                        )
                                    }
                                }
                            } else {
                                handler.handle(request)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            HttpResponse.error(
                                status = 500,
                                reason = "Internal Server Error",
                                code = "INTERNAL_ERROR",
                                message = "服务内部错误",
                            )
                        } finally {
                            activeRequestsRef.decrementAndGet()
                        }

                        // Record activity only after routing/auth succeeds; ignore passive probes and 401/403/404/405/429 scans.
                        val isPassive = !shouldRecordActivity(request)
                        if (!isPassive && response.status !in NON_ACTIVITY_STATUSES) {
                            val now = clock()
                            lastActivityRef.set(now)
                            try {
                                onActivity(now)
                            } catch (_: Throwable) {
                                // Activity callbacks must never break HTTP handling.
                            }
                        }

                        val sseStream = response.sseStream
                        if (sseStream != null && !isHead) {
                            val currentSseSemaphore = sseSemaphore
                            if (!currentSseSemaphore.tryAcquire()) {
                                writeResponse(
                                    output = output,
                                    response = HttpResponse.error(
                                        status = 503,
                                        reason = "Service Unavailable",
                                        code = "SSE_CAPACITY_FULL",
                                        message = "实时同步连接数已满",
                                    ),
                                    isHead = false,
                                    keepAlive = false,
                                )
                                break
                            }
                            handedOffToSse = true
                            val released = AtomicBoolean(false)
                            val releaseOnce = {
                                if (released.compareAndSet(false, true)) {
                                    currentSseSemaphore.release()
                                    releaseSocket(socket, remoteAddress)
                                }
                            }
                            // Launch SSE stream off connectionDispatcher so it never starves regular HTTP requests.
                            try {
                                val job = scope.launch(Dispatchers.IO + SseSocketContextElement(socket)) {
                                    try {
                                        socket.soTimeout = 0
                                        writeSseHeaders(output, response)
                                        sseStream(output)
                                    } catch (_: IOException) {
                                        // Client disconnected.
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        // Stream terminated unexpectedly.
                                    } finally {
                                        releaseOnce()
                                    }
                                }
                                job.invokeOnCompletion { releaseOnce() }
                            } catch (t: Throwable) {
                                releaseOnce()
                                throw t
                            }
                            return
                        }

                        writeResponse(output, response, isHead = isHead, keepAlive = keepAlive)
                        if (!keepAlive) break
                    }
                }
            }
        } catch (_: SocketTimeoutException) {
            // Idle/slow client socket closed after timeout.
        } catch (_: IOException) {
            // Client disconnected or network error.
        } finally {
            if (!handedOffToSse) {
                releaseSocket(socket, remoteAddress)
            }
        }
    }

    private fun releaseSocket(socket: Socket, remoteAddress: String) {
        activeSockets.remove(socket)
        connectionsPerIp.computeIfPresent(remoteAddress) { _, counter ->
            if (counter.decrementAndGet() <= 0) null else counter
        }
        try {
            socket.close()
        } catch (_: IOException) {
            // Ignored.
        }
    }

    private fun wantsKeepAlive(request: HttpRequest, httpVersion: String): Boolean {
        val connection = request.header("connection")?.lowercase(Locale.ROOT).orEmpty()
        if ("close" in connection) return false
        if (httpVersion.equals("HTTP/1.1", ignoreCase = true)) return true
        return "keep-alive" in connection
    }

    private sealed interface ParseResult {
        data class Success(val request: HttpRequest, val httpVersion: String) : ParseResult
        data class Error(val response: HttpResponse) : ParseResult
        data object Empty : ParseResult
    }

    private fun readRequest(
        input: BufferedInputStream,
        output: OutputStream,
        remoteAddress: String,
    ): ParseResult {
        val headerBytes = when (val headerResult = readHeaderBlock(input)) {
            HeaderReadResult.Eof -> return ParseResult.Empty
            HeaderReadResult.TooLarge -> return ParseResult.Error(
                HttpResponse.error(
                    status = 431,
                    reason = "Request Header Fields Too Large",
                    code = "HEADER_TOO_LARGE",
                    message = "请求头过大",
                ),
            )
            is HeaderReadResult.Success -> headerResult.bytes
        }
        if (headerBytes.isEmpty()) return ParseResult.Empty

        val headerText = headerBytes.toString(Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        if (lines.isEmpty() || lines[0].isBlank()) return ParseResult.Empty

        val requestLineParts = lines[0].split(' ')
        if (requestLineParts.size < 3) {
            return ParseResult.Error(
                HttpResponse.error(400, "Bad Request", "BAD_REQUEST", "请求行格式无效"),
            )
        }
        val method = requestLineParts[0].uppercase(Locale.ROOT)
        val target = requestLineParts[1]
        if (!target.startsWith("/")) {
            return ParseResult.Error(
                HttpResponse.error(400, "Bad Request", "BAD_REQUEST", "请求路径无效"),
            )
        }

        val queryIdx = target.indexOf('?')
        val rawPath = if (queryIdx >= 0) target.substring(0, queryIdx) else target
        val rawQuery = if (queryIdx >= 0) target.substring(queryIdx + 1) else ""
        val decodedPath = percentDecode(rawPath, plusAsSpace = false)
            ?: return ParseResult.Error(
                HttpResponse.error(400, "Bad Request", "BAD_REQUEST", "请求路径编码无效"),
            )
        val queryParams = parseQueryParams(rawQuery)

        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val key = line.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val value = line.substring(colonIdx + 1).trim()
            if (key in SINGLETON_HEADERS && headers.containsKey(key)) {
                return ParseResult.Error(
                    HttpResponse.error(400, "Bad Request", "DUPLICATE_HEADER", "不允许重复的请求头: $key"),
                )
            }
            if (key == "cookie" && headers.containsKey("cookie")) {
                headers["cookie"] = "${headers["cookie"]}; $value"
            } else {
                headers[key] = value
            }
        }

        val contentLengthHeader = headers["content-length"]
        val transferEncoding = headers["transfer-encoding"]?.lowercase(Locale.ROOT)?.trim()
        if (!transferEncoding.isNullOrEmpty()) {
            if (contentLengthHeader != null) {
                return ParseResult.Error(
                    HttpResponse.error(400, "Bad Request", "INVALID_TRANSFER_ENCODING", "不允许同时包含 Transfer-Encoding 和 Content-Length"),
                )
            }
            if ("chunked" in transferEncoding) {
                return ParseResult.Error(
                    HttpResponse.error(411, "Length Required", "LENGTH_REQUIRED", "不支持分块请求体"),
                )
            }
            return ParseResult.Error(
                HttpResponse.error(501, "Not Implemented", "UNSUPPORTED_TRANSFER_ENCODING", "不支持的 Transfer-Encoding"),
            )
        }

        val contentLength = if (contentLengthHeader != null) {
            val parsed = contentLengthHeader.toLongOrNull()
            if (parsed == null || parsed < 0L) {
                return ParseResult.Error(
                    HttpResponse.error(400, "Bad Request", "INVALID_CONTENT_LENGTH", "Content-Length 无效"),
                )
            }
            parsed
        } else {
            0L
        }

        if (contentLength > MAX_BODY_BYTES.toLong()) {
            return ParseResult.Error(
                HttpResponse.error(
                    status = 413,
                    reason = "Payload Too Large",
                    code = "BODY_TOO_LARGE",
                    message = "请求体超过限制",
                ),
            )
        }

        val body = if (contentLength > 0L) {
            if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                output.flush()
            }
            readExactBytes(input, contentLength.toInt())
                ?: return ParseResult.Error(
                    HttpResponse.error(400, "Bad Request", "INCOMPLETE_BODY", "请求体不完整"),
                )
        } else {
            ByteArray(0)
        }

        val httpVersion = requestLineParts[2].trim()
        return ParseResult.Success(
            request = HttpRequest(
                method = method,
                path = decodedPath,
                rawPath = rawPath,
                queryParams = queryParams,
                headers = headers,
                body = body,
                remoteAddress = remoteAddress,
            ),
            httpVersion = httpVersion,
        )
    }

    private sealed interface HeaderReadResult {
        data class Success(val bytes: ByteArray) : HeaderReadResult
        data object TooLarge : HeaderReadResult
        data object Eof : HeaderReadResult
    }

    private fun readHeaderBlock(input: BufferedInputStream): HeaderReadResult {
        val out = ByteArrayOutputStream(512)
        var state = 0 // Tracks \r\n\r\n sequence
        while (true) {
            val b = input.read()
            if (b == -1) {
                return HeaderReadResult.Eof
            }
            if (out.size() >= MAX_HEADER_BYTES) {
                return HeaderReadResult.TooLarge
            }
            out.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) {
                    return HeaderReadResult.Success(stripTrailingCrlf(out.toByteArray()))
                } else if (b == '\r'.code) {
                    1
                } else {
                    0
                }
                else -> 0
            }
        }
    }

    private fun stripTrailingCrlf(bytes: ByteArray): ByteArray {
        val newLen = (bytes.size - 4).coerceAtLeast(0)
        return bytes.copyOf(newLen)
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray? {
        if (length == 0) return ByteArray(0)
        val initialCap = minOf(length, READ_CHUNK_BYTES)
        val out = ByteArrayOutputStream(initialCap)
        val chunk = ByteArray(initialCap)
        var remaining = length
        while (remaining > 0) {
            val read = try {
                input.read(chunk, 0, minOf(chunk.size, remaining))
            } catch (_: EOFException) {
                return null
            }
            if (read == -1) return null
            out.write(chunk, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isEmpty()) return emptyMap()
        val params = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val rawVal = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
            val key = percentDecode(rawKey, plusAsSpace = true) ?: rawKey
            val value = percentDecode(rawVal, plusAsSpace = true) ?: rawVal
            params[key] = value
        }
        return params
    }

    private fun percentDecode(input: String, plusAsSpace: Boolean): String? {
        if ('%' !in input && (!plusAsSpace || '+' !in input)) return input
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                plusAsSpace && ch == '+' -> {
                    out.write(' '.code)
                    i++
                }
                ch == '%' -> {
                    if (i + 2 >= input.length) return null
                    val hi = hexValue(input[i + 1])
                    val lo = hexValue(input[i + 2])
                    if (hi < 0 || lo < 0) return null
                    out.write((hi shl 4) or lo)
                    i += 3
                }
                else -> {
                    val encoded = ch.toString().toByteArray(Charsets.UTF_8)
                    out.write(encoded)
                    i++
                }
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun writeResponse(
        output: OutputStream,
        response: HttpResponse,
        isHead: Boolean,
        keepAlive: Boolean,
    ) {
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 ")
            .append(response.status)
            .append(' ')
            .append(sanitizeHeaderValue(response.reason))
            .append("\r\n")

        val reserved = setOf(
            "connection",
            "keep-alive",
            "content-length",
            "x-content-type-options",
            "x-frame-options",
            "content-security-policy",
            "referrer-policy",
        )
        for ((k, v) in response.headers) {
            if (k.lowercase(Locale.ROOT) in reserved) continue
            sb.append(sanitizeHeaderValue(k))
                .append(": ")
                .append(sanitizeHeaderValue(v))
                .append("\r\n")
        }
        sb.append("Content-Length: ").append(response.body.size).append("\r\n")
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("X-Frame-Options: DENY\r\n")
        sb.append("Referrer-Policy: ").append(DEFAULT_REFERRER_POLICY).append("\r\n")
        sb.append("Content-Security-Policy: ").append(DEFAULT_CSP).append("\r\n")
        if (keepAlive) {
            sb.append("Connection: keep-alive\r\n")
            sb.append("Keep-Alive: timeout=").append(KEEP_ALIVE_IDLE_TIMEOUT_MS / 1000)
                .append(", max=").append(MAX_REQUESTS_PER_CONNECTION).append("\r\n\r\n")
        } else {
            sb.append("Connection: close\r\n\r\n")
        }

        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        if (!isHead && response.body.isNotEmpty()) {
            output.write(response.body)
        }
        output.flush()
    }

    private fun writeSseHeaders(output: OutputStream, response: HttpResponse) {
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 200 OK\r\n")
        val reserved = setOf(
            "connection",
            "content-length",
            "x-content-type-options",
            "x-frame-options",
            "content-security-policy",
            "referrer-policy",
        )
        for ((k, v) in response.headers) {
            if (k.lowercase(Locale.ROOT) in reserved) continue
            sb.append(sanitizeHeaderValue(k))
                .append(": ")
                .append(sanitizeHeaderValue(v))
                .append("\r\n")
        }
        sb.append("X-Content-Type-Options: nosniff\r\n")
        sb.append("X-Frame-Options: DENY\r\n")
        sb.append("Referrer-Policy: ").append(DEFAULT_REFERRER_POLICY).append("\r\n")
        sb.append("Content-Security-Policy: ").append(DEFAULT_CSP).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        output.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private fun sanitizeHeaderValue(value: String): String =
        value.replace("\r", "").replace("\n", "")

    private fun isAiSlowPath(path: String): Boolean =
        AI_SLOW_PATH_REGEX.matches(path)

    companion object {
        const val DEFAULT_PORT = 8088
        private const val PORT_RANGE_END = 8098
        private const val BACKLOG = 50
        const val HEADER_READ_TIMEOUT_MS = 5_000
        const val KEEP_ALIVE_IDLE_TIMEOUT_MS = 5_000
        const val SOCKET_TIMEOUT_MS = 10_000
        const val AI_SOCKET_TIMEOUT_MS = 90_000
        private const val MAX_REQUESTS_PER_CONNECTION = 32
        private const val MAX_CONCURRENT_CONNECTIONS = 16
        private const val MAX_CONCURRENT_CONNECTIONS_PER_IP = 12
        const val MAX_CONCURRENT_AI_REQUESTS = 4
        const val MAX_CONCURRENT_SSE_CONNECTIONS = 4
        private const val DEFAULT_REFERRER_POLICY = "no-referrer"
        private const val DEFAULT_CSP =
            "default-src 'self'; script-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; object-src 'none'; frame-ancestors 'none'"
        private val AI_SLOW_PATH_REGEX = Regex("^/api/questions/\\d+/(?:ai-explanation/generate|ai-followup)$")
        private val SINGLETON_HEADERS = setOf("content-length", "host", "origin", "referer")
        private val PASSIVE_PROBE_PATHS = setOf("/api/auth/status", "/favicon.ico", "/api/events")
        private val NON_ACTIVITY_STATUSES = setOf(401, 403, 404, 405, 429)
        private const val READ_CHUNK_BYTES = 8 * 1024
        const val MAX_HEADER_BYTES = 16 * 1024
        const val MAX_BODY_BYTES = 1024 * 1024

        fun isPassiveProbePath(path: String): Boolean = path in PASSIVE_PROBE_PATHS
    }
}
