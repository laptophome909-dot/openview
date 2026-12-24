package com.openview.app.ui.viewers

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.openview.app.data.repo.AppPrefsStore
import com.openview.app.ui.components.ErrorStateView
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.theme.TabularMetaStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PdfViewer(
    file: File,
    onOpenExternal: () -> Unit
) {
    var errorMsg by remember(file.absolutePath) { mutableStateOf<String?>(null) }
    var pageCount by remember(file.absolutePath) { mutableIntStateOf(0) }
    var pageAspectRatios by remember(file.absolutePath) { mutableStateOf<Map<Int, Float>>(emptyMap()) }
    var rendererHolder by remember(file.absolutePath) { mutableStateOf<PdfSession?>(null) }
    val mutex = remember { Mutex() }
    val bitmaps = remember(file.absolutePath) { mutableStateMapOf<Int, Bitmap>() }

    val screenWidthPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx() * 1.8f
    }.toInt().coerceIn(720, 1800)

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            runCatching {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                val ratios = mutableMapOf<Int, Float>()
                for (i in 0 until renderer.pageCount) {
                    renderer.openPage(i).use { page ->
                        ratios[i] = page.width.toFloat() / page.height.coerceAtLeast(1).toFloat()
                    }
                }
                PdfSession(pfd, renderer) to ratios
            }.onSuccess { (session, ratios) ->
                rendererHolder = session
                pageAspectRatios = ratios
                pageCount = session.renderer.pageCount
            }.onFailure { err ->
                errorMsg = err.message ?: "Не удалось открыть PDF-файл"
            }
        }
    }

    DisposableEffect(file.absolutePath) {
        onDispose {
            bitmaps.values.forEach { if (!it.isRecycled) it.recycle() }
            bitmaps.clear()
            rendererHolder?.close()
            rendererHolder = null
        }
    }

    if (errorMsg != null) {
        ErrorStateView(
            title = "Ошибка чтения PDF",
            message = errorMsg!!,
            onPrimary = onOpenExternal
        )
        return
    }

    val session = rendererHolder
    if (session == null) {
        LoadingStateView("Подготовка страниц PDF")
        return
    }

    if (pageCount == 0) {
        ErrorStateView(
            title = "Документ пуст",
            message = "В этом PDF-файле нет страниц",
            onPrimary = onOpenExternal
        )
        return
    }

    val context = LocalContext.current
    val prefs = remember(context) { AppPrefsStore(context) }
    val scope = rememberCoroutineScope()
    val savedIndex = remember(file.absolutePath) {
        prefs.getReadingPosition(file.absolutePath).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = savedIndex)
    var showJumpDialog by remember { mutableStateOf(false) }
    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount) }
    }

    LaunchedEffect(currentPage) {
        prefs.setReadingPosition(file.absolutePath, currentPage - 1)
    }

    if (showJumpDialog) {
        var pageInput by remember { mutableStateOf("$currentPage") }
        AlertDialog(
            onDismissRequest = { showJumpDialog = false },
            title = { Text("Перейти к странице") },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter(Char::isDigit) },
                    label = { Text("Номер страницы (1–$pageCount)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = pageInput.toIntOrNull()?.coerceIn(1, pageCount)
                    if (target != null) {
                        scope.launch { listState.scrollToItem(target - 1) }
                    }
                    showJumpDialog = false
                }) { Text("Перейти") }
            },
            dismissButton = {
                TextButton(onClick = { showJumpDialog = false }) { Text("Отмена") }
            }
        )
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scale * zoomChange).coerceIn(1f, 3.5f)
        scale = nextScale
        offset = if (nextScale > 1f) {
            offset + panChange
        } else {
            Offset.Zero
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            userScrollEnabled = scale <= 1.02f,
            modifier = Modifier
                .fillMaxSize()
                .transformable(state = transformState)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }
        ) {
            items(count = pageCount, key = { it }) { index ->
                val aspect = pageAspectRatios[index] ?: (1f / 1.414f)
                LaunchedEffect(index, session) {
                    if (bitmaps[index] == null) {
                        val bmp = withContext(Dispatchers.IO) {
                            mutex.withLock {
                                runCatching {
                                    session.renderer.openPage(index).use { page ->
                                        val w = screenWidthPx
                                        val h = (w / (page.width.toFloat() / page.height.coerceAtLeast(1)))
                                            .toInt().coerceIn(200, 3200)
                                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        Canvas(bitmap).drawColor(AndroidColor.WHITE)
                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        bitmap
                                    }
                                }.getOrNull()
                            }
                        }
                        if (bmp != null) bitmaps[index] = bmp
                    }
                }

                val bmp = bitmaps[index]
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Страница ${index + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "${index + 1}",
                                style = TabularMetaStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Quiet clickable page counter (jump to page)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .clickable { showJumpDialog = true }
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text(
                    text = "$currentPage / $pageCount",
                    style = TabularMetaStyle,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

private class PdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer
) {
    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}
