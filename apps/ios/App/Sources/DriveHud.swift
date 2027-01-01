import SwiftUI
import OrbitKit

/// The navigation HUD drawn over the map while a trip runs, built from one
/// `OrbitKit.HudState`. The iPhone peer of Android's `ui/NavHud` + `GlassTurnCard`
/// + `DriveSpeedPill` + `SatellitePanel`. Frosted panels, the turn card at the
/// top, the speed and posted-limit pill, and the trip rail — the same parts as
/// the web prototype and the Android app, drawn natively in SwiftUI.
///
/// Scaffold scope: layout and the fields each part reads are real; the visual
/// polish (sign styles per country, lane glyphs, 3D car, junction close-up,
/// satellite panel) is ported piece by piece. Nothing here invents data — every
/// value comes from the `HudState`, which on the full app is derived from a
/// Ferrostar trip snapshot plus the shared `GuidanceCore` logic.
struct DriveHud: View {
    let hud: HudState

    var body: some View {
        VStack(spacing: 12) {
            turnCard
            Spacer()
            HStack(alignment: .bottom) {
                tripRail
                Spacer()
                if let limit = hud.shownSpeedLimit { speedLimitSign(limit) }
            }
        }
        .padding(16)
    }

    // The turn card: the next maneuver's verb, target and distance, with lanes.
    private var turnCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(distanceText(hud.distanceToNext))
                .font(.system(size: 30, weight: .bold, design: .rounded))
            Text("\(hud.verb) \(hud.target)")
                .font(.title3.weight(.semibold))
                .lineLimit(2)
            if !hud.lanes.isEmpty {
                LaneStripView(lanes: hud.lanes)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }

    // The trip rail: distance and time left along the route.
    private var tripRail: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(etaText(hud.remainingS)).font(.headline)
            Text("\(distanceText(hud.remainingM)) left").font(.subheadline).foregroundStyle(.secondary)
        }
        .padding(.horizontal, 14).padding(.vertical, 10)
        .background(.ultraThinMaterial, in: Capsule())
    }

    // The speed-limit sign. A posted limit draws solid; an inferred one is
    // lighter, so a guess never reads as a posted sign (as on Android).
    private func speedLimitSign(_ limit: SpeedLimit) -> some View {
        Text("\(limit.value)")
            .font(.system(size: 22, weight: .heavy, design: .rounded))
            .frame(width: 58, height: 58)
            .background(Circle().fill(.white))
            .overlay(Circle().strokeBorder(.red, lineWidth: 5))
            .foregroundStyle(.black)
            .opacity(limit.inferred ? 0.6 : 1.0)
    }

    private func distanceText(_ metres: Double) -> String {
        metres >= 1000 ? String(format: "%.1f km", metres / 1000) : "\(Int(metres.rounded())) m"
    }

    private func etaText(_ seconds: Double) -> String {
        let mins = Int((seconds / 60).rounded())
        return mins >= 60 ? "\(mins / 60) h \(mins % 60) min" : "\(mins) min"
    }
}

/// The lane strip under the turn card. Real glyphs (arrows per allowed
/// direction, the advised lane highlighted) are ported from the shared lane
/// model; the scaffold draws a simple row so the layout is in place.
struct LaneStripView: View {
    let lanes: [Lane]
    var body: some View {
        HStack(spacing: 4) {
            ForEach(Array(lanes.enumerated()), id: \.offset) { _, lane in
                Image(systemName: laneSymbol(lane))
                    .foregroundStyle(lane.active ? .primary : .secondary)
                    .opacity(lane.active ? 1 : 0.4)
            }
        }
    }

    private func laneSymbol(_ lane: Lane) -> String {
        let d = lane.activeDirection ?? lane.directions.first ?? "straight"
        switch d {
        case "left", "slight left", "sharp left": return "arrow.turn.up.left"
        case "right", "slight right", "sharp right": return "arrow.turn.up.right"
        case "uturn": return "arrow.uturn.down"
        default: return "arrow.up"
        }
    }
}
