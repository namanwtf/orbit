package org.orbitmaps.app.location

/**
 * A rough position from the phone's network location, only when the user asks for it. Pure.
 *
 * Orbit takes its position from the GPS alone (location/GpsLocationProvider). Indoors the GPS sees
 * no sky, so "Show my position" can only show where the phone last was, hours ago perhaps
 * ([LocateFeedback.stale]). While it says it is waiting for GPS, the message offers one more way:
 * [ACTION] asks the phone's network location (Wi-Fi and cell towers) for one position
 * (location/NetworkLocation). Never on its own, never in the background, never while navigating:
 * only on that tap, once, and the GPS keeps running. On many phones the network location service
 * looks the Wi-Fi and cell towers up online; Orbit itself sends nothing ([NOTE] says so next to the
 * button).
 *
 * The position it gives is shown like any fix the phone already had ([outcome] follows
 * [PositionAge.prefer]): it replaces an old one (the 16 h old position indoors), never a GPS fix
 * less than a minute old, and the first GPS fix after it replaces it. It is drawn as the live dot
 * with a circle as wide as its accuracy (map/MapPuck), and turns grey a minute later like any fix.
 */
object NetworkFix {
    /** How long the one request waits for a position (15 s). */
    const val TIMEOUT_MS = 15_000L

    /** The button in the "waiting for GPS" message. */
    const val ACTION = "Use Wi-Fi & mobile network"

    /** Under the button: what the tap does, and who goes online. */
    const val NOTE = "Asks the phone's network location once. Orbit sends nothing; on many phones that service looks up nearby Wi-Fi and cell towers online."

    const val ASKING = "Asking the phone's network location for a rough position…"
    const val OFF = "This phone's network location is off. Turn it on in the phone's location settings, or wait for GPS."
    const val MISSING = "This phone has no network location. Waiting for GPS."
    const val TIMED_OUT = "The network gave no position within 15 s. Waiting for GPS."
    const val GPS_CURRENT = "GPS has your position now."
    const val NOT_BETTER = "The network's position is no better than the one shown. Waiting for GPS."

    /** How long the message chip stays up: a plain message, one with the button, while asking, a result. */
    const val MESSAGE_MS = 3_500L
    const val WITH_ACTION_MS = 10_000L
    const val ASKING_MS = TIMEOUT_MS + 2_000L
    const val RESULT_MS = 8_000L

    /**
     * What the message chip shows with [message]: the button ([action], with its [note]) or none, and
     * how long it stays up ([holdMs]). The chip shows it only while [message] is the message shown.
     */
    data class Note(val message: String, val action: String?, val note: String?, val holdMs: Long)

    /** The waiting-for-GPS [message] with the button. */
    fun offer(message: String): Note = Note(message, ACTION, NOTE, WITH_ACTION_MS)

    /** A message about the request (asking, or its result), without the button. */
    fun said(message: String): Note = Note(message, null, null, if (message == ASKING) ASKING_MS else RESULT_MS)

    /** Whether the phone has a network location, and whether it is on. */
    enum class Availability { MISSING, OFF, READY }

    /**
     * Whether the waiting-for-GPS message offers the button: on the browse map ([browsing]: not
     * navigating, not a free drive), with location allowed ([hasPermission]) and on ([gpsOn]; off,
     * the network location is off too), and only on a phone that has a network location
     * ([availability] not [Availability.MISSING]; off, the tap says so).
     */
    fun offers(browsing: Boolean, hasPermission: Boolean, gpsOn: Boolean, availability: Availability): Boolean =
        browsing && hasPermission && gpsOn && availability != Availability.MISSING

    /** What a tap does first: asks ([ASKING], null here), or says why it cannot. */
    fun cannot(availability: Availability): String? = when (availability) {
        Availability.MISSING -> MISSING
        Availability.OFF -> OFF
        Availability.READY -> null
    }

    /** What became of the network's position. */
    enum class Outcome {
        /** Shown now: nothing was shown, the shown position was old, or it is better than the shown one. */
        SHOW,

        /** Already shown: the same fix came first through the passive provider (location/GpsLocationProvider.passiveUpdates). */
        ALREADY_SHOWN,

        /** A GPS fix less than a minute old is shown: it stays. */
        GPS_CURRENT,

        /** A newer or closer position the phone had is shown: it stays. */
        NOT_BETTER,
    }

    /** Two stamps this close (ms) are the same fix: a fix's time is read from the monotonic clock each time (PositionAge.fixTimeMs). */
    const val SAME_FIX_MS = 1_000L

    /**
     * What becomes of the network's position [candidate] with [shown] the newest fix behind the shown
     * position, at [nowMs]: the rule for every fix the phone already had ([PositionAge.prefer]; the
     * network's is never "live", whatever the candidate says), so a cached or network fix never beats
     * a GPS fix less than a minute old, and a fresh one always beats an old one (the 16 h case).
     */
    fun outcome(shown: PositionAge.Stamp?, candidate: PositionAge.Stamp, nowMs: Long): Outcome {
        val c = candidate.copy(live = false)
        if (shown == null || PositionAge.prefer(shown, c, nowMs)) return Outcome.SHOW
        if (shown.live && !PositionAge.stale(shown.timeMs, nowMs)) return Outcome.GPS_CURRENT
        if (!shown.live && kotlin.math.abs(shown.timeMs - c.timeMs) <= SAME_FIX_MS) return Outcome.ALREADY_SHOWN
        return Outcome.NOT_BETTER
    }

    /**
     * The message for [outcome]; [accuracy] is the fix's accuracy as shown ("150 m"), null when the
     * fix has none.
     */
    fun result(outcome: Outcome, accuracy: String?): String = when (outcome) {
        Outcome.SHOW, Outcome.ALREADY_SHOWN -> approx(accuracy)
        Outcome.GPS_CURRENT -> GPS_CURRENT
        Outcome.NOT_BETTER -> NOT_BETTER
    }

    /** Whether the map goes to the network's position after [outcome]: when it is the one shown. */
    fun focuses(outcome: Outcome): Boolean = outcome == Outcome.SHOW || outcome == Outcome.ALREADY_SHOWN

    /**
     * The zoom the map goes to for a position [accuracyM] rough: its whole circle on screen, streets
     * round it when it is close (16), a district for a cell tower's kilometre or two (13).
     */
    fun zoomFor(accuracyM: Double?): Double = when {
        accuracyM == null || !accuracyM.isFinite() || accuracyM < 100.0 -> 16.0
        accuracyM < 300.0 -> 15.0
        accuracyM < 800.0 -> 14.0
        else -> 13.0
    }

    /** Where the map goes after a tap ([focuses]): the [serial]th such move, to [at] at [zoom]. */
    data class Focus(val serial: Int, val at: org.orbitmaps.app.geo.LngLat, val zoom: Double)

    /** "About here (±150 m) from the network. Waiting for GPS to sharpen it." */
    fun approx(accuracy: String?): String =
        if (accuracy != null) "About here (±$accuracy) from the network. Waiting for GPS to sharpen it."
        else "About here, from the network. Waiting for GPS to sharpen it."
}
