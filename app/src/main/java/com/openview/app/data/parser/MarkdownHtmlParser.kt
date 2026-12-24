package com.openview.app.data.parser

object MarkdownHtmlParser {

    fun toHtml(markdown: String, darkMode: Boolean): String {
        val lines = markdown.replace("\r\n", "\n").split("\n")
        val sb = StringBuilder()
        var inCodeBlock = false
        var inList = false
        var inOrdered = false
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.startsWith("```")) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                if (inCodeBlock) {
                    sb.append("</code></pre>")
                    inCodeBlock = false
                } else {
                    sb.append("<pre><code>")
                    inCodeBlock = true
                }
                i++
                continue
            }

            if (inCodeBlock) {
                sb.append(DocxHtmlParser.escapeHtml(line)).append("\n")
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                i++
                continue
            }

            // Horizontal rule
            if (trimmed.matches(Regex("^([-*_])\\1{2,}$"))) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                sb.append("<hr/>")
                i++
                continue
            }

            // Headings
            val headingMatch = Regex("^(#{1,6})\\s+(.*)$").find(trimmed)
            if (headingMatch != null) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                val level = headingMatch.groupValues[1].length
                val text = formatInline(headingMatch.groupValues[2])
                sb.append("<h$level>$text</h$level>")
                i++
                continue
            }

            // Blockquote
            if (trimmed.startsWith(">")) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                val qText = formatInline(trimmed.removePrefix(">").trim())
                sb.append("<blockquote>$qText</blockquote>")
                i++
                continue
            }

            // Markdown table
            if (trimmed.contains('|') && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("^\\|?[\\s:-]+\\|[\\s|:-]*$"))) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                sb.append("<div class=\"tbl-wrap\"><table><thead><tr>")
                splitTableRow(trimmed).forEach { cell ->
                    sb.append("<th>${formatInline(cell)}</th>")
                }
                sb.append("</tr></thead><tbody>")
                i += 2
                while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                    sb.append("<tr>")
                    splitTableRow(lines[i].trim()).forEach { cell ->
                        sb.append("<td>${formatInline(cell)}</td>")
                    }
                    sb.append("</tr>")
                    i++
                }
                sb.append("</tbody></table></div>")
                continue
            }

            // Unordered list / Task list
            if (trimmed.matches(Regex("^[-*+]\\s+.*$"))) {
                if (inOrdered) { sb.append("</ol>"); inOrdered = false }
                if (!inList) { sb.append("<ul>"); inList = true }
                val itemRaw = trimmed.substring(2).trim()
                val formatted = when {
                    itemRaw.startsWith("[x] ") || itemRaw.startsWith("[X] ") ->
                        "<input type=\"checkbox\" checked disabled/> ${formatInline(itemRaw.substring(4))}"
                    itemRaw.startsWith("[ ] ") ->
                        "<input type=\"checkbox\" disabled/> ${formatInline(itemRaw.substring(4))}"
                    else -> formatInline(itemRaw)
                }
                sb.append("<li>$formatted</li>")
                i++
                continue
            }

            // Ordered list
            val ordMatch = Regex("^\\d+\\.\\s+(.*)$").find(trimmed)
            if (ordMatch != null) {
                if (inList) { sb.append("</ul>"); inList = false }
                if (!inOrdered) { sb.append("<ol>"); inOrdered = true }
                sb.append("<li>${formatInline(ordMatch.groupValues[1])}</li>")
                i++
                continue
            }

            if (inList) { sb.append("</ul>"); inList = false }
            if (inOrdered) { sb.append("</ol>"); inOrdered = false }
            sb.append("<p>${formatInline(trimmed)}</p>")
            i++
        }

        if (inCodeBlock) sb.append("</code></pre>")
        if (inList) sb.append("</ul>")
        if (inOrdered) sb.append("</ol>")

        val bg = if (darkMode) "#121316" else "#F8F7F4"
        val fg = if (darkMode) "#E7E9EC" else "#1A1C1E"
        val muted = if (darkMode) "#9AA0A6" else "#5A5F66"
        val border = if (darkMode) "#2C3039" else "#DCD8CE"
        val codeBg = if (darkMode) "#1C1F26" else "#EFECE6"
        val link = if (darkMode) "#8AB4F8" else "#2D5DA1"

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
                padding: 18px 18px 56px;
                background: $bg;
                color: $fg;
                font-family: -apple-system, Roboto, sans-serif;
                font-size: 14.5px;
                line-height: 1.6;
              }
              .wrap { max-width: 760px; margin: 0 auto; }
              h1 { font-size: 1.6em; font-weight: 600; border-bottom: 1px solid $border; padding-bottom: 6px; margin: 0.4em 0 0.6em; }
              h2 { font-size: 1.32em; font-weight: 600; margin: 1em 0 0.45em; }
              h3 { font-size: 1.12em; font-weight: 600; margin: 0.9em 0 0.4em; }
              p { margin: 0 0 0.7em; }
              ul, ol { margin: 0.3em 0 0.8em 1.25em; padding: 0; }
              li { margin-bottom: 0.25em; }
              a { color: $link; text-decoration: none; }
              code { font-family: ui-monospace, monospace; background: $codeBg; padding: 2px 5px; border-radius: 4px; font-size: 0.88em; }
              pre { background: $codeBg; border: 1px solid $border; border-radius: 8px; padding: 12px; overflow-x: auto; }
              pre code { background: none; padding: 0; }
              blockquote { margin: 0.7em 0; padding: 4px 12px; border-left: 3px solid $border; color: $muted; }
              hr { border: none; border-top: 1px solid $border; margin: 18px 0; }
              .tbl-wrap { overflow-x: auto; margin: 10px 0; }
              table { width: 100%; border-collapse: collapse; font-size: 0.9em; }
              th, td { border: 1px solid $border; padding: 6px 8px; text-align: left; }
              th { background: $codeBg; font-weight: 600; }
            </style>
            </head>
            <body><div class="wrap">$sb</div></body>
            </html>
        """.trimIndent()
    }

    private fun splitTableRow(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

    private fun formatInline(raw: String): String {
        var s = DocxHtmlParser.escapeHtml(raw)
        s = s.replace(Regex("`([^`]+)`"), "<code>$1</code>")
        s = s.replace(Regex("\\*\\*([^*]+)\\*\\*"), "<strong>$1</strong>")
        s = s.replace(Regex("__([^_]+)__"), "<strong>$1</strong>")
        s = s.replace(Regex("\\*([^*]+)\\*"), "<em>$1</em>")
        s = s.replace(Regex("~~([^~]+)~~"), "<s>$1</s>")
        s = s.replace(Regex("\\[([^\\]]+)]\\(([^)]+)\\)"), "<a href=\"$2\">$1</a>")
        return s
    }
}
