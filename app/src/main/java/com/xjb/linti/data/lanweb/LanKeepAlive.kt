package com.xjb.linti.data.lanweb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Owned by the foreground service. Start, stop, receivers and lock checks run on the main thread. */
internal class LanKeepAlive(
    private val app: Context,
    private val receivedRequests: () -> Long,
    private val refreshAddresses: () -> Unit,
) {
    private val power = app.getSystemService(PowerManager::class.java)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    internal val cpuHeld get() = cpu?.isHeld == true
    private var receiverRegistered = false
    private var networkRegistered = false
    private var deadline = 0L
    private var lastTick = 0L
    private var lastCount = 0L
    private var lastUptime = 0L
    private var worker: CoroutineScope? = null
    private var refresh: Channel<Unit>? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> checkHealth("进入息屏")
                Intent.ACTION_SCREEN_ON -> checkHealth("屏幕点亮")
                else -> checkHealth("省电状态变化")
            }
        }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            checkHealth("网络配置更新")
        }

        override fun onLost(network: Network) {
            checkHealth("默认网络丢失")
        }
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (worker == null) return
            checkHealth("心跳")
            main.postDelayed(this, CHECK_MS)
        }
    }

    fun start() {
        if (worker != null) return
        lastTick = SystemClock.elapsedRealtime()
        lastCount = receivedRequests()
        lastUptime = SystemClock.uptimeMillis()
        deadline = lastTick + MAX_LOCK_MS
        val changes = Channel<Unit>(Channel.CONFLATED)
        refresh = changes
        worker = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope ->
            scope.launch {
                for (change in changes) attempt("更新局域网地址") { refreshAddresses() }
            }
        }
        checkHealth("服务启动")
        attempt("监听屏幕") {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        attempt("监听网络") {
            checkNotNull(connectivity).registerDefaultNetworkCallback(network, main)
            networkRegistered = true
        }
        main.postDelayed(heartbeat, CHECK_MS)
    }

    fun stop() {
        if (worker == null) return
        worker?.cancel()
        worker = null
        refresh?.close()
        refresh = null
        main.removeCallbacks(heartbeat)
        if (networkRegistered) attempt("移除网络监听") { connectivity?.unregisterNetworkCallback(network) }
        if (receiverRegistered) attempt("移除屏幕监听") { app.unregisterReceiver(receiver) }
        networkRegistered = false
        receiverRegistered = false
        attempt("释放 CPU 锁") { if (cpuHeld) cpu?.release() }
        attempt("释放 Wi-Fi 锁") { if (wifi?.isHeld == true) wifi?.release() }
        cpu = null
        wifi = null
        LanWebDiagnostics.screenOff.value = false
        LanWebDiagnostics.record("服务停止")
    }

    private fun checkHealth(event: String) {
        if (worker == null) return
        val now = SystemClock.elapsedRealtime()
        val uptime = SystemClock.uptimeMillis()
        val sleptMs = (now - lastTick) - (uptime - lastUptime)
        val count = receivedRequests()
        maintainLocks(deadline - now)
        attempt("读取电源状态") {
            val pm = checkNotNull(power)
            val off = !pm.isInteractive
            LanWebDiagnostics.screenOff.value = off
            val screen = if (off) "息屏" else "亮屏"
            val lock = if (cpuHeld) "持有" else "未持有"
            val standby = Build.VERSION.SDK_INT >= 33 && pm.isLowPowerStandbyEnabled
            val flags = listOfNotNull(
                "省电".takeIf { pm.isPowerSaveMode },
                "设备空闲".takeIf { pm.isDeviceIdleMode },
                when {
                    !standby -> null
                    Build.VERSION.SDK_INT < 34 -> "低功耗待机已启用"
                    pm.isExemptFromLowPowerStandby -> "低功耗待机已豁免"
                    else -> "低功耗待机未豁免"
                },
                "系统休眠 ${sleptMs / 1000}s".takeIf { sleptMs >= 1000L },
                "电池优化未豁免".takeUnless { pm.isIgnoringBatteryOptimizations(app.packageName) },
            ).joinToString(" ")
            LanWebDiagnostics.record(
                "$event · $screen · CPU 锁$lock · ${(now - lastTick) / 1000}s 内收到 ${count - lastCount} 个请求 $flags",
            )
        }
        lastTick = now
        lastCount = count
        lastUptime = uptime
        // Hotspot interface changes do not necessarily trigger default-network callbacks.
        refresh?.trySend(Unit)
    }

    private fun maintainLocks(remaining: Long) {
        if (remaining > 0 && !cpuHeld) attempt("申请 CPU 锁") {
            val lock = cpu ?: checkNotNull(power)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linti:lan_web_keepalive")
                .apply { setReferenceCounted(false) }
            cpu = lock
            lock.acquire(remaining)
        }
        if (wifi?.isHeld != true) attempt("申请 Wi-Fi 锁") {
            val manager = checkNotNull(app.applicationContext.getSystemService(WifiManager::class.java))
            // Android 14+ maps HIGH_PERF to LOW_LATENCY, which only works with the screen on.
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT < 34) WifiManager.WIFI_MODE_FULL_HIGH_PERF
                else WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            val lock = wifi ?: manager.createWifiLock(mode, "linti:lan_web_wifi").apply {
                setReferenceCounted(false)
            }
            wifi = lock
            lock.acquire()
            LanWebDiagnostics.record(if (Build.VERSION.SDK_INT < 34) "已申请高性能 Wi-Fi 锁" else "已申请低延迟 Wi-Fi 锁（仅亮屏前台生效）")
        }
    }

    private inline fun attempt(action: String, task: () -> Unit) {
        try {
            task()
        } catch (failure: RuntimeException) {
            LanWebDiagnostics.record("$action 失败（${failure.javaClass.simpleName}）")
        }
    }

    private companion object {
        const val CHECK_MS = 15_000L
        const val MAX_LOCK_MS = 6L * 60 * 60 * 1000
    }
}
