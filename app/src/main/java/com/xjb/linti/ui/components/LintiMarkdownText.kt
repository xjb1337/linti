package com.xjb.linti.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.xjb.linti.ui.theme.LocalLintiPalette

private sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class BulletItem(val text: String) : MarkdownBlock
    data class OrderedItem(val prefix: String, val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

@Composable
fun LintiMarkdownText(
    markdown: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLintiPalette.current
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = palette.surfaceContainer
    val codeColor = palette.primary
    val h12Style = remember(style) {
        style.copy(
            fontSize = if (style.fontSize.isSpecified) style.fontSize * 1.12f else style.fontSize,
            lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * 1.12f else style.lineHeight,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val h34Style = remember(style) { style.copy(fontWeight = FontWeight.SemiBold) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = if (block.level <= 2) h12Style else h34Style
                    val inlineText = remember(block.text, codeBg, codeColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor)
                    }
                    Text(
                        text = inlineText,
                        style = headingStyle,
                        color = color,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    val inlineText = remember(block.text, codeBg, codeColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor)
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "•",
                            style = style,
                            color = palette.primary,
                            modifier = Modifier.padding(start = 2.dp, end = 6.dp),
                        )
                        Text(
                            text = inlineText,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.OrderedItem -> {
                    val inlineText = remember(block.text, codeBg, codeColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor)
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = block.prefix,
                            style = style.copy(fontFeatureSettings = "tnum"),
                            color = palette.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        Text(
                            text = inlineText,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Quote -> {
                    val inlineText = remember(block.text, codeBg, codeColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surfaceContainer.copy(alpha = 0.7f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(palette.primary.copy(alpha = 0.65f)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = inlineText,
                            style = style,
                            color = palette.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Paragraph -> {
                    val inlineText = remember(block.text, codeBg, codeColor) {
                        parseInlineMarkdown(block.text, codeBg, codeColor)
                    }
                    Text(
                        text = inlineText,
                        style = style,
                        color = color,
                    )
                }
            }
        }
    }
}

private val headingRegex = Regex("""^(#{1,4})\s+(.+)$""")
private val bulletRegex = Regex("""^(?:[-*•])\s+(.+)$""")
private val orderedRegex = Regex("""^(\d+\.)\s+(.+)$""")
private val quoteRegex = Regex("""^>\s?(.*)$""")

private fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphLines = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphLines.isNotEmpty()) {
            blocks += MarkdownBlock.Paragraph(paragraphLines.joinToString("\n"))
            paragraphLines.clear()
        }
    }

    for (rawLine in lines) {
        val line = rawLine.trimEnd()
        val trimmed = line.trimStart()
        if (trimmed.isEmpty()) {
            flushParagraph()
            continue
        }
        val heading = headingRegex.matchEntire(trimmed)
        if (heading != null) {
            flushParagraph()
            blocks += MarkdownBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
            continue
        }
        val bullet = bulletRegex.matchEntire(trimmed)
        if (bullet != null) {
            flushParagraph()
            blocks += MarkdownBlock.BulletItem(bullet.groupValues[1].trim())
            continue
        }
        val ordered = orderedRegex.matchEntire(trimmed)
        if (ordered != null) {
            flushParagraph()
            blocks += MarkdownBlock.OrderedItem(ordered.groupValues[1], ordered.groupValues[2].trim())
            continue
        }
        val quote = quoteRegex.matchEntire(trimmed)
        if (quote != null) {
            flushParagraph()
            blocks += MarkdownBlock.Quote(quote.groupValues[1].trim())
            continue
        }
        paragraphLines += trimmed
    }
    flushParagraph()
    return blocks
}

internal fun parseInlineMarkdown(
    text: String,
    codeBg: Color = Color.Transparent,
    codeColor: Color = Color.Unspecified,
): AnnotatedString = buildAnnotatedString {
    var index = 0
    var noBoldStar = false
    var noBoldUnderscore = false
    var noCode = false
    var noItalic = false
    val boldStyle = SpanStyle(fontWeight = FontWeight.SemiBold)
    val italicStyle = SpanStyle(fontStyle = FontStyle.Italic)
    val codeStyle = SpanStyle(
        fontFamily = FontFamily.Monospace,
        background = codeBg,
        color = codeColor,
    )
    while (index < text.length) {
        val ch = text[index]
        when {
            !noBoldStar && ch == '*' && text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end > index + 2) {
                    withStyle(boldStyle) {
                        append(text.substring(index + 2, end))
                    }
                    index = end + 2
                } else {
                    if (end < 0) noBoldStar = true
                    append("**")
                    index += 2
                }
            }

            !noBoldUnderscore && ch == '_' && text.startsWith("__", index) -> {
                val end = text.indexOf("__", index + 2)
                if (end > index + 2) {
                    withStyle(boldStyle) {
                        append(text.substring(index + 2, end))
                    }
                    index = end + 2
                } else {
                    if (end < 0) noBoldUnderscore = true
                    append("__")
                    index += 2
                }
            }

            !noCode && ch == '`' -> {
                val end = text.indexOf('`', index + 1)
                if (end > index + 1) {
                    withStyle(codeStyle) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    if (end < 0) noCode = true
                    append('`')
                    index += 1
                }
            }

            !noItalic && ch == '*' -> {
                val end = text.indexOf('*', index + 1)
                if (end > index + 1) {
                    withStyle(italicStyle) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    if (end < 0) noItalic = true
                    append('*')
                    index += 1
                }
            }

            else -> {
                val start = index
                index += 1
                while (index < text.length) {
                    val next = text[index]
                    if (next == '*' || next == '_' || next == '`') break
                    index += 1
                }
                append(text, start, index)
            }
        }
    }
}
