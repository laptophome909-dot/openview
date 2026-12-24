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

data class PresentationSlide(
    val index: Int,
    val html: String,
    val plainText: String,
    val notes: String = ""
)

data class PresentationDeck(
    val slides: List<PresentationSlide>,
    val aspectRatio: Float
)

object PptxHtmlParser {

    suspend fun parse(file: File, darkMode: Boolean): Result<PresentationDeck> =
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val (slideWidthEmu, slideHeightEmu) = parseSlideSize(zip)
                    val aspect = (slideWidthEmu.toFloat() / slideHeightEmu.coerceAtLeast(1L).toFloat())
                        .coerceIn(1.2f, 2.2f)

                    val slidePaths = zip.entries().toList()
                        .map { it.name }
                        .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                        .sortedBy { Regex("\\d+").find(it)?.value?.toIntOrNull() ?: 0 }

                    if (slidePaths.isEmpty()) {
                        error("В файле не найдены слайды (возможно, это старый формат .ppt)")
                    }

                    val factory = SafeXml.newDocumentBuilderFactory()
                    val slides = slidePaths.mapIndexed { idx, slidePath ->
                        val relsPath = slidePath.replace("ppt/slides/", "ppt/slides/_rels/") + ".rels"
                        val rels = parseRelationships(zip, relsPath)
                        val doc = zip.getInputStream(zip.getEntry(slidePath)).use {
                            factory.newDocumentBuilder().parse(it)
                        }

                        val plainTextSb = StringBuilder()
                        val canvasHtml = renderSlideCanvas(doc.documentElement, zip, rels, slideWidthEmu, slideHeightEmu, plainTextSb)
                        val notes = extractNotes(zip, rels)

                        PresentationSlide(
                            index = idx + 1,
                            html = wrapSlideHtml(canvasHtml, darkMode),
                            plainText = plainTextSb.toString(),
                            notes = notes
                        )
                    }

                    PresentationDeck(slides = slides, aspectRatio = aspect)
                }
            }
        }

    private fun parseSlideSize(zip: ZipFile): Pair<Long, Long> {
        val entry = zip.getEntry("ppt/presentation.xml") ?: return 12192000L to 6858000L
        return runCatching {
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
            val sldSz = doc.getElementsByTagNameNS("*", "sldSz").item(0) as? Element
            val cx = sldSz?.getAttribute("cx")?.toLongOrNull() ?: 12192000L
            val cy = sldSz?.getAttribute("cy")?.toLongOrNull() ?: 6858000L
            cx to cy
        }.getOrDefault(12192000L to 6858000L)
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
                map[el.getAttribute("Id")] = el.getAttribute("Target")
            }
        }
        return map
    }

    private fun renderSlideCanvas(
        root: Element,
        zip: ZipFile,
        rels: Map<String, String>,
        slideW: Long,
        slideH: Long,
        plainText: StringBuilder
    ): String {
        val sb = StringBuilder()

        // Background color if specified
        val bgColor = root.getElementsByTagNameNS("*", "bg").item(0)?.let { bgNode ->
            val bgEl = bgNode as? Element
            val srgb = bgEl?.getElementsByTagNameNS("*", "srgbClr")?.item(0) as? Element
            srgb?.getAttribute("val")?.takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }
        }
        val bgStyle = if (bgColor != null) "background:#$bgColor;" else "background:#FFFFFF;"
        sb.append("<div class=\"slide\" style=\"$bgStyle\">")

        val spTree = root.getElementsByTagNameNS("*", "spTree").item(0) as? Element
        if (spTree != null) {
            val children = spTree.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node.nodeType != Node.ELEMENT_NODE) continue
                val el = node as Element
                when (el.localName) {
                    "sp" -> sb.append(renderShape(el, slideW, slideH, plainText))
                    "pic" -> renderPicture(el, zip, rels, slideW, slideH)?.let { sb.append(it) }
                    "graphicFrame" -> sb.append(renderGraphicFrame(el, slideW, slideH, plainText))
                }
            }
        }

        sb.append("</div>")
        return sb.toString()
    }

    private fun renderShape(
        sp: Element,
        slideW: Long,
        slideH: Long,
        plainText: StringBuilder
    ): String {
        val rect = extractRect(sp, slideW, slideH)
        val spPr = sp.getElementsByTagNameNS("*", "spPr").item(0) as? Element
        val fill = spPr?.getElementsByTagNameNS("*", "solidFill")?.item(0) as? Element
        val fillHex = (fill?.getElementsByTagNameNS("*", "srgbClr")?.item(0) as? Element)
            ?.getAttribute("val")?.takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }

        val style = buildString {
            if (rect != null) {
                append("left:${rect.left}%;top:${rect.top}%;width:${rect.width}%;height:${rect.height}%;")
            }
            if (fillHex != null) append("background:#$fillHex;")
        }

        val txBody = sp.getElementsByTagNameNS("*", "txBody").item(0) as? Element
            ?: return if (fillHex != null && rect != null) "<div class=\"el\" style=\"$style\"></div>" else ""

        val textHtml = StringBuilder()
        val paragraphs = txBody.getElementsByTagNameNS("*", "p")
        for (i in 0 until paragraphs.length) {
            val p = paragraphs.item(i) as? Element ?: continue
            val pPr = firstChild(p, "pPr")
            val algn = pPr?.getAttribute("algn").orEmpty()
            val alignCss = when (algn) {
                "ctr" -> "text-align:center;"
                "r" -> "text-align:right;"
                "just" -> "text-align:justify;"
                else -> ""
            }
            val runs = p.getElementsByTagNameNS("*", "r")
            val pContent = StringBuilder()
            for (j in 0 until runs.length) {
                val r = runs.item(j) as? Element ?: continue
                val rPr = firstChild(r, "rPr")
                val bold = rPr?.getAttribute("b") == "1"
                val italic = rPr?.getAttribute("i") == "1"
                val sz = rPr?.getAttribute("sz")?.toIntOrNull()
                val rColor = (rPr?.getElementsByTagNameNS("*", "srgbClr")?.item(0) as? Element)
                    ?.getAttribute("val")?.takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }
                val t = firstChild(r, "t")?.textContent.orEmpty()
                if (t.isEmpty()) continue
                plainText.append(t).append(' ')
                val rStyle = buildString {
                    if (sz != null && sz in 600..10000) append("font-size:${(sz / 100f) * 0.85f}px;")
                    if (rColor != null) append("color:#$rColor;")
                }
                var html = DocxHtmlParser.escapeHtml(t)
                if (bold) html = "<strong>$html</strong>"
                if (italic) html = "<em>$html</em>"
                if (rStyle.isNotEmpty()) html = "<span style=\"$rStyle\">$html</span>"
                pContent.append(html)
            }
            if (pContent.isNotEmpty()) {
                textHtml.append("<p style=\"$alignCss\">$pContent</p>")
            }
        }

        if (textHtml.isEmpty() && fillHex == null) return ""
        return "<div class=\"el text\" style=\"$style\">$textHtml</div>"
    }

    private fun renderPicture(
        pic: Element,
        zip: ZipFile,
        rels: Map<String, String>,
        slideW: Long,
        slideH: Long
    ): String? {
        val rect = extractRect(pic, slideW, slideH) ?: return null
        val blip = pic.getElementsByTagNameNS("*", "blip").item(0) as? Element ?: return null
        val embedId = blip.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "embed")
            .ifBlank { blip.getAttribute("r:embed") }
        val target = rels[embedId] ?: return null
        val zipPath = normalizeZipPath("ppt/slides", target)
        val entry = zip.getEntry(zipPath) ?: return null
        if (entry.size > 5L * 1024L * 1024L) return null
        val mime = when (zipPath.substringAfterLast('.').lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            else -> "image/png"
        }
        val bytes = zip.getInputStream(entry).use(InputStream::readBytes)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "<img class=\"el\" src=\"data:$mime;base64,$b64\" style=\"left:${rect.left}%;top:${rect.top}%;width:${rect.width}%;height:${rect.height}%;object-fit:contain;\" />"
    }

    private fun renderGraphicFrame(
        frame: Element,
        slideW: Long,
        slideH: Long,
        plainText: StringBuilder
    ): String {
        val tbl = frame.getElementsByTagNameNS("*", "tbl").item(0) as? Element ?: return ""
        val rect = extractRect(frame, slideW, slideH)
        val style = if (rect != null) {
            "left:${rect.left}%;top:${rect.top}%;width:${rect.width}%;height:${rect.height}%;"
        } else ""
        val sb = StringBuilder("<div class=\"el tbl-box\" style=\"$style\"><table>")
        val rows = tbl.getElementsByTagNameNS("*", "tr")
        for (i in 0 until rows.length) {
            val tr = rows.item(i) as? Element ?: continue
            sb.append("<tr>")
            val cells = tr.getElementsByTagNameNS("*", "tc")
            for (j in 0 until cells.length) {
                val tc = cells.item(j) as? Element ?: continue
                val tNodes = tc.getElementsByTagNameNS("*", "t")
                val text = buildString {
                    for (k in 0 until tNodes.length) append(tNodes.item(k).textContent)
                }
                plainText.append(text).append(' ')
                val tag = if (i == 0) "th" else "td"
                sb.append("<$tag>${DocxHtmlParser.escapeHtml(text)}</$tag>")
            }
            sb.append("</tr>")
        }
        sb.append("</table></div>")
        return sb.toString()
    }

    private fun extractNotes(zip: ZipFile, rels: Map<String, String>): String {
        val target = rels.values.firstOrNull { it.contains("notesSlide") } ?: return ""
        val zipPath = normalizeZipPath("ppt/slides", target)
        val entry = zip.getEntry(zipPath) ?: return ""
        return runCatching {
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
            val ts = doc.getElementsByTagNameNS("*", "t")
            buildString {
                for (i in 0 until ts.length) {
                    val txt = ts.item(i).textContent
                    if (txt.isNotBlank()) append(txt).append(' ')
                }
            }.trim()
        }.getOrDefault("")
    }

    private data class RectPct(val left: Float, val top: Float, val width: Float, val height: Float)

    private fun extractRect(el: Element, slideW: Long, slideH: Long): RectPct? {
        val xfrm = el.getElementsByTagNameNS("*", "xfrm").item(0) as? Element ?: return null
        val off = firstChild(xfrm, "off") ?: return null
        val ext = firstChild(xfrm, "ext") ?: return null
        val x = off.getAttribute("x").toLongOrNull() ?: return null
        val y = off.getAttribute("y").toLongOrNull() ?: return null
        val cx = ext.getAttribute("cx").toLongOrNull() ?: return null
        val cy = ext.getAttribute("cy").toLongOrNull() ?: return null
        return RectPct(
            left = (x * 100f / slideW),
            top = (y * 100f / slideH),
            width = (cx * 100f / slideW),
            height = (cy * 100f / slideH)
        )
    }

    private fun normalizeZipPath(baseDir: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val parts = (baseDir.split("/") + target.split("/")).filter { it.isNotEmpty() }
        val stack = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(p)
            }
        }
        return stack.joinToString("/")
    }

    private fun firstChild(parent: Element?, localName: String): Element? {
        if (parent == null) return null
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n.localName == localName) return n as Element
        }
        return null
    }

    private fun wrapSlideHtml(slideHtml: String, darkMode: Boolean): String {
        val frameBg = if (darkMode) "#121316" else "#E9E6DF"
        return """
            <!doctype html>
            <html>
            <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=4.0, user-scalable=yes"/>
            <style>
              * { box-sizing: border-box; }
              html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: $frameBg; overflow: hidden; }
              .slide {
                position: relative;
                width: 100vw;
                height: 100vh;
                color: #1A1C1E;
                font-family: -apple-system, Roboto, sans-serif;
                overflow: hidden;
              }
              .el { position: absolute; overflow: hidden; }
              .el.text p { margin: 0 0 2px; line-height: 1.25; font-size: 13px; }
              .tbl-box table { width: 100%; border-collapse: collapse; font-size: 10px; background: #fff; }
              .tbl-box th, .tbl-box td { border: 1px solid #C8C4BC; padding: 2px 4px; }
              .tbl-box th { background: #ECEAE4; font-weight: 600; }
            </style>
            </head>
            <body>$slideHtml</body>
            </html>
        """.trimIndent()
    }
}
