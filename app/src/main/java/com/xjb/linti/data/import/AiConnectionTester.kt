package com.xjb.linti.data.import

import com.xjb.linti.data.explanation.normalizeOpenAiBaseUrl
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.executeCancellable
import com.xjb.linti.data.ocr.OcrKeyResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

sealed interface AiConnectionTestResult {
    data class Success(val message: String) : AiConnectionTestResult
    data class Failure(val message: String) : AiConnectionTestResult
}

/**
 * 零 Token 消耗的接口连通性检测：
 * - 官方 DeepSeek 调用 GET /user/balance，同时校验 Key 有效性与账户余额；
 * - 旧版自定义 OpenAI 兼容端点调用 GET /models 校验认证与网络连通性。
 * 不跟随重定向，且永不把 API Key 写入提示文案。
 */
class AiConnectionTester(
    httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val client = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun test(
        apiKey: String,
        baseUrl: String = "",
    ): AiConnectionTestResult = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) {
            return@withContext AiConnectionTestResult.Failure("请先输入或保存 API Key")
        }
        if (trimmedKey.any { it.code !in 33..126 }) {
            return@withContext AiConnectionTestResult.Failure("API Key 包含非法字符，请检查是否有多余空格或换行")
        }
        val configuredBase = normalizeOpenAiBaseUrl(baseUrl).ifBlank { OcrKeyResolver.OFFICIAL_BASE_URL }.trimEnd('/')
        val url = configuredBase.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null
        ) {
            return@withContext AiConnectionTestResult.Failure("AI 地址无效，必须为标准 HTTPS 地址")
        }

        val isOfficial = OcrKeyResolver.isOfficialDeepSeekBaseUrl(configuredBase)
        val endpoint = if (isOfficial) {
            "${OcrKeyResolver.OFFICIAL_BASE_URL}/user/balance"
        } else {
            "$configuredBase/models"
        }
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $trimmedKey")
            .get()
            .build()

        try {
            client.executeCancellable(request) { response ->
                val body = response.body?.string().orEmpty()
                if (response.isRedirect) {
                    return@executeCancellable AiConnectionTestResult.Failure("接口返回重定向（HTTP ${response.code}），已中止")
                }
                when (response.code) {
                    200 -> if (isOfficial) parseBalanceSuccess(body) else AiConnectionTestResult.Success("连接成功，Key 可用")
                    401, 403 -> AiConnectionTestResult.Failure("认证失败（HTTP ${response.code}），API Key 无效或未授权")
                    402 -> AiConnectionTestResult.Failure("账户余额不足（HTTP 402），请充值后再试")
                    429 -> AiConnectionTestResult.Failure("请求过于频繁（HTTP 429），Key 已通过校验，请稍后再试")
                    in 500..599 -> AiConnectionTestResult.Failure("服务端繁忙或异常（HTTP ${response.code}），请稍后重试")
                    else -> {
                        val serverMsg = runCatching { JSONObject(body) }.getOrNull()
                            ?.optJSONObject("error")
                            ?.optString("message")
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.replace(trimmedKey, "[已隐藏]")
                            ?.take(80)
                        AiConnectionTestResult.Failure(
                            "连接失败（HTTP ${response.code}）" + (serverMsg?.let { "：$it" } ?: ""),
                        )
                    }
                }
            }
        } catch (_: SocketTimeoutException) {
            AiConnectionTestResult.Failure("连接超时，请检查网络或代理设置")
        } catch (_: InterruptedIOException) {
            AiConnectionTestResult.Failure("连接超时，请检查网络或代理设置")
        } catch (_: IOException) {
            AiConnectionTestResult.Failure("网络连接失败，请检查网络后重试")
        }
    }

    private fun parseBalanceSuccess(body: String): AiConnectionTestResult {
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return AiConnectionTestResult.Success("连接成功，DeepSeek Key 可用")
        val isAvailable = json.optBoolean("is_available", true)
        val infos = json.optJSONArray("balance_infos")
        val summary = buildList {
            if (infos != null) {
                for (i in 0 until infos.length()) {
                    val info = infos.optJSONObject(i) ?: continue
                    val total = info.optString("total_balance", "").trim()
                    val currency = info.optString("currency", "").trim()
                    if (total.isNotEmpty()) {
                        add(if (currency.isNotEmpty()) "$total $currency" else total)
                    }
                }
            }
        }.joinToString(" / ")
        return if (isAvailable) {
            AiConnectionTestResult.Success(
                if (summary.isNotEmpty()) "连接成功 · 可用余额 $summary" else "连接成功，DeepSeek Key 可用",
            )
        } else {
            AiConnectionTestResult.Failure(
                if (summary.isNotEmpty()) "Key 有效，但账户余额不足（当前 $summary），请先充值"
                else "Key 有效，但账户余额不足，请先充值",
            )
        }
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = SharedHttp.base.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
