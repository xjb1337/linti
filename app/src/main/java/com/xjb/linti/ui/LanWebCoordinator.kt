package com.xjb.linti.ui

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkRequest
import com.xjb.linti.data.lanweb.LanWebController
import com.xjb.linti.data.lanweb.LanWebForegroundService
import com.xjb.linti.data.lanweb.LanImportQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 局域网 Web 刷题的 UI 协调器：连接前台服务启停、网络变化监听与 [LanWebController] 状态流。 */
internal class LanWebCoordinator(
    private val application: Application,
    private val controller: LanWebController,
    private val scope: CoroutineScope? = null,
    importQueue: LanImportQueue? = null,
) {
    val state: StateFlow<LanWebUiState> = controller.state

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var stateObserverJob: Job? = null
    private var startupTimeoutJob: Job? = null

    init {
        controller.attachImportQueue(importQueue)
        if (scope != null) {
            stateObserverJob = scope.launch {
                controller.state
                    .map { it.running || it.starting }
                    .distinctUntilChanged()
                    .collect { active ->
                        startupTimeoutJob?.cancel()
                        startupTimeoutJob = null
                        if (!active) {
                            unregisterNetworkCallback()
                        }
                    }
            }
        }
    }

    fun startServer() {
        controller.clearError()
        controller.clearIdleNotice()
        startupTimeoutJob?.cancel()
        startupTimeoutJob = null
        registerNetworkCallback()
        val serviceStarted = runCatching {
            LanWebForegroundService.start(application)
        }.isSuccess
        if (!serviceStarted) {
            // 部分系统/测试环境无法拉起前台服务时降级为进程内启动，不阻断本地使用
            if (!controller.start()) {
                unregisterNetworkCallback()
            }
        } else if (scope != null) {
            // 若前台服务拉起成功但内部异步启动失败且未触发 active 状态切换，超时后释放网络回调
            startupTimeoutJob = scope.launch {
                delay(STARTUP_CALLBACK_TIMEOUT_MS)
                val current = controller.state.value
                if (!current.running && !current.starting) {
                    unregisterNetworkCallback()
                }
            }
        }
    }

    fun stopServer() {
        startupTimeoutJob?.cancel()
        startupTimeoutJob = null
        unregisterNetworkCallback()
        // controller.stop() triggers onStateChanged -> LanWebForegroundService stops foreground & self cleanly.
        controller.stop(idleStopped = false)
    }

    fun onCleared() {
        startupTimeoutJob?.cancel()
        startupTimeoutJob = null
        stateObserverJob?.cancel()
        stateObserverJob = null
        unregisterNetworkCallback()
        controller.attachImportQueue(null)
    }

    private companion object {
        const val STARTUP_CALLBACK_TIMEOUT_MS = 10_000L
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = runCatching { application.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                controller.refreshAddresses()
            }

            override fun onLost(network: Network) {
                controller.refreshAddresses()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                controller.refreshAddresses()
            }
        }
        val request = NetworkRequest.Builder().build()
        if (runCatching { cm.registerNetworkCallback(request, callback) }.isSuccess) {
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = runCatching { application.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    fun refreshCredentials() {
        controller.refreshCredentials()
    }

    fun selectAddress(index: Int) {
        controller.selectAddress(index)
    }

    fun refreshAddresses() {
        controller.refreshAddresses()
    }

    fun setNotificationPermissionDenied(denied: Boolean) {
        controller.setNotificationPermissionDenied(denied)
    }

    fun dismissError() {
        controller.clearError()
    }

    fun dismissIdleNotice() {
        controller.clearIdleNotice()
    }
}
