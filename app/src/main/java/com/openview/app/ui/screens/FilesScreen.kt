package com.openview.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openview.app.R
import com.openview.app.data.model.FileItem
import com.openview.app.data.model.SortOrder
import com.openview.app.ui.components.EmptyStateView
import com.openview.app.ui.components.FileListRow
import com.openview.app.ui.components.LoadingStateView
import java.io.File

@Composable
fun FilesScreen(
    state: MainUiState,
    rootPath: String,
    onRequestAllFilesAccess: () -> Unit,
    onPickSystemFile: () -> Unit,
    onNavigateToDir: (File) -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onCreateFolderClick: () -> Unit,
    onOpenFile: (FileItem) -> Unit,
    onFileMore: (FileItem) -> Unit
) {
    if (!state.hasAllFilesAccess) {
        EmptyStateView(
            icon = Icons.Outlined.LockOpen,
            title = stringResource(R.string.files_no_access_title),
            subtitle = stringResource(R.string.files_no_access_subtitle),
            actionLabel = stringResource(R.string.action_allow_access),
            onAction = onRequestAllFilesAccess
        )
        return
    }

    var showSortMenu by remember { mutableStateOf(false) }

    // Breadcrumb segments
    val rootLabel = stringResource(R.string.storage_root_label)
    val relative = state.currentDirPath.removePrefix(rootPath).trimStart('/')
    val segments = remember(state.currentDirPath, rootPath, rootLabel) {
        val list = mutableListOf(rootLabel to File(rootPath))
        if (relative.isNotEmpty()) {
            var acc = File(rootPath)
            relative.split('/').filter { it.isNotBlank() }.forEach { seg ->
                acc = File(acc, seg)
                list.add(seg to acc)
            }
        }
        list
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Path & actions bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                segments.forEachIndexed { idx, (label, dir) ->
                    val isLast = idx == segments.lastIndex
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isLast) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clickable(enabled = !isLast) { onNavigateToDir(dir) }
                            .padding(vertical = 8.dp, horizontal = 2.dp)
                    )
                    if (!isLast) {
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            IconButton(onClick = onCreateFolderClick) {
                Icon(
                    imageVector = Icons.Outlined.CreateNewFolder,
                    contentDescription = stringResource(R.string.action_new_folder),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(onClick = { showSortMenu = true }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Sort,
                    contentDescription = stringResource(R.string.action_sort),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    SortOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(order.labelRes),
                                    color = if (state.sortOrder == order) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = {
                                showSortMenu = false
                                onSortChange(order)
                            }
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

        when {
            state.isDirLoading -> LoadingStateView(stringResource(R.string.files_loading))
            state.directoryFiles.isEmpty() -> EmptyStateView(
                icon = Icons.Outlined.FolderOpen,
                title = stringResource(R.string.files_empty_title),
                subtitle = stringResource(R.string.files_empty_subtitle),
                actionLabel = stringResource(R.string.action_open_file),
                onAction = onPickSystemFile
            )
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.directoryFiles, key = { it.path }) { item ->
                    FileListRow(
                        item = item,
                        isFavorite = item.path in state.favorites,
                        onClick = { onOpenFile(item) },
                        onMoreClick = { onFileMore(item) }
                    )
                }
            }
        }
    }
}
