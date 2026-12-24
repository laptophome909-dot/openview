package com.openview.app.ui.viewers

import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.openview.app.data.parser.DocxHtmlParser
import com.openview.app.data.parser.ExtraDocumentParsers
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.InDocumentSearchBar
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.components.OfflineHtmlWebView
import com.openview.app.ui.theme.LocalIsDarkTheme
import java.io.File

@Composable
fun DocxViewer(
    file: File,
    searchActive: Boolean,
    onCloseSearch: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    var html by remember(file.absolutePath, isDark) { mutableStateOf<String?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var query by remember { mutableStateOf("") }
    var matchLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath, isDark) {
        html = null
        errorMsg = null
        val result = when (file.extension.lowercase()) {
            "odt" -> ExtraDocumentParsers.parseOdtToHtml(file, isDark)
            "rtf" -> ExtraDocumentParsers.extractRtfText(file).map { txt ->
                val bg = if (isDark) "#121316" else "#EFECE6"
                val sheet = if (isDark) "#1C1F24" else "#FFFFFF"
                val fg = if (isDark) "#E7E9EC" else "#1A1C1E"
                "<!doctype html><html><head><meta charset='utf-8'/><meta name='viewport' content='width=device-width,initial-scale=1.0'/>" +
                    "<style>body{margin:0;padding:12px;background:$bg;color:$fg;font-family:-apple-system,Roboto,sans-serif;font-size:14.5px;line-height:1.55;}" +
                    ".sheet{max-width:820px;margin:0 auto;background:$sheet;border-radius:6px;padding:20px 18px;white-space:pre-wrap;}</style>" +
                    "</head><body><div class='sheet'>${DocxHtmlParser.escapeHtml(txt)}</div></body></html>"
            }
            else -> DocxHtmlParser.parseToHtml(file, isDark)
        }
        result
            .onSuccess { html = it }
            .onFailure { errorMsg = it.message ?: "Не удалось прочитать документ" }
    }

    LaunchedEffect(query, searchActive, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        wv.setFindListener { activeOrdinal, numberOfMatches, _ ->
            matchLabel = if (query.isBlank()) null
            else if (numberOfMatches == 0) "0"
            else "${activeOrdinal + 1} / $numberOfMatches"
        }
        if (searchActive && query.isNotBlank()) {
            wv.findAllAsync(query)
        } else {
            wv.clearMatches()
            matchLabel = null
        }
    }

    when {
        errorMsg != null -> ErrorStateView(
            title = "Не удалось открыть документ",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        html == null -> LoadingStateView("Форматирование документа")
        else -> Column(modifier = Modifier.fillMaxSize()) {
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
                html = html!!,
                modifier = Modifier.fillMaxSize(),
                onWebViewReady = { webViewRef = it }
            )
        }
    }
}
