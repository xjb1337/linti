package com.xjb.linti.data.aigeneration

import com.xjb.linti.data.prefs.AiProvider
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/**
 * AI 接口地址、API Key 校验、密钥脱敏与 Retry-After 解析的统一工具。
 * 供导题、出题、解析、连通性测试与设置保存共用，避免多处重复校验逻辑产生分叉。
 */
object AiEndpointValidator {
    const val OFFICIAL_HOST = "api.deepseek.com"
    const val OFFICIAL_BASE_URL = "https://api.deepseek.com"
    private const val MAX_RETRY_AFTER_MS = 30_000L

    /** 规范化 OpenAI 兼容 Base URL：若用户粘贴了完整 /chat/completions 端点则自动还原为 Base URL。 */
    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim()
        val withoutTrailingSlash = trimmed.trimEnd('/')
        val suffix = "/chat/completions"
        return if (withoutTrailingSlash.endsWith(suffix, ignoreCase = true)) {
            withoutTrailingSlash.dropLast(suffix.length).trimEnd('/')
        } else {
            trimmed
        }
    }

    /** 空地址兜底官方 DeepSeek，其余规范化并去掉尾部斜杠。 */
    fun resolveBaseUrl(rawBaseUrl: String): String =
        normalizeBaseUrl(rawBaseUrl).ifBlank { OFFICIAL_BASE_URL }.trimEnd('/')

    /**
     * 严格判断 AI Base URL 是否指向官方 DeepSeek：
     * 必须 HTTPS、无 userinfo（禁止 user@host 伪装）、host 精确为 api.deepseek.com、
     * 端口仅允许默认/443、无 query/fragment、path 仅为空/根/一级 v1。
     */
    fun isOfficialDeepSeekBaseUrl(rawBaseUrl: String?): Boolean {
        val trimmed = rawBaseUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (uri.rawUserInfo != null) return false
        if (uri.rawAuthority?.contains('@') == true) return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (host != OFFICIAL_HOST) return false
        if (uri.port !in listOf(-1, 443)) return false
        if (uri.rawQuery != null || uri.fragment != null) return false
        val path = uri.rawPath ?: ""
        if (path.contains("//")) return false
        return path.isEmpty() || path == "/" || path == "/v1" || path == "/v1/"
    }

    /** 校验并返回合法的 HTTPS Base URL（无 userinfo、无 query、无 fragment）；不合法返回 null。 */
    fun parseValidHttpsUrl(rawBaseUrl: String): HttpUrl? {
        val trimmed = normalizeBaseUrl(rawBaseUrl).trimEnd('/')
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) return null
        if (uri.rawQuery != null || uri.fragment != null) return null
        val url = trimmed.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null
        ) {
            return null
        }
        return url
    }

    /** 校验并返回合法的 HTTPS 端点 URL（如 /chat/completions）。 */
    fun parseValidHttpsEndpoint(rawEndpoint: String): HttpUrl? {
        val trimmed = rawEndpoint.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) return null
        if (uri.rawQuery != null || uri.fragment != null) return null
        val url = trimmed.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null
        ) {
            return null
        }
        return url
    }

    fun isValidApiKeyFormat(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        return trimmed.isNotEmpty() && trimmed.all { it.code in 33..126 }
    }

    /** 校验 API Key（非空且仅含可打印 ASCII 33..126）；合法返回 null，否则返回错误提示。 */
    fun validateApiKey(rawKey: String?): String? {
        val trimmed = rawKey?.trim().orEmpty()
        if (trimmed.isEmpty()) return "请输入 API Key"
        if (trimmed.any { it.code !in 33..126 }) {
            return "API Key 包含非法字符，请检查是否有多余空格或换行"
        }
        return null
    }

    /** 根据服务商与 Base URL 选择默认模型。 */
    fun defaultModel(provider: AiProvider, baseUrl: String): String = when {
        isOfficialDeepSeekBaseUrl(baseUrl) -> "deepseek-flash"
        provider == AiProvider.DEEPSEEK -> "deepseek-flash"
        else -> "gpt-4o-mini"
    }

    /** 将密钥替换为占位符，防止写入日志或错误文案。 */
    fun redactSecret(text: String, secret: String): String =
        if (secret.isEmpty()) text else text.replace(secret, "[已隐藏]")

    /** 解析 HTTP 429/503 的 Retry-After 头（支持非负整数秒），并限制上限避免长时间挂起。 */
    fun parseRetryAfterMs(headerValue: String?): Long? {
        val trimmed = headerValue?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val seconds = trimmed.toLongOrNull() ?: return null
        if (seconds < 0L) return null
        return (seconds * 1000L).coerceAtMost(MAX_RETRY_AFTER_MS)
    }

    /** 剥离可能包裹 JSON 的 Markdown 代码围栏。 */
    fun stripJsonFenceIfNeeded(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return raw
        val firstNewline = trimmed.indexOf('\n')
        if (firstNewline <= 0) return raw
        val closing = trimmed.lastIndexOf("```")
        if (closing <= firstNewline) return raw
        return trimmed.substring(firstNewline + 1, closing).trim()
    }
}

/**
 * SSE 流式输出实时密钥脱敏器：
 * 通过滑动保留最长可能匹配 secret 前缀的尾部缓冲，防止密钥被拆到两个 delta 分片时短暂泄露到 UI；
 * 普通文本零延迟立即吐出。流结束时必须调用 [flush]。
 */
class StreamingSecretRedactor(
    private val secret: String,
    private val onEmit: (String) -> Unit,
) {
    private val pending = StringBuilder()

    fun accept(chunk: String) {
        if (chunk.isEmpty()) return
        if (secret.isEmpty()) {
            onEmit(chunk)
            return
        }
        pending.append(chunk)
        val combined = pending.toString().replace(secret, "[已隐藏]")
        val holdback = longestSuffixMatchingSecretPrefix(combined, secret)
        val safeLength = combined.length - holdback
        if (safeLength > 0) {
            onEmit(combined.substring(0, safeLength))
        }
        pending.setLength(0)
        if (holdback > 0) {
            pending.append(combined.substring(safeLength))
        }
    }

    fun flush() {
        if (pending.isEmpty()) return
        val remaining = pending.toString().replace(secret, "[已隐藏]")
        pending.setLength(0)
        if (remaining.isNotEmpty()) {
            onEmit(remaining)
        }
    }

    private companion object {
        fun longestSuffixMatchingSecretPrefix(text: String, secret: String): Int {
            val maxLen = minOf(text.length, secret.length - 1)
            for (len in maxLen downTo 1) {
                var matched = true
                val start = text.length - len
                for (i in 0 until len) {
                    if (text[start + i] != secret[i]) {
                        matched = false
                        break
                    }
                }
                if (matched) return len
            }
            return 0
        }
    }
}
