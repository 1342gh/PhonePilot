package com.phonepilot.android.docx

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.xml.sax.InputSource

/**
 * Minimal OOXML paragraph rewriting for .docx `word/document.xml`. It keeps the document element,
 * section properties, and the first paragraph's `<w:pPr>` / `<w:rPr>` as style templates, so a
 * plain-text body can replace the template paragraphs while keeping the same font and spacing.
 */
object DocxTransformer {
    const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"

    fun readParagraphs(documentXml: String): List<String> {
        val document = parse(documentXml) ?: return emptyList()
        val body = findBody(document) ?: return emptyList()
        val result = mutableListOf<String>()
        for (i in 0 until body.childNodes.length) {
            val node = body.childNodes.item(i)
            if (node is Element && node.namespaceURI == W_NS && node.localName == "p") {
                result += paragraphText(node)
            }
        }
        return result
    }

    fun replaceBodyParagraphs(documentXml: String, paragraphs: List<String>): String {
        val document = parse(documentXml) ?: return documentXml
        val body = findBody(document) ?: return documentXml

        val firstParagraph = childElement(body, "p")
        val pPrTemplate = firstParagraph?.let { childElement(it, "pPr") }
        val rPrTemplate = firstParagraph?.let { p -> childElement(p, "r")?.let { childElement(it, "rPr") } }

        val paragraphsToRemove = mutableListOf<Element>()
        var sectPr: Element? = null
        for (i in 0 until body.childNodes.length) {
            val node = body.childNodes.item(i)
            if (node is Element && node.namespaceURI == W_NS) {
                when (node.localName) {
                    "p" -> paragraphsToRemove += node
                    "sectPr" -> sectPr = node
                }
            }
        }
        paragraphsToRemove.forEach { body.removeChild(it) }

        for (text in paragraphs) {
            val p = document.createElementNS(W_NS, "w:p")
            pPrTemplate?.let { p.appendChild(it.cloneNode(true)) }
            val r = document.createElementNS(W_NS, "w:r")
            rPrTemplate?.let { r.appendChild(it.cloneNode(true)) }
            val t = document.createElementNS(W_NS, "w:t")
            t.setAttributeNS(XML_NS, "xml:space", "preserve")
            t.textContent = text
            r.appendChild(t)
            p.appendChild(r)
            body.insertBefore(p, sectPr)
        }
        return serialize(document)
    }

    private fun parse(xml: String): Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
    }.getOrNull()

    private fun findBody(document: Document): Element? =
        document.getElementsByTagNameNS(W_NS, "body").item(0) as? Element

    private fun childElement(parent: Element, localName: String): Element? {
        for (i in 0 until parent.childNodes.length) {
            val node = parent.childNodes.item(i)
            if (node is Element && node.namespaceURI == W_NS && node.localName == localName) {
                return node
            }
        }
        return null
    }

    private fun paragraphText(paragraph: Element): String {
        val out = StringBuilder()
        collectText(paragraph, out)
        return out.toString()
    }

    private fun collectText(node: Node, out: StringBuilder) {
        if (node is Element && node.namespaceURI == W_NS && node.localName == "t") {
            out.append(node.textContent)
            return
        }
        for (i in 0 until node.childNodes.length) {
            collectText(node.childNodes.item(i), out)
        }
    }

    private fun serialize(document: Document): String = runCatching {
        val transformer = TransformerFactory.newInstance().newTransformer()
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
        transformer.setOutputProperty(OutputKeys.INDENT, "no")
        val writer = StringWriter()
        transformer.transform(DOMSource(document), StreamResult(writer))
        writer.toString()
    }.getOrDefault("")
}
