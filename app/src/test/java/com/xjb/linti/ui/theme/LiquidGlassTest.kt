package com.xjb.linti.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.linti.domain.LiquidGlassLevel
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiquidGlassTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun allLevelsRenderWithoutThrowingUnderRobolectric() {
        compose.setContent {
            LintiTheme {
                CompositionLocalProvider(LocalHazeState provides HazeState()) {
                    Box(Modifier.size(200.dp)) {
                        Box(
                            Modifier.size(60.dp).testTag("glass-none")
                                .lintiGlass(RoundedCornerShape(16.dp), LiquidGlassLevel.NONE, DefaultLightPalette, false),
                        )
                        Box(
                            Modifier.size(60.dp).testTag("glass-standard")
                                .lintiGlass(RoundedCornerShape(16.dp), LiquidGlassLevel.STANDARD, DefaultLightPalette, false),
                        )
                        Box(
                            Modifier.size(60.dp).testTag("glass-extreme")
                                .lintiGlass(RoundedCornerShape(16.dp), LiquidGlassLevel.EXTREME, DefaultLightPalette, false),
                        )
                        Box(
                            Modifier.size(60.dp).testTag("glass-nohaze")
                                .lintiGlass(
                                    RoundedCornerShape(16.dp),
                                    LiquidGlassLevel.EXTREME,
                                    DefaultLightPalette,
                                    false,
                                    useHaze = false,
                                ),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("glass-none").assertIsDisplayed()
        compose.onNodeWithTag("glass-standard").assertIsDisplayed()
        compose.onNodeWithTag("glass-extreme").assertIsDisplayed()
        compose.onNodeWithTag("glass-nohaze").assertIsDisplayed()
    }

    @Test
    fun topBarGlassAllLevelsRenderWithoutThrowingUnderRobolectric() {
        compose.setContent {
            LintiTheme {
                CompositionLocalProvider(LocalHazeState provides HazeState()) {
                    Box(Modifier.size(200.dp)) {
                        Box(
                            Modifier.size(160.dp, 60.dp).testTag("topbar-none")
                                .lintiTopBarGlass(LiquidGlassLevel.NONE, DefaultLightPalette, false),
                        )
                        Box(
                            Modifier.size(160.dp, 60.dp).testTag("topbar-standard")
                                .lintiTopBarGlass(LiquidGlassLevel.STANDARD, DefaultLightPalette, false),
                        )
                        Box(
                            Modifier.size(160.dp, 60.dp).testTag("topbar-extreme-dark")
                                .lintiTopBarGlass(LiquidGlassLevel.EXTREME, DefaultDarkPalette, true),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("topbar-none").assertIsDisplayed()
        compose.onNodeWithTag("topbar-standard").assertIsDisplayed()
        compose.onNodeWithTag("topbar-extreme-dark").assertIsDisplayed()
    }

    @Test
    fun backdropBlurControllerTracksOverlayReferences() {
        val controller = BackdropBlurController()
        assertEquals(0, controller.activeOverlayCount)
        controller.acquire()
        controller.acquire()
        assertEquals(2, controller.activeOverlayCount)
        controller.release()
        assertEquals(1, controller.activeOverlayCount)
        controller.release()
        controller.release()
        assertEquals(0, controller.activeOverlayCount)
    }
}
