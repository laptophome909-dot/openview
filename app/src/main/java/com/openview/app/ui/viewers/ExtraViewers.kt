package com.openview.app.ui.viewers

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.github.junrar.Archive
import com.openview.app.data.parser.TextEncodingHelper
import com.openview.app.data.repo.Formatters
import com.openview.app.ui.components.EmptyStateView
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.theme.TabularCellStyle
import com.openview.app.ui.theme.TabularMetaStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile

// --- CBZ / CBR Comic & Manga Reader ---

@Composable
fun ComicViewer(
    file: File,
    onOpenExternal: () -> Unit
) {
    val imageExts = remember { setOf("jpg", "jpeg", "png", "webp", "gif", "bmp") }
    var pageNames by remember(file.absolutePath) { mutableStateOf<List<String>?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    val cache = remember(file.absolutePath) { mutableStateMapOf<Int, Bitmap>() }
    val isRar = remember(file.absolutePath) { file.extension.lowercase() == "cbr" }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            runCatching {
                if (isRar) {
                    Archive(file).use { rar ->
                        rar.fileHeaders
                            .filter { !it.isDirectory && it.fileName.substringAfterLast('.', "").lowercase() in imageExts }
                            .map { it.fileName }
                            .sortedBy { it.lowercase() }
                    }
                } else {
                    ZipFile(file).use { zip ->
                        zip.entries().toList()
                            .filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in imageExts }
                            .map { it.name }
                            .sortedBy { it.lowercase() }
                    }
                }
            }.onSuccess { pageNames = it }
                .onFailure { errorMsg = it.message ?: "Failed to read comic archive" }
        }
    }

    when {
        errorMsg != null -> ErrorStateView("Error opening comic", errorMsg!!, onPrimary = onOpenExternal)
        pageNames == null -> LoadingStateView("Reading pages")
        pageNames!!.isEmpty() -> EmptyStateView(Icons.Outlined.Person, "No images found")
        else -> {
            val pages = pageNames!!
            val pagerState = rememberPagerState(pageCount = { pages.size })
            Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0E0F12))) {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { idx ->
                    val name = pages[idx]
                    LaunchedEffect(idx) {
                        if (cache[idx] == null) {
                            val bmp = withContext(Dispatchers.IO) {
                                runCatching {
                                    val bytes = if (isRar) {
                                        Archive(file).use { rar ->
                                            val fh = rar.fileHeaders.firstOrNull { it.fileName == name } ?: return@use null
                                            ByteArrayOutputStream().use { bos ->
                                                rar.extractFile(fh, bos)
                                                bos.toByteArray()
                                            }
                                        }
                                    } else {
                                        ZipFile(file).use { zip ->
                                            val entry = zip.getEntry(name) ?: return@use null
                                            zip.getInputStream(entry).use { it.readBytes() }
                                        }
                                    } ?: return@runCatching null
                                    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                }.getOrNull()
                            }
                            if (bmp != null) cache[idx] = bmp
                        }
                    }
                    val bmp = cache[idx]
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Page ${idx + 1}",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text("${idx + 1}", style = TabularMetaStyle, color = Color(0xFFB0B4BC))
                        }
                    }
                }
                Surface(
                    color = Color(0xCC1B1D22),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${pages.size}",
                        style = TabularMetaStyle,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

// --- SQLite Read-Only Inspector ---

@Composable
fun SqliteViewer(file: File) {
    var tables by remember(file.absolutePath) { mutableStateOf<List<String>?>(null) }
    var selectedTableIdx by remember(file.absolutePath) { mutableIntStateOf(0) }
    var columns by remember(file.absolutePath) { mutableStateOf<List<String>>(emptyList()) }
    var rows by remember(file.absolutePath) { mutableStateOf<List<List<String>>>(emptyList()) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            runCatching {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val list = mutableListOf<String>()
                    db.rawQuery(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
                        null
                    ).use { c ->
                        while (c.moveToNext()) list.add(c.getString(0))
                    }
                    list
                }
            }.onSuccess { tables = it }
                .onFailure { errorMsg = it.message ?: "Failed to open database" }
        }
    }

    LaunchedEffect(tables, selectedTableIdx) {
        val tName = tables?.getOrNull(selectedTableIdx) ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val safeName = tName.replace("\"", "\"\"")
                    val cols = mutableListOf<String>()
                    val data = mutableListOf<List<String>>()
                    db.rawQuery("SELECT * FROM \"$safeName\" LIMIT 300", null).use { c ->
                        for (i in 0 until c.columnCount) cols.add(c.getColumnName(i))
                        while (c.moveToNext()) {
                            data.add(List(c.columnCount) { i ->
                                runCatching { if (c.isNull(i)) "NULL" else c.getString(i) }.getOrDefault("[BLOB]")
                            })
                        }
                    }
                    cols to data
                }
            }.onSuccess { (c, r) ->
                columns = c
                rows = r
            }
        }
    }

    when {
        errorMsg != null -> ErrorStateView("Database error", errorMsg!!)
        tables == null -> LoadingStateView("Reading tables")
        tables!!.isEmpty() -> EmptyStateView(Icons.Outlined.Security, "No tables found")
        else -> {
            Column(modifier = Modifier.fillMaxSize()) {
                if (tables!!.size > 1) {
                    ScrollableTabRow(
                        selectedTabIndex = selectedTableIdx,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        edgePadding = 8.dp
                    ) {
                        tables!!.forEachIndexed { idx, name ->
                            Tab(
                                selected = idx == selectedTableIdx,
                                onClick = { selectedTableIdx = idx },
                                text = { Text(name, maxLines = 1) }
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    Row(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
                        columns.forEach { col ->
                            Box(
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(34.dp)
                                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = col,
                                    style = TabularCellStyle.copy(fontWeight = FontWeight.Medium),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(rows) { _, row ->
                            Row(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                                row.forEach { value ->
                                    Box(
                                        modifier = Modifier
                                            .width(140.dp)
                                            .height(36.dp)
                                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Text(
                                            text = value,
                                            style = TabularCellStyle,
                                            color = if (value == "NULL") MaterialTheme.colorScheme.onSurfaceVariant
                                            else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// --- APK Inspector (read-only, without installing) ---

@Composable
fun ApkInspectorViewer(file: File, onOpenExternal: () -> Unit) {
    val context = LocalContext.current
    var info by remember(file.absolutePath) { mutableStateOf<ApkSummary?>(null) }
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                @Suppress("DEPRECATION")
                val pkg = pm.getPackageArchiveInfo(
                    file.absolutePath,
                    android.content.pm.PackageManager.GET_PERMISSIONS
                ) ?: error("Invalid or corrupted APK")
                pkg.applicationInfo?.sourceDir = file.absolutePath
                pkg.applicationInfo?.publicSourceDir = file.absolutePath
                val label = pkg.applicationInfo?.let { pm.getApplicationLabel(it).toString() } ?: file.nameWithoutExtension
                val icon = pkg.applicationInfo?.let { runCatching { pm.getApplicationIcon(it).toBitmap(128, 128) }.getOrNull() }
                val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkg.longVersionCode else @Suppress("DEPRECATION") pkg.versionCode.toLong()
                ApkSummary(
                    label = label,
                    packageName = pkg.packageName,
                    versionName = pkg.versionName ?: "—",
                    versionCode = versionCode,
                    minSdk = pkg.applicationInfo?.minSdkVersion ?: 0,
                    targetSdk = pkg.applicationInfo?.targetSdkVersion ?: 0,
                    permissions = pkg.requestedPermissions?.sorted().orEmpty(),
                    icon = icon
                )
            }.onSuccess { info = it }
                .onFailure { errorMsg = it.message ?: "Failed to inspect APK" }
        }
    }

    when {
        errorMsg != null -> ErrorStateView("APK error", errorMsg!!, onPrimary = onOpenExternal)
        info == null -> LoadingStateView("Inspecting APK")
        else -> {
            val apk = info!!
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (apk.icon != null) {
                            Image(
                                bitmap = apk.icon.asImageBitmap(),
                                contentDescription = apk.label,
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(12.dp))
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                        }
                        Column {
                            Text(apk.label, style = MaterialTheme.typography.titleLarge)
                            Text(apk.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetaLine("Version", "${apk.versionName} (${apk.versionCode})")
                            MetaLine("Size", Formatters.formatSize(file.length()))
                            MetaLine("SDK", "min ${apk.minSdk} · target ${apk.targetSdk}")
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Permissions (${apk.permissions.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(apk.permissions) { perm ->
                    Text(
                        text = perm.removePrefix("android.permission."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

private data class ApkSummary(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val permissions: List<String>,
    val icon: Bitmap?
)

// --- VCF (Contacts) Viewer ---

@Composable
fun VcfViewer(file: File) {
    var contacts by remember(file.absolutePath) { mutableStateOf<List<VCardItem>?>(null) }

    LaunchedEffect(file.absolutePath) {
        contacts = withContext(Dispatchers.IO) {
            val raw = TextEncodingHelper.readTextAutoDetect(file).replace("\r\n", "\n")
            raw.split("BEGIN:VCARD").drop(1).map { block ->
                var name = ""
                var org = ""
                val phones = mutableListOf<String>()
                val emails = mutableListOf<String>()
                block.lines().forEach { line ->
                    when {
                        line.startsWith("FN:", true) -> name = line.substringAfter(':').trim()
                        line.startsWith("ORG:", true) -> org = line.substringAfter(':').trim()
                        line.startsWith("TEL", true) && line.contains(':') -> phones.add(line.substringAfter(':').trim())
                        line.startsWith("EMAIL", true) && line.contains(':') -> emails.add(line.substringAfter(':').trim())
                    }
                }
                VCardItem(name.ifBlank { "Contact" }, org, phones, emails)
            }
        }
    }

    val list = contacts ?: return LoadingStateView("Reading contacts")
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(list) { c ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Person, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(c.name, style = MaterialTheme.typography.titleMedium)
                    }
                    if (c.org.isNotBlank()) {
                        Text(c.org, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    c.phones.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Phone, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(p, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    c.emails.forEach { e ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Email, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(e, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

private data class VCardItem(val name: String, val org: String, val phones: List<String>, val emails: List<String>)

// --- ICS (Calendar Events) Viewer ---

@Composable
fun IcsViewer(file: File) {
    var events by remember(file.absolutePath) { mutableStateOf<List<IcsEventItem>?>(null) }

    LaunchedEffect(file.absolutePath) {
        events = withContext(Dispatchers.IO) {
            val raw = TextEncodingHelper.readTextAutoDetect(file).replace("\r\n", "\n")
            raw.split("BEGIN:VEVENT").drop(1).map { block ->
                var title = ""
                var start = ""
                var end = ""
                var location = ""
                var desc = ""
                block.lines().forEach { line ->
                    when {
                        line.startsWith("SUMMARY", true) && line.contains(':') -> title = line.substringAfter(':').trim()
                        line.startsWith("DTSTART", true) && line.contains(':') -> start = line.substringAfter(':').trim()
                        line.startsWith("DTEND", true) && line.contains(':') -> end = line.substringAfter(':').trim()
                        line.startsWith("LOCATION", true) && line.contains(':') -> location = line.substringAfter(':').trim()
                        line.startsWith("DESCRIPTION", true) && line.contains(':') -> desc = line.substringAfter(':').replace("\\n", "\n").trim()
                    }
                }
                IcsEventItem(title.ifBlank { "Event" }, start, end, location, desc)
            }
        }
    }

    val list = events ?: return LoadingStateView("Reading calendar")
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(list) { ev ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CalendarToday, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(ev.title, style = MaterialTheme.typography.titleMedium)
                    }
                    if (ev.start.isNotBlank()) {
                        Text(
                            text = if (ev.end.isNotBlank()) "${ev.start} → ${ev.end}" else ev.start,
                            style = TabularMetaStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (ev.location.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.LocationOn, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(ev.location, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (ev.description.isNotBlank()) {
                        Text(ev.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private data class IcsEventItem(
    val title: String,
    val start: String,
    val end: String,
    val location: String,
    val description: String
)

// --- TTF / OTF Font Previewer ---

@Composable
fun FontPreviewViewer(file: File) {
    val fontFamily = remember(file.absolutePath) {
        runCatching { FontFamily(Typeface.createFromFile(file)) }.getOrNull()
    }
    var sample by remember { mutableStateOf("The quick brown fox jumps over the lazy dog.\nСъешь ещё этих мягких французских булок, 0123456789.") }

    if (fontFamily == null) {
        ErrorStateView("Font error", "Unable to load this font file")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            OutlinedTextField(
                value = sample,
                onValueChange = { sample = it },
                label = { Text("Sample text") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        items(listOf(32, 24, 18, 14, 12)) { sizeSp ->
            Column {
                Text("$sizeSp sp", style = TabularMetaStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = sample,
                    fontFamily = fontFamily,
                    fontSize = sizeSp.sp,
                    lineHeight = (sizeSp * 1.35f).sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun MetaLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = TabularMetaStyle, color = MaterialTheme.colorScheme.onSurface)
    }
}
