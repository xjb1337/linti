package com.xjb.linti.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjb.linti.data.images.ImageBitmaps
import com.xjb.linti.data.import.PdfPageRenderer
import com.xjb.linti.data.import.PdfPageSubsetExtractor
import com.xjb.linti.ui.ImportUiState
import com.xjb.linti.ui.OcrImportSource
import com.xjb.linti.ui.components.LintiCard
import com.xjb.linti.ui.components.LocalImageDecodeContext
import com.xjb.linti.ui.theme.LocalLintiPalette
import com.xjb.linti.domain.QuestionType
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal fun ImportUiState.hasOcrOriginal(index: Int): Boolean = when (ocrSource) {
    OcrImportSource.IMAGE -> ocrPreviewImages(index).isNotEmpty()
    OcrImportSource.PDF -> pdfPreviewPath != null
    null -> false
}

internal fun ImportUiState.ocrPreviewImages(index: Int): List<String> {
    if (sourcePages[index] != null) {
        return listOfNotNull(originalImagePreviewPathFor(index))
    }
    return originalPreviewPaths.ifEmpty { listOfNotNull(originalPreviewPath) }
}

internal fun ocrSourceLabel(source: OcrImportSource, page: Int?): String = when (source) {
    OcrImportSource.IMAGE -> when {
        page == null -> "来源：未定位原图"
        page > 1 -> "来源：第 $page 张图"
        else -> "来源：原图"
    }
    OcrImportSource.PDF -> page?.let { "来源：第 $it 页" } ?: "来源：未定位原页"
}

internal fun formatReviewAnswer(type: QuestionType, answer: String): String {
    val trimmed = answer.trim()
    if (trimmed.isBlank()) return "—"
    if (type == QuestionType.JUDGE) {
        return when (trimmed.lowercase()) {
            "true", "t", "yes", "y", "1", "对", "正确", "√" -> "正确"
            "false", "f", "no", "n", "0", "错", "错误", "×" -> "错误"
            else -> trimmed
        }
    }
    return trimmed
}

/**
 * Expanded 双栏左侧：实时对照原图 / PDF 原页 / 识别文字。
 * 支持翻页、缩放与全屏打开，占用整列高度，不随右侧题目表单滚动。
 */
@SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
internal fun ReviewSourcePane(
    state: ImportUiState,
    draftIndex: Int,
    onOpenFull: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val draft = state.drafts.getOrNull(draftIndex)
    val page = state.sourcePages[draftIndex]
    val ocrSource = state.ocrSource
    val allImagePaths = remember(state.originalPreviewPaths, state.originalPreviewPath) {
        state.originalPreviewPaths.ifEmpty { listOfNotNull(state.originalPreviewPath) }
    }
    val pdfPath = state.pdfPreviewPath
    val pdfPageCount by produceState<Int?>(null, pdfPath) {
        value = if (pdfPath != null) {
            try {
                withContext(Dispatchers.IO) {
                    PdfPageSubsetExtractor.pageCount(File(pdfPath))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }
    var viewerImageIndex by remember(draftIndex, page, allImagePaths.size) {
        mutableIntStateOf(
            if (allImagePaths.isEmpty()) 0 else ((page ?: 1) - 1).coerceIn(0, allImagePaths.lastIndex),
        )
    }
    var viewerPdfPage by remember(pdfPath, draftIndex, page) { mutableIntStateOf(page ?: 1) }
    val resetKey = when (ocrSource) {
        OcrImportSource.IMAGE -> "img-$viewerImageIndex"
        OcrImportSource.PDF -> "pdf-$viewerPdfPage"
        null -> "text-$draftIndex"
    }
    var scale by remember(resetKey) { mutableFloatStateOf(1f) }

    LintiCard(
        modifier = modifier.fillMaxWidth().testTag("review-source-pane"),
        shapeRadius = 14.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "原文对照",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                    )
                    val sourceLabel = when {
                        ocrSource == OcrImportSource.IMAGE -> if (allImagePaths.size > 1) {
                            "第 ${viewerImageIndex + 1}/${allImagePaths.size} 张"
                        } else {
                            "原图"
                        }
                        ocrSource == OcrImportSource.PDF -> pdfPageCount?.let {
                            "第 ${viewerPdfPage.coerceAtMost(it)}/$it 页"
                        } ?: "原页"
                        else -> "识别文字"
                    }
                    Text(
                        text = sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textTertiary,
                    )
                }
                if (state.hasOcrOriginal(draftIndex)) {
                    TextButton(onClick = onOpenFull) { Text("全屏") }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val showImagePager = ocrSource == OcrImportSource.IMAGE && allImagePaths.size > 1
                val showPdfPager = ocrSource == OcrImportSource.PDF && pdfPath != null && (pdfPageCount ?: 1) > 1
                if (showImagePager) {
                    TextButton(
                        onClick = { viewerImageIndex = (viewerImageIndex - 1).coerceAtLeast(0) },
                        enabled = viewerImageIndex > 0,
                    ) { Text("上一张") }
                    TextButton(
                        onClick = { viewerImageIndex = (viewerImageIndex + 1).coerceAtMost(allImagePaths.lastIndex) },
                        enabled = viewerImageIndex < allImagePaths.lastIndex,
                    ) { Text("下一张") }
                }
                if (showPdfPager) {
                    val totalPages = pdfPageCount ?: 1
                    TextButton(
                        onClick = { if (viewerPdfPage > 1) viewerPdfPage -= 1 },
                        enabled = viewerPdfPage > 1,
                    ) { Text("上一页") }
                    TextButton(
                        onClick = { if (viewerPdfPage < totalPages) viewerPdfPage += 1 },
                        enabled = viewerPdfPage < totalPages,
                    ) { Text("下一页") }
                }
                TextButton(
                    onClick = { scale = (scale - 0.25f).coerceAtLeast(1f) },
                    enabled = scale > 1f,
                ) { Text("−") }
                Text(
                    text = "${(scale * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                )
                TextButton(
                    onClick = { scale = (scale + 0.25f).coerceAtMost(4f) },
                ) { Text("+") }
                TextButton(
                    onClick = { scale = 1f },
                    enabled = scale != 1f,
                ) { Text("复位") }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceLow),
                contentAlignment = Alignment.Center,
            ) {
                when (ocrSource) {
                    OcrImportSource.IMAGE -> {
                        if (allImagePaths.isNotEmpty()) {
                            val selectedImage = viewerImageIndex.coerceIn(0, allImagePaths.lastIndex)
                            val path = allImagePaths[selectedImage]
                            val decodeContext = LocalImageDecodeContext.current
                            val cached = remember(path) { ImageBitmaps.peek(path, ImageBitmaps.FULL_MAX_EDGE) }
                            var loading by remember(path) { mutableStateOf(cached == null) }
                            val bitmap by produceState<android.graphics.Bitmap?>(cached, path) {
                                if (value == null) {
                                    value = withContext(decodeContext) {
                                        ImageBitmaps.decode(path, ImageBitmaps.FULL_MAX_EDGE)
                                    }
                                }
                                loading = false
                            }
                            val loaded = bitmap
                            when {
                                loading -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                loaded != null -> Image(
                                    bitmap = loaded.asImageBitmap(),
                                    contentDescription = "原图对照",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    scale = if (scale > 1f) 1f else 2f
                                                },
                                            )
                                        },
                                )
                                else -> Text(
                                    text = "原图临时文件已清理，无法显示",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                )
                            }
                        } else {
                            Text(
                                text = "暂无原图可预览",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                    OcrImportSource.PDF -> {
                        if (pdfPath != null) {
                            val pageIdx = (viewerPdfPage - 1).coerceAtLeast(0)
                            val decodeContext = LocalImageDecodeContext.current
                            val cached = remember(pdfPath, pageIdx) { PdfPageRenderer.peek(pdfPath, pageIdx) }
                            var loading by remember(pdfPath, pageIdx) { mutableStateOf(cached == null) }
                            val bitmap by produceState<android.graphics.Bitmap?>(cached, pdfPath, pageIdx) {
                                if (value == null) {
                                    value = withContext(decodeContext) {
                                        PdfPageRenderer.renderPage(pdfPath, pageIdx)
                                    }
                                }
                                loading = false
                            }
                            val loaded = bitmap
                            when {
                                loading -> CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                loaded != null -> Image(
                                    bitmap = loaded.asImageBitmap(),
                                    contentDescription = "PDF 原页对照",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .pointerInput(Unit) {
                                            detectTapGestures(
                                                onDoubleTap = {
                                                    scale = if (scale > 1f) 1f else 2f
                                                },
                                            )
                                        },
                                )
                                else -> Text(
                                    text = "原页渲染失败，文件可能已清理或损坏",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary,
                                )
                            }
                        } else {
                            Text(
                                text = "暂无原页可预览",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                    null -> {
                        val snippet = draft?.rawSnippet?.takeIf { it.isNotBlank() }
                        if (snippet != null) {
                            Text(
                                text = snippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                            )
                        } else {
                            Text(
                                text = "此题没有可对照的原图或原页",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary,
                            )
                        }
                    }
                }
            }
            draft?.stem?.takeIf { it.isNotBlank() }?.let { stem ->
                Text(
                    text = "题干预览：$stem",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 2,
                )
            }
        }
    }
}
