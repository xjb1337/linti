package com.xjb.linti.data.import

import org.w3c.dom.Document
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

internal object XmlSupport {
    fun parse(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isExpandEntityReferences = false
        runCatching {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { factory.setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        val builder = factory.newDocumentBuilder()
        // 即使设备不支持上面的 Xerces 特性，也用空 EntityResolver 阻断外部实体解析。
        builder.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    fun parseSax(input: InputStream, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        }
        runCatching {
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        runCatching {
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val parser = factory.newSAXParser()
        runCatching { parser.setProperty("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { parser.setProperty("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        val reader = parser.xmlReader
        reader.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
        reader.contentHandler = handler
        reader.parse(InputSource(input))
    }

    fun collectText(
        node: Node,
        onText: (String) -> Unit,
        onTab: () -> Unit,
        onBreak: () -> Unit,
    ) {
        when (node.nodeType) {
            Node.ELEMENT_NODE -> {
                val name = node.localName ?: node.nodeName.substringAfter(':')
                when (name) {
                    "t" -> onText(node.textContent.orEmpty())
                    "tab" -> onTab()
                    "br", "cr" -> onBreak()
                    else -> {
                        var child = node.firstChild
                        while (child != null) {
                            collectText(child, onText, onTab, onBreak)
                            child = child.nextSibling
                        }
                    }
                }
            }
        }
    }
}
