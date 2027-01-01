import Foundation

/// A region as stored on the device: only the files that were downloaded and
/// verified. `pending` lists the kinds a first download still has to fetch;
/// while it is not empty the region is incomplete (not installed, not on the
/// map). Mirrors `InstalledRegion` on Android.
public struct InstalledRegion: Equatable {
    public let pack: RegionPack
    public let dir: URL
    public let pending: Set<PackKind>

    public init(pack: RegionPack, dir: URL, pending: Set<PackKind> = []) {
        self.pack = pack
        self.dir = dir
        self.pending = pending
    }

    public var complete: Bool { pending.isEmpty }

    /// The stored file of `kind`, or nil when it is not on the phone. Routing
    /// may be a folder of split tiles rather than a single tar.
    public func file(_ kind: PackKind) -> URL? {
        guard let f = pack.files[kind] else { return nil }
        let url = dir.appendingPathComponent(PackStore.storedName(kind: kind, file: f))
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    /// The map's PMTiles URL for MapLibre, or nil when the map file is absent.
    /// MapLibre Native (iOS) reads the archive in place through the same
    /// `pmtiles://file://…` scheme the Android app uses.
    public func mapTilesURL() -> String? {
        guard let map = file(.map) else { return nil }
        return "pmtiles://file://\(map.path)"
    }
}

public enum PackError: Error {
    case http(Int, String)
    case integrity(String)
    /// The heavy download/verify/resume path is not built yet in the scaffold.
    case notImplemented(String)
}

/// Receives byte-count updates while a region downloads. Mirrors the Android
/// store's `Progress` callback.
public protocol PackProgressSink: AnyObject {
    func onProgress(done: Int64, total: Int64)
}

/// Downloads, verifies and stores region packs under a root folder (the app's
/// Application Support directory). This is the iPhone peer of Android's
/// `org.orbitmaps.app.packs.PackStore`, and it reads the **same** `packs.json`
/// v2 manifest and writes the **same** on-disk layout, so a region built by the
/// one pack pipeline serves both apps byte for byte:
///
///   <root>/<region id>/<file name>          the verified files
///   <root>/<region id>/region.json          the manifest entry for what is present
///   <root>/<region id>/valhalla.json        the on-device router's config (see ValhallaConfig)
///
/// Files the map reads (`PackKind.readByMap`) are stored under a versioned name
/// — "amsterdam.<sha12>.pmtiles" — so an update in place never puts new bytes
/// behind a URL MapLibre already has open.
///
/// What is real in the scaffold: the manifest fetch, the storage-layout rules
/// (`storedName`), and reading back an installed region from `region.json`.
/// What is still a stub (the reason this is an unverified scaffold): the
/// streaming download with resume, SHA-256 verification, gzip/xz decompression,
/// the Valhalla-tar → tile-folder split, and delta apply. Each has a tested
/// Android counterpart to port; `install` throws `.notImplemented` until that
/// work lands and is checked on a device.
public final class PackStore {
    public static let regionJSON = "region.json"

    private let root: URL
    private let session: URLSession

    public init(root: URL, session: URLSession = .shared) {
        self.root = root
        self.session = session
    }

    // MARK: Manifest

    /// Fetch and parse `packs.json` from `baseURL`. Real: the manifest is small
    /// and the parse is shared with Android's contract (`PackManifest`).
    public func fetchManifest(baseURL: String) async throws -> PackManifest {
        guard let url = URL(string: PackPaths.join(baseURL, "packs.json")) else {
            throw PackError.http(0, "bad pack URL")
        }
        let (data, response) = try await session.data(from: url)
        if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
            throw PackError.http(http.statusCode, "packs.json: HTTP \(http.statusCode)")
        }
        return try PackManifest.parse(data)
    }

    // MARK: Read installed regions

    /// Regions whose every requested file is present and listed in `region.json`.
    public func installed() -> [InstalledRegion] {
        stored().filter { $0.complete }
    }

    /// Everything with a `region.json`: installed regions and incomplete first
    /// downloads. Reads the same metadata file the Android store writes.
    public func stored() -> [InstalledRegion] {
        let fm = FileManager.default
        guard let dirs = try? fm.contentsOfDirectory(at: root, includingPropertiesForKeys: nil) else {
            return []
        }
        return dirs.compactMap { read(dir: $0) }.sorted { $0.pack.name < $1.pack.name }
    }

    private func read(dir: URL) -> InstalledRegion? {
        let meta = dir.appendingPathComponent(PackStore.regionJSON)
        guard let data = try? Data(contentsOf: meta),
              let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let pack = try? RegionPack(json: o) else { return nil }
        let pending = ((o["pending"] as? [String]) ?? []).compactMap(PackKind.init(rawValue:))
        return InstalledRegion(pack: pack, dir: dir, pending: Set(pending))
    }

    // MARK: Install (stub — see type doc)

    /// Download `kinds` of `region` from `baseURL`, keeping files already
    /// present with the right hash. Not yet implemented on iPhone — the port of
    /// the streaming/verify/resume/decompress/split pipeline is the next step
    /// and must be verified on a device before it claims to work.
    public func install(baseURL: String, region: RegionPack, kinds: Set<PackKind>,
                        progress: PackProgressSink? = nil) async throws -> InstalledRegion {
        throw PackError.notImplemented(
            "PackStore.install: port the tested Android download pipeline (resume, SHA-256, gzip/xz, tar split, delta apply)"
        )
    }

    public func delete(id: String) -> Bool {
        guard let dir = regionDir(id) else { return false }
        return (try? FileManager.default.removeItem(at: dir)) != nil
    }

    private func regionDir(_ id: String) -> URL? {
        // Reject an id that would point outside root (path traversal).
        guard PackFile.isSafeName(id) else { return nil }
        return root.appendingPathComponent(id, isDirectory: true)
    }

    // MARK: Storage layout

    /// The name `file` of `kind` is stored under in the region folder. For the
    /// files the map reads (`PackKind.readByMap`) the manifest's name gets the
    /// first 16 hex digits of its SHA-256 before the extension
    /// ("amsterdam.pmtiles" → "amsterdam.3fa2b1c4d5e6f708.pmtiles"), so each
    /// version has a path of its own; other files keep the manifest's name.
    /// Byte-for-byte the same rule as Android's `PackStore.storedName`.
    public static func storedName(kind: PackKind, file: PackFile) -> String {
        guard PackKind.readByMap.contains(kind) else { return file.name }
        let tag = String(file.sha256.prefix(16)).lowercased()
        if let dot = file.name.lastIndex(of: "."), dot != file.name.startIndex {
            let stem = file.name[..<dot]
            let ext = file.name[dot...]
            return "\(stem).\(tag)\(ext)"
        }
        return "\(file.name).\(tag)"
    }
}
