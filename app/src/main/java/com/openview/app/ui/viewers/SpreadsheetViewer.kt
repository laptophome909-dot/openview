package com.openview.app.ui.viewers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openview.app.data.parser.ExtraDocumentParsers
import com.openview.app.data.parser.SpreadsheetCell
import com.openview.app.data.parser.SpreadsheetParser
import com.openview.app.data.parser.SpreadsheetWorkbook
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.InDocumentSearchBar
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.theme.TabularCellStyle
import com.openview.app.ui.theme.TabularMetaStyle
import java.io.File

@Composable
fun SpreadsheetViewer(
    file: File,
    searchActive: Boolean,
    onCloseSearch: () -> Unit,
    onOpenExternal: () -> Unit
) {
    var workbook by remember(file.absolutePath) { mutableStateOf<SpreadsheetWorkbook?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var selectedSheetIdx by remember(file.absolutePath) { mutableIntStateOf(0) }
    var selectedCoord by remember(file.absolutePath) { mutableStateOf<Pair<Int, Int>?>(null) }
    var query by remember { mutableStateOf("") }
    var matchIdx by remember { mutableIntStateOf(0) }

    LaunchedEffect(file.absolutePath) {
        workbook = null
        errorMsg = null
        val result = if (file.extension.lowercase() == "ods") {
            ExtraDocumentParsers.parseOds(file)
        } else {
            SpreadsheetParser.parse(file)
        }
        result
            .onSuccess { workbook = it }
            .onFailure { errorMsg = it.message ?: "Не удалось открыть таблицу" }
    }

    when {
        errorMsg != null -> ErrorStateView(
            title = "Не удалось открыть таблицу",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        workbook == null -> LoadingStateView("Чтение ячеек таблицы")
        else -> {
            val wb = workbook!!
            val sheet = wb.sheets.getOrElse(selectedSheetIdx) { wb.sheets.first() }
            val cols = sheet.maxColumns.coerceAtLeast(1)
            val horizontalScroll = rememberScrollState()
            val rowNumWidth = 44.dp
            val colWidths = remember(sheet) {
                List(cols) { c ->
                    val maxLen = sheet.rows.take(120).maxOfOrNull { row ->
                        row.getOrNull(c)?.value?.length ?: 0
                    } ?: 4
                    val dpVal = (maxLen * 8 + 28).coerceIn(88, 260)
                    dpVal.dp
                }
            }

            val matches = remember(sheet, query) {
                val needle = query.trim().lowercase()
                if (needle.isEmpty()) emptyList()
                else buildList {
                    sheet.rows.forEachIndexed { r, row ->
                        row.forEachIndexed { c, cell ->
                            if (cell.value.lowercase().contains(needle)) add(r to c)
                        }
                    }
                }
            }

            val activeMatch = matches.getOrNull(matchIdx.coerceIn(0, (matches.size - 1).coerceAtLeast(0)))
            val matchLabel = if (query.isBlank()) null else if (matches.isEmpty()) "0" else "${matchIdx + 1} / ${matches.size}"

            Column(modifier = Modifier.fillMaxSize()) {
                if (searchActive) {
                    InDocumentSearchBar(
                        query = query,
                        onQueryChange = {
                            query = it
                            matchIdx = 0
                        },
                        matchLabel = matchLabel,
                        onNext = {
                            if (matches.isNotEmpty()) {
                                matchIdx = (matchIdx + 1) % matches.size
                                selectedCoord = matches[matchIdx]
                            }
                        },
                        onPrev = {
                            if (matches.isNotEmpty()) {
                                matchIdx = if (matchIdx - 1 < 0) matches.size - 1 else matchIdx - 1
                                selectedCoord = matches[matchIdx]
                            }
                        },
                        onClose = {
                            query = ""
                            matchIdx = 0
                            onCloseSearch()
                        }
                    )
                }

                // Formula / selected cell bar
                val coord = selectedCoord
                if (coord != null) {
                    val cell = sheet.rows.getOrNull(coord.first)?.getOrNull(coord.second)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${SpreadsheetParser.columnLabel(coord.second)}${coord.first + 1}",
                                style = TabularMetaStyle.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = cell?.formula?.let { "$it  →  ${cell.value}" } ?: cell?.value.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }

                // Data grid
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .horizontalScroll(horizontalScroll)
                ) {
                    // Column headers
                    Row(
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(rowNumWidth)
                                .height(32.dp)
                                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                        )
                        for (c in 0 until cols) {
                            Box(
                                modifier = Modifier
                                    .width(colWidths[c])
                                    .height(32.dp)
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = SpreadsheetParser.columnLabel(c),
                                    style = TabularMetaStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Rows
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(sheet.rows, key = { r, _ -> r }) { r, row ->
                            Row(
                                modifier = Modifier.background(
                                    if (r == 0) MaterialTheme.colorScheme.surfaceContainerLow
                                    else MaterialTheme.colorScheme.surfaceContainerLowest
                                )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(rowNumWidth)
                                        .height(36.dp)
                                        .background(MaterialTheme.colorScheme.surfaceContainer)
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${r + 1}",
                                        style = TabularMetaStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                for (c in 0 until cols) {
                                    val cell = row.getOrNull(c) ?: SpreadsheetCell("")
                                    val isSelected = selectedCoord == (r to c)
                                    val isMatched = activeMatch == (r to c)
                                    val bg = when {
                                        isMatched -> MaterialTheme.colorScheme.tertiaryContainer
                                        isSelected -> MaterialTheme.colorScheme.primaryContainer
                                        else -> androidx.compose.ui.graphics.Color.Transparent
                                    }
                                    Box(
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .height(36.dp)
                                            .background(bg)
                                            .border(
                                                width = if (isSelected) 1.5.dp else 0.5.dp,
                                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.outlineVariant
                                            )
                                            .clickable { selectedCoord = r to c }
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = if (cell.isNumeric) Alignment.CenterEnd else Alignment.CenterStart
                                    ) {
                                        Text(
                                            text = cell.value,
                                            style = TabularCellStyle.copy(
                                                fontWeight = if (r == 0) FontWeight.Medium else FontWeight.Normal
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = if (cell.isNumeric) TextAlign.End else TextAlign.Start,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Sheet switcher tabs
                if (wb.sheets.size > 1) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    ScrollableTabRow(
                        selectedTabIndex = selectedSheetIdx,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        edgePadding = 8.dp,
                        divider = {}
                    ) {
                        wb.sheets.forEachIndexed { idx, s ->
                            Tab(
                                selected = idx == selectedSheetIdx,
                                onClick = {
                                    selectedSheetIdx = idx
                                    selectedCoord = null
                                },
                                text = {
                                    Text(
                                        text = s.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = sheet.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${sheet.rows.size} стр. · $cols стлб.",
                                style = TabularMetaStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
