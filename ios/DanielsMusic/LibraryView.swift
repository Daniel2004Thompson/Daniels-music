import SwiftUI

enum LibrarySort: String, CaseIterable, Identifiable {
    case title = "Title"
    case artist = "Artist"
    case album = "Album"
    case duration = "Duration"

    var id: String { rawValue }
}

struct LibraryView: View {
    @ObservedObject var model: MusicModel
    @Binding var showImporter: Bool
    @Binding var showNowPlaying: Bool
    @State private var query = ""
    @State private var sort: LibrarySort = .title
    @State private var favoritesOnly = false

    private var displayedSongs: [Song] {
        var items = model.songs
        if favoritesOnly {
            items = items.filter { model.favoriteIds.contains($0.id) }
        }
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            items = items.filter {
                $0.title.localizedCaseInsensitiveContains(trimmed) ||
                $0.artist.localizedCaseInsensitiveContains(trimmed) ||
                $0.album.localizedCaseInsensitiveContains(trimmed)
            }
        }
        switch sort {
        case .title:
            return items.sorted {
                $0.title.localizedCaseInsensitiveCompare($1.title) == .orderedAscending
            }
        case .artist:
            return items.sorted {
                ($0.artist.lowercased(), $0.title.lowercased()) <
                ($1.artist.lowercased(), $1.title.lowercased())
            }
        case .album:
            return items.sorted {
                ($0.album.lowercased(), $0.title.lowercased()) <
                ($1.album.lowercased(), $1.title.lowercased())
            }
        case .duration:
            return items.sorted { $0.duration > $1.duration }
        }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                Theme.background.ignoresSafeArea()
                VStack(spacing: 0) {
                    HStack(spacing: 8) {
                        Button {
                            showImporter = true
                        } label: {
                            Label("Import", systemImage: "plus")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.violet)

                        Button {
                            guard !displayedSongs.isEmpty else { return }
                            model.playAll(displayedSongs, shuffled: false)
                        } label: {
                            Label("Play all", systemImage: "play.fill")
                        }
                        .buttonStyle(.bordered)

                        Button {
                            guard !displayedSongs.isEmpty else { return }
                            model.playAll(displayedSongs, shuffled: true)
                        } label: {
                            Label("Shuffle", systemImage: "shuffle")
                        }
                        .buttonStyle(.bordered)

                        Spacer()

                        Menu {
                            Picker("Sort", selection: $sort) {
                                ForEach(LibrarySort.allCases) { option in
                                    Text(option.rawValue).tag(option)
                                }
                            }
                            Divider()
                            Toggle("Favorites only", isOn: $favoritesOnly)
                        } label: {
                            Label("Sort", systemImage: "arrow.up.arrow.down")
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 8)
                    .padding(.bottom, 6)

                    if let status = model.statusMessage {
                        Text(status)
                            .font(.caption)
                            .foregroundStyle(Theme.textMuted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 14)
                            .padding(.bottom, 4)
                    }

                    if displayedSongs.isEmpty {
                        emptyState
                    } else {
                        List {
                            ForEach(displayedSongs) { song in
                                SongRow(model: model, song: song, queue: displayedSongs)
                                    .listRowBackground(Theme.card)
                            }
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                        .background(Theme.background)
                    }
                }
            }
            .navigationTitle("Daniels Music")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Search songs, artists, albums")
            .safeAreaInset(edge: .bottom) {
                if model.currentSong != nil {
                    MiniPlayerView(model: model, onOpen: { showNowPlaying = true })
                        .padding(.horizontal, 10)
                        .padding(.bottom, 6)
                }
            }
        }
    }

    private var emptyState: some View {
        VStack(spacing: 14) {
            Spacer()
            Image(systemName: "music.note.list")
                .font(.system(size: 42))
                .foregroundStyle(Theme.accent)
            Text(model.songs.isEmpty ? "No music yet" : "No matching songs")
                .font(.title3.bold())
                .foregroundStyle(Theme.textPrimary)
            Text(
                model.songs.isEmpty
                    ? "Import audio files to start listening. You can also share files to Daniels Music from the Files app."
                    : "Try a different search or filter."
            )
            .font(.subheadline)
            .foregroundStyle(Theme.textMuted)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 28)
            if model.songs.isEmpty {
                Button {
                    showImporter = true
                } label: {
                    Label("Import music", systemImage: "plus")
                        .padding(.horizontal, 8)
                }
                .buttonStyle(.borderedProminent)
                .tint(Theme.violet)
            }
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

struct SongRow: View {
    @ObservedObject var model: MusicModel
    let song: Song
    let queue: [Song]

    private var isCurrent: Bool {
        model.currentSong?.id == song.id
    }

    var body: some View {
        HStack(spacing: 10) {
            Button {
                if isCurrent {
                    model.togglePlayPause()
                } else {
                    model.play(song, queue: queue)
                }
            } label: {
                Image(systemName: isCurrent && model.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                    .font(.title2)
                    .foregroundStyle(Theme.accent)
            }
            .buttonStyle(.plain)

            VStack(alignment: .leading, spacing: 2) {
                Text(song.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .lineLimit(1)
                Text(song.artist)
                    .font(.caption)
                    .foregroundStyle(Theme.textMuted)
                    .lineLimit(1)
                if !song.album.isEmpty && song.album != "Unknown album" {
                    Text(song.album)
                        .font(.caption2)
                        .foregroundStyle(Theme.textMuted.opacity(0.8))
                        .lineLimit(1)
                }
            }

            Spacer()

            Text(Format.duration(song.duration))
                .font(.caption2)
                .foregroundStyle(Theme.textMuted)

            if !song.isRemote {
                Button {
                    model.toggleFavorite(song)
                } label: {
                    Image(systemName: model.favoriteIds.contains(song.id) ? "heart.fill" : "heart")
                        .foregroundStyle(
                            model.favoriteIds.contains(song.id) ? Theme.accentPink : Theme.textMuted
                        )
                }
                .buttonStyle(.plain)

                Menu {
                    if model.playlists.isEmpty {
                        Text("Create a playlist first")
                    } else {
                        ForEach(model.playlists) { playlist in
                            Button(playlist.name) {
                                model.addSong(song, to: playlist.id)
                            }
                        }
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(Theme.textMuted)
                }
            }
        }
        .padding(.vertical, 3)
    }
}
