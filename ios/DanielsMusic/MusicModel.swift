import AVFoundation
import Combine
import Foundation

final class MusicModel: ObservableObject {
    @Published var songs: [Song] = []
    @Published var favoriteIds: Set<String> = []
    @Published var playlists: [SavedPlaylist] = []
    @Published var onlineTracks: [String: StoredTrack] = [:]
    @Published var downloadedOnlineIds: Set<String> = []
    @Published var restoreProgress: [String: Double] = [:]
    @Published var restoreErrors: [String: String] = [:]
    @Published var isRestoring = false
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
    private var cloudSync: CloudSyncManager?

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

    func attachCloudSync(_ manager: CloudSyncManager) {
        cloudSync = manager
    }

    private func loadState() {
        guard let data = try? Data(contentsOf: stateURL),
              let decoded = try? JSONDecoder().decode(PersistedState.self, from: data) else {
            return
        }
        favoriteIds = Set(decoded.favoriteIds)
        onlineTracks = decoded.onlineTracks
        downloadedOnlineIds = Set(decoded.downloadedOnlineIds)

        var migrated = false
        var loadedPlaylists: [SavedPlaylist] = []
        var usedIds = Set<Int64>()
        for var playlist in decoded.playlists {
            if let numericId = Int64(playlist.id), !usedIds.contains(numericId) {
                usedIds.insert(numericId)
            } else {
                var migratedId = stableLocalPlaylistId(playlist.id)
                while usedIds.contains(migratedId) || migratedId == 0 {
                    migratedId += 1
                }
                playlist.id = String(migratedId)
                usedIds.insert(migratedId)
                migrated = true
            }
            loadedPlaylists.append(playlist)
        }
        playlists = loadedPlaylists
        if migrated {
            saveState()
        }
    }

    private func saveState() {
        let state = PersistedState(
            favoriteIds: Array(favoriteIds),
            playlists: playlists,
            onlineTracks: onlineTracks,
            downloadedOnlineIds: Array(downloadedOnlineIds)
        )
        if let data = try? JSONEncoder().encode(state) {
            try? data.write(to: stateURL, options: .atomic)
        }
    }

    // MARK: - Favorites and playlists

    func isFavorite(_ song: Song) -> Bool {
        favoriteIds.contains(song.id)
    }

    func canFavorite(_ song: Song) -> Bool {
        if !song.isRemote { return true }
        guard let trackId = onlineTrackId(fromSongId: song.id) else { return false }
        return onlineTracks[trackId] != nil
    }

    func toggleFavorite(_ song: Song) {
        if song.isRemote {
            guard let trackId = onlineTrackId(fromSongId: song.id),
                  let stored = onlineTracks[trackId] else { return }
            let adding = !favoriteIds.contains(song.id)
            if adding {
                favoriteIds.insert(song.id)
            } else {
                favoriteIds.remove(song.id)
            }
            saveState()
            if adding {
                cloudSync?.queueFavoriteAdded(
                    SyncTrackRow(trackId: trackId, title: stored.title, artist: stored.artist)
                )
            } else {
                cloudSync?.queueFavoriteRemoved(trackId: trackId)
            }
            return
        }
        if favoriteIds.contains(song.id) {
            favoriteIds.remove(song.id)
        } else {
            favoriteIds.insert(song.id)
        }
        saveState()
    }

    func isFavorite(_ track: OnlineTrack) -> Bool {
        favoriteIds.contains(onlineSongId(String(track.id)))
    }

    func toggleFavorite(_ track: OnlineTrack) {
        let songId = onlineSongId(String(track.id))
        let adding = !favoriteIds.contains(songId)
        if adding {
            favoriteIds.insert(songId)
            rememberOnlineTrack(track)
        } else {
            favoriteIds.remove(songId)
        }
        saveState()
        if adding {
            cloudSync?.queueFavoriteAdded(track)
        } else {
            cloudSync?.queueFavoriteRemoved(trackId: String(track.id))
        }
    }

    @discardableResult
    func createPlaylist(named name: String) -> SavedPlaylist? {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let playlist = SavedPlaylist(id: nextPlaylistId(), name: trimmed)
        playlists.append(playlist)
        saveState()
        queuePlaylistDirty(playlist.id)
        return playlist
    }

    func deletePlaylist(_ playlist: SavedPlaylist) {
        playlists.removeAll { $0.id == playlist.id }
        saveState()
        if let numericId = Int64(playlist.id) {
            cloudSync?.queuePlaylistDeleted(playlistId: numericId)
        }
    }

    func addSong(_ song: Song, to playlistId: String) {
        guard !song.isRemote,
              let index = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
        if !playlists[index].songIds.contains(song.id) {
            playlists[index].songIds.append(song.id)
            saveState()
            queuePlaylistDirty(playlistId)
        }
    }

    func addOnlineTrack(_ track: OnlineTrack, to playlistId: String) {
        guard let index = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
        let songId = onlineSongId(String(track.id))
        guard !playlists[index].songIds.contains(songId) else { return }
        rememberOnlineTrack(track)
        playlists[index].songIds.append(songId)
        saveState()
        queuePlaylistDirty(playlistId)
    }

    func removeSong(_ song: Song, from playlistId: String) {
        guard let index = playlists.firstIndex(where: { $0.id == playlistId }) else { return }
        guard playlists[index].songIds.contains(song.id) else { return }
        playlists[index].songIds.removeAll { $0 == song.id }
        saveState()
        queuePlaylistDirty(playlistId)
    }

    func tracks(in playlist: SavedPlaylist) -> [Song] {
        let byId = Dictionary(uniqueKeysWithValues: songs.map { ($0.id, $0) })
        return playlist.songIds.compactMap { songId in
            if let local = byId[songId] {
                return local
            }
            if let trackId = onlineTrackId(fromSongId: songId),
               let stored = onlineTracks[trackId] {
                return song(from: stored, id: songId)
            }
            return nil
        }
    }

    var favoriteSongs: [Song] {
        let localFavorites = songs.filter { favoriteIds.contains($0.id) }
        let remoteFavorites = onlineTracks.values
            .filter { favoriteIds.contains(onlineSongId($0.trackId)) }
            .map { song(from: $0, id: onlineSongId($0.trackId)) }
            .sorted { $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending }
        return localFavorites + remoteFavorites
    }

    func isDownloaded(trackId: String) -> Bool {
        downloadedOnlineIds.contains(trackId)
    }

    func downloadedTrackTitle(trackId: String) -> String? {
        onlineTracks[trackId]?.title
    }

    private func nextPlaylistId() -> String {
        var candidate = Int64(Date().timeIntervalSince1970 * 1000)
        if candidate <= 0 { candidate = 1 }
        let existing = Set(playlists.compactMap { Int64($0.id) })
        while existing.contains(candidate) {
            candidate += 1
        }
        return String(candidate)
    }

    private func queuePlaylistDirty(_ playlistId: String) {
        guard let numericId = Int64(playlistId) else { return }
        cloudSync?.queuePlaylistDirty(playlistId: numericId)
    }

    private func onlineSongId(_ trackId: String) -> String {
        "deezer-\(trackId)"
    }

    private func onlineTrackId(fromSongId songId: String) -> String? {
        let prefix = "deezer-"
        guard songId.hasPrefix(prefix) else { return nil }
        let id = String(songId.dropFirst(prefix.count))
        return id.isEmpty ? nil : id
    }

    private func rememberOnlineTrack(_ track: OnlineTrack) {
        onlineTracks[String(track.id)] = StoredTrack(
            trackId: String(track.id),
            title: track.title,
            artist: track.artist,
            album: track.album,
            duration: track.duration,
            previewURL: track.previewURL
        )
    }

    private func song(from stored: StoredTrack, id: String? = nil) -> Song {
        Song(
            id: id ?? onlineSongId(stored.trackId),
            title: stored.title,
            artist: stored.artist,
            album: stored.album,
            duration: stored.duration,
            fileName: "",
            isRemote: true,
            remoteURL: stored.previewURL.isEmpty ? nil : stored.previewURL
        )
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
        startPlayback(song)
    }

    func playAll(_ list: [Song], shuffled: Bool) {
        guard !list.isEmpty else { return }
        shuffleEnabled = shuffled
        queue = list
        queueIndex = shuffled ? Int.random(in: 0..<list.count) : 0
        startPlayback(queue[queueIndex])
    }

    func playPreview(_ track: OnlineTrack) {
        let song = Song(
            id: onlineSongId(String(track.id)),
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
        startPlayback(song)
    }

    /// Resolves synced online tracks that only have id/title/artist metadata
    /// before handing them to AVPlayer.
    private func startPlayback(_ song: Song) {
        if song.isRemote,
           (song.remoteURL ?? "").isEmpty,
           let trackId = onlineTrackId(fromSongId: song.id) {
            statusMessage = "Loading \(song.title)..."
            Task { [weak self] in
                guard let self = self else { return }
                guard let numericId = Int(trackId) else {
                    DispatchQueue.main.async {
                        self.statusMessage = "Preview unavailable for \(song.title)."
                    }
                    return
                }
                do {
                    let resolved = try await DeezerClient.track(id: numericId)
                    DispatchQueue.main.async {
                        self.rememberOnlineTrack(resolved)
                        self.saveState()
                        self.statusMessage = nil
                        let updated = self.song(from: self.onlineTracks[String(resolved.id)] ?? StoredTrack(
                            trackId: String(resolved.id),
                            title: resolved.title,
                            artist: resolved.artist,
                            album: resolved.album,
                            duration: resolved.duration,
                            previewURL: resolved.previewURL
                        ), id: song.id)
                        if let index = self.queue.firstIndex(where: { $0.id == song.id }) {
                            self.queue[index] = updated
                            self.queueIndex = index
                        } else {
                            self.queue = [updated]
                            self.queueIndex = 0
                        }
                        self.loadAndPlay(updated)
                    }
                } catch {
                    DispatchQueue.main.async {
                        self.statusMessage = "Preview unavailable for \(song.title)."
                    }
                }
            }
            return
        }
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
        let trackId = String(track.id)
        if downloadedOnlineIds.contains(trackId) {
            statusMessage = "\(track.title) is already downloaded."
            return
        }
        statusMessage = "Downloading \(track.title)..."
        do {
            try await downloadTrackFile(track)
            statusMessage = "Downloaded \(track.title) to your library."
        } catch {
            statusMessage = "Download failed: \(error.localizedDescription)"
        }
    }

    @MainActor
    func restoreSyncedDownload(_ row: SyncTrackRow) async {
        guard !downloadedOnlineIds.contains(row.trackId) else { return }
        restoreErrors[row.trackId] = nil
        guard let numericId = Int(row.trackId) else {
            restoreErrors[row.trackId] = "This track can't be restored on iOS."
            return
        }
        restoreProgress[row.trackId] = 0.05
        defer { restoreProgress[row.trackId] = nil }
        do {
            let track = try await DeezerClient.track(id: numericId)
            restoreProgress[row.trackId] = 0.5
            try await downloadTrackFile(track)
            statusMessage = "Restored \(track.title) to your library."
        } catch is CancellationError {
            return
        } catch {
            restoreErrors[row.trackId] = error.localizedDescription
        }
    }

    @MainActor
    func restoreAllSyncedDownloads(_ rows: [SyncTrackRow]) async {
        guard !isRestoring else { return }
        isRestoring = true
        defer { isRestoring = false }
        for row in rows where !downloadedOnlineIds.contains(row.trackId) {
            await restoreSyncedDownload(row)
        }
    }

    @MainActor
    private func downloadTrackFile(_ track: OnlineTrack) async throws {
        guard let url = URL(string: track.previewURL),
              url.scheme?.lowercased() == "https" else {
            throw NSError(
                domain: "DanielsMusic",
                code: 1,
                userInfo: [NSLocalizedDescriptionKey: "Only HTTPS downloads are supported."]
            )
        }
        let (tempURL, response) = try await URLSession.shared.download(from: url)
        guard let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode) else {
            throw DeezerError.invalidResponse
        }
        let baseName = sanitizeFileName("\(track.artist) - \(track.title)")
        let destination = uniqueURL(baseName: baseName, ext: "mp3")
        try fileManager.copyItem(at: tempURL, to: destination)
        refreshLibrary()
        rememberOnlineTrack(track)
        downloadedOnlineIds.insert(String(track.id))
        saveState()
        cloudSync?.queueDownloadAdded(track)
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

extension MusicModel: CloudSyncBridge {
    func buildLocalSyncSnapshot() -> LocalSyncSnapshot {
        let favorites = distinctRows(favoriteIds.compactMap { songId -> SyncTrackRow? in
            guard let trackId = onlineTrackId(fromSongId: songId),
                  let track = onlineTracks[trackId] else { return nil }
            return SyncTrackRow(trackId: trackId, title: track.title, artist: track.artist)
        })
        let downloads = distinctRows(downloadedOnlineIds.compactMap { trackId -> SyncTrackRow? in
            guard let track = onlineTracks[trackId] else { return nil }
            return SyncTrackRow(trackId: trackId, title: track.title, artist: track.artist)
        })
        let playlistRows: [LocalSyncPlaylist] = playlists.compactMap { playlist in
            guard let id = Int64(playlist.id) else { return nil }
            let tracks = distinctRows(playlist.songIds.compactMap { songId -> SyncTrackRow? in
                guard let trackId = onlineTrackId(fromSongId: songId),
                      let track = onlineTracks[trackId] else { return nil }
                return SyncTrackRow(trackId: trackId, title: track.title, artist: track.artist)
            })
            return LocalSyncPlaylist(id: id, name: playlist.name, tracks: tracks)
        }
        return LocalSyncSnapshot(favorites: favorites, downloads: downloads, playlists: playlistRows)
    }

    func applyRemoteSyncSnapshot(_ snapshot: RemoteSyncSnapshot, pendingPlaylistIds: Set<Int64>) {
        var tracks = onlineTracks
        var changed = false

        func remember(_ row: SyncTrackRow) {
            if var existing = tracks[row.trackId] {
                var modified = false
                if !row.title.isEmpty && row.title != "Unknown title" && existing.title != row.title {
                    existing.title = row.title
                    modified = true
                }
                if !row.artist.isEmpty && row.artist != "Unknown artist" && existing.artist != row.artist {
                    existing.artist = row.artist
                    modified = true
                }
                if modified {
                    tracks[row.trackId] = existing
                    changed = true
                }
            } else {
                tracks[row.trackId] = StoredTrack(
                    trackId: row.trackId,
                    title: row.title.isEmpty ? "Unknown title" : row.title,
                    artist: row.artist.isEmpty ? "Unknown artist" : row.artist,
                    album: "Unknown album",
                    duration: 0,
                    previewURL: ""
                )
                changed = true
            }
        }

        for row in snapshot.favorites {
            remember(row)
        }
        for row in snapshot.playlistTracks {
            remember(SyncTrackRow(trackId: row.trackId, title: row.title, artist: row.artist))
        }

        var updatedFavorites = favoriteIds
        for row in snapshot.favorites {
            let songId = onlineSongId(row.trackId)
            if !updatedFavorites.contains(songId) {
                updatedFavorites.insert(songId)
                changed = true
            }
        }

        let tracksByPlaylist = Dictionary(grouping: snapshot.playlistTracks, by: { $0.playlistId })
        var updatedPlaylists = playlists
        for remotePlaylist in snapshot.playlists {
            let remoteTracks = (tracksByPlaylist[remotePlaylist.id] ?? [])
                .sorted { $0.position < $1.position }
            var seenSongIds = Set<String>()
            let remoteSongIds = remoteTracks.compactMap { row -> String? in
                let songId = onlineSongId(row.trackId)
                return seenSongIds.insert(songId).inserted ? songId : nil
            }
            if let index = updatedPlaylists.firstIndex(where: { Int64($0.id) == remotePlaylist.id }) {
                let existing = updatedPlaylists[index]
                let missing = remoteSongIds.filter { !existing.songIds.contains($0) }
                let adoptName = existing.name != remotePlaylist.name &&
                    !pendingPlaylistIds.contains(remotePlaylist.id)
                if !missing.isEmpty || adoptName {
                    updatedPlaylists[index] = SavedPlaylist(
                        id: existing.id,
                        name: adoptName ? remotePlaylist.name : existing.name,
                        songIds: existing.songIds + missing
                    )
                    changed = true
                }
            } else {
                updatedPlaylists.append(
                    SavedPlaylist(
                        id: String(remotePlaylist.id),
                        name: remotePlaylist.name,
                        songIds: remoteSongIds
                    )
                )
                changed = true
            }
        }

        if tracks != onlineTracks {
            onlineTracks = tracks
            changed = true
        }
        if updatedFavorites != favoriteIds {
            favoriteIds = updatedFavorites
            changed = true
        }
        if updatedPlaylists != playlists {
            playlists = updatedPlaylists
            changed = true
        }
        if changed {
            saveState()
        }
    }

    private func distinctRows(_ rows: [SyncTrackRow]) -> [SyncTrackRow] {
        var seen = Set<String>()
        return rows.filter { seen.insert($0.trackId).inserted }
    }
}
