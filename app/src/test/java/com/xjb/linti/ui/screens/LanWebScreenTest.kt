package com.xjb.linti.ui.screens

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.data.lanweb.LanAddressOption
import com.xjb.linti.ui.LanWebUiState
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class LanWebScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun stoppedStateShowsStartButtonAndGuide() {
        var started = false
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    LanWebScreenContent(
                        state = LanWebUiState(running = false),
                        onBack = {},
                        onStart = { started = true },
                        onStop = {},
                        onRefreshCredentials = {},
                        onSelectAddress = {},
                        onRefreshAddresses = {},
                        onCopyUrl = {},
                        onDismissError = {},
                        onDismissIdleNotice = {},
                    )
                }
            }
        }

        compose.onNodeWithText("未开启").assertIsDisplayed()
        compose.onNodeWithTag("lanweb-toggle-button").assertIsDisplayed().performClick()
        assertTrue(started)
        compose.onNodeWithTag("lanweb-qr").assertDoesNotExist()
    }

    @Test fun runningStateShowsQrPinUrlAndTriggersActions() {
        var refreshCount = 0
        var stopCount = 0
        var selectedIndex = -1
        var copiedUrl: String? = null
        val addresses = listOf(
            LanAddressOption(interfaceName = "wlan0", ip = "192.168.1.5", label = "Wi-Fi", priority = 1),
            LanAddressOption(interfaceName = "tun0", ip = "100.64.0.8", label = "Tailscale", priority = 4),
        )
        var currentState by mutableStateOf(
            LanWebUiState(
                running = true,
                port = 8088,
                addresses = addresses,
                selectedAddressIndex = 0,
                pin = "482913",
                qrUrl = "http://192.168.1.5:8088/auth/qr?t=0123456789abcdef0123456789abcdef",
                connectedClients = 2,
                clientLabels = listOf("iPad Safari", "Chrome (Windows)"),
                idleStoppedNotice = false,
                notificationPermissionDenied = true,
            ),
        )

        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    LanWebScreenContent(
                        state = currentState,
                        onBack = {},
                        onStart = {},
                        onStop = { stopCount++ },
                        onRefreshCredentials = { refreshCount++ },
                        onSelectAddress = {
                            selectedIndex = it
                            currentState = currentState.copy(selectedAddressIndex = it)
                        },
                        onRefreshAddresses = {},
                        onCopyUrl = { copiedUrl = it },
                        onDismissError = {},
                        onDismissIdleNotice = {},
                    )
                }
            }
        }

        compose.onNodeWithText("运行中").assertIsDisplayed()
        compose.onNodeWithTag("lanweb-client-count").assertIsDisplayed()
        compose.onNodeWithTag("lanweb-qr").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("lanweb-pin").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("482 913").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("lanweb-url").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("http://192.168.1.5:8088").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("lanweb-notification-banner").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("lanweb-copy-url").performScrollTo().performClick()
        assertEquals("http://192.168.1.5:8088", copiedUrl)

        compose.onNodeWithTag("lanweb-refresh-pin").performScrollTo().performClick()
        assertEquals(1, refreshCount)

        compose.onNodeWithText("Tailscale · 100.64.0.8").performScrollTo().performClick()
        assertEquals(1, selectedIndex)
        compose.onNodeWithText("http://100.64.0.8:8088").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("lanweb-toggle-button").performScrollTo().performClick()
        assertEquals(1, stopCount)
    }

    @Test fun idleNoticeCanBeDismissed() {
        var dismissed = false
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    LanWebScreenContent(
                        state = LanWebUiState(running = false, idleStoppedNotice = true),
                        onBack = {},
                        onStart = {},
                        onStop = {},
                        onRefreshCredentials = {},
                        onSelectAddress = {},
                        onRefreshAddresses = {},
                        onCopyUrl = {},
                        onDismissError = {},
                        onDismissIdleNotice = { dismissed = true },
                    )
                }
            }
        }

        compose.onNodeWithTag("lanweb-idle-banner").assertIsDisplayed()
        compose.onNodeWithText("已空闲 30 分钟，服务已自动关闭").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭提示").performClick()
        assertTrue(dismissed)
    }

    @Test fun batteryOptimizationBannerTriggersSettingsAction() {
        var requested = false
        compose.setContent {
            LintiTheme {
                Surface(Modifier.fillMaxSize()) {
                    LanWebScreenContent(
                        state = LanWebUiState(running = false),
                        onBack = {},
                        onStart = {},
                        onStop = {},
                        onRefreshCredentials = {},
                        onSelectAddress = {},
                        onRefreshAddresses = {},
                        onCopyUrl = {},
                        onDismissError = {},
                        onDismissIdleNotice = {},
                        showBatteryOptimizationHint = true,
                        onRequestIgnoreBatteryOptimizations = { requested = true },
                    )
                }
            }
        }

        compose.onNodeWithTag("lanweb-battery-banner").assertIsDisplayed()
        compose.onNodeWithTag("lanweb-battery-action").performClick()
        assertTrue(requested)
    }

    @Test fun blackScreenIsOptionalAndClosesOnTapOrServiceStop() {
        var running by mutableStateOf(false)
        compose.setContent { LintiTheme { LanWebKeepAliveControls(running) } }

        compose.onNodeWithText("黑屏保活").assertDoesNotExist()
        compose.runOnIdle { running = true }
        compose.onNodeWithTag("lanweb-black-screen").assertDoesNotExist()
        compose.onNodeWithText("黑屏保活").performClick()
        compose.onNodeWithTag("lanweb-black-screen").assertIsDisplayed().performClick()
        compose.onNodeWithTag("lanweb-black-screen").assertDoesNotExist()

        compose.onNodeWithText("黑屏保活").performClick()
        compose.onNodeWithTag("lanweb-black-screen").assertIsDisplayed()
        compose.runOnIdle { running = false }
        compose.onNodeWithTag("lanweb-black-screen").assertDoesNotExist()
        compose.runOnIdle { running = true }
        compose.onNodeWithTag("lanweb-black-screen").assertDoesNotExist()
    }

    @Test fun diagnosticsRemainAvailableAfterServiceStops() {
        compose.setContent { LintiTheme { LanWebKeepAliveControls(running = false) } }
        compose.onNodeWithText("连接诊断").performClick()
        compose.onNodeWithText("ColorOS", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithText("ColorOS", substring = true).assertDoesNotExist()
    }
}
