package com.daniel.danielsmusic.data.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local persistence for pending cloud mutations and the cached remote download list.
 * Pending operations survive process death and are replayed when the app is online again.
 */
class CloudSyncStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun storedUserId(): String? = prefs.getString(KEY_USER_ID, null)

    @Synchronized
    fun ensureUser(userId: String): Boolean {
        if (prefs.getString(KEY_USER_ID, null) == userId) return false
        prefs.edit().clear().putString(KEY_USER_ID, userId).apply()
        return true
    }

    @Synchronized
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    @Synchronized
    fun isFullPushPending(): Boolean =
        prefs.getBoolean(KEY_FULL_PUSH_PENDING, false)

    @Synchronized
    fun setFullPushPending(pending: Boolean) {
        prefs.edit().putBoolean(KEY_FULL_PUSH_PENDING, pending).apply()
    }

    @Synchronized
    fun loadRemoteDownloads(): List<SyncTrackRow> = decodeRows(prefs.getString(KEY_REMOTE_DOWNLOADS, null))

    @Synchronized
    fun saveRemoteDownloads(rows: List<SyncTrackRow>) {
        prefs.edit().putString(KEY_REMOTE_DOWNLOADS, encodeRows(rows)).apply()
    }

    @Synchronized
    fun loadLastSyncedAtMs(): Long? =
        prefs.getLong(KEY_LAST_SYNCED_AT, 0L).takeIf { it > 0L }

    @Synchronized
    fun saveLastSyncedAtMs(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, timestamp).apply()
    }

    @Synchronized
    fun pendingFavoriteAdds(): List<SyncTrackRow> =
        decodeRows(prefs.getString(KEY_FAVORITE_ADDS, null))

    @Synchronized
    fun pendingFavoriteRemoves(): Set<String> =
        decodeStrings(prefs.getString(KEY_FAVORITE_REMOVES, null))

    @Synchronized
    fun pendingDownloadAdds(): List<SyncTrackRow> =
        decodeRows(prefs.getString(KEY_DOWNLOAD_ADDS, null))

    @Synchronized
    fun pendingPlaylistDirty(): Map<Long, Long> =
        decodeVersions(prefs.getString(KEY_PLAYLIST_DIRTY, null))

    @Synchronized
    fun pendingPlaylistDeleted(): Set<Long> =
        decodeLongs(prefs.getString(KEY_PLAYLIST_DELETED, null))

    @Synchronized
    fun pendingCount(): Int =
        pendingFavoriteAdds().size +
            pendingFavoriteRemoves().size +
            pendingDownloadAdds().size +
            pendingPlaylistDirty().size +
            pendingPlaylistDeleted().size

    @Synchronized
    fun queueFavoriteAdded(row: SyncTrackRow) {
        val adds = pendingFavoriteAdds()
            .filterNot { existing -> existing.trackId == row.trackId } + row
        val removes = pendingFavoriteRemoves() - row.trackId
        prefs.edit()
            .putString(KEY_FAVORITE_ADDS, encodeRows(adds))
            .putString(KEY_FAVORITE_REMOVES, encodeStrings(removes))
            .apply()
    }

    @Synchronized
    fun queueFavoriteRemoved(trackId: String) {
        val adds = pendingFavoriteAdds().filterNot { row -> row.trackId == trackId }
        val removes = pendingFavoriteRemoves() + trackId
        prefs.edit()
            .putString(KEY_FAVORITE_ADDS, encodeRows(adds))
            .putString(KEY_FAVORITE_REMOVES, encodeStrings(removes))
            .apply()
    }

    @Synchronized
    fun removeFavoriteAdded(row: SyncTrackRow) {
        val adds = pendingFavoriteAdds().toMutableList()
        val index = adds.indexOfFirst { existing -> existing == row }
        if (index >= 0) {
            adds.removeAt(index)
            prefs.edit().putString(KEY_FAVORITE_ADDS, encodeRows(adds)).apply()
        }
    }

    @Synchronized
    fun removeFavoriteRemoved(trackId: String) {
        val removes = pendingFavoriteRemoves().toMutableSet()
        if (removes.remove(trackId)) {
            prefs.edit().putString(KEY_FAVORITE_REMOVES, encodeStrings(removes)).apply()
        }
    }

    @Synchronized
    fun queueDownloadAdded(row: SyncTrackRow) {
        val adds = pendingDownloadAdds()
            .filterNot { existing -> existing.trackId == row.trackId } + row
        prefs.edit().putString(KEY_DOWNLOAD_ADDS, encodeRows(adds)).apply()
    }

    @Synchronized
    fun removeDownloadAdded(row: SyncTrackRow) {
        val adds = pendingDownloadAdds().toMutableList()
        val index = adds.indexOfFirst { existing -> existing == row }
        if (index >= 0) {
            adds.removeAt(index)
            prefs.edit().putString(KEY_DOWNLOAD_ADDS, encodeRows(adds)).apply()
        }
    }

    @Synchronized
    fun queuePlaylistDirty(playlistId: Long): Long {
        val dirty = pendingPlaylistDirty().toMutableMap()
        val version = (dirty[playlistId] ?: 0L) + 1L
        dirty[playlistId] = version
        val deleted = pendingPlaylistDeleted() - playlistId
        prefs.edit()
            .putString(KEY_PLAYLIST_DIRTY, encodeVersions(dirty))
            .putString(KEY_PLAYLIST_DELETED, encodeLongs(deleted))
            .apply()
        return version
    }

    @Synchronized
    fun clearPlaylistDirty(playlistId: Long, version: Long) {
        val dirty = pendingPlaylistDirty().toMutableMap()
        if (dirty[playlistId] == version) {
            dirty.remove(playlistId)
            prefs.edit().putString(KEY_PLAYLIST_DIRTY, encodeVersions(dirty)).apply()
        }
    }

    @Synchronized
    fun queuePlaylistDeleted(playlistId: Long) {
        val deleted = pendingPlaylistDeleted() + playlistId
        val dirty = pendingPlaylistDirty() - playlistId
        prefs.edit()
            .putString(KEY_PLAYLIST_DELETED, encodeLongs(deleted))
            .putString(KEY_PLAYLIST_DIRTY, encodeVersions(dirty))
            .apply()
    }

    @Synchronized
    fun removePlaylistDeleted(playlistId: Long) {
        val deleted = pendingPlaylistDeleted().toMutableSet()
        if (deleted.remove(playlistId)) {
            prefs.edit().putString(KEY_PLAYLIST_DELETED, encodeLongs(deleted)).apply()
        }
    }

    /**
     * Queues every local favorite, download, and playlist using the same coalescing rules
     * as normal edits. Used only for a fresh sign-in so local data is uploaded as a union.
     */
    @Synchronized
    fun enqueueFullLocal(snapshot: LocalSyncSnapshot) {
        var favoriteAdds = pendingFavoriteAdds().toMutableList()
        var favoriteRemoves = pendingFavoriteRemoves().toMutableSet()
        snapshot.favorites.forEach { row ->
            favoriteAdds.removeAll { existing -> existing.trackId == row.trackId }
            favoriteAdds.add(row)
            favoriteRemoves.remove(row.trackId)
        }

        var downloadAdds = pendingDownloadAdds().toMutableList()
        snapshot.downloads.forEach { row ->
            downloadAdds.removeAll { existing -> existing.trackId == row.trackId }
            downloadAdds.add(row)
        }

        val playlistDirty = pendingPlaylistDirty().toMutableMap()
        val playlistDeleted = pendingPlaylistDeleted().toMutableSet()
        snapshot.playlists.forEach { playlist ->
            playlistDirty[playlist.id] = (playlistDirty[playlist.id] ?: 0L) + 1L
            playlistDeleted.remove(playlist.id)
        }

        prefs.edit()
            .putString(KEY_FAVORITE_ADDS, encodeRows(favoriteAdds))
            .putString(KEY_FAVORITE_REMOVES, encodeStrings(favoriteRemoves))
            .putString(KEY_DOWNLOAD_ADDS, encodeRows(downloadAdds))
            .putString(KEY_PLAYLIST_DIRTY, encodeVersions(playlistDirty))
            .putString(KEY_PLAYLIST_DELETED, encodeLongs(playlistDeleted))
            .apply()
    }

    private fun encodeRows(rows: List<SyncTrackRow>): String {
        val array = JSONArray()
        rows.forEach { row ->
            array.put(
                JSONObject()
                    .put("track_id", row.trackId)
                    .put("title", row.title)
                    .put("artist", row.artist),
            )
        }
        return array.toString()
    }

    private fun decodeRows(raw: String?): List<SyncTrackRow> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val trackId = item.optString("track_id").trim()
                    if (trackId.isEmpty()) continue
                    add(
                        SyncTrackRow(
                            trackId = trackId,
                            title = item.optString("title").trim().ifEmpty { "Unknown title" },
                            artist = item.optString("artist").trim().ifEmpty { "Unknown artist" },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeStrings(values: Set<String>): String {
        val array = JSONArray()
        values.forEach { value -> array.put(value) }
        return array.toString()
    }

    private fun decodeStrings(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (index in 0 until array.length()) {
                    val value = array.optString(index).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun encodeVersions(versions: Map<Long, Long>): String {
        val root = JSONObject()
        versions.forEach { (playlistId, version) ->
            root.put(playlistId.toString(), version)
        }
        return root.toString()
    }

    private fun decodeVersions(raw: String?): Map<Long, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val playlistId = key.toLongOrNull() ?: continue
                    val version = root.optLong(key, 0L)
                    if (version > 0L) put(playlistId, version)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeLongs(values: Set<Long>): String {
        val array = JSONArray()
        values.forEach { value -> array.put(value) }
        return array.toString()
    }

    private fun decodeLongs(raw: String?): Set<Long> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (index in 0 until array.length()) {
                    add(array.getLong(index))
                }
            }
        }.getOrDefault(emptySet())
    }

    private companion object {
        const val PREFS_NAME = "daniels_music_cloud_sync"
        const val KEY_USER_ID = "user_id"
        const val KEY_FULL_PUSH_PENDING = "full_push_pending"
        const val KEY_REMOTE_DOWNLOADS = "remote_downloads"
        const val KEY_LAST_SYNCED_AT = "last_synced_at"
        const val KEY_FAVORITE_ADDS = "favorite_adds"
        const val KEY_FAVORITE_REMOVES = "favorite_removes"
        const val KEY_DOWNLOAD_ADDS = "download_adds"
        const val KEY_PLAYLIST_DIRTY = "playlist_dirty"
        const val KEY_PLAYLIST_DELETED = "playlist_deleted"
    }
}
