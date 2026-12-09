package org.orbitmaps.app.ev

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature
import kotlin.math.abs

/** A charging station on the route that the car reaches (with the margin in hand, unless [ChargingPlan.usesSpare]). */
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
 *
 * When no station can be reached with the margin in hand (always the case once
 * the charge is under the margin), the stations the car reaches on what is left
 * are listed instead, the nearest first ([usesSpare]), and [nearestAt] says
 * where the nearest station is even when it lies beyond that.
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
    /** The charge now is already under [EvRange.MARGIN_PCT]. */
    val belowMargin: Boolean = false,
    /** [reachable] lists the stations reached only by using the margin: the nearest [MAX_LISTED], in route order. */
    val usesSpare: Boolean = false,
    /** With [usesSpare]: stations reachable further on, left out of [reachable]. */
    val moreLater: Int = 0,
    /** When [needsCharge]: the nearest charging station along the covered route (route line metres), reachable or not. */
    val nearestAt: Double? = null,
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
            var later = 0
            var spare = false
            var nearest: Double? = null
            if (needs && chargers != null) {
                val onRoute = distinct(chargers).filter { it.at <= covered }
                nearest = onRoute.firstOrNull()?.at
                fun listed(rows: List<RouteFeature>) =
                    rows.map { ReachableCharger(it.feature, it.at, EvRange.shownPct(EvRange.chargeAfter(range, charge, it.at)), ChargerInfo.of(it.feature)) }
                val withMargin = onRoute.filter { EvRange.reaches(range, charge, it.at) }
                if (withMargin.isNotEmpty()) {
                    earlier = (withMargin.size - MAX_LISTED).coerceAtLeast(0)
                    reachable = listed(withMargin.drop(earlier))
                } else {
                    // Under the margin (or no station before it): the nearest stations the car still reaches.
                    val onWhatIsLeft = onRoute.filter { EvRange.reachesOnWhatIsLeft(range, charge, it.at) }
                    spare = onWhatIsLeft.isNotEmpty()
                    later = (onWhatIsLeft.size - MAX_LISTED).coerceAtLeast(0)
                    reachable = listed(onWhatIsLeft.take(MAX_LISTED))
                }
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
                belowMargin = EvRange.belowMargin(charge),
                usesSpare = spare,
                moreLater = later,
                nearestAt = nearest,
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
         * after it) would be below the margin ([LastCharger.Why.LAST_IN_RANGE]).
         * When the next station is reached only by using the margin, it is still named
         * ([LastCharger.Why.ARRIVE_BELOW_MARGIN]); once the charge is under the margin, the
         * next station is always named, however far ([LastCharger.Why.BELOW_MARGIN_NOW]).
         * Null when there is none, when a later one is still in range, or when the car
         * (with the margin in hand) cannot reach the next one at all.
         *
         * [chargeNowPct] is the estimated charge now, [travelled] the car's distance along
         * the route (line metres, as the features' [RouteFeature.at]).
         */
        fun lastInRange(fullRangeM: Double, chargeNowPct: Double, travelled: Double, features: List<RouteFeature>, endM: Double): LastCharger? {
            if (fullRangeM <= 0) return null
            val ahead = distinct(features.filter { it.at > travelled && it.at < endM })
            val next = ahead.firstOrNull() ?: return null
            val toNext = next.at - travelled
            if (!EvRange.reaches(fullRangeM, chargeNowPct, toNext)) {
                val why = when {
                    EvRange.belowMargin(chargeNowPct) -> LastCharger.Why.BELOW_MARGIN_NOW
                    EvRange.reachesOnWhatIsLeft(fullRangeM, chargeNowPct, toNext) -> LastCharger.Why.ARRIVE_BELOW_MARGIN
                    else -> return null
                }
                return LastCharger(next.feature, next.at, ChargerInfo.of(next.feature), why)
            }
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

/** The charging station the highway card names ([ChargingPlan.lastInRange]); [at] in route line metres. */
data class LastCharger(val feature: RoadFeature, val at: Double, val info: ChargerInfo, val why: Why = Why.LAST_IN_RANGE) {
    enum class Why {
        /** The last station reached with the margin in hand. */
        LAST_IN_RANGE,

        /** The next station, reached only by using the margin. */
        ARRIVE_BELOW_MARGIN,

        /** The charge is already under the margin: the next station, however far. */
        BELOW_MARGIN_NOW,
    }
}
