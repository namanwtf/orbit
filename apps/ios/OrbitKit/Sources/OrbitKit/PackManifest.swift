import Foundation

/// The region-pack manifest (`packs.json`) shared by the packs CI, the Android
/// app and the iPhone app. This is a faithful Swift port of the Android
/// contract (`org.orbitmaps.app.packs.PackManifest`); the same bytes parse on
/// both platforms, because the packs are the same files on the same server.
///
///     {"v":2,"generated":"<ISO8601>","regions":[{"id","name","bbox","center",
///       "version","country"?,"files":{"map":{name,bytes,sha256},"search":{…},
///       "features":{…},"routing":{…}}}]}
///
/// Only the fields the first iPhone trip needs are modelled here; unknown keys
/// (the world-catalog `continent`/`parent`/`path`, `built_at`, `deck_ramp_units`,
/// …) are ignored, exactly as an older reader ignores a newer builder's extras.
/// They are added as the app grows toward parity — the Android model lists the
/// full set.
public struct PackManifest: Equatable {
    public static let supportedVersion = 2

    public let version: Int
    public let generated: String
    public let regions: [RegionPack]

    public init(version: Int, generated: String, regions: [RegionPack]) {
        self.version = version
        self.generated = generated
        self.regions = regions
    }

    public enum ParseError: Error, Equatable {
        case notAnObject
        case unsupportedVersion(Int)
        case missingRegions
        case badRegion(String)
    }

    /// Parse the manifest JSON. Throws on a version other than v2 or on a
    /// missing `regions` array, to mirror `PackManifest.parse`.
    public static func parse(_ data: Data) throws -> PackManifest {
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ParseError.notAnObject
        }
        let v = (root["v"] as? Int) ?? 0
        guard v == supportedVersion else { throw ParseError.unsupportedVersion(v) }
        guard let regionsJson = root["regions"] as? [[String: Any]] else {
            throw ParseError.missingRegions
        }
        let regions = try regionsJson.map { try RegionPack(json: $0) }
        return PackManifest(
            version: v,
            generated: (root["generated"] as? String) ?? "",
            regions: regions
        )
    }

    public static func parse(_ json: String) throws -> PackManifest {
        try parse(Data(json.utf8))
    }
}

/// What a pack file is for. The raw values are the exact keys used in
/// `packs.json` and on Android (`PackKind`).
public enum PackKind: String, CaseIterable {
    case map = "map"
    case search = "search"
    case features = "features"
    case routing = "routing"
    case terrain = "terrain"
    case contours = "contours"
    case searchIndex = "search-index-v2"

    /// Files the app downloads by default: everything it can use offline.
    public static let defaultKinds: Set<PackKind> = [.map, .search, .features, .routing, .searchIndex]

    /// The PMTiles files the map reads by URL; each version is stored under a
    /// name of its own so an update is a new URL, never new bytes behind an
    /// open one (see `PackStore.storedName`).
    public static let readByMap: Set<PackKind> = [.map, .terrain, .contours]
}

/// One published pack file. `name`, `bytes` and `sha256` describe the file
/// uncompressed. `gzip`/`xz` are smaller transport copies the store prefers
/// (xz first, then gzip, then the plain file); `delta` rebuilds the map from a
/// specific previous map. A file may carry its own absolute `url`.
public struct PackFile: Equatable {
    public let name: String
    public let bytes: Int64
    public let sha256: String
    public let gzip: PackFile?
    public let xz: PackFile?
    public let delta: PackDelta?
    public let url: String?

    public init(name: String, bytes: Int64, sha256: String,
                gzip: PackFile? = nil, xz: PackFile? = nil,
                delta: PackDelta? = nil, url: String? = nil) {
        self.name = name
        self.bytes = bytes
        self.sha256 = sha256
        self.gzip = gzip
        self.xz = xz
        self.delta = delta
        self.url = url
    }

    /// Bytes the store downloads for this file: the xz copy's, else the gzip
    /// copy's, else the plain file's.
    public var downloadBytes: Int64 { xz?.bytes ?? gzip?.bytes ?? bytes }

    /// Where to fetch this file from: its own `url`, else `baseUrl` + "/" + name.
    public func downloadURL(baseURL: String) -> String { url ?? PackPaths.join(baseURL, name) }

    /// A file name from the network must never escape the region folder.
    static func isSafeName(_ name: String) -> Bool {
        !name.isEmpty && !name.contains("/") && !name.contains("\\") && name != "." && name != ".."
    }

    static func isSha256(_ s: String) -> Bool {
        s.count == 64 && s.allSatisfy { $0.isHexDigit }
    }

    init(json o: [String: Any], kind: PackKind?) throws {
        guard let name = o["name"] as? String, PackFile.isSafeName(name) else {
            throw PackManifest.ParseError.badRegion("invalid file name")
        }
        let sha = ((o["sha256"] as? String) ?? "").lowercased()
        guard PackFile.isSha256(sha) else {
            throw PackManifest.ParseError.badRegion("invalid sha256 for \(name)")
        }
        self.name = name
        self.bytes = PackFile.long(o["bytes"])
        self.sha256 = sha
        self.url = PackPaths.parseURL(o["url"])
        // A malformed copy is ignored: the plain file still works.
        func copy(_ key: String) -> PackFile? {
            guard let g = o[key] as? [String: Any],
                  let n = g["name"] as? String, PackFile.isSafeName(n),
                  let s = (g["sha256"] as? String)?.lowercased(), PackFile.isSha256(s) else { return nil }
            let b = PackFile.long(g["bytes"])
            guard b > 0 else { return nil }
            return PackFile(name: n, bytes: b, sha256: s, url: PackPaths.parseURL(g["url"]))
        }
        self.gzip = copy("gzip").flatMap { $0.name != name ? $0 : nil }
        self.xz = kind != nil ? copy("xz").flatMap { $0.name != name ? $0 : nil } : nil
        // A delta applies to the map only; a malformed one is ignored.
        if kind == .map, let d = o["delta"] as? [String: Any] {
            self.delta = PackDelta(json: d, mapName: name)
        } else {
            self.delta = nil
        }
    }

    static func long(_ any: Any?) -> Int64 {
        if let n = any as? Int64 { return n }
        if let n = any as? Int { return Int64(n) }
        if let n = any as? Double { return Int64(n) }
        if let n = any as? NSNumber { return n.int64Value }
        return 0
    }
}

/// The map file's delta: a small file that rebuilds the map from the one
/// previous published map whose full SHA-256 is `base`. Only ever one delta,
/// against the immediately-previous map (no chains). The on-device apply is a
/// later change; this models the manifest entry so the store can recognise it.
public struct PackDelta: Equatable {
    public static let suffix = ".pmd"

    public let name: String
    public let bytes: Int64
    public let sha256: String
    public let base: String
    public let url: String?

    public init(name: String, bytes: Int64, sha256: String, base: String, url: String? = nil) {
        self.name = name
        self.bytes = bytes
        self.sha256 = sha256
        self.base = base
        self.url = url
    }

    init?(json d: [String: Any], mapName: String) {
        guard let name = d["name"] as? String, PackFile.isSafeName(name), name != mapName,
              let sha = (d["sha256"] as? String)?.lowercased(), PackFile.isSha256(sha),
              let base = (d["base"] as? String)?.lowercased(), PackFile.isSha256(base) else { return nil }
        let b = PackFile.long(d["bytes"])
        guard b > 0 else { return nil }
        self.name = name
        self.bytes = b
        self.sha256 = sha
        self.base = base
        self.url = PackPaths.parseURL(d["url"])
    }
}

/// One downloadable region.
public struct RegionPack: Equatable {
    public let id: String
    public let name: String
    /// west, south, east, north
    public let bbox: [Double]
    /// lon, lat
    public let center: [Double]
    public let version: String
    public let files: [PackKind: PackFile]
    /// Upper-case ISO 3166-1 alpha-2 code when the manifest declares one.
    public let country: String?

    public init(id: String, name: String, bbox: [Double], center: [Double],
                version: String, files: [PackKind: PackFile], country: String? = nil) {
        self.id = id
        self.name = name
        self.bbox = bbox
        self.center = center
        self.version = version
        self.files = files
        self.country = country
    }

    /// True when (lon, lat) lie inside the region's box, edges included.
    public func contains(lon: Double, lat: Double) -> Bool {
        lon >= bbox[0] && lon <= bbox[2] && lat >= bbox[1] && lat <= bbox[3]
    }

    /// Bytes downloaded to install `kinds` (xz/gzip copies counted where present).
    public func downloadBytes(for kinds: Set<PackKind>) -> Int64 {
        files.filter { kinds.contains($0.key) }.values.reduce(0) { $0 + $1.downloadBytes }
    }

    private static let idPattern = try! NSRegularExpression(pattern: "^[a-z0-9][a-z0-9_-]{0,63}$")

    init(json o: [String: Any]) throws {
        guard let id = o["id"] as? String else { throw PackManifest.ParseError.badRegion("missing id") }
        let whole = NSRange(id.startIndex..., in: id)
        guard RegionPack.idPattern.firstMatch(in: id, range: whole) != nil else {
            throw PackManifest.ParseError.badRegion("invalid id: \(id)")
        }
        guard let bbox = (o["bbox"] as? [Any])?.compactMap(RegionPack.double), bbox.count == 4 else {
            throw PackManifest.ParseError.badRegion("bbox must have 4 numbers (\(id))")
        }
        guard let center = (o["center"] as? [Any])?.compactMap(RegionPack.double), center.count == 2 else {
            throw PackManifest.ParseError.badRegion("center must have 2 numbers (\(id))")
        }
        guard let filesObj = o["files"] as? [String: Any] else {
            throw PackManifest.ParseError.badRegion("missing files (\(id))")
        }
        var files: [PackKind: PackFile] = [:]
        for (key, value) in filesObj {
            guard let kind = PackKind(rawValue: key), let f = value as? [String: Any] else { continue }
            files[kind] = try PackFile(json: f, kind: kind)
        }
        self.id = id
        self.name = (o["name"] as? String) ?? id
        self.bbox = bbox
        self.center = center
        self.version = (o["version"] as? String) ?? ""
        self.files = files
        let raw = (o["country"] as? String)?.trimmingCharacters(in: .whitespaces).uppercased()
        self.country = (raw?.count == 2 && raw?.allSatisfy { $0.isLetter } == true) ? raw : nil
    }

    static func double(_ any: Any) -> Double? {
        if let d = any as? Double { return d }
        if let n = any as? NSNumber { return n.doubleValue }
        return nil
    }
}

/// URL/path helpers shared by the manifest and the store, matching
/// `PackStore.join` / `PackFile.parseUrl` on Android.
public enum PackPaths {
    /// Base URL + file name, tolerating a missing trailing slash.
    public static func join(_ baseURL: String, _ name: String) -> String {
        var base = baseURL.trimmingCharacters(in: .whitespaces)
        while base.hasSuffix("/") { base.removeLast() }
        return base + "/" + name
    }

    /// The manifest's `url` when it is an absolute http(s) URL, else nil.
    public static func parseURL(_ raw: Any?) -> String? {
        guard let s = (raw as? String)?.trimmingCharacters(in: .whitespaces), !s.isEmpty else { return nil }
        let lower = s.lowercased()
        guard lower.hasPrefix("http://") || lower.hasPrefix("https://") else { return nil }
        return s
    }
}
