import Foundation

/// Writes the Valhalla config for one region, pointed at the region's routing
/// tiles and stripped of everything that could reach the network or outside app
/// storage. The iPhone peer of Android's `ValhallaConfigWriter`: the same
/// `valhalla.json` contract next to the same `<id>-valhalla.tar`, so the
/// on-device router (Valhalla, reached through Ferrostar's Valhalla adapter)
/// reads the pack the pack pipeline built.
///
/// The routing file is either the pack's tile tar (memory-mapped by Valhalla)
/// or a folder of gzip-compressed tiles split out of it on download, which
/// Valhalla reads through `tile_dir`. On Android the split keeps a city pack
/// small on disk; the split is part of the download pipeline still to be ported
/// (see `PackStore`), so the scaffold documents both shapes and writes the
/// tar-extract config.
public enum ValhallaConfig {
    public static let fileName = "valhalla.json"

    /// Tile cache cap. Valhalla's server default is 1 GB; tiles from the tar are
    /// memory-mapped, so the cache only holds the decoded tiles a route touches.
    public static let maxCacheBytes: Int64 = 64 * 1024 * 1024

    /// Keys that make Valhalla fetch tiles over HTTP. None may survive.
    static let networkKeys = ["tile_url", "tile_url_gz", "tile_url_user_pw"]
    static let absentInputs = ["traffic_extract"]

    /// Build the config object for routing over the tile tar at `tarPath`.
    /// `defaults` is valhalla-mobile's bundled config for the engine version the
    /// app ships (a resource loaded at runtime); a test may pass its own.
    public static func build(defaults: [String: Any], tarPath: String, tileDirPath: String) -> [String: Any] {
        var config = base(defaults)
        var mjolnir = (config["mjolnir"] as? [String: Any]) ?? [:]
        mjolnir["tile_extract"] = tarPath
        mjolnir["tile_dir"] = tileDirPath
        mjolnir["max_cache_size"] = maxCacheBytes
        config["mjolnir"] = mjolnir
        return config
    }

    /// Build the config for routing over a folder of gzip-compressed tiles,
    /// the largest of which inflates to `largestTileBytes` (LRU memory cache,
    /// soft control so a route is never evicted mid-request).
    public static func buildForTiles(defaults: [String: Any], tileDirPath: String, largestTileBytes: Int64) -> [String: Any] {
        var config = base(defaults)
        var mjolnir = (config["mjolnir"] as? [String: Any]) ?? [:]
        mjolnir.removeValue(forKey: "tile_extract")
        mjolnir["tile_dir"] = tileDirPath
        mjolnir["use_lru_mem_cache"] = true
        mjolnir["lru_mem_cache_hard_control"] = false
        mjolnir["use_simple_mem_cache"] = false
        mjolnir["max_cache_size"] = tilesCacheBytes(largestTileBytes)
        config["mjolnir"] = mjolnir
        return config
    }

    /// Tile cache cap for a tile folder: twice the largest tile, at least
    /// `maxCacheBytes`, so Valhalla can always cache its biggest tile.
    public static func tilesCacheBytes(_ largestTileBytes: Int64) -> Int64 {
        max(maxCacheBytes, 2 * largestTileBytes)
    }

    private static func base(_ defaults: [String: Any]) -> [String: Any] {
        var config = defaults
        var mjolnir = (config["mjolnir"] as? [String: Any]) ?? [:]
        for k in networkKeys + absentInputs { mjolnir.removeValue(forKey: k) }
        config["mjolnir"] = mjolnir
        // No elevation tiles in packs: without the key Valhalla reports null heights.
        if var additional = config["additional_data"] as? [String: Any] {
            additional.removeValue(forKey: "elevation")
            config["additional_data"] = additional
        }
        return config
    }

    /// Serialise and write `valhalla.json` next to `routingPath`, unless an
    /// identical file is already there. Returns the written file's URL.
    @discardableResult
    public static func write(routing routingURL: URL, defaults: [String: Any]) throws -> URL {
        let dir = routingURL.deletingLastPathComponent()
        let isDir = (try? routingURL.resourceValues(forKeys: [.isDirectoryKey]))?.isDirectory ?? false
        let config: [String: Any]
        if isDir {
            // largestTileBytes would come from scanning the tile folder; 0 is a
            // placeholder until the tar-split lands (see PackStore).
            config = buildForTiles(defaults: defaults, tileDirPath: routingURL.path, largestTileBytes: 0)
        } else {
            config = build(defaults: defaults,
                           tarPath: routingURL.path,
                           tileDirPath: dir.appendingPathComponent("valhalla-tiles").path)
        }
        let data = try JSONSerialization.data(withJSONObject: config, options: [.prettyPrinted, .sortedKeys])
        let target = dir.appendingPathComponent(fileName)
        if let existing = try? Data(contentsOf: target), existing == data { return target }
        try data.write(to: target, options: .atomic)
        return target
    }
}
