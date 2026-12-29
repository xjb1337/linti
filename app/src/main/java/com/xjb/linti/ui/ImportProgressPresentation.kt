package com.xjb.linti.ui

internal data class ImportProgressPresentation(
    val progress: Float?,
    val label: String,
    val detail: String?,
) {
    val isDeterminate: Boolean get() = progress != null
}

private val importStepPattern = Regex("""第\s*(\d+)\s*/\s*(\d+)\s*([批页张题])""")
private val importTotalPattern = Regex("""共\s*(\d+)\s*([批页张题])""")
private val importScanPagesPattern = Regex("""识别\s*(\d+)\s*页""")
private val recognizedPattern = Regex("""已识别\s*(\d+)\s*题""")

internal fun resolveImportProgressPresentation(
    progressText: String,
    status: ImportTaskStatus = ImportTaskStatus.RUNNING,
    queuePosition: Int = 0,
): ImportProgressPresentation {
    if (status == ImportTaskStatus.QUEUED) {
        val detail = if (queuePosition > 0) "第 $queuePosition 位" else "等待前序任务"
        return ImportProgressPresentation(progress = null, label = "排队中", detail = detail)
    }
    val text = progressText.trim()
    if (status == ImportTaskStatus.FAILED) {
        return ImportProgressPresentation(progress = null, label = "导入失败", detail = text.ifBlank { null })
    }
    val step = importStepPattern.find(text)
    val current = step?.groupValues?.getOrNull(1)?.toIntOrNull()
    val stepTotal = step?.groupValues?.getOrNull(2)?.toIntOrNull()
    val unit = step?.groupValues?.getOrNull(3)
    val totalMatch = importTotalPattern.find(text)
    val scanPages = importScanPagesPattern.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val total = stepTotal
        ?: totalMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: scanPages
    val resolvedUnit = unit
        ?: totalMatch?.groupValues?.getOrNull(2)
        ?: scanPages?.let { "页" }
    val recognized = recognizedPattern.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val completed = when {
        current != null && total != null && total > 0 -> (current - 1).coerceIn(0, total)
        total != null && total > 0 -> 0
        else -> null
    }
    val progress = if (completed != null && total != null && total > 0) {
        completed.toFloat() / total.toFloat()
    } else {
        null
    }
    val label = when {
        current != null && total != null && resolvedUnit != null -> "第 $current/$total $resolvedUnit"
        total != null && resolvedUnit != null -> "共 $total $resolvedUnit"
        else -> "正在处理"
    }
    val rawDetail = text.takeIf { it.isNotBlank() }?.trimEnd('…', '.')
    val detail = when {
        recognized != null -> "已识别 $recognized 题"
        rawDetail.isNullOrBlank() -> null
        else -> rawDetail
    }
    return ImportProgressPresentation(progress = progress, label = label, detail = detail)
}
