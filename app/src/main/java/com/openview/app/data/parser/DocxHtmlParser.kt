package com.openview.app.data.parser

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

object DocxHtmlParser {

    suspend fun parseToHtml(file: File, darkMode: Boolean): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val docEntry = zip.getEntry("word/document.xml")
                        ?: error("Файл не содержит word/document.xml (возможно, это старый формат .doc)")

                    val rels = parseRelationships(zip, "word/_rels/document.xml.rels")
                    val styles = parseStyleNames(zip)

                    val factory = SafeXml.newDocumentBuilderFactory()
                    val doc = zip.getInputStream(docEntry).use { factory.newDocumentBuilder().parse(it) }
                    val body = doc.getElementsByTagNameNS("*", "body").item(0) as? Element
                        ?: error("Пустое содержимое документа")

                    val contentHtml = StringBuilder()
                    var inList = false
                    var listTag = "ul"

                    val children = body.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i)
                        if (node.nodeType != Node.ELEMENT_NODE) continue
                        val el = node as Element
                        when (el.localName) {
                            "p" -> {
                                val numPr = firstChildByLocalName(firstChildByLocalName(el, "pPr"), "numPr")
                                val isListItem = numPr != null
                                if (isListItem && !inList) {
                                    listTag = "ul"
                                    contentHtml.append("<$listTag>")
                                    inList = true
                                } else if (!isListItem && inList) {
                                    contentHtml.append("</$listTag>")
                                    inList = false
                                }
                                contentHtml.append(renderParagraph(el, zip, rels, styles, isListItem))
                            }
                            "tbl" -> {
                                if (inList) {
                                    contentHtml.append("</$listTag>")
                                    inList = false
                                }
                                contentHtml.append(renderTable(el, zip, rels, styles))
                            }
                        }
                    }
                    if (inList) contentHtml.append("</$listTag>")

                    wrapInDocumentHtml(contentHtml.toString(), darkMode)
                }
            }
        }

    private fun parseRelationships(zip: ZipFile, path: String): Map<String, String> {
        val entry = zip.getEntry(path) ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        runCatching {
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
            val list = doc.getElementsByTagNameNS("*", "Relationship")
            for (i in 0 until list.length) {
                val el = list.item(i) as? Element ?: continue
                val id = el.getAttribute("Id")
                val target = el.getAttribute("Target")
                if (id.isNotBlank() && target.isNotBlank()) {
                    map[id] = target
                }
            }
        }
        return map
    }

    private fun parseStyleNames(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("word/styles.xml") ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        runCatching {
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
            val list = doc.getElementsByTagNameNS("*", "style")
            for (i in 0 until list.length) {
                val el = list.item(i) as? Element ?: continue
                val id = el.attrAny("styleId")
                val name = firstChildByLocalName(el, "name")?.attrAny("val").orEmpty()
                if (id.isNotBlank()) map[id] = name.ifBlank { id }
            }
        }
        return map
    }

    private fun renderParagraph(
        p: Element,
        zip: ZipFile,
        rels: Map<String, String>,
        styles: Map<String, String>,
        isListItem: Boolean
    ): String {
        val pPr = firstChildByLocalName(p, "pPr")
        val styleId = firstChildByLocalName(pPr, "pStyle")?.attrAny("val").orEmpty()
        val styleName = (styles[styleId] ?: styleId).lowercase()

        val tag = when {
            isListItem -> "li"
            styleName.contains("heading 1") || styleName.contains("заголовок 1") || styleName == "title" -> "h1"
            styleName.contains("heading 2") || styleName.contains("заголовок 2") || styleName == "subtitle" -> "h2"
            styleName.contains("heading 3") || styleName.contains("заголовок 3") -> "h3"
            styleName.contains("heading 4") || styleName.contains("заголовок 4") -> "h4"
            else -> "p"
        }

        val jc = firstChildByLocalName(pPr, "jc")?.attrAny("val").orEmpty()
        val alignCss = when (jc) {
            "center" -> "text-align:center;"
            "right", "end" -> "text-align:right;"
            "both", "distribute" -> "text-align:justify;"
            else -> ""
        }

        val inner = StringBuilder()
        val children = p.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            when (el.localName) {
                "r" -> inner.append(renderRun(el, zip, rels))
                "hyperlink" -> {
                    val rId = el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                        .ifBlank { el.getAttribute("r:id") }
                    val target = rels[rId]
                    val linkInner = StringBuilder()
                    val hc = el.childNodes
                    for (j in 0 until hc.length) {
                        val hNode = hc.item(j) as? Element ?: continue
                        if (hNode.localName == "r") linkInner.append(renderRun(hNode, zip, rels))
                    }
                    if (!target.isNullOrBlank() && (target.startsWith("http://") || target.startsWith("https://"))) {
                        inner.append("<a href=\"${escapeHtml(target)}\">$linkInner</a>")
                    } else {
                        inner.append(linkInner)
                    }
                }
            }
        }

        if (inner.isEmpty() && tag == "p") return "<p class=\"empty\">&nbsp;</p>"
        val styleAttr = if (alignCss.isNotEmpty()) " style=\"$alignCss\"" else ""
        return "<$tag$styleAttr>$inner</$tag>"
    }

    private fun renderRun(r: Element, zip: ZipFile, rels: Map<String, String>): String {
        val rPr = firstChildByLocalName(r, "rPr")
        val css = StringBuilder()
        val isBold = firstChildByLocalName(rPr, "b") != null &&
            firstChildByLocalName(rPr, "b")?.attrAny("val") != "0" &&
            firstChildByLocalName(rPr, "b")?.attrAny("val") != "false"
        val isItalic = firstChildByLocalName(rPr, "i") != null &&
            firstChildByLocalName(rPr, "i")?.attrAny("val") != "0" &&
            firstChildByLocalName(rPr, "i")?.attrAny("val") != "false"
        val isUnderline = firstChildByLocalName(rPr, "u") != null &&
            firstChildByLocalName(rPr, "u")?.attrAny("val") != "none"
        val isStrike = firstChildByLocalName(rPr, "strike") != null

        val color = firstChildByLocalName(rPr, "color")?.attrAny("val")
        if (!color.isNullOrBlank() && color.matches(Regex("[0-9A-Fa-f]{6}"))) {
            css.append("color:#$color;")
        }

        val sz = firstChildByLocalName(rPr, "sz")?.attrAny("val")?.toIntOrNull()
        if (sz != null && sz in 10..120) {
            val pt = sz / 2f
            css.append("font-size:${pt}pt;")
        }

        val highlight = firstChildByLocalName(rPr, "highlight")?.attrAny("val")
        if (!highlight.isNullOrBlank() && highlight != "none") {
            val bg = mapHighlightColor(highlight)
            if (bg != null) css.append("background:$bg;padding:0 2px;border-radius:2px;")
        }

        val shd = firstChildByLocalName(rPr, "shd")?.attrAny("fill")
        if (!shd.isNullOrBlank() && shd != "auto" && shd.matches(Regex("[0-9A-Fa-f]{6}"))) {
            css.append("background:#$shd;")
        }

        val content = StringBuilder()
        val children = r.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != Node.ELEMENT_NODE) continue
            val el = node as Element
            when (el.localName) {
                "t" -> content.append(escapeHtml(el.textContent))
                "tab" -> content.append("&emsp;")
                "br" -> {
                    val type = el.attrAny("type")
                    if (type == "page") {
                        content.append("<div class=\"page-break\"></div>")
                    } else {
                        content.append("<br/>")
                    }
                }
                "drawing", "pict" -> {
                    extractImageTag(el, zip, rels)?.let { content.append(it) }
                }
            }
        }

        if (content.isEmpty()) return ""
        var wrapped = content.toString()
        if (isBold) wrapped = "<strong>$wrapped</strong>"
        if (isItalic) wrapped = "<em>$wrapped</em>"
        if (isUnderline) wrapped = "<u>$wrapped</u>"
        if (isStrike) wrapped = "<s>$wrapped</s>"
        if (css.isNotEmpty()) wrapped = "<span style=\"$css\">$wrapped</span>"
        return wrapped
    }

    private fun extractImageTag(el: Element, zip: ZipFile, rels: Map<String, String>): String? {
        val blips = el.getElementsByTagNameNS("*", "blip")
        if (blips.length == 0) return null
        val blip = blips.item(0) as? Element ?: return null
        val embedId = blip.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "embed")
            .ifBlank { blip.getAttribute("r:embed") }
        val target = rels[embedId] ?: return null
        val zipPath = if (target.startsWith("/")) target.removePrefix("/") else "word/$target"
        val entry = zip.getEntry(zipPath) ?: return null
        if (entry.size > 4L * 1024L * 1024L) return null // Skip huge uncompressed blobs to keep memory safe
        val mime = when (zipPath.substringAfterLast('.').lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> "image/png"
        }
        val bytes = zip.getInputStream(entry).use(InputStream::readBytes)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "<img src=\"data:$mime;base64,$b64\" alt=\"Изображение\" />"
    }

    private fun renderTable(
        tbl: Element,
        zip: ZipFile,
        rels: Map<String, String>,
        styles: Map<String, String>
    ): String {
        val sb = StringBuilder("<div class=\"table-wrap\"><table>")
        val rows = tbl.childNodes
        var rowIndex = 0
        for (i in 0 until rows.length) {
            val rowNode = rows.item(i) as? Element ?: continue
            if (rowNode.localName != "tr") continue
            sb.append("<tr>")
            val cells = rowNode.childNodes
            for (j in 0 until cells.length) {
                val cellNode = cells.item(j) as? Element ?: continue
                if (cellNode.localName != "tc") continue
                val tcPr = firstChildByLocalName(cellNode, "tcPr")
                val gridSpan = firstChildByLocalName(tcPr, "gridSpan")?.attrAny("val")?.toIntOrNull()
                val shd = firstChildByLocalName(tcPr, "shd")?.attrAny("fill")
                val bgCss = if (!shd.isNullOrBlank() && shd != "auto" && shd.matches(Regex("[0-9A-Fa-f]{6}"))) {
                    "background:#$shd;"
                } else ""
                val colspanAttr = if (gridSpan != null && gridSpan > 1) " colspan=\"$gridSpan\"" else ""
                val styleAttr = if (bgCss.isNotEmpty()) " style=\"$bgCss\"" else ""
                val cellTag = if (rowIndex == 0) "th" else "td"
                sb.append("<$cellTag$colspanAttr$styleAttr>")
                val pNodes = cellNode.childNodes
                for (k in 0 until pNodes.length) {
                    val pNode = pNodes.item(k) as? Element ?: continue
                    if (pNode.localName == "p") {
                        sb.append(renderParagraph(pNode, zip, rels, styles, false))
                    } else if (pNode.localName == "tbl") {
                        sb.append(renderTable(pNode, zip, rels, styles))
                    }
                }
                sb.append("</$cellTag>")
            }
            sb.append("</tr>")
            rowIndex++
        }
        sb.append("</table></div>")
        return sb.toString()
    }

    private fun wrapInDocumentHtml(bodyHtml: String, darkMode: Boolean): String {
        val deskBg = if (darkMode) "#121316" else "#EFECE6"
        val sheetBg = if (darkMode) "#1C1F24" else "#FFFFFF"
        val textColor = if (darkMode) "#E7E9EC" else "#1A1C1E"
        val mutedBorder = if (darkMode) "#2E333C" else "#DCD8CE"
        val headerBg = if (darkMode) "#242830" else "#F4F2ED"
        val linkColor = if (darkMode) "#8AB4F8" else "#2D5DA1"

        return """
            <!doctype html>
            <html lang="ru">
            <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes"/>
            <style>
              * { box-sizing: border-box; }
              body {
                margin: 0;
                padding: 12px;
                background: $deskBg;
                color: $textColor;
                font-family: -apple-system, Roboto, "Segoe UI", sans-serif;
                font-size: 14.5px;
                line-height: 1.55;
                -webkit-text-size-adjust: 100%;
              }
              .sheet {
                max-width: 820px;
                margin: 0 auto;
                background: $sheetBg;
                border: 1px solid $mutedBorder;
                border-radius: 6px;
                padding: 20px 18px;
                word-wrap: break-word;
                overflow-wrap: break-word;
              }
              h1 { font-size: 1.55em; font-weight: 600; margin: 0.4em 0 0.45em; line-height: 1.25; }
              h2 { font-size: 1.3em; font-weight: 600; margin: 0.8em 0 0.4em; line-height: 1.3; }
              h3 { font-size: 1.12em; font-weight: 600; margin: 0.7em 0 0.35em; }
              h4 { font-size: 1.0em; font-weight: 600; margin: 0.6em 0 0.3em; }
              p { margin: 0 0 0.55em; }
              p.empty { margin: 0; height: 0.45em; }
              ul, ol { margin: 0.3em 0 0.7em 1.2em; padding: 0; }
              li { margin-bottom: 0.25em; }
              a { color: $linkColor; text-decoration: none; }
              img { max-width: 100%; height: auto; display: block; margin: 8px 0; border-radius: 4px; }
              .table-wrap { width: 100%; overflow-x: auto; margin: 10px 0; }
              table { width: 100%; border-collapse: collapse; font-size: 0.92em; }
              th, td { border: 1px solid $mutedBorder; padding: 6px 8px; vertical-align: top; text-align: left; }
              th { background: $headerBg; font-weight: 600; }
              td p, th p { margin: 0; }
              .page-break { border-top: 1px dashed $mutedBorder; margin: 18px 0; }
            </style>
            </head>
            <body>
              <div class="sheet">$bodyHtml</div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun mapHighlightColor(name: String): String? = when (name.lowercase()) {
        "yellow" -> "#FFF59D"
        "green" -> "#C8E6C9"
        "cyan" -> "#B2EBF2"
        "magenta" -> "#F8BBD0"
        "blue" -> "#BBDEFB"
        "red" -> "#FFCDD2"
        "lightgray", "lightgrey" -> "#E0E0E0"
        else -> null
    }

    private fun firstChildByLocalName(parent: Element?, localName: String): Element? {
        if (parent == null) return null
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n.localName == localName) {
                return n as Element
            }
        }
        return null
    }

    private fun Element.attrAny(name: String): String {
        val nsVal = getAttributeNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", name)
        if (nsVal.isNotEmpty()) return nsVal
        return getAttribute(name).ifBlank { getAttribute("w:$name") }
    }

    fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
