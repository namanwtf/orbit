package org.orbitmaps.app.ev

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import kotlin.math.abs

/** A charging station on the route that the car reaches with the margin in hand. */
data class ReachableCharger(
    val feature: RoadFeature,
    /** Distance along the route (route line metres). */
    val at: Double,
    /** Estimated charge on arriving there, whole percent rounded down. */
    val chargeTherePct: Int,
    val info: ChargerInfo,
)

/**
 * The route preview's charge estimate for an electric car ([EvCar.ready]):
 * the charge on arrival and, when that would be below [EvRange.MARGIN_PCT],
 * the charging stations along the route (from the pack's road features,
 * RoadFeatures.matchRoute) reachable before the margin is used, in route
 * order. With a charging stop on the trip, the estimate runs to that stop:
 * how much is charged there is not known.
 */
data class ChargingPlan(
    /** Route length (m). */
    val routeM: Double,
    /** Metres the estimate covers: to the destination, or to [chargingStop]. */
    val coveredM: Double,
    /** The trip's first charging stop, where the estimate ends; null without one. */
    val chargingStop: String?,
    /** Estimated range now (m). */
    val rangeNowM: Double,
    /** Estimated charge at the end of [coveredM], whole percent rounded down, 0 when it would run out. */
    val arrivalPct: Int,
    /** The charge would run out before the end of [coveredM]. */
    val runsOut: Boolean,
    /** The car would arrive with less than the margin: it needs a charge on the way. */
    val needsCharge: Boolean,
    /** When [needsCharge]: the stations reachable with the margin in hand, in route order (the farthest [MAX_LISTED]). */
    val reachable: List<ReachableCharger>,
    /** Reachable stations earlier on the route, left out of [reachable]. */
    val moreEarlier: Int,
    /** The pack lists charging stations for this route; false: none can be shown (not the same as none mapped). */
    val chargersKnown: Boolean,
) {
    companion object {
        /** At most this many stations are listed: those farthest along, which take the car furthest. */
        const val MAX_LISTED = 8

        /** Two charging rows this close along the route are one station (a node and its outline). */
        const val SAME_STATION_M = 100.0

        /** The same station mapped on both carriageways (same name) is this close along the route at most. */
        const val TWIN_STATION_M = 800.0

        /**
         * The plan for a route of [routeM] metres, or null when the electric car is not set up.
         * [chargers] are the route's matched road features (only "charging" rows are read),
         * null when the pack has none to give (no region, or built before charging stations).
         * [chargingStop] is the trip's first charging stop and its distance along the route.
         */
        fun of(car: EvCar, routeM: Double, chargers: List<RouteFeature>?, chargingStop: Pair<String, Double>? = null): ChargingPlan? {
            if (!car.ready) return null
            val range = car.fullRangeM ?: return null
            val charge = (car.chargePct ?: return null).toDouble()
            val route = routeM.coerceAtLeast(0.0)
            val stopAt = chargingStop?.second?.takeIf { it.isFinite() && it >= 0 && it < route }
            val covered = stopAt ?: route
            val raw = EvRange.chargeAfter(range, charge, covered)
            val needs = !EvRange.reaches(range, charge, covered)
            var reachable = emptyList<ReachableCharger>()
            var earlier = 0
            if (needs && chargers != null) {
                val all = distinct(chargers)
                    .filter { it.at <= covered && EvRange.reaches(range, charge, it.at) }
                    .map { ReachableCharger(it.feature, it.at, EvRange.shownPct(EvRange.chargeAfter(range, charge, it.at)), ChargerInfo.of(it.feature)) }
                earlier = (all.size - MAX_LISTED).coerceAtLeast(0)
                reachable = all.drop(earlier)
            }
            return ChargingPlan(
                routeM = route,
                coveredM = covered,
                chargingStop = if (stopAt != null) chargingStop.first else null,
                rangeNowM = EvRange.rangeNowM(range, charge),
                arrivalPct = EvRange.shownPct(raw),
                runsOut = raw < 0,
                needsCharge = needs,
                reachable = reachable,
                moreEarlier = earlier,
                chargersKnown = chargers != null,
            )
        }

        /**
         * The charging rows of [features] in route order, each station once: two rows within
         * [SAME_STATION_M] along the route, or of one name within [TWIN_STATION_M] (both
         * carriageways), are one; the one nearer the route line stays.
         */
        fun distinct(features: List<RouteFeature>): List<RouteFeature> {
            val rows = features.filter { it.feature.kind == "charging" }.sortedBy { it.at }
            val drop = HashSet<Int>()
            for (i in rows.indices) {
                if (i in drop) continue
                val a = rows[i]
                for (j in i + 1 until rows.size) {
                    val b = rows[j]
                    val gap = abs(b.at - a.at)
                    if (gap > TWIN_STATION_M) break
                    if (j in drop) continue
                    val sameName = a.feature.label.isNotBlank() && a.feature.label.trim().equals(b.feature.label.trim(), ignoreCase = true)
                    if (gap < SAME_STATION_M || sameName) {
                        if (b.offset < a.offset) {
                            drop += i
                            break
                        }
                        drop += j
                    }
                }
            }
            return if (drop.isEmpty()) rows else rows.filterIndexed { i, _ -> i !in drop }
        }

        /**
         * While navigating: the next charging station, when it is the last one the car
         * reaches with the margin in hand, i.e. the estimated charge at the station after
         * it (or at [endM], the destination or the next charging stop, when there is none
         * after it) would be below the margin. Null when the next station is not reachable
         * with the margin either (the preview said so), when there is none, or when a later
         * one is still in range.
         *
         * [chargeNowPct] is the estimated charge now, [travelled] the car's distance along
         * the route (line metres, as the features' [RouteFeature.at]).
         */
        fun lastInRange(fullRangeM: Double, chargeNowPct: Double, travelled: Double, features: List<RouteFeature>, endM: Double): LastCharger? {
            if (fullRangeM <= 0) return null
            val ahead = distinct(features.filter { it.at > travelled && it.at < endM })
            val next = ahead.firstOrNull() ?: return null
            if (!EvRange.reaches(fullRangeM, chargeNowPct, next.at - travelled)) return null
            val beyond = ahead.getOrNull(1)?.at ?: endM
            if (EvRange.reaches(fullRangeM, chargeNowPct, beyond - travelled)) return null
            return LastCharger(next.feature, next.at, ChargerInfo.of(next.feature))
        }

        /**
         * [lastInRange] for a trip being driven: the charge now is the charge set before the
         * trip less what [drivenM] used. Nothing once a stop was reached ([stopsReached] > 0):
         * whether the car was charged there is not known. [chargingStopAt] (route line metres)
         * ends the look-ahead at a charging stop still ahead; else it runs to [routeEndM].
         */
        fun whileDriving(
            car: EvCar,
            drivenM: Double,
            travelled: Double,
            features: List<RouteFeature>,
            routeEndM: Double,
            chargingStopAt: Double? = null,
            stopsReached: Int = 0,
        ): LastCharger? {
            if (!car.ready || stopsReached > 0) return null
            val range = car.fullRangeM ?: return null
            val now = EvRange.chargeAfter(range, (car.chargePct ?: return null).toDouble(), drivenM.coerceAtLeast(0.0))
            val end = chargingStopAt?.takeIf { it > travelled && it < routeEndM } ?: routeEndM
            return lastInRange(range, now, travelled, features, end)
        }
    }
}

/** The last charging station in range ahead ([ChargingPlan.lastInRange]); [at] in route line metres. */
data class LastCharger(val feature: RoadFeature, val at: Double, val info: ChargerInfo)
