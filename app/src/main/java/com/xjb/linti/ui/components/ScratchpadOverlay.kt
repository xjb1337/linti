package com.xjb.linti.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoFixOff
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xjb.linti.ui.theme.LocalLintiPalette
import kotlin.math.hypot
import org.json.JSONArray
import org.json.JSONObject

data class StrokePoint(val x: Float, val y: Float)

data class StrokePath(
    val points: List<StrokePoint>,
    val widthDp: Float = 3f,
    val colorIndex: Int = 0,
)

/** 使用 ArrayDeque 语义撤回最后一笔。 */
fun undoLastStroke(strokes: List<StrokePath>): List<StrokePath> {
    if (strokes.isEmpty()) return strokes
    val deque = ArrayDeque(strokes)
    deque.removeLast()
    return deque.toList()
}

/** 橡皮：整笔删除与触控点距离 <= hitRadiusPx 的笔划。 */
fun eraseStrokeAt(
    strokes: List<StrokePath>,
    x: Float,
    y: Float,
    hitRadiusPx: Float,
): List<StrokePath> {
    val hitIndex = strokes.indexOfLast { stroke ->
        strokeHitsPoint(stroke, x, y, hitRadiusPx)
    }
    return if (hitIndex < 0) strokes else strokes.filterIndexed { index, _ -> index != hitIndex }
}

private fun strokeHitsPoint(stroke: StrokePath, x: Float, y: Float, radius: Float): Boolean {
    val pts = stroke.points
    if (pts.isEmpty()) return false
    if (pts.size == 1) return hypot(pts[0].x - x, pts[0].y - y) <= radius
    for (i in 0 until pts.lastIndex) {
        if (distancePointToSegment(x, y, pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y) <= radius) {
            return true
        }
    }
    return false
}

private fun distancePointToSegment(
    px: Float, py: Float,
    x1: Float, y1: Float,
    x2: Float, y2: Float,
): Float {
    val dx = x2 - x1
    val dy = y2 - y1
    val lenSq = dx * dx + dy * dy
    if (lenSq == 0f) return hypot(px - x1, py - y1)
    val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
    return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
}

internal fun encodeScratchpadMap(map: Map<Long, List<StrokePath>>): String {
    val root = JSONObject()
    map.forEach { (questionId, strokes) ->
        if (strokes.isEmpty()) return@forEach
        val strokeArr = JSONArray()
        strokes.forEach { stroke ->
            val ptsArr = JSONArray()
            stroke.points.forEach { pt ->
                ptsArr.put(JSONArray().put(pt.x.toDouble()).put(pt.y.toDouble()))
            }
            strokeArr.put(
                JSONObject()
                    .put("w", stroke.widthDp.toDouble())
                    .put("c", stroke.colorIndex)
                    .put("p", ptsArr),
            )
        }
        root.put(questionId.toString(), strokeArr)
    }
    return root.toString()
}

internal fun decodeScratchpadMap(raw: String): Map<Long, List<StrokePath>> {
    if (raw.isBlank()) return emptyMap()
    return try {
        val root = JSONObject(raw)
        val result = mutableMapOf<Long, List<StrokePath>>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val qid = key.toLongOrNull() ?: continue
            val strokeArr = root.optJSONArray(key) ?: continue
            val strokes = buildList {
                for (i in 0 until strokeArr.length()) {
                    val obj = strokeArr.optJSONObject(i) ?: continue
                    val ptsArr = obj.optJSONArray("p") ?: continue
                    val pts = buildList {
                        for (j in 0 until ptsArr.length()) {
                            val pt = ptsArr.optJSONArray(j) ?: continue
                            if (pt.length() >= 2) {
                                add(StrokePoint(pt.optDouble(0).toFloat(), pt.optDouble(1).toFloat()))
                            }
                        }
                    }
                    if (pts.isNotEmpty()) {
                        add(StrokePath(pts, obj.optDouble("w", 3.0).toFloat(), obj.optInt("c", 0)))
                    }
                }
            }
            if (strokes.isNotEmpty()) result[qid] = strokes
        }
        result
    } catch (_: org.json.JSONException) {
        emptyMap()
    }
}

val ScratchpadMapSaver: Saver<Map<Long, List<StrokePath>>, String> = Saver(
    save = { encodeScratchpadMap(it) },
    restore = { decodeScratchpadMap(it) },
)

private fun toStoredPoint(x: Float, y: Float, widthPx: Float, heightPx: Float, normalized: Boolean): StrokePoint =
    if (normalized) {
        StrokePoint(
            x = (x / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f),
            y = (y / heightPx.coerceAtLeast(1f)).coerceIn(0f, 1f),
        )
    } else {
        StrokePoint(x, y)
    }

private fun eraseStrokeAtCanvas(
    strokes: List<StrokePath>,
    xPx: Float,
    yPx: Float,
    widthPx: Float,
    heightPx: Float,
    hitRadiusPx: Float,
    normalized: Boolean,
): List<StrokePath> {
    if (!normalized) return eraseStrokeAt(strokes, xPx, yPx, hitRadiusPx)
    val safeW = widthPx.coerceAtLeast(1f)
    val safeH = heightPx.coerceAtLeast(1f)
    val hitIndex = strokes.indexOfLast { stroke ->
        val pts = stroke.points
        if (pts.isEmpty()) return@indexOfLast false
        if (pts.size == 1) {
            hypot(pts[0].x * safeW - xPx, pts[0].y * safeH - yPx) <= hitRadiusPx
        } else {
            var hit = false
            for (i in 0 until pts.lastIndex) {
                if (distancePointToSegment(
                        xPx,
                        yPx,
                        pts[i].x * safeW,
                        pts[i].y * safeH,
                        pts[i + 1].x * safeW,
                        pts[i + 1].y * safeH,
                    ) <= hitRadiusPx
                ) {
                    hit = true
                    break
                }
            }
            hit
        }
    }
    return if (hitIndex < 0) strokes else strokes.filterIndexed { index, _ -> index != hitIndex }
}

private fun buildStrokePath(points: List<StrokePoint>, widthPx: Float, heightPx: Float, normalized: Boolean): Path {
    val sx = if (normalized) widthPx else 1f
    val sy = if (normalized) heightPx else 1f
    return Path().apply {
        moveTo(points[0].x * sx, points[0].y * sy)
        for (i in 1 until points.size) {
            lineTo(points[i].x * sx, points[i].y * sy)
        }
    }
}

@Composable
fun ScratchpadOverlay(
    strokes: List<StrokePath>,
    onStrokesChange: (List<StrokePath>) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    normalizedCoordinates: Boolean = false,
) {
    val palette = LocalLintiPalette.current
    val density = LocalDensity.current
    var widthDp by remember { mutableFloatStateOf(3f) }
    var colorIndex by remember { mutableIntStateOf(0) }
    var eraserMode by remember { mutableStateOf(false) }
    val activePointBuffer = remember { ArrayList<StrokePoint>() }
    var activeVersion by remember { mutableIntStateOf(0) }
    var cachedCanvasWidth by remember { mutableFloatStateOf(0f) }
    var cachedCanvasHeight by remember { mutableFloatStateOf(0f) }
    val cachedPaths = remember(strokes, normalizedCoordinates, cachedCanvasWidth, cachedCanvasHeight) {
        val w = cachedCanvasWidth
        val h = cachedCanvasHeight
        if (normalizedCoordinates && (w <= 0f || h <= 0f)) {
            emptyList()
        } else {
            strokes.map { stroke ->
                if (stroke.points.size > 1) buildStrokePath(stroke.points, w, h, normalizedCoordinates) else null
            }
        }
    }
    val latestStrokes by androidx.compose.runtime.rememberUpdatedState(strokes)
    val latestOnStrokesChange by androidx.compose.runtime.rememberUpdatedState(onStrokesChange)
    val hitRadiusPx = with(density) { 18.dp.toPx() }
    val colors = remember(palette.textPrimary, palette.primary, palette.error) {
        listOf(palette.textPrimary, palette.primary, palette.error)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background.copy(alpha = 0.72f))
            .testTag("quiz-scratchpad-overlay"),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    cachedCanvasWidth = it.width.toFloat()
                    cachedCanvasHeight = it.height.toFloat()
                }
                .pointerInput(widthDp, colorIndex, eraserMode, normalizedCoordinates) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val canvasW = size.width.toFloat().coerceAtLeast(1f)
                        val canvasH = size.height.toFloat().coerceAtLeast(1f)
                        if (eraserMode) {
                            var updated = eraseStrokeAtCanvas(
                                strokes = latestStrokes,
                                xPx = down.position.x,
                                yPx = down.position.y,
                                widthPx = canvasW,
                                heightPx = canvasH,
                                hitRadiusPx = hitRadiusPx,
                                normalized = normalizedCoordinates,
                            )
                            if (updated !== latestStrokes) latestOnStrokesChange(updated)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                val next = eraseStrokeAtCanvas(
                                    strokes = updated,
                                    xPx = change.position.x,
                                    yPx = change.position.y,
                                    widthPx = canvasW,
                                    heightPx = canvasH,
                                    hitRadiusPx = hitRadiusPx,
                                    normalized = normalizedCoordinates,
                                )
                                if (next !== updated) {
                                    updated = next
                                    latestOnStrokesChange(updated)
                                }
                            }
                        } else {
                            activePointBuffer.clear()
                            activePointBuffer.add(
                                toStoredPoint(down.position.x, down.position.y, canvasW, canvasH, normalizedCoordinates),
                            )
                            activeVersion++
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                activePointBuffer.add(
                                    toStoredPoint(change.position.x, change.position.y, canvasW, canvasH, normalizedCoordinates),
                                )
                                activeVersion++
                            }
                            if (activePointBuffer.isNotEmpty()) {
                                val finished = StrokePath(activePointBuffer.toList(), widthDp, colorIndex)
                                activePointBuffer.clear()
                                activeVersion++
                                latestOnStrokesChange(latestStrokes + finished)
                            } else {
                                activePointBuffer.clear()
                                activeVersion++
                            }
                        }
                    }
                }
                .testTag("quiz-scratchpad-canvas"),
        ) {
            val w = size.width
            val h = size.height
            val sx = if (normalizedCoordinates) w else 1f
            val sy = if (normalizedCoordinates) h else 1f
            strokes.forEachIndexed { index, stroke ->
                val color = colors.getOrElse(stroke.colorIndex) { palette.textPrimary }
                val pxWidth = stroke.widthDp.dp.toPx()
                if (stroke.points.size == 1) {
                    val p = stroke.points[0]
                    drawCircle(color = color, radius = pxWidth / 2f, center = Offset(p.x * sx, p.y * sy))
                } else if (stroke.points.size > 1) {
                    val path = cachedPaths.getOrNull(index) ?: buildStrokePath(stroke.points, w, h, normalizedCoordinates)
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = pxWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
            if (activeVersion > 0 && activePointBuffer.isNotEmpty()) {
                val color = colors.getOrElse(colorIndex) { palette.textPrimary }
                val pxWidth = widthDp.dp.toPx()
                if (activePointBuffer.size == 1) {
                    val p = activePointBuffer[0]
                    drawCircle(color = color, radius = pxWidth / 2f, center = Offset(p.x * sx, p.y * sy))
                } else {
                    drawPath(
                        path = buildStrokePath(activePointBuffer, w, h, normalizedCoordinates),
                        color = color,
                        style = Stroke(width = pxWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = palette.surface.copy(alpha = 0.96f),
                shape = RoundedCornerShape(18.dp),
                shadowElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf(3f to "细", 6f to "粗").forEach { (w, label) ->
                        val selected = !eraserMode && widthDp == w
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) palette.primaryPale else palette.surface)
                                .clickable {
                                    eraserMode = false
                                    widthDp = w
                                }
                                .padding(horizontal = 10.dp)
                                .semantics {
                                    contentDescription = "笔粗$label"
                                    role = Role.Button
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) palette.primary else palette.textSecondary,
                            )
                        }
                    }
                    colors.forEachIndexed { idx, color ->
                        val selected = !eraserMode && colorIndex == idx
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    eraserMode = false
                                    colorIndex = idx
                                }
                                .semantics {
                                    contentDescription = "画笔颜色${idx + 1}"
                                    role = Role.Button
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 20.dp else 14.dp)
                                    .clip(CircleShape)
                                    .background(color),
                            )
                        }
                    }
                    IconButton(
                        onClick = { eraserMode = !eraserMode },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (eraserMode) palette.primaryPale else palette.surface)
                            .testTag("quiz-scratchpad-eraser"),
                    ) {
                        Icon(
                            Icons.Outlined.AutoFixOff,
                            contentDescription = "橡皮整笔擦",
                            tint = if (eraserMode) palette.primary else palette.textSecondary,
                        )
                    }
                    IconButton(
                        onClick = { onStrokesChange(undoLastStroke(strokes)) },
                        enabled = strokes.isNotEmpty(),
                        modifier = Modifier.size(48.dp).testTag("quiz-scratchpad-undo"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Undo,
                            contentDescription = "撤销一笔",
                            tint = if (strokes.isNotEmpty()) palette.textPrimary else palette.textTertiary,
                        )
                    }
                    IconButton(
                        onClick = { onStrokesChange(emptyList()) },
                        enabled = strokes.isNotEmpty(),
                        modifier = Modifier.size(48.dp).testTag("quiz-scratchpad-clear"),
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "清空本题草稿",
                            tint = if (strokes.isNotEmpty()) palette.error else palette.textTertiary,
                        )
                    }
                    Spacer(Modifier.weight(1f, fill = false))
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp).testTag("quiz-scratchpad-close"),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭草稿纸", tint = palette.textPrimary)
                    }
                }
            }
        }
    }
}
