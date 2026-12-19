import SwiftUI

struct InternetView: View {
    @ObservedObject var model: MusicModel
    @Binding var showNowPlaying: Bool
    @State private var query = ""
    @State private var results: [OnlineTrack] = []
    @State private var isSearching = false
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            ZStack {
                Theme.background.ignoresSafeArea()
                VStack(spacing: 0) {
                    HStack(spacing: 8) {
                        TextField("Search songs on Deezer", text: $query)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .submitLabel(.search)
                            .onSubmit { runSearch() }
                            .padding(10)
                            .background(Theme.cardHigh)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                            .foregroundStyle(Theme.textPrimary)

                        Button {
                            runSearch()
                        } label: {
                            if isSearching {
                                ProgressView()
                            } else {
                                Image(systemName: "magnifyingglass")
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(Theme.violet)
                        .disabled(isSearching || query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 8)
                    .padding(.bottom, 6)

                    if let errorMessage = errorMessage {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 14)
                    }

                    if let status = model.statusMessage {
                        Text(status)
                            .font(.caption)
                            .foregroundStyle(Theme.textMuted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 14)
                            .padding(.top, 4)
                    }

                    if results.isEmpty {
                        VStack(spacing: 10) {
                            Spacer()
                            Image(systemName: "globe")
                                .font(.system(size: 40))
                                .foregroundStyle(Theme.accent)
                            Text("Search the internet")
                                .font(.title3.bold())
                                .foregroundStyle(Theme.textPrimary)
                            Text("Find songs on Deezer, stream 30-second previews, and download them to your library.")
                                .font(.subheadline)
                                .foregroundStyle(Theme.textMuted)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 30)
                            Spacer()
                        }
                    } else {
                        List {
                            ForEach(results) { track in
                                HStack(spacing: 10) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(track.title)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(Theme.textPrimary)
                                            .lineLimit(1)
                                        Text(track.artist)
                                            .font(.caption)
                                            .foregroundStyle(Theme.textMuted)
                                            .lineLimit(1)
                                        Text(track.album)
                                            .font(.caption2)
                                            .foregroundStyle(Theme.textMuted.opacity(0.8))
                                            .lineLimit(1)
                                    }
                                    Spacer()
                                    Text(Format.duration(track.duration))
                                        .font(.caption2)
                                        .foregroundStyle(Theme.textMuted)
                                    Button {
                                        model.toggleFavorite(track)
                                    } label: {
                                        Image(
                                            systemName: model.isFavorite(track) ? "heart.fill" : "heart"
                                        )
                                        .font(.title3)
                                        .foregroundStyle(
                                            model.isFavorite(track) ? Theme.accentPink : Theme.textMuted
                                        )
                                    }
                                    .buttonStyle(.plain)
                                    Menu {
                                        if model.playlists.isEmpty {
                                            Text("Create a playlist first")
                                        } else {
                                            ForEach(model.playlists) { playlist in
                                                Button(playlist.name) {
                                                    model.addOnlineTrack(track, to: playlist.id)
                                                }
                                            }
                                        }
                                    } label: {
                                        Image(systemName: "text.badge.plus")
                                            .font(.title3)
                                            .foregroundStyle(Theme.textMuted)
                                    }
                                    .buttonStyle(.plain)
                                    Button {
                                        model.playPreview(track)
                                    } label: {
                                        Image(systemName: "play.circle.fill")
                                            .font(.title2)
                                            .foregroundStyle(Theme.accent)
                                    }
                                    .buttonStyle(.plain)
                                    Button {
                                        Task { await model.downloadOnline(track) }
                                    } label: {
                                        Image(
                                            systemName: model.isDownloaded(trackId: String(track.id))
                                                ? "checkmark.circle.fill"
                                                : "arrow.down.circle"
                                        )
                                        .font(.title3)
                                        .foregroundStyle(Theme.accentPink)
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(model.isDownloaded(trackId: String(track.id)))
                                }
                                .listRowBackground(Theme.card)
                            }
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                        .background(Theme.background)
                    }
                }
            }
            .navigationTitle("Internet")
            .navigationBarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom) {
                if model.currentSong != nil {
                    MiniPlayerView(model: model, onOpen: { showNowPlaying = true })
                        .padding(.horizontal, 10)
                        .padding(.bottom, 6)
                }
            }
        }
    }

    private func runSearch() {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        isSearching = true
        errorMessage = nil
        Task { @MainActor in
            do {
                let found = try await DeezerClient.search(query: trimmed)
                results = found
                isSearching = false
                if found.isEmpty {
                    errorMessage = "No results found."
                }
            } catch {
                errorMessage = "Search failed: \(error.localizedDescription)"
                isSearching = false
            }
        }
    }
}
