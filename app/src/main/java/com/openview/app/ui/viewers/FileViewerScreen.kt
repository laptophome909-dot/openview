package com.openview.app.ui.viewers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openview.app.data.model.FileCategory
import com.openview.app.data.model.FileItem
import com.openview.app.data.repo.Formatters
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.theme.TabularMetaStyle
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileViewerScreen(
    item: FileItem,
    isFavorite: Boolean,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onOpenNestedFile: (FileItem) -> Unit
) {
    val file = remember(item.path) { File(item.path) }
    var searchActive by remember(item.path) { mutableStateOf(false) }

    val supportsTextSearch = item.category in setOf(
        FileCategory.WORD,
        FileCategory.SHEET,
        FileCategory.SLIDES,
        FileCategory.BOOK,
        FileCategory.TEXT
    )

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Назад"
                        )
                    }
                },
                title = {
                    androidx.compose.foundation.layout.Column {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                if (item.extension.isNotEmpty()) append(item.extension.uppercase()).append(" · ")
                                append(Formatters.formatSize(item.sizeBytes))
                            },
                            style = TabularMetaStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (supportsTextSearch) {
                        IconButton(onClick = { searchActive = !searchActive }) {
                            Icon(Icons.Outlined.Search, contentDescription = "Поиск по тексту")
                        }
                    }
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                            contentDescription = if (isFavorite) "Убрать из избранного" else "В избранное",
                            tint = if (isFavorite) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Outlined.Share, contentDescription = "Поделиться")
                    }
                    IconButton(onClick = onOpenExternal) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Открыть во внешнем приложении")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxSize()) {
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                if (!file.exists()) {
                    ErrorStateView(
                        title = "Файл не найден",
                        message = "Возможно, он был перемещён или удалён",
                        primaryLabel = "Назад",
                        onPrimary = onBack
                    )
                } else {
                    when {
                        item.isComic -> ComicViewer(file = file, onOpenExternal = onOpenExternal)
                        item.isDatabase -> SqliteViewer(file = file)
                        item.isApk -> ApkInspectorViewer(file = file, onOpenExternal = onOpenExternal)
                        item.isFont -> FontPreviewViewer(file = file)
                        item.isVcf -> VcfViewer(file = file)
                        item.isIcs -> IcsViewer(file = file)
                        item.category == FileCategory.PDF -> PdfViewer(file = file, onOpenExternal = onOpenExternal)
                        item.category == FileCategory.WORD -> DocxViewer(
                            file = file,
                            searchActive = searchActive,
                            onCloseSearch = { searchActive = false },
                            onOpenExternal = onOpenExternal
                        )
                        item.category == FileCategory.SHEET -> SpreadsheetViewer(
                            file = file,
                            searchActive = searchActive,
                            onCloseSearch = { searchActive = false },
                            onOpenExternal = onOpenExternal
                        )
                        item.category == FileCategory.SLIDES -> PptxViewer(
                            file = file,
                            searchActive = searchActive,
                            onCloseSearch = { searchActive = false },
                            onOpenExternal = onOpenExternal
                        )
                        item.category == FileCategory.ARCHIVE -> ArchiveViewer(
                            file = file,
                            onOpenExtractedFile = onOpenNestedFile,
                            onOpenExternal = onOpenExternal
                        )
                        item.category == FileCategory.BOOK -> BookViewer(
                            file = file,
                            searchActive = searchActive,
                            onCloseSearch = { searchActive = false },
                            onOpenExternal = onOpenExternal
                        )
                        item.category == FileCategory.TEXT -> TextAndMarkdownViewer(
                            file = file,
                            isMarkdown = item.isMarkdown,
                            searchActive = searchActive,
                            onCloseSearch = { searchActive = false }
                        )
                        item.category == FileCategory.IMAGE -> ImageViewer(file = file)
                        item.category == FileCategory.MEDIA -> MediaPlayerViewer(file = file, isVideo = item.isVideo)
                        else -> ErrorStateView(
                            title = "Формат не поддерживается",
                            message = "Откройте файл в другом установленном приложении",
                            onPrimary = onOpenExternal
                        )
                    }
                }
            }
        }
    }
}
