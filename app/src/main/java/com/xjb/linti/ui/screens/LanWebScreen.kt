package com.xjb.linti.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.lanweb.QrCodeEncoder
import com.xjb.linti.data.lanweb.QrMatrix
import com.xjb.linti.ui.LanWebUiState
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.SectionHeader
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.ui.theme.bestOnColor
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun LanWebScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.lanWebState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryOptimized by remember { mutableStateOf(!isIgnoringBatteryOptimizations(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryOptimized = !isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.setLanWebNotificationPermissionDenied(!granted)
        viewModel.startLanWebServer()
    }

    LaunchedEffect(Unit) {
        viewModel.refreshLanWebAddresses()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted && state.notificationPermissionDenied) {
                viewModel.setLanWebNotificationPermissionDenied(false)
            }
        }
    }

    val onStartClick: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setLanWebNotificationPermissionDenied(false)
            viewModel.startLanWebServer()
        }
    }

    LanWebScreenContent(
        state = state,
        onBack = onBack,
        onStart = onStartClick,
        onStop = viewModel::stopLanWebServer,
        onRefreshCredentials = {
            viewModel.refreshLanWebCredentials()
            viewModel.showMessage("配对码已刷新，旧连接已断开")
        },
        onSelectAddress = viewModel::selectLanWebAddress,
        onRefreshAddresses = viewModel::refreshLanWebAddresses,
        onCopyUrl = { url ->
            clipboard.setText(AnnotatedString(url))
            viewModel.showMessage("访问地址已复制")
        },
        onDismissError = viewModel::dismissLanWebError,
        onDismissIdleNotice = viewModel::dismissLanWebIdleNotice,
        showBatteryOptimizationHint = batteryOptimized,
        onRequestIgnoreBatteryOptimizations = {
            requestIgnoreBatteryOptimizations(context)
        },
    )
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java) ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun requestIgnoreBatteryOptimizations(context: Context) {
    val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(directIntent) }.isSuccess) return

    val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(listIntent) }.isSuccess) return

    val detailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(detailsIntent) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanWebScreenContent(
    state: LanWebUiState,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRefreshCredentials: () -> Unit,
    onSelectAddress: (Int) -> Unit,
    onRefreshAddresses: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onDismissError: () -> Unit,
    onDismissIdleNotice: () -> Unit,
    showBatteryOptimizationHint: Boolean = false,
    onRequestIgnoreBatteryOptimizations: () -> Unit = {},
) {
    val palette = LocalLintiPalette.current
    val pageListState = rememberLazyListState()
    val qrMatrix = remember(state.qrUrl) {
        if (state.qrUrl.isBlank()) null
        else runCatching { QrCodeEncoder.encode(state.qrUrl) }.getOrNull()
    }

    LintiCollapsingPage("电脑 / 平板刷题", pageListState, onBack = onBack) {
        LazyColumn(
            state = pageListState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = LocalEdgeToEdgeTopPadding.current,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                LintiPageHeader(title = "电脑 / 平板刷题", onBack = onBack)
            }

            item {
                LanWebHeroCard(
                    state = state,
                    onToggle = { if (state.running) onStop() else onStart() },
                )
            }

            if (state.errorMessage != null) {
                item {
                    NoticeBanner(
                        text = state.errorMessage,
                        contentColor = palette.error,
                        backgroundColor = palette.errorSoft,
                        onDismiss = onDismissError,
                        testTag = "lanweb-error-banner",
                    )
                }
            }

            if (state.idleStoppedNotice) {
                item {
                    NoticeBanner(
                        text = "已空闲 30 分钟，服务已自动关闭",
                        contentColor = palette.warning,
                        backgroundColor = palette.warningSoft,
                        onDismiss = onDismissIdleNotice,
                        testTag = "lanweb-idle-banner",
                    )
                }
            }

            if (showBatteryOptimizationHint) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.warningSoft)
                            .border(
                                LintiBorders.hairline,
                                palette.warning.copy(alpha = 0.22f),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                            .testTag("lanweb-battery-banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Outlined.BatterySaver,
                            contentDescription = null,
                            tint = palette.warning,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "手机息屏后可能休眠断连，建议允许后台无限制运行。",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.warning,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = onRequestIgnoreBatteryOptimizations,
                            shape = CircleShape,
                            border = BorderStroke(LintiBorders.hairline, palette.warning.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = palette.warning,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("lanweb-battery-action"),
                        ) {
                            Text(
                                text = "去设置",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (state.notificationPermissionDenied) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.warningSoft)
                            .border(
                                LintiBorders.hairline,
                                palette.warning.copy(alpha = 0.22f),
                                RoundedCornerShape(14.dp),
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("lanweb-notification-banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Outlined.NotificationsOff,
                            contentDescription = null,
                            tint = palette.warning,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "未授予通知权限，服务仍可运行，但通知栏不显示快捷停止入口。",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.warning,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            item {
                AnimatedVisibility(
                    visible = state.running,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        LintiCard(shapeRadius = 20.dp) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (qrMatrix != null) {
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = Color.White,
                                        border = BorderStroke(LintiBorders.hairline, palette.line),
                                        tonalElevation = 0.dp,
                                        shadowElevation = 0.dp,
                                    ) {
                                        QrCodeCanvas(
                                            matrix = qrMatrix,
                                            modifier = Modifier
                                                .padding(8.dp)
                                                .size(196.dp)
                                                .aspectRatio(1f)
                                                .testTag("lanweb-qr"),
                                        )
                                    }
                                    Text(
                                        text = "手机或平板相机扫码即可免密进入",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(palette.warningSoft),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.WifiOff,
                                            contentDescription = null,
                                            tint = palette.warning,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                    Text(
                                        text = "未检测到可用的局域网地址",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.textPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                    Text(
                                        text = "请先连接 Wi-Fi 或开启个人热点，再点击重新检测",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                    OutlinedActionButton(
                                        text = "重新检测网络",
                                        icon = Icons.Outlined.Refresh,
                                        onClick = onRefreshAddresses,
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SectionHeader(title = "配对码与访问地址")
                            LintiCard(shapeRadius = 20.dp) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "6 位配对码",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.textSecondary,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                                                val maxFitSp = ((maxWidth.value / 5.4f) / fontScale).coerceIn(18f, 32f)
                                                Text(
                                                    text = formatPinForDisplay(state.pin),
                                                    style = MaterialTheme.typography.displaySmall.copy(
                                                        fontFamily = FontFamily.Monospace,
                                                        letterSpacing = 1.5.sp,
                                                        fontSize = maxFitSp.sp,
                                                    ),
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    color = palette.textPrimary,
                                                    modifier = Modifier.testTag("lanweb-pin"),
                                                )
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = "刷新后会立即断开旧设备",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textTertiary,
                                            )
                                        }
                                        OutlinedActionButton(
                                            text = "刷新",
                                            icon = Icons.Outlined.Refresh,
                                            compact = true,
                                            onClick = onRefreshCredentials,
                                            modifier = Modifier.testTag("lanweb-refresh-pin"),
                                        )
                                    }

                                    state.baseUrl?.let { url ->
                                        ThinDivider()
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "浏览器访问地址",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = palette.textSecondary,
                                                )
                                                Spacer(Modifier.height(3.dp))
                                                Text(
                                                    text = url,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontFamily = FontFamily.Monospace,
                                                    ),
                                                    color = palette.primary,
                                                    modifier = Modifier.testTag("lanweb-url"),
                                                )
                                            }
                                            IconButton(
                                                onClick = { onCopyUrl(url) },
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.primaryPale)
                                                    .testTag("lanweb-copy-url"),
                                            ) {
                                                Icon(
                                                    Icons.Outlined.ContentCopy,
                                                    contentDescription = "复制访问地址",
                                                    tint = palette.primary,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                    }

                                    if (state.addresses.size > 1) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                text = "切换网卡地址",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textSecondary,
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                state.addresses.forEachIndexed { index, option ->
                                                    LintiFilterChip(
                                                        selected = index == state.selectedAddressIndex,
                                                        onClick = { onSelectAddress(index) },
                                                        label = "${option.label} · ${option.ip}",
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (state.addresses.isNotEmpty() &&
                                        state.addresses.all { it.interfaceName.lowercase().startsWith("tun") }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(palette.warningSoft)
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                                .testTag("lanweb-vpn-hint"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                Icons.Outlined.WifiOff,
                                                contentDescription = null,
                                                tint = palette.warning,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = "仅检测到 VPN/组网地址，若无法访问请切换同一 Wi-Fi、开启热点或关闭路由器 AP 隔离。",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.warning,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!state.running) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionHeader(title = "使用方式")
                        LintiCard(shapeRadius = 20.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                GuideStepRow(
                                    number = "1",
                                    text = "确保手机与电脑或平板连接同一 Wi-Fi 或热点",
                                )
                                ThinDivider()
                                GuideStepRow(
                                    number = "2",
                                    text = "开启服务后扫码免密进入，或输入地址与 6 位配对码",
                                )
                                ThinDivider()
                                GuideStepRow(
                                    number = "3",
                                    text = "作答、错题、收藏与笔记会实时同步回本机题库",
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "服务仅在局域网内开放，关闭服务或刷新配对码后旧会话立即失效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun LanWebHeroCard(
    state: LanWebUiState,
    onToggle: () -> Unit,
) {
    val palette = LocalLintiPalette.current
    val indicatorColor = when {
        state.running -> palette.heroSuccess
        state.starting -> palette.heroWarning
        else -> palette.heroSecondary.copy(alpha = 0.55f)
    }
    val statusText = when {
        state.running -> "运行中"
        state.starting -> "正在启动…"
        else -> "未开启"
    }
    val subtitleText = when {
        state.running && state.clientLabels.isNotEmpty() -> state.clientLabels.joinToString(" · ")
        state.running -> "等待电脑或平板扫码接入"
        state.starting -> "正在准备局域网服务"
        else -> "开启后可在电脑或平板浏览器大屏刷题"
    }
    val actionBg = if (state.running) {
        palette.onHeroContainer.copy(alpha = 0.14f)
    } else {
        palette.heroAccent
    }
    val actionFg = if (state.running) {
        palette.onHeroContainer
    } else {
        bestOnColor(palette.heroAccent)
    }

    LintiCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = palette.heroContainer,
        shapeRadius = 24.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(indicatorColor),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.onHeroContainer,
                    modifier = Modifier.weight(1f),
                )
                if (state.running) {
                    StatusPill(
                        text = "已连 ${state.connectedClients} 台",
                        color = palette.heroSuccess,
                        background = palette.onHeroContainer.copy(alpha = 0.12f),
                        modifier = Modifier.testTag("lanweb-client-count"),
                    )
                }
            }

            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodySmall,
                color = palette.heroSecondary,
            )

            Button(
                onClick = onToggle,
                enabled = !state.starting,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = actionBg,
                    contentColor = actionFg,
                    disabledContainerColor = palette.onHeroContainer.copy(alpha = 0.12f),
                    disabledContentColor = palette.heroSecondary,
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    disabledElevation = 0.dp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("lanweb-toggle-button"),
            ) {
                Icon(
                    Icons.Outlined.PowerSettingsNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = when {
                        state.running -> "关闭服务"
                        state.starting -> "启动中…"
                        else -> "开启服务"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = "空闲 30 分钟自动关闭 · 与本机题库实时同步",
                style = MaterialTheme.typography.labelSmall,
                color = palette.heroSecondary.copy(alpha = 0.85f),
            )
            LanWebKeepAliveControls(state.running)
        }
    }
}

@Composable
private fun QrCodeCanvas(
    matrix: QrMatrix,
    modifier: Modifier = Modifier,
) {
    val pathCache = remember(matrix) {
        object {
            var width: Float = -1f
            var height: Float = -1f
            var path: androidx.compose.ui.graphics.Path? = null
        }
    }
    Canvas(modifier = modifier) {
        drawRect(color = Color.White)
        val cached = if (pathCache.width == size.width && pathCache.height == size.height && pathCache.path != null) {
            pathCache.path!!
        } else {
            val quietZone = 4
            val totalModules = matrix.size + quietZone * 2
            val moduleSize = size.minDimension / totalModules.toFloat()
            val offsetX = (size.width - moduleSize * totalModules) / 2f
            val offsetY = (size.height - moduleSize * totalModules) / 2f
            androidx.compose.ui.graphics.Path().apply {
                for (y in 0 until matrix.size) {
                    for (x in 0 until matrix.size) {
                        if (matrix.get(x, y)) {
                            val left = floor(offsetX + (quietZone + x) * moduleSize)
                            val top = floor(offsetY + (quietZone + y) * moduleSize)
                            val right = ceil(offsetX + (quietZone + x + 1) * moduleSize)
                            val bottom = ceil(offsetY + (quietZone + y + 1) * moduleSize)
                            addRect(androidx.compose.ui.geometry.Rect(left, top, right, bottom))
                        }
                    }
                }
            }.also {
                pathCache.width = size.width
                pathCache.height = size.height
                pathCache.path = it
            }
        }
        drawPath(path = cached, color = Color.Black)
    }
}

@Composable
private fun NoticeBanner(
    text: String,
    contentColor: Color,
    backgroundColor: Color,
    onDismiss: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor)
            .border(
                LintiBorders.hairline,
                contentColor.copy(alpha = 0.22f),
                RoundedCornerShape(14.dp),
            )
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                Icons.Outlined.Close,
                contentDescription = "关闭提示",
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun GuideStepRow(
    number: String,
    text: String,
) {
    val palette = LocalLintiPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(palette.primaryPale),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = palette.primary,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = palette.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun formatPinForDisplay(pin: String): String {
    val trimmed = pin.trim()
    return if (trimmed.length == 6) {
        "${trimmed.substring(0, 3)} ${trimmed.substring(3, 6)}"
    } else {
        trimmed
    }
}
