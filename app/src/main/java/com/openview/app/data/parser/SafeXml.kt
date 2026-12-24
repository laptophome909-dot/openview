package com.openview.app.data.parser

import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Shared hardened XML factory to prevent XXE, entity expansion, and DTD-based attacks
 * when parsing untrusted DOCX, XLSX, PPTX, EPUB, and FB2 files.
 */
object SafeXml {
    fun newDocumentBuilderFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            isXIncludeAware = false
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
}
