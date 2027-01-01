import SwiftUI
import CoreLocation
import MapLibre
import OrbitKit

/// A SwiftUI wrapper around MapLibre Native's `MLNMapView`. This is the iPhone
/// peer of Android's `map/MapHost` + `MapController`: it hosts the native map
/// and points it at Orbit's style and at a downloaded region's PMTiles source.
///
/// The offline map reads the PMTiles archive straight from app storage through
/// the same `pmtiles://file://…` URL scheme the Android app uses (MapLibre
/// Native is one C++ core with both SDKs, so the archive, the style JSON and
/// the glyphs are shared as-is). Outside every region, and when not in Private
/// mode, the same style is pointed at the online world map instead.
///
/// Scaffold scope: this wires the map view and applies a style URL. The full
/// source-stacking logic (`map/MapStacking` on Android — draw region data where
/// it exists, the online map only to fill gaps, the world base underneath) is
/// ported as the app grows; `OrbitKit.RegionTiles` already carries the per-view
/// inputs it needs.
struct MapLibreMapView: UIViewRepresentable {
    /// The region sources to draw, bottom of the stack last. For the first trip
    /// the primary region's map is enough.
    let regions: [RegionTiles]
    /// Camera centre; nil leaves MapLibre's default.
    let center: LngLat?

    func makeUIView(context: Context) -> MLNMapView {
        let mapView = MLNMapView(frame: .zero)
        mapView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        mapView.logoView.isHidden = false // attribution stays; see About/licences
        applyStyle(to: mapView)
        if let c = center {
            mapView.setCenter(CLLocationCoordinate2D(latitude: c.lat, longitude: c.lon),
                              zoomLevel: 13, animated: false)
        }
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        applyStyle(to: mapView)
        if let c = center {
            mapView.setCenter(CLLocationCoordinate2D(latitude: c.lat, longitude: c.lon), animated: true)
        }
    }

    /// Point the map at the first region's PMTiles, or at the bundled/online
    /// style when there is none. In the full app the style is Orbit's own
    /// (exported from the shared theme tokens, the same JSON Android loads); the
    /// scaffold uses a style URL so the view is structurally real without
    /// bundling the whole style yet.
    private func applyStyle(to mapView: MLNMapView) {
        if let primary = regions.first {
            // The offline style references the region's PMTiles source by URL.
            // OrbitStyle (to port) builds this JSON from the theme tokens with an
            // "omt" vector source set to `primary.url`. Until it is bundled, the
            // PMTiles URL is what the style's source points at:
            mapView.styleURL = OrbitStyle.offlineStyleURL(pmtilesURL: primary.url)
        } else {
            mapView.styleURL = OrbitStyle.onlineOrBundledStyleURL()
        }
    }
}

/// Where the map's style JSON comes from. A thin stand-in for the ported
/// `map/OrbitStyle`: it will assemble Orbit's style from the shared theme tokens
/// and set the vector source to the region's PMTiles (offline) or the online
/// world map. For now it returns placeholder URLs so the wrapper compiles and
/// runs once the real style is bundled.
enum OrbitStyle {
    /// Offline style whose vector source is `pmtilesURL`. TODO: bundle Orbit's
    /// style JSON (from the shared theme tokens) and rewrite its source URL.
    static func offlineStyleURL(pmtilesURL: String) -> URL {
        // Placeholder: the bundled offline style, to be generated from the theme
        // tokens and to reference `pmtilesURL` as its "omt" source.
        Bundle.main.url(forResource: "orbit-offline-style", withExtension: "json")
            ?? URL(string: "https://demotiles.maplibre.org/style.json")!
    }

    /// Online/bundled fallback style for areas no region covers.
    static func onlineOrBundledStyleURL() -> URL {
        URL(string: "https://demotiles.maplibre.org/style.json")!
    }
}
