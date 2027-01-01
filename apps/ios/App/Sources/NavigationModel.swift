import Foundation
import Combine
import OrbitKit
// Ferrostar (Swift) is the route-following core, the same engine the Android app
// uses through its Kotlin bindings. Its products are declared as SPM
// dependencies in ../project.yml (FerrostarCore for the state machine,
// FerrostarMapLibreUI for the follow camera/route overlay).
// import FerrostarCore

/// Drives route following and turns Ferrostar's trip state into an
/// `OrbitKit.HudState` for the HUD. The iPhone peer of Android's
/// `nav/NavigationEngine` + `Hud.from(...)`.
///
/// In the full app this owns a `FerrostarCore` configured with:
///   - a custom route provider that routes **on the device** over the region's
///     Valhalla tiles (the iOS side of `OfflineRouteProvider`), with an online
///     server as the opt-in fallback, exactly as on Android;
///   - a simulated or CoreLocation location provider (1 s while driving, 2 s on
///     foot);
///   - the shared `GuidanceCore` logic for inferred limits, lanes, junction
///     views and English phrasing.
/// The route/locate wiring is the next milestone; the scaffold exposes the HUD
/// plumbing and a simulated trip so the HUD is real and demonstrable without GPS
/// or a downloaded route.
@MainActor
final class NavigationModel: ObservableObject {
    @Published private(set) var hud: HudState?

    private var ticker: AnyCancellable?
    private var remaining: Double = 4200 // metres, demo

    /// Start a simulated trip so the HUD can be seen. The real entry point takes
    /// a computed route (on-device Valhalla) and feeds Ferrostar location
    /// updates; this just advances a demo state once a second.
    func startSimulatedTrip(near region: RegionTiles?) {
        let start = region.map { LngLat(lon: ($0.box.west + $0.box.east) / 2,
                                        lat: ($0.box.south + $0.box.north) / 2) }
            ?? LngLat(lon: 4.9, lat: 52.37)
        remaining = 4200
        publish(position: start, toNext: 350)
        ticker = Timer.publish(every: 1, on: .main, in: .common).autoconnect()
            .sink { [weak self] _ in self?.advance(start) }
    }

    func stop() {
        ticker?.cancel()
        ticker = nil
        hud = nil
    }

    private func advance(_ position: LngLat) {
        remaining = max(0, remaining - 90)
        if remaining == 0 { stop(); return }
        publish(position: position, toNext: max(40, remaining.truncatingRemainder(dividingBy: 600)))
    }

    private func publish(position: LngLat, toNext: Double) {
        hud = HudState(
            verb: "Turn right",
            target: "onto Ring Road",
            distanceToNext: toNext,
            road: "High Street",
            remainingM: remaining,
            remainingS: remaining / 12.0, // ~43 km/h demo pace
            lanes: [
                Lane(directions: ["straight"], active: false),
                Lane(directions: ["right"], active: true, activeDirection: "right"),
            ],
            speedLimit: SpeedLimit(value: 50, unit: "km/h"),
            position: position
        )
    }
}
