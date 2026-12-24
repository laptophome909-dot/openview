package com.openview.app.ui.viewers

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openview.app.data.model.FileItem
import com.openview.app.data.parser.ArchiveEntryItem
import com.openview.app.data.parser.ArchiveListing
import com.openview.app.data.parser.ArchiveParser
import com.openview.app.data.parser.ArchivePasswordRequiredException
import com.openview.app.data.repo.Formatters
import com.openview.app.ui.components.EmptyStateView
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.theme.TabularMetaStyle
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun ArchiveViewer(
    file: File,
    onOpenExtractedFile: (FileItem) -> Unit,
    onOpenExternal: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var listing by remember(file.absolutePath) { mutableStateOf<ArchiveListing?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var password by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var pendingExtract by remember { mutableStateOf(false) }
    var pendingEntry by remember { mutableStateOf<ArchiveEntryItem?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var filterQuery by remember { mutableStateOf("") }

    fun loadListing(pwd: String? = null) {
        scope.launch {
            errorMsg = null
            ArchiveParser.listEntries(file, pwd)
                .onSuccess { listing = it }
                .onFailure { err ->
                    if (err is ArchivePasswordRequiredException) {
                        showPasswordDialog = true
                    } else {
                        errorMsg = err.message ?: "Не удалось прочитать архив"
                    }
                }
        }
    }

    fun startExtractAll(pwd: String?) {
        val parent = file.parentFile ?: File(context.cacheDir, "extracted")
        val targetDir = File(parent, file.nameWithoutExtension)
        extracting = true
        progressDone = 0
        progressTotal = 0
        scope.launch {
            ArchiveParser.extractAll(file, targetDir, pwd) { done, total ->
                progressDone = done
                progressTotal = total
            }.onSuccess { count ->
                extracting = false
                Toast.makeText(
                    context,
                    "Распаковано $count файлов в «${targetDir.name}»",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                extracting = false
                if (err is ArchivePasswordRequiredException) {
                    pendingExtract = true
                    showPasswordDialog = true
                } else {
                    Toast.makeText(
                        context,
                        err.message ?: "Ошибка распаковки",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun openEntry(entry: ArchiveEntryItem, pwd: String?) {
        if (entry.isDirectory) return
        scope.launch {
            ArchiveParser.extractSingleEntry(file, entry.fullPath, context.cacheDir, pwd)
                .onSuccess { extracted ->
                    onOpenExtractedFile(
                        FileItem(
                            path = extracted.absolutePath,
                            name = extracted.name,
                            isDirectory = false,
                            sizeBytes = extracted.length(),
                            lastModified = extracted.lastModified()
                        )
                    )
                }.onFailure { err ->
                    if (err is ArchivePasswordRequiredException) {
                        pendingEntry = entry
                        showPasswordDialog = true
                    } else {
                        Toast.makeText(
                            context,
                            err.message ?: "Не удалось извлечь файл",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
        }
    }

    LaunchedEffect(file.absolutePath) {
        loadListing()
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("Пароль архива") },
            text = {
                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = { Text("Введите пароль") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pwd = passwordInput
                        password = pwd
                        showPasswordDialog = false
                        when {
                            pendingExtract -> {
                                pendingExtract = false
                                startExtractAll(pwd)
                            }
                            pendingEntry != null -> {
                                val target = pendingEntry!!
                                pendingEntry = null
                                openEntry(target, pwd)
                            }
                            else -> loadListing(pwd)
                        }
                    }
                ) { Text("Готово") }
            },
            dismissButton = {
                TextButton(onClick = { showPasswordDialog = false }) { Text("Отмена") }
            }
        )
    }

    when {
        errorMsg != null -> ErrorStateView(
            title = "Ошибка открытия архива",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        listing == null -> LoadingStateView("Чтение содержимого архива")
        else -> {
            val archive = listing!!
            val fileCount = archive.entries.count { !it.isDirectory }
            val shown = remember(archive, filterQuery) {
                if (filterQuery.isBlank()) archive.entries
                else archive.entries.filter { it.fullPath.contains(filterQuery.trim(), ignoreCase = true) }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                // Summary strip
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${archive.formatLabel} · ${pluralFilesRu(fileCount)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (archive.isEncrypted) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            Icons.Outlined.Lock,
                                            contentDescription = "Зашифрован",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                val sizeInfo = if (archive.totalUncompressed > 0) {
                                    "${Formatters.formatSize(file.length())} → ${Formatters.formatSize(archive.totalUncompressed)}"
                                } else {
                                    Formatters.formatSize(file.length())
                                }
                                Text(
                                    text = sizeInfo,
                                    style = TabularMetaStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Button(
                                enabled = !extracting,
                                onClick = { startExtractAll(password) },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Unarchive,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Распаковать")
                            }
                        }

                        if (extracting) {
                            Spacer(modifier = Modifier.height(12.dp))
                            if (progressTotal > 0) {
                                LinearProgressIndicator(
                                    progress = { progressDone.toFloat() / progressTotal.toFloat() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Извлечение $progressDone / ${if (progressTotal > 0) progressTotal else "…"}",
                                style = TabularMetaStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                if (shown.isEmpty()) {
                    EmptyStateView(
                        icon = Icons.Outlined.Folder,
                        title = "Архив пуст",
                        subtitle = "Внутри нет файлов для отображения"
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(shown, key = { it.fullPath }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !entry.isDirectory) { openEntry(entry, password) }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                                        contentDescription = null,
                                        tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name.ifBlank { entry.fullPath },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (entry.fullPath.contains('/')) {
                                        Text(
                                            text = entry.fullPath.substringBeforeLast('/'),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (!entry.isDirectory) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = Formatters.formatSize(entry.uncompressedSize),
                                        style = TabularMetaStyle,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun pluralFilesRu(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "файлов"
        mod10 == 1 -> "файл"
        mod10 in 2..4 -> "файла"
        else -> "файлов"
    }
    return "$count $word"
}
