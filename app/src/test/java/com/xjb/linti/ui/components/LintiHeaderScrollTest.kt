package com.xjb.linti.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.ui.theme.LintiPageBackground
import com.xjb.linti.ui.theme.LintiTheme
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalUnconsumedTopInset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-xxhdpi", application = android.app.Application::class)
class LintiHeaderScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fixedHeaderCollapsesAndKeepsBackAction() {
        var wentBack = false
        compose.setContent {
            LintiTheme {
                LintiPageBackground {
                    Column(Modifier.fillMaxSize()) {
                        LintiPageHeader("虚构页面", subtitle = "状态", onBack = { wentBack = true })
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("scroll-content")) {
                            Spacer(Modifier.height(2000.dp))
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("scroll-content").performTouchInput { swipeUp() }
        compose.onNodeWithTag("linti-header-compact").assertIsDisplayed()
        val titleCenter = compose.onNodeWithText("虚构页面").fetchSemanticsNode().boundsInRoot.center.x
        val pageCenter = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(kotlin.math.abs(titleCenter - pageCenter) < 1f)
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { assertTrue(wentBack) }
        compose.onNodeWithTag("scroll-content").performTouchInput { swipeDown() }
        compose.onNodeWithTag("linti-header-compact").assertDoesNotExist()
    }

    @Test fun collapsingPageTopBarExtendsThroughStatusBarInsetAndAvoidsDoublePadding() {
        var densityScale = 1f
        compose.setContent {
            densityScale = LocalDensity.current.density
            LintiTheme {
                LintiPageBackground {
                    CompositionLocalProvider(
                        LocalEdgeToEdgeTopPadding provides 32.dp,
                        LocalUnconsumedTopInset provides 32.dp,
                    ) {
                        val listState = rememberLazyListState()
                        LintiCollapsingPage("我的", listState) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize().testTag("collapsing-list"),
                                contentPadding = PaddingValues(top = LocalEdgeToEdgeTopPadding.current),
                            ) {
                                item {
                                    LintiPageHeader("我的", modifier = Modifier.testTag("expanded-header"))
                                }
                                item {
                                    Spacer(Modifier.height(1600.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val expandedTopDp = compose.onNodeWithTag("expanded-header").fetchSemanticsNode().boundsInRoot.top / densityScale
        assertEquals(32f, expandedTopDp, 1.5f)
        compose.onNodeWithTag("linti-collapsing-top-bar").assertDoesNotExist()

        compose.onNodeWithTag("collapsing-list").performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag("linti-collapsing-top-bar").assertIsDisplayed()
        val barBounds = compose.onNodeWithTag("linti-collapsing-top-bar").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, barBounds.top, 0.5f)
        assertTrue(barBounds.height / densityScale >= 86f)
    }
}
