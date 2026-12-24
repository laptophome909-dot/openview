package com.openview.app.data.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

data class BookChapter(
    val title: String,
    val htmlBody: String
)

data class ParsedBook(
    val title: String,
    val author: String,
    val chapters: List<BookChapter>
)

object BookParser {

    suspend fun parse(file: File): Result<ParsedBook> = withContext(Dispatchers.IO) {
        runCatching {
            val lower = file.name.lowercase()
            when {
                lower.endsWith(".fb2.zip") -> parseFb2Zip(file)
                file.extension.lowercase() == "epub" -> parseEpub(file)
                file.extension.lowercase() == "fb2" -> parseFb2(file)
                else -> error("Unsupported book format: .${file.extension}")
            }
        }
    }

    private fun parseFb2Zip(file: File): ParsedBook {
        ZipFile(file).use { zip ->
            val fb2Entry = zip.entries().toList().firstOrNull {
                !it.isDirectory && it.name.lowercase().endsWith(".fb2")
            } ?: error("No .fb2 file found inside archive")
            val factory = SafeXml.newDocumentBuilderFactory()
            val doc = zip.getInputStream(fb2Entry).use { factory.newDocumentBuilder().parse(it) }
            return parseFb2Document(doc, file.nameWithoutExtension.removeSuffix(".fb2"))
        }
    }

    private fun parseEpub(file: File): ParsedBook {
        ZipFile(file).use { zip ->
            val containerEntry = zip.getEntry("META-INF/container.xml")
                ?: error("Некорректный EPUB: отсутствует META-INF/container.xml")
            val factory = SafeXml.newDocumentBuilderFactory()
            val containerDoc = zip.getInputStream(containerEntry).use {
                factory.newDocumentBuilder().parse(it)
            }
            val opfPath = (containerDoc.getElementsByTagNameNS("*", "rootfile").item(0) as? Element)
                ?.getAttribute("full-path")
                ?: error("Не найден путь к OPF")

            val opfEntry = zip.getEntry(opfPath) ?: error("Не найден файл $opfPath")
            val opfDir = opfPath.substringBeforeLast('/', "")
            val opfDoc = zip.getInputStream(opfEntry).use { factory.newDocumentBuilder().parse(it) }

            val title = opfDoc.getElementsByTagNameNS("*", "title").item(0)?.textContent
                ?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
            val author = opfDoc.getElementsByTagNameNS("*", "creator").item(0)?.textContent
                ?.takeIf { it.isNotBlank() } ?: "Неизвестный автор"

            val manifest = mutableMapOf<String, String>()
            val items = opfDoc.getElementsByTagNameNS("*", "item")
            for (i in 0 until items.length) {
                val el = items.item(i) as? Element ?: continue
                manifest[el.getAttribute("id")] = el.getAttribute("href")
            }

            val spineItems = opfDoc.getElementsByTagNameNS("*", "itemref")
            val chapters = ArrayList<BookChapter>()
            for (i in 0 until spineItems.length) {
                val el = spineItems.item(i) as? Element ?: continue
                val idref = el.getAttribute("idref")
                val href = manifest[idref] ?: continue
                val chapterPath = if (opfDir.isEmpty()) href else "$opfDir/$href"
                val entry = zip.getEntry(chapterPath) ?: zip.getEntry(href) ?: continue
                val rawHtml = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                val body = extractHtmlBody(rawHtml)
                if (body.isNotBlank()) {
                    val chapterTitle = Regex("<h[12][^>]*>(.*?)</h[12]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(body)?.groupValues?.getOrNull(1)
                        ?.replace(Regex("<[^>]+>"), "")
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?: "Глава ${chapters.size + 1}"
                    chapters.add(BookChapter(chapterTitle, body))
                }
            }

            if (chapters.isEmpty()) error("Не удалось извлечь главы из EPUB")
            return ParsedBook(title = title, author = author, chapters = chapters)
        }
    }

    private fun parseFb2(file: File): ParsedBook {
        val factory = SafeXml.newDocumentBuilderFactory()
        val doc = file.inputStream().use { factory.newDocumentBuilder().parse(it) }
        return parseFb2Document(doc, file.nameWithoutExtension)
    }

    private fun parseFb2Document(doc: org.w3c.dom.Document, fallbackTitle: String): ParsedBook {
        val titleEl = doc.getElementsByTagNameNS("*", "book-title").item(0)
        val title = titleEl?.textContent?.takeIf { it.isNotBlank() } ?: fallbackTitle

        val authorEl = doc.getElementsByTagNameNS("*", "author").item(0) as? Element
        val firstName = authorEl?.getElementsByTagNameNS("*", "first-name")?.item(0)?.textContent.orEmpty()
        val lastName = authorEl?.getElementsByTagNameNS("*", "last-name")?.item(0)?.textContent.orEmpty()
        val author = "$firstName $lastName".trim().ifBlank { "Неизвестный автор" }

        val bodyEl = doc.getElementsByTagNameNS("*", "body").item(0) as? Element
            ?: error("В FB2 отсутствует секция body")

        val chapters = ArrayList<BookChapter>()
        val topSections = mutableListOf<Element>()
        val bodyChildren = bodyEl.childNodes
        for (i in 0 until bodyChildren.length) {
            val n = bodyChildren.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n.localName == "section") {
                topSections.add(n as Element)
            }
        }

        if (topSections.isEmpty()) {
            chapters.add(BookChapter(title, renderFb2Node(bodyEl)))
        } else {
            topSections.forEachIndexed { idx, section ->
                val secTitle = firstChildLocal(section, "title")?.textContent
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
                    ?: "Глава ${idx + 1}"
                chapters.add(BookChapter(secTitle, renderFb2Node(section)))
            }
        }

        return ParsedBook(title = title, author = author, chapters = chapters)
    }

    private fun renderFb2Node(node: Element): String {
        val sb = StringBuilder()
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE -> sb.append(DocxHtmlParser.escapeHtml(child.textContent))
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    when (el.localName) {
                        "title" -> sb.append("<h2>${renderFb2Node(el)}</h2>")
                        "subtitle" -> sb.append("<h3>${renderFb2Node(el)}</h3>")
                        "p" -> sb.append("<p>${renderFb2Node(el)}</p>")
                        "empty-line" -> sb.append("<p class=\"empty\">&nbsp;</p>")
                        "emphasis" -> sb.append("<em>${renderFb2Node(el)}</em>")
                        "strong" -> sb.append("<strong>${renderFb2Node(el)}</strong>")
                        "strikethrough" -> sb.append("<s>${renderFb2Node(el)}</s>")
                        "epigraph", "cite" -> sb.append("<blockquote>${renderFb2Node(el)}</blockquote>")
                        "poem", "stanza" -> sb.append("<div class=\"poem\">${renderFb2Node(el)}</div>")
                        "v" -> sb.append("<p class=\"verse\">${renderFb2Node(el)}</p>")
                        "section" -> sb.append("<section>${renderFb2Node(el)}</section>")
                        else -> sb.append(renderFb2Node(el))
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun firstChildLocal(parent: Element, localName: String): Element? {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE && n.localName == localName) return n as Element
        }
        return null
    }

    private fun extractHtmlBody(raw: String): String {
        val match = Regex("<body[^>]*>(.*?)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(raw)
        return match?.groupValues?.getOrNull(1)?.trim() ?: raw
    }

    fun wrapReaderHtml(
        title: String,
        bodyHtml: String,
        fontSizePx: Int,
        serif: Boolean,
        palette: ReaderPalette
    ): String {
        val family = if (serif) "Georgia, \"Times New Roman\", serif" else "-apple-system, Roboto, sans-serif"
        return """
            <!doctype html>
            <html lang="ru">
            <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width, initial-scale=1.0"/>
            <style>
              * { box-sizing: border-box; }
              body {
                margin: 0;
                padding: 20px 20px 64px;
                background: ${palette.bg};
                color: ${palette.fg};
                font-family: $family;
                font-size: ${fontSizePx}px;
                line-height: 1.65;
                word-wrap: break-word;
              }
              .container { max-width: 680px; margin: 0 auto; }
              h1, h2, h3 { line-height: 1.3; font-weight: 600; margin: 1.1em 0 0.5em; }
              h2 { font-size: 1.3em; }
              h3 { font-size: 1.1em; }
              p { margin: 0 0 0.7em; text-align: left; }
              p.empty { height: 0.5em; margin: 0; }
              blockquote {
                margin: 0.9em 0;
                padding: 4px 14px;
                border-left: 2px solid ${palette.muted};
                color: ${palette.muted};
              }
              .poem { margin: 0.8em 0 0.8em 16px; }
              p.verse { margin: 0 0 0.2em; }
              img { max-width: 100%; height: auto; }
            </style>
            </head>
            <body>
              <div class="container">
                <h1 style="font-size:1.15em;color:${palette.muted};font-weight:500;margin-top:0;">${DocxHtmlParser.escapeHtml(title)}</h1>
                $bodyHtml
              </div>
            </body>
            </html>
        """.trimIndent()
    }
}

enum class ReaderPalette(val label: String, val bg: String, val fg: String, val muted: String) {
    PAPER("Бумага", "#F8F6F1", "#1A1C1E", "#656A72"),
    SEPIA("Сепия", "#F3EADB", "#2D261E", "#756756"),
    GRAPHITE("Тёмная", "#141619", "#E2E4E8", "#8F96A0")
}
