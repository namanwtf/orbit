package org.orbitmaps.app.ui.about

/**
 * Transit packs keep only the part of each GTFS feed inside the region and a
 * 28-day service window (infra/packs/transit). Creative Commons Attribution
 * licences (CC BY, CC BY-SA and the rest of that family) ask a changed copy to
 * say it was changed, so feeds under them get a short notice next to their
 * credit (text: R.string.transit_feed_adapted). Public-domain feeds (CC0, PDDL)
 * and other licences get none, and so does a pack that records no licence.
 */
object AdaptedNotice {
    private const val CC_BY_URL = "creativecommons.org/licenses/by"

    /** True when [license] (an SPDX id, or a licence URL) is a CC BY family licence. */
    fun appliesTo(license: String): Boolean {
        val l = license.trim().lowercase()
        if (l == "cc-by" || l.startsWith("cc-by-")) return true
        val url = l.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (!url.startsWith(CC_BY_URL)) return false
        val next = url.getOrNull(CC_BY_URL.length)
        return next == null || next == '/' || next == '-'
    }

    /** True when any feed in a pack's [meta] needs the notice (false for packs without licences). */
    fun anyFeed(meta: Map<String, String>): Boolean = TransitMeta.feeds(meta).any { it.adapted }
}
