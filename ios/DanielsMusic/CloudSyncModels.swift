import CryptoKit
import Foundation

struct SyncTrackRow: Codable, Hashable {
    let trackId: String
    let title: String
    let artist: String
}

struct SyncPlaylistRow: Codable, Hashable {
    let id: Int64
    let name: String
}

struct SyncPlaylistTrackRow: Codable, Hashable {
    let playlistId: Int64
    let trackId: String
    let title: String
    let artist: String
    let position: Int
}

struct RemoteSyncSnapshot {
    var favorites: [SyncTrackRow] = []
    var downloads: [SyncTrackRow] = []
    var playlists: [SyncPlaylistRow] = []
    var playlistTracks: [SyncPlaylistTrackRow] = []
}

struct LocalSyncPlaylist {
    let id: Int64
    let name: String
    let tracks: [SyncTrackRow]
}

struct LocalSyncSnapshot {
    var favorites: [SyncTrackRow] = []
    var downloads: [SyncTrackRow] = []
    var playlists: [LocalSyncPlaylist] = []
}

enum CloudSyncStatus: String, Codable, Equatable {
    case idle
    case syncing
    case synced
    case failed
    case notConfigured
}

struct CloudSyncState: Equatable {
    var status: CloudSyncStatus = .idle
    var statusMessage: String? = nil
    var pendingCount: Int = 0
    var lastSyncedAtMs: Int64? = nil
    var remoteDownloads: [SyncTrackRow] = []
}

struct SyncException: LocalizedError {
    let message: String
    let isNetwork: Bool
    let statusCode: Int?

    init(_ message: String, isNetwork: Bool = false, statusCode: Int? = nil) {
        self.message = message
        self.isNetwork = isNetwork
        self.statusCode = statusCode
    }

    var errorDescription: String? { message }
}

/// Produces the same stable negative Long id as Android's stableNegativeId
/// helper for remote playlist ids that aren't numeric.
private func sha256PrefixUInt64(_ key: String) -> UInt64 {
    let digest = SHA256.hash(data: Data(key.utf8))
    var value: UInt64 = 0
    for byte in digest.prefix(8) {
        value = (value << 8) | UInt64(byte)
    }
    return value
}

/// Produces the same stable negative Long id as Android's stableNegativeId
/// helper for remote playlist ids that aren't numeric.
func stableNegativeSyncId(_ key: String) -> Int64 {
    let positive = sha256PrefixUInt64(key) & UInt64(Int64.max)
    let amount = positive == 0 ? Int64(1) : Int64(positive)
    return -amount
}

/// Stable positive id used when migrating old local UUID playlists to numeric
/// playlist ids that can be stored in the cloud tables.
func stableLocalPlaylistId(_ key: String) -> Int64 {
    let positive = sha256PrefixUInt64(key) & UInt64(Int64.max)
    return positive == 0 ? 1 : Int64(positive)
}
