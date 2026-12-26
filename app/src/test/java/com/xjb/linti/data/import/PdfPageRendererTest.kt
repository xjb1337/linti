package com.xjb.linti.data.import

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfPageRendererTest {
    @Test
    fun `one page render exception does not discard other pages in the batch`() {
        val result = PdfPageRenderer.renderPagesIndependently(
            pageIndices = listOf(0, 1, 2),
            renderPage = { pageIndex ->
                if (pageIndex == 1) error("模拟单页渲染失败")
                pageIndex
            },
            encodePage = { pageIndex -> byteArrayOf(pageIndex.toByte()) },
            recyclePage = {},
        )

        assertEquals(listOf(0, 2), result.map { it.first })
    }
}
