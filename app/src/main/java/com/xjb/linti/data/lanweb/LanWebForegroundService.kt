package com.xjb.linti.data.lanweb

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xjb.linti.LintiApp
import com.xjb.linti.MainActivity
import com.xjb.linti.R
import com.xjb.linti.ui.LanWebUiState

/**
 * 局域网 Web 刷题前台服务：保活嵌入式 HTTP 服务，常驻低优先级静音通知并提供一键停止按钮。
 */
class LanWebForegroundService : Service() {
    private val controller: LanWebController
        get() = (application as LintiApp).container.lanWebController

    private val stateListener: (LanWebUiState) -> Unit = ::handleStateChanged
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            controller.stop(idleStopped = false)
            stopSelfCleanly(startId)
            return START_NOT_STICKY
        }

        controller.onStateChanged = stateListener
        acquireKeepAliveLocks()
        val notification = buildNotification(controller.state.value)
        startForegroundCompat(notification)

        val current = controller.state.value
        if (!current.running && !current.starting) {
            controller.start()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        controller.stop(idleStopped = true)
        stopSelfCleanly(startId)
    }

    override fun onDestroy() {
        if (controller.onStateChanged === stateListener) {
            controller.onStateChanged = null
        }
        val current = controller.state.value
        if (current.running || current.starting) {
            controller.stop(idleStopped = false)
        }
        releaseKeepAliveLocks()
        super.onDestroy()
    }

    private fun handleStateChanged(state: LanWebUiState) {
        if (!state.running && !state.starting) {
            if (controller.onStateChanged === stateListener) {
                controller.onStateChanged = null
            }
            releaseKeepAliveLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (canPostNotification()) {
            val manager = getSystemService(NotificationManager::class.java)
            runCatching {
                manager?.notify(NOTIFICATION_ID, buildNotification(state))
            }
        }
    }

    private fun stopSelfCleanly(startId: Int) {
        if (controller.onStateChanged === stateListener) {
            controller.onStateChanged = null
        }
        releaseKeepAliveLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun acquireKeepAliveLocks() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(MAX_WAKE_LOCK_TIMEOUT_MS)
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            if (wm != null && wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, WIFI_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseKeepAliveLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "电脑 / 平板刷题服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "局域网 Web 刷题服务运行状态与快捷停止入口"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: LanWebUiState): Notification {
        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_LAN_WEB, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN_APP,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, LanWebForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP_SERVICE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val contentText = when {
            state.starting -> "正在启动局域网服务…"
            !state.running -> "服务已停止"
            else -> {
                val urlPart = state.baseUrl ?: "等待连接 Wi-Fi"
                "$urlPart · 配对码 ${state.pin} · 已连 ${state.connectedClients} 台"
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("临题 · 电脑/平板刷题运行中")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "停止服务", stopPendingIntent)
            .build()
    }

    private fun canPostNotification(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val ACTION_START = "com.xjb.linti.action.LAN_WEB_START"
        const val ACTION_STOP = "com.xjb.linti.action.LAN_WEB_STOP"
        const val EXTRA_OPEN_LAN_WEB = "open_lan_web"
        const val CHANNEL_ID = "lan_web_service"
        const val NOTIFICATION_ID = 41088

        private const val WAKE_LOCK_TAG = "linti:lan_web_keepalive"
        private const val WIFI_LOCK_TAG = "linti:lan_web_wifi"
        // Android 14+ dataSync 前台服务上限为 6 小时，与 WakeLock 安全上限对齐防泄漏。
        private const val MAX_WAKE_LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L

        private const val REQUEST_OPEN_APP = 4101
        private const val REQUEST_STOP_SERVICE = 4102

        fun start(context: Context) {
            val intent = Intent(context, LanWebForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, LanWebForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
