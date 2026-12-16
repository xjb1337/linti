package com.xjb.linti.ui.components

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun `parseInlineMarkdown formats bold italic code and keeps unclosed markers`() {
        val parsed = parseInlineMarkdown("重点**记忆**与*斜体*以及`code`，保留*未闭合")
        assertEquals("重点记忆与斜体以及code，保留*未闭合", parsed.text)
        assertTrue(parsed.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold && parsed.text.substring(it.start, it.end) == "记忆" })
        assertTrue(parsed.spanStyles.any { it.item.fontStyle == FontStyle.Italic && parsed.text.substring(it.start, it.end) == "斜体" })
        assertTrue(parsed.spanStyles.any { parsed.text.substring(it.start, it.end) == "code" })
    }
}
