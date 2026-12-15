package org.orbitmaps.app.location

/**
 * The GPS status line in the No GPS bar's note (ui/NoGpsBar), in plain words (pure, unit-tested):
 * "GPS: searching 3 min · no GPS fix since Orbit opened · 9 satellites seen, 0 used · strongest 22 dB-Hz".
 * What the GPS is doing, as the phone reports it, so a long wait can be shown rather than guessed at:
 * how long Orbit's GPS request has been searching without a fix (it survives the position turning
 * old and current again: the request is never dropped for that, location/BrowseRequest), when a GPS
 * fix last reached Orbit, and what the satellite status says (android.location.GnssStatus, read only
 * while the line is on screen; no GPS request of its own).
 */
object GpsStatusLine {
    /** The latest satellite status: satellites seen, used in a fix, and the strongest signal (C/N0, dB-Hz; null for none). */
    data class Sky(val seen: Int, val used: Int, val strongestDbHz: Float?)

    fun sky(s: GnssSnapshot): Sky = Sky(s.inView, s.used, s.satellites.maxOfOrNull { it.cn0DbHz }?.takeIf { it > 0f })

    const val OFF = "GPS: switched off on the phone (Location is off)"
    const val NOT_RUNNING = "GPS: Orbit is not asking for a position now"
    const val NO_FIX_YET = "no GPS fix since Orbit opened"
    const val NO_REPORT = "no satellite report yet"
    const val NONE_SEEN = "no satellites seen"

    /**
     * The line. [gpsOn]: the phone's location switch. [requestSinceMs]: since when the GPS has had Orbit's
     * request without a break, null with none ([GpsRequests.Counts.activeSinceMs]). [lastFixAtMs]: when a GPS
     * fix last reached Orbit, null since Orbit opened. [sky]: the latest satellite status, null before the
     * first. Times on the monotonic clock, [nowMs] now.
     */
    fun text(gpsOn: Boolean, requestSinceMs: Long?, lastFixAtMs: Long?, sky: Sky?, nowMs: Long): String {
        if (!gpsOn) return OFF
        if (requestSinceMs == null) return NOT_RUNNING
        // Searching since the request started, or since the last fix if that came later.
        val since = maxOf(requestSinceMs, lastFixAtMs ?: requestSinceMs)
        val fix = lastFixAtMs?.let { "last GPS fix ${PositionAge.ago(nowMs - it)}" } ?: NO_FIX_YET
        return listOfNotNull("GPS: searching ${duration(nowMs - since)}", fix, skyText(sky)).joinToString(" · ")
    }

    /** "9 satellites seen, 0 used · strongest 22 dB-Hz", or that none was seen or reported yet. */
    fun skyText(sky: Sky?): String = when {
        sky == null -> NO_REPORT
        sky.seen <= 0 -> NONE_SEEN
        else -> {
            val counts = "${sky.seen} ${if (sky.seen == 1) "satellite" else "satellites"} seen, ${sky.used} used"
            sky.strongestDbHz?.let { "$counts · strongest ${Math.round(it)} dB-Hz" } ?: counts
        }
    }

    /** "under 1 min", "3 min", "2 h 5 min". */
    fun duration(ms: Long): String {
        val min = ms.coerceAtLeast(0L) / 60_000L
        return when {
            min < 1 -> "under 1 min"
            min < 60 -> "$min min"
            min % 60 == 0L -> "${min / 60} h"
            else -> "${min / 60} h ${min % 60} min"
        }
    }

    /**
     * How long from [nowMs] until the words change by the clock alone (the next whole minute of the
     * search or of the last fix's age), or null when nothing on the line counts time: the one wait to
     * schedule while the line is shown, no timer that ticks every second.
     */
    fun msUntilNextChange(requestSinceMs: Long?, lastFixAtMs: Long?, nowMs: Long): Long? {
        val since = requestSinceMs ?: return null
        val starts = listOfNotNull(maxOf(since, lastFixAtMs ?: since), lastFixAtMs)
        return starts.minOf { 60_000L - Math.floorMod(nowMs - it, 60_000L) }
    }
}
