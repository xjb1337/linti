package com.xjb.linti.ui.screens

import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.lanweb.LanWebDiagnostics
import com.xjb.linti.ui.components.LintiSheet
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LocalLintiPalette

@Composable
internal fun LanWebKeepAliveControls(running: Boolean) {
    val palette = LocalLintiPalette.current
    var diagnostics by remember { mutableStateOf(false) }
    var blackout by remember(running) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HeroPillActionButton(
                text = "连接诊断",
                onClick = { diagnostics = true },
                modifier = Modifier.weight(1f),
            )
            if (running) {
                HeroPillActionButton(
                    text = "黑屏保活",
                    onClick = { blackout = true },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (running) {
            Text(
                "息屏断连时可用黑屏保活。屏幕仍亮着，不会锁屏，会增加耗电。轻触屏幕即可退出。",
                style = MaterialTheme.typography.labelSmall,
                color = palette.heroSecondary,
            )
        }
    }
    if (diagnostics) DiagnosticsDialog { diagnostics = false }
    if (running && blackout) BlackScreenDialog { blackout = false }
}

@Composable
private fun HeroPillActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    OutlinedButton(
        onClick = onClick,
        shape = CircleShape,
        border = BorderStroke(LintiBorders.hairline, palette.onHeroContainer.copy(alpha = 0.22f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = palette.onHeroContainer.copy(alpha = 0.10f),
            contentColor = palette.onHeroContainer,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DiagnosticsDialog(onDismiss: () -> Unit) {
    val entries by LanWebDiagnostics.entries.collectAsStateWithLifecycle()
    val palette = LocalLintiPalette.current
    val clipboard = LocalClipboardManager.current
    val joinedText = remember(entries) { entries.joinToString("\n\n") }
    var copied by remember { mutableStateOf(false) }

    LintiSheet(title = "连接诊断", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "ColorOS 用户可在临题的应用信息中允许后台活动，并检查电池优化设置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                Text(
                    "断连后请对照息屏、亮屏与心跳时间。记录仅保留在本机内存，最新在前，可复制排查。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
                SelectionContainer {
                    Text(
                        joinedText.ifEmpty { "暂无记录，开启服务后再查看。" },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textPrimary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedActionButton(
                    text = if (copied) "已复制" else "复制全部",
                    icon = Icons.Outlined.ContentCopy,
                    compact = true,
                    enabled = joinedText.isNotEmpty(),
                    onClick = {
                        clipboard.setText(AnnotatedString(joinedText))
                        copied = true
                    },
                    modifier = Modifier.weight(1f),
                )
                PrimaryActionButton(
                    text = "关闭",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun BlackScreenDialog(onDismiss: () -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDismiss() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Only the temporary dialog window owns the brightness override and keep-awake flag.
        val view = LocalView.current
        val window = (view.parent as DialogWindowProvider).window
        DisposableEffect(window) {
            val previous = window.attributes.screenBrightness
            window.attributes = window.attributes.apply { screenBrightness = 0.01f }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val bars = WindowCompat.getInsetsController(window, view)
            val previousBehavior = bars.systemBarsBehavior
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                bars.systemBarsBehavior = previousBehavior
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                window.attributes = window.attributes.apply { screenBrightness = previous }
            }
        }
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black)
                .testTag("lanweb-black-screen")
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = "退出黑屏保活",
                    onClick = onDismiss,
                ),
        )
    }
}
