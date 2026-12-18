package com.daniel.danielsmusic.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.songMetadataDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "daniels_music_song_metadata",
)

/**
 * Stores user-visible song metadata in DataStore: custom display names and the folders
 * the user added through the system folder picker. Original audio files are never touched.
 */
class SongMetadataStore(context: Context) {

    private val appContext = context.applicationContext

    val customNames: Flow<Map<String, String>> =
        appContext.songMetadataDataStore.data.map { preferences ->
            parseNames(preferences[KEY_CUSTOM_NAMES])
        }

    val downloadedOnlineTrackIds: Flow<Set<String>> =
        appContext.songMetadataDataStore.data.map { preferences ->
            parseList(preferences[KEY_DOWNLOADED_ONLINE_TRACKS]).toSet()
        }

    val downloadedOnlineTracks: Flow<List<OnlineTrack>> =
        appContext.songMetadataDataStore.data.map { preferences ->
            parseOnlineTracks(preferences[KEY_DOWNLOADED_ONLINE_TRACK_DETAILS])
        }

    /** Deezer tracks that were played/favorited so likes and playlists can show them offline. */
    val savedOnlineTracks: Flow<List<OnlineTrack>> =
        appContext.songMetadataDataStore.data.map { preferences ->
            parseOnlineTracks(preferences[KEY_SAVED_ONLINE_TRACKS])
        }

    suspend fun loadFolderUris(): List<String> =
        parseList(appContext.songMetadataDataStore.data.first()[KEY_FOLDER_URIS])

    suspend fun addFolderUri(uri: String) {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return
        appContext.songMetadataDataStore.edit { preferences ->
            val current = parseList(preferences[KEY_FOLDER_URIS])
            if (trimmed !in current) {
                preferences[KEY_FOLDER_URIS] = encodeList(current + trimmed)
            }
        }
    }

    suspend fun markOnlineTrackDownloaded(trackId: String) {
        val trimmed = trackId.trim()
        if (trimmed.isEmpty()) return
        appContext.songMetadataDataStore.edit { preferences ->
            val current = parseList(preferences[KEY_DOWNLOADED_ONLINE_TRACKS])
            if (trimmed !in current) {
                preferences[KEY_DOWNLOADED_ONLINE_TRACKS] = encodeList(current + trimmed)
            }
        }
    }

    suspend fun saveDownloadedOnlineTrack(track: OnlineTrack) {
        if (track.id.isBlank()) return
        appContext.songMetadataDataStore.edit { preferences ->
            val current = parseOnlineTracks(
                preferences[KEY_DOWNLOADED_ONLINE_TRACK_DETAILS],
            )
            val updated = listOf(track) + current.filterNot { existing ->
                existing.id == track.id
            }
            preferences[KEY_DOWNLOADED_ONLINE_TRACK_DETAILS] =
                encodeOnlineTracks(updated)
        }
    }

    suspend fun saveOnlineTrack(track: OnlineTrack) {
        if (track.id.isBlank()) return
        appContext.songMetadataDataStore.edit { preferences ->
            val current = parseOnlineTracks(preferences[KEY_SAVED_ONLINE_TRACKS])
            val updated = listOf(track) + current.filterNot { existing ->
                existing.id == track.id
            }
            preferences[KEY_SAVED_ONLINE_TRACKS] = encodeOnlineTracks(updated)
        }
    }

    suspend fun setCustomName(songUri: String, customName: String?) {
        if (songUri.isEmpty()) return
        appContext.songMetadataDataStore.edit { preferences ->
            val current = parseNames(preferences[KEY_CUSTOM_NAMES])
            val trimmed = customName?.trim().orEmpty()
            val updated = if (trimmed.isEmpty()) {
                current - songUri
            } else {
                current + (songUri to trimmed)
            }
            if (updated.isEmpty()) {
                preferences[KEY_CUSTOM_NAMES] = "{}"
            } else {
                preferences[KEY_CUSTOM_NAMES] = encodeNames(updated)
            }
        }
    }

    private fun parseOnlineTracks(raw: String?): List<OnlineTrack> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val tracks = ArrayList<OnlineTrack>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                if (id.isEmpty()) continue
                val track = OnlineTrack(
                    id = id,
                    name = item.optString("name").trim().ifEmpty { "Unknown title" },
                    artistName = item.optString("artistName").trim()
                        .ifEmpty { "Unknown artist" },
                    albumName = item.optString("albumName").trim().ifEmpty { "Single" },
                    durationMs = item.optLong("durationMs", 0L).coerceAtLeast(0L),
                    audioUrl = item.optString("audioUrl").trim(),
                    downloadUrl = item.nullableString("downloadUrl"),
                    licenseCcurl = item.nullableString("licenseCcurl"),
                    imageUrl = item.nullableString("imageUrl"),
                    localUri = item.nullableString("localUri"),
                    sourceLabel = item.nullableString("sourceLabel"),
                    downloadUserAgent = item.nullableString("downloadUserAgent"),
                    downloadReferer = item.nullableString("downloadReferer"),
                )
                if (tracks.none { existing -> existing.id == track.id }) {
                    tracks.add(track)
                }
            }
            tracks
        }.getOrDefault(emptyList())
    }

    private fun encodeOnlineTracks(tracks: List<OnlineTrack>): String {
        val array = JSONArray()
        tracks.forEach { track ->
            array.put(
                JSONObject()
                    .put("id", track.id)
                    .put("name", track.name)
                    .put("artistName", track.artistName)
                    .put("albumName", track.albumName)
                    .put("durationMs", track.durationMs)
                    .put("audioUrl", track.audioUrl)
                    .put("downloadUrl", track.downloadUrl ?: JSONObject.NULL)
                    .put("licenseCcurl", track.licenseCcurl ?: JSONObject.NULL)
                    .put("imageUrl", track.imageUrl ?: JSONObject.NULL)
                    .put("localUri", track.localUri ?: JSONObject.NULL)
                    .put("sourceLabel", track.sourceLabel ?: JSONObject.NULL)
                    .put("downloadUserAgent", track.downloadUserAgent ?: JSONObject.NULL)
                    .put("downloadReferer", track.downloadReferer ?: JSONObject.NULL),
            )
        }
        return array.toString()
    }

    private fun JSONObject.nullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).trim().takeIf { it.isNotEmpty() }
    }

    private fun parseNames(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = root.optString(key).trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) {
                        put(key, value)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeNames(names: Map<String, String>): String {
        val root = JSONObject()
        names.forEach { (uri, name) -> root.put(uri, name) }
        return root.toString()
    }

    private fun parseList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val value = array.optString(index).trim()
                    if (value.isNotEmpty() && value !in this) {
                        add(value)
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeList(values: List<String>): String {
        val array = JSONArray()
        values.forEach { value -> array.put(value) }
        return array.toString()
    }

    private companion object {
        val KEY_CUSTOM_NAMES = stringPreferencesKey("custom_song_names")
        val KEY_FOLDER_URIS = stringPreferencesKey("music_folder_uris")
        val KEY_DOWNLOADED_ONLINE_TRACKS = stringPreferencesKey("downloaded_online_tracks")
        val KEY_DOWNLOADED_ONLINE_TRACK_DETAILS =
            stringPreferencesKey("downloaded_online_track_details")
        val KEY_SAVED_ONLINE_TRACKS = stringPreferencesKey("saved_online_tracks")
    }
}
