import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @ObservedObject var model: MusicModel
    @State private var selectedTab = 0
    @State private var showNowPlaying = false
    @State private var showImporter = false

    var body: some View {
        TabView(selection: $selectedTab) {
            LibraryView(
                model: model,
                showImporter: $showImporter,
                showNowPlaying: $showNowPlaying
            )
            .tabItem {
                Label("Library", systemImage: "music.note.list")
            }
            .tag(0)

            PlaylistsView(model: model, showNowPlaying: $showNowPlaying)
                .tabItem {
                    Label("Playlists", systemImage: "music.note.list")
                }
                .tag(1)

            InternetView(model: model, showNowPlaying: $showNowPlaying)
                .tabItem {
                    Label("Internet", systemImage: "globe")
                }
                .tag(2)
        }
        .tint(Theme.accent)
        .fileImporter(
            isPresented: $showImporter,
            allowedContentTypes: [.audio],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .success(let urls):
                model.importFiles(urls)
            case .failure(let error):
                model.statusMessage = "Import failed: \(error.localizedDescription)"
            }
        }
        .sheet(isPresented: $showNowPlaying) {
            NowPlayingView(model: model)
        }
    }
}
