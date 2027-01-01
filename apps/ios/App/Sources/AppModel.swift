import Foundation
import Combine
import OrbitKit

/// The app-wide state the SwiftUI screens observe. It owns the `PackStore` and
/// exposes the installed regions and the map sources derived from them. This is
/// the iPhone peer of the Android `AppViewModel`'s pack/map wiring — kept small
/// here, growing screen by screen toward parity.
///
/// Offline-first: on launch it lists what is already on the phone and shows the
/// map from those packs. Fetching `packs.json` and downloading a region is the
/// next step (the download pipeline is a stub in `PackStore`, see OrbitKit).
@MainActor
final class AppModel: ObservableObject {
    /// Default pack mirror. The Android app makes this a setting; the iPhone app
    /// will too. Neutral default: the project's own published packs release.
    static let defaultPackBaseURL = "https://github.com/namanwtf/orbit/releases/download/packs-latest"

    @Published private(set) var installed: [InstalledRegion] = []
    @Published private(set) var regionSources: [RegionTiles] = []
    /// The catalogue fetched from `packs.json`, once loaded.
    @Published private(set) var catalogue: [RegionPack] = []
    @Published private(set) var status: String = "Starting…"

    let packStore: PackStore

    init() {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let root = support.appendingPathComponent("packs", isDirectory: true)
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        self.packStore = PackStore(root: root)
    }

    func start() async {
        reloadInstalled()
        status = installed.isEmpty
            ? "No regions yet — download one to use the map offline."
            : "\(installed.count) region(s) installed."
    }

    /// Re-read what is on the phone and rebuild the map's region sources.
    func reloadInstalled() {
        installed = packStore.installed()
        regionSources = installed.compactMap(RegionTiles.of)
    }

    /// Load the region catalogue from the pack mirror (real: small JSON, shared
    /// contract). Downloading a region is deferred to the ported pipeline.
    func loadCatalogue(baseURL: String = defaultPackBaseURL) async {
        do {
            let manifest = try await packStore.fetchManifest(baseURL: baseURL)
            catalogue = manifest.regions
            status = "\(manifest.regions.count) regions available."
        } catch {
            status = "Could not load the region list: \(error)"
        }
    }
}
