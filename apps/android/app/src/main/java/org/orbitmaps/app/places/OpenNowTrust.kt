package org.orbitmaps.app.places

/**
 * When the place card may say "Open now" / "Closed", and when it reads the
 * hours again (pure, unit-tested).
 *
 * A place's hours are in its own local time, but the card only knows the
 * phone's time zone. So the computed status is shown only when the place is
 * very likely in that zone: near the user ([NEAR_M]), or in the country the
 * phone's zone belongs to when that country has one zone. Otherwise (a place
 * looked up abroad, or across a multi-zone country) the card shows the hours
 * as written and no status, rather than a status that may be hours off.
 *
 * While the card stays open the status is read again at the next opening or
 * closing time ([refreshDelayMs]): one wake-up per change, at most an hour
 * apart, never a per-second tick.
 */
object OpenNowTrust {
    /** A place this close to the user is taken to be in the phone's time zone. */
    const val NEAR_M = 300_000.0

    /** Longest wait between two readings of the hours (also covers a zone or clock change). */
    const val MAX_WAIT_MS = 60 * 60 * 1000L

    /** Shortest wait, so a boundary reached a moment early cannot spin. */
    const val MIN_WAIT_MS = 1_000L

    /** Read a little after the boundary, so the new minute is already the one asked about. */
    const val SLACK_MS = 500L

    /** Countries with more than one time zone on land (or with far islands in another zone): the country alone says nothing. */
    private val MULTI_ZONE = setOf(
        "AU", "BR", "CA", "CD", "CL", "EC", "ES", "FM", "FR", "GL", "ID", "KI", "KZ", "MN", "MX", "NZ", "PF", "PT", "RU", "UM", "US",
    )

    /**
     * Whether the place's hours can be read in the phone's time zone: [distanceM]
     * from the user (null when the position is unknown) is within [NEAR_M], or
     * [placeCountry] (from its position) is the single-zone country of the
     * phone's zone ([zoneCountry]). Codes are ISO 3166-1 alpha-2.
     */
    fun useDeviceZone(distanceM: Double?, placeCountry: String?, zoneCountry: String?): Boolean {
        if (distanceM != null && distanceM.isFinite() && distanceM <= NEAR_M) return true
        val place = placeCountry?.take(2)?.uppercase() ?: return false
        val zone = zoneCountry?.take(2)?.uppercase() ?: return false
        return place == zone && place !in MULTI_ZONE
    }

    /** How long to wait at [nowMs] before reading the hours again, given their next change at [nextChangeMs] (null: none known). */
    fun refreshDelayMs(nextChangeMs: Long?, nowMs: Long): Long =
        if (nextChangeMs == null) MAX_WAIT_MS else (nextChangeMs - nowMs + SLACK_MS).coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)
}
