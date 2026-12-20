package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationEntry
import com.hypervi.app.model.XmlMergeResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * DOM-based XML merger for Xiaomi MIUI/HyperOS theme_values.xml.
 * Guarantees 100% preservation of <color>, <dimen>, <bool>, <integer>, <drawable> and MAML metadata
 * while deduplicating <string> entries and rejecting incompatible printf placeholders.
 */
object ThemeXmlMerger {

    const val TEMPLATE_LIGHT = "LightTemplate"
    const val TEMPLATE_DARK = "DarkTemplate"

    fun parseEntries(xmlContent: String): List<LocalizationEntry> {
        val doc = parseDocument(xmlContent)
        val result = mutableListOf<LocalizationEntry>()
        val root = doc.documentElement ?: return emptyList()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == "string") {
                val elem = node as Element
                val name = elem.getAttribute("name").trim()
                if (name.isNotEmpty()) {
                    result.add(LocalizationEntry(name = name, value = elem.textContent ?: ""))
                }
            }
        }
        return result
    }

    fun merge(
        existingXml: String?,
        incomingEntries: List<LocalizationEntry>,
        templateName: String? = null,
        referenceChinaStrings: Map<String, String> = emptyMap()
    ): XmlMergeResult {
        val doc = if (existingXml.isNullOrBlank()) {
            createEmptyDocument(templateName)
        } else {
            parseDocument(existingXml)
        }

        val root = doc.documentElement
            ?: throw IllegalArgumentException("theme_values.xml không có thẻ gốc hợp lệ")

        if (templateName != null && !root.hasAttribute("template") && root.tagName == "MIUI_Theme_Values") {
            root.setAttribute("template", templateName)
        }

        val existingStringElements = LinkedHashMap<String, Element>()
        var preservedNonStringCount = 0

        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val elem = node as Element
                if (elem.tagName == "string") {
                    val key = elem.getAttribute("name").trim()
                    if (key.isNotEmpty()) {
                        existingStringElements[key] = elem
                    }
                } else {
                    preservedNonStringCount++
                }
            }
        }

        var addedCount = 0
        var updatedCount = 0
        val skippedMismatch = mutableListOf<String>()
        val seenIncoming = HashSet<String>()

        for (entry in incomingEntries) {
            val key = entry.name.trim()
            if (key.isEmpty() || !seenIncoming.add(key)) continue

            // Validate standalone format specifiers first
            if (!FormatPlaceholderValidator.isValidStandalone(entry.value)) {
                skippedMismatch.add(key)
                continue
            }

            // Cross-check against China reference string or existing theme string if present
            val referenceText = referenceChinaStrings[key] ?: existingStringElements[key]?.textContent
            if (referenceText != null && !FormatPlaceholderValidator.isCompatible(referenceText, entry.value)) {
                skippedMismatch.add(key)
                continue
            }

            val safeValue = FormatPlaceholderValidator.escapeForAndroidStringValue(entry.value)
            val existingElem = existingStringElements[key]
            if (existingElem != null) {
                existingElem.textContent = safeValue
                updatedCount++
            } else {
                val newElem = doc.createElement("string")
                newElem.setAttribute("name", key)
                newElem.textContent = safeValue
                root.appendChild(newElem)
                existingStringElements[key] = newElem
                addedCount++
            }
        }

        val serialized = serializeDocument(doc)
        return XmlMergeResult(
            mergedXml = serialized,
            addedCount = addedCount,
            updatedCount = updatedCount,
            skippedPlaceholderMismatch = skippedMismatch,
            preservedNonStringCount = preservedNonStringCount
        )
    }

    private fun createEmptyDocument(templateName: String?): Document {
        val factory = newSecureFactory()
        val builder = factory.newDocumentBuilder()
        val doc = builder.newDocument()
        val root = doc.createElement("MIUI_Theme_Values")
        if (!templateName.isNullOrBlank()) {
            root.setAttribute("template", templateName)
        }
        doc.appendChild(root)
        return doc
    }

    private fun parseDocument(xml: String): Document {
        val cleaned = xml.trimStart('\uFEFF').trim()
        val factory = newSecureFactory()
        val builder = factory.newDocumentBuilder()
        return builder.parse(InputSource(StringReader(cleaned)))
    }

    private fun newSecureFactory(): DocumentBuilderFactory {
        return DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Exception) {
                // Android XML parser may not support all Xerces features
            }
        }
    }

    private fun serializeDocument(doc: Document): String {
        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
            try {
                setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4")
            } catch (_: Exception) {
                // Ignore if unsupported by platform transformer
            }
        }
        val writer = StringWriter()
        transformer.transform(DOMSource(doc), StreamResult(writer))
        return writer.toString()
            .replace("\r\n", "\n")
            .replace(Regex("\n{3,}"), "\n")
            .trimEnd() + "\n"
    }
}
