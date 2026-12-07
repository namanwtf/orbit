package org.orbitmaps.app.nav

/**
 * The app restarting the navigation engine for the same trip: a stop added or skipped, "Go there
 * instead", or the trip going on after Ferrostar ended it at a stop. Stopping the engine makes it
 * report Idle at once (inside the stop call), the same state the notification's End button gives;
 * while [active], that Idle is part of the restart and must not end the trip ([EngineIdle]).
 */
class Replanning {
    var active: Boolean = false
        private set

    /** Runs [block] (the engine's stop and the new start) as a restart of the same trip. */
    fun <T> during(block: () -> T): T {
        val was = active
        active = true
        try {
            return block()
        } finally {
            active = was
        }
    }
}

/** What the navigation engine's Idle state means for the trip on screen. Pure. */
object EngineIdle {
    /** Ferrostar reports Idle while a session starts: an Idle this soon after a start is part of it. */
    const val START_GRACE_MS = 2_000L

    /**
     * Whether an Idle state ends the trip: only one from outside the app's own controls (the
     * notification's End button). Not after the arrival (the trip already ended), not while the app
     * restarts the engine for the same trip ([replanning]), and not right after a start.
     */
    fun endsTrip(arrived: Boolean, replanning: Boolean, msSinceStart: Long): Boolean =
        !arrived && !replanning && msSinceStart > START_GRACE_MS
}
