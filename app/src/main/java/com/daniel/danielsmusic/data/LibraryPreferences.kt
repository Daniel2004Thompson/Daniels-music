package com.daniel.danielsmusic.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class SortMode(val label: String) {
    TITLE("Title"),
    ARTIST("Artist"),
    ALBUM("Album"),
    DURATION("Duration"),
    RECENTLY_ADDED("Recently added"),
}

enum class LibraryFilter(val label: String) {
    ALL("All songs"),
    FAVORITES("Favorites"),
    ONLINE("Daniels Music Search"),
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light"),
}

/**
 * Small SharedPreferences-backed store for user preferences: favorites, playlists,
 * sorting, theme, playback speed, and filter selection.
 */
class LibraryPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("daniels_music_preferences", Context.MODE_PRIVATE)

    fun loadFavoriteIds(): Set<Long> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun saveFavoriteIds(ids: Set<Long>) {
        prefs.edit()
            .putStringSet(KEY_FAVORITES, ids.map { it.toString() }.toSet())
            .apply()
    }

    fun loadSortMode(): SortMode =
        prefs.getString(KEY_SORT_MODE, null)
            ?.let { value -> SortMode.entries.firstOrNull { it.name == value } }
            ?: SortMode.TITLE

    fun saveSortMode(mode: SortMode) {
        prefs.edit().putString(KEY_SORT_MODE, mode.name).apply()
    }

    fun loadLibraryFilter(): LibraryFilter =
        prefs.getString(KEY_FILTER, null)
            ?.let { value ->
                LibraryFilter.entries.firstOrNull { filter ->
                    filter.name == value && filter != LibraryFilter.ONLINE
                }
            }
            ?: LibraryFilter.ALL

    fun saveLibraryFilter(filter: LibraryFilter) {
        prefs.edit().putString(KEY_FILTER, filter.name).apply()
    }

    fun loadThemeMode(): ThemeMode =
        prefs.getString(KEY_THEME_MODE, null)
            ?.let { value -> ThemeMode.entries.firstOrNull { it.name == value } }
            ?: ThemeMode.DARK

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    // Brand colors are the default; dynamic (wallpaper) color is opt-in.
    fun loadDynamicColor(): Boolean = prefs.getBoolean(KEY_DYNAMIC_COLOR, false)

    fun saveDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }

    fun loadPlaybackSpeed(): Float =
        prefs.getFloat(KEY_PLAYBACK_SPEED, 1f).coerceIn(0.5f, 2f)

    fun savePlaybackSpeed(speed: Float) {
        prefs.edit().putFloat(KEY_PLAYBACK_SPEED, speed).apply()
    }

    fun loadPlaylists(): List<Playlist> {
        val raw = prefs.getString(KEY_PLAYLISTS, null) ?: return emptyList()
        return runCatching {
            val root = JSONArray(raw)
            buildList {
                for (index in 0 until root.length()) {
                    val item = root.getJSONObject(index)
                    val ids = item.optJSONArray("songIds") ?: JSONArray()
                    val songIds = buildList {
                        for (idIndex in 0 until ids.length()) {
                            add(ids.getLong(idIndex))
                        }
                    }
                    add(
                        Playlist(
                            id = item.getLong("id"),
                            name = item.getString("name"),
                            songIds = songIds,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePlaylists(playlists: List<Playlist>) {
        val root = JSONArray()
        playlists.forEach { playlist ->
            val ids = JSONArray()
            playlist.songIds.forEach { id -> ids.put(id) }
            root.put(
                JSONObject()
                    .put("id", playlist.id)
                    .put("name", playlist.name)
                    .put("songIds", ids),
            )
        }
        prefs.edit().putString(KEY_PLAYLISTS, root.toString()).apply()
    }

    private companion object {
        const val KEY_FAVORITES = "favorite_ids"
        const val KEY_SORT_MODE = "sort_mode"
        const val KEY_FILTER = "library_filter"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_DYNAMIC_COLOR = "dynamic_color"
        const val KEY_PLAYBACK_SPEED = "playback_speed"
        const val KEY_PLAYLISTS = "playlists"
    }
}
