package com.daniel.danielsmusic.data.sync

data class SyncTrackRow(
    val trackId: String,
    val title: String,
    val artist: String,
)

data class SyncPlaylistRow(
    val id: Long,
    val name: String,
)

data class SyncPlaylistTrackRow(
    val playlistId: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val position: Int,
)

data class RemoteSyncSnapshot(
    val favorites: List<SyncTrackRow> = emptyList(),
    val downloads: List<SyncTrackRow> = emptyList(),
    val playlists: List<SyncPlaylistRow> = emptyList(),
    val playlistTracks: List<SyncPlaylistTrackRow> = emptyList(),
)

data class LocalSyncPlaylist(
    val id: Long,
    val name: String,
    val tracks: List<SyncTrackRow> = emptyList(),
)

data class LocalSyncSnapshot(
    val favorites: List<SyncTrackRow> = emptyList(),
    val downloads: List<SyncTrackRow> = emptyList(),
    val playlists: List<LocalSyncPlaylist> = emptyList(),
)

enum class CloudSyncStatus {
    IDLE,
    SYNCING,
    SYNCED,
    FAILED,
    NOT_CONFIGURED,
}

data class CloudSyncState(
    val status: CloudSyncStatus = CloudSyncStatus.IDLE,
    val statusMessage: String? = null,
    val pendingCount: Int = 0,
    val lastSyncedAtMs: Long? = null,
    val remoteDownloads: List<SyncTrackRow> = emptyList(),
)

data class LibraryRestoreUiState(
    val isRestoring: Boolean = false,
    val progress: Map<String, Float> = emptyMap(),
    val errors: Map<String, String> = emptyMap(),
)

class SyncException(
    message: String,
    val isNetwork: Boolean = false,
    val statusCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)
