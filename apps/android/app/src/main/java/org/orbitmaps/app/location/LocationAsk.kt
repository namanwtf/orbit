package org.orbitmaps.app.location

/**
 * The location question and what waits on its answer. Pure.
 *
 * Only one system question can be on screen: asking again while one is showing
 * makes Android cancel the new one at once with an empty answer. So a second
 * ask while [pending] (the first start's own question, then "Drive" from a
 * shortcut) only joins the one showing: it marks it as asked by the user and
 * leaves the waiting drive or trip in place for the real answer. An empty
 * answer (the question was cancelled) is no answer, never a refusal.
 *
 * Kept in the activity's saved state ([encode]/[decode]), so a font size or
 * language change, or Android ending the process, while the question shows does
 * not drop the drive or trip that waits on it.
 */
data class LocationAsk(
    /** A system question is on screen; its answer has not come back yet. */
    val pending: Boolean = false,
    /** The question came from a tap (not only the first start's own question). */
    val byUser: Boolean = false,
    /** "Drive" was tapped without location: free drive starts once it is allowed. */
    val freeDriveAfter: Boolean = false,
    /** "Start" on a route was tapped without location: guidance (simulated or not) starts once it is allowed. */
    val navigationAfter: Boolean? = null,
) {
    /** The state after asking, and whether to show the system question now (not while one is showing). */
    fun ask(byUser: Boolean): Pair<LocationAsk, Boolean> = copy(pending = true, byUser = this.byUser || byUser) to !pending

    enum class Answer { GRANTED, REFUSED, NO_ANSWER }

    /** What follows the answer, besides passing [Decision.granted] on and clearing the state. */
    enum class Then {
        NOTHING,
        START_FREE_DRIVE,

        /** Free drive says why it cannot start. */
        FREE_DRIVE_REFUSED,
        START_NAVIGATION,

        /** Guidance says why it cannot start. */
        NAVIGATION_REFUSED,

        /** Answered with only the approximate location: say what it means. */
        ANSWERED,
    }

    data class Decision(
        /** The precise location is allowed now. */
        val granted: Boolean,
        /** Refused for good: say where to turn it on (the system shows no question any more). */
        val blocked: Boolean,
        val then: Then,
        /** For [Then.START_NAVIGATION] and [Then.NAVIGATION_REFUSED]: the trip was a simulated one. */
        val simulate: Boolean = false,
    )

    /**
     * What to do with an [answer]. [rationale] is Android's "show why" flag after it;
     * [grantedNow] is the precise permission as it stands (read for a cancelled question).
     */
    fun decide(answer: Answer, rationale: Boolean, grantedNow: Boolean): Decision {
        val sim = navigationAfter == true
        if (answer == Answer.NO_ANSWER) {
            // Cancelled: no message. Allowed meanwhile (it can be, in the phone's settings): go on as allowed.
            val then = when {
                !grantedNow -> Then.NOTHING
                freeDriveAfter -> Then.START_FREE_DRIVE
                navigationAfter != null -> Then.START_NAVIGATION
                else -> Then.NOTHING
            }
            return Decision(grantedNow, blocked = false, then = then, simulate = sim)
        }
        val granted = answer == Answer.GRANTED
        // Refused for good, Android shows no question at all: without this the tap would do nothing visible.
        val blocked = !granted && byUser && !rationale
        val then = when {
            freeDriveAfter -> if (granted) Then.START_FREE_DRIVE else if (!blocked) Then.FREE_DRIVE_REFUSED else Then.NOTHING
            navigationAfter != null -> if (granted) Then.START_NAVIGATION else if (!blocked) Then.NAVIGATION_REFUSED else Then.NOTHING
            byUser && !granted && !blocked -> Then.ANSWERED
            else -> Then.NOTHING
        }
        return Decision(granted, blocked, then, sim)
    }

    /** For the activity's saved state. */
    fun encode(): String = listOf(
        if (pending) "1" else "0",
        if (byUser) "1" else "0",
        if (freeDriveAfter) "1" else "0",
        when (navigationAfter) { null -> "-"; true -> "1"; false -> "0" },
    ).joinToString(",")

    companion object {
        /** The answer from the system's result map: empty means the question was cancelled. */
        fun answer(result: Map<String, Boolean>, precise: String): Answer = when {
            result.isEmpty() -> Answer.NO_ANSWER
            result[precise] == true -> Answer.GRANTED
            else -> Answer.REFUSED
        }

        /** Back from [encode]; anything unreadable is a fresh state. */
        fun decode(s: String?): LocationAsk {
            val p = s?.split(",") ?: return LocationAsk()
            if (p.size != 4) return LocationAsk()
            return LocationAsk(
                pending = p[0] == "1",
                byUser = p[1] == "1",
                freeDriveAfter = p[2] == "1",
                navigationAfter = when (p[3]) { "1" -> true; "0" -> false; else -> null },
            )
        }
    }
}
