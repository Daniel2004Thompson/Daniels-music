import SwiftUI

struct PlaylistsView: View {
    @ObservedObject var model: MusicModel
    @Binding var showNowPlaying: Bool
    @State private var showNewPlaylist = false
    @State private var newPlaylistName = ""

    var body: some View {
        NavigationStack {
            ZStack {
                Theme.background.ignoresSafeArea()
                if model.playlists.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "music.note.list")
                            .font(.system(size: 40))
                            .foregroundStyle(Theme.accent)
                        Text("No playlists yet")
                            .font(.title3.bold())
                            .foregroundStyle(Theme.textPrimary)
                        Text("Create a playlist, then add songs from your library.")
                            .font(.subheadline)
                            .foregroundStyle(Theme.textMuted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 30)
                        Button {
                            showNewPlaylist = true
                        } label: {
                            Label("New playlist", systemImage: "plus")
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.violet)
                    }
                } else {
                    List {
                        ForEach(model.playlists) { playlist in
                            NavigationLink {
                                PlaylistDetailView(
                                    model: model,
                                    playlistId: playlist.id,
                                    showNowPlaying: $showNowPlaying
                                )
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: "music.note.list")
                                        .foregroundStyle(Theme.accent)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(playlist.name)
                                            .font(.headline)
                                            .foregroundStyle(Theme.textPrimary)
                                        Text("\(playlist.songIds.count) song\(playlist.songIds.count == 1 ? "" : "s")")
                                            .font(.caption)
                                            .foregroundStyle(Theme.textMuted)
                                    }
                                }
                            }
                            .listRowBackground(Theme.card)
                        }
                        .onDelete { offsets in
                            for index in offsets {
                                model.deletePlaylist(model.playlists[index])
                            }
                        }
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .background(Theme.background)
                }
            }
            .navigationTitle("Playlists")
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button {
                        showNewPlaylist = true
                    } label: {
                        Image(systemName: "plus")
                    }
                }
            }
            .alert("New playlist", isPresented: $showNewPlaylist) {
                TextField("Playlist name", text: $newPlaylistName)
                Button("Create") {
                    _ = model.createPlaylist(named: newPlaylistName)
                    newPlaylistName = ""
                }
                Button("Cancel", role: .cancel) {
                    newPlaylistName = ""
                }
            }
            .safeAreaInset(edge: .bottom) {
                if model.currentSong != nil {
                    MiniPlayerView(model: model, onOpen: { showNowPlaying = true })
                        .padding(.horizontal, 10)
                        .padding(.bottom, 6)
                }
            }
        }
    }
}

struct PlaylistDetailView: View {
    @ObservedObject var model: MusicModel
    let playlistId: String
    @Binding var showNowPlaying: Bool

    private var playlist: SavedPlaylist? {
        model.playlists.first { $0.id == playlistId }
    }

    private var songs: [Song] {
        guard let playlist = playlist else { return [] }
        return model.tracks(in: playlist)
    }

    var body: some View {
        ZStack {
            Theme.background.ignoresSafeArea()
            if songs.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "music.note")
                        .font(.system(size: 38))
                        .foregroundStyle(Theme.accent)
                    Text("No songs in this playlist")
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    Text("Use the menu on a song in your library to add it here.")
                        .font(.subheadline)
                        .foregroundStyle(Theme.textMuted)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 30)
                }
            } else {
                List {
                    ForEach(songs) { song in
                        SongRow(model: model, song: song, queue: songs)
                            .listRowBackground(Theme.card)
                            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                Button(role: .destructive) {
                                    model.removeSong(song, from: playlistId)
                                } label: {
                                    Label("Remove", systemImage: "trash")
                                }
                            }
                    }
                }
                .listStyle(.plain)
                .scrollContentBackground(.hidden)
                .background(Theme.background)
            }
        }
        .navigationTitle(playlist?.name ?? "Playlist")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Menu {
                    Button {
                        model.playAll(songs, shuffled: false)
                    } label: {
                        Label("Play all", systemImage: "play.fill")
                    }
                    Button {
                        model.playAll(songs, shuffled: true)
                    } label: {
                        Label("Shuffle", systemImage: "shuffle")
                    }
                } label: {
                    Image(systemName: "play.circle")
                }
                .disabled(songs.isEmpty)
            }
        }
        .safeAreaInset(edge: .bottom) {
            if model.currentSong != nil {
                MiniPlayerView(model: model, onOpen: { showNowPlaying = true })
                    .padding(.horizontal, 10)
                    .padding(.bottom, 6)
            }
        }
    }
}
