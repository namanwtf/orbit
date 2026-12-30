package org.orbitmaps.app.location

/**
 * A rough position from the phone's network location, when the user asks for it. Pure.
 *
 * Orbit takes its position from the GPS alone (location/GpsLocationProvider). Indoors, or on a train,
 * the GPS sees no sky, so the map can only show where the phone last was, hours ago perhaps
 * ([LocateFeedback.stale]). While the GPS has no fix, the slim "No GPS yet" bar on the browse map
 * (ui/NoGpsBar, [NetworkAuto]) offers one more way: **Once** asks the phone's network location (Wi-Fi
 * and cell towers) for one position (location/NetworkLocation); **Always** turns on Settings › Privacy ›
 * "Use Wi-Fi & mobile network when there is no GPS", which asks once now and then by itself at most
 * once a minute while the GPS still has no fix ([NetworkAutoWatch]). Never in the background, never
 * while navigating, never in Private mode, and the GPS keeps running. On many phones the network
 * location service looks the Wi-Fi and cell towers up online; Orbit itself sends nothing ([NOTE]
 * says so behind the bar's (i) and under the setting).
 *
 * The position it gives is shown like any fix the phone already had ([outcome] follows
 * [PositionAge.prefer]): it replaces an old one (the 16 h old position indoors), never a GPS fix
 * less than a minute old, and the first GPS fix after it replaces it. It is drawn as the live dot
 * with a circle as wide as its accuracy (map/MapPuck), the bar turns into "Rough position ±150 m ·
 * network", and the dot turns grey a minute later like any fix.
 */
object NetworkFix {
    /** How long the one request waits for a position (15 s). */
    const val TIMEOUT_MS = 15_000L

    /** What the network location is called on screen: the setting's title starts with it. */
    const val ACTION = "Use Wi-Fi & mobile network"

    /** Behind the bar's (i) and under the setting: what Once does, and who goes online. */
    const val NOTE = "Asks the phone's network location once. Orbit sends nothing; on many phones that service looks up nearby Wi-Fi and cell towers online."

    const val OFF = "This phone's network location is off. Turn it on in the phone's location settings, or wait for GPS."
    const val MISSING = "This phone has no network location. Waiting for GPS."
    const val TIMED_OUT = "The network gave no position within 15 s. Waiting for GPS."
    const val GPS_CURRENT = "GPS has your position now."
    const val NOT_BETTER = "The network's position is no better than the one shown. Waiting for GPS."

    /** How long the message chip stays up: a plain message, a result after a tap. */
    const val MESSAGE_MS = 3_500L
    const val RESULT_MS = 8_000L

    /** A message about a tap's request and how long the message chip shows it ([holdMs]), only while [message] is the message shown. */
    data class Note(val message: String, val holdMs: Long)

    /** What came of a tap that showed no position (it could not ask, no answer, a better one stays). */
    fun said(message: String): Note = Note(message, RESULT_MS)

    /** Whether the phone has a network location, and whether it is on. */
    enum class Availability { MISSING, OFF, READY }

    /**
     * Whether the network can be offered (the "No GPS yet" bar, Always): on the browse map ([browsing]:
     * not navigating, not a free drive), with location allowed ([hasPermission]) and on ([gpsOn]; off,
     * the network location is off too), and only on a phone that has a network location
     * ([availability] not [Availability.MISSING]; off, a tap says so and Always waits).
     */
    fun offers(browsing: Boolean, hasPermission: Boolean, gpsOn: Boolean, availability: Availability): Boolean =
        browsing && hasPermission && gpsOn && availability != Availability.MISSING

    /** What a tap does first: asks (null here), or says why it cannot. */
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
     * The message for [outcome] after a tap when the position is not shown; a shown one ([focuses]) is
     * said by the bar itself ("Rough position ±150 m · network"), so this is null then.
     */
    fun result(outcome: Outcome): String? = when (outcome) {
        Outcome.SHOW, Outcome.ALREADY_SHOWN -> null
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
}
