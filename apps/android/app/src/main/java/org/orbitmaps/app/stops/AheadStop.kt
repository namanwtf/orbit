package org.orbitmaps.app.stops

import org.orbitmaps.app.Place
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.angleDelta
import org.orbitmaps.app.geo.bearing
import org.orbitmaps.app.geo.pointAlong
import kotlin.math.roundToInt

/**
 * "Add as stop" for a place listed on the road ahead (the highway sheet and its card): where it goes
 * among the stops still to reach, which side of the road it is on, what the detour costs and what
 * Undo puts back. Plain functions, so every rule is unit-tested without a phone.
 */
object AheadStop {
    /** A place closer than this along the route is too close to turn off for: it counts as passed. */
    const val PASSED_M = 150.0

    /** How long "Undo" stays on the confirmation. */
    const val UNDO_MS = 8_000L

    /** A second tap on the same place within this long, while the first is still being added, adds nothing. */
    const val PENDING_MS = 60_000L

    /** Closer to the route line than this, the side of the road is not told (the place is on the road). */
    const val SIDE_MIN_M = 8.0

    /** Less extra time and distance than these is "almost no detour". */
    const val NO_DETOUR_S = 30.0
    const val NO_DETOUR_M = 50.0

    /** Where the place goes: the new stop list (destination not in it) and the new stop's index. */
    sealed interface Plan

    data class Insert(val stops: List<Place>, val index: Int) : Plan

    data class Refused(val note: String) : Plan

    /**
     * The stops after adding [place], which lies [placeAtM] along the current route (line metres), with
     * the car at [travelledM]. [remaining] are the stops still to reach, at [remainingAtM] along the same
     * route. The place goes before the first stop that lies further on, so it is the NEXT stop unless a
     * stop already comes before it. Refused when it is behind the car or too close to turn off, when it
     * is a stop or the destination already, when the trip is full, or while the same place is
     * [pending] (a second tap before the first is on the route).
     */
    fun plan(
        remaining: List<Place>,
        remainingAtM: List<Double>,
        place: Place,
        placeAtM: Double,
        travelledM: Double,
        destination: Place?,
        pending: Place? = null,
    ): Plan {
        if (placeAtM - travelledM < PASSED_M) return Refused(passed(place.name))
        if (pending != null && StopPlan.sameAs(pending, place)) return Refused(adding(place.name))
        // Positions that do not match the stops (an old list): the place goes first, as a next stop.
        val index = if (remainingAtM.size == remaining.size) StopPlan.insertIndexAlong(remainingAtM, placeAtM) else 0
        val change = StopPlan.insert(remaining, index, place, destination)
        return if (change.changed) Insert(change.stops, index) else Refused(change.note.orEmpty())
    }

    /**
     * Where each of [count] remaining stops is along the route (line metres): the end of its leg
     * ([legEndsM], route metres, from leg [nextLeg] on, turned into line metres by [toLine]) when the
     * route's legs show them, else [fallback] (its projection onto the line). Never decreasing.
     */
    fun stopsAlong(legEndsM: List<Double>?, nextLeg: Int, count: Int, toLine: (Double) -> Double, fallback: (Int) -> Double): List<Double> {
        val fromLegs = legEndsM != null && nextLeg >= 0 && nextLeg + count < legEndsM.size
        var last = Double.NEGATIVE_INFINITY
        return List(count) { i ->
            val at = if (fromLegs) toLine(legEndsM!![nextLeg + i]) else fallback(i)
            last = maxOf(last, at)
            last
        }
    }

    /** The stops with [added] taken out again (Undo), or null when it is no longer among them (reached, skipped). */
    fun undo(remaining: List<Place>, added: Place): List<Place>? {
        val i = remaining.indexOfFirst { StopPlan.sameAs(it, added) }
        return if (i < 0) null else remaining.filterIndexed { j, _ -> j != i }
    }

    enum class Side { LEFT, RIGHT }

    /** Which side of the route [p] lies on, at [atM] along [line] (line metres); null on the road or unknown. */
    fun side(line: List<LngLat>, cum: DoubleArray, atM: Double, p: LngLat, offsetM: Double): Side? {
        if (line.size < 2 || cum.size != line.size || offsetM < SIDE_MIN_M) return null
        val (foot, heading) = pointAlong(line, cum, atM)
        val turn = angleDelta(heading, bearing(foot, p))
        return when {
            turn > 10 && turn < 170 -> Side.RIGHT
            turn < -10 && turn > -170 -> Side.LEFT
            else -> null
        }
    }

    // ---- Words (on screen and, where noted, spoken) ----

    /** "4.8 km ahead · on your left". */
    fun where(aheadM: Double, side: Side?, units: Units): String = buildString {
        append(units.roadDistance(aheadM)).append(" ahead")
        when (side) {
            Side.LEFT -> append(" · on your left")
            Side.RIGHT -> append(" · on your right")
            null -> Unit
        }
    }

    /** "+3 min, +1.2 km", "Almost no detour": the new route's time and length over what is left of the current one. */
    fun detour(extraS: Double, extraM: Double, units: Units): String {
        val s = if (extraS.isFinite()) extraS.coerceAtLeast(0.0) else 0.0
        val m = if (extraM.isFinite()) extraM.coerceAtLeast(0.0) else 0.0
        if (s < NO_DETOUR_S && m < NO_DETOUR_M) return "Almost no detour"
        val min = (s / 60).roundToInt().coerceAtLeast(1)
        val time = if (min < 60) "+$min min" else "+${units.duration(s)}"
        return "$time, +${units.distance(m)}"
    }

    const val WORKING_OUT = "Working out the detour…"

    /** Routing for the trip is set to go online: the detour is not worked out for this list, so nothing leaves the phone. */
    const val ONLINE_ROUTING = "Detour not worked out: Orbit is set to plan routes online."

    fun noDetour(name: String): String = "No route through $name from here. Your route is unchanged."

    fun passed(name: String): String = "$name is too close or already behind you."

    fun adding(name: String): String = "$name is being added."

    /** The confirmation over the map (with Undo). */
    fun added(name: String): String = "Stop added: $name"

    /** Said once the trip is on its new route. */
    fun addedSpoken(name: String): String = "Stop added: $name."

    fun removing(name: String): String = "Removing $name…"

    fun removed(name: String): String = "Stop removed: $name. Back to your route."

    const val REMOVED_SPOKEN = "Stop removed."

    fun undoFailed(name: String): String = "No route without $name from here. $name stays a stop."

    fun undoGone(name: String): String = "$name is no longer a stop on this trip."

    /** TalkBack: the row and card action. */
    const val ACTION = "Add stop or show on map"
}
