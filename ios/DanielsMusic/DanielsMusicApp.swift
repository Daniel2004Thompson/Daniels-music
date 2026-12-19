import SwiftUI

@main
struct DanielsMusicApp: App {
    @StateObject private var model = MusicModel()

    var body: some Scene {
        WindowGroup {
            ContentView(model: model)
                .preferredColorScheme(.dark)
        }
    }
}
