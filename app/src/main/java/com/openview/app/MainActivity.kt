package com.openview.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openview.app.data.model.FileItem
import com.openview.app.data.repo.Formatters
import com.openview.app.ui.components.EmptyStateView
import com.openview.app.ui.components.FileListRow
import com.openview.app.ui.components.LoadingStateView
import com.openview.app.ui.screens.FilesScreen
import com.openview.app.ui.screens.MainUiState
import com.openview.app.ui.screens.MainViewModel
import com.openview.app.ui.screens.OnboardingScreen
import com.openview.app.ui.screens.OverviewScreen
import com.openview.app.ui.theme.OpenViewTheme
import com.openview.app.ui.theme.TabularMetaStyle
import com.openview.app.ui.theme.ThemeMode
import com.openview.app.ui.viewers.FileViewerScreen
import java.io.File

private enum class AppTab(val labelRes: Int, val icon: ImageVector) {
    OVERVIEW(R.string.tab_overview, Icons.Outlined.GridView),
    FILES(R.string.tab_files, Icons.Outlined.Folder),
    RECENTS(R.string.tab_recents, Icons.Outlined.History),
    FAVORITES(R.string.tab_favorites, Icons.Outlined.StarBorder)
}

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            OpenViewTheme(
                themeMode = state.themeMode,
                dynamicColor = state.dynamicColor
            ) {
                OpenViewRoot(
                    state = state,
                    viewModel = viewModel
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshAccessAndData()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> viewModel.openIncomingUri(uri) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenViewRoot(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(AppTab.OVERVIEW) }
    var searchMode by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var actionItem by remember { mutableStateOf<FileItem?>(null) }
    var renameItem by remember { mutableStateOf<FileItem?>(null) }
    var deleteItem by remember { mutableStateOf<FileItem?>(null) }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.openIncomingUri(uri)
    }

    val requestAllFiles: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                context.startActivity(intent)
            }.onFailure {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    // First-launch onboarding tutorial
    if (!state.onboardingDone && state.activeViewerItem == null) {
        OnboardingScreen(
            themeMode = state.themeMode,
            dynamicColor = state.dynamicColor,
            onThemeModeChange = { viewModel.setThemeMode(it) },
            onDynamicColorChange = { viewModel.setDynamicColor(it) },
            onRequestAllFilesAccess = requestAllFiles,
            onFinish = { viewModel.completeOnboarding() }
        )
        return
    }

    // Viewer overlay takes priority
    val viewerItem = state.activeViewerItem
    if (viewerItem != null) {
        BackHandler { viewModel.closeViewer() }
        FileViewerScreen(
            item = viewerItem,
            isFavorite = viewerItem.path in state.favorites,
            onBack = { viewModel.closeViewer() },
            onToggleFavorite = { viewModel.toggleFavorite(viewerItem.path) },
            onShare = { viewModel.shareFile(viewerItem) },
            onOpenExternal = { viewModel.openExternally(viewerItem) },
            onOpenNestedFile = { nested -> viewModel.openNestedFile(nested) }
        )
        return
    }

    // Back handling for search, category drilldown, and folder navigation
    BackHandler(enabled = searchMode || state.activeCategory != null || currentTab == AppTab.FILES) {
        when {
            searchMode -> {
                searchMode = false
                viewModel.updateSearchQuery("")
            }
            state.activeCategory != null -> viewModel.closeCategory()
            currentTab == AppTab.FILES -> {
                if (!viewModel.navigateUp()) currentTab = AppTab.OVERVIEW
            }
        }
    }

    // File actions sheet
    actionItem?.let { item ->
        val isFav = item.path in state.favorites
        ModalBottomSheet(onDismissRequest = { actionItem = null }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Text(
                    text = if (item.isDirectory) stringResource(R.string.folder_label) else Formatters.formatSize(item.sizeBytes),
                    style = TabularMetaStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                if (!item.isDirectory) {
                    SheetActionRow(
                        icon = if (isFav) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        label = stringResource(if (isFav) R.string.action_remove_favorite else R.string.action_add_favorite)
                    ) {
                        viewModel.toggleFavorite(item.path)
                        actionItem = null
                    }
                    SheetActionRow(Icons.Outlined.Share, stringResource(R.string.action_share)) {
                        viewModel.shareFile(item)
                        actionItem = null
                    }
                    SheetActionRow(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.action_open_external)) {
                        viewModel.openExternally(item)
                        actionItem = null
                    }
                }
                SheetActionRow(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.action_rename)) {
                    renameItem = item
                    actionItem = null
                }
                SheetActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(R.string.action_delete),
                    isDestructive = true
                ) {
                    deleteItem = item
                    actionItem = null
                }
            }
        }
    }

    // Create folder dialog
    if (showCreateFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text(stringResource(R.string.dialog_new_folder_title)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.dialog_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        viewModel.createFolder(name)
                        showCreateFolder = false
                    }
                ) { Text(stringResource(R.string.action_create)) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    // Rename dialog
    renameItem?.let { item ->
        var name by remember(item.path) { mutableStateOf(item.name) }
        AlertDialog(
            onDismissRequest = { renameItem = null },
            title = { Text(stringResource(R.string.dialog_rename_title)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && name != item.name,
                    onClick = {
                        viewModel.renameFile(item, name)
                        renameItem = null
                    }
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameItem = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    // Delete confirm dialog
    deleteItem?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteItem = null },
            title = { Text(stringResource(R.string.dialog_delete_title)) },
            text = { Text(stringResource(R.string.dialog_delete_message, item.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteFile(item)
                        deleteItem = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteItem = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    // Settings sheet
    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = stringResource(R.string.settings_theme),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ThemeMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ThemeMode.entries.size
                            ),
                            onClick = { viewModel.setThemeMode(mode) },
                            selected = state.themeMode == mode,
                            label = { Text(stringResource(mode.labelRes), maxLines = 1) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.settings_system_colors),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.dynamicColor,
                        onCheckedChange = { viewModel.setDynamicColor(it) }
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_hidden_files), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.settings_hidden_files_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.showHiddenFiles,
                        onCheckedChange = { viewModel.setShowHiddenFiles(it) }
                    )
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        when {
                            searchMode -> IconButton(onClick = {
                                searchMode = false
                                viewModel.updateSearchQuery("")
                            }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Закрыть поиск")
                            }
                            state.activeCategory != null -> IconButton(onClick = { viewModel.closeCategory() }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Назад")
                            }
                        }
                    },
                    title = {
                        when {
                            searchMode -> {
                                BasicTextField(
                                    value = state.searchQuery,
                                    onValueChange = { viewModel.updateSearchQuery(it) },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    decorationBox = { inner ->
                                        if (state.searchQuery.isEmpty()) {
                                            Text(
                                                "Поиск по файлам",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        inner()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            state.activeCategory != null -> {
                                Text(
                                    text = stringResource(state.activeCategory.titleRes),
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                            else -> {
                                Text(
                                    text = if (currentTab == AppTab.OVERVIEW) "OpenView" else stringResource(currentTab.labelRes),
                                    style = MaterialTheme.typography.titleLarge
                                )
                            }
                        }
                    },
                    actions = {
                        if (searchMode) {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Очистить")
                                }
                            }
                        } else {
                            if (currentTab == AppTab.RECENTS && state.recents.isNotEmpty() && state.activeCategory == null) {
                                TextButton(onClick = { viewModel.clearRecents() }) {
                                    Text(stringResource(R.string.action_clear))
                                }
                            }
                            IconButton(onClick = { searchMode = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.action_search))
                            }
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings))
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail && !searchMode && state.activeCategory == null) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            AppTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = currentTab == tab,
                                    onClick = { currentTab = tab },
                                    icon = { Icon(tab.icon, contentDescription = null) },
                                    label = { Text(stringResource(tab.labelRes), maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                if (useRail && !searchMode && state.activeCategory == null) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppTab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                    VerticalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    // Smooth tab & view transitions (restrained M3 fade + gentle slide)
                    val contentKey = when {
                        searchMode -> "search"
                        state.activeCategory != null -> "cat_${state.activeCategory.name}"
                        else -> "tab_${currentTab.name}"
                    }
                    AnimatedContent(
                        targetState = contentKey,
                        transitionSpec = {
                            val enteringTab = targetState.startsWith("tab_")
                            val exitingTab = initialState.startsWith("tab_")
                            if (enteringTab && exitingTab) {
                                val fromIdx = AppTab.entries.indexOfFirst { "tab_${it.name}" == initialState }.coerceAtLeast(0)
                                val toIdx = AppTab.entries.indexOfFirst { "tab_${it.name}" == targetState }.coerceAtLeast(0)
                                val dir = if (toIdx >= fromIdx) 1 else -1
                                (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 16 * dir })
                                    .togetherWith(
                                        fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                            slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -it / 16 * dir }
                                    )
                            } else {
                                fadeIn(tween(180, easing = FastOutSlowInEasing))
                                    .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                            }
                        },
                        label = "mainContentTransition",
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) { key ->
                        when {
                            key == "search" -> {
                                when {
                                    state.isSearching -> LoadingStateView(stringResource(R.string.search_loading))
                                    state.searchQuery.isBlank() -> EmptyStateView(
                                        icon = Icons.Outlined.Search,
                                        title = stringResource(R.string.search_empty_title),
                                        subtitle = stringResource(R.string.search_empty_subtitle)
                                    )
                                    state.searchResults.isEmpty() -> EmptyStateView(
                                        icon = Icons.Outlined.Search,
                                        title = stringResource(R.string.search_no_results_title),
                                        subtitle = stringResource(R.string.search_no_results_subtitle)
                                    )
                                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                        items(state.searchResults, key = { it.path }, contentType = { "file_row" }) { item ->
                                            FileListRow(
                                                item = item,
                                                isFavorite = item.path in state.favorites,
                                                onClick = {
                                                    if (item.isDirectory) {
                                                        searchMode = false
                                                        currentTab = AppTab.FILES
                                                    }
                                                    viewModel.openFile(item)
                                                },
                                                onMoreClick = { actionItem = item }
                                            )
                                        }
                                    }
                                }
                            }

                            key.startsWith("cat_") -> {
                                when {
                                    !state.hasAllFilesAccess -> EmptyStateView(
                                        icon = Icons.Outlined.Folder,
                                        title = stringResource(R.string.files_no_access_title),
                                        subtitle = stringResource(R.string.files_no_access_subtitle),
                                        actionLabel = stringResource(R.string.action_allow),
                                        onAction = requestAllFiles
                                    )
                                    state.isCategoryLoading -> LoadingStateView(stringResource(R.string.category_loading))
                                    state.categoryFiles.isEmpty() -> EmptyStateView(
                                        icon = Icons.Outlined.Folder,
                                        title = stringResource(R.string.category_empty_title),
                                        subtitle = stringResource(R.string.category_empty_subtitle)
                                    )
                                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                                        items(state.categoryFiles, key = { it.path }, contentType = { "file_row" }) { item ->
                                            FileListRow(
                                                item = item,
                                                isFavorite = item.path in state.favorites,
                                                onClick = { viewModel.openFile(item) },
                                                onMoreClick = { actionItem = item }
                                            )
                                        }
                                    }
                                }
                            }

                            key == "tab_OVERVIEW" -> OverviewScreen(
                                state = state,
                                onRequestAllFilesAccess = requestAllFiles,
                                onPickSystemFile = { openDocLauncher.launch(arrayOf("*/*")) },
                                onCategoryClick = { viewModel.openCategory(it) },
                                onOpenFile = { viewModel.openFile(it) },
                                onFileMore = { actionItem = it }
                            )

                            key == "tab_FILES" -> FilesScreen(
                                state = state,
                                rootPath = viewModel.repo.rootDirectory().absolutePath,
                                onRequestAllFilesAccess = requestAllFiles,
                                onPickSystemFile = { openDocLauncher.launch(arrayOf("*/*")) },
                                onNavigateToDir = { viewModel.loadDirectory(it) },
                                onSortChange = { viewModel.setSortOrder(it) },
                                onCreateFolderClick = { showCreateFolder = true },
                                onOpenFile = { viewModel.openFile(it) },
                                onFileMore = { actionItem = it }
                            )

                            key == "tab_RECENTS" -> {
                                if (state.recentItems.isEmpty()) {
                                    EmptyStateView(
                                        icon = Icons.Outlined.History,
                                        title = stringResource(R.string.recents_empty_title),
                                        subtitle = stringResource(R.string.recents_empty_subtitle)
                                    )
                                } else {
                                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                                        items(state.recentItems, key = { it.path }, contentType = { "file_row" }) { item ->
                                            FileListRow(
                                                item = item,
                                                isFavorite = item.path in state.favorites,
                                                onClick = { viewModel.openFile(item) },
                                                onMoreClick = { actionItem = item }
                                            )
                                        }
                                    }
                                }
                            }

                            key == "tab_FAVORITES" -> {
                                if (state.favoriteItems.isEmpty()) {
                                    EmptyStateView(
                                        icon = Icons.Outlined.StarBorder,
                                        title = stringResource(R.string.favorites_empty_title),
                                        subtitle = stringResource(R.string.favorites_empty_subtitle)
                                    )
                                } else {
                                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                                        items(state.favoriteItems, key = { it.path }, contentType = { "file_row" }) { item ->
                                            FileListRow(
                                                item = item,
                                                isFavorite = true,
                                                onClick = { viewModel.openFile(item) },
                                                onMoreClick = { actionItem = item }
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
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit
) {
    val tint = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val textColor = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = textColor)
    }
}
