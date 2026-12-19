import Combine
import Foundation

/// Applies a merged remote snapshot to local state. Implementations must union
/// data and never delete local rows because a remote row is absent.
protocol CloudSyncBridge: AnyObject {
    func buildLocalSyncSnapshot() -> LocalSyncSnapshot
    func applyRemoteSyncSnapshot(_ snapshot: RemoteSyncSnapshot, pendingPlaylistIds: Set<Int64>)
}

/// Coordinates pending local mutations with the Neon Data API. Network failures
/// never discard local data; failed pending operations remain queued for retry.
final class CloudSyncManager: ObservableObject {
    @Published private(set) var state: CloudSyncState

    private let authRepository: NeonAuthRepository
    private let api: NeonDataApiRepository
    private weak var bridge: CloudSyncBridge?
    private let store: CloudSyncStore

    private var currentUser: AuthUser?
    private var activeTask: Task<Void, Never>?
    private var retryTask: Task<Void, Never>?
    private var syncRunId = 0
    private var rerunRequested = false
    private var pendingFullPush = false

    private static let retryDelayNanoseconds: UInt64 = 30_000_000_000

    init(authRepository: NeonAuthRepository, bridge: CloudSyncBridge?) {
        self.authRepository = authRepository
        self.bridge = bridge
        api = NeonDataApiRepository(authRepository: authRepository)
        let store = CloudSyncStore()
        self.store = store
        state = CloudSyncState(
            status: .idle,
            statusMessage: nil,
            pendingCount: store.pendingCount(),
            lastSyncedAtMs: store.loadLastSyncedAtMs(),
            remoteDownloads: store.loadRemoteDownloads()
        )
    }

    // MARK: - Queue mutations (callable from any thread)

    func queueFavoriteAdded(_ track: OnlineTrack) {
        let row = SyncTrackRow(
            trackId: String(track.id),
            title: track.title,
            artist: track.artist
        )
        Task { @MainActor [weak self] in
            self?.enqueueFavoriteAdded(row)
        }
    }

    func queueFavoriteAdded(_ row: SyncTrackRow) {
        Task { @MainActor [weak self] in
            self?.enqueueFavoriteAdded(row)
        }
    }

    func queueFavoriteRemoved(trackId: String) {
        Task { @MainActor [weak self] in
            self?.enqueueFavoriteRemoved(trackId)
        }
    }

    func queueDownloadAdded(_ track: OnlineTrack) {
        let row = SyncTrackRow(
            trackId: String(track.id),
            title: track.title,
            artist: track.artist
        )
        Task { @MainActor [weak self] in
            self?.enqueueDownloadAdded(row)
        }
    }

    func queuePlaylistDirty(playlistId: Int64) {
        Task { @MainActor [weak self] in
            self?.enqueuePlaylistDirty(playlistId)
        }
    }

    func queuePlaylistDeleted(playlistId: Int64) {
        Task { @MainActor [weak self] in
            self?.enqueuePlaylistDeleted(playlistId)
        }
    }

    // MARK: - Auth binding

    @MainActor
    func bindUser(_ user: AuthUser?, freshSignIn: Bool) {
        if user == nil {
            let hadUser = currentUser != nil || store.storedUserId() != nil
            currentUser = nil
            cancelTasks()
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            if hadUser {
                store.clearAll()
            }
            state = CloudSyncState()
            return
        }

        guard let user = user else { return }
        let previous = currentUser
        let userChanged = previous?.id != user.id
        currentUser = user
        _ = store.ensureUser(user.id)

        if !api.isConfigured {
            cancelTasks()
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            state = CloudSyncState(
                status: .notConfigured,
                statusMessage: "Cloud sync isn't configured in this build.",
                pendingCount: store.pendingCount(),
                lastSyncedAtMs: store.loadLastSyncedAtMs(),
                remoteDownloads: store.loadRemoteDownloads()
            )
            return
        }

        var updated = state
        updated.pendingCount = store.pendingCount()
        updated.lastSyncedAtMs = store.loadLastSyncedAtMs()
        updated.remoteDownloads = store.loadRemoteDownloads()
        state = updated

        if userChanged || freshSignIn {
            cancelTasks()
            rerunRequested = false
            pendingFullPush = false
            api.clearTokenCache()
            triggerSync(fullPush: freshSignIn || store.isFullPushPending())
        }
    }

    @MainActor
    func retryNow() {
        guard currentUser != nil, api.isConfigured else { return }
        retryTask?.cancel()
        retryTask = nil
        triggerSync(fullPush: false)
    }

    // MARK: - Pending mutation handlers

    @MainActor
    private func enqueueFavoriteAdded(_ row: SyncTrackRow) {
        guard let user = currentUser, api.isConfigured, !row.trackId.isEmpty else { return }
        _ = store.ensureUser(user.id)
        store.queueFavoriteAdded(row)
        updatePendingAndTrigger()
    }

    @MainActor
    private func enqueueFavoriteRemoved(_ trackId: String) {
        guard let user = currentUser, api.isConfigured, !trackId.isEmpty else { return }
        _ = store.ensureUser(user.id)
        store.queueFavoriteRemoved(trackId)
        updatePendingAndTrigger()
    }

    @MainActor
    private func enqueueDownloadAdded(_ row: SyncTrackRow) {
        guard let user = currentUser, api.isConfigured, !row.trackId.isEmpty else { return }
        _ = store.ensureUser(user.id)
        store.queueDownloadAdded(row)
        updatePendingAndTrigger()
    }

    @MainActor
    private func enqueuePlaylistDirty(_ playlistId: Int64) {
        guard let user = currentUser, api.isConfigured else { return }
        _ = store.ensureUser(user.id)
        store.queuePlaylistDirty(playlistId)
        updatePendingAndTrigger()
    }

    @MainActor
    private func enqueuePlaylistDeleted(_ playlistId: Int64) {
        guard let user = currentUser, api.isConfigured else { return }
        _ = store.ensureUser(user.id)
        store.queuePlaylistDeleted(playlistId)
        updatePendingAndTrigger()
    }

    @MainActor
    private func updatePendingAndTrigger() {
        var updated = state
        updated.pendingCount = store.pendingCount()
        state = updated
        triggerSync(fullPush: false)
    }

    // MARK: - Sync engine

    @MainActor
    private func cancelTasks() {
        activeTask?.cancel()
        activeTask = nil
        retryTask?.cancel()
        retryTask = nil
        syncRunId += 1
    }

    @MainActor
    private func triggerSync(fullPush: Bool) {
        guard currentUser != nil, api.isConfigured else { return }
        if fullPush {
            pendingFullPush = true
            store.setFullPushPending(true)
        }
        if activeTask != nil {
            rerunRequested = true
            return
        }
        retryTask?.cancel()
        retryTask = nil
        syncRunId += 1
        let runId = syncRunId
        activeTask = Task { @MainActor [weak self] in
            guard let self = self else { return }
            await self.runSyncLoop(runId: runId)
            if self.syncRunId == runId {
                self.activeTask = nil
            }
        }
    }

    @MainActor
    private func runSyncLoop(runId: Int) async {
        while true {
            rerunRequested = false
            let fullPush = pendingFullPush || store.isFullPushPending()
            if fullPush {
                pendingFullPush = true
            }
            let success = await performSync(fullPush: fullPush)
            if Task.isCancelled || syncRunId != runId || currentUser == nil {
                return
            }
            if !success {
                scheduleRetry()
                return
            }
            if fullPush {
                pendingFullPush = false
                store.setFullPushPending(false)
            }
            if !rerunRequested {
                return
            }
        }
    }

    @MainActor
    private func performSync(fullPush: Bool) async -> Bool {
        guard let userId = currentUser?.id else { return false }
        do {
            var syncing = state
            syncing.status = .syncing
            syncing.statusMessage = nil
            state = syncing
            _ = store.ensureUser(userId)

            if fullPush {
                let remoteBeforePush = try await api.pullAll()
                try ensureActive(userId)
                let pendingPlaylistIds = Set(store.pendingPlaylistDirty().keys)
                bridge?.applyRemoteSyncSnapshot(
                    filterPendingRemote(remoteBeforePush),
                    pendingPlaylistIds: pendingPlaylistIds
                )
                publishRemoteDownloads(remoteBeforePush.downloads)
                if let snapshot = bridge?.buildLocalSyncSnapshot() {
                    store.enqueueFullLocal(snapshot)
                }
                updatePendingCount()
            }

            try await flushPending(userId: userId)
            try ensureActive(userId)
            let remote = try await api.pullAll()
            try ensureActive(userId)

            let filtered = filterPendingRemote(remote)
            let pendingPlaylistIds = Set(store.pendingPlaylistDirty().keys)
            bridge?.applyRemoteSyncSnapshot(filtered, pendingPlaylistIds: pendingPlaylistIds)
            publishRemoteDownloads(remote.downloads)
            let now = currentMillis()
            store.saveLastSyncedAtMs(now)
            state = CloudSyncState(
                status: .synced,
                statusMessage: nil,
                pendingCount: store.pendingCount(),
                lastSyncedAtMs: now,
                remoteDownloads: remote.downloads
            )
            return true
        } catch is CancellationError {
            return false
        } catch {
            if Task.isCancelled || currentUser?.id != userId {
                return false
            }
            var failed = state
            failed.status = .failed
            failed.statusMessage = "Sync failed, will retry"
            failed.pendingCount = store.pendingCount()
            state = failed
            return false
        }
    }

    @MainActor
    private func filterPendingRemote(_ remote: RemoteSyncSnapshot) -> RemoteSyncSnapshot {
        let pendingFavoriteRemoves = store.pendingFavoriteRemoves()
        let pendingPlaylistDeletes = store.pendingPlaylistDeleted()
        let pendingPlaylistEdits = Set(store.pendingPlaylistDirty().keys)
        var filtered = remote
        filtered.favorites = remote.favorites.filter { !pendingFavoriteRemoves.contains($0.trackId) }
        filtered.playlists = remote.playlists.filter {
            !pendingPlaylistDeletes.contains($0.id) && !pendingPlaylistEdits.contains($0.id)
        }
        filtered.playlistTracks = remote.playlistTracks.filter {
            !pendingPlaylistDeletes.contains($0.playlistId) && !pendingPlaylistEdits.contains($0.playlistId)
        }
        return filtered
    }

    @MainActor
    private func flushPending(userId: String) async throws {
        let deletedPlaylists = store.pendingPlaylistDeleted().sorted()
        for playlistId in deletedPlaylists {
            try ensureActive(userId)
            try await api.deletePlaylist(playlistId: playlistId)
            try ensureActive(userId)
            store.removePlaylistDeleted(playlistId)
            updatePendingCount()
        }

        let dirtyPlaylists = store.pendingPlaylistDirty().sorted { $0.key < $1.key }
        for (playlistId, _) in dirtyPlaylists {
            try ensureActive(userId)
            guard let currentVersion = store.pendingPlaylistDirty()[playlistId] else { continue }
            let snapshot = bridge?.buildLocalSyncSnapshot() ?? LocalSyncSnapshot()
            guard let playlist = snapshot.playlists.first(where: { $0.id == playlistId }) else {
                store.clearPlaylistDirty(playlistId, version: currentVersion)
                updatePendingCount()
                continue
            }
            try await api.upsertPlaylist(playlistId: playlist.id, name: playlist.name)
            try ensureActive(userId)
            let rows = playlist.tracks.enumerated().map { index, row in
                SyncPlaylistTrackRow(
                    playlistId: playlist.id,
                    trackId: row.trackId,
                    title: row.title,
                    artist: row.artist,
                    position: index
                )
            }
            try await api.replacePlaylistTracks(playlistId: playlist.id, rows: rows)
            try ensureActive(userId)
            store.clearPlaylistDirty(playlistId, version: currentVersion)
            updatePendingCount()
        }

        let favoriteRemoves = store.pendingFavoriteRemoves()
        for trackId in favoriteRemoves {
            try ensureActive(userId)
            try await api.deleteFavorite(trackId: trackId)
            try ensureActive(userId)
            store.removeFavoriteRemoved(trackId)
            updatePendingCount()
        }
        let favoriteAdds = store.pendingFavoriteAdds()
        for row in favoriteAdds {
            try ensureActive(userId)
            try await api.pushFavorite(row)
            try ensureActive(userId)
            store.removeFavoriteAdded(row)
            updatePendingCount()
        }
        let downloadAdds = store.pendingDownloadAdds()
        for row in downloadAdds {
            try ensureActive(userId)
            try await api.pushDownload(row)
            try ensureActive(userId)
            store.removeDownloadAdded(row)
            updatePendingCount()
        }
    }

    @MainActor
    private func ensureActive(_ userId: String) throws {
        if Task.isCancelled || currentUser?.id != userId {
            throw CancellationError()
        }
    }

    @MainActor
    private func updatePendingCount() {
        var updated = state
        updated.pendingCount = store.pendingCount()
        state = updated
    }

    @MainActor
    private func publishRemoteDownloads(_ rows: [SyncTrackRow]) {
        store.saveRemoteDownloads(rows)
        var updated = state
        updated.remoteDownloads = rows
        state = updated
    }

    @MainActor
    private func scheduleRetry() {
        guard currentUser != nil else { return }
        retryTask?.cancel()
        retryTask = Task { @MainActor [weak self] in
            do {
                try await Task.sleep(nanoseconds: Self.retryDelayNanoseconds)
            } catch {
                return
            }
            guard let self = self, !Task.isCancelled else { return }
            self.retryTask = nil
            if self.currentUser != nil {
                self.triggerSync(fullPush: false)
            }
        }
    }

    private func currentMillis() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }
}
