import SwiftUI

@main
@MainActor
struct DanielsMusicApp: App {
    @StateObject private var model: MusicModel
    @StateObject private var auth: AuthViewModel

    init() {
        let model = MusicModel()
        let auth = AuthViewModel(bridge: model)
        model.attachCloudSync(auth.syncManager)
        _model = StateObject(wrappedValue: model)
        _auth = StateObject(wrappedValue: auth)
    }

    var body: some Scene {
        WindowGroup {
            ContentView(model: model, auth: auth)
                .preferredColorScheme(.dark)
        }
    }
}
