package org.orbitmaps.app.ui

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import org.orbitmaps.app.nav.OverSpeedMonitor
import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.nav.SpeedRun

/** A feature ahead with its distance from the car (m). */
data class Ahead(val feature: RoadFeature, val distance: Double)

/** Speed camera warning state for the HUD. */
data class CameraAlert(
    val distance: Double,
    /** Enforced limit (km/h) when the camera node carries one. */
    val limitKmh: Int?,
    val speeding: Boolean,
    /** Pulse the screen edge red: close to the camera, or speeding toward it. */
    val pulse: Boolean,
    /** The camera's own limit as its sign reads (km/h or mph), when the node carries one. */
    val limit: SpeedLimit? = null,
)

/**
 * What the in-drive panels show, from the pack's road features matched onto
 * the route (features/RoadFeatures). Pure functions: the HUD calls them once
 * per GPS fix.
 */
object RoadAhead {
    const val CAMERA_RANGE_M = 800.0
    const val CAMERA_PULSE_M = 300.0
    /** Final approach: parking suggestions appear from here on. */
    const val PARKING_APPROACH_M = 1_000.0

    /** Expected speed (km/h) of the route at [at] m, from the speed runs. */
    fun expectedKmh(runs: List<SpeedRun>, at: Double): Double? =
        runs.firstOrNull { at >= it.start && at < it.end }?.kmh ?: runs.lastOrNull()?.takeIf { at >= it.end }?.kmh

    /**
     * Camera warning. Speeding compares the current speed with the camera's
     * own limit, else with the posted limit of the road.
     */
    fun camera(next: RouteFeature?, travelled: Double, speedMps: Double, posted: SpeedLimit?): CameraAlert? {
        if (next == null || next.feature.kind != "camera") return null
        val d = next.at - travelled
        if (d <= 0 || d > CAMERA_RANGE_M) return null
        val own = next.feature.cameraSpeedLimit
        // In the sign's own unit, so a 30 mph camera is 30 mph (not 30 km/h) and the tolerance is that sign's.
        val limit = own ?: posted
        val speeding = limit != null && speedIn(speedMps, limit.unit) > limit.value + maxOf(3, limit.value / 20)
        return CameraAlert(d, next.feature.cameraLimit, speeding, pulse = d <= CAMERA_PULSE_M || speeding, limit = own)
    }

    private fun speedIn(speedMps: Double, unit: String): Double = if (unit == "mph") speedMps / 0.44704 else speedMps * 3.6

    /** The chip's limit: "30 mph" as the sign reads when it is in the display unit, else converted ("48 km/h"). */
    fun cameraLimitText(limit: SpeedLimit, speedUnit: String): String = "${OverSpeedMonitor.inUnit(limit, speedUnit)} $speedUnit"

    /** Car parks near the destination, shown on the final approach and on arrival. */
    fun parking(options: List<Pair<RoadFeature, Double>>, remainingM: Double?, arrived: Boolean, max: Int = 3): List<Ahead> {
        if (!arrived && (remainingM == null || remainingM > PARKING_APPROACH_M)) return emptyList()
        return options.take(max).map { Ahead(it.first, it.second) }
    }

    /** "Exit 3 · Abcoude", "Services", the label of a toll plaza… */
    fun label(f: RoadFeature): String {
        val name = f.label.trim()
        return when (f.kind) {
            "exit" -> {
                val ref = f.extra.trim().removePrefix("exit").trim()
                listOfNotNull(ref.takeIf { it.isNotEmpty() }?.let { "Exit $it" }, name.takeIf { it.isNotEmpty() && !it.equals(ref, true) })
                    .joinToString(" · ")
                    .ifEmpty { "Exit" }
            }
            "toll" -> name.ifEmpty { "Toll" }
            "services" -> name.ifEmpty { "Services" }
            "rest_area" -> name.ifEmpty { "Rest area" }
            "parking" -> name.ifEmpty { "Car park" }
            else -> name.ifEmpty { f.kind.replace('_', ' ').replaceFirstChar(Char::uppercase) }
        }
    }

    /** Parking tags from the features index extra field ("fee,underground", "capacity=120"). */
    fun parkingTags(f: RoadFeature): List<String> = f.extra.split(',').map { it.trim() }.mapNotNull {
        when {
            it.isEmpty() || it.startsWith("capacity") -> null
            it == "fee" -> "Paid"
            it == "free" -> "Free"
            it == "underground" -> "Underground"
            it == "multi-storey" -> "Multi-storey"
            it == "surface" -> null
            else -> it.replaceFirstChar(Char::uppercase)
        }
    }
}

/** Trip totals for the arrival screen. */
data class TripSummary(val drivenM: Double, val elapsedS: Double) {
    /** Average speed in m/s, or null for a trip too short to say. */
    val averageMps: Double? get() = if (elapsedS >= 30 && drivenM >= 50) drivenM / elapsedS else null
}
