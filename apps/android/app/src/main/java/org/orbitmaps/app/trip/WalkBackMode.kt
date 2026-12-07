package org.orbitmaps.app.trip

import org.orbitmaps.app.nav.TravelMode

/**
 * "Walk back" on the parked-car card switches the route sheet to walking for
 * that one walk; the travel mode the user had (driving, most likely) comes
 * back once the walk is over, so the next "Navigate home" does not give
 * walking directions. A mode the user picks meanwhile is theirs and stays.
 *
 * The mode from before is kept through [load] and [save] (settings/TravelPrefs),
 * so an app closed by the system during the walk still puts it back
 * ([end] at the next start).
 */
class WalkBackMode(
    load: () -> TravelMode? = { null },
    private val save: (TravelMode?) -> Unit = {},
) {
    private var before: TravelMode? = load()
        set(value) {
            if (field != value) save(value)
            field = value
        }

    /** The walk back starts while [current] is set: returns the mode to use (walking). */
    fun begin(current: TravelMode): TravelMode {
        if (current != TravelMode.WALK) before = current
        return TravelMode.WALK
    }

    /** The user picked a mode themselves: nothing is put back. */
    fun userChose() {
        before = null
    }

    /** The walk back is over (its preview closed or its trip ended): the mode to put back, once, or null. */
    fun end(): TravelMode? = before.also { before = null }
}
