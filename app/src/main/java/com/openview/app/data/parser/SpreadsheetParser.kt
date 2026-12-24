package com.openview.app.data.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max

data class SpreadsheetCell(
    val value: String,
    val formula: String? = null,
    val isNumeric: Boolean = false
)

data class SpreadsheetSheet(
    val name: String,
    val rows: List<List<SpreadsheetCell>>,
    val maxColumns: Int
)

data class SpreadsheetWorkbook(
    val sheets: List<SpreadsheetSheet>
)

object SpreadsheetParser {

    suspend fun parse(file: File): Result<SpreadsheetWorkbook> = withContext(Dispatchers.IO) {
        runCatching {
            when (file.extension.lowercase()) {
                "csv" -> parseCsv(file, ',')
                "tsv" -> parseCsv(file, '\t')
                "xlsx" -> parseXlsx(file)
                else -> error("Формат .${file.extension} не поддерживается встроенным просмотрщиком таблиц")
            }
        }
    }

    private fun parseCsv(file: File, defaultDelimiter: Char): SpreadsheetWorkbook {
        val text = TextEncodingHelper.readTextAutoDetect(file)
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val delimiter = if (defaultDelimiter == '\t') '\t' else detectCsvDelimiter(firstLine)
        val rows = parseDelimitedLines(text, delimiter)
        val maxCols = rows.maxOfOrNull { it.size } ?: 0
        return SpreadsheetWorkbook(
            sheets = listOf(
                SpreadsheetSheet(
                    name = file.nameWithoutExtension.ifBlank { "Лист 1" },
                    rows = rows,
                    maxColumns = maxCols
                )
            )
        )
    }

    private fun detectCsvDelimiter(firstLine: String): Char {
        val semis = firstLine.count { it == ';' }
        val commas = firstLine.count { it == ',' }
        val tabs = firstLine.count { it == '\t' }
        return when {
            tabs > semis && tabs > commas -> '\t'
            semis > commas -> ';'
            else -> ','
        }
    }

    private fun parseDelimitedLines(text: String, delimiter: Char): List<List<SpreadsheetCell>> {
        val rows = ArrayList<List<SpreadsheetCell>>()
        var currentRow = ArrayList<SpreadsheetCell>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val maxRows = 2000

        while (i < text.length && rows.size < maxRows) {
            val c = text[i]
            when {
                inQuotes -> {
                    if (c == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            field.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(c)
                    }
                }
                c == '"' -> inQuotes = true
                c == delimiter -> {
                    currentRow.add(makeCell(field.toString()))
                    field.setLength(0)
                }
                c == '\n' -> {
                    currentRow.add(makeCell(field.toString()))
                    field.setLength(0)
                    rows.add(currentRow)
                    currentRow = ArrayList()
                }
                c == '\r' -> Unit
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(makeCell(field.toString()))
            rows.add(currentRow)
        }
        return rows
    }

    private fun parseXlsx(file: File): SpreadsheetWorkbook {
        ZipFile(file).use { zip ->
            val sharedStrings = parseSharedStrings(zip)
            val sheetTargets = parseSheetManifest(zip)
            val sheets = sheetTargets.mapNotNull { (name, path) ->
                val entry = zip.getEntry(path) ?: return@mapNotNull null
                parseWorksheet(zip, entry.name, name, sharedStrings)
            }
            if (sheets.isEmpty()) error("В файле не найдены листы таблицы")
            return SpreadsheetWorkbook(sheets)
        }
    }

    private fun parseSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val result = ArrayList<String>()
        val factory = SafeXml.newDocumentBuilderFactory()
        val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
        val sis = doc.getElementsByTagNameNS("*", "si")
        for (i in 0 until sis.length) {
            val si = sis.item(i) as? Element ?: continue
            val ts = si.getElementsByTagNameNS("*", "t")
            val sb = StringBuilder()
            for (j in 0 until ts.length) {
                sb.append(ts.item(j).textContent)
            }
            result.add(sb.toString())
        }
        return result
    }

    private fun parseSheetManifest(zip: ZipFile): List<Pair<String, String>> {
        val wbEntry = zip.getEntry("xl/workbook.xml") ?: return fallbackSheets(zip)
        val relsMap = mutableMapOf<String, String>()
        zip.getEntry("xl/_rels/workbook.xml.rels")?.let { relsEntry ->
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(relsEntry).use { factory.newDocumentBuilder().parse(it) }
            val rels = doc.getElementsByTagNameNS("*", "Relationship")
            for (i in 0 until rels.length) {
                val el = rels.item(i) as? Element ?: continue
                relsMap[el.getAttribute("Id")] = el.getAttribute("Target")
            }
        }

        val factory = SafeXml.newDocumentBuilderFactory()
        val doc = zip.getInputStream(wbEntry).use { factory.newDocumentBuilder().parse(it) }
        val nodes = doc.getElementsByTagNameNS("*", "sheet")
        val list = ArrayList<Pair<String, String>>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "Лист ${i + 1}" }
            val rId = el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                .ifBlank { el.getAttribute("r:id") }
            val target = relsMap[rId] ?: "worksheets/sheet${i + 1}.xml"
            val normalized = when {
                target.startsWith("/xl/") -> target.removePrefix("/")
                target.startsWith("/") -> target.removePrefix("/")
                target.startsWith("xl/") -> target
                else -> "xl/$target"
            }
            list.add(name to normalized)
        }
        return list.ifEmpty { fallbackSheets(zip) }
    }

    private fun fallbackSheets(zip: ZipFile): List<Pair<String, String>> {
        return zip.entries().toList()
            .filter { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
            .sortedBy { it.name }
            .mapIndexed { idx, e -> "Лист ${idx + 1}" to e.name }
    }

    private fun parseWorksheet(
        zip: ZipFile,
        entryName: String,
        sheetName: String,
        sharedStrings: List<String>
    ): SpreadsheetSheet {
        val entry = zip.getEntry(entryName) ?: return SpreadsheetSheet(sheetName, emptyList(), 0)
        val factory = SafeXml.newDocumentBuilderFactory()
        val doc = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
        val rowNodes = doc.getElementsByTagNameNS("*", "row")

        val rowsMap = LinkedHashMap<Int, MutableMap<Int, SpreadsheetCell>>()
        var maxCol = 0
        var maxRow = 0
        val maxRowsLimit = 1500

        for (i in 0 until rowNodes.length.coerceAtMost(maxRowsLimit)) {
            val rowEl = rowNodes.item(i) as? Element ?: continue
            val rowIdx = (rowEl.getAttribute("r").toIntOrNull() ?: (i + 1)) - 1
            maxRow = max(maxRow, rowIdx)
            val rowCells = rowsMap.getOrPut(rowIdx) { mutableMapOf() }

            val cellNodes = rowEl.getElementsByTagNameNS("*", "c")
            for (j in 0 until cellNodes.length) {
                val cEl = cellNodes.item(j) as? Element ?: continue
                val ref = cEl.getAttribute("r")
                val colIdx = columnIndexFromRef(ref).takeIf { it >= 0 } ?: j
                maxCol = max(maxCol, colIdx)

                val type = cEl.getAttribute("t")
                val fText = cEl.getElementsByTagNameNS("*", "f").item(0)?.textContent
                val vText = cEl.getElementsByTagNameNS("*", "v").item(0)?.textContent
                val isText = cEl.getElementsByTagNameNS("*", "is").item(0)?.textContent

                val (resolved, isNumeric) = when (type) {
                    "s" -> {
                        val idx = vText?.toIntOrNull()
                        (if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else "") to false
                    }
                    "inlineStr" -> (isText ?: "") to false
                    "b" -> (if (vText == "1") "TRUE" else "FALSE") to false
                    "str" -> (vText ?: "") to false
                    else -> {
                        val raw = vText ?: ""
                        raw to raw.toDoubleOrNull().let { it != null }
                    }
                }
                rowCells[colIdx] = SpreadsheetCell(
                    value = resolved,
                    formula = fText?.takeIf { it.isNotBlank() }?.let { "=$it" },
                    isNumeric = isNumeric
                )
            }
        }

        val totalCols = (maxCol + 1).coerceAtMost(100)
        val builtRows = ArrayList<List<SpreadsheetCell>>()
        for (r in 0..maxRow) {
            val rowData = rowsMap[r] ?: emptyMap()
            builtRows.add(List(totalCols) { c -> rowData[c] ?: SpreadsheetCell("") })
        }

        return SpreadsheetSheet(
            name = sheetName,
            rows = builtRows,
            maxColumns = totalCols
        )
    }

    private fun makeCell(raw: String): SpreadsheetCell {
        val trimmed = raw.trim()
        val normalizedNum = trimmed.replace(',', '.').replace(" ", "")
        val isNum = normalizedNum.isNotEmpty() && normalizedNum.toDoubleOrNull() != null
        return SpreadsheetCell(value = trimmed, isNumeric = isNum)
    }

    fun columnLabel(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.reverse().toString()
    }

    private fun columnIndexFromRef(ref: String): Int {
        if (ref.isBlank()) return -1
        var col = 0
        var found = false
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                col = col * 26 + (ch - 'A' + 1)
                found = true
            } else if (ch in 'a'..'z') {
                col = col * 26 + (ch - 'a' + 1)
                found = true
            } else break
        }
        return if (found) col - 1 else -1
    }
}

object TextEncodingHelper {
    fun readTextAutoDetect(file: File, maxBytes: Int = 2 * 1024 * 1024): String {
        val bytes = file.inputStream().use { input ->
            val buf = ByteArray(maxBytes)
            val read = input.read(buf)
            if (read <= 0) ByteArray(0) else buf.copyOf(read)
        }
        if (bytes.isEmpty()) return ""
        // Strip UTF-8 BOM if present
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        val replacementCount = utf8.count { it == '\uFFFD' }
        return if (replacementCount > 2 && replacementCount.toFloat() / utf8.length.coerceAtLeast(1) > 0.01f) {
            runCatching { String(bytes, Charset.forName("windows-1251")) }.getOrDefault(utf8)
        } else {
            utf8
        }
    }
}
