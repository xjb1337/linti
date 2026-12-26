package com.xjb.linti.ui.components

import androidx.compose.runtime.key
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import android.annotation.SuppressLint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjb.linti.data.images.ImageBitmaps
import com.xjb.linti.data.images.QuestionImageStore
import com.xjb.linti.domain.QuestionImage
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// 解码调度器可注入：Robolectric NATIVE 图形跨线程解码不稳定，测试注入 Main
val LocalImageDecodeContext = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.IO }

@Composable
internal fun QuestionImages(
    images: List<QuestionImage>,
    onChange: ((List<QuestionImage>) -> Unit)? = null,
) {
    if (images.isEmpty()) return
    var selected by remember(images) { mutableIntStateOf(-1) }
    if (onChange == null) {
        key(images) {
            var expanded by remember { mutableStateOf(true) }
            val pager = rememberPagerState(pageCount = { images.size })
            Column {
                if (expanded) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val previewHeight = images.maxOf {
                            (maxWidth * (it.height.coerceAtLeast(1).toFloat() / it.width.coerceAtLeast(1)))
                                .coerceIn(80.dp, 240.dp)
                        }
                        HorizontalPager(pager, Modifier.fillMaxWidth().height(previewHeight)) { index ->
                            val image = images[index]
                            key(image.fileName) {
                                ImageFile(
                                    image,
                                    Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
                                        .clickable(onClickLabel = "放大第 " + (index + 1) + " 张题图") { selected = index },
                                    contentScale = ContentScale.Fit,
                                    maxEdge = ImageBitmaps.DIALOG_MAX_EDGE,
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "收起题图" else "展开题图")
                    }
                    if (expanded) {
                        Text(
                            if (images.size > 1) (pager.currentPage + 1).toString() + " / " + images.size + " · 左右滑动" else "",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        TextButton(onClick = { selected = pager.currentPage }) { Text("放大 ↗") }
                    }
                }
            }
        }
        if (selected in images.indices) QuestionImageViewer(images, selected) { selected = -1 }
        return
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        images.forEachIndexed { index, image ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                key(image.fileName) {
                    ImageFile(image, Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).clickable { selected = index })
                }
                Row {
                    IconButton(onClick = {
                        val reordered = images.toMutableList()
                        java.util.Collections.swap(reordered, index, index - 1)
                        onChange(reordered)
                    }, enabled = index > 0, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "图片左移")
                    }
                    IconButton(onClick = { onChange(images.filterIndexed { i, _ -> i != index }) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除图片")
                    }
                    IconButton(onClick = {
                        val reordered = images.toMutableList()
                        java.util.Collections.swap(reordered, index, index + 1)
                        onChange(reordered)
                    }, enabled = index < images.lastIndex, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "图片右移")
                    }
                }
            }
        }
    }
    if (selected in images.indices) QuestionImageViewer(images, selected) { selected = -1 }
}

// Kotlin 2.0 lint 误报：value 已在 producer 内赋值（含 collect 回调）
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
internal fun ImageFile(
    image: QuestionImage,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxEdge: Int = ImageBitmaps.THUMB_MAX_EDGE,
) {
    val context = LocalContext.current
    val decodeContext = LocalImageDecodeContext.current
    val validName = remember(image.fileName) { QuestionImageStore.FILE_NAME.matches(image.fileName) }
    val path = remember(context, image.fileName) { File(context.filesDir, "question_images/${image.fileName}").absolutePath }
    val cached = remember(path, maxEdge, validName) { if (validName) ImageBitmaps.peek(path, maxEdge) else null }
    var loading by remember(image.fileName, maxEdge) { mutableStateOf(cached == null) }
    val bitmap by produceState<android.graphics.Bitmap?>(cached, image.fileName, maxEdge) {
        if (value == null && validName) {
            value = withContext(decodeContext) { ImageBitmaps.decode(path, maxEdge) }
        }
        loading = false
    }
    val loaded = bitmap
    if (loaded == null) {
        Box(modifier.background(LocalLintiPalette.current.primaryPale), contentAlignment = Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(24.dp))
            else Text("图片已丢失", style = MaterialTheme.typography.labelMedium, color = LocalLintiPalette.current.textSecondary)
        }
    } else {
        Image(loaded.asImageBitmap(), contentDescription = "题干图片", modifier = modifier, contentScale = contentScale)
    }
}

@Composable
internal fun QuestionImageViewer(images: List<QuestionImage>, initialPage: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(initialPage = initialPage, pageCount = { images.size })
    var zoomed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), userScrollEnabled = !zoomed) { page ->
                var containerSize by remember(page) { mutableStateOf(IntSize.Zero) }
                var scale by remember(page) { mutableFloatStateOf(1f) }
                var offsetX by remember(page) { mutableFloatStateOf(0f) }
                var offsetY by remember(page) { mutableFloatStateOf(0f) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged { containerSize = it }
                        .testTag("image-viewer-page-$page")
                        .semantics { stateDescription = "缩放 ${(scale * 100).roundToInt()}%" }
                        .pointerInput(page, containerSize) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                var transforming = scale > 1f
                                do {
                                    val event = awaitPointerEvent()
                                    if (event.changes.count { it.pressed } >= 2) transforming = true
                                    if (transforming) {
                                        val pan = event.calculatePan()
                                        val focus = event.calculateCentroid(useCurrent = false).let { center ->
                                            if (center.x.isFinite() && center.y.isFinite()) center else androidx.compose.ui.geometry.Offset.Zero
                                        }
                                        val previous = scale
                                        scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                                        val delta = scale / previous - 1f
                                        zoomed = scale > 1f
                                        if (scale == 1f) {
                                            offsetX = 0f
                                            offsetY = 0f
                                        } else {
                                            val maxOffsetX = (containerSize.width * (scale - 1f)) / 2f
                                            val maxOffsetY = (containerSize.height * (scale - 1f)) / 2f
                                            offsetX = (offsetX + pan.x + (offsetX + containerSize.width / 2f - focus.x) * delta).coerceIn(-maxOffsetX, maxOffsetX)
                                            offsetY = (offsetY + pan.y + (offsetY + containerSize.height / 2f - focus.y) * delta).coerceIn(-maxOffsetY, maxOffsetY)
                                        }
                                        event.changes.forEach { it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                        .pointerInput(page) {
                            detectTapGestures(onDoubleTap = { point ->
                                scale = if (scale > 1f) 1f else 2.5f
                                zoomed = scale > 1f
                                offsetX = (containerSize.width / 2f - point.x) * (scale - 1f)
                                offsetY = (containerSize.height / 2f - point.y) * (scale - 1f)
                            })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ImageFile(
                        images[page],
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                            translationY = offsetY
                        },
                        ContentScale.Fit,
                        maxEdge = ImageBitmaps.FULL_MAX_EDGE,
                    )
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(12.dp)
                    .size(48.dp),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭图片", tint = Color.White)
            }
            Text(
                "${pager.currentPage + 1} / ${images.size}",
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp, top = 12.dp),
            )
        }
    }
}
