package com.xjb.linti.data.lanweb

import android.content.Context
import com.xjb.linti.BuildConfig
import com.xjb.linti.data.explanation.AiExplanationRepository
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.data.prefs.QuizPreferences
import com.xjb.linti.data.repo.LintiRepository
import com.xjb.linti.ui.LanWebUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 局域网 Web 刷题服务的单实例运行时控制器：
 * 持有认证管理器、HTTP 服务、API 路由与空闲自动关闭监控，对外暴露只读 [StateFlow]。
 */
class LanWebController(
    private val context: Context,
    private val repository: LintiRepository,
    private val imageStore: QuestionImageStore,
    private val quizPreferences: QuizPreferences,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val preferredPort: Int = DEFAULT_PORT,
    private val idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
    private val idleCheckIntervalMs: Long = IDLE_CHECK_INTERVAL_MS,
    private val appVersion: String = BuildConfig.VERSION_NAME,
    private val addressResolver: () -> List<LanAddressOption> = LanNetworkResolver::resolveAddresses,
    private val assetProvider: (String) -> ByteArray? = { relativePath ->
        val normalized = relativePath.trimStart('/')
        runCatching {
            context.assets.open("web/$normalized").use { it.readBytes() }
        }.getOrNull()
    },
    private val aiExplanationRepository: AiExplanationRepository? = null,
    private val allowedPreviewRoots: List<File> = emptyList(),
) {
    private val authManager = LanAuthManager(nowProvider = clock)
    private val importService = LanImportService(
        repository = repository,
        allowedPreviewRoots = allowedPreviewRoots,
        clock = clock,
    )
    private val router = LanApiRouter(
        repository = repository,
        authManager = authManager,
        imageStore = imageStore,
        quizPreferences = quizPreferences,
        assetProvider = assetProvider,
        appVersion = appVersion,
        clock = clock,
        onSessionChanged = ::syncSessions,
        aiExplanationRepository = aiExplanationRepository,
        allowedHostProvider = { _state.value.addresses.mapTo(mutableSetOf()) { it.ip } },
        importService = importService,
    )
    private val server = LanHttpServer(
        handler = router,
        onActivity = ::onServerActivity,
        clock = clock,
    )

    internal val receivedRequests: Long get() = server.receivedRequests

    private val _state = MutableStateFlow(LanWebUiState())
    val state: StateFlow<LanWebUiState> = _state.asStateFlow()

    @Volatile
    var onStateChanged: ((LanWebUiState) -> Unit)? = null

    private val lifecycleLock = Any()
    private val lifecycleGeneration = AtomicLong(0L)
    private var startJob: Job? = null
    private var idleWatchJob: Job? = null
    private var startedAtMs: Long = 0L

    fun start(): Boolean {
        synchronized(lifecycleLock) {
            val current = _state.value
            if (current.running || current.starting) return true
            val gen = lifecycleGeneration.incrementAndGet()
            updateState {
                it.copy(
                    starting = true,
                    errorMessage = null,
                    idleStoppedNotice = false,
                )
            }
            startJob?.cancel()
            startJob = scope.launch(Dispatchers.IO) {
                try {
                    val now = clock()
                    val addresses = resolveAddressesSafe()
                    val boundPort: Int
                    val qrUrl: String
                    val selectedIndex: Int
                    synchronized(lifecycleLock) {
                        if (!isActive || lifecycleGeneration.get() != gen || !_state.value.starting) {
                            return@launch
                        }
                        authManager.rotateCredentials(now)
                        boundPort = server.start(preferredPort)
                        startedAtMs = now
                        selectedIndex = pickSelectedIndex(addresses, _state.value.selectedAddressIndex, _state.value.primaryAddress?.ip)
                        qrUrl = buildQrUrl(addresses, selectedIndex, boundPort, authManager.currentQrToken)
                        updateState {
                            it.copy(
                                running = true,
                                starting = false,
                                port = boundPort,
                                addresses = addresses,
                                selectedAddressIndex = selectedIndex,
                                pin = authManager.currentPin,
                                qrUrl = qrUrl,
                                connectedClients = 0,
                                clientLabels = emptyList(),
                                lastActivityAt = now,
                                errorMessage = null,
                                idleStoppedNotice = false,
                            )
                        }
                        startIdleWatcherLocked()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    synchronized(lifecycleLock) {
                        if (lifecycleGeneration.get() != gen) return@launch
                        runCatching { server.stop() }
                        authManager.clearAll()
                        router.closeAllSseStreams()
                        router.clearAllSessionLabelMaps()
                        idleWatchJob?.cancel()
                        idleWatchJob = null
                        updateState {
                            it.copy(
                                running = false,
                                starting = false,
                                pin = "",
                                qrUrl = "",
                                connectedClients = 0,
                                clientLabels = emptyList(),
                                errorMessage = "服务启动失败：${error.message ?: "请稍后重试"}",
                            )
                        }
                    }
                }
            }
            return true
        }
    }

    fun stop(idleStopped: Boolean = false) {
        synchronized(lifecycleLock) {
            lifecycleGeneration.incrementAndGet()
            startJob?.cancel()
            startJob = null
            idleWatchJob?.cancel()
            idleWatchJob = null
            runCatching { server.stop() }
            authManager.clearAll()
            router.closeAllSseStreams()
            router.clearAllSessionLabelMaps()
            startedAtMs = 0L
            updateState {
                it.copy(
                    running = false,
                    starting = false,
                    pin = "",
                    qrUrl = "",
                    connectedClients = 0,
                    clientLabels = emptyList(),
                    errorMessage = if (idleStopped) null else it.errorMessage,
                    idleStoppedNotice = idleStopped,
                )
            }
        }
    }

    fun refreshCredentials() {
        synchronized(lifecycleLock) {
            if (!_state.value.running) return
            val now = clock()
            authManager.rotateCredentials(now)
            router.closeAllSseStreams()
            router.clearAllSessionLabelMaps()
            updateState { current ->
                current.copy(
                    pin = authManager.currentPin,
                    qrUrl = buildQrUrl(current.addresses, current.selectedAddressIndex, current.port, authManager.currentQrToken),
                    connectedClients = 0,
                    clientLabels = emptyList(),
                )
            }
        }
    }

    fun selectAddress(index: Int) {
        updateState { current ->
            if (index !in current.addresses.indices) return@updateState current
            val qrUrl = if (current.running) {
                buildQrUrl(current.addresses, index, current.port, authManager.currentQrToken)
            } else {
                ""
            }
            current.copy(
                selectedAddressIndex = index,
                qrUrl = qrUrl,
            )
        }
    }

    fun refreshAddresses() {
        val addresses = resolveAddressesSafe()
        updateState { current ->
            val selectedIndex = pickSelectedIndex(addresses, current.selectedAddressIndex, current.primaryAddress?.ip)
            val qrUrl = if (current.running) {
                buildQrUrl(addresses, selectedIndex, current.port, authManager.currentQrToken)
            } else {
                ""
            }
            current.copy(
                addresses = addresses,
                selectedAddressIndex = selectedIndex,
                qrUrl = qrUrl,
            )
        }
    }

    fun clearError() {
        updateState { if (it.errorMessage == null) it else it.copy(errorMessage = null) }
    }

    fun attachImportQueue(queue: LanImportQueue?) {
        importService.attachQueue(queue)
    }

    fun clearIdleNotice() {
        updateState { if (!it.idleStoppedNotice) it else it.copy(idleStoppedNotice = false) }
    }

    fun setNotificationPermissionDenied(denied: Boolean) {
        updateState {
            if (it.notificationPermissionDenied == denied) it
            else it.copy(notificationPermissionDenied = denied)
        }
    }

    fun statusSummary(): String {
        val current = _state.value
        return when {
            current.starting -> "正在启动局域网服务…"
            !current.running -> "未开启"
            else -> {
                val urlPart = current.baseUrl ?: "等待连接 Wi-Fi"
                "$urlPart · 配对码 ${current.pin} · 已连 ${current.connectedClients} 台"
            }
        }
    }

    private fun startIdleWatcherLocked() {
        idleWatchJob?.cancel()
        idleWatchJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(idleCheckIntervalMs)
                if (!server.isRunning) break
                syncSessions()
                val lastActive = maxOf(server.lastActivityAt, startedAtMs)
                if (server.activeRequests == 0 && (clock() - lastActive) >= idleTimeoutMs) {
                    stop(idleStopped = true)
                    break
                }
            }
        }
    }

    private fun onServerActivity(timestamp: Long) {
        updateState(notify = false) { current ->
            if (!current.running || timestamp <= current.lastActivityAt) current
            else current.copy(lastActivityAt = timestamp)
        }
    }

    private fun syncSessions() {
        val sessions = authManager.activeSessions(clock())
        val labels = sessions.map { it.deviceLabel }
        updateState { current ->
            if (!current.running) current
            else if (current.connectedClients == sessions.size && current.clientLabels == labels) current
            else current.copy(
                connectedClients = sessions.size,
                clientLabels = labels,
            )
        }
    }

    private fun resolveAddressesSafe(): List<LanAddressOption> =
        runCatching { addressResolver() }.getOrDefault(emptyList())

    private fun pickSelectedIndex(
        addresses: List<LanAddressOption>,
        previousIndex: Int,
        previousIp: String?,
    ): Int {
        if (addresses.isEmpty()) return 0
        if (previousIp != null) {
            val matched = addresses.indexOfFirst { it.ip == previousIp }
            if (matched >= 0) return matched
        }
        return previousIndex.coerceIn(0, addresses.lastIndex)
    }

    private fun buildQrUrl(
        addresses: List<LanAddressOption>,
        selectedIndex: Int,
        port: Int,
        qrToken: String,
    ): String {
        val address = addresses.getOrNull(selectedIndex) ?: addresses.firstOrNull() ?: return ""
        if (qrToken.isBlank()) return ""
        return "http://${address.ip}:$port/auth/qr?t=$qrToken"
    }

    private inline fun updateState(
        notify: Boolean = true,
        transform: (LanWebUiState) -> LanWebUiState,
    ) {
        var changed = false
        var latest = _state.value
        _state.update { current ->
            val next = transform(current)
            changed = next != current
            latest = next
            next
        }
        if (changed && notify) {
            onStateChanged?.invoke(latest)
        }
    }

    companion object {
        const val DEFAULT_PORT = 8088
        const val IDLE_TIMEOUT_MS = 30L * 60L * 1000L
        const val IDLE_CHECK_INTERVAL_MS = 60L * 1000L
    }
}
