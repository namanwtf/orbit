package org.orbitmaps.app.ui.about

/**
 * Transit packs keep only the part of each GTFS feed inside the region and a
 * 28-day service window (infra/packs/transit). Creative Commons Attribution
 * licences (CC BY, CC BY-SA and the rest of that family) ask a changed copy to
 * say it was changed, so feeds under them get a short notice next to their
 * credit (text: R.string.transit_feed_adapted). The German Data licence
 * Germany - Attribution 2.0 (DL-DE-BY-2.0) asks the same, so its feeds get it
 * too. Public-domain feeds (CC0, PDDL, DL-DE-ZERO) and other licences get none,
 * and so does a pack that records no licence.
 */
object AdaptedNotice {
    private const val CC_BY_URL = "creativecommons.org/licenses/by"
    private const val DL_DE_BY = "dl-de-by-2.0"
    private const val DL_DE_BY_URL = "govdata.de/dl-de/by-2-0"

    /** True when [license] (an SPDX id, or a licence URL) is a CC BY family licence or DL-DE-BY-2.0. */
    fun appliesTo(license: String): Boolean {
        val l = license.trim().lowercase()
        if (l == "cc-by" || l.startsWith("cc-by-") || l == DL_DE_BY) return true
        val url = l.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (url.trimEnd('/') == DL_DE_BY_URL) return true
        if (!url.startsWith(CC_BY_URL)) return false
        val next = url.getOrNull(CC_BY_URL.length)
        return next == null || next == '/' || next == '-'
    }

    /** True when any feed in a pack's [meta] needs the notice (false for packs without licences). */
    fun anyFeed(meta: Map<String, String>): Boolean = TransitMeta.feeds(meta).any { it.adapted }
}
