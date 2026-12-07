package org.orbitmaps.app.trip

/**
 * When a long drive has earned a break prompt. Pure bookkeeping on a monotonic
 * clock; the app asks it for the next boundary ([dueAt]) and sleeps until
 * then, so nothing polls.
 *
 *  - Driving counts from the start of the trip, short stops included.
 *  - A stop of [RESET_STOP_MS] or longer starts the count again (the driver
 *    has had a break) and allows a new prompt.
 *  - It prompts once per count.
 *
 * "Stopped" is judged from the position fixes navigation already receives:
 * below [MOVING_MPS] is stopped.
 */
class BreakTimer {
    private var drivingSince = NONE
    private var stoppedSince = NONE
    private var prompted = false

    /** A new trip begins at [nowMs]. */
    fun start(nowMs: Long) {
        drivingSince = nowMs
        stoppedSince = NONE
        prompted = false
    }

    /** The trip ended: nothing is due. */
    fun stop() {
        drivingSince = NONE
        stoppedSince = NONE
        prompted = false
    }

    /**
     * A fix at [nowMs] with the car [moving] or not. Returns true when this
     * fix restarted the count (a long stop just ended), so the app should
     * schedule again.
     */
    fun onMotion(nowMs: Long, moving: Boolean): Boolean {
        if (drivingSince == NONE) return false
        if (!moving) {
            if (stoppedSince == NONE) stoppedSince = nowMs
            return false
        }
        val stoppedFor = if (stoppedSince == NONE) 0L else nowMs - stoppedSince
        stoppedSince = NONE
        if (stoppedFor >= RESET_STOP_MS) {
            drivingSince = nowMs
            prompted = false
            return true
        }
        return false
    }

    /** The moment the prompt is due for a drive of [limitMs] (0 = never), or null when none is. */
    fun dueAt(limitMs: Long): Long? {
        if (limitMs <= 0 || drivingSince == NONE || prompted) return null
        return drivingSince + limitMs
    }

    /** Whether the prompt should be given at [nowMs]: due, not given yet, and not in the middle of a long stop. */
    fun shouldPrompt(nowMs: Long, limitMs: Long): Boolean {
        val due = dueAt(limitMs) ?: return false
        if (nowMs < due) return false
        val stoppedFor = if (stoppedSince == NONE) 0L else nowMs - stoppedSince
        return stoppedFor < RESET_STOP_MS
    }

    /**
     * When to wake for the prompt at [nowMs], or null when there is nothing to
     * wait for. A boundary that already passed while the car is in a long stop
     * gives null: no prompt can come until the car moves again, and that moving
     * fix restarts the count ([onMotion] returns true) and plans the next one.
     */
    fun wakeAt(nowMs: Long, limitMs: Long): Long? {
        val due = dueAt(limitMs) ?: return null
        if (due <= nowMs && !shouldPrompt(nowMs, limitMs)) return null
        return due
    }

    /** The prompt was given: no second one for this count. */
    fun markPrompted() {
        prompted = true
    }

    companion object {
        /** A stop this long counts as a break. */
        const val RESET_STOP_MS = 15 * 60_000L

        /** Slower than this (m/s, about 5 km/h) the car is stopped. */
        const val MOVING_MPS = 1.4

        private const val NONE = Long.MIN_VALUE
    }
}

/** The words of the break prompt. */
object BreakText {
    /** "You've been driving for 2 hours. Fuel or rest stop in 4 km." (or a plain nudge with none ahead). */
    fun message(hours: Int, stopKind: String?, distance: String?): String {
        val driven = "You've been driving for ${if (hours == 1) "1 hour" else "$hours hours"}."
        if (stopKind == null || distance == null) return "$driven Take a break at the next safe place."
        return "$driven $stopKind in $distance."
    }

    /** What to call the next stop ahead, from its features-index kind. */
    fun stopKind(kind: String): String = when (kind) {
        "fuel" -> "Fuel stop"
        "services" -> "Service area"
        "rest_area" -> "Rest stop"
        else -> "Stop"
    }

    /** Kinds that make a good break: petrol, service and rest areas. */
    val STOP_KINDS = setOf("fuel", "services", "rest_area")
}
