package com.openview.app.ui.screens

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openview.app.data.model.FileCategory
import com.openview.app.data.model.FileItem
import com.openview.app.data.model.RecentEntry
import com.openview.app.data.model.SortOrder
import com.openview.app.data.model.StorageSummary
import com.openview.app.data.repo.AppPrefsStore
import com.openview.app.data.repo.FileRepository
import com.openview.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class MainUiState(
    val onboardingDone: Boolean = true,
    val hasAllFilesAccess: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val showHiddenFiles: Boolean = false,
    val sortOrder: SortOrder = SortOrder.NAME_ASC,
    val storageSummary: StorageSummary = StorageSummary(0L, 0L, 0L),
    val categoryCounts: Map<FileCategory, Int> = emptyMap(),
    val activeCategory: FileCategory? = null,
    val categoryFiles: List<FileItem> = emptyList(),
    val isCategoryLoading: Boolean = false,
    val currentDirPath: String = "",
    val directoryFiles: List<FileItem> = emptyList(),
    val isDirLoading: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<FileItem> = emptyList(),
    val isSearching: Boolean = false,
    val recents: List<RecentEntry> = emptyList(),
    val recentItems: List<FileItem> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val favoriteItems: List<FileItem> = emptyList(),
    val viewerStack: List<FileItem> = emptyList()
) {
    val activeViewerItem: FileItem?
        get() = viewerStack.lastOrNull()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val repo = FileRepository(application)
    private val prefs = AppPrefsStore(application)

    private val _state = MutableStateFlow(
        MainUiState(
            onboardingDone = prefs.isOnboardingDone(),
            hasAllFilesAccess = repo.hasAllFilesAccess(),
            themeMode = prefs.getThemeMode(),
            dynamicColor = prefs.getDynamicColor(),
            showHiddenFiles = prefs.getShowHiddenFiles(),
            sortOrder = prefs.getSortOrder(),
            storageSummary = repo.getStorageSummary(),
            currentDirPath = repo.rootDirectory().absolutePath,
            recents = prefs.getRecents(),
            favorites = prefs.getFavorites()
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    private var lastCategoryScanMs: Long = 0L

    init {
        refreshAccessAndData(forceRescan = true)
    }

    fun refreshAccessAndData(forceRescan: Boolean = false) {
        val granted = repo.hasAllFilesAccess()
        _state.update {
            it.copy(
                hasAllFilesAccess = granted,
                storageSummary = if (forceRescan || it.storageSummary.totalBytes == 0L) repo.getStorageSummary() else it.storageSummary
            )
        }
        rebuildDerivedListsAsync()
        if (granted) {
            if (forceRescan || _state.value.directoryFiles.isEmpty()) {
                loadDirectory(File(_state.value.currentDirPath))
            }
            val now = System.currentTimeMillis()
            if (forceRescan || _state.value.categoryCounts.isEmpty() || now - lastCategoryScanMs > 60_000L) {
                lastCategoryScanMs = now
                viewModelScope.launch {
                    val counts = repo.scanCategoryCounts(_state.value.showHiddenFiles)
                    _state.update { it.copy(categoryCounts = counts) }
                }
            }
        }
    }

    private fun rebuildDerivedListsAsync() {
        val recentsSnap = _state.value.recents
        val favsSnap = _state.value.favorites
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val builtRecents = recentsSnap.map { entry ->
                val f = File(entry.path)
                val size = if (f.exists()) f.length() else entry.sizeBytes
                FileItem(
                    path = entry.path,
                    name = entry.name,
                    isDirectory = false,
                    sizeBytes = size,
                    lastModified = entry.openedAt,
                    contentUriString = entry.contentUriString
                )
            }
            val builtFavs = favsSnap.mapNotNull { path ->
                val f = File(path)
                if (f.exists()) {
                    FileItem(
                        path = f.absolutePath,
                        name = f.name,
                        isDirectory = f.isDirectory,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        lastModified = f.lastModified()
                    )
                } else null
            }.sortedBy { it.name.lowercase() }
            _state.update { it.copy(recentItems = builtRecents, favoriteItems = builtFavs) }
        }
    }

    fun loadDirectory(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        _state.update { it.copy(currentDirPath = dir.absolutePath, isDirLoading = true) }
        viewModelScope.launch {
            val items = repo.listDirectory(dir, _state.value.showHiddenFiles, _state.value.sortOrder)
            _state.update { it.copy(directoryFiles = items, isDirLoading = false) }
        }
    }

    fun navigateUp(): Boolean {
        val root = repo.rootDirectory().absolutePath
        val current = _state.value.currentDirPath
        if (current == root) return false
        val parent = File(current).parentFile ?: return false
        if (parent.absolutePath.length < root.length) return false
        loadDirectory(parent)
        return true
    }

    fun openCategory(category: FileCategory) {
        _state.update { it.copy(activeCategory = category, isCategoryLoading = true, categoryFiles = emptyList()) }
        viewModelScope.launch {
            val items = repo.scanByCategory(category, _state.value.showHiddenFiles)
            _state.update { it.copy(categoryFiles = items, isCategoryLoading = false) }
        }
    }

    fun closeCategory() {
        _state.update { it.copy(activeCategory = null, categoryFiles = emptyList()) }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
        if (query.isBlank()) {
            _state.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        _state.update { it.copy(isSearching = true) }
        viewModelScope.launch {
            val results = repo.searchFiles(query, showHidden = _state.value.showHiddenFiles)
            if (_state.value.searchQuery == query) {
                _state.update { it.copy(searchResults = results, isSearching = false) }
            }
        }
    }

    fun openFile(item: FileItem) {
        if (item.isDirectory) {
            loadDirectory(File(item.path))
            return
        }
        val recents = prefs.recordRecent(
            RecentEntry(
                path = item.path,
                name = item.name,
                openedAt = System.currentTimeMillis(),
                sizeBytes = item.sizeBytes,
                contentUriString = item.contentUriString
            )
        )
        _state.update {
            it.copy(
                recents = recents,
                viewerStack = it.viewerStack + item
            )
        }
        rebuildDerivedListsAsync()
    }

    fun openNestedFile(item: FileItem) {
        _state.update { it.copy(viewerStack = it.viewerStack + item) }
    }

    fun closeViewer(): Boolean {
        val stack = _state.value.viewerStack
        if (stack.isEmpty()) return false
        _state.update { it.copy(viewerStack = stack.dropLast(1)) }
        return true
    }

    fun openIncomingUri(uri: Uri) {
        viewModelScope.launch {
            val imported = repo.importUriToCache(uri)
            if (imported != null) {
                openFile(imported)
            } else {
                Toast.makeText(getApplication(), "Не удалось открыть файл", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun toggleFavorite(path: String) {
        val updated = prefs.toggleFavorite(path)
        _state.update { it.copy(favorites = updated) }
        rebuildDerivedListsAsync()
    }

    fun clearRecents() {
        prefs.clearRecents()
        _state.update { it.copy(recents = emptyList(), recentItems = emptyList()) }
    }

    fun completeOnboarding() {
        prefs.setOnboardingDone(true)
        _state.update { it.copy(onboardingDone = true) }
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.setThemeMode(mode)
        _state.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.setDynamicColor(enabled)
        _state.update { it.copy(dynamicColor = enabled) }
    }

    fun setShowHiddenFiles(show: Boolean) {
        prefs.setShowHiddenFiles(show)
        _state.update { it.copy(showHiddenFiles = show) }
        if (_state.value.hasAllFilesAccess) {
            loadDirectory(File(_state.value.currentDirPath))
        }
    }

    fun setSortOrder(order: SortOrder) {
        prefs.setSortOrder(order)
        _state.update { it.copy(sortOrder = order) }
        if (_state.value.hasAllFilesAccess) {
            loadDirectory(File(_state.value.currentDirPath))
        }
    }

    fun createFolder(name: String) {
        val created = repo.createFolder(File(_state.value.currentDirPath), name)
        if (created != null) {
            loadDirectory(File(_state.value.currentDirPath))
        } else {
            Toast.makeText(getApplication(), "Не удалось создать папку", Toast.LENGTH_SHORT).show()
        }
    }

    fun renameFile(item: FileItem, newName: String) {
        val renamed = repo.renameFile(item.path, newName)
        if (renamed != null) {
            loadDirectory(File(_state.value.currentDirPath))
            _state.value.activeCategory?.let { openCategory(it) }
        } else {
            Toast.makeText(getApplication(), "Не удалось переименовать", Toast.LENGTH_SHORT).show()
        }
    }

    fun deleteFile(item: FileItem) {
        if (repo.deleteFile(item.path)) {
            prefs.removeRecent(item.path)
            _state.update { it.copy(recents = prefs.getRecents()) }
            loadDirectory(File(_state.value.currentDirPath))
            _state.value.activeCategory?.let { openCategory(it) }
        } else {
            Toast.makeText(getApplication(), "Не удалось удалить", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareFile(item: FileItem) {
        runCatching { repo.shareFile(File(item.path)) }
            .onFailure { Toast.makeText(getApplication(), "Не удалось поделиться", Toast.LENGTH_SHORT).show() }
    }

    fun openExternally(item: FileItem) {
        runCatching { repo.openExternally(File(item.path)) }
            .onFailure { Toast.makeText(getApplication(), "Нет приложения для этого формата", Toast.LENGTH_SHORT).show() }
    }
}
