package com.openview.app.ui.viewers

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openview.app.data.repo.AppPrefsStore
import com.openview.app.data.parser.BookParser
import com.openview.app.data.parser.ParsedBook
import com.openview.app.data.parser.ReaderPalette
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.InDocumentSearchBar
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.components.OfflineHtmlWebView
import com.openview.app.ui.theme.LocalIsDarkTheme
import com.openview.app.ui.theme.TabularMetaStyle
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookViewer(
    file: File,
    searchActive: Boolean,
    onCloseSearch: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefsStore(context) }
    var book by remember(file.absolutePath) { mutableStateOf<ParsedBook?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var chapterIndex by remember(file.absolutePath) { mutableIntStateOf(prefs.getReadingPosition(file.absolutePath)) }
    var fontSizePx by remember { mutableIntStateOf(17) }
    var serif by remember { mutableStateOf(true) }
    var palette by remember(isDark) {
        mutableStateOf(if (isDark) ReaderPalette.GRAPHITE else ReaderPalette.PAPER)
    }
    var showToc by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var query by remember { mutableStateOf("") }
    var matchLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        book = null
        errorMsg = null
        BookParser.parse(file)
            .onSuccess { book = it }
            .onFailure { errorMsg = it.message ?: "Не удалось открыть книгу" }
    }

    LaunchedEffect(query, searchActive, webViewRef, chapterIndex) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.setFindListener { activeOrdinal, numberOfMatches, _ ->
            matchLabel = if (query.isBlank()) null
            else if (numberOfMatches == 0) "0"
            else "${activeOrdinal + 1} / $numberOfMatches"
        }
        if (searchActive && query.isNotBlank()) wv.findAllAsync(query)
        else {
            wv.clearMatches()
            matchLabel = null
        }
    }

    when {
        errorMsg != null -> ErrorStateView(
            title = "Не удалось открыть книгу",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        book == null -> LoadingStateView("Загрузка книги")
        else -> {
            val parsed = book!!
            val safeChapterIdx = chapterIndex.coerceIn(0, (parsed.chapters.size - 1).coerceAtLeast(0))
            LaunchedEffect(safeChapterIdx) {
                prefs.setReadingPosition(file.absolutePath, safeChapterIdx)
            }
            val chapter = parsed.chapters.getOrElse(safeChapterIdx) { parsed.chapters.first() }
            val html = remember(chapter, fontSizePx, serif, palette) {
                BookParser.wrapReaderHtml(
                    title = chapter.title,
                    bodyHtml = chapter.htmlBody,
                    fontSizePx = fontSizePx,
                    serif = serif,
                    palette = palette
                )
            }

            if (showToc) {
                ModalBottomSheet(onDismissRequest = { showToc = false }) {
                    Column(modifier = Modifier.padding(bottom = 24.dp)) {
                        Text(
                            text = parsed.title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                        Text(
                            text = parsed.author,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ReaderPalette.entries.forEach { p ->
                                FilterChip(
                                    selected = palette == p,
                                    onClick = { palette = p },
                                    label = { Text(p.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = serif,
                                    onClick = { serif = true },
                                    label = { Text("С засечками") }
                                )
                                FilterChip(
                                    selected = !serif,
                                    onClick = { serif = false },
                                    label = { Text("Без засечек") }
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { fontSizePx = (fontSizePx - 1).coerceAtLeast(13) }) {
                                    Text("A-")
                                }
                                Text("$fontSizePx", style = TabularMetaStyle)
                                TextButton(onClick = { fontSizePx = (fontSizePx + 1).coerceAtMost(26) }) {
                                    Text("A+")
                                }
                            }
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        LazyColumn(modifier = Modifier.height(280.dp)) {
                            itemsIndexed(parsed.chapters) { idx, ch ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            chapterIndex = idx
                                            showToc = false
                                        }
                                        .background(
                                            if (idx == chapterIndex) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                            else androidx.compose.ui.graphics.Color.Transparent
                                        )
                                        .padding(horizontal = 20.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${idx + 1}.",
                                        style = TabularMetaStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.width(28.dp)
                                    )
                                    Text(
                                        text = ch.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                if (searchActive) {
                    InDocumentSearchBar(
                        query = query,
                        onQueryChange = { query = it },
                        matchLabel = matchLabel,
                        onNext = { webViewRef?.findNext(true) },
                        onPrev = { webViewRef?.findNext(false) },
                        onClose = {
                            query = ""
                            webViewRef?.clearMatches()
                            onCloseSearch()
                        }
                    )
                }

                OfflineHtmlWebView(
                    html = html,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onWebViewReady = { webViewRef = it }
                )

                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { showToc = true }) {
                        Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, contentDescription = "Оглавление и настройки")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = chapterIndex > 0,
                            onClick = { chapterIndex-- }
                        ) {
                            Icon(Icons.Outlined.ChevronLeft, contentDescription = "Предыдущая глава")
                        }
                        Text(
                            text = "${chapterIndex + 1} / ${parsed.chapters.size}",
                            style = TabularMetaStyle,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        IconButton(
                            enabled = chapterIndex < parsed.chapters.lastIndex,
                            onClick = { chapterIndex++ }
                        ) {
                            Icon(Icons.Outlined.ChevronRight, contentDescription = "Следующая глава")
                        }
                    }
                }
            }
        }
    }
}
