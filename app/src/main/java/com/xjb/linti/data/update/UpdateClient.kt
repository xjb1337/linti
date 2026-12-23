package com.xjb.linti.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.xjb.linti.BuildConfig
import com.xjb.linti.data.net.SharedHttp
import com.xjb.linti.data.net.awaitResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateClient(
    private val cacheDirectory: File,
    private val httpClient: OkHttpClient = SharedHttp.base.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.MINUTES)
        .followRedirects(true)
        .build(),
    private val allowedCertSha256: Set<String> = parseAllowedCertSha256(BuildConfig.RELEASE_CERT_SHA256),
    private val apkSignerSha256Provider: ((File) -> Set<String>)? = null,
) {
    suspend fun check(currentVersion: String): UpdateCheck = withContext(Dispatchers.IO) {
        val release = UpdateProtocol.parseRelease(readText(UpdateProtocol.API_URL, 1_048_576))
        if (UpdateProtocol.isNewer(release.version.toString(), currentVersion)) {
            UpdateCheck.Available(release)
        } else {
            UpdateCheck.Latest
        }
    }

    suspend fun download(
        release: UpdateRelease,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val directory = File(cacheDirectory, "updates")
        if (!directory.exists() && !directory.mkdirs()) {
            throw UpdateException(UpdateFailure.STORAGE, "无法创建更新缓存目录")
        }
        val target = File(directory, "linti-${release.version}.apk")
        val partial = File(directory, "linti-${release.version}.apk.part")
        directory.listFiles()?.forEach { existing ->
            if (existing != target && existing != partial && (existing.name.endsWith(".apk") || existing.name.endsWith(".apk.part"))) {
                existing.delete()
            }
        }
        if (target.exists() && !target.delete()) {
            throw UpdateException(UpdateFailure.STORAGE, "无法删除旧安装包")
        }
        if (partial.exists() && !partial.delete()) {
            throw UpdateException(UpdateFailure.STORAGE, "无法清理旧下载")
        }
        val expected = UpdateProtocol.parseChecksum(readText(release.checksumUrl, 8_192))
            ?: throw UpdateException(UpdateFailure.INVALID_RELEASE, "SHA-256 校验文件格式无效")
        try {
            val response = try {
                httpClient.awaitResponse(request(release.apkUrl))
            } catch (error: IOException) {
                throw UpdateException(UpdateProtocol.classify(error), "无法连接下载服务器", error)
            }
            response.use { result ->
                if (!result.isSuccessful) {
                    throw UpdateException(
                        UpdateFailure.HTTP,
                        "GitHub 返回 HTTP ${result.code}，无法下载安装包",
                    )
                }
                if (!result.request.url.isHttps) {
                    throw UpdateException(UpdateFailure.INVALID_RELEASE, "安装包地址不是 HTTPS")
                }
                val body = result.body ?: throw UpdateException(
                    UpdateFailure.INVALID_RELEASE,
                    "下载响应为空",
                )
                val total = body.contentLength()
                if (total > MAX_APK_BYTES) {
                    throw UpdateException(UpdateFailure.STORAGE, "安装包超过大小限制")
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastProgressAt = 0L
                val outputStream = try {
                    partial.outputStream().buffered()
                } catch (error: IOException) {
                    throw UpdateException(UpdateFailure.STORAGE, "无法写入安装包", error)
                }
                outputStream.use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = try {
                                input.read(buffer)
                            } catch (error: IOException) {
                                currentCoroutineContext().ensureActive()
                                throw UpdateException(UpdateProtocol.classify(error), "下载安装包中断，请稍后重试", error)
                            }
                            if (count < 0) break
                            downloaded += count
                            if (downloaded > MAX_APK_BYTES) {
                                throw UpdateException(UpdateFailure.STORAGE, "安装包超过大小限制")
                            }
                            try {
                                output.write(buffer, 0, count)
                            } catch (error: IOException) {
                                throw UpdateException(UpdateFailure.STORAGE, "无法写入安装包", error)
                            }
                            digest.update(buffer, 0, count)
                            val now = System.nanoTime()
                            if (now - lastProgressAt >= PROGRESS_INTERVAL_NANOS) {
                                onProgress(downloaded, total)
                                lastProgressAt = now
                            }
                        }
                    }
                }
                onProgress(downloaded, total)
                if (downloaded <= 0L) {
                    throw UpdateException(UpdateFailure.INVALID_RELEASE, "下载的安装包为空")
                }
                if (total >= 0L && downloaded != total) {
                    throw UpdateException(UpdateFailure.NETWORK, "安装包下载不完整")
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (!UpdateProtocol.checksumMatches(expected, actual)) {
                    throw UpdateException(UpdateFailure.CHECKSUM, "SHA-256 与校验文件不一致")
                }
                verifySignerCertificateIfConfigured(partial)
                if (!partial.renameTo(target)) {
                    throw UpdateException(UpdateFailure.STORAGE, "无法保存安装包")
                }
                target
            }
        } finally {
            partial.delete()
        }
    }

    private fun verifySignerCertificateIfConfigured(apkFile: File) {
        if (allowedCertSha256.isEmpty()) return
        val provider = apkSignerSha256Provider
            ?: throw UpdateException(UpdateFailure.CHECKSUM, "无法校验安装包签名证书")
        val actualSigners = provider(apkFile)
            .mapNotNull(UpdateProtocol::normalizeSha256)
            .toSet()
        if (actualSigners.isEmpty() || actualSigners.none { it in allowedCertSha256 }) {
            throw UpdateException(UpdateFailure.CHECKSUM, "安装包签名证书不在受信任白名单内")
        }
    }

    private suspend fun readText(url: String, maxBytes: Int): String {
        val uri = try {
            URI(url)
        } catch (error: Exception) {
            throw UpdateException(UpdateFailure.INVALID_RELEASE, "下载地址无效", error)
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw UpdateException(UpdateFailure.INVALID_RELEASE, "更新只允许 HTTPS 地址")
        }
        val response = try {
            httpClient.awaitResponse(request(url))
        } catch (error: IOException) {
            throw UpdateException(UpdateProtocol.classify(error), "无法连接 GitHub", error)
        }
        response.use { result ->
            if (!result.isSuccessful) {
                throw UpdateException(
                    UpdateFailure.HTTP,
                    "GitHub 返回 HTTP ${result.code}，请稍后重试",
                )
            }
            if (!result.request.url.isHttps) {
                throw UpdateException(UpdateFailure.INVALID_RELEASE, "响应地址不是 HTTPS")
            }
            val body = result.body ?: throw UpdateException(
                UpdateFailure.INVALID_RELEASE,
                "GitHub 响应为空",
            )
            if (body.contentLength() > maxBytes) {
                throw UpdateException(UpdateFailure.INVALID_RELEASE, "更新响应过大")
            }
            val out = ByteArrayOutputStream()
            try {
                body.byteStream().use { input ->
                    val buffer = ByteArray(8192)
                    var totalRead = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        totalRead += count
                        if (totalRead > maxBytes) {
                            throw UpdateException(UpdateFailure.INVALID_RELEASE, "更新响应过大")
                        }
                        out.write(buffer, 0, count)
                    }
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                throw UpdateException(UpdateProtocol.classify(error), "读取更新信息失败", error)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    private fun request(url: String): Request = Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json, application/json, application/octet-stream")
        .header("User-Agent", "Linti-Android")
        .build()

    companion object {
        private const val MAX_APK_BYTES = 200L * 1024L * 1024L
        private const val PROGRESS_INTERVAL_NANOS = 180_000_000L

        /**
         * 解析逗号分隔的 SHA-256 签名指纹白名单。
         * 空白字符串表示未配置白名单（仅用于本地/非固定签名开发构建）；
         * 非空但包含无效指纹项时直接抛错，避免静默忽略导致 fail-open。
         */
        fun parseAllowedCertSha256(raw: String): Set<String> {
            if (raw.isBlank()) return emptySet()
            val tokens = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) {
                throw IllegalArgumentException("RELEASE_CERT_SHA256 不含有效的签名指纹")
            }
            val normalized = LinkedHashSet<String>(tokens.size)
            for (token in tokens) {
                val fingerprint = UpdateProtocol.normalizeSha256(token)
                    ?: throw IllegalArgumentException("RELEASE_CERT_SHA256 包含无效的 SHA-256 指纹项（需为 64 位十六进制）")
                normalized += fingerprint
            }
            return normalized
        }

        fun readApkSignerSha256(context: Context, apkFile: File): Set<String> {
            val pm = context.packageManager
            val info = readArchivePackageInfo(pm, apkFile.absolutePath) ?: return emptySet()
            val signatures = extractSignatures(info) ?: return emptySet()
            return signatures.mapNotNull { signature ->
                runCatching { sha256Hex(signature.toByteArray()) }.getOrNull()
            }.toSet()
        }

        private fun readArchivePackageInfo(pm: PackageManager, apkPath: String): PackageInfo? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                readArchivePackageInfoApi28(pm, apkPath)
            } else {
                readArchivePackageInfoLegacy(pm, apkPath)
            }

        @Suppress("DEPRECATION")
        private fun readArchivePackageInfoApi28(pm: PackageManager, apkPath: String): PackageInfo? =
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)

        @Suppress("DEPRECATION")
        private fun readArchivePackageInfoLegacy(pm: PackageManager, apkPath: String): PackageInfo? =
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)

        private fun extractSignatures(info: PackageInfo): Array<Signature>? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = info.signingInfo ?: return null
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
                else signingInfo.signingCertificateHistory
            } else {
                legacySignatures(info)
            }

        @Suppress("DEPRECATION")
        private fun legacySignatures(info: PackageInfo): Array<Signature>? = info.signatures

        private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
