package com.xjb.linti.data.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** AI/OCR/更新 client 共享连接池与调度器；各自 newBuilder() 定制超时与重定向策略。 */
object SharedHttp {
    val base: OkHttpClient by lazy { OkHttpClient() }
}

/**
 * 异步发起 OkHttp 请求并在协程取消时立即调用 [Call.cancel] 中断底层连接，
 * 避免用户取消或退出页面后 IO 线程继续阻塞至超时。
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun OkHttpClient.awaitResponse(request: Request): Response {
    val call = newCall(request)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) {
                    continuation.resume(response) {
                        response.close()
                    }
                } else {
                    response.close()
                }
            }
        })
    }
}

suspend fun <T> OkHttpClient.executeCancellable(
    request: Request,
    block: (Response) -> T,
): T {
    val call = newCall(request)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation {
            call.cancel()
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    response.close()
                    return
                }
                try {
                    val result = response.use(block)
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                } catch (error: Throwable) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(error)
                    }
                }
            }
        })
    }
}

/** 有界读取响应体，防止异常服务端用超大响应耗尽内存。 */
fun Response.readBodyTextBounded(maxBytes: Int = 8 * 1024 * 1024): String {
    val body = body ?: return ""
    if (body.contentLength() > maxBytes) throw IOException("响应体积超过上限")
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    body.byteStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("响应体积超过上限")
            out.write(buffer, 0, read)
        }
    }
    return out.toString(Charsets.UTF_8.name())
}
