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
