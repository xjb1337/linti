package com.xjb.linti.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiFeedbackAndProgressTest {
    @Test
    fun toastEventDefaultsSupportLegacyDisplayAndOptionalAction() {
        val plain = UiToastEvent("已保存")
        assertEquals("已保存", plain.message)
        assertEquals(ToastTone.Neutral, plain.tone)
        assertNull(plain.actionLabel)
        assertEquals(4500L, plain.durationMs)
        assertNull(plain.onAction)

        var acted = false
        val action = UiToastEvent(
            message = "已标记 3 题为已复核",
            tone = ToastTone.Success,
            actionLabel = "撤销",
            durationMs = 5000L,
            onAction = { acted = true },
        )
        action.onAction?.invoke()
        assertTrue(acted)
        assertEquals(5000L, action.durationMs)
        assertEquals(ToastTone.Success, action.tone)
    }

    @Test
    fun importProgressUsesRealBatchPageAndQuestionCounts() {
        val batch = resolveImportProgressPresentation(
            "正在调用 AI 识别题目（第 2 / 4 批，已识别 12 题）…",
        )
        assertTrue(batch.isDeterminate)
        assertEquals(0.25f, batch.progress ?: -1f, 0.0001f)
        assertEquals("第 2/4 批", batch.label)
        assertEquals("已识别 12 题", batch.detail)

        val images = resolveImportProgressPresentation(
            "正在使用 AI 多模态识别图片（第 2 / 5 批）…",
        )
        assertTrue(images.isDeterminate)
        assertEquals(0.2f, images.progress ?: -1f, 0.0001f)
        assertEquals("第 2/5 批", images.label)

        val scannedPages = resolveImportProgressPresentation(
            "正在使用 AI 多模态识别 8 页扫描内容…",
        )
        assertTrue(scannedPages.isDeterminate)
        assertEquals(0f, scannedPages.progress ?: -1f, 0.0001f)
        assertEquals("共 8 页", scannedPages.label)

        val totalImages = resolveImportProgressPresentation(
            "正在压缩并预处理图片（共 5 张）…",
        )
        assertTrue(totalImages.isDeterminate)
        assertEquals(0f, totalImages.progress ?: -1f, 0.0001f)
        assertEquals("共 5 张", totalImages.label)

        val unknown = resolveImportProgressPresentation("正在解析题目与选项…")
        assertFalse(unknown.isDeterminate)
        assertNull(unknown.progress)
        assertEquals("正在处理", unknown.label)

        val queued = resolveImportProgressPresentation(
            progressText = "",
            status = ImportTaskStatus.QUEUED,
            queuePosition = 2,
        )
        assertFalse(queued.isDeterminate)
        assertEquals("排队中", queued.label)
        assertEquals("第 2 位", queued.detail)
    }
}
