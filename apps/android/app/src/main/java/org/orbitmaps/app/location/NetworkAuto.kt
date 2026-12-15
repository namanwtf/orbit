package org.orbitmaps.app.location

/**
 * The browse map while the GPS has no fix: when the slim "No GPS yet" bar shows (ui/NoGpsBar), and
 * when Orbit asks the phone's network location by itself (Settings › Privacy › "Use Wi-Fi & mobile
 * network when there is no GPS", the bar's **Always**). Pure; [NetworkAutoWatch] keeps the state and
 * schedules the one check due next.
 *
 * The GPS first gets [SEARCH_GRACE_MS] on the map (a fix outdoors takes a few seconds), unless the
 * user taps "Show my position". After that, while the shown position is not a current GPS fix (an old
 * one, none, or a network one), the bar offers **Once** (one request, location/NetworkAsk) and
 * **Always**. With Always on, Orbit asks at once and then at most every [INTERVAL_MS] while that lasts,
 * only in the foreground on the browse map, never in Private mode, never navigating or in a free drive.
 */
object NetworkAuto {
    /** How long the GPS searches on the map before the bar offers the network, or Always asks it (20 s). */
    const val SEARCH_GRACE_MS = 20_000L

    /** At most one network request this often by itself (60 s: as long as a fix stays current, location/PositionAge). */
    const val INTERVAL_MS = 60_000L

    /**
     * The browse map now. [watching]: Orbit on screen, on the map, browsing (not navigating, no free
     * drive). [offered]: the network can be offered at all (location/NetworkFix.offers: location allowed
     * and on, the phone has a network location); [ready]: that network location is on. [gpsCurrent]: the
     * shown position is a GPS fix less than a minute old. [searchedMs]: how long the map has been
     * watched. [tapped]: "Show my position" was tapped since. [always]: the setting.
     */
    data class Situation(
        val watching: Boolean,
        val privateMode: Boolean,
        val offered: Boolean,
        val ready: Boolean,
        val gpsCurrent: Boolean,
        val searchedMs: Long,
        val tapped: Boolean,
        val always: Boolean,
    )

    /** The GPS has had its chance and has no current fix: the bar may show, Always may ask. Never in Private mode. */
    fun waiting(s: Situation): Boolean =
        s.watching && !s.privateMode && !s.gpsCurrent && (s.tapped || s.searchedMs >= SEARCH_GRACE_MS)

    /** How long until [waiting] turns true by the clock alone (the grace runs out), or null: the one check to schedule. */
    fun msUntilWaiting(s: Situation): Long? =
        if (s.watching && !s.privateMode && !s.gpsCurrent && !s.tapped && s.searchedMs < SEARCH_GRACE_MS) SEARCH_GRACE_MS - s.searchedMs else null

    /** Orbit asks the network by itself now: Always on, a network location that is on, and [waiting]. */
    fun asksByItself(s: Situation): Boolean = s.always && s.offered && s.ready && waiting(s)

    /** How long from [nowMs] until the next request by itself: at once the first time, then [INTERVAL_MS] after the last one (any). */
    fun nextAskInMs(lastAskAtMs: Long?, nowMs: Long): Long =
        lastAskAtMs?.let { (it + INTERVAL_MS - nowMs).coerceIn(0L, INTERVAL_MS) } ?: 0L

    /**
     * Whether the map goes to the network's position after [outcome] (location/NetworkFix.focuses):
     * always after a tap ([byUser], Once or Always); by itself only the first position of a stretch
     * without GPS ([focusedThisStretch] false), and only when the map was not moved since it was last
     * put on the position ([panned] false). The camera is never re-centred on every automatic fix.
     */
    fun focuses(outcome: NetworkFix.Outcome, byUser: Boolean, focusedThisStretch: Boolean, panned: Boolean): Boolean =
        NetworkFix.focuses(outcome) && (byUser || (!focusedThisStretch && !panned))

    /**
     * What the bar shows. [newest] is the newest fix behind the shown position and [old] whether it is
     * old; [dismissed]: closed with × since the last current GPS fix; [asking]: a network request is
     * under way. A network position (any fix not from the GPS) still current is the quiet label
     * ([NoGpsBar.Rough]), also after ×; otherwise the offer, asking or Always on, once [waiting].
     */
    fun bar(s: Situation, newest: PositionAge.Stamp?, old: Boolean, dismissed: Boolean, asking: Boolean): NoGpsBar {
        if (!s.watching || s.privateMode || s.gpsCurrent || !s.offered) return NoGpsBar.Hidden
        if (newest != null && !newest.live && !old) return NoGpsBar.Rough(newest.accuracyM)
        if (!waiting(s) || dismissed) return NoGpsBar.Hidden
        val since = newest?.timeMs
        return when {
            asking -> NoGpsBar.Asking(since)
            // Always with the phone's network location off: Once says so when tapped.
            s.always && s.ready -> NoGpsBar.Auto(since)
            else -> NoGpsBar.Offer(since)
        }
    }
}

/** The slim bar on the browse map while the GPS has no fix (ui/NoGpsBar). [sinceMs]: when the shown position was taken (UTC ms), null without one. */
sealed interface NoGpsBar {
    data object Hidden : NoGpsBar

    /** "No GPS yet", the old position's age, **Once** and **Always**, (i) and ×. */
    data class Offer(val sinceMs: Long?) : NoGpsBar

    /** "No GPS yet", asking the network now. */
    data class Asking(val sinceMs: Long?) : NoGpsBar

    /** "No GPS yet", Always on: the network is asked by itself. */
    data class Auto(val sinceMs: Long?) : NoGpsBar

    /** A network position is shown: "Rough position ±150 m · network", "GPS still searching". No buttons. */
    data class Rough(val accuracyM: Float?) : NoGpsBar
}
