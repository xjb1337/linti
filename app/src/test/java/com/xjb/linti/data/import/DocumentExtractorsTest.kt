package com.xjb.linti.data.import

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentExtractorsTest {
    @Test
    fun `TXT reads UTF-8 and falls back to GB18030`() = runBlocking {
        val standard = "1. UTF-8 虚构题干是否完整？\n答案：A\n"
        val utf8Result = TxtDocumentExtractor().extract(
            ByteArrayInputStream(standard.toByteArray(Charsets.UTF_8)),
            "questions.txt",
        )
        assertEquals(standard, utf8Result.text)
        assertTrue(utf8Result.warnings.isEmpty())

        val legacy = "1. 中药虚构题干是否完整？"
        val gbkResult = TxtDocumentExtractor().extract(
            ByteArrayInputStream(legacy.toByteArray(Charset.forName("GBK"))),
            "questions.txt",
        )
        assertEquals(legacy, gbkResult.text)
        assertTrue(gbkResult.warnings.any { it.contains("GB18030") })
    }

    @Test
    fun `CSV maps common Chinese headers and preserves selection data`() = runBlocking {
        val csv = """
            题号,题干,选项A,选项B,选项C,选项D,答案,解析,题型
            1,"表格中的虚构题干是否完整？",甲项,乙项,丙项,丁项,C,"表格解析，含逗号",单选题
        """.trimIndent()

        val extraction = CsvDocumentExtractor().extract(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)),
            "questions.csv",
        )

        assertTrue(extraction.warnings.any { it.contains("表头映射") })
        val parsed = LocalQuestionParser().parse(extraction.text)
        assertEquals(1, parsed.questions.size)
        assertEquals("C", parsed.questions.single().answer)
        assertEquals(4, parsed.questions.single().options.size)
        assertEquals("表格解析，含逗号", parsed.questions.single().explanation)
    }

    @Test
    fun `CSV without header uses documented common column order`() = runBlocking {
        val csv = """
            1,无表头虚构题干是否完整？,甲,乙,丙,丁,B,无表头解析,单选题
        """.trimIndent()

        val extraction = CsvDocumentExtractor().extract(
            ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)),
            "questions.csv",
        )

        assertTrue(extraction.warnings.any { it.contains("未检测到表头") })
        val question = LocalQuestionParser().parse(extraction.text).questions.single()
        assertEquals("B", question.answer)
        assertEquals(4, question.options.size)
    }

    @Test
    fun `CSV reader handles quoted quotes and embedded newlines`() {
        val rows = CsvReader.parse(
            "题干,答案\n\"含\"\"引号\"\"和\n换行\",A\n",
        )

        assertEquals(2, rows.size)
        assertTrue(rows[1][0].contains("换行"))
        assertEquals("A", rows[1][1])
    }

    @Test
    fun `DOCX extracts paragraphs and table cell text`() = runBlocking {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:r><w:t>1. DOCX 虚构题干是否完整？</w:t></w:r></w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>A. 表格选项甲</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>B. 表格选项乙</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
                <w:p><w:r><w:t>答案：A</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val docx = zipOf("word/document.xml" to documentXml.toByteArray(Charsets.UTF_8))

        val extraction = DocxDocumentExtractor().extract(ByteArrayInputStream(docx), "questions.docx")
        val parsed = LocalQuestionParser().parse(extraction.text)

        assertTrue(extraction.text.contains("表格选项甲"))
        assertEquals(1, parsed.questions.size)
        assertEquals("A", parsed.questions.single().answer)
    }

    @Test
    fun `XLSX reads shared strings and first sheet`() = runBlocking {
        val headers = listOf("题号", "题干", "选项A", "选项B", "选项C", "选项D", "答案", "解析", "题型")
        val values = headers + listOf(
            "1",
            "XLSX 虚构题干是否完整？",
            "甲",
            "乙",
            "丙",
            "丁",
            "D",
            "XLSX 解析",
            "单选题",
        )
        val sharedStringsXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            values.filter { it != "1" }.forEach { append("<si><t>").append(escapeXml(it)).append("</t></si>") }
            append("</sst>")
        }
        val sharedValues = values.filter { it != "1" }
        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            append("""<row r="1">""")
            headers.forEachIndexed { index, _ ->
                append("""<c r="${column(index)}1" t="s"><v>$index</v></c>""")
            }
            append("</row><row r=\"2\">")
            append("""<c r="A2"><v>1</v></c>""")
            sharedValues.drop(headers.size).forEachIndexed { offset, _ ->
                val sharedIndex = headers.size + offset
                append("""<c r="${column(offset + 1)}2" t="s"><v>$sharedIndex</v></c>""")
            }
            append("</row></sheetData></worksheet>")
        }
        val xlsx = zipOf(
            "xl/sharedStrings.xml" to sharedStringsXml.toByteArray(Charsets.UTF_8),
            "xl/worksheets/sheet1.xml" to sheetXml.toByteArray(Charsets.UTF_8),
        )

        val extraction = XlsxDocumentExtractor().extract(ByteArrayInputStream(xlsx), "questions.xlsx")
        val question = LocalQuestionParser().parse(extraction.text).questions.single()

        assertEquals("D", question.answer)
        assertEquals(4, question.options.size)
        assertTrue(extraction.warnings.any { it.contains("表头映射") })
    }

    @Test
    fun `XLSX rejects column reference beyond Excel limit instead of allocating`() {
        val sheetXml = """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="ZZZZZZ1"><v>1</v></c></row></sheetData></worksheet>"""
        val xlsx = zipOf("xl/worksheets/sheet1.xml" to sheetXml.toByteArray(Charsets.UTF_8))

        val result = XlsxWorksheetReader.read(ByteArrayInputStream(xlsx))

        assertTrue(result.error.orEmpty().contains("列号超出范围"))
        assertTrue(result.rows.isEmpty())
    }

    @Test
    fun `TextDecoder handles UTF-16 BOM and readBytesLimited rejects oversized input`() {
        val utf16le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "中文".toByteArray(Charsets.UTF_16LE)
        val decoded = TextDecoder.decode(utf16le)
        assertEquals("中文", decoded.text)
        assertEquals("UTF-16LE", decoded.charsetName)

        assertTrue(runCatching {
            TextDecoder.readBytesLimited(ByteArrayInputStream(ByteArray(32)), maxBytes = 16)
        }.isFailure)
    }

    @Test
    fun `ZipSupport enforces the entry limit for entries the selector skips`() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("junk.bin"))
            zip.write(ByteArray(30 * 1024 * 1024 + 1))
            zip.closeEntry()
        }

        val result = runCatching { ZipSupport.readEntries(ByteArrayInputStream(output.toByteArray())) { false } }

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("单个文档条目过大"))
    }

    @Test
    fun `PDF extractor delegates to injected text layer and warns on blank text`() = runBlocking {
        val populated = PdfDocumentExtractor(
            textExtractor = object : PdfTextExtractor {
                override fun extract(input: java.io.InputStream) =
                    PdfTextResult("1. PDF 虚构题干是否完整？\n答案：A")
            },
        ).extract(ByteArrayInputStream(byteArrayOf()), "questions.pdf")
        assertEquals(DocumentKind.PDF, populated.kind)
        assertTrue(populated.text.contains("PDF 虚构题干"))

        val blank = PdfDocumentExtractor(
            textExtractor = object : PdfTextExtractor {
                override fun extract(input: java.io.InputStream) = PdfTextResult("")
            },
        ).extract(ByteArrayInputStream(byteArrayOf()), "scan.pdf")
        assertTrue(blank.warnings.any { it.contains("未能提取 PDF 文本层") })
    }

    @Test
    fun `old Word format returns an actionable warning`() = runBlocking {
        val result = DocxDocumentExtractor().extract(ByteArrayInputStream(byteArrayOf()), "legacy.doc")

        assertTrue(result.text.isEmpty())
        assertTrue(result.warnings.single().contains(".docx"))
    }

    @Test
    fun `XLSX rejects sparse wide column instead of allocating dense row`() {
        val sheetXml = """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>题干</t></is></c><c r="XFD1" t="inlineStr"><is><t>残留</t></is></c></row></sheetData></worksheet>"""
        val xlsx = zipOf("xl/worksheets/sheet1.xml" to sheetXml.toByteArray(Charsets.UTF_8))

        val result = XlsxWorksheetReader.read(ByteArrayInputStream(xlsx))

        assertTrue(result.error.orEmpty().contains("有效列宽"))
        assertTrue(result.rows.isEmpty())
    }

    @Test
    fun `XLSX question extractor honors workbook tab order when workbook xml is present`() = runBlocking {
        val workbookXml = """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="First" sheetId="1" r:id="rId2"/><sheet name="Second" sheetId="2" r:id="rId1"/></sheets></workbook>"""
        val relsXml = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/></Relationships>"""
        val sheet1 = """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>题干</t></is></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>错误页签题目</t></is></c></row></sheetData></worksheet>"""
        val sheet2 = """<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>题干</t></is></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>首页签真实题目</t></is></c></row></sheetData></worksheet>"""
        val xlsx = zipOf(
            "xl/workbook.xml" to workbookXml.toByteArray(Charsets.UTF_8),
            "xl/_rels/workbook.xml.rels" to relsXml.toByteArray(Charsets.UTF_8),
            "xl/worksheets/sheet1.xml" to sheet1.toByteArray(Charsets.UTF_8),
            "xl/worksheets/sheet2.xml" to sheet2.toByteArray(Charsets.UTF_8),
        )

        val extraction = XlsxDocumentExtractor().extract(ByteArrayInputStream(xlsx), "tabs.xlsx")

        assertTrue(extraction.text.contains("首页签真实题目"))
        assertTrue(!extraction.text.contains("错误页签题目"))
    }

    @Test
    fun `DOCX streaming parser loads only referenced media and keeps nested paragraph text separate`() = runBlocking {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <w:body>
                <w:p>
                  <w:r><w:t>1. 含图题干</w:t></w:r>
                  <w:drawing><a:blip r:embed="rIdImg1"/></w:drawing>
                  <w:txbxContent><w:p><w:r><w:t>文本框内容</w:t></w:r></w:p></w:txbxContent>
                </w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val relsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rIdImg1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/used.png"/>
            </Relationships>
        """.trimIndent()
        val usedBytes = byteArrayOf(1, 2, 3, 4)
        val unusedBytes = ByteArray(1024) { 9 }
        val docx = zipOf(
            "word/document.xml" to documentXml.toByteArray(Charsets.UTF_8),
            "word/_rels/document.xml.rels" to relsXml.toByteArray(Charsets.UTF_8),
            "word/media/used.png" to usedBytes,
            "word/media/unused.png" to unusedBytes,
        )

        val extraction = DocxDocumentExtractor().extract(ByteArrayInputStream(docx), "media.docx")

        assertEquals(1, extraction.embeddedImages.size)
        assertTrue(extraction.embeddedImages.values.single().contentEquals(usedBytes))
        assertTrue(extraction.text.contains("1. 含图题干"))
        assertTrue(extraction.text.contains("文本框内容"))
        assertTrue(extraction.text.contains(DocxImages.marker("image0")))
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun column(index: Int): String {
        var value = index + 1
        val builder = StringBuilder()
        while (value > 0) {
            val remainder = (value - 1) % 26
            builder.append(('A' + remainder))
            value = (value - 1) / 26
        }
        return builder.reverse().toString()
    }

    private fun escapeXml(value: String): String =
        value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
