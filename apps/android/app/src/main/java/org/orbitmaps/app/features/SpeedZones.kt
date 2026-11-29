package org.orbitmaps.app.features

import org.orbitmaps.app.nav.SpeedLimit
import org.orbitmaps.app.settings.SpeedWarning

/**
 * An average-speed check zone on the route (section control: the time
 * between two cameras is what counts), in the route line's metres.
 *
 * From the features index (infra/scripts/build_features_index.py): an OSM
 * `type=enforcement` + `enforcement=average_speed` relation is two rows,
 * `avgspeed_start` and `avgspeed_end`, with the same extra
 * `zone=<relation id>;maxspeed=80[;unit=mph]`. Packs built before that have
 * no such rows: no zones, and the HUD stays as it was.
 */
data class SpeedZone(val id: String, val start: Double, val end: Double, val limit: SpeedLimit?, val name: String) {
    val length: Double get() = end - start
}

object SpeedZones {
    /** Shorter "zones" are mapping slips (both ends on one gantry). */
    const val MIN_LENGTH_M = 200.0

    /** The zone id, limit and unit of a zone row's extra; null without a zone id. */
    fun parseExtra(extra: String): Pair<String, SpeedLimit?>? {
        var id: String? = null
        var value: Int? = null
        var unit = "km/h"
        for (field in extra.split(';')) {
            val eq = field.indexOf('=')
            if (eq <= 0) continue
            val v = field.substring(eq + 1).trim()
            when (field.substring(0, eq).trim()) {
                "zone" -> id = v.takeIf { it.isNotEmpty() }
                "maxspeed" -> value = v.toIntOrNull()?.takeIf { it in 1..299 }
                "unit" -> if (v == "mph") unit = "mph"
            }
        }
        return id?.let { it to value?.let { SpeedLimit(it, unit) } }
    }

    /**
     * The zones the route drives through, in route order: each zone's start
     * row followed, further along the route, by its end row. A zone met end
     * first is the other carriageway's (zones are one-directional) and is
     * left out. Built once per route from the matched features.
     */
    fun along(ahead: List<RouteFeature>): List<SpeedZone> {
        val out = ArrayList<SpeedZone>()
        val done = HashSet<String>()
        for (s in ahead) {
            if (s.feature.kind != "avgspeed_start") continue
            val (id, limit) = parseExtra(s.feature.extra) ?: continue
            if (id in done) continue
            val e = ahead.firstOrNull { it.feature.kind == "avgspeed_end" && it.at >= s.at + MIN_LENGTH_M && parseExtra(it.feature.extra)?.first == id } ?: continue
            done += id
            out += SpeedZone(id, s.at, e.at, limit, s.feature.label.trim())
        }
        out.sortBy { it.start }
        return out
    }
}

/**
 * The car's way through average-speed zones: entry, the average so far
 * (distance driven in the zone over the time in it, measured on the phone)
 * and the distance left to the zone's end. One instance per trip; [update]
 * once per fix.
 */
class ZoneTracker {
    /** What the speed panel shows inside a zone. [averageKmh] is null for the first seconds (too early to say). */
    data class Shown(val zone: SpeedZone, val averageKmh: Double?, val leftM: Double, val over: Boolean)

    sealed interface Event {
        val zone: SpeedZone

        data class Entered(override val zone: SpeedZone) : Event

        /** Out of the zone, with the average over it (null when it was too short to say). */
        data class Left(override val zone: SpeedZone, val averageKmh: Double?, val over: Boolean) : Event
    }

    data class Update(val shown: Shown?, val events: List<Event>)

    private var current: SpeedZone? = null
    private var entryTimeS = 0.0
    private var distanceM = 0.0
    private var prevTravelled: Double? = null
    private var prevRoute: Any? = null

    val inZone: Boolean get() = current != null

    fun reset() {
        current = null
        distanceM = 0.0
        prevTravelled = null
        prevRoute = null
    }

    /**
     * @param zones the zones of the route being driven ([SpeedZones.along]).
     * @param travelled line metres along that route.
     * @param timeS trip time in seconds (simulated time in a simulation).
     * @param route the route's identity: after a reroute the metres start again, so the step is not counted.
     */
    fun update(zones: List<SpeedZone>, travelled: Double, timeS: Double, route: Any?, warning: SpeedWarning): Update {
        val step = if (route === prevRoute && prevTravelled != null) (travelled - prevTravelled!!).coerceIn(0.0, MAX_STEP_M) else 0.0
        prevTravelled = travelled
        prevRoute = route
        val events = ArrayList<Event>(1)
        val was = current
        if (was != null) {
            // After a reroute the same zone has other metres; a route that no longer goes through it leaves it.
            val now = zones.firstOrNull { it.id == was.id }
            if (now == null) {
                events += left(was, timeS, warning)
            } else {
                current = now
                distanceM += step
                if (travelled >= now.end) events += left(now, timeS, warning)
            }
        }
        if (current == null) {
            val z = zones.firstOrNull { travelled >= it.start && travelled < it.end - ENTRY_SLACK_M && events.none { e -> e.zone.id == it.id } }
            if (z != null) {
                current = z
                entryTimeS = timeS
                distanceM = 0.0
                events += Event.Entered(z)
            }
        }
        val z = current ?: return Update(null, events)
        val avg = average(timeS)
        return Update(Shown(z, avg, (z.end - travelled).coerceAtLeast(0.0), isOver(avg, z.limit, warning)), events)
    }

    private fun left(z: SpeedZone, timeS: Double, warning: SpeedWarning): Event.Left {
        val avg = average(timeS)
        current = null
        return Event.Left(z, avg, isOver(avg, z.limit, warning))
    }

    private fun average(timeS: Double): Double? {
        val dt = timeS - entryTimeS
        return if (dt >= MIN_AVERAGE_S && distanceM >= MIN_AVERAGE_M) distanceM / dt * 3.6 else null
    }

    companion object {
        /** No average before this long in the zone (a few fixes say little). */
        const val MIN_AVERAGE_S = 5.0
        const val MIN_AVERAGE_M = 50.0

        /** A zone with less than this left is not entered (it would open and close at once). */
        const val ENTRY_SLACK_M = 100.0

        /** A jump larger than this between two fixes is not driving (a snap to another pass of the route). */
        const val MAX_STEP_M = 500.0

        /** Over the zone's limit by more than the speed-warning tolerance; null limit or average: not over. */
        fun isOver(averageKmh: Double?, limit: SpeedLimit?, warning: SpeedWarning): Boolean {
            if (averageKmh == null || limit == null) return false
            val avg = if (limit.unit == "mph") averageKmh / 1.609344 else averageKmh
            return avg > warning.threshold(limit.value)
        }
    }
}
