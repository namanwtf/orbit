package org.orbitmaps.app.ev

import org.orbitmaps.app.search.categories.AlongRoutePlace
import org.orbitmaps.app.search.categories.CategoryPlace
import org.orbitmaps.app.search.categories.CategoryPlaces
import kotlin.math.abs

/**
 * A charging station surfaced ahead on an [org.orbitmaps.app.nav.TravelMode.EV]
 * route, from the "EV charging" category along the route ([CategoryPlaces.alongRoute]).
 * [detourM] is the estimate to leave the route and come back (from the category
 * search); [inRange] and [chargeTherePct] are filled only when an [EvCar] is set up.
 */
data class ChargingStopAhead(
    val place: CategoryPlace,
    /** Metres along the route from the car (or the start of a preview). */
    val aheadM: Double,
    /** Straight-line metres off the route line. */
    val offRouteM: Double,
    /** Extra distance of the detour (twice [offRouteM]); the along-route ranking leans on it. */
    val detourM: Double,
    /** Reachable now with the safety margin in hand; true when no range is set up. */
    val inRange: Boolean,
    /** Estimated charge on arriving there (whole percent), null when no range is set up. */
    val chargeTherePct: Int?,
)

/**
 * Ranks the charging stations the "EV charging" along-route search found into the
 * stops to surface for an EV route — offline, from the pack only; no live
 * availability is fetched. The input is [CategoryPlaces.alongRoute] for
 * [org.orbitmaps.app.search.categories.SearchCategory.EV_CHARGING], already
 * limited to the corridor and to points ahead of the car.
 *
 * The ranking, kept here so it can be unit-tested apart from the UI:
 *  1. the same station found twice (a node and its area, or both carriageways of
 *     a motorway services) is collapsed to one ([distinct]);
 *  2. when an [EvCar] is set up, each stop is marked [ChargingStopAhead.inRange]
 *     (reachable with the [EvRange.MARGIN_PCT] margin in hand) with the charge on
 *     arriving there, and reachable stops are listed before out-of-range ones, so
 *     a charger the car can actually get to is never buried under one it cannot;
 *  3. within each group the existing along-route score orders them
 *     ([CategoryPlaces.score]: mostly the smallest detour, a far one after a close
 *     one that costs a little more), ties broken by how far ahead they are.
 */
object EvChargingAhead {
    /** Default number of stops surfaced. */
    const val DEFAULT_LIMIT = 8

    /** Two results this close along the route (m) are the same station (a node and its mapped area). */
    const val SAME_STATION_M = 150.0

    /** The same named station mapped twice (both carriageways) is at most this far apart along the route (m). */
    const val SAME_NAME_M = 900.0

    fun stops(places: List<AlongRoutePlace>, car: EvCar? = null, limit: Int = DEFAULT_LIMIT): List<ChargingStopAhead> {
        if (places.isEmpty() || limit <= 0) return emptyList()
        val range = car?.takeIf { it.ready }?.fullRangeM
        val charge = car?.chargePct?.toDouble()
        val ranked = distinct(places)
            .map { p ->
                val known = range != null && charge != null
                ChargingStopAhead(
                    place = p.place,
                    aheadM = p.aheadM,
                    offRouteM = p.offRouteM,
                    detourM = p.detourM,
                    inRange = if (known) EvRange.reaches(range!!, charge!!, p.aheadM) else true,
                    chargeTherePct = if (known) EvRange.shownPct(EvRange.chargeAfter(range!!, charge!!, p.aheadM)) else null,
                )
            }
            .sortedWith(compareBy({ if (it.inRange) 0 else 1 }, { score(it) }, { it.aheadM }))
        return if (ranked.size > limit) ranked.subList(0, limit).toList() else ranked
    }

    /** The along-route score of a stop (reuses the category search's detour-and-distance rule). */
    fun score(s: ChargingStopAhead): Double = CategoryPlaces.score(AlongRoutePlace(s.place, s.aheadM, s.offRouteM))

    /**
     * The charging results in route order, each station once: two within
     * [SAME_STATION_M] along the route, or of one name within [SAME_NAME_M], are
     * one; the one nearer the route line (smaller [AlongRoutePlace.offRouteM]) stays.
     */
    fun distinct(places: List<AlongRoutePlace>): List<AlongRoutePlace> {
        val rows = places.sortedBy { it.aheadM }
        val drop = HashSet<Int>()
        for (i in rows.indices) {
            if (i in drop) continue
            val a = rows[i]
            for (j in i + 1 until rows.size) {
                val b = rows[j]
                val gap = abs(b.aheadM - a.aheadM)
                if (gap > SAME_NAME_M) break
                if (j in drop) continue
                val sameName = a.place.name.isNotBlank() && a.place.name.trim().equals(b.place.name.trim(), ignoreCase = true)
                if (gap < SAME_STATION_M || sameName) {
                    if (b.offRouteM < a.offRouteM) {
                        drop += i
                        break
                    }
                    drop += j
                }
            }
        }
        return if (drop.isEmpty()) rows else rows.filterIndexed { i, _ -> i !in drop }
    }
}
