package com.xjb.linti.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全应用统一的窗口宽度分档：
 * - Compact: < 600dp（手机竖屏）
 * - Medium: 600dp..839dp（折叠屏 / 小平板 / 横屏手机）
 * - Expanded: >= 840dp（平板横屏 / 桌面宽屏，可启用双栏）
 */
enum class LintiWindowSize {
    Compact,
    Medium,
    Expanded,
}

val LintiCompactMaxWidth: Dp = 599.dp
val LintiExpandedMinWidth: Dp = 840.dp

fun lintiWindowSizeFor(width: Dp): LintiWindowSize = when {
    width < 600.dp -> LintiWindowSize.Compact
    width < LintiExpandedMinWidth -> LintiWindowSize.Medium
    else -> LintiWindowSize.Expanded
}

val LintiWindowSize.isCompact: Boolean get() = this == LintiWindowSize.Compact
val LintiWindowSize.isExpanded: Boolean get() = this == LintiWindowSize.Expanded
val LintiWindowSize.isAtLeastMedium: Boolean get() = this != LintiWindowSize.Compact

@Composable
fun rememberLintiWindowSize(): LintiWindowSize {
    val widthDp = LocalConfiguration.current.screenWidthDp
    return remember(widthDp) { lintiWindowSizeFor(widthDp.dp) }
}
