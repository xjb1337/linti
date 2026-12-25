package com.xjb.linti.data.import

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class DocxDocumentExtractor : DocumentExtractor {
    override suspend fun extract(input: InputStream, fileName: String): ExtractionResult {
        if (fileName.substringAfterLast('.', "").equals("doc", ignoreCase = true)) {
            return ExtractionResult("", DocumentKind.DOCX, listOf("暂不支持旧版 .doc，请另存为 .docx 后重试"))
        }
        val tempFile = runCatching { copyToTempZip(input) }.getOrElse {
            return ExtractionResult("", DocumentKind.DOCX, listOf("DOCX 读取失败：${it.message ?: "文件可能已损坏"}"))
        }
        return try {
            ZipFile(tempFile).use { zip ->
                extractFromZip(zip)
            }
        } catch (error: Exception) {
            ExtractionResult("", DocumentKind.DOCX, listOf("DOCX 读取失败：${error.message ?: "文件可能已损坏"}"))
        } finally {
            tempFile.delete()
        }
    }

    private fun extractFromZip(zip: ZipFile): ExtractionResult {
        val entryNames = mutableSetOf<String>()
        var entryCount = 0
        val entriesEnum = zip.entries()
        while (entriesEnum.hasMoreElements()) {
            val entry = entriesEnum.nextElement()
            if (++entryCount > MAX_ENTRIES) {
                return ExtractionResult("", DocumentKind.DOCX, listOf("DOCX 读取失败：压缩文档条目过多，已停止读取"))
            }
            if (!entry.isDirectory) {
                entryNames += entry.name
            }
        }
        val documentEntry = zip.getEntry(DOCUMENT_XML)
            ?: return ExtractionResult("", DocumentKind.DOCX, listOf("DOCX 中未找到 word/document.xml"))

        var totalExtractedBytes = 0L
        fun limitedStream(entry: ZipEntry): InputStream {
            val raw = zip.getInputStream(entry)
            return object : FilterInputStream(raw) {
                private var entryBytes = 0L
                private fun account(count: Int) {
                    if (count <= 0) return
                    entryBytes += count
                    totalExtractedBytes += count
                    if (entryBytes > MAX_ENTRY_BYTES) {
                        throw IllegalArgumentException("单个文档条目过大，已停止读取")
                    }
                    if (totalExtractedBytes > MAX_TOTAL_BYTES) {
                        throw IllegalArgumentException("压缩文档内容过大，已停止读取")
                    }
                }
                override fun read(): Int {
                    val b = super.read()
                    if (b >= 0) account(1)
                    return b
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val read = super.read(b, off, len)
                    account(read)
                    return read
                }
            }
        }

        val relationships = mutableMapOf<String, String>()
        zip.getEntry(RELS_XML)?.let { relEntry ->
            runCatching {
                limitedStream(relEntry).use { stream ->
                    XmlSupport.parseSax(stream, object : DefaultHandler() {
                        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                            val name = elementLocalName(localName, qName)
                            if (name != "Relationship") return
                            val type = attributes.getValue("Type").orEmpty()
                            val targetMode = attributes.getValue("TargetMode").orEmpty()
                            if (!type.endsWith("/image") || targetMode.equals("External", true)) return
                            val target = attributes.getValue("Target").orEmpty()
                            val resolved = runCatching { URI(DOCUMENT_XML).resolve(target).normalize() }.getOrNull() ?: return
                            val resolvedName = resolved.path?.removePrefix("/") ?: return
                            if (resolved.isAbsolute || !resolvedName.startsWith("word/media/") ||
                                resolvedName.contains("..") || resolvedName.contains('\\')
                            ) return
                            if (resolvedName in entryNames) {
                                val id = attributes.getValue("Id").orEmpty()
                                if (id.isNotBlank()) relationships[id] = resolvedName
                            }
                        }
                    })
                }
            }
        }

        val mediaKeyByEntry = linkedMapOf<String, String>()
        val paragraphs = mutableListOf<String>()
        val paragraphStack = ArrayDeque<StringBuilder>()
        var tDepth = 0

        runCatching {
            limitedStream(documentEntry).use { stream ->
                XmlSupport.parseSax(stream, object : DefaultHandler() {
                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                        val name = elementLocalName(localName, qName)
                        when (name) {
                            "p" -> paragraphStack.addLast(StringBuilder())
                            "t" -> tDepth++
                            "tab" -> paragraphStack.lastOrNull()?.append('\t')
                            "br", "cr" -> paragraphStack.lastOrNull()?.append('\n')
                            "blip" -> {
                                val id = attributes.getValue(REL_NS, "embed")
                                    .orEmpty()
                                    .ifBlank { attributes.getValue("r:embed").orEmpty() }
                                appendImageMarker(id, paragraphStack.lastOrNull())
                            }
                            "imagedata" -> {
                                val id = attributes.getValue(REL_NS, "id")
                                    .orEmpty()
                                    .ifBlank { attributes.getValue("r:id").orEmpty() }
                                appendImageMarker(id, paragraphStack.lastOrNull())
                            }
                        }
                    }

                    private fun appendImageMarker(relId: String, target: StringBuilder?) {
                        if (target == null || relId.isBlank()) return
                        val mediaEntry = relationships[relId] ?: return
                        val key = mediaKeyByEntry.getOrPut(mediaEntry) { "image${mediaKeyByEntry.size}" }
                        target.append(DocxImages.marker(key))
                    }

                    override fun characters(ch: CharArray, start: Int, length: Int) {
                        if (tDepth > 0) {
                            paragraphStack.lastOrNull()?.append(ch, start, length)
                        }
                    }

                    override fun endElement(uri: String?, localName: String?, qName: String?) {
                        when (elementLocalName(localName, qName)) {
                            "t" -> if (tDepth > 0) tDepth--
                            "p" -> {
                                val text = paragraphStack.removeLastOrNull()?.toString()?.trim().orEmpty()
                                if (text.isNotBlank()) paragraphs += text
                            }
                        }
                    }
                })
            }
        }.getOrElse {
            return ExtractionResult("", DocumentKind.DOCX, listOf("DOCX XML 解析失败：${it.message ?: "未知错误"}"))
        }

        val pictures = linkedMapOf<String, ByteArray>()
        mediaKeyByEntry.forEach { (entryName, key) ->
            val mediaEntry = zip.getEntry(entryName) ?: return@forEach
            val bytes = limitedStream(mediaEntry).use { readAllBounded(it) }
            pictures[key] = bytes
        }

        return if (paragraphs.isEmpty()) {
            ExtractionResult("", DocumentKind.DOCX, listOf("DOCX 未提取到文本，可改用 TXT 或 AI 多模态识别"))
        } else {
            ExtractionResult(paragraphs.joinToString("\n"), DocumentKind.DOCX, embeddedImages = pictures)
        }
    }

    private fun elementLocalName(localName: String?, qName: String?): String =
        localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty().substringAfter(':')

    private fun copyToTempZip(input: InputStream): File {
        val file = File.createTempFile("linti_docx_", ".zip")
        try {
            file.outputStream().use { output ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_ZIP_FILE_BYTES) {
                        throw IllegalArgumentException("压缩文档体积超过上限，已停止读取")
                    }
                    output.write(buffer, 0, read)
                }
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    private fun readAllBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val DOCUMENT_XML = "word/document.xml"
        const val RELS_XML = "word/_rels/document.xml.rels"
        const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val MAX_ENTRIES = 250
        const val MAX_ENTRY_BYTES = 30 * 1024 * 1024L
        const val MAX_TOTAL_BYTES = 80 * 1024 * 1024L
        const val MAX_ZIP_FILE_BYTES = 100 * 1024 * 1024L
    }
}
