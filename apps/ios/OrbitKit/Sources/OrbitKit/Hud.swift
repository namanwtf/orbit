import Foundation

/// A speed limit in the unit of its sign (km/h in most countries, mph in the US
/// and UK). `inferred` marks a guidance-core default where OSM has no posted
/// limit — drawn in a lighter "estimated" style, never as a posted sign.
/// Mirror of Android's `nav/SpeedLimit`.
public struct SpeedLimit: Equatable {
    public let value: Int
    public let unit: String
    public let inferred: Bool
    public let confidence: Double
    public init(value: Int, unit: String, inferred: Bool = false, confidence: Double = 1.0) {
        self.value = value
        self.unit = unit
        self.inferred = inferred
        self.confidence = confidence
    }
}

/// One lane in the turn card's lane strip: the directions it allows, whether it
/// is a lane to take for the maneuver, and which direction is advised.
public struct Lane: Equatable {
    public let directions: [String]
    public let active: Bool
    public let activeDirection: String?
    public init(directions: [String], active: Bool, activeDirection: String? = nil) {
        self.directions = directions
        self.active = active
        self.activeDirection = activeDirection
    }
}

/// Everything the navigation HUD draws, derived from one route-following trip
/// state. This is the iPhone peer of Android's `nav/HudState`: the same fields
/// the turn card, speed pill, trip rail and satellite panel read. In the
/// scaffold it is populated from a Ferrostar trip snapshot by the app's
/// `NavigationModel`; the derivation of lanes, junction views, inferred limits
/// and phrasing is the shared `GuidanceCore` logic (called through the
/// XCFramework) as on Android, and is wired up as the app grows.
public struct HudState: Equatable {
    /// Short verb for the next maneuver ("Turn right").
    public let verb: String
    /// What the maneuver is onto ("onto Ring Road").
    public let target: String
    /// Metres to the next maneuver.
    public let distanceToNext: Double
    /// The road currently being driven.
    public let road: String
    /// Metres left along the route.
    public let remainingM: Double
    /// Seconds left along the route.
    public let remainingS: Double
    /// Lane strip for the next maneuver.
    public let lanes: [Lane]
    /// The posted limit, never an inferred one.
    public let speedLimit: SpeedLimit?
    /// The inferred limit where the road has no posted one, kept apart so no
    /// screen shows a guess as a posted sign.
    public let inferredSpeedLimit: SpeedLimit?
    /// The shown position (snapped to the route while on it).
    public let position: LngLat
    public let offRoute: Bool

    public init(verb: String, target: String, distanceToNext: Double, road: String,
                remainingM: Double, remainingS: Double, lanes: [Lane] = [],
                speedLimit: SpeedLimit? = nil, inferredSpeedLimit: SpeedLimit? = nil,
                position: LngLat, offRoute: Bool = false) {
        self.verb = verb
        self.target = target
        self.distanceToNext = distanceToNext
        self.road = road
        self.remainingM = remainingM
        self.remainingS = remainingS
        self.lanes = lanes
        self.speedLimit = speedLimit
        self.inferredSpeedLimit = inferredSpeedLimit
        self.position = position
        self.offRoute = offRoute
    }

    /// The limit to draw: the posted one, else the inferred one (lighter style).
    public var shownSpeedLimit: SpeedLimit? { speedLimit ?? inferredSpeedLimit }
}
