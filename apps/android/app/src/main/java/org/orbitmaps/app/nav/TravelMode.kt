package org.orbitmaps.app.nav

import org.orbitmaps.app.features.RouteFeature

/** What marks the user's position on the follow camera. */
enum class Puck {
    /** The 3D car sprite (the 2D arrow when sprites are off or missing). */
    CAR,

    /** The 2D arrow: walking, cycling and riding a two-wheeler. */
    ARROW,
}

/**
 * How the user travels. Every mode is routed by the same Valhalla (on the
 * phone over the region pack's tiles, or the online server) with its own
 * costing, and changes what navigation shows:
 *
 *  - [DRIVE] (`auto`), [EV] (`auto` too: Valhalla has no EV-specific costing,
 *    so the electric car rides the same car roads, with its own EV route
 *    options and, on top, the charge-on-arrival estimate and charging stops
 *    ahead) and [TWO_WHEELER] (`motor_scooter`: scooters and light motorbikes,
 *    common in Asia, Africa and Latin America; never on motorways) are
 *    motorised: speed-limit sign, speed-camera alerts, tolls and cameras on the
 *    option cards, the route coloured by expected speed, the speed-zoomed
 *    heading-up camera;
 *  - [BIKE] (`bicycle`) and [WALK] (`pedestrian`) have none of that: one plain
 *    route colour, the arrow puck, a near-constant zoom (heading-up and
 *    slightly tilted on a bike, flat and north-up on foot) and a lower frame
 *    cap, since the map moves slowly.
 *
 * Nothing here depends on the country: driving side, units and sign styles
 * still come from the route and the region (guidance, RoadSigns).
 */
enum class TravelMode(val label: String, val costing: String) {
    DRIVE("Drive", "auto"),

    /**
     * Electric car: Valhalla has no energy/battery model, so EV is routed by the
     * same `auto` costing as [DRIVE] (its EV route options are the `auto` knobs that
     * matter to an electric car — keeping off motorways to hold range, tolls, ferries).
     * What makes the mode electric is the charging layer on top: the charge-on-arrival
     * estimate (ev/ChargingPlan) and charging stops ahead from the pack (ev/EvChargingAhead).
     */
    EV("EV", "auto"),
    TWO_WHEELER("Two-wheeler", "motor_scooter"),

    /** A pedal bicycle. Never "Bike" on screen: in much of the world (India among them) a bike is a motorbike. */
    BIKE("Bicycle", "bicycle"),
    WALK("Walk", "pedestrian");

    /** The short name under the mode's icon in the route sheet's mode selector (every tab is named). */
    val tabLabel: String get() = when (this) {
        DRIVE -> "Car"
        EV -> "EV"
        TWO_WHEELER -> "2-wheeler"
        BIKE -> "Bicycle"
        WALK -> "Walk"
    }

    /** What a screen reader says for the mode's tab. */
    val spokenLabel: String get() = when (this) {
        DRIVE -> "Car"
        EV -> "Electric car"
        TWO_WHEELER -> "Two-wheeler: scooter or motorbike"
        BIKE -> "Bicycle"
        WALK -> "Walk"
    }

    /** Motor traffic rules apply: posted and estimated speed limits, speed cameras, tolls. */
    val motorised: Boolean get() = this == DRIVE || this == EV || this == TWO_WHEELER

    /** An electric car: the charge-on-arrival estimate and charging stops ahead apply (ev/). */
    val electric: Boolean get() = this == EV

    /** Speed-limit sign (posted or estimated) on the HUD. */
    val showsSpeedLimit: Boolean get() = motorised

    /** Speed-camera alerts (chip, edge pulse, voice) and camera counts on the option cards. */
    val warnsSpeedCameras: Boolean get() = motorised

    /** Tolls and speed cameras counted along each option from the pack's road features. */
    val countsRoadFeatures: Boolean get() = motorised

    /** Car parks near the destination on the final approach (the pack lists car parks only). */
    val suggestsParking: Boolean get() = this == DRIVE || this == EV

    /** The route line and trip rail coloured by expected speed (a plain colour otherwise). */
    val colorsBySpeed: Boolean get() = motorised

    val puck: Puck get() = if (this == DRIVE || this == EV) Puck.CAR else Puck.ARROW

    /** Heading-up follow camera; false = north-up (on foot: the arrow turns, the map does not). */
    val headingUp: Boolean get() = this != WALK

    /**
     * Distance left (m, along the route) at which the trip counts as arrived
     * (once no turn is left, [Arrival]). Ferrostar's own end of the last step
     * comes at [endOfRouteAdvanceM], never farther out than this radius.
     */
    val arrivalRadiusM: Double get() = when (this) {
        DRIVE, EV -> 40.0 // the car stops at the kerb or a car park, not on the address point
        TWO_WHEELER -> 30.0
        BIKE -> 20.0
        WALK -> 12.0
    }

    /**
     * Distance (m) from the last step's end at which Ferrostar finishes the
     * route: 25 m in a vehicle (as before), the mode's [arrivalRadiusM] when
     * that is closer, so a walker is not told "You have arrived" 25 m out.
     */
    val endOfRouteAdvanceM: Int get() = minOf(FERROSTAR_END_OF_ROUTE_M, arrivalRadiusM.toInt())

    /**
     * How far (m) from the route a fix may be before Ferrostar counts it as off
     * the route and looks for a new one. On foot and by bike the paths that
     * lead elsewhere run much closer together than roads do.
     */
    val offRouteThresholdM: Double get() = when (this) {
        DRIVE, EV, TWO_WHEELER -> 50.0
        BIKE -> 30.0
        WALK -> 25.0
    }

    /**
     * "Then …" (turn card and voice) when the next maneuver follows within
     * this distance (m): about 20 seconds at the mode's pace, so on foot it is
     * the next corner, not one 300 m away.
     */
    val thenWindowM: Double get() = when (this) {
        DRIVE, EV, TWO_WHEELER -> 300.0
        BIKE -> 80.0
        WALK -> 30.0
    }

    /**
     * GPS interval (ms) navigation needs: walking pace moves the position a
     * metre or two per second, so a fix every 2 s is enough. The navigation
     * engine asks the GPS for it when the trip starts
     * (`SwitchingLocationProvider.fixIntervalMs`); outage bridging waits
     * longer at 2 s (`DeadReckoningProvider.outageAfterMs`).
     */
    val navigationFixIntervalMs: Long get() = if (this == WALK) 2_000L else 1_000L

    /** Frame cap while navigating (MapLibre renders only when something moves). */
    fun navigationMaxFps(batterySaver: Boolean): Int = when (this) {
        DRIVE, EV, TWO_WHEELER -> if (batterySaver) 20 else 30
        BIKE -> if (batterySaver) 15 else 20
        WALK -> if (batterySaver) 10 else 15
    }

    /**
     * The follow camera for this mode, from [CameraModel]'s driving pose. Motor
     * modes keep it (zoom by speed, extra tilt and zoom before maneuvers). A bike
     * stays heading-up at a near-constant zoom and a light tilt; on foot the map
     * is flat and north-up at street zoom. Only a small zoom-in before a turn
     * remains, so the camera hardly animates between fixes.
     */
    fun camera(drive: CameraPose, distanceToManeuver: Double): CameraPose {
        val k = 1 - (distanceToManeuver.coerceAtLeast(0.0) / SLOW_MANEUVER_ZONE_M).coerceAtMost(1.0)
        return when (this) {
            DRIVE, EV, TWO_WHEELER -> drive
            BIKE -> drive.copy(zoom = BIKE_ZOOM + 0.4 * k, pitch = BIKE_PITCH)
            WALK -> drive.copy(bearing = 0.0, zoom = WALK_ZOOM + 0.3 * k, pitch = 0.0)
        }
    }

    /** The HUD state with what does not apply to this mode removed (speed limits on foot or by bike). */
    fun hud(state: HudState): HudState =
        if (showsSpeedLimit || (state.speedLimit == null && state.inferredSpeedLimit == null)) state
        else state.copy(speedLimit = null, inferredSpeedLimit = null)

    /** Whether a trip with [remainingM] metres left (along the route) has arrived. */
    fun arrived(remainingM: Double): Boolean = remainingM <= arrivalRadiusM

    /** Road features to show and announce along the route: no speed cameras or tolls on foot or by bike. */
    fun alongRoute(ahead: List<RouteFeature>): List<RouteFeature> =
        if (warnsSpeedCameras) ahead else ahead.filter { it.feature.kind != "camera" && it.feature.kind != "toll" }

    companion object {
        val DEFAULT = DRIVE

        private const val SLOW_MANEUVER_ZONE_M = 120.0
        private const val FERROSTAR_END_OF_ROUTE_M = 25
        const val BIKE_ZOOM = 17.0
        const val BIKE_PITCH = 30.0
        const val WALK_ZOOM = 17.6

        /** Stored name to mode; anything unknown is the default (Drive). */
        fun parse(stored: String?): TravelMode = entries.firstOrNull { it.name == stored } ?: DEFAULT
    }
}
