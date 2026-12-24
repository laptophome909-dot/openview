package com.openview.app.data.repo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.openview.app.data.model.FileCategory
import com.openview.app.data.model.FileItem
import com.openview.app.data.model.SortOrder
import com.openview.app.data.model.StorageSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileRepository(private val context: Context) {

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun rootDirectory(): File = Environment.getExternalStorageDirectory()

    fun getStorageSummary(): StorageSummary {
        return runCatching {
            val stat = StatFs(rootDirectory().absolutePath)
            val total = stat.totalBytes
            val free = stat.availableBytes
            StorageSummary(
                totalBytes = total,
                freeBytes = free,
                usedBytes = (total - free).coerceAtLeast(0L)
            )
        }.getOrDefault(StorageSummary(0L, 0L, 0L))
    }

    suspend fun listDirectory(
        directory: File,
        showHidden: Boolean,
        sortOrder: SortOrder
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val raw = directory.listFiles()?.toList().orEmpty()
        val filtered = if (showHidden) raw else raw.filterNot { it.name.startsWith(".") }
        val items = filtered.map { file ->
            FileItem(
                path = file.absolutePath,
                name = file.name,
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isFile) file.length() else 0L,
                lastModified = file.lastModified(),
                childCount = if (file.isDirectory) {
                    file.listFiles()?.count { showHidden || !it.name.startsWith(".") } ?: 0
                } else 0
            )
        }
        sortItems(items, sortOrder)
    }

    suspend fun scanByCategory(
        category: FileCategory? = null,
        showHidden: Boolean = false,
        maxResults: Int = 400
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val results = ArrayList<FileItem>()
        val root = rootDirectory()
        if (!root.exists() || !root.canRead()) return@withContext emptyList()

        val queue = ArrayDeque<File>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && results.size < maxResults && visited < 6000) {
            val dir = queue.removeFirst()
            visited++
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (child.name.equals("Android", ignoreCase = true) && dir == root) continue
                    queue.add(child)
                } else {
                    val ext = child.name.substringAfterLast('.', "").lowercase()
                    val fileCat = FileCategory.fromExtension(ext)
                    if (category == null || fileCat == category) {
                        results.add(
                            FileItem(
                                path = child.absolutePath,
                                name = child.name,
                                isDirectory = false,
                                sizeBytes = child.length(),
                                lastModified = child.lastModified()
                            )
                        )
                        if (results.size >= maxResults) break
                    }
                }
            }
        }
        results.sortedByDescending { it.lastModified }
    }

    suspend fun scanCategoryCounts(showHidden: Boolean = false): Map<FileCategory, Int> =
        withContext(Dispatchers.IO) {
            val counts = mutableMapOf<FileCategory, Int>()
            FileCategory.entries.forEach { counts[it] = 0 }
            val root = rootDirectory()
            if (!root.exists() || !root.canRead()) return@withContext counts

            val queue = ArrayDeque<File>()
            queue.add(root)
            var visited = 0

            while (queue.isNotEmpty() && visited < 5000) {
                val dir = queue.removeFirst()
                visited++
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (!showHidden && child.name.startsWith(".")) continue
                    if (child.isDirectory) {
                        if (child.name.equals("Android", ignoreCase = true) && dir == root) continue
                        queue.add(child)
                    } else {
                        val ext = child.name.substringAfterLast('.', "").lowercase()
                        val cat = FileCategory.fromExtension(ext)
                        counts[cat] = (counts[cat] ?: 0) + 1
                    }
                }
            }
            counts
        }

    suspend fun searchFiles(
        query: String,
        startDir: File = rootDirectory(),
        showHidden: Boolean = false,
        maxResults: Int = 150
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return@withContext emptyList()
        val results = ArrayList<FileItem>()
        val queue = ArrayDeque<File>()
        queue.add(startDir)
        var visited = 0

        while (queue.isNotEmpty() && results.size < maxResults && visited < 6000) {
            val dir = queue.removeFirst()
            visited++
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (!showHidden && child.name.startsWith(".")) continue
                if (child.name.lowercase().contains(needle)) {
                    results.add(
                        FileItem(
                            path = child.absolutePath,
                            name = child.name,
                            isDirectory = child.isDirectory,
                            sizeBytes = if (child.isFile) child.length() else 0L,
                            lastModified = child.lastModified()
                        )
                    )
                    if (results.size >= maxResults) break
                }
                if (child.isDirectory) {
                    if (child.name.equals("Android", ignoreCase = true) && dir == rootDirectory()) continue
                    queue.add(child)
                }
            }
        }
        results.sortedWith(compareByDescending<FileItem> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun importUriToCache(uri: Uri): FileItem? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var displayName = "document"
        var sizeBytes = 0L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }

        val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val cacheDir = File(context.cacheDir, "imported").apply { mkdirs() }
        val target = File(cacheDir, safeName)
        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            FileItem(
                path = target.absolutePath,
                name = displayName,
                isDirectory = false,
                sizeBytes = if (target.length() > 0L) target.length() else sizeBytes,
                lastModified = System.currentTimeMillis(),
                contentUriString = uri.toString()
            )
        }.getOrNull()
    }

    fun deleteFile(path: String): Boolean {
        val f = File(path)
        return if (f.isDirectory) f.deleteRecursively() else f.delete()
    }

    fun renameFile(path: String, newName: String): File? {
        val source = File(path)
        val cleanName = newName.trim()
        if (!source.exists() || !isSafeFileName(cleanName)) return null
        val target = File(source.parentFile, cleanName)
        if (target.exists()) return null
        return if (source.renameTo(target)) target else null
    }

    fun createFolder(parent: File, name: String): File? {
        val cleanName = name.trim()
        if (!isSafeFileName(cleanName)) return null
        val folder = File(parent, cleanName)
        return if (!folder.exists() && folder.mkdirs()) folder else null
    }

    private fun isSafeFileName(name: String): Boolean {
        if (name.isEmpty() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        return true
    }

    fun shareFile(file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mime = guessMimeType(file.name)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Поделиться файлом").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    fun openExternally(file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val mime = guessMimeType(file.name)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(intent, "Открыть в другом приложении").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun sortItems(items: List<FileItem>, sortOrder: SortOrder): List<FileItem> {
        val comparator = when (sortOrder) {
            SortOrder.NAME_ASC -> compareBy<FileItem> { !it.isDirectory }.thenBy { it.name.lowercase() }
            SortOrder.DATE_DESC -> compareBy<FileItem> { !it.isDirectory }.thenByDescending { it.lastModified }
            SortOrder.SIZE_DESC -> compareBy<FileItem> { !it.isDirectory }.thenByDescending { it.sizeBytes }
            SortOrder.TYPE -> compareBy<FileItem> { !it.isDirectory }
                .thenBy { it.extension }
                .thenBy { it.name.lowercase() }
        }
        return items.sortedWith(comparator)
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "xls" -> "application/vnd.ms-excel"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "ppt" -> "application/vnd.ms-powerpoint"
            "csv" -> "text/csv"
            "zip" -> "application/zip"
            "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"
            "epub" -> "application/epub+zip"
            "fb2" -> "application/x-fictionbook+xml"
            "md", "markdown" -> "text/markdown"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        }
    }
}

object Formatters {
    private val dateFormatter = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())

    fun formatSize(bytes: Long): String {
        val isRu = Locale.getDefault().language.equals("ru", ignoreCase = true)
        val b = if (isRu) "Б" else "B"
        val kbU = if (isRu) "КБ" else "KB"
        val mbU = if (isRu) "МБ" else "MB"
        val gbU = if (isRu) "ГБ" else "GB"
        if (bytes <= 0L) return "0 $b"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.1f %s", bytes / gb, gbU)
            bytes >= mb -> String.format(Locale.US, "%.1f %s", bytes / mb, mbU)
            bytes >= kb -> String.format(Locale.US, "%.0f %s", bytes / kb, kbU)
            else -> "$bytes $b"
        }
    }

    fun formatDate(millis: Long): String {
        if (millis <= 0L) return ""
        return dateFormatter.format(Date(millis))
    }

    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
