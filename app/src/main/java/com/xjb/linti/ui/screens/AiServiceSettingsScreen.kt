package com.xjb.linti.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.aigeneration.AiEndpointValidator
import com.xjb.linti.data.prefs.AiExplanationReasoningEffort
import com.xjb.linti.data.prefs.AiProvider
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiCollapsingPage
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.SettingSwitchRow
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.theme.LintiBorders
import com.xjb.linti.ui.theme.LocalEdgeToEdgeTopPadding
import com.xjb.linti.ui.theme.LocalLintiPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiServiceSettingsScreen(viewModel: LintiViewModel, onBack: () -> Unit) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val plaintextFallback by viewModel.plaintextFallbackState.collectAsStateWithLifecycle()
    val connectionTest by viewModel.aiConnectionTest.collectAsStateWithLifecycle()
    var provider by remember { mutableStateOf(settings.provider) }
    var baseUrl by remember { mutableStateOf(settings.baseUrl) }
    var model by remember { mutableStateOf(settings.model) }
    var apiKey by remember { mutableStateOf("") }
    var showClearKeyConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(settings.provider, settings.baseUrl, settings.model) {
        provider = settings.provider
        baseUrl = settings.baseUrl
        model = settings.model
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.clearAiConnectionTest() }
    }

    val isDirty = apiKey.isNotBlank() ||
        provider != settings.provider ||
        baseUrl.trim() != settings.baseUrl ||
        model.trim() != settings.model

    fun saveAiSettings(): Boolean {
        val saved = viewModel.saveAiSettings(
            provider = provider,
            apiKey = apiKey.takeIf { it.isNotBlank() },
            baseUrl = baseUrl,
            model = model,
        )
        if (saved) {
            apiKey = ""
        }
        return saved
    }

    val handleBack: () -> Unit = {
        if (!isDirty || saveAiSettings()) {
            onBack()
        }
    }
    BackHandler(onBack = handleBack)

    val isCustomMode = provider != AiProvider.DEEPSEEK || baseUrl.isNotBlank() || model.isNotBlank()
    val hasSavedCustomEndpoint = settings.provider != AiProvider.DEEPSEEK ||
        settings.baseUrl.isNotBlank() || settings.model.isNotBlank()

    val pageListState = rememberLazyListState()
    LintiCollapsingPage("AI 服务", pageListState, onBack = handleBack) {
        LazyColumn(
            state = pageListState,
            modifier = Modifier.testTag("ai-settings-list"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = LocalEdgeToEdgeTopPadding.current, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                LintiPageHeader(title = "AI 服务", subtitle = "出题 · 解析 · 导题 · 识图", onBack = handleBack)
            }
            if (plaintextFallback) {
                item(key = "plaintext-fallback-warning") {
                    WarningNote(
                        message = "当前设备密钥库（Keystore）不可用，API Key 暂时以应用私有明文存储；请谨慎使用或随时清除密钥。",
                        modifier = Modifier.testTag("plaintext-fallback-warning"),
                    )
                }
            }
            item {
                LintiCard(shapeRadius = 20.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (isCustomMode) "AI 接口配置" else "DeepSeek API Key",
                                style = MaterialTheme.typography.titleMedium,
                                color = LocalLintiPalette.current.textPrimary,
                            )
                            StatusPill(
                                text = if (settings.hasApiKey) "已配置" else "未配置",
                                color = if (settings.hasApiKey) LocalLintiPalette.current.success else LocalLintiPalette.current.warning,
                                background = if (settings.hasApiKey) LocalLintiPalette.current.successSoft else LocalLintiPalette.current.warningSoft,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "接口类型",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalLintiPalette.current.textPrimary,
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                AiProvider.entries.forEach { entry ->
                                    LintiFilterChip(
                                        modifier = Modifier.testTag("ai-provider-${entry.name.lowercase()}"),
                                        selected = provider == entry,
                                        onClick = {
                                            provider = entry
                                            if (entry == AiProvider.DEEPSEEK && baseUrl.isNotBlank() &&
                                                !AiEndpointValidator.isOfficialDeepSeekBaseUrl(baseUrl)
                                            ) {
                                                baseUrl = ""
                                                model = ""
                                            }
                                            if (connectionTest.message != null) viewModel.clearAiConnectionTest()
                                        },
                                        label = entry.label,
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = {
                                apiKey = it
                                if (connectionTest.message != null) viewModel.clearAiConnectionTest()
                            },
                            modifier = Modifier.fillMaxWidth().testTag("ai-api-key"),
                            label = { Text("API Key") },
                            placeholder = {
                                Text(
                                    if (settings.hasApiKey) {
                                        "已加密保存（留空则保持不变）"
                                    } else {
                                        "sk-…"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            supportingText = if (settings.hasApiKey && apiKey.isBlank()) {
                                {
                                    val hintText = settings.apiKeyHint.trim()
                                    Text(
                                        text = if (hintText.isNotBlank() && hintText != "已保存") {
                                            "当前已保存：$hintText · 留空则保持不变"
                                        } else {
                                            "API Key 已加密保存，留空则保持不变"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalLintiPalette.current.textSecondary,
                                    )
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = LocalLintiPalette.current.textSecondary,
                                )
                            },
                            textStyle = MaterialTheme.typography.bodyMedium,
                            shape = RoundedCornerShape(12.dp),
                        )
                        if (isCustomMode) {
                            OutlinedTextField(
                                value = baseUrl,
                                onValueChange = {
                                    baseUrl = it
                                    if (connectionTest.message != null) viewModel.clearAiConnectionTest()
                                },
                                modifier = Modifier.fillMaxWidth().testTag("ai-base-url"),
                                label = { Text("OpenAI 兼容接口地址（Base URL）") },
                                placeholder = {
                                    Text(
                                        if (provider == AiProvider.DEEPSEEK) {
                                            AiEndpointValidator.OFFICIAL_BASE_URL
                                        } else {
                                            "https://api.openai.com/v1"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Link,
                                        contentDescription = null,
                                        tint = LocalLintiPalette.current.textSecondary,
                                    )
                                },
                                textStyle = MaterialTheme.typography.bodyMedium,
                                shape = RoundedCornerShape(12.dp),
                            )
                            OutlinedTextField(
                                value = model,
                                onValueChange = { model = it },
                                modifier = Modifier.fillMaxWidth().testTag("ai-model"),
                                label = { Text("模型名称（可选）") },
                                placeholder = {
                                    Text(
                                        if (provider == AiProvider.DEEPSEEK) "deepseek-flash" else "gpt-4o-mini",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.SmartToy,
                                        contentDescription = null,
                                        tint = LocalLintiPalette.current.textSecondary,
                                    )
                                },
                                textStyle = MaterialTheme.typography.bodyMedium,
                                shape = RoundedCornerShape(12.dp),
                            )
                            Text(
                                text = "支持 OpenAI /v1/chat/completions 兼容服务（仅 HTTPS）；粘贴完整 /chat/completions 地址会自动识别。拍照与扫描 PDF 将直接调用此模型，如需识图请选用支持多模态的模型（如 gpt-4o、gemini-2.5-flash、qwen-vl 等）。",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                        } else {
                            Text(
                                text = "通用密钥：支持 deepseek-flash 导题/出题/解析；拍照与扫描 PDF 识图需配置支持视觉多模态的模型",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                        }
                        if (hasSavedCustomEndpoint) {
                            val activeBase = settings.baseUrl.ifBlank { AiEndpointValidator.OFFICIAL_BASE_URL }
                            val activeModel = settings.model.ifBlank { "默认模型" }
                            WarningNote("当前使用自定义配置（${settings.provider.label} · $activeBase · $activeModel），可一键恢复默认 DeepSeek。")
                            OutlinedActionButton(
                                text = "恢复默认 DeepSeek",
                                modifier = Modifier.fillMaxWidth().testTag("reset-default-ai-endpoint"),
                                onClick = {
                                    viewModel.resetAiEndpointToDefault()
                                    provider = AiProvider.DEEPSEEK
                                    baseUrl = ""
                                    model = ""
                                },
                            )
                        }
                        connectionTest.message?.let { resultMsg ->
                            if (connectionTest.isSuccess == false) {
                                WarningNote(message = resultMsg)
                            } else {
                                Text(
                                    text = resultMsg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (connectionTest.isSuccess == true) {
                                        LocalLintiPalette.current.success
                                    } else {
                                        LocalLintiPalette.current.primary
                                    },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryActionButton(
                                text = "保存设置",
                                modifier = Modifier.weight(1f).testTag("save-ai-settings"),
                                onClick = { saveAiSettings() },
                            )
                            OutlinedActionButton(
                                text = if (connectionTest.isTesting) "检测中…" else "测试连接",
                                modifier = Modifier.weight(1f).testTag("test-ai-connection"),
                                enabled = !connectionTest.isTesting && (apiKey.isNotBlank() || settings.hasApiKey),
                                onClick = {
                                    viewModel.testAiConnection(
                                        pendingApiKey = apiKey.takeIf { it.isNotBlank() },
                                        pendingBaseUrl = baseUrl,
                                    )
                                },
                            )
                        }
                        if (settings.hasApiKey) {
                            val palette = LocalLintiPalette.current
                            OutlinedButton(
                                onClick = { showClearKeyConfirm = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("clear-ai-api-key"),
                                shape = CircleShape,
                                border = BorderStroke(LintiBorders.hairline, palette.error.copy(alpha = 0.45f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = palette.errorSoft,
                                    contentColor = palette.error,
                                ),
                            ) {
                                Text(
                                    text = "清除已保存的 API Key",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        ThinDivider()
                        AiExplanationReasoningSettings(
                            selected = settings.aiExplanationReasoningEffort,
                            onSelect = viewModel::setAiExplanationReasoningEffort,
                        )
                        ThinDivider()
                        SettingSwitchRow(
                            title = "本地失败时自动用 AI 兜底",
                            checked = settings.callAiOnlyWhenLocalFails,
                            onCheckedChange = viewModel::setCallAiOnlyWhenLocalFails,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = LocalLintiPalette.current.success,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "本机加密存储 · 仅 HTTPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalLintiPalette.current.textSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
    if (showClearKeyConfirm) {
        LintiConfirmationSheet(
            title = "清除 API Key？",
            message = "这会移除本机保存的密钥，之后需重新配置才能使用 AI 出题、解析与识图功能。",
            confirmLabel = "确认清除",
            danger = true,
            onDismiss = { showClearKeyConfirm = false },
            onConfirm = {
                showClearKeyConfirm = false
                viewModel.clearApiKey()
                viewModel.clearAiConnectionTest()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiExplanationReasoningSettings(
    selected: AiExplanationReasoningEffort,
    onSelect: (AiExplanationReasoningEffort) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("思考强度", style = MaterialTheme.typography.bodyMedium, color = LocalLintiPalette.current.textPrimary)
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AiExplanationReasoningEffort.entries.forEach { effort ->
                LintiFilterChip(
                    modifier = Modifier.testTag("reasoning-effort-${effort.apiValue}"),
                    selected = selected == effort,
                    onClick = { onSelect(effort) },
                    label = effort.label,
                )
            }
        }
    }
}
