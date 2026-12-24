package com.openview.app.data.repo

import android.content.Context
import android.content.SharedPreferences
import com.openview.app.data.model.RecentEntry
import com.openview.app.data.model.SortOrder
import com.openview.app.ui.theme.ThemeMode
import org.json.JSONArray
import org.json.JSONObject

class AppPrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("openview_prefs", Context.MODE_PRIVATE)

    fun isOnboardingDone(): Boolean = prefs.getBoolean(KEY_ONBOARDING_DONE, false)

    fun setOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_DONE, done).apply()
    }

    fun getThemeMode(): ThemeMode {
        val raw = prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        return runCatching { ThemeMode.valueOf(raw) }.getOrDefault(ThemeMode.SYSTEM)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    fun getDynamicColor(): Boolean = prefs.getBoolean(KEY_DYNAMIC_COLOR, false)

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    fun getShowHiddenFiles(): Boolean = prefs.getBoolean(KEY_SHOW_HIDDEN, false)

    fun setShowHiddenFiles(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_HIDDEN, show).apply()
    }

    fun getSortOrder(): SortOrder {
        val raw = prefs.getString(KEY_SORT, SortOrder.NAME_ASC.name) ?: SortOrder.NAME_ASC.name
        return runCatching { SortOrder.valueOf(raw) }.getOrDefault(SortOrder.NAME_ASC)
    }

    fun setSortOrder(order: SortOrder) {
        prefs.edit().putString(KEY_SORT, order.name).apply()
    }

    fun getFavorites(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()

    fun toggleFavorite(path: String): Set<String> {
        val current = getFavorites().toMutableSet()
        if (!current.add(path)) current.remove(path)
        prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        return current
    }

    fun getRecents(): List<RecentEntry> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        RecentEntry(
                            path = obj.getString("path"),
                            name = obj.getString("name"),
                            openedAt = obj.optLong("openedAt", 0L),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            contentUriString = obj.optString("uri").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun recordRecent(entry: RecentEntry): List<RecentEntry> {
        val updated = buildList {
            add(entry)
            addAll(getRecents().filterNot { it.path == entry.path })
        }.take(MAX_RECENTS)
        saveRecents(updated)
        return updated
    }

    fun removeRecent(path: String): List<RecentEntry> {
        val updated = getRecents().filterNot { it.path == path }
        saveRecents(updated)
        return updated
    }

    fun clearRecents() {
        prefs.edit().remove(KEY_RECENTS).apply()
    }

    fun getReadingPosition(path: String): Int =
        prefs.getInt(KEY_POS_PREFIX + path.hashCode(), 0)

    fun setReadingPosition(path: String, index: Int) {
        prefs.edit().putInt(KEY_POS_PREFIX + path.hashCode(), index.coerceAtLeast(0)).apply()
    }

    private fun saveRecents(list: List<RecentEntry>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("path", item.path)
                    put("name", item.name)
                    put("openedAt", item.openedAt)
                    put("sizeBytes", item.sizeBytes)
                    item.contentUriString?.let { put("uri", it) }
                }
            )
        }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val KEY_SHOW_HIDDEN = "show_hidden"
        private const val KEY_SORT = "sort_order"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_RECENTS = "recents_json"
        private const val KEY_POS_PREFIX = "read_pos_"
        private const val MAX_RECENTS = 40
    }
}
