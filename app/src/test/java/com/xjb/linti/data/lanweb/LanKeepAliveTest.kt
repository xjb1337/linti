package com.xjb.linti.data.lanweb

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.time.Duration

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class LanKeepAliveTest {
    @Test fun transitionsAreObservedOnlyWhileRunning() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val power = requireNotNull(app.getSystemService(PowerManager::class.java))
        val monitor = LanKeepAlive(app, { 3L }, {})
        monitor.start()
        monitor.start()
        assertTrue(monitor.cpuHeld)
        shadowOf(power).turnScreenOn(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(LanWebDiagnostics.screenOff.value)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
        assertTrue(LanWebDiagnostics.entries.value.any { it.contains("心跳") && it.contains("息屏") })
        monitor.stop()
        monitor.stop()
        assertFalse(monitor.cpuHeld)
        assertFalse(LanWebDiagnostics.screenOff.value)
        val last = LanWebDiagnostics.entries.value
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        assertEquals(last, LanWebDiagnostics.entries.value)
    }

    @Test fun lostWakeLockIsRestoredDuringScreenOffWithoutChangingTheSession() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val power = requireNotNull(app.getSystemService(PowerManager::class.java))
        val monitor = LanKeepAlive(app, { 0L }, {})
        monitor.start()
        try {
            shadowOf(power).turnScreenOn(false)
            shadowOf(Looper.getMainLooper()).idle()
            val lock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
            lock.release()
            assertFalse(monitor.cpuHeld)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
            assertTrue(lock.isHeld)
            assertTrue(LanWebDiagnostics.screenOff.value)
        } finally {
            monitor.stop()
        }
        assertFalse(monitor.cpuHeld)
    }

    @Test fun logRetainsOnlyRecentEntriesInReverseOrder() {
        repeat(200) { LanWebDiagnostics.record("测试 $it") }
        val entries = LanWebDiagnostics.entries.value
        assertEquals(80, entries.size)
        assertTrue(entries.first().endsWith("测试 199"))
        assertTrue(entries.last().endsWith("测试 120"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LanEventHeartbeatTest {
    @Test fun sendsImmediatelyWhenScreenTurnsOffAndRestoresNormalRate() = runTest {
        val events = mutableListOf<Long>()
        val screenOff = kotlinx.coroutines.flow.MutableStateFlow(false)
        backgroundScope.launch {
            sendEventHeartbeats(screenOff) { events.add(testScheduler.currentTime) }
        }
        advanceTimeBy(1_000)
        screenOff.value = true
        advanceTimeBy(5_001)
        assertEquals(listOf(1_000L, 6_000L), events)
        screenOff.value = false
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(listOf(1_000L, 6_000L, 26_001L), events)
    }
}
