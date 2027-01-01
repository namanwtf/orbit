import SwiftUI

/// The iPhone app's entry point. Mirrors the role of Android's `OrbitApp` +
/// `MainActivity`: it builds the app-wide model once and hands it to the first
/// screen. The whole app is offline-first — no account, no sign-in, no tracking
/// — exactly as on Android; see docs/privacy-charter.md.
@main
struct OrbitApp: App {
    @StateObject private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            MapScreen()
                .environmentObject(model)
                .task { await model.start() }
        }
    }
}
