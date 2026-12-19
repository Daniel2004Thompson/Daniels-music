import Foundation

struct Song: Identifiable, Codable, Hashable {
    var id: String
    var title: String
    var artist: String
    var album: String
    var duration: Double
    var fileName: String
    var isRemote: Bool
    var remoteURL: String?

    init(
        id: String,
        title: String,
        artist: String,
        album: String,
        duration: Double,
        fileName: String,
        isRemote: Bool = false,
        remoteURL: String? = nil
    ) {
        self.id = id
        self.title = title
        self.artist = artist
        self.album = album
        self.duration = duration
        self.fileName = fileName
        self.isRemote = isRemote
        self.remoteURL = remoteURL
    }
}

struct SavedPlaylist: Identifiable, Codable, Hashable {
    var id: String
    var name: String
    var songIds: [String]

    init(id: String = UUID().uuidString, name: String, songIds: [String] = []) {
        self.id = id
        self.name = name
        self.songIds = songIds
    }
}

struct PersistedState: Codable {
    var favoriteIds: [String] = []
    var playlists: [SavedPlaylist] = []
    var onlineTracks: [String: StoredTrack] = [:]
    var downloadedOnlineIds: [String] = []

    init(
        favoriteIds: [String] = [],
        playlists: [SavedPlaylist] = [],
        onlineTracks: [String: StoredTrack] = [:],
        downloadedOnlineIds: [String] = []
    ) {
        self.favoriteIds = favoriteIds
        self.playlists = playlists
        self.onlineTracks = onlineTracks
        self.downloadedOnlineIds = downloadedOnlineIds
    }

    enum CodingKeys: String, CodingKey {
        case favoriteIds
        case playlists
        case onlineTracks
        case downloadedOnlineIds
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        favoriteIds = try container.decodeIfPresent([String].self, forKey: .favoriteIds) ?? []
        playlists = try container.decodeIfPresent([SavedPlaylist].self, forKey: .playlists) ?? []
        onlineTracks = try container.decodeIfPresent([String: StoredTrack].self, forKey: .onlineTracks) ?? [:]
        downloadedOnlineIds = try container.decodeIfPresent([String].self, forKey: .downloadedOnlineIds) ?? []
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(favoriteIds, forKey: .favoriteIds)
        try container.encode(playlists, forKey: .playlists)
        try container.encode(onlineTracks, forKey: .onlineTracks)
        try container.encode(downloadedOnlineIds, forKey: .downloadedOnlineIds)
    }
}

struct StoredTrack: Codable, Hashable {
    var trackId: String
    var title: String
    var artist: String
    var album: String
    var duration: Double
    var previewURL: String
}

struct OnlineTrack: Identifiable, Hashable {
    let id: Int
    let title: String
    let artist: String
    let album: String
    let duration: Double
    let previewURL: String
}

enum RepeatMode: String {
    case off
    case all
    case one
}

enum Format {
    static func duration(_ seconds: Double) -> String {
        guard seconds.isFinite && seconds > 0 else { return "0:00" }
        let total = Int(seconds.rounded(.down))
        let hours = total / 3600
        let minutes = (total % 3600) / 60
        let secs = total % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, secs)
        }
        return String(format: "%d:%02d", minutes, secs)
    }
}
