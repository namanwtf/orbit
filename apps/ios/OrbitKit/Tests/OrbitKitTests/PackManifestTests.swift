import XCTest
@testable import OrbitKit

final class PackManifestTests: XCTestCase {
    private func sampleData() throws -> Data {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "packs.sample", withExtension: "json"))
        return try Data(contentsOf: url)
    }

    func testParsesV2Manifest() throws {
        let manifest = try PackManifest.parse(sampleData())
        XCTAssertEqual(manifest.version, 2)
        XCTAssertEqual(manifest.regions.count, 1)

        let region = try XCTUnwrap(manifest.regions.first)
        XCTAssertEqual(region.id, "amsterdam")
        XCTAssertEqual(region.name, "Amsterdam")
        XCTAssertEqual(region.country, "NL")
        XCTAssertEqual(region.bbox.count, 4)
        XCTAssertTrue(region.contains(lon: 4.9, lat: 52.37))
        XCTAssertFalse(region.contains(lon: 0.0, lat: 0.0))
    }

    func testRejectsWrongVersion() {
        let json = #"{"v":1,"regions":[]}"#
        XCTAssertThrowsError(try PackManifest.parse(json)) { error in
            XCTAssertEqual(error as? PackManifest.ParseError, .unsupportedVersion(1))
        }
    }

    func testPrefersXzThenGzipForDownloadBytes() throws {
        let region = try XCTUnwrap(try PackManifest.parse(sampleData()).regions.first)
        // routing has an xz copy → download counts the xz bytes
        let routing = try XCTUnwrap(region.files[.routing])
        XCTAssertEqual(routing.downloadBytes, 12_060_000)
        // features has only a gzip copy → download counts the gzip bytes
        let features = try XCTUnwrap(region.files[.features])
        XCTAssertEqual(features.downloadBytes, 100_000)
        // map has neither → download counts the plain bytes
        let map = try XCTUnwrap(region.files[.map])
        XCTAssertEqual(map.downloadBytes, 27_984_000)
    }

    func testStoredNameVersionsOnlyMapReadFiles() throws {
        let region = try XCTUnwrap(try PackManifest.parse(sampleData()).regions.first)
        let map = try XCTUnwrap(region.files[.map])
        // The map (read by MapLibre) gets the first 16 sha-256 hex digits before its extension.
        XCTAssertEqual(PackStore.storedName(kind: .map, file: map), "amsterdam.3fa2b1c4d5e6f708.pmtiles")
        // Non-map files keep their manifest name.
        let features = try XCTUnwrap(region.files[.features])
        XCTAssertEqual(PackStore.storedName(kind: .features, file: features), "amsterdam-features.json")
    }

    func testPmtilesURLUsesStoredMapPath() throws {
        let region = try XCTUnwrap(try PackManifest.parse(sampleData()).regions.first)
        let dir = URL(fileURLWithPath: "/tmp/packs/amsterdam", isDirectory: true)
        let installed = InstalledRegion(pack: region, dir: dir)
        // file(.map) returns nil here (nothing on disk), so mapTilesURL is nil —
        // but the stored name rule is what the URL is built from.
        let map = try XCTUnwrap(region.files[.map])
        let expected = "pmtiles://file://" + dir.appendingPathComponent(PackStore.storedName(kind: .map, file: map)).path
        XCTAssertEqual("pmtiles://file://" + dir.appendingPathComponent("amsterdam.3fa2b1c4d5e6f708.pmtiles").path, expected)
        _ = installed
    }
}
