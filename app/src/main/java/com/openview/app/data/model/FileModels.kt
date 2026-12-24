package com.openview.app.data.model

import androidx.compose.ui.graphics.Color
import com.openview.app.R
import com.openview.app.ui.theme.FileIndexColors

enum class FileCategory(
    val titleRes: Int,
    val extensions: Set<String>
) {
    PDF(
        titleRes = R.string.cat_pdf,
        extensions = setOf("pdf")
    ),
    WORD(
        titleRes = R.string.cat_word,
        extensions = setOf("docx", "doc", "rtf", "odt")
    ),
    SHEET(
        titleRes = R.string.cat_sheet,
        extensions = setOf("xlsx", "xls", "csv", "tsv", "ods")
    ),
    SLIDES(
        titleRes = R.string.cat_slides,
        extensions = setOf("pptx", "ppt", "odp")
    ),
    ARCHIVE(
        titleRes = R.string.cat_archive,
        extensions = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz")
    ),
    BOOK(
        titleRes = R.string.cat_book,
        extensions = setOf("epub", "fb2", "cbz", "cbr")
    ),
    TEXT(
        titleRes = R.string.cat_text,
        extensions = setOf(
            "md", "markdown", "txt", "log", "json", "xml", "yaml", "yml",
            "html", "htm", "css", "js", "ts", "kt", "java", "py", "c", "cpp",
            "h", "cs", "go", "rs", "sql", "sh", "ini", "toml", "gradle", "properties",
            "vcf", "ics"
        )
    ),
    IMAGE(
        titleRes = R.string.cat_image,
        extensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg")
    ),
    MEDIA(
        titleRes = R.string.cat_media,
        extensions = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "mp3", "wav", "flac", "m4a", "ogg", "aac", "opus")
    ),
    OTHER(
        titleRes = R.string.cat_other,
        extensions = setOf("db", "sqlite", "sqlite3", "apk", "ttf", "otf")
    );

    fun indexColor(isDark: Boolean): Color = when (this) {
        PDF -> if (isDark) FileIndexColors.PdfDark else FileIndexColors.PdfLight
        WORD -> if (isDark) FileIndexColors.WordDark else FileIndexColors.WordLight
        SHEET -> if (isDark) FileIndexColors.SheetDark else FileIndexColors.SheetLight
        SLIDES -> if (isDark) FileIndexColors.SlidesDark else FileIndexColors.SlidesLight
        ARCHIVE -> if (isDark) FileIndexColors.ArchiveDark else FileIndexColors.ArchiveLight
        BOOK -> if (isDark) FileIndexColors.BookDark else FileIndexColors.BookLight
        TEXT -> if (isDark) FileIndexColors.TextDark else FileIndexColors.TextLight
        IMAGE, MEDIA, OTHER -> if (isDark) FileIndexColors.MediaDark else FileIndexColors.MediaLight
    }

    companion object {
        fun fromExtension(ext: String): FileCategory {
            val lower = ext.lowercase()
            return entries.firstOrNull { it != OTHER && lower in it.extensions } ?: OTHER
        }

        val browseCategories: List<FileCategory> = listOf(
            PDF, WORD, SHEET, SLIDES, ARCHIVE, BOOK, TEXT, IMAGE, MEDIA
        )
    }
}

enum class SortOrder(val labelRes: Int) {
    NAME_ASC(R.string.sort_name),
    DATE_DESC(R.string.sort_date),
    SIZE_DESC(R.string.sort_size),
    TYPE(R.string.sort_type)
}

data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val childCount: Int = 0,
    val contentUriString: String? = null
) {
    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()

    val category: FileCategory
        get() = if (name.lowercase().endsWith(".fb2.zip")) FileCategory.BOOK
        else FileCategory.fromExtension(extension)

    val isVideo: Boolean
        get() = extension in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp")

    val isAudio: Boolean
        get() = extension in setOf("mp3", "wav", "flac", "m4a", "ogg", "aac", "opus")

    val isMarkdown: Boolean
        get() = extension in setOf("md", "markdown")

    val isFb2Zip: Boolean
        get() = name.lowercase().endsWith(".fb2.zip")

    val isComic: Boolean
        get() = extension in setOf("cbz", "cbr")

    val isDatabase: Boolean
        get() = extension in setOf("db", "sqlite", "sqlite3")

    val isApk: Boolean
        get() = extension == "apk"

    val isFont: Boolean
        get() = extension in setOf("ttf", "otf")

    val isVcf: Boolean
        get() = extension == "vcf"

    val isIcs: Boolean
        get() = extension == "ics"

    val isRtf: Boolean
        get() = extension == "rtf"

    val isOdt: Boolean
        get() = extension == "odt"

    val isOds: Boolean
        get() = extension == "ods"

    val isOdp: Boolean
        get() = extension == "odp"
}

data class StorageSummary(
    val totalBytes: Long,
    val freeBytes: Long,
    val usedBytes: Long
)

data class RecentEntry(
    val path: String,
    val name: String,
    val openedAt: Long,
    val sizeBytes: Long,
    val contentUriString: String? = null
)
