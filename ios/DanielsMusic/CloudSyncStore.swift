import Foundation

/// Local persistence for pending cloud mutations, the cached remote download
/// list, and sync metadata. Pending operations survive app termination.
final class CloudSyncStore {
    private struct StoredData: Codable {
        var userId: String? = nil
        var fullPushPending: Bool = false
        var remoteDownloads: [SyncTrackRow] = []
        var lastSyncedAtMs: Int64? = nil
        var favoriteAdds: [SyncTrackRow] = []
        var favoriteRemoves: [String] = []
        var downloadAdds: [SyncTrackRow] = []
        var playlistDirty: [String: Int64] = [:]
        var playlistDeleted: [Int64] = []
    }

    private let defaults: UserDefaults
    private let storageKey = "daniels_music_cloud_sync_v1"
    private var data: StoredData

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let raw = defaults.data(forKey: storageKey),
           let decoded = try? JSONDecoder().decode(StoredData.self, from: raw) {
            data = decoded
        } else {
            data = StoredData()
        }
    }

    func storedUserId() -> String? {
        data.userId
    }

    @discardableResult
    func ensureUser(_ userId: String) -> Bool {
        if data.userId == userId { return false }
        data = StoredData(userId: userId)
        persist()
        return true
    }

    func clearAll() {
        data = StoredData()
        persist()
    }

    func isFullPushPending() -> Bool {
        data.fullPushPending
    }

    func setFullPushPending(_ pending: Bool) {
        data.fullPushPending = pending
        persist()
    }

    func loadRemoteDownloads() -> [SyncTrackRow] {
        data.remoteDownloads
    }

    func saveRemoteDownloads(_ rows: [SyncTrackRow]) {
        data.remoteDownloads = rows
        persist()
    }

    func loadLastSyncedAtMs() -> Int64? {
        guard let value = data.lastSyncedAtMs, value > 0 else { return nil }
        return value
    }

    func saveLastSyncedAtMs(_ timestamp: Int64) {
        data.lastSyncedAtMs = timestamp
        persist()
    }

    func pendingFavoriteAdds() -> [SyncTrackRow] {
        data.favoriteAdds
    }

    func pendingFavoriteRemoves() -> Set<String> {
        Set(data.favoriteRemoves)
    }

    func pendingDownloadAdds() -> [SyncTrackRow] {
        data.downloadAdds
    }

    func pendingPlaylistDirty() -> [Int64: Int64] {
        var result: [Int64: Int64] = [:]
        for (key, version) in data.playlistDirty {
            if let playlistId = Int64(key), version > 0 {
                result[playlistId] = version
            }
        }
        return result
    }

    func pendingPlaylistDeleted() -> Set<Int64> {
        Set(data.playlistDeleted)
    }

    func pendingCount() -> Int {
        data.favoriteAdds.count +
            data.favoriteRemoves.count +
            data.downloadAdds.count +
            data.playlistDirty.count +
            data.playlistDeleted.count
    }

    func queueFavoriteAdded(_ row: SyncTrackRow) {
        data.favoriteAdds.removeAll { $0.trackId == row.trackId }
        data.favoriteAdds.append(row)
        data.favoriteRemoves.removeAll { $0 == row.trackId }
        persist()
    }

    func queueFavoriteRemoved(_ trackId: String) {
        data.favoriteAdds.removeAll { $0.trackId == trackId }
        if !data.favoriteRemoves.contains(trackId) {
            data.favoriteRemoves.append(trackId)
        }
        persist()
    }

    func removeFavoriteAdded(_ row: SyncTrackRow) {
        if let index = data.favoriteAdds.firstIndex(of: row) {
            data.favoriteAdds.remove(at: index)
            persist()
        }
    }

    func removeFavoriteRemoved(_ trackId: String) {
        let before = data.favoriteRemoves.count
        data.favoriteRemoves.removeAll { $0 == trackId }
        if data.favoriteRemoves.count != before {
            persist()
        }
    }

    func queueDownloadAdded(_ row: SyncTrackRow) {
        data.downloadAdds.removeAll { $0.trackId == row.trackId }
        data.downloadAdds.append(row)
        persist()
    }

    func removeDownloadAdded(_ row: SyncTrackRow) {
        if let index = data.downloadAdds.firstIndex(of: row) {
            data.downloadAdds.remove(at: index)
            persist()
        }
    }

    @discardableResult
    func queuePlaylistDirty(_ playlistId: Int64) -> Int64 {
        let key = String(playlistId)
        let version = (data.playlistDirty[key] ?? 0) + 1
        data.playlistDirty[key] = version
        data.playlistDeleted.removeAll { $0 == playlistId }
        persist()
        return version
    }

    func clearPlaylistDirty(_ playlistId: Int64, version: Int64) {
        let key = String(playlistId)
        if data.playlistDirty[key] == version {
            data.playlistDirty.removeValue(forKey: key)
            persist()
        }
    }

    func queuePlaylistDeleted(_ playlistId: Int64) {
        if !data.playlistDeleted.contains(playlistId) {
            data.playlistDeleted.append(playlistId)
        }
        data.playlistDirty.removeValue(forKey: String(playlistId))
        persist()
    }

    func removePlaylistDeleted(_ playlistId: Int64) {
        let before = data.playlistDeleted.count
        data.playlistDeleted.removeAll { $0 == playlistId }
        if data.playlistDeleted.count != before {
            persist()
        }
    }

    /// Queues every local online favorite, download, and playlist using the
    /// same coalescing rules as normal edits. Used for a fresh sign-in push.
    func enqueueFullLocal(_ snapshot: LocalSyncSnapshot) {
        for row in snapshot.favorites {
            data.favoriteAdds.removeAll { $0.trackId == row.trackId }
            data.favoriteAdds.append(row)
            data.favoriteRemoves.removeAll { $0 == row.trackId }
        }
        for row in snapshot.downloads {
            data.downloadAdds.removeAll { $0.trackId == row.trackId }
            data.downloadAdds.append(row)
        }
        for playlist in snapshot.playlists {
            let key = String(playlist.id)
            data.playlistDirty[key] = (data.playlistDirty[key] ?? 0) + 1
            data.playlistDeleted.removeAll { $0 == playlist.id }
        }
        persist()
    }

    private func persist() {
        if let encoded = try? JSONEncoder().encode(data) {
            defaults.set(encoded, forKey: storageKey)
        }
    }
}
