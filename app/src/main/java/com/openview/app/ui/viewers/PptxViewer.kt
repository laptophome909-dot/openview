package com.openview.app.ui.viewers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.openview.app.data.parser.ExtraDocumentParsers
import com.openview.app.data.parser.PptxHtmlParser
import com.openview.app.data.parser.PresentationDeck
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.InDocumentSearchBar
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.components.OfflineHtmlWebView
import com.openview.app.ui.theme.LocalIsDarkTheme
import com.openview.app.ui.theme.TabularMetaStyle
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun PptxViewer(
    file: File,
    searchActive: Boolean,
    onCloseSearch: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    var deck by remember(file.absolutePath, isDark) { mutableStateOf<PresentationDeck?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var matchIdx by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(file.absolutePath, isDark) {
        deck = null
        errorMsg = null
        val result = if (file.extension.lowercase() == "odp") {
            ExtraDocumentParsers.parseOdp(file, isDark)
        } else {
            PptxHtmlParser.parse(file, isDark)
        }
        result
            .onSuccess { deck = it }
            .onFailure { errorMsg = it.message ?: "Не удалось открыть презентацию" }
    }

    when {
        errorMsg != null -> ErrorStateView(
            title = "Не удалось открыть презентацию",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        deck == null -> LoadingStateView("Рендеринг слайдов")
        else -> {
            val presentation = deck!!
            val pagerState = rememberPagerState(pageCount = { presentation.slides.size })
            val matches = remember(presentation, query) {
                val needle = query.trim().lowercase()
                if (needle.isEmpty()) emptyList()
                else presentation.slides.mapIndexedNotNull { idx, s ->
                    if (s.plainText.lowercase().contains(needle) || s.notes.lowercase().contains(needle)) idx else null
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                if (searchActive) {
                    val label = if (query.isBlank()) null else if (matches.isEmpty()) "0" else "${matchIdx + 1} / ${matches.size}"
                    InDocumentSearchBar(
                        query = query,
                        onQueryChange = {
                            query = it
                            matchIdx = 0
                            if (matches.isNotEmpty()) {
                                scope.launch { pagerState.animateScrollToPage(matches.first()) }
                            }
                        },
                        matchLabel = label,
                        onNext = {
                            if (matches.isNotEmpty()) {
                                matchIdx = (matchIdx + 1) % matches.size
                                scope.launch { pagerState.animateScrollToPage(matches[matchIdx]) }
                            }
                        },
                        onPrev = {
                            if (matches.isNotEmpty()) {
                                matchIdx = if (matchIdx - 1 < 0) matches.size - 1 else matchIdx - 1
                                scope.launch { pagerState.animateScrollToPage(matches[matchIdx]) }
                            }
                        },
                        onClose = {
                            query = ""
                            onCloseSearch()
                        }
                    )
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(16.dp)
                ) { pageIdx ->
                    val slide = presentation.slides[pageIdx]
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(presentation.aspectRatio)
                                .clip(RoundedCornerShape(8.dp))
                        ) {
                            OfflineHtmlWebView(
                                html = slide.html,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        if (slide.notes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "Заметки докладчика",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = slide.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                if (presentation.slides.size > 1) {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(presentation.slides) { idx, _ ->
                            val isSelected = idx == pagerState.currentPage
                            Box(
                                modifier = Modifier
                                    .width(44.dp)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLowest
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 0.5.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .clickable { scope.launch { pagerState.animateScrollToPage(idx) } },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${idx + 1}",
                                    style = TabularMetaStyle,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        enabled = pagerState.currentPage > 0,
                        onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } }
                    ) {
                        Icon(Icons.Outlined.ChevronLeft, contentDescription = "Предыдущий слайд")
                    }
                    Text(
                        text = "${pagerState.currentPage + 1} / ${presentation.slides.size}",
                        style = TabularMetaStyle,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        enabled = pagerState.currentPage < presentation.slides.lastIndex,
                        onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } }
                    ) {
                        Icon(Icons.Outlined.ChevronRight, contentDescription = "Следующий слайд")
                    }
                }
            }
        }
    }
}
