package org.orbitmaps.app.nav

import org.json.JSONObject
import org.orbitmaps.app.geo.LngLat
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.TripState
import uniffi.ferrostar.VisualInstruction

/** A posted speed limit in the unit of its sign (km/h in most countries, mph in the US and UK). */
data class SpeedLimit(val value: Int, val unit: String)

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
    val remainingM: Double,
    val remainingS: Double,
    val travelled: Double,
    val routeLength: Double,
    val speedLimit: SpeedLimit?,
    val position: LngLat,
    val offRoute: Boolean,
) {
    val fraction: Float get() = if (routeLength > 0) (travelled / routeLength).toFloat().coerceIn(0f, 1f) else 0f

    companion object {
        private const val THEN_WINDOW_M = 300.0

        fun from(trip: TripState.Navigating, route: RouteInfo, destination: String?): HudState {
            val steps = trip.remainingSteps
            val current: RouteStep? = steps.firstOrNull()
            val visual: VisualInstruction? = trip.visualInstruction ?: current?.visualInstructions?.firstOrNull()
            val primary = visual?.primaryContent
            val maneuver = if (primary != null) {
                Maneuver.from(primary, current?.drivingSide, nextStepExit(steps))
            } else {
                Maneuver("arrive")
            }
            val lanes = (visual?.subContent?.laneInfo ?: primary?.laneInfo).orEmpty().map {
                Lane(it.directions, it.active, it.activeDirection)
            }
            val nextStep = steps.getOrNull(1)
            val then = if (nextStep != null && nextStep.distance < THEN_WINDOW_M) {
                steps.getOrNull(1)?.visualInstructions?.firstOrNull()?.primaryContent?.let {
                    Maneuver.from(it, nextStep.drivingSide)
                }
            } else {
                null
            }
            val road = primary?.text?.takeIf { it.isNotBlank() } ?: nextStep?.roadName
            val remaining = trip.progress.distanceRemaining
            val snapped = trip.snappedUserLocation.coordinates
            return HudState(
                maneuver = maneuver,
                distanceToNext = trip.progress.distanceToNextManeuver,
                verb = maneuver.verb(),
                target = maneuver.target(road, destination),
                lanes = lanes,
                then = then,
                road = current?.roadName.orEmpty(),
                remainingM = remaining,
                remainingS = trip.progress.durationRemaining,
                travelled = (route.length - remaining).coerceIn(0.0, route.length),
                routeLength = route.length,
                speedLimit = speedLimit(trip.annotationJson),
                position = LngLat(snapped.lng, snapped.lat),
                offRoute = trip.deviation is RouteDeviation.Deviation,
            )
        }

        /** Roundabout exit counts live on the step that follows the roundabout entry in OSRM output. */
        private fun nextStepExit(steps: List<RouteStep>): Int? = steps.firstOrNull()?.roundaboutExitNumber?.toInt()

        /** Posted limit from Valhalla's per-segment annotation ({"maxspeed":{"speed":50,"unit":"km/h"}}). */
        fun speedLimit(annotationJson: String?): SpeedLimit? {
            if (annotationJson.isNullOrBlank()) return null
            val max = runCatching { JSONObject(annotationJson).optJSONObject("maxspeed") }.getOrNull() ?: return null
            if (!max.has("speed")) return null
            val v = max.optDouble("speed")
            if (!v.isFinite() || v <= 0) return null
            return SpeedLimit(v.toInt(), if (max.optString("unit") == "mph") "mph" else "km/h")
        }
    }
}
