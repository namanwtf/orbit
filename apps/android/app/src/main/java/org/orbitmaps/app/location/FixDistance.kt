package org.orbitmaps.app.location

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.nav.RouteOrigin

/**
 * "How far away" on the place card, the route sheet, saved places and the
 * parked car: measured only from a real, recent fix, so it always means "from
 * you". Never from the map centre (that reads as a distance from you too), and
 * not from a cached fix from hours ago. Pure.
 */
object FixDistance {
    /**
     * A fix that still says where the user is: taken within [maxAgeMs] of [nowMs]
     * (the age a shortcut may start a trip from, [RouteOrigin.FRESH_FIX_MS]), or
     * any fix while the live GPS stream is [tracking] — the browse stream skips
     * fixes that moved less than a few metres, so standing still the last one
     * stays current however old it is.
     */
    fun recent(fixTimeMs: Long?, nowMs: Long, tracking: Boolean, maxAgeMs: Long = RouteOrigin.FRESH_FIX_MS): Boolean =
        fixTimeMs != null && (tracking || nowMs - fixTimeMs in -maxAgeMs..maxAgeMs)

    /** Straight-line metres from [fix] to [to]; null without a recent fix ([recent]): nothing is shown then. */
    fun from(fix: LngLat?, fixTimeMs: Long?, nowMs: Long, tracking: Boolean, to: LngLat): Double? =
        fix?.takeIf { recent(fixTimeMs, nowMs, tracking) }?.let { haversine(it, to) }
}
