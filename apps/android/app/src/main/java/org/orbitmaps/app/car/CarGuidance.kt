package org.orbitmaps.app.car

import androidx.car.app.model.Distance
import org.orbitmaps.app.format.Quantity
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.GuidanceNotice
import org.orbitmaps.app.nav.Maneuver

/** A distance as the car host takes it: a number and a `Distance.UNIT_*` constant. */
data class CarDistance(val value: Double, val unit: Int)

/** Distances for the car screen, rounded the way the phone rounds them ([Units.distance]). */
object CarDistances {
    fun of(units: Units, meters: Double): CarDistance = of(units.distance(meters))

    fun of(q: Quantity): CarDistance {
        val v = q.value.toDoubleOrNull() ?: 0.0
        val decimal = q.value.contains('.')
        val unit = when (q.unit) {
            "m" -> Distance.UNIT_METERS
            "km" -> if (decimal) Distance.UNIT_KILOMETERS_P1 else Distance.UNIT_KILOMETERS
            "mi" -> if (decimal) Distance.UNIT_MILES_P1 else Distance.UNIT_MILES
            "ft" -> Distance.UNIT_FEET
            "yd" -> Distance.UNIT_YARDS
            else -> Distance.UNIT_METERS
        }
        return CarDistance(v, unit)
    }
}

/** The next maneuver as the navigation template shows it. */
data class CarStep(
    val maneuver: Maneuver,
    val kind: CarManeuverKind,
    /** "Turn right onto Main Street". */
    val cue: String,
    val road: String,
    /** The host's lanes ([CarLanes.shapes]): empty with fewer than two. */
    val lanes: List<List<CarLaneShape>>,
    /** What the lanes image shows ([CarLanes.signature]); null exactly when [lanes] is empty. */
    val laneImage: CarLaneSignature? = null,
)

/**
 * Everything the car's navigation template and trip estimate show for one guidance notice. A data class
 * on purpose: the screen redraws only when this value changes, and every field is rounded to what the
 * driver can read (distance as the phone rounds it, times to the minute), so a 1 Hz position fix that
 * changes nothing visible costs nothing.
 */
data class CarGuidance(
    val step: CarStep,
    val distanceToStep: CarDistance,
    val remaining: CarDistance,
    /** Remaining trip time, to the minute (at least a minute). */
    val remainingSeconds: Long,
    /** Arrival time, to the minute. */
    val arrivalAtMs: Long,
    /** Estimated time to the next maneuver, to ten seconds. */
    val stepSeconds: Long,
    val destination: String,
    /** While rerouting, what the phone's turn card says ([GuidanceNotice.reroute]): shown instead of [step]. */
    val reroute: String? = null,
)

object CarGuidanceMapper {
    private const val MINUTE_MS = 60_000L

    fun from(n: GuidanceNotice, units: Units, nowMs: Long, destination: String?): CarGuidance {
        val target = n.maneuver.target(n.road, destination)
        val cue = listOf(n.maneuver.verb(), target).filter { it.isNotBlank() }.joinToString(" ")
        val lht = n.maneuver.leftHandTraffic
        val step = CarStep(
            maneuver = n.maneuver,
            kind = CarManeuvers.kind(n.maneuver),
            cue = cue,
            road = n.road,
            lanes = CarLanes.shapes(n.lanes, lht),
            laneImage = CarLanes.signature(n.lanes, lht, n.lanesEstimated),
        )
        val remainingS = n.remainingS.coerceAtLeast(0.0)
        // Whole minutes, rounded up, for both: the clock now plus the minutes shown is the arrival shown.
        val remainingSeconds = roundUp(remainingS.toLong(), 60).coerceAtLeast(60)
        return CarGuidance(
            step = step,
            distanceToStep = CarDistances.of(units, n.distanceToNext),
            remaining = CarDistances.of(units, n.remainingM),
            remainingSeconds = remainingSeconds,
            arrivalAtMs = roundDown(nowMs, MINUTE_MS) + remainingSeconds * 1000,
            stepSeconds = roundUp(stepSeconds(n.distanceToNext, n.remainingM, remainingS), 10),
            destination = destination.orEmpty(),
            reroute = n.reroute,
        )
    }

    /** The share of the remaining time the next maneuver is away, by distance (there is no per-step time in the notice). */
    fun stepSeconds(distanceToStepM: Double, remainingM: Double, remainingS: Double): Long {
        if (remainingM <= 0.0 || remainingS <= 0.0) return 0
        return (remainingS * (distanceToStepM / remainingM).coerceIn(0.0, 1.0)).toLong()
    }

    private fun roundUp(v: Long, to: Long): Long = (v + to - 1) / to * to

    private fun roundDown(v: Long, to: Long): Long = v / to * to
}
