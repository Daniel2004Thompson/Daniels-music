import AVFoundation
import Combine
import Foundation

final class MusicModel: ObservableObject {
    @Published var songs: [Song] = []
    @Published var favoriteIds: Set<String> = []
    @Published var playlists: [SavedPlaylist] = []
    @Published var currentSong: Song?
    @Published var isPlaying = false
    @Published var position: Double = 0
    @Published var duration: Double = 0
    @Published var shuffleEnabled = false
    @Published var repeatMode: RepeatMode = .off
    @Published var playbackRate: Float = 1.0
    @Published var sleepTimerEndsAt: Date?
    @Published var statusMessage: String?

    let documentsDirectory: URL
    let musicDirectory: URL
    private let stateURL: URL
    private let fileManager = FileManager.default
    private var player: AVPlayer?
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var sleepWorkItem: DispatchWorkItem?
    private var queue: [Song] = []
    private var queueIndex = -1

    private static let audioExtensions: Set<String> = [
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus", "wma", "aiff", "aif",
    ]

    init() {
        let docs = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? fileManager.temporaryDirectory
        documentsDirectory = docs
        musicDirectory = docs.appendingPathComponent("Music", isDirectory: true)
        let support = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? docs
        try? fileManager.createDirectory(at: support, withIntermediateDirectories: true)
        stateURL = support.appendingPathComponent("state.json")
        try? fileManager.createDirectory(at: musicDirectory, withIntermediateDirectories: true)

        loadState()
        configureAudioSession()
        refreshLibrary()
    }

    deinit {
        if let observer = timeObserver {
            player?.removeTimeObserver(observer)
        }
        if let endObserver = endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        sleepWorkItem?.cancel()
    }

    // MARK: - Library

    func refreshLibrary() {
        let files = (try? fileManager.contentsOfDirectory(
            at: musicDirectory,
            includingPropertiesForKeys: [.isRegularFileKey],
            options: [.skipsHiddenFiles]
        )) ?? []

        var loaded: [Song] = []
        for url in files {
            let ext = url.pathExtension.lowercased()
            guard Self.audioExtensions.contains(ext) else { continue }
            loaded.append(readSong(url: url))
        }
        songs = loaded.sorted {
            $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending
        }
    }

    private func readSong(url: URL) -> Song {
        let fileName = url.lastPathComponent
        let fallback = url.deletingPathExtension().lastPathComponent
        var title = fallback
        var artist = "Unknown artist"
        var album = "Unknown album"

        let asset = AVURLAsset(url: url)
        let seconds = asset.duration.seconds
        let durationValue = seconds.isFinite && seconds > 0 ? seconds : 0

        for item in asset.commonMetadata {
            guard let key = item.commonKey,
                  let value = item.stringValue?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !value.isEmpty else { continue }
            if key == AVMetadataKey.commonKeyTitle {
                title = value
            } else if key == AVMetadataKey.commonKeyArtist {
                artist = value
            } else if key == AVMetadataKey.commonKeyAlbumName {
                album = value
            }
        }

        if artist == "Unknown artist" && title == fallback && fallback.contains(" - ") {
            let parts = fallback.components(separatedBy: " - ")
            if parts.count >= 2 {
                let first = parts[0].trimmingCharacters(in: .whitespacesAndNewlines)
                let rest = parts.dropFirst().joined(separator: " - ")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !first.isEmpty && !rest.isEmpty {
                    artist = first
                    title = rest
                }
            }
        }

        return Song(
            id: fileName,
            title: title,
            artist: artist,
            album: album,
            duration: durationValue,
            fileName: fileName
        )
    }

    func importFiles(_ urls: [URL]) {
        var imported = 0
        for url in urls {
            let scoped = url.startAccessingSecurityScopedResource()
            defer {
                if scoped { url.stopAccessingSecurityScopedResource() }
            }
            let ext = url.pathExtension.lowercased()
            guard Self.audioExtensions.contains(ext) else { continue }

            let baseName = url.deletingPathExtension().lastPathComponent
            let destination = uniqueURL(baseName: baseName, ext: ext)
            do {
                try fileManager.copyItem(at: url, to: destination)
                imported += 1
            } catch {
                statusMessage = "Couldn't import \(url.lastPathComponent): \(error.localizedDescription)"
            }
        }
        if imported > 0 {
            refreshLibrary()
            statusMessage = "Imported \(imported) track\(imported == 1 ? "" : "s")."
        }
    }

    private func uniqueURL(baseName: String, ext: String) -> URL {
        var candidate = musicDirectory.appendingPathComponent("\(baseName).\(ext)")
        var counter = 1
        while fileManager.fileExists(atPath: candidate.path) {
            candidate = musicDirectory.appendingPathComponent("\(baseName) (\(counter)).\(ext)")
            counter += 1
        }
        return candidate
    }

    // MARK: - State

    private func loadState() {
        guard let data = try? Data(contentsOf: stateURL),
              let decoded = try? JSONDecoder().decode(PersistedState.self, from: data) else {
            return
        }
        favoriteIds = Set(decoded.favoriteIds)
        playlists = decoded.playlists
    }

    private func saveState() {
        let state = PersistedState(
            favoriteIds: Array(favoriteIds),
            playlists: playlists
        )
        if let data = try? JSONEncoder().encode(state) {
            try? data.write(to: stateURL, options: .atomic)
        }
    }

    // MARK: - Favorites and playlists

    func isFavorite(_ song: Song) -> Bool {
        favoriteIds.contains(song.id)
    }

    func toggleFavorite(_ song: Song) {
        guard !song.isRemote else { return }
        if favoriteIds.contains(song.id) {
            favoriteIds.remove(song.id)
        } else {
            favoriteIds.insert(song.id)
        }
        saveState()
    }

    @discardableResult
    func createPlaylist(named name: String) -> SavedPlaylist? {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let playlist = SavedPlaylist(name: trimmed)
        playlists.append(playlist)
        saveState()
        return playlist
    }

    func deletePlaylist(_ playlist: SavedPlaylist) {
        playlists.removeAll { $0.id == playlist.id }
        saveState()
    }

    func addSong(_ song: Song, to playlistId: String) {
        guard !song.isRemote,
              let index = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
        if !playlists[index].songIds.contains(song.id) {
            playlists[index].songIds.append(song.id)
            saveState()
        }
    }

    func removeSong(_ song: Song, from playlistId: String) {
        guard let index = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
        playlists[index].songIds.removeAll { $0 == song.id }
        saveState()
    }

    func tracks(in playlist: SavedPlaylist) -> [Song] {
        let byId = Dictionary(uniqueKeysWithValues: songs.map { ($0.id, $0) })
        return playlist.songIds.compactMap { byId[$0] }
    }

    // MARK: - Playback

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default, options: [])
        try? session.setActive(true)
    }

    func play(_ song: Song, queue newQueue: [Song]? = nil) {
        if let newQueue = newQueue, !newQueue.isEmpty {
            queue = newQueue
            queueIndex = queue.firstIndex(where: { $0.id == song.id }) ?? 0
        } else if let index = queue.firstIndex(where: { $0.id == song.id }) {
            queueIndex = index
        } else {
            queue = [song]
            queueIndex = 0
        }
        loadAndPlay(song)
    }

    func playAll(_ list: [Song], shuffled: Bool) {
        guard !list.isEmpty else { return }
        shuffleEnabled = shuffled
        queue = list
        queueIndex = shuffled ? Int.random(in: 0..<list.count) : 0
        loadAndPlay(queue[queueIndex])
    }

    func playPreview(_ track: OnlineTrack) {
        let song = Song(
            id: "deezer-\(track.id)",
            title: track.title,
            artist: track.artist,
            album: track.album,
            duration: track.duration,
            fileName: "",
            isRemote: true,
            remoteURL: track.previewURL
        )
        queue = [song]
        queueIndex = 0
        loadAndPlay(song)
    }

    private func loadAndPlay(_ song: Song) {
        let url: URL?
        if song.isRemote {
            url = song.remoteURL.flatMap { URL(string: $0) }
        } else {
            url = musicDirectory.appendingPathComponent(song.fileName)
        }
        guard let playURL = url else {
            statusMessage = "That track couldn't be played."
            return
        }

        currentSong = song
        duration = song.duration
        position = 0
        player?.pause()
        removePlayerObservers()

        let item = AVPlayerItem(url: playURL)
        let newPlayer = AVPlayer(playerItem: item)
        newPlayer.automaticallyWaitsToMinimizeStalling = true
        player = newPlayer
        addObservers(for: newPlayer, item: item)
        newPlayer.playImmediately(atRate: playbackRate)
        isPlaying = true
    }

    private func addObservers(for player: AVPlayer, item: AVPlayerItem) {
        let interval = CMTime(seconds: 0.25, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self, weak player] time in
            guard let self = self else { return }
            let seconds = time.seconds
            if seconds.isFinite && seconds >= 0 {
                self.position = seconds
            }
            if let itemDuration = player?.currentItem?.duration.seconds,
               itemDuration.isFinite, itemDuration > 0 {
                self.duration = itemDuration
            }
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            self?.trackEnded()
        }
    }

    private func removePlayerObservers() {
        if let observer = timeObserver, let player = player {
            player.removeTimeObserver(observer)
        }
        timeObserver = nil
        if let endObserver = endObserver {
            NotificationCenter.default.removeObserver(endObserver)
        }
        endObserver = nil
    }

    private func trackEnded() {
        if repeatMode == .one {
            player?.seek(to: .zero)
            player?.playImmediately(atRate: playbackRate)
            isPlaying = true
            return
        }
        if queue.isEmpty || currentSong?.isRemote == true {
            isPlaying = false
            player?.seek(to: .zero)
            position = 0
            return
        }
        if shuffleEnabled && queue.count > 1 {
            var nextIndex = queueIndex
            while nextIndex == queueIndex {
                nextIndex = Int.random(in: 0..<queue.count)
            }
            queueIndex = nextIndex
            loadAndPlay(queue[queueIndex])
        } else if queueIndex + 1 < queue.count {
            queueIndex += 1
            loadAndPlay(queue[queueIndex])
        } else if repeatMode == .all {
            queueIndex = 0
            loadAndPlay(queue[0])
        } else {
            isPlaying = false
            player?.seek(to: .zero)
            position = 0
        }
    }

    func togglePlayPause() {
        guard currentSong != nil else { return }
        if isPlaying {
            player?.pause()
            isPlaying = false
        } else if let player = player, player.currentItem != nil {
            if duration > 0 && position >= duration - 0.15 {
                player.seek(to: .zero)
                position = 0
            }
            player.playImmediately(atRate: playbackRate)
            isPlaying = true
        } else if let song = currentSong {
            loadAndPlay(song)
        }
    }

    func next() {
        guard let current = currentSong else { return }
        if current.isRemote || queue.isEmpty {
            return
        }
        if shuffleEnabled && queue.count > 1 {
            var nextIndex = queueIndex
            while nextIndex == queueIndex {
                nextIndex = Int.random(in: 0..<queue.count)
            }
            queueIndex = nextIndex
            loadAndPlay(queue[queueIndex])
        } else if queueIndex + 1 < queue.count {
            queueIndex += 1
            loadAndPlay(queue[queueIndex])
        } else if repeatMode == .all {
            queueIndex = 0
            loadAndPlay(queue[0])
        }
    }

    func previous() {
        guard let current = currentSong else { return }
        if current.isRemote || queue.isEmpty {
            seek(to: 0)
            return
        }
        if position > 3 {
            seek(to: 0)
            return
        }
        if shuffleEnabled && queue.count > 1 {
            var prevIndex = queueIndex
            while prevIndex == queueIndex {
                prevIndex = Int.random(in: 0..<queue.count)
            }
            queueIndex = prevIndex
            loadAndPlay(queue[queueIndex])
        } else if queueIndex > 0 {
            queueIndex -= 1
            loadAndPlay(queue[queueIndex])
        } else if repeatMode == .all {
            queueIndex = queue.count - 1
            loadAndPlay(queue[queueIndex])
        } else {
            seek(to: 0)
        }
    }

    func seek(to seconds: Double) {
        let upper = duration > 0 ? duration : max(0, seconds)
        let clamped = max(0, min(seconds, upper))
        position = clamped
        let time = CMTime(seconds: clamped, preferredTimescale: 600)
        player?.seek(to: time, toleranceBefore: .zero, toleranceAfter: .zero)
    }

    func toggleShuffle() {
        shuffleEnabled.toggle()
    }

    func cycleRepeat() {
        switch repeatMode {
        case .off: repeatMode = .all
        case .all: repeatMode = .one
        case .one: repeatMode = .off
        }
    }

    func setPlaybackRate(_ rate: Float) {
        playbackRate = max(0.5, min(2.0, rate))
        if isPlaying {
            player?.playImmediately(atRate: playbackRate)
        }
    }

    func setSleepTimer(minutes: Int?) {
        sleepWorkItem?.cancel()
        sleepWorkItem = nil
        guard let minutes = minutes, minutes > 0 else {
            sleepTimerEndsAt = nil
            return
        }
        sleepTimerEndsAt = Date().addingTimeInterval(Double(minutes) * 60)
        let work = DispatchWorkItem { [weak self] in
            guard let self = self else { return }
            if self.isPlaying {
                self.player?.pause()
                self.isPlaying = false
            }
            self.sleepTimerEndsAt = nil
        }
        sleepWorkItem = work
        DispatchQueue.main.asyncAfter(deadline: .now() + Double(minutes) * 60, execute: work)
    }

    // MARK: - Online downloads

    @MainActor
    func downloadOnline(_ track: OnlineTrack) async {
        guard let url = URL(string: track.previewURL),
              url.scheme?.lowercased() == "https" else {
            statusMessage = "Only HTTPS downloads are supported."
            return
        }
        statusMessage = "Downloading \(track.title)..."
        do {
            let (tempURL, response) = try await URLSession.shared.download(from: url)
            guard let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode) else {
                throw DeezerError.invalidResponse
            }
            let baseName = sanitizeFileName("\(track.artist) - \(track.title)")
            let destination = uniqueURL(baseName: baseName, ext: "mp3")
            try fileManager.copyItem(at: tempURL, to: destination)
            refreshLibrary()
            statusMessage = "Downloaded \(track.title) to your library."
        } catch {
            statusMessage = "Download failed: \(error.localizedDescription)"
        }
    }

    private func sanitizeFileName(_ value: String) -> String {
        let invalid = CharacterSet(charactersIn: "\\/:*?\"<>|")
        let pieces = value.components(separatedBy: invalid)
        let cleaned = pieces.joined(separator: "_")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.isEmpty { return "track" }
        return String(cleaned.prefix(120))
    }
}
