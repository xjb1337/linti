package com.xjb.linti.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjb.linti.data.import.DocumentKind
import com.xjb.linti.data.ocr.OcrKeySource
import com.xjb.linti.data.ocr.OcrRecognitionMode
import com.xjb.linti.domain.ImportMethod
import com.xjb.linti.ui.CropFractions
import com.xjb.linti.ui.ImportNavigationTarget
import com.xjb.linti.ui.LintiViewModel
import com.xjb.linti.ui.OcrPhase
import com.xjb.linti.ui.components.EmptyState
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LintiConfirmationSheet
import com.xjb.linti.ui.components.LintiFilterChip
import com.xjb.linti.ui.components.LintiPageHeader
import com.xjb.linti.ui.components.OutlinedActionButton
import com.xjb.linti.ui.components.PrimaryActionButton
import com.xjb.linti.ui.components.StatusPill
import com.xjb.linti.ui.components.ThinDivider
import com.xjb.linti.ui.components.WarningNote
import com.xjb.linti.ui.theme.LocalLintiPalette
import java.io.File

private enum class DragMode { NONE, MOVE, CORNER }

private enum class DragCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

private const val MIN_CROP_FRACTION = 0.08f

private fun CropFractions.isValidCrop(): Boolean =
    right - left >= MIN_CROP_FRACTION && bottom - top >= MIN_CROP_FRACTION

/**
 * DeepSeek 在线图片识别页：支持单图/多图预览、逐页旋转与裁切、版面模式与解析方式切换。
 * 离开去设置或旋转屏幕不丢失已选图片；识别运行中返回自动转入后台，明确点「取消识别」才中止。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageOcrScreen(
    viewModel: LintiViewModel,
    onBack: () -> Unit,
    onRecognized: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val state by viewModel.imageOcrState.collectAsStateWithLifecycle()
    val preview by viewModel.imageOcrPreview.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val keyState = remember(settings) { viewModel.ocrKeyState() }

    val handleBack: () -> Unit = {
        if (state.isRunning) {
            viewModel.backgroundImageOcr()
        } else {
            viewModel.onImageOcrScreenLeft()
        }
        onBack()
    }
    BackHandler(onBack = handleBack)

    LaunchedEffect(viewModel) {
        viewModel.importNavigation.collect { target ->
            if (target == ImportNavigationTarget.REVIEW) onRecognized()
        }
    }

    var showBillingConfirm by remember { mutableStateOf(false) }
    var cameraUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraAppendMode by rememberSaveable { mutableStateOf(false) }

    val currentPage = state.currentPage
    val rotation = currentPage?.rotationDegrees ?: 0
    val crop = currentPage?.crop ?: CropFractions()

    val activePreview = preview?.takeIf { !it.isRecycled }

    val replaceImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.launchTask { viewModel.replaceCurrentImageOcr(uri, DocumentKind.IMAGE) }
        }
    }
    val appendImagesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.launchTask { viewModel.appendImageOcrPages(uris, DocumentKind.IMAGE) }
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = cameraUriString?.let(Uri::parse)
        val photo = cameraFilePath?.let(::File)
        val append = cameraAppendMode
        cameraUriString = null
        cameraFilePath = null
        viewModel.launchTask {
            if (success && uri != null) {
                if (append) {
                    viewModel.appendImageOcrPages(listOf(uri), DocumentKind.CAMERA)
                } else {
                    viewModel.replaceCurrentImageOcr(uri, DocumentKind.CAMERA)
                }
            }
            photo?.delete()
        }
    }

    fun launchCamera(append: Boolean) {
        try {
            val cameraDirectory = File(context.cacheDir, "camera").apply { mkdirs() }
            val photo = File.createTempFile("linti_camera_", ".jpg", cameraDirectory)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photo,
            )
            cameraUriString = uri.toString()
            cameraFilePath = photo.absolutePath
            cameraAppendMode = append
            cameraLauncher.launch(uri)
        } catch (_: android.content.ActivityNotFoundException) {
            viewModel.showMessage("没有可用的相机应用，可从文件中选择图片")
        } catch (_: java.io.IOException) {
            viewModel.showMessage("无法创建拍照文件，请检查剩余空间")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LintiPageHeader(
            modifier = Modifier.padding(horizontal = 16.dp),
            title = "图片在线识别",
            subtitle = state.fileName.ifBlank { null },
            onBack = handleBack,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 多图切换与追加条
            if (state.pages.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    state.pages.forEachIndexed { index, item ->
                        FilterChip(
                            selected = index == state.selectedIndex,
                            onClick = { viewModel.selectImageOcrPage(index) },
                            enabled = !state.isRunning,
                            label = { Text("第 ${index + 1} 张") },
                            leadingIcon = if (item.hasCachedOcr) {
                                {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = "已识别",
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            trailingIcon = if (state.pages.size > 1 && !state.isRunning) {
                                {
                                    IconButton(
                                        onClick = { viewModel.removeImageOcrPage(index) },
                                        modifier = Modifier.size(18.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "移除第 ${index + 1} 张",
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                    FilterChip(
                        selected = false,
                        enabled = !state.isRunning && state.pages.size < 20,
                        onClick = { appendImagesLauncher.launch(arrayOf("image/*")) },
                        label = { Text("加图") },
                        leadingIcon = {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                    )
                    FilterChip(
                        selected = false,
                        enabled = !state.isRunning && state.pages.size < 20,
                        onClick = { launchCamera(append = true) },
                        label = { Text("连拍") },
                        leadingIcon = {
                            Icon(Icons.Outlined.AddAPhoto, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                    )
                }
            }

            val bitmap = activePreview
            if (bitmap == null) {
                LintiCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                    EmptyState(
                        title = if (state.hasSource) "正在载入图片" else "请选择或拍摄题目图片",
                        action = if (!state.hasSource) {
                            {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedActionButton(
                                        text = "选图",
                                        icon = Icons.Outlined.Image,
                                        onClick = { appendImagesLauncher.launch(arrayOf("image/*")) },
                                    )
                                    OutlinedActionButton(
                                        text = "拍照",
                                        icon = Icons.Outlined.AddAPhoto,
                                        onClick = { launchCamera(append = true) },
                                    )
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            } else {
                CropPreview(
                    bitmap = bitmap,
                    rotationDegrees = rotation,
                    crop = crop,
                    onCropChange = viewModel::updateCurrentImageOcrCrop,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val compactPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                OutlinedActionButton(
                    text = "旋转",
                    icon = Icons.AutoMirrored.Outlined.RotateRight,
                    modifier = Modifier.weight(1f),
                    enabled = activePreview != null && !state.isRunning,
                    contentPadding = compactPadding,
                    onClick = viewModel::rotateCurrentImageOcr,
                )
                OutlinedActionButton(
                    text = "整图",
                    icon = Icons.Outlined.CropFree,
                    modifier = Modifier.weight(1f),
                    enabled = activePreview != null && !state.isRunning,
                    contentPadding = compactPadding,
                    onClick = viewModel::resetCurrentImageOcrCrop,
                )
                OutlinedActionButton(
                    text = "更换",
                    icon = Icons.Outlined.Image,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isRunning,
                    contentPadding = compactPadding,
                    onClick = { replaceImageLauncher.launch(arrayOf("image/*")) },
                )
                OutlinedActionButton(
                    text = "重拍",
                    icon = Icons.Outlined.AddAPhoto,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isRunning,
                    contentPadding = compactPadding,
                    onClick = { launchCamera(append = false) },
                )
            }

            LintiCard(modifier = Modifier.padding(horizontal = 20.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "识别与整理",
                            style = MaterialTheme.typography.titleSmall,
                            color = LocalLintiPalette.current.textPrimary,
                        )
                        if (state.cachedPageCount > 0) {
                            StatusPill(
                                text = "已缓存 ${state.cachedPageCount}/${state.pages.size} 张",
                                color = LocalLintiPalette.current.success,
                                background = LocalLintiPalette.current.successSoft,
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LintiFilterChip(
                            selected = state.importMethod == ImportMethod.LOCAL_ONLY,
                            onClick = { if (!state.isRunning) viewModel.setImageOcrImportMethod(ImportMethod.LOCAL_ONLY) },
                            label = "本地规则整理",
                        )
                        LintiFilterChip(
                            selected = state.importMethod == ImportMethod.AI_ONLY,
                            onClick = { if (!state.isRunning) viewModel.setImageOcrImportMethod(ImportMethod.AI_ONLY) },
                            label = "AI 智能整理",
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OcrRecognitionMode.entries.forEach { mode ->
                            LintiFilterChip(
                                selected = state.recognitionMode == mode,
                                onClick = { if (!state.isRunning) viewModel.setImageOcrRecognitionMode(mode) },
                                label = mode.label,
                            )
                        }
                    }
                    ThinDivider()
                    when (keyState) {
                        OcrKeySource.Dedicated, OcrKeySource.ReuseAi -> Text(
                            text = "已就绪 · 上传至 DeepSeek 官方 OCR",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalLintiPalette.current.success,
                        )
                        OcrKeySource.None -> Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "尚未配置 DeepSeek Key",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalLintiPalette.current.warning,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedActionButton(
                                text = "去设置",
                                enabled = !state.isRunning,
                                onClick = onOpenSettings,
                            )
                        }
                    }
                    state.error?.let { error ->
                        WarningNote(message = error)
                    }
                    if (state.isRunning && state.statusText.isNotEmpty()) {
                        Text(
                            text = state.statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = LocalLintiPalette.current.primary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        Surface(color = LocalLintiPalette.current.surface) {
            Column {
                ThinDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isRunning) {
                        OutlinedActionButton(
                            text = "取消识别",
                            modifier = Modifier.weight(1f),
                            onClick = { viewModel.cancelOcr() },
                        )
                    } else {
                        OutlinedActionButton(
                            text = "返回",
                            modifier = Modifier.weight(1f),
                            onClick = handleBack,
                        )
                    }
                    PrimaryActionButton(
                        text = when {
                            state.phase == OcrPhase.PREPARING -> "正在准备…"
                            state.phase == OcrPhase.RUNNING -> "识别中…"
                            state.canRetryAiOnly -> "重试整理（不重复计费）"
                            state.phase == OcrPhase.FAILED && state.pendingBillingConfirm ->
                                "重试（可能重复计费）"
                            state.pages.size > 1 -> "上传并识别（${state.pages.size} 张）"
                            else -> "上传并识别"
                        },
                        modifier = Modifier.weight(1.6f),
                        enabled = state.hasSource &&
                            !state.isRunning &&
                            (state.canRetryAiOnly || keyState != OcrKeySource.None),
                        onClick = {
                            if (!state.canRetryAiOnly && state.pendingBillingConfirm) {
                                showBillingConfirm = true
                            } else {
                                viewModel.startImageOcr()
                            }
                        },
                    )
                }
            }
        }
    }

    if (showBillingConfirm) {
        LintiConfirmationSheet(
            "确认重试？",
            "上次请求可能仍在处理。重试可能对未完成页重复计费。",
            "仍要重试",
            onDismiss = { showBillingConfirm = false },
            onConfirm = {
                showBillingConfirm = false
                viewModel.startImageOcr(billingConfirmed = true)
            },
        )
    }
}

private fun nearestCorner(
    offset: Offset,
    crop: CropFractions,
    width: Float,
    height: Float,
    thresholdPx: Float,
): DragCorner? {
    val candidates = listOf(
        DragCorner.TOP_LEFT to Offset(crop.left * width, crop.top * height),
        DragCorner.TOP_RIGHT to Offset(crop.right * width, crop.top * height),
        DragCorner.BOTTOM_LEFT to Offset(crop.left * width, crop.bottom * height),
        DragCorner.BOTTOM_RIGHT to Offset(crop.right * width, crop.bottom * height),
    )
    return candidates.firstOrNull { (_, point) ->
        val dx = offset.x - point.x
        val dy = offset.y - point.y
        dx * dx + dy * dy <= thresholdPx * thresholdPx
    }?.first
}

/**
 * 裁切预览：图片按宽度适配显示，叠加遮罩与可拖拽矩形（四角拖动、区域内平移）。
 * 裁切值归一（0..1），提交时换算到旋转后位图像素坐标。
 */
@Composable
private fun CropPreview(
    bitmap: Bitmap,
    rotationDegrees: Int,
    crop: CropFractions,
    onCropChange: (CropFractions) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val density = LocalDensity.current
    val handleRadiusPx = with(density) { 48.dp.toPx() }
    val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
    val swapped = normalizedRotation == 90 || normalizedRotation == 270
    val displayBitmapWidth = if (swapped) bitmap.height else bitmap.width
    val displayBitmapHeight = if (swapped) bitmap.width else bitmap.height

    val currentCrop by rememberUpdatedState(crop)
    val currentOnChange by rememberUpdatedState(onCropChange)
    val dragMode = remember { mutableStateOf(DragMode.NONE) }
    val dragCorner = remember { mutableStateOf<DragCorner?>(null) }
    val dragOrigin = remember { mutableStateOf(crop) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.08f)),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val aspect = displayBitmapWidth.toFloat() / displayBitmapHeight.toFloat()
            val displayWidthDp = maxWidth
            val displayHeightDp = displayWidthDp / aspect
            val imageWidthDp = if (swapped) displayHeightDp else displayWidthDp
            val imageHeightDp = if (swapped) displayWidthDp else displayHeightDp
            Box(
                modifier = Modifier
                    .width(displayWidthDp)
                    .height(displayHeightDp)
                    .pointerInput(displayBitmapWidth, displayBitmapHeight, handleRadiusPx) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val width = size.width.toFloat()
                                val height = size.height.toFloat()
                                val found = nearestCorner(
                                    offset, currentCrop, width, height, handleRadiusPx,
                                )
                                dragCorner.value = found
                                dragMode.value = when {
                                    found != null -> DragMode.CORNER
                                    else -> {
                                        val x = offset.x / width
                                        val y = offset.y / height
                                        if (x >= currentCrop.left && x <= currentCrop.right &&
                                            y >= currentCrop.top && y <= currentCrop.bottom
                                        ) {
                                            DragMode.MOVE
                                        } else {
                                            DragMode.NONE
                                        }
                                    }
                                }
                                dragOrigin.value = currentCrop
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val width = size.width.toFloat()
                                val height = size.height.toFloat()
                                when (dragMode.value) {
                                    DragMode.MOVE -> {
                                        val base = currentCrop
                                        val moveWidth = base.right - base.left
                                        val moveHeight = base.bottom - base.top
                                        val dx = dragAmount.x / width
                                        val dy = dragAmount.y / height
                                        val newLeft = (base.left + dx).coerceIn(0f, 1f - moveWidth)
                                        val newTop = (base.top + dy).coerceIn(0f, 1f - moveHeight)
                                        currentOnChange(
                                            CropFractions(
                                                newLeft, newTop, newLeft + moveWidth, newTop + moveHeight,
                                            ),
                                        )
                                    }
                                    DragMode.CORNER -> {
                                        val origin = dragOrigin.value
                                        val target = dragCorner.value
                                        if (target != null) {
                                            val x = (change.position.x / width).coerceIn(0f, 1f)
                                            val y = (change.position.y / height).coerceIn(0f, 1f)
                                            val updated = when (target) {
                                                DragCorner.TOP_LEFT -> CropFractions(
                                                    x, y, origin.right, origin.bottom,
                                                )
                                                DragCorner.TOP_RIGHT -> CropFractions(
                                                    origin.left, y, x, origin.bottom,
                                                )
                                                DragCorner.BOTTOM_LEFT -> CropFractions(
                                                    x, origin.top, origin.right, y,
                                                )
                                                DragCorner.BOTTOM_RIGHT -> CropFractions(
                                                    origin.left, origin.top, x, y,
                                                )
                                            }
                                            if (updated.isValidCrop()) currentOnChange(updated)
                                        }
                                    }
                                    DragMode.NONE -> Unit
                                }
                            },
                            onDragEnd = {
                                dragMode.value = DragMode.NONE
                                dragCorner.value = null
                            },
                        )
                    },
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "待识别图片预览",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .requiredSize(width = imageWidthDp, height = imageHeightDp)
                        .graphicsLayer { rotationZ = normalizedRotation.toFloat() },
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val rect = Rect(
                        crop.left * size.width,
                        crop.top * size.height,
                        crop.right * size.width,
                        crop.bottom * size.height,
                    )
                    val dim = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(0f, 0f, size.width, size.height))
                        addRect(rect)
                    }
                    drawPath(dim, color = Color.Black.copy(alpha = 0.45f))
                    drawRect(
                        color = palette.primary,
                        topLeft = rect.topLeft,
                        size = rect.size,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    listOf(
                        Offset(rect.left, rect.top),
                        Offset(rect.right, rect.top),
                        Offset(rect.left, rect.bottom),
                        Offset(rect.right, rect.bottom),
                    ).forEach { point ->
                        drawCircle(color = palette.primary, radius = 7.dp.toPx(), center = point)
                    }
                }
            }
        }
    }
}
