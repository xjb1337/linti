package com.xjb.linti.ui.nav

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.BottomBarStyle
import com.xjb.linti.ui.theme.LintiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = Application::class)
class BottomBarAnimationTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun floatingBottomBarSupportsRapidClickTransitionsAndSelectionState() {
        var currentRoute by mutableStateOf(Routes.Home)
        val visited = mutableListOf<String>()
        compose.setContent {
            LintiTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    LintiBottomBar(
                        currentRoute = currentRoute,
                        onNavigate = { route ->
                            visited += route
                            currentRoute = route
                        },
                        style = BottomBarStyle.FLOATING,
                    )
                }
            }
        }

        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertIsSelected()

        // 跨格切换：学习 -> 我的 -> 题库 -> 学习
        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").assertIsSelected()

        compose.onNodeWithTag("bottom-nav-${Routes.Banks}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("bottom-nav-${Routes.Banks}").assertIsSelected()

        compose.onNodeWithTag("bottom-nav-${Routes.Home}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertIsSelected()

        assertEquals(listOf(Routes.Settings, Routes.Banks, Routes.Home), visited)
    }

    @Test
    fun fixedBottomBarSupportsClickTransitions() {
        var currentRoute by mutableStateOf(Routes.Home)
        compose.setContent {
            LintiTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    LintiBottomBar(
                        currentRoute = currentRoute,
                        onNavigate = { currentRoute = it },
                        style = BottomBarStyle.FIXED,
                    )
                }
            }
        }

        compose.onNodeWithTag("bottom-nav-${Routes.Home}").assertIsSelected()
        compose.onNodeWithTag("bottom-nav-${Routes.Banks}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("bottom-nav-${Routes.Banks}").assertIsSelected()

        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").assertIsSelected()
    }

    @Test
    fun floatingBottomBarSupportsHorizontalDragScrubbing() {
        var currentRoute by mutableStateOf(Routes.Home)
        compose.setContent {
            LintiTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    LintiBottomBar(
                        currentRoute = currentRoute,
                        onNavigate = { currentRoute = it },
                        style = BottomBarStyle.FLOATING,
                    )
                }
            }
        }

        // 从“学习”格中心向右拖拽两个格子宽度到“我的”
        compose.onNodeWithTag("bottom-nav-${Routes.Home}").performTouchInput {
            val start = Offset(centerX, centerY)
            val end = Offset(centerX + width * 2f, centerY)
            swipe(start = start, end = end, durationMillis = 240)
        }
        compose.waitForIdle()

        assertEquals(Routes.Settings, currentRoute)
        compose.onNodeWithTag("bottom-nav-${Routes.Settings}").assertIsSelected()
    }
}
