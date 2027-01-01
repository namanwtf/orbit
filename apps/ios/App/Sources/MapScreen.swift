import SwiftUI
import OrbitKit

/// The app's main screen: the map filling the view, with the drive HUD over it
/// while a trip is running and a small status line otherwise. The iPhone peer
/// of the Android map screen in `ui/` — kept minimal in the scaffold, laid out
/// to grow into the same parts (search bar, place card, route options, trip
/// controls).
struct MapScreen: View {
    @EnvironmentObject private var model: AppModel
    @StateObject private var nav = NavigationModel()

    var body: some View {
        ZStack(alignment: .top) {
            MapLibreMapView(
                regions: model.regionSources,
                center: model.regionSources.first.map { LngLat(lon: $0.box.west, lat: $0.box.south) }
            )
            .ignoresSafeArea()

            if let hud = nav.hud {
                DriveHud(hud: hud)
                    .transition(.move(edge: .top))
            } else {
                statusBar
            }
        }
        .overlay(alignment: .bottom) {
            if nav.hud == nil { bottomBar }
        }
    }

    private var statusBar: some View {
        Text(model.status)
            .font(.callout)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(.ultraThinMaterial, in: Capsule())
            .padding(.top, 8)
    }

    private var bottomBar: some View {
        HStack(spacing: 12) {
            Button {
                Task { await model.loadCatalogue() }
            } label: {
                Label("Regions", systemImage: "square.and.arrow.down")
            }
            Spacer()
            // A real trip starts from a route; here it runs the simulated demo
            // trip so the HUD can be seen without GPS. Mirrors Ferrostar's
            // simulated-location provider used in the Android emulator tests.
            Button {
                nav.startSimulatedTrip(near: model.regionSources.first)
            } label: {
                Label("Demo drive", systemImage: "location.north.line.fill")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .padding(16)
    }
}
