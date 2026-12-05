package org.orbitmaps.app.stops

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.projectOnLine
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.Route

/**
 * Where each leg of a multi-stop route ends: [endsM] metres and [endsS]
 * seconds from the start of the route, one entry per leg (a stop, then the
 * next stop... the last entry is the destination: the route's length and
 * duration). In Ferrostar's metres (its progress and remaining distance).
 * A route without stops has one leg.
 */
class RouteLegs(val endsM: List<Double>, val endsS: List<Double>) {
    init {
        require(endsM.size == endsS.size) { "one distance and one time per leg" }
    }

    val count: Int get() = endsM.size
    val lengthM: Double get() = endsM.lastOrNull() ?: 0.0
    val durationS: Double get() = endsS.lastOrNull() ?: 0.0

    companion object {
        /** Arrive steps closer together than this are one stop (a step and a zero-length arrive step). */
        private const val SAME_END_M = 1.0

        /**
         * The legs from the route's own steps: a leg ends at each step whose banner
         * says "arrive" (Valhalla ends every leg with an arrive maneuver). Null when
         * the steps do not show exactly [legCount] of them.
         */
        fun fromSteps(distances: List<Double>, durations: List<Double>, arrives: List<Boolean>, legCount: Int): RouteLegs? {
            if (distances.size != durations.size || distances.size != arrives.size || legCount < 1) return null
            val ends = ArrayList<Double>()
            val times = ArrayList<Double>()
            var m = 0.0
            var s = 0.0
            for (i in distances.indices) {
                m += distances[i]
                s += durations[i]
                if (!arrives[i]) continue
                if (ends.isNotEmpty() && m - ends.last() < SAME_END_M) {
                    // The same place twice (a step and its zero-length arrive step): keep the later time.
                    ends[ends.lastIndex] = m
                    times[times.lastIndex] = s
                    continue
                }
                ends.add(m)
                times.add(s)
            }
            // The last leg ends with the route even where its banner says nothing.
            if (ends.size == legCount - 1) {
                ends.add(m)
                times.add(s)
            } else if (ends.size == legCount) {
                ends[ends.lastIndex] = m
                times[times.lastIndex] = s
            }
            return if (ends.size == legCount) RouteLegs(ends, times) else null
        }

        /**
         * The legs by where each of [stops] is nearest to the route line, kept in
         * order (a later stop is never earlier than the one before it); times
         * follow the distance. For when the steps do not show the legs.
         */
        fun byProjection(
            line: List<LngLat>,
            cum: DoubleArray,
            stops: List<LngLat>,
            lengthM: Double,
            durationS: Double,
            lineToRouteM: (Double) -> Double,
        ): RouteLegs {
            val ends = ArrayList<Double>()
            var last = 0.0
            for (p in stops) {
                val along = if (line.size >= 2 && cum.isNotEmpty()) lineToRouteM(projectOnLine(line, cum, p).second) else 0.0
                last = maxOf(last, along).coerceAtMost(lengthM)
                ends.add(last)
            }
            ends.add(lengthM)
            val k = if (lengthM > 0) durationS / lengthM else 0.0
            return RouteLegs(ends, ends.map { it * k })
        }

        /** [route]'s legs for the [stops] before its destination: from its steps when they show them, else by projection. */
        fun of(route: Route, line: List<LngLat>, cum: DoubleArray, lengthM: Double, stops: List<LngLat>, lineToRouteM: (Double) -> Double): RouteLegs {
            val steps = route.steps
            val duration = steps.sumOf { it.duration }
            if (stops.isEmpty()) return RouteLegs(listOf(lengthM), listOf(duration))
            val fromSteps = fromSteps(
                steps.map { it.distance },
                steps.map { it.duration },
                steps.map { s -> s.visualInstructions.firstOrNull()?.primaryContent?.maneuverType == ManeuverType.ARRIVE },
                stops.size + 1,
            )
            return fromSteps?.let { scaled(it, lengthM) } ?: byProjection(line, cum, stops, lengthM, duration, lineToRouteM)
        }

        /** Step distances are rounded: stretch them onto the route's length so the last leg ends with it. */
        private fun scaled(legs: RouteLegs, lengthM: Double): RouteLegs {
            val total = legs.lengthM
            if (total <= 0 || lengthM <= 0 || total == lengthM) return legs
            val k = lengthM / total
            return RouteLegs(legs.endsM.map { it * k }, legs.endsS)
        }
    }
}
