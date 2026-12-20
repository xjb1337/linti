package com.xjb.linti.ui

import android.app.Application
import com.xjb.linti.data.lanweb.LanWebController
import com.xjb.linti.data.lanweb.LanWebForegroundService
import kotlinx.coroutines.flow.StateFlow

/** 局域网 Web 刷题的 UI 协调器：连接前台服务启停与 [LanWebController] 状态流。 */
internal class LanWebCoordinator(
    private val application: Application,
    private val controller: LanWebController,
) {
    val state: StateFlow<LanWebUiState> = controller.state

    fun startServer() {
        controller.clearError()
        controller.clearIdleNotice()
        val serviceStarted = runCatching {
            LanWebForegroundService.start(application)
        }.isSuccess
        if (!serviceStarted) {
            // 部分系统/测试环境无法拉起前台服务时降级为进程内启动，不阻断本地使用
            controller.start()
        }
    }

    fun stopServer() {
        controller.stop(idleStopped = false)
        LanWebForegroundService.stop(application)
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
