package org.orbitmaps.app.search.categories

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.guidance.CountryLocator
import org.orbitmaps.app.places.OpenNowTrust
import org.orbitmaps.app.places.OpeningHours
import java.time.ZoneId

/**
 * The "Open now" chip of the category lists (Food, Pharmacy, ATM…), over the
 * app's own opening-hours reader ([OpeningHours]).
 *
 * Opening hours are on only some places in OpenStreetMap, and [OpeningHours]
 * answers "unknown" for anything it cannot read with certainty. So the chip
 * does not hide a place just because nothing is known about it (a list of
 * three open pharmacies would hide the twelve whose hours nobody mapped):
 *
 *  - places known to be open now come first;
 *  - places with no readable hours stay, after them, marked "Hours unknown";
 *  - places known to be closed are hidden, and the list says how many.
 *
 * Within each group the order of the list (nearest first, or least detour
 * first) is kept. With the chip off nothing changes. Pure: the clock and the
 * zone are arguments.
 *
 * Hours are in the place's own local time, and only the phone's zone is known.
 * So the lists use the place card's rule ([OpenNowTrust], via [inDeviceZone]): a
 * place's hours are read in the phone's zone only when it is near the user or in
 * that zone's single-zone country. Any other place (a list of another country
 * built from the map centre) counts as unknown, never as open or closed.
 */
object OpenNowFilter {
    enum class State { OPEN, CLOSED, UNKNOWN }

    class Result<T>(
        /** The items to show: open ones, then those with unknown hours. */
        val shown: List<T>,
        val open: Int,
        val unknown: Int,
        val closedHidden: Int,
        /** Of [unknown]: places with hours that were not read, as they may be in another time zone. */
        val otherZone: Int = 0,
    ) {
        /** Whether [item] (one of [shown]) is in the unknown group. */
        fun isUnknown(item: T): Boolean = shown.indexOf(item) >= open
    }

    fun stateOf(hours: String?, nowMs: Long, zone: ZoneId): State {
        if (hours.isNullOrBlank()) return State.UNKNOWN
        return when (OpeningHours.statusAt(hours, nowMs, zone)) {
            is OpeningHours.Status.Open -> State.OPEN
            is OpeningHours.Status.Closed -> State.CLOSED
            OpeningHours.Status.Unknown -> State.UNKNOWN
        }
    }

    /**
     * The list with the chip on. [inZone] says whether an item's hours may be read in [zone]
     * ([inDeviceZone]); an item for which it is false is unknown whatever its hours say.
     */
    fun <T> apply(items: List<T>, hours: (T) -> String?, nowMs: Long, zone: ZoneId, inZone: (T) -> Boolean = { true }): Result<T> {
        val open = ArrayList<T>()
        val unknown = ArrayList<T>()
        var closed = 0
        var otherZone = 0
        for (item in items) {
            val h = hours(item)
            if (!h.isNullOrBlank() && !inZone(item)) {
                unknown.add(item)
                otherZone++
                continue
            }
            when (stateOf(h, nowMs, zone)) {
                State.OPEN -> open.add(item)
                State.UNKNOWN -> unknown.add(item)
                State.CLOSED -> closed++
            }
        }
        return Result(open + unknown, open.size, unknown.size, closed, otherZone)
    }

    /**
     * The place card's rule for one list item at [position]: [distanceFromUserM] is its distance
     * from the user (null when not measured from the user's position), [zoneCountry] the country
     * of the phone's time zone (ISO 3166-1 alpha-2, null when not known).
     */
    fun inDeviceZone(distanceFromUserM: Double?, position: LngLat, zoneCountry: String?): Boolean =
        OpenNowTrust.useDeviceZone(distanceFromUserM, CountryLocator.locate(position), zoneCountry)

    /** Whether the chip is worth showing: at least one place of the list has hours. */
    fun <T> anyHours(items: List<T>, hours: (T) -> String?): Boolean = items.any { !hours(it).isNullOrBlank() }

    /** "3 open now · 5 with no hours listed · 2 closed hidden"; null when there is nothing to say. */
    fun summary(r: Result<*>): String? {
        val parts = buildList {
            add("${r.open} open now")
            val noHours = r.unknown - r.otherZone
            if (noHours > 0) add("$noHours with no hours listed")
            if (r.otherZone > 0) add("${r.otherZone} not checked (may be in another time zone)")
            if (r.closedHidden > 0) add("${r.closedHidden} closed hidden")
        }
        return parts.joinToString(" · ")
    }
}
