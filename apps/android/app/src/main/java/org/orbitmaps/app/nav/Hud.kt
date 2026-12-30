package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.JunctionView
import org.orbitmaps.app.guidance.LaneEstimates
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.guidance.SegmentAnnotation
import org.orbitmaps.guidance.DrivingSide as GDrivingSide
import org.orbitmaps.guidance.lanes.LaneStrip
import org.orbitmaps.guidance.phrasing.Instruction
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.DrivingSide
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripState
import uniffi.ferrostar.VisualInstruction

/**
 * A speed limit in the unit of its sign (km/h in most countries, mph in the US and UK).
 *
 * @property inferred not posted in OSM: guidance-core's default for the
 *   country, road class and area. Draw it in the lighter "inferred" style.
 * @property confidence 0..1 for inferred limits (1 for posted ones).
 */
data class SpeedLimit(val value: Int, val unit: String, val inferred: Boolean = false, val confidence: Double = 1.0)

/** Everything the navigation HUD draws, derived from one Ferrostar trip state. */
data class HudState(
    val maneuver: Maneuver,
    val distanceToNext: Double,
    val verb: String,
    val target: String,
    val lanes: List<Lane>,
    /** Maneuver right after the next one when it follows closely ("Then …"). */
    val then: Maneuver?,
    val road: String,
    /** Distance left along the route, in Ferrostar's metres (arrival radius, trip pill). */
    val remainingM: Double,
    val remainingS: Double,
    /**
     * Distance along the route geometry to the shown position, in the line's own metres
     * (`RouteInfo.cum`, `RouteInfo.lineLength`): the units of the camera, route snapping,
     * junction slices and road features. Never Ferrostar's metres, snapped or not.
     */
    val travelled: Double,
    /** `RouteInfo.lineLength`: [travelled] / [routeLength] is the fraction driven. */
    val routeLength: Double,
    /**
     * The posted limit (OSM `maxspeed`); never an inferred one. The route's, from its annotations, unless
     * the car is settled on a road beside the route: then that road's ([OtherRoadLimit]).
     */
    val speedLimit: SpeedLimit?,
    val position: LngLat,
    val offRoute: Boolean,
    /**
     * Where the road has no posted limit: the inferred one ([SpeedLimit.inferred]),
     * kept apart from [speedLimit] so no screen shows a guess as a posted sign.
     */
    val inferredSpeedLimit: SpeedLimit? = null,
    /** guidance-core lane model (router lanes, or estimated ones at a split: [lanesEstimated]). */
    val laneStrip: LaneStrip? = null,
    /** English turn card and voice text for the next maneuver at the current distance, in the driver's units. */
    val instruction: Instruction? = null,
    /** Junction schematic for an upcoming fork or exit, when one is close. */
    val junction: JunctionView? = null,
    /**
     * [position] is dead-reckoned along the route through a GPS outage (a
     * tunnel), not measured; the UI may show it in a subtle "estimated" state.
     */
    val estimated: Boolean = false,
    /** Heading to show (degrees from north), from the heading arbiter; null when none can be trusted ("—"). */
    val heading: Double? = null,
    /** [position] is on the route line; false when the fix is too far from it for its accuracy (raw position shown). */
    val onRouteLine: Boolean = true,
    /** The stationary deadband holds the car (a red light): the camera and the puck stay exactly where they are. */
    val held: Boolean = false,
    /**
     * [lanes] are estimated from the map's lane counts at a split, not the router's lane
     * data ([org.orbitmaps.app.guidance.LaneEstimates]): drawn and described as an estimate.
     */
    val lanesEstimated: Boolean = false,
    /**
     * A sharp bend of the road comes before the step's maneuver ([RouteBends]): the card shows it
     * first ([BendCue.hud]); this keeps the maneuver it put off, for the junction picture.
     */
    val bend: BendAhead? = null,
    /**
     * The sharp bend of the current step farthest before its maneuver ([RouteBends]), passed or
     * not, in metres before the maneuver; null when the step has none. The junction picture
     * starts before it, so it shows the bend and then the turn.
     */
    val stepBendM: Double? = null,
    /**
     * The remaining time to SHOW (seconds): [remainingS] eased toward what the car is actually doing
     * when it is moving slower than the route was planned for ([EtaCorrection]). Equal to [remainingS]
     * unless a correction applies. Display only — the trip bar, overview, per-stop lines and
     * notification read this; routing, guidance and arrival detection keep the router's [remainingS].
     */
    val remainingSShown: Double = remainingS,
) {
    /** The limit to draw: the posted one, else the inferred one (in its lighter style). */
    val shownSpeedLimit: SpeedLimit? get() = speedLimit ?: inferredSpeedLimit

    val fraction: Float get() = if (routeLength > 0) (travelled / routeLength).toFloat().coerceIn(0f, 1f) else 0f

    companion object {
        /**
         * The driving side of the step [offset] steps ahead from the route/country
         * guidance, for a step whose router left drivingSide unset (same fallback
         * RouteGuidance.build applies), so U-turn and roundabout icons keep their
         * left-hand-traffic geometry.
         */
        private fun guidedSide(guidance: RouteGuidance?, steps: List<RouteStep>, offset: Int): DrivingSide? {
            if (guidance == null) return null
            val guided = guidance.step(guidance.stepIndex(steps.size) + offset) ?: return null
            return if (guided.drivingSide == GDrivingSide.LEFT) DrivingSide.LEFT else DrivingSide.RIGHT
        }

        /** Junction views appear this far before the fork or exit. */
        const val JUNCTION_WINDOW_M = 800.0

        fun from(trip: TripState.Navigating, route: RouteInfo, destination: String?, guidance: RouteGuidance? = null, etaFactor: Double = 1.0): HudState {
            val steps = trip.remainingSteps
            val current: RouteStep? = steps.firstOrNull()
            val visual: VisualInstruction? = trip.visualInstruction ?: current?.visualInstructions?.firstOrNull()
            val primary = visual?.primaryContent
            val i = guidance?.stepIndex(steps.size)
            val maneuver = if (primary != null) {
                Maneuver.from(primary, current?.drivingSide ?: guidedSide(guidance, steps, 0), Maneuver.roundaboutExit(primary, steps.getOrNull(1)), current, steps.getOrNull(1), steps.getOrNull(2))
                    .copy(roadKind = if (guidance != null && i != null) guidance.roadKind(i) else null)
            } else {
                Maneuver("arrive")
            }
            val banner = (visual?.subContent?.laneInfo ?: primary?.laneInfo).orEmpty().map {
                Lane(it.directions, it.active, it.activeDirection)
            }
            // Lanes the map data closes to cars (bus, car-pool, no access): drawn with a ✕, never advised.
            val lanes = if (guidance != null && i != null) guidance.closedLanes(i, banner) else banner
            val nextStep = steps.getOrNull(1)
            // "Then …" within the travel mode's window (300 m by car, 30 m on foot), never the
            // roundabout's own exit after its entry (Maneuver.chainsThen).
            val then = if (nextStep != null && nextStep.distance < route.mode.thenWindowM) {
                steps.getOrNull(1)?.visualInstructions?.firstOrNull()?.primaryContent?.let {
                    Maneuver.from(it, nextStep.drivingSide ?: guidedSide(guidance, steps, 1), Maneuver.roundaboutExit(it, steps.getOrNull(2)), nextStep, steps.getOrNull(2), steps.getOrNull(3))
                }?.takeIf { Maneuver.chainsThen(maneuver.type, it.type) }
            } else {
                null
            }
            val road = Maneuver.bannerRoad(primary?.text, nextStep?.roadName)
            val remaining = trip.progress.distanceRemaining
            // Ferrostar counts in the route's metres; everything drawn counts along the line.
            val travelled = route.toLineMetres((route.length - remaining).coerceIn(0.0, route.length)).coerceIn(0.0, route.lineLength)
            val snapped = trip.snappedUserLocation.coordinates
            val position = LngLat(snapped.lng, snapped.lat)
            val annotation = SegmentAnnotation.parse(trip.annotationJson)
            val toNext = trip.progress.distanceToNextManeuver
            val strip = if (guidance != null && i != null) guidance.lanes(i, lanes) else null
            // No router lanes, but an estimate from the lane counts at the split: the card draws it as one.
            val lanesEstimated = lanes.size < 2 && LaneEstimates.isEstimate(strip)
            val shownLanes = if (lanesEstimated && strip != null) LaneEstimates.toLanes(strip) else lanes
            val state = HudState(
                maneuver = maneuver,
                distanceToNext = trip.progress.distanceToNextManeuver,
                verb = maneuver.verb(),
                target = maneuver.target(road, destination),
                lanes = shownLanes,
                then = then,
                road = current?.roadName.orEmpty(),
                remainingM = remaining,
                remainingS = trip.progress.durationRemaining,
                // Display-only nudge toward the car's actual pace; the router's own seconds stay in [remainingS].
                remainingSShown = EtaCorrection.correctedRemainingS(trip.progress.durationRemaining, etaFactor, remaining, route.length),
                travelled = travelled,
                routeLength = route.lineLength,
                speedLimit = posted(annotation),
                position = position,
                offRoute = offRoute(trip.deviation),
                inferredSpeedLimit = if (guidance != null && i != null) guidance.inferredLimit(annotation, i, position, route.roadAt(travelled)) else null,
                laneStrip = strip,
                instruction = if (guidance != null && i != null) guidance.instruction(i, toNext, strip, nextStep?.distance) else null,
                junction = if (guidance != null && i != null && toNext <= JUNCTION_WINDOW_M) guidance.step(i)?.junction else null,
                lanesEstimated = lanesEstimated,
            )
            // A sharp bend before the maneuver is the next thing to do (by car or scooter): said first.
            val stepIndex = route.bends.stepCount - steps.size
            val stepBends = if (route.mode.motorised && current != null) route.bends.onStep(stepIndex) else emptyList()
            if (stepBends.isEmpty()) return state
            val withBends = state.copy(stepBendM = stepBends.maxOf { it.beforeManeuverM })
            val bend = if (state.offRoute) null else stepBends.firstOrNull { toNext > it.beforeManeuverM }
            return if (bend != null) BendCue.hud(withBends, bend, toNext) else withBends
        }

        /**
         * Off the route entirely, by Ferrostar's measure (the drive screen then asks the app's own
         * judgement, nav/RerouteShown). Off the current step but on a later one is not: the car is on its
         * route (a step not yet left, nav/StepCatchUp), so it stays drawn on the line and the turn
         * card does not say "Rerouting…" for a route that is not being replaced.
         */
        fun offRoute(deviation: RouteDeviation): Boolean =
            deviation is RouteDeviation.Deviation && deviation.kind is DeviationKind.CompletelyOffRoute

        /** Posted limit from Valhalla's per-segment annotation ({"maxspeed":{"speed":50,"unit":"km/h"}}). */
        fun speedLimit(annotationJson: String?): SpeedLimit? = posted(SegmentAnnotation.parse(annotationJson))

        private fun posted(a: SegmentAnnotation): SpeedLimit? {
            val v = a.maxspeed ?: return null
            return SpeedLimit(v, a.maxspeedUnit ?: "km/h")
        }
    }
}
