package org.orbitmaps.app.drive

import org.orbitmaps.app.nav.SpeedLimit

/**
 * The limit a free drive shows, from one road lookup to the next, held against a
 * single wrong match: map matching can put the car on the service road beside an
 * expressway for one lookup, and an estimated limit that drops on that one answer
 * (the expressway's 100 to the service road's 50) would show a wrong low sign and
 * set off the speed warning.
 *
 * - A lower *estimated* limit is shown once two lookups in a row give it (about
 *   [FreeDriveController.LOOKUP_GAP_MS] apart while driving).
 * - Anything else is shown at once: a posted limit (the data says so), a higher
 *   limit (too high warns less, never falsely), the first limit of a drive, none.
 */
class LimitHold {
    private var shown: SpeedLimit? = null
    private var pending: SpeedLimit? = null

    fun reset() {
        shown = null
        pending = null
    }

    /** The limit to show after a lookup that found [next] (posted, else estimated, else null). */
    fun next(next: SpeedLimit?): SpeedLimit? {
        val prev = shown
        val drop = next != null && prev != null && next.inferred && next.unit == prev.unit && next.value < prev.value
        if (!drop) return take(next)
        val p = pending
        if (p != null && p.value == next!!.value && p.unit == next.unit) return take(next)
        pending = next
        return prev
    }

    private fun take(l: SpeedLimit?): SpeedLimit? {
        shown = l
        pending = null
        return l
    }
}
