import Foundation

/// A longitude/latitude point, in degrees. Mirror of Android's `geo/LngLat`.
public struct LngLat: Equatable {
    public var lon: Double
    public var lat: Double
    public init(lon: Double, lat: Double) {
        self.lon = lon
        self.lat = lat
    }
}

/// A west/south/east/north box in degrees. Mirror of `map/MapStack.Box`, enough
/// for the region-choice rules the map screen needs.
public struct GeoBox: Equatable {
    public let west, south, east, north: Double
    public init(west: Double, south: Double, east: Double, north: Double) {
        self.west = west
        self.south = south
        self.east = east
        self.north = north
    }

    /// From a manifest's [west, south, east, north] list.
    public init?(bbox: [Double]) {
        guard bbox.count == 4 else { return nil }
        self.init(west: bbox[0], south: bbox[1], east: bbox[2], north: bbox[3])
    }

    public var area: Double { max(0, east - west) * max(0, north - south) }

    public func contains(_ p: LngLat) -> Bool {
        p.lon >= west && p.lon <= east && p.lat >= south && p.lat <= north
    }
}

/// A downloaded region's map file as a vector source for MapLibre. Mirror of
/// `map/MapStack.RegionTiles`: the PMTiles URL is versioned per file so an
/// update is a new source, never new bytes behind an open URL.
public struct RegionTiles: Equatable {
    public let id: String
    public let box: GeoBox
    /// `pmtiles://file://…` of the stored map file.
    public let url: String

    public init(id: String, box: GeoBox, url: String) {
        self.id = id
        self.box = box
        self.url = url
    }

    /// The region's map source, or nil when its map file is not on the phone.
    public static func of(_ region: InstalledRegion) -> RegionTiles? {
        guard let url = region.mapTilesURL(), let box = GeoBox(bbox: region.pack.bbox) else { return nil }
        return RegionTiles(id: region.pack.id, box: box, url: url)
    }
}
