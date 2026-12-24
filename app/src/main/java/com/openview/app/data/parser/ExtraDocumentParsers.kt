package com.openview.app.data.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile

object ExtraDocumentParsers {

    /**
     * Parses OpenDocument Text (.odt) content.xml into clean HTML styled like a document sheet.
     */
    suspend fun parseOdtToHtml(file: File, darkMode: Boolean): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("content.xml") ?: error("Missing content.xml in ODT")
                    val doc = zip.getInputStream(entry).use {
                        SafeXml.newDocumentBuilderFactory().newDocumentBuilder().parse(it)
                    }
                    val bodyText = doc.getElementsByTagNameNS("*", "text").item(0) as? Element
                        ?: error("Empty ODT document")

                    val sb = StringBuilder()
                    val children = bodyText.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i)
                        if (node.nodeType != Node.ELEMENT_NODE) continue
                        val el = node as Element
                        when (el.localName) {
                            "h" -> {
                                val level = (el.getAttribute("text:outline-level").toIntOrNull() ?: 1).coerceIn(1, 4)
                                sb.append("<h$level>${DocxHtmlParser.escapeHtml(el.textContent)}</h$level>")
                            }
                            "p" -> {
                                val txt = el.textContent
                                if (txt.isEmpty()) sb.append("<p class=\"empty\">&nbsp;</p>")
                                else sb.append("<p>${DocxHtmlParser.escapeHtml(txt)}</p>")
                            }
                            "list" -> {
                                sb.append("<ul>")
                                val items = el.getElementsByTagNameNS("*", "list-item")
                                for (j in 0 until items.length) {
                                    val li = items.item(j)
                                    sb.append("<li>${DocxHtmlParser.escapeHtml(li.textContent.trim())}</li>")
                                }
                                sb.append("</ul>")
                            }
                            "table" -> {
                                sb.append("<div class=\"table-wrap\"><table>")
                                val rows = el.getElementsByTagNameNS("*", "table-row")
                                for (r in 0 until rows.length) {
                                    val row = rows.item(r) as? Element ?: continue
                                    sb.append("<tr>")
                                    val cells = row.getElementsByTagNameNS("*", "table-cell")
                                    val tag = if (r == 0) "th" else "td"
                                    for (c in 0 until cells.length) {
                                        sb.append("<$tag>${DocxHtmlParser.escapeHtml(cells.item(c).textContent.trim())}</$tag>")
                                    }
                                    sb.append("</tr>")
                                }
                                sb.append("</table></div>")
                            }
                        }
                    }
                    wrapSheetHtml(sb.toString(), darkMode)
                }
            }
        }

    /**
     * Parses OpenDocument Spreadsheet (.ods) into our native SpreadsheetWorkbook grid.
     */
    suspend fun parseOds(file: File): Result<SpreadsheetWorkbook> =
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("content.xml") ?: error("Missing content.xml in ODS")
                    val doc = zip.getInputStream(entry).use {
                        SafeXml.newDocumentBuilderFactory().newDocumentBuilder().parse(it)
                    }
                    val tables = doc.getElementsByTagNameNS("*", "table")
                    val sheets = ArrayList<SpreadsheetSheet>()
                    for (t in 0 until tables.length) {
                        val table = tables.item(t) as? Element ?: continue
                        val name = table.getAttribute("table:name").ifBlank { "Sheet ${t + 1}" }
                        val rowNodes = table.getElementsByTagNameNS("*", "table-row")
                        val rows = ArrayList<List<SpreadsheetCell>>()
                        var maxCols = 0
                        for (r in 0 until rowNodes.length.coerceAtMost(1000)) {
                            val rowEl = rowNodes.item(r) as? Element ?: continue
                            val cellNodes = rowEl.getElementsByTagNameNS("*", "table-cell")
                            val rowCells = ArrayList<SpreadsheetCell>()
                            for (c in 0 until cellNodes.length) {
                                val cEl = cellNodes.item(c) as? Element ?: continue
                                val repeat = (cEl.getAttribute("table:number-columns-repeated").toIntOrNull() ?: 1)
                                    .coerceIn(1, 20)
                                val valText = cEl.textContent.trim()
                                val isNum = cEl.getAttribute("office:value-type") == "float" ||
                                    valText.replace(',', '.').toDoubleOrNull() != null
                                repeat(repeat) {
                                    if (rowCells.size < 80) {
                                        rowCells.add(SpreadsheetCell(value = valText, isNumeric = isNum))
                                    }
                                }
                            }
                            if (rowCells.any { it.value.isNotEmpty() }) {
                                maxCols = maxOf(maxCols, rowCells.size)
                                rows.add(rowCells)
                            }
                        }
                        if (rows.isNotEmpty()) {
                            sheets.add(SpreadsheetSheet(name, rows, maxCols))
                        }
                    }
                    if (sheets.isEmpty()) error("No tables found in ODS file")
                    SpreadsheetWorkbook(sheets)
                }
            }
        }

    /**
     * Parses OpenDocument Presentation (.odp) into simple slide decks.
     */
    suspend fun parseOdp(file: File, darkMode: Boolean): Result<PresentationDeck> =
        withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("content.xml") ?: error("Missing content.xml in ODP")
                    val doc = zip.getInputStream(entry).use {
                        SafeXml.newDocumentBuilderFactory().newDocumentBuilder().parse(it)
                    }
                    val pages = doc.getElementsByTagNameNS("*", "page")
                    val slides = ArrayList<PresentationSlide>()
                    for (i in 0 until pages.length) {
                        val page = pages.item(i) as? Element ?: continue
                        val pNodes = page.getElementsByTagNameNS("*", "p")
                        val plain = StringBuilder()
                        val html = StringBuilder("<div class=\"slide\" style=\"background:#FFFFFF;padding:24px;display:flex;flex-direction:column;justify-content:center;\">")
                        for (j in 0 until pNodes.length) {
                            val t = pNodes.item(j).textContent.trim()
                            if (t.isNotEmpty()) {
                                plain.append(t).append(' ')
                                val tag = if (j == 0) "h2" else "p"
                                html.append("<$tag style=\"margin:0 0 8px;color:#1A1C1E;\">${DocxHtmlParser.escapeHtml(t)}</$tag>")
                            }
                        }
                        html.append("</div>")
                        val wrapped = """
                            <!doctype html><html><head><meta charset="utf-8"/>
                            <meta name="viewport" content="width=device-width,initial-scale=1.0"/>
                            <style>html,body{margin:0;height:100%;font-family:-apple-system,Roboto,sans-serif;} .slide{min-height:100vh;box-sizing:border-box;}</style>
                            </head><body>$html</body></html>
                        """.trimIndent()
                        slides.add(PresentationSlide(index = i + 1, html = wrapped, plainText = plain.toString()))
                    }
                    if (slides.isEmpty()) error("No slides found in ODP file")
                    PresentationDeck(slides = slides, aspectRatio = 16f / 9f)
                }
            }
        }

    /**
     * Lightweight offline RTF -> plain text extractor (handles Unicode \uN, \'xx cp1251/latin, paragraphs).
     */
    suspend fun extractRtfText(file: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = file.inputStream().use {
                val max = 2 * 1024 * 1024
                val buf = ByteArray(max)
                val len = it.read(buf)
                String(buf, 0, len.coerceAtLeast(0), Charsets.ISO_8859_1)
            }
            val cp1251 = runCatching { Charset.forName("windows-1251") }.getOrDefault(Charsets.ISO_8859_1)
            val out = StringBuilder()
            var i = 0
            var depth = 0
            var skipGroupDepth = -1

            while (i < raw.length) {
                val ch = raw[i]
                when (ch) {
                    '{' -> {
                        depth++
                        val ahead = raw.substring(i, (i + 18).coerceAtMost(raw.length))
                        if (skipGroupDepth == -1 && (
                                ahead.startsWith("{\\fonttbl") ||
                                ahead.startsWith("{\\colortbl") ||
                                ahead.startsWith("{\\stylesheet") ||
                                ahead.startsWith("{\\*\\") ||
                                ahead.startsWith("{\\info")
                                )
                        ) {
                            skipGroupDepth = depth
                        }
                        i++
                    }
                    '}' -> {
                        if (depth == skipGroupDepth) skipGroupDepth = -1
                        depth = (depth - 1).coerceAtLeast(0)
                        i++
                    }
                    '\\' -> {
                        i++
                        if (i >= raw.length) break
                        val next = raw[i]
                        when {
                            next == '\\' || next == '{' || next == '}' -> {
                                if (skipGroupDepth == -1) out.append(next)
                                i++
                            }
                            next == '\'' && i + 2 < raw.length -> {
                                val hex = raw.substring(i + 1, i + 3).toIntOrNull(16)
                                if (skipGroupDepth == -1 && hex != null) {
                                    out.append(String(byteArrayOf(hex.toByte()), cp1251))
                                }
                                i += 3
                            }
                            else -> {
                                val start = i
                                while (i < raw.length && raw[i].isLetter()) i++
                                val word = raw.substring(start, i)
                                val numStart = i
                                if (i < raw.length && raw[i] == '-') i++
                                while (i < raw.length && raw[i].isDigit()) i++
                                val num = raw.substring(numStart, i).toIntOrNull()
                                if (i < raw.length && raw[i] == ' ') i++
                                if (skipGroupDepth == -1) {
                                    when (word) {
                                        "par", "line" -> out.append('\n')
                                        "tab" -> out.append('\t')
                                        "u" -> if (num != null) {
                                            out.append(num.toChar())
                                            if (i < raw.length && raw[i] == '?') i++
                                        }
                                    }
                                }
                            }
                        }
                    }
                    '\r', '\n' -> i++
                    else -> {
                        if (skipGroupDepth == -1) out.append(ch)
                        i++
                    }
                }
            }
            out.toString().trim().ifEmpty { "Empty RTF document" }
        }
    }

    private fun wrapSheetHtml(bodyHtml: String, darkMode: Boolean): String {
        val deskBg = if (darkMode) "#121316" else "#EFECE6"
        val sheetBg = if (darkMode) "#1C1F24" else "#FFFFFF"
        val textColor = if (darkMode) "#E7E9EC" else "#1A1C1E"
        val border = if (darkMode) "#2E333C" else "#DCD8CE"
        return """
            <!doctype html><html><head><meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=5.0"/>
            <style>
              * { box-sizing: border-box; }
              body { margin:0; padding:12px; background:$deskBg; color:$textColor; font-family:-apple-system,Roboto,sans-serif; font-size:14.5px; line-height:1.55; }
              .sheet { max-width:820px; margin:0 auto; background:$sheetBg; border:1px solid $border; border-radius:6px; padding:20px 18px; }
              h1,h2,h3,h4 { margin:0.6em 0 0.4em; font-weight:600; }
              p { margin:0 0 0.55em; } p.empty { height:0.45em; margin:0; }
              .table-wrap { overflow-x:auto; margin:10px 0; }
              table { width:100%; border-collapse:collapse; font-size:0.92em; }
              th,td { border:1px solid $border; padding:6px 8px; text-align:left; }
            </style></head><body><div class="sheet">$bodyHtml</div></body></html>
        """.trimIndent()
    }
}
