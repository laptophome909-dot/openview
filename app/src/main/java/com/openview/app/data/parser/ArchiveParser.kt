package com.openview.app.data.parser

import android.os.StatFs
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lingala.zip4j.ZipFile as Zip4jFile
import net.lingala.zip4j.exception.ZipException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class ArchiveEntryItem(
    val fullPath: String,
    val name: String,
    val isDirectory: Boolean,
    val uncompressedSize: Long,
    val compressedSize: Long
)

data class ArchiveListing(
    val formatLabel: String,
    val entries: List<ArchiveEntryItem>,
    val isEncrypted: Boolean = false,
    val totalUncompressed: Long = entries.sumOf { it.uncompressedSize },
    val totalCompressed: Long = entries.sumOf { it.compressedSize }
)

class ArchivePasswordRequiredException : Exception("Архив защищён паролем")

class InsufficientSpaceException(neededBytes: Long, availableBytes: Long) :
    IOException("Недостаточно свободного места для распаковки (нужно ~${neededBytes / (1024 * 1024)} МБ, доступно ${availableBytes / (1024 * 1024)} МБ)")

object ArchiveParser {
    private const val MAX_EXTRACTED_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB safety cap (zip bomb guard)
    private const val MAX_ENTRY_BYTES = 512L * 1024L * 1024L // 512 MB per single file
    private const val MAX_ENTRIES = 10_000
    private const val SPACE_SAFETY_MARGIN = 16L * 1024L * 1024L // 16 MB buffer

    suspend fun listEntries(file: File, password: String? = null): Result<ArchiveListing> =
        withContext(Dispatchers.IO) {
            runCatching {
                val lower = file.name.lowercase()
                when {
                    lower.endsWith(".zip") || lower.endsWith(".jar") || lower.endsWith(".cbz") ->
                        listZip(file, password)
                    lower.endsWith(".rar") || lower.endsWith(".cbr") ->
                        listRar(file)
                    lower.endsWith(".7z") ->
                        listSevenZ(file, password)
                    lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                        listTar(file, gzipped = true)
                    lower.endsWith(".tar") ->
                        listTar(file, gzipped = false)
                    else -> error("Неподдерживаемый формат архива: .${file.extension}")
                }
            }
        }

    suspend fun extractAll(
        file: File,
        destinationDir: File,
        password: String? = null,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            destinationDir.mkdirs()
            checkAvailableSpace(destinationDir, file.length() * 2L)
            val lower = file.name.lowercase()
            try {
                when {
                    lower.endsWith(".zip") || lower.endsWith(".jar") || lower.endsWith(".cbz") ->
                        extractAllZip(file, destinationDir, password, onProgress)
                    lower.endsWith(".rar") || lower.endsWith(".cbr") ->
                        extractAllRar(file, destinationDir, onProgress)
                    lower.endsWith(".7z") ->
                        extractAllSevenZ(file, destinationDir, password, onProgress)
                    lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                        extractAllTar(file, destinationDir, gzipped = true, onProgress)
                    lower.endsWith(".tar") ->
                        extractAllTar(file, destinationDir, gzipped = false, onProgress)
                    else -> error("Распаковка этого формата не поддерживается")
                }
            } catch (e: ArchivePasswordRequiredException) {
                throw e
            } catch (e: InsufficientSpaceException) {
                throw e
            } catch (e: SecurityException) {
                throw e
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                if (msg.contains("ENOSPC", ignoreCase = true) || msg.contains("No space", ignoreCase = true)) {
                    throw IOException("Недостаточно свободного места на устройстве")
                }
                throw IOException("Архив повреждён или не удалось записать файлы: ${msg.ifBlank { "ошибка чтения" }}")
            }
        }
    }

    suspend fun extractSingleEntry(
        archiveFile: File,
        entryPath: String,
        cacheDir: File,
        password: String? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = entryPath.substringAfterLast('/').ifBlank { "file" }
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val outDir = File(cacheDir, "archive_preview").apply { mkdirs() }
            val outFile = File(outDir, safeName)
            val lower = archiveFile.name.lowercase()

            when {
                lower.endsWith(".zip") || lower.endsWith(".jar") || lower.endsWith(".cbz") -> {
                    val zf = Zip4jFile(archiveFile)
                    if (zf.isEncrypted && password.isNullOrEmpty()) throw ArchivePasswordRequiredException()
                    if (!password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
                    val header = zf.getFileHeader(entryPath) ?: error("Файл не найден в архиве")
                    zf.getInputStream(header).use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                }
                lower.endsWith(".rar") || lower.endsWith(".cbr") -> {
                    Archive(archiveFile).use { rar ->
                        val fh = rar.fileHeaders.firstOrNull {
                            normalizePath(it.fileName) == normalizePath(entryPath)
                        } ?: error("Файл не найден в RAR-архиве")
                        FileOutputStream(outFile).use { output -> rar.extractFile(fh, output) }
                    }
                }
                lower.endsWith(".7z") -> {
                    val builder = SevenZFile.builder().setFile(archiveFile)
                    if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
                    builder.get().use { sz ->
                        var entry = sz.nextEntry
                        var found = false
                        while (entry != null) {
                            if (normalizePath(entry.name) == normalizePath(entryPath) && !entry.isDirectory) {
                                FileOutputStream(outFile).use { output ->
                                    val buf = ByteArray(16 * 1024)
                                    var read = sz.read(buf)
                                    while (read != -1) {
                                        output.write(buf, 0, read)
                                        read = sz.read(buf)
                                    }
                                }
                                found = true
                                break
                            }
                            entry = sz.nextEntry
                        }
                        if (!found) error("Файл не найден в 7z-архиве")
                    }
                }
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar") -> {
                    val gzipped = lower.endsWith(".gz") || lower.endsWith(".tgz")
                    openTarStream(archiveFile, gzipped).use { tar ->
                        var entry = tar.nextEntry
                        var found = false
                        while (entry != null) {
                            if (normalizePath(entry.name) == normalizePath(entryPath) && !entry.isDirectory) {
                                FileOutputStream(outFile).use { output -> tar.copyTo(output) }
                                found = true
                                break
                            }
                            entry = tar.nextEntry
                        }
                        if (!found) error("Файл не найден в TAR-архиве")
                    }
                }
                else -> error("Неподдерживаемый формат")
            }
            outFile
        }
    }

    private fun listZip(file: File, password: String?): ArchiveListing {
        val zf = Zip4jFile(file)
        if (!password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
        val headers = zf.fileHeaders
        val entries = headers.map { h ->
            val norm = normalizePath(h.fileName)
            ArchiveEntryItem(
                fullPath = h.fileName,
                name = norm.substringAfterLast('/'),
                isDirectory = h.isDirectory,
                uncompressedSize = h.uncompressedSize.coerceAtLeast(0L),
                compressedSize = h.compressedSize.coerceAtLeast(0L)
            )
        }
        return ArchiveListing(
            formatLabel = "ZIP",
            entries = entries,
            isEncrypted = zf.isEncrypted
        )
    }

    private fun listRar(file: File): ArchiveListing {
        return try {
            Archive(file).use { rar ->
                val entries = rar.fileHeaders.map { h ->
                    val norm = normalizePath(h.fileName)
                    ArchiveEntryItem(
                        fullPath = norm,
                        name = norm.substringAfterLast('/'),
                        isDirectory = h.isDirectory,
                        uncompressedSize = h.fullUnpackSize.coerceAtLeast(0L),
                        compressedSize = h.fullPackSize.coerceAtLeast(0L)
                    )
                }
                ArchiveListing(formatLabel = "RAR", entries = entries)
            }
        } catch (e: RarException) {
            error("Не удалось открыть RAR-архив (возможно, формат RAR5 или пароль): ${e.message}")
        }
    }

    private fun listSevenZ(file: File, password: String?): ArchiveListing {
        val builder = SevenZFile.builder().setFile(file)
        if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
        return builder.get().use { sz ->
            val entries = ArrayList<ArchiveEntryItem>()
            var entry = sz.nextEntry
            while (entry != null) {
                val norm = normalizePath(entry.name)
                entries.add(
                    ArchiveEntryItem(
                        fullPath = norm,
                        name = norm.substringAfterLast('/'),
                        isDirectory = entry.isDirectory,
                        uncompressedSize = entry.size.coerceAtLeast(0L),
                        compressedSize = 0L
                    )
                )
                entry = sz.nextEntry
            }
            ArchiveListing(formatLabel = "7Z", entries = entries)
        }
    }

    private fun listTar(file: File, gzipped: Boolean): ArchiveListing {
        return openTarStream(file, gzipped).use { tar ->
            val entries = ArrayList<ArchiveEntryItem>()
            var entry = tar.nextEntry
            while (entry != null) {
                val norm = normalizePath(entry.name)
                if (norm.isNotEmpty()) {
                    entries.add(
                        ArchiveEntryItem(
                            fullPath = norm,
                            name = norm.substringAfterLast('/'),
                            isDirectory = entry.isDirectory,
                            uncompressedSize = entry.size.coerceAtLeast(0L),
                            compressedSize = 0L
                        )
                    )
                }
                entry = tar.nextEntry
            }
            ArchiveListing(formatLabel = if (gzipped) "TAR.GZ" else "TAR", entries = entries)
        }
    }

    private fun extractAllZip(
        file: File,
        dest: File,
        password: String?,
        onProgress: (Int, Int) -> Unit
    ): Int {
        val zf = Zip4jFile(file)
        if (zf.isEncrypted && password.isNullOrEmpty()) throw ArchivePasswordRequiredException()
        if (!password.isNullOrEmpty()) zf.setPassword(password.toCharArray())
        try {
            val headers = zf.fileHeaders
            if (headers.size > MAX_ENTRIES) {
                throw SecurityException("В архиве слишком много файлов (${headers.size})")
            }
            val totalDeclared = headers.sumOf { it.uncompressedSize.coerceAtLeast(0L) }
            if (totalDeclared > 0L) checkAvailableSpace(dest, totalDeclared)
            val tracker = longArrayOf(0L)
            var count = 0
            headers.forEachIndexed { idx, h ->
                val out = safeResolve(dest, h.fileName)
                if (h.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    zf.getInputStream(h).use { input ->
                        FileOutputStream(out).use { output -> copyWithLimit(input, output, tracker) }
                    }
                    count++
                }
                onProgress(idx + 1, headers.size)
            }
            return count
        } catch (e: ZipException) {
            if (e.message?.contains("password", ignoreCase = true) == true) {
                throw ArchivePasswordRequiredException()
            }
            throw e
        }
    }

    private fun extractAllRar(
        file: File,
        dest: File,
        onProgress: (Int, Int) -> Unit
    ): Int {
        Archive(file).use { rar ->
            val headers = rar.fileHeaders
            var count = 0
            headers.forEachIndexed { idx, fh ->
                val out = safeResolve(dest, normalizePath(fh.fileName))
                if (fh.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { output -> rar.extractFile(fh, output) }
                    count++
                }
                onProgress(idx + 1, headers.size)
            }
            return count
        }
    }

    private fun extractAllSevenZ(
        file: File,
        dest: File,
        password: String?,
        onProgress: (Int, Int) -> Unit
    ): Int {
        val builder = SevenZFile.builder().setFile(file)
        if (!password.isNullOrEmpty()) builder.setPassword(password.toCharArray())
        builder.get().use { sz ->
            var count = 0
            var entry = sz.nextEntry
            val buf = ByteArray(16 * 1024)
            while (entry != null) {
                val out = safeResolve(dest, entry.name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { output ->
                        var read = sz.read(buf)
                        while (read != -1) {
                            output.write(buf, 0, read)
                            read = sz.read(buf)
                        }
                    }
                    count++
                    onProgress(count, count)
                }
                entry = sz.nextEntry
            }
            return count
        }
    }

    private fun extractAllTar(
        file: File,
        dest: File,
        gzipped: Boolean,
        onProgress: (Int, Int) -> Unit
    ): Int {
        openTarStream(file, gzipped).use { tar ->
            val tracker = longArrayOf(0L)
            var count = 0
            var entry = tar.nextEntry
            while (entry != null) {
                if (count >= MAX_ENTRIES) {
                    throw SecurityException("В архиве слишком много файлов")
                }
                val out = safeResolve(dest, entry.name)
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { output -> copyWithLimit(tar, output, tracker) }
                    count++
                    onProgress(count, count)
                }
                entry = tar.nextEntry
            }
            return count
        }
    }

    private fun openTarStream(file: File, gzipped: Boolean): TarArchiveInputStream {
        val base = BufferedInputStream(FileInputStream(file))
        return if (gzipped) {
            TarArchiveInputStream(GzipCompressorInputStream(base))
        } else {
            TarArchiveInputStream(base)
        }
    }

    // Check disk space before extracting to fail early with a clear message
    private fun checkAvailableSpace(destDir: File, estimatedBytes: Long) {
        val target = if (destDir.exists()) destDir else destDir.parentFile ?: return
        runCatching {
            val stat = StatFs(target.absolutePath)
            val available = stat.availableBytes
            val needed = estimatedBytes.coerceAtLeast(0L) + SPACE_SAFETY_MARGIN
            if (available < needed) {
                throw InsufficientSpaceException(needed, available)
            }
        }.onFailure { if (it is InsufficientSpaceException) throw it }
    }

    // Safe stream copy enforcing per-entry and total decompression caps against zip bombs
    private fun copyWithLimit(
        input: InputStream,
        output: OutputStream,
        totalTracker: LongArray
    ) {
        val buf = ByteArray(16 * 1024)
        var entryBytes = 0L
        var read = input.read(buf)
        while (read != -1) {
            entryBytes += read
            totalTracker[0] += read
            if (entryBytes > MAX_ENTRY_BYTES || totalTracker[0] > MAX_EXTRACTED_BYTES) {
                throw SecurityException("Превышен безопасный лимит распаковки архива")
            }
            output.write(buf, 0, read)
            read = input.read(buf)
        }
    }

    // Prevent Zip Slip path traversal vulnerabilities for Google Play security compliance
    private fun safeResolve(destDir: File, entryName: String): File {
        val target = File(destDir, normalizePath(entryName))
        val destCanonical = destDir.canonicalPath
        val targetCanonical = target.canonicalPath
        if (!targetCanonical.startsWith(destCanonical + File.separator) && targetCanonical != destCanonical) {
            throw SecurityException("Небезопасный путь внутри архива: $entryName")
        }
        return target
    }

    fun normalizePath(raw: String): String =
        raw.replace('\\', '/').trimEnd('/').trimStart('/')
}
