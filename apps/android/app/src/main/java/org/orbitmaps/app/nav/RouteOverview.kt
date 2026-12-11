package org.orbitmaps.app.nav

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.geo.pointAlong

/**
 * The route overview while navigating: the rest of the route and the car,
 * north-up, with a sheet of what is ahead. It goes back to the follow camera
 * by itself [SECONDS] after it opened, unless "Stay in overview" pins it;
 * unpinning starts the count again. Plain data, so the screen keeps one
 * value and the count is unit-tested.
 */
data class Overview(val pinned: Boolean = false, val sinceMs: Long) {
    /** Whole seconds left before it goes back (15 … 0), or null while pinned. */
    fun secondsLeft(nowMs: Long): Int? =
        if (pinned) null else (SECONDS - ((nowMs - sinceMs).coerceAtLeast(0L) / 1000L).toInt()).coerceIn(0, SECONDS)

    /** Time to go back to following. */
    fun returnsNow(nowMs: Long): Boolean = !pinned && nowMs - sinceMs >= SECONDS * 1000L

    /** Until the next whole second of the count (when the shown number changes). */
    fun msToNextTick(nowMs: Long): Long = 1000L - (nowMs - sinceMs).coerceAtLeast(0L) % 1000L

    /** Pinned stays; unpinned counts down afresh from [nowMs]. */
    fun pin(on: Boolean, nowMs: Long): Overview = if (on) copy(pinned = true) else Overview(false, nowMs)

    companion object {
        const val SECONDS = 15

        /** While pinned the camera fits the shrinking rest of the route again after this much driving. */
        const val REFIT_M = 500.0

        fun open(nowMs: Long) = Overview(false, nowMs)

        /** "Back to driving (15)", or "Back to driving" while pinned. */
        fun backLabel(secondsLeft: Int?): String = if (secondsLeft == null) "Back to driving" else "Back to driving ($secondsLeft)"

        /** The overview camera's points: the rest of the route from [travelled] and the car (off the line too). */
        fun points(line: List<LngLat>, cum: DoubleArray, travelled: Double, car: LngLat?): List<LngLat> {
            if (line.size < 2) return listOfNotNull(car) + line
            val total = cum.last()
            val from = travelled.coerceIn(0.0, total)
            val out = ArrayList<LngLat>()
            car?.let(out::add)
            out.add(pointAlong(line, cum, from).first)
            for (i in line.indices) if (cum[i] > from) out.add(line[i])
            return out
        }
    }
}

/**
 * The thin straight line to the destination ("as the crow flies"): in the
 * route preview (from the route's start) and in the trip's route overview
 * (from the car), where it tells how far off the destination is ([shows]).
 * While the camera follows the car it is not drawn: across the drive map it
 * cuts over the route and reads as a second one. Two points, updated once
 * per fix while it shows (a tiny GeoJSON source update, no per-frame work).
 */
object CrowFly {
    /** Closer than this the line is not drawn (arriving). */
    const val MIN_M = 30.0

    /**
     * Whether the line shows: the setting ([setting]) is on, and either a trip
     * is on ([navigating]), not yet [arrived], in its route [overview]; or no
     * trip is on and route options are [previewing]. A free drive has no
     * destination, so no line.
     */
    fun shows(setting: Boolean, navigating: Boolean, arrived: Boolean, overview: Boolean, previewing: Boolean): Boolean = when {
        !setting -> false
        navigating -> overview && !arrived
        else -> previewing
    }

    /**
     * The line, or null when there is no destination or it is closer than
     * [MIN_M]. Across the antimeridian the destination's longitude is moved
     * by 360° so the map draws the short way round.
     */
    fun line(from: LngLat?, to: LngLat?): List<LngLat>? {
        if (from == null || to == null) return null
        if (haversine(from, to) < MIN_M) return null
        val dLon = to.lon - from.lon
        val end = when {
            dLon > 180 -> to.copy(lon = to.lon - 360)
            dLon < -180 -> to.copy(lon = to.lon + 360)
            else -> to
        }
        return listOf(from, end)
    }
}
