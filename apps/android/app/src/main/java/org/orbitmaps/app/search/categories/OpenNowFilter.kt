package org.orbitmaps.app.search.categories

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
 */
object OpenNowFilter {
    enum class State { OPEN, CLOSED, UNKNOWN }

    class Result<T>(
        /** The items to show: open ones, then those with unknown hours. */
        val shown: List<T>,
        val open: Int,
        val unknown: Int,
        val closedHidden: Int,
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

    fun <T> apply(items: List<T>, hours: (T) -> String?, nowMs: Long, zone: ZoneId): Result<T> {
        val open = ArrayList<T>()
        val unknown = ArrayList<T>()
        var closed = 0
        for (item in items) {
            when (stateOf(hours(item), nowMs, zone)) {
                State.OPEN -> open.add(item)
                State.UNKNOWN -> unknown.add(item)
                State.CLOSED -> closed++
            }
        }
        return Result(open + unknown, open.size, unknown.size, closed)
    }

    /** Whether the chip is worth showing: at least one place of the list has hours. */
    fun <T> anyHours(items: List<T>, hours: (T) -> String?): Boolean = items.any { !hours(it).isNullOrBlank() }

    /** "3 open now · 5 with no hours listed · 2 closed hidden"; null when there is nothing to say. */
    fun summary(r: Result<*>): String? {
        val parts = buildList {
            add("${r.open} open now")
            if (r.unknown > 0) add("${r.unknown} with no hours listed")
            if (r.closedHidden > 0) add("${r.closedHidden} closed hidden")
        }
        return parts.joinToString(" · ")
    }
}
