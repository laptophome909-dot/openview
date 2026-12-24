package com.openview.app.ui.viewers

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openview.app.data.parser.MarkdownHtmlParser
import com.openview.app.data.parser.TextEncodingHelper
import com.openview.app.ui.components.InDocumentSearchBar
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.components.OfflineHtmlWebView
import com.openview.app.ui.theme.GoogleSansFamily
import com.openview.app.ui.theme.LocalIsDarkTheme
import com.openview.app.ui.theme.TabularMetaStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun TextAndMarkdownViewer(
    file: File,
    isMarkdown: Boolean,
    searchActive: Boolean,
    onCloseSearch: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    var rawText by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var previewMarkdown by remember(file.absolutePath) { mutableStateOf(isMarkdown) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var wrapLines by remember { mutableStateOf(true) }
    var fontSizeSp by remember { mutableIntStateOf(13) }
    var query by remember { mutableStateOf("") }
    var matchIdx by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webMatchLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        rawText = withContext(Dispatchers.IO) {
            runCatching { TextEncodingHelper.readTextAutoDetect(file) }
                .getOrDefault("Не удалось прочитать текстовый файл.")
        }
    }

    val text = rawText
    if (text == null) {
        LoadingStateView("Чтение файла")
        return
    }

    val lines = remember(text) { text.replace("\r\n", "\n").split("\n") }
    val lineMatches = remember(lines, query) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) emptyList()
        else lines.mapIndexedNotNull { idx, l -> if (l.lowercase().contains(needle)) idx else null }
    }

    LaunchedEffect(query, searchActive, previewMarkdown, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.setFindListener { activeOrdinal, numberOfMatches, _ ->
            webMatchLabel = if (query.isBlank()) null
            else if (numberOfMatches == 0) "0"
            else "${activeOrdinal + 1} / $numberOfMatches"
        }
        if (previewMarkdown && searchActive && query.isNotBlank()) wv.findAllAsync(query)
        else {
            wv.clearMatches()
            webMatchLabel = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Minimal mode bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isMarkdown) {
                        FilterChip(
                            selected = previewMarkdown,
                            onClick = { previewMarkdown = true },
                            label = { Text("Просмотр", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = !previewMarkdown,
                            onClick = { previewMarkdown = false },
                            label = { Text("Исходник", style = MaterialTheme.typography.labelSmall) }
                        )
                    } else {
                        FilterChip(
                            selected = showLineNumbers,
                            onClick = { showLineNumbers = !showLineNumbers },
                            label = { Text("Номера", style = MaterialTheme.typography.labelSmall) }
                        )
                        FilterChip(
                            selected = wrapLines,
                            onClick = { wrapLines = !wrapLines },
                            label = { Text("Перенос", style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (!previewMarkdown) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { fontSizeSp = (fontSizeSp - 1).coerceAtLeast(10) }) {
                            Text("A-")
                        }
                        TextButton(onClick = { fontSizeSp = (fontSizeSp + 1).coerceAtMost(20) }) {
                            Text("A+")
                        }
                    }
                } else {
                    Text(
                        text = "${lines.size} стр.",
                        style = TabularMetaStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        if (searchActive) {
            val label = if (previewMarkdown) {
                webMatchLabel
            } else {
                if (query.isBlank()) null else if (lineMatches.isEmpty()) "0" else "${matchIdx + 1} / ${lineMatches.size}"
            }
            InDocumentSearchBar(
                query = query,
                onQueryChange = {
                    query = it
                    matchIdx = 0
                },
                matchLabel = label,
                onNext = {
                    if (previewMarkdown) webViewRef?.findNext(true)
                    else if (lineMatches.isNotEmpty()) matchIdx = (matchIdx + 1) % lineMatches.size
                },
                onPrev = {
                    if (previewMarkdown) webViewRef?.findNext(false)
                    else if (lineMatches.isNotEmpty()) matchIdx = if (matchIdx - 1 < 0) lineMatches.size - 1 else matchIdx - 1
                },
                onClose = {
                    query = ""
                    webViewRef?.clearMatches()
                    onCloseSearch()
                }
            )
        }

        if (previewMarkdown) {
            val mdHtml = remember(text, isDark) { MarkdownHtmlParser.toHtml(text, isDark) }
            OfflineHtmlWebView(
                html = mdHtml,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onWebViewReady = { webViewRef = it }
            )
        } else {
            val activeLine = lineMatches.getOrNull(matchIdx.coerceIn(0, (lineMatches.size - 1).coerceAtLeast(0)))
            val scrollModifier = if (wrapLines) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().horizontalScroll(rememberScrollState())

            LazyColumn(
                modifier = scrollModifier
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .padding(vertical = 8.dp)
            ) {
                itemsIndexed(lines) { idx, line ->
                    val isMatched = activeLine == idx
                    val isAnyMatch = query.isNotBlank() && line.contains(query.trim(), ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                when {
                                    isMatched -> MaterialTheme.colorScheme.tertiaryContainer
                                    isAnyMatch -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                    else -> androidx.compose.ui.graphics.Color.Transparent
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 1.dp)
                    ) {
                        if (showLineNumbers) {
                            Text(
                                text = "${idx + 1}",
                                style = TabularMetaStyle.copy(fontSize = (fontSizeSp - 2).coerceAtLeast(9).sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(36.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Text(
                            text = line.ifEmpty { " " },
                            fontFamily = GoogleSansFamily,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.48f).sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            softWrap = wrapLines
                        )
                    }
                }
            }
        }
    }
}
