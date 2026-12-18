package com.daniel.danielsmusic.data.sync

import android.content.Context
import android.util.Log
import com.daniel.danielsmusic.data.OnlineTrack
import com.daniel.danielsmusic.data.auth.AuthUser
import com.daniel.danielsmusic.data.auth.NeonAuthRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Applies a merged remote snapshot to local state. Implementations must union data
 * (never delete local rows because a remote row is absent).
 */
interface CloudSyncBridge {
    fun buildLocalSyncSnapshot(): LocalSyncSnapshot

    fun applyRemoteSyncSnapshot(snapshot: RemoteSyncSnapshot)
}

/**
 * Coordinates pending local mutations with the Neon Data API. Network failures never
 * discard local data; failed pending operations remain queued and are retried later.
 */
class CloudSyncManager(
    context: Context,
    private val scope: CoroutineScope,
    private val authRepository: NeonAuthRepository,
    private val bridge: CloudSyncBridge,
) {
    private val store = CloudSyncStore(context.applicationContext)
    private val api = NeonDataApiRepository(authRepository)
    private val _state = MutableStateFlow(
        CloudSyncState(
            pendingCount = store.pendingCount(),
            lastSyncedAtMs = store.loadLastSyncedAtMs(),
            remoteDownloads = store.loadRemoteDownloads(),
        ),
    )
    val state: StateFlow<CloudSyncState> = _state.asStateFlow()

    private var currentUser: AuthUser? = null
    private var activeJob: Job? = null
    private var retryJob: Job? = null
    private var rerunRequested = false
    private var pendingFullPush = false

    /**
     * Called when auth state changes. [freshSignIn] is true only for an explicit sign-in,
     * which pushes all pre-existing local data as a union before pulling remote data.
     */
    fun bindUser(user: AuthUser?, freshSignIn: Boolean) {
        if (user == null) {
            val hadUser = currentUser != null || store.storedUserId() != null
            currentUser = null
            activeJob?.cancel()
            activeJob = null
            retryJob?.cancel()
            retryJob = null
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            if (hadUser) store.clearAll()
            _state.value = CloudSyncState()
            return
        }

        val previous = currentUser
        val userChanged = previous?.id != user.id
        currentUser = user
        store.ensureUser(user.id)
        if (!api.isConfigured) {
            activeJob?.cancel()
            activeJob = null
            retryJob?.cancel()
            retryJob = null
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            _state.value = CloudSyncState(
                status = CloudSyncStatus.NOT_CONFIGURED,
                statusMessage = "Cloud sync isn't configured in this build.",
            )
            return
        }

        _state.update { state ->
            state.copy(
                pendingCount = store.pendingCount(),
                lastSyncedAtMs = store.loadLastSyncedAtMs(),
                remoteDownloads = store.loadRemoteDownloads(),
            )
        }

        if (userChanged || freshSignIn) {
            activeJob?.cancel()
            activeJob = null
            retryJob?.cancel()
            retryJob = null
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            triggerSync(fullPush = freshSignIn || store.isFullPushPending())
        }
    }

    fun queueFavoriteAdded(track: OnlineTrack) {
        queueFavoriteAdded(
            SyncTrackRow(
                trackId = track.id,
                title = track.name,
                artist = track.artistName,
            ),
        )
    }

    fun queueFavoriteAdded(row: SyncTrackRow) {
        val user = currentUser ?: return
        if (!api.isConfigured) return
        store.ensureUser(user.id)
        store.queueFavoriteAdded(row)
        updatePendingAndTrigger()
    }

    fun queueFavoriteRemoved(trackId: String) {
        val user = currentUser ?: return
        if (!api.isConfigured || trackId.isBlank()) return
        store.ensureUser(user.id)
        store.queueFavoriteRemoved(trackId)
        updatePendingAndTrigger()
    }

    fun queueDownloadAdded(track: OnlineTrack) {
        val user = currentUser ?: return
        if (!api.isConfigured) return
        store.ensureUser(user.id)
        store.queueDownloadAdded(
            SyncTrackRow(
                trackId = track.id,
                title = track.name,
                artist = track.artistName,
            ),
        )
        updatePendingAndTrigger()
    }

    fun queuePlaylistDirty(playlistId: Long) {
        val user = currentUser ?: return
        if (!api.isConfigured) return
        store.ensureUser(user.id)
        store.queuePlaylistDirty(playlistId)
        updatePendingAndTrigger()
    }

    fun queuePlaylistDeleted(playlistId: Long) {
        val user = currentUser ?: return
        if (!api.isConfigured) return
        store.ensureUser(user.id)
        store.queuePlaylistDeleted(playlistId)
        updatePendingAndTrigger()
    }

    fun retryNow() {
        if (currentUser == null || !api.isConfigured) return
        retryJob?.cancel()
        retryJob = null
        triggerSync(fullPush = false)
    }

    fun hasPendingPlaylistChange(playlistId: Long): Boolean =
        store.pendingPlaylistDirty().containsKey(playlistId)

    private fun updatePendingAndTrigger() {
        _state.update { it.copy(pendingCount = store.pendingCount()) }
        triggerSync(fullPush = false)
    }

    private fun triggerSync(fullPush: Boolean) {
        if (currentUser == null || !api.isConfigured) return
        if (fullPush) {
            pendingFullPush = true
            store.setFullPushPending(true)
        }
        if (activeJob?.isActive == true) {
            rerunRequested = true
            return
        }
        retryJob?.cancel()
        retryJob = null
        activeJob = scope.launch {
            runSyncLoop()
        }
    }

    private suspend fun runSyncLoop() {
        while (true) {
            rerunRequested = false
            val fullPush = pendingFullPush || store.isFullPushPending()
            if (fullPush) pendingFullPush = true
            val success = performSync(fullPush)
            if (currentUser == null) return
            if (!success) {
                // Keep the full-push marker set so retries union remote data
                // before replacing any playlist tracks.
                scheduleRetry()
                return
            }
            if (fullPush) {
                pendingFullPush = false
                store.setFullPushPending(false)
            }
            if (!rerunRequested) return
        }
    }

    private suspend fun performSync(fullPush: Boolean): Boolean {
        val userId = currentUser?.id ?: return false
        return try {
            _state.update { state ->
                state.copy(status = CloudSyncStatus.SYNCING, statusMessage = null)
            }
            store.ensureUser(userId)
            if (fullPush) {
                // Union remote data into the local snapshot first. Playlist track sync
                // replaces the remote rows for a playlist, so building the snapshot
                // before applying the remote side would drop tracks added elsewhere.
                val remoteBeforePush = api.pullAll()
                ensureUserStillActive(userId)
                bridge.applyRemoteSyncSnapshot(filterPendingRemote(remoteBeforePush))
                publishRemoteDownloads(remoteBeforePush.downloads)
                store.enqueueFullLocal(bridge.buildLocalSyncSnapshot())
                updatePendingCount()
            }
            flushPending(userId)
            ensureUserStillActive(userId)
            val remote = api.pullAll()
            ensureUserStillActive(userId)

            val filtered = filterPendingRemote(remote)
            bridge.applyRemoteSyncSnapshot(filtered)
            publishRemoteDownloads(remote.downloads)
            val now = System.currentTimeMillis()
            store.saveLastSyncedAtMs(now)
            _state.update { state ->
                state.copy(
                    status = CloudSyncStatus.SYNCED,
                    statusMessage = null,
                    pendingCount = store.pendingCount(),
                    lastSyncedAtMs = now,
                    remoteDownloads = remote.downloads,
                )
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cloud sync failed", e)
            if (currentUser != null) {
                _state.update { state ->
                    state.copy(
                        status = CloudSyncStatus.FAILED,
                        statusMessage = SYNC_FAILED_MESSAGE,
                        pendingCount = store.pendingCount(),
                    )
                }
            }
            false
        }
    }

    private fun filterPendingRemote(remote: RemoteSyncSnapshot): RemoteSyncSnapshot {
        val pendingFavoriteRemoves = store.pendingFavoriteRemoves()
        val pendingPlaylistDeletes = store.pendingPlaylistDeleted()
        val pendingPlaylistEdits = store.pendingPlaylistDirty().keys
        return remote.copy(
            favorites = remote.favorites.filterNot { row ->
                row.trackId in pendingFavoriteRemoves
            },
            playlists = remote.playlists.filterNot { row ->
                row.id in pendingPlaylistDeletes || row.id in pendingPlaylistEdits
            },
            playlistTracks = remote.playlistTracks.filterNot { row ->
                row.playlistId in pendingPlaylistDeletes ||
                    row.playlistId in pendingPlaylistEdits
            },
        )
    }

    private suspend fun flushPending(userId: String) {
        // Deleted playlists first.
        for (playlistId in store.pendingPlaylistDeleted()) {
            ensureUserStillActive(userId)
            api.deletePlaylist(playlistId)
            ensureUserStillActive(userId)
            store.removePlaylistDeleted(playlistId)
            updatePendingCount()
        }

        // Dirty playlists: upload name then replace the ordered track rows.
        val dirtyPlaylists = store.pendingPlaylistDirty().entries.toList()
        for ((playlistId, version) in dirtyPlaylists) {
            ensureUserStillActive(userId)
            val currentVersion = store.pendingPlaylistDirty()[playlistId] ?: continue
            val playlist = bridge.buildLocalSyncSnapshot()
                .playlists
                .firstOrNull { playlist -> playlist.id == playlistId }
            if (playlist == null) {
                store.clearPlaylistDirty(playlistId, currentVersion)
                continue
            }
            api.upsertPlaylist(playlist.id, playlist.name)
            ensureUserStillActive(userId)
            api.replacePlaylistTracks(
                playlistId = playlist.id,
                rows = playlist.tracks.mapIndexed { index, row ->
                    SyncPlaylistTrackRow(
                        playlistId = playlist.id,
                        trackId = row.trackId,
                        title = row.title,
                        artist = row.artist,
                        position = index,
                    )
                },
            )
            ensureUserStillActive(userId)
            // Clear only the version we uploaded. A newer local edit during the network
            // call keeps its higher version queued and triggers the next sync pass.
            store.clearPlaylistDirty(playlistId, version)
            updatePendingCount()
        }

        // Favorite removals before additions so an unfavorite/refavorite sequence is ordered.
        for (trackId in store.pendingFavoriteRemoves()) {
            ensureUserStillActive(userId)
            api.deleteFavorite(trackId)
            ensureUserStillActive(userId)
            store.removeFavoriteRemoved(trackId)
            updatePendingCount()
        }
        for (row in store.pendingFavoriteAdds()) {
            ensureUserStillActive(userId)
            api.pushFavorite(row)
            ensureUserStillActive(userId)
            store.removeFavoriteAdded(row)
            updatePendingCount()
        }

        for (row in store.pendingDownloadAdds()) {
            ensureUserStillActive(userId)
            api.pushDownload(row)
            ensureUserStillActive(userId)
            store.removeDownloadAdded(row)
            updatePendingCount()
        }
    }

    private fun ensureUserStillActive(userId: String) {
        if (currentUser?.id != userId) {
            throw CancellationException("Account session changed")
        }
    }

    private fun updatePendingCount() {
        _state.update { state -> state.copy(pendingCount = store.pendingCount()) }
    }

    private fun publishRemoteDownloads(rows: List<SyncTrackRow>) {
        store.saveRemoteDownloads(rows)
        _state.update { state -> state.copy(remoteDownloads = rows) }
    }

    private fun scheduleRetry() {
        if (currentUser == null) return
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(RETRY_DELAY_MS)
            if (currentUser != null) triggerSync(fullPush = false)
        }
    }

    private companion object {
        const val TAG = "DanielsMusicSync"
        const val SYNC_FAILED_MESSAGE = "Sync failed, will retry"
        const val RETRY_DELAY_MS = 30_000L
    }
}
