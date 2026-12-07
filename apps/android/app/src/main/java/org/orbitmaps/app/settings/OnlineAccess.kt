package org.orbitmaps.app.settings

import org.orbitmaps.app.BuildConfig

/**
 * Which online services the app may use right now: the one place that turns
 * the settings into "may this feature go online, and where to". Every online
 * feature asks here, so Private mode is a single switch that closes all of
 * them; a blank server address closes just that one.
 *
 * - [tiles]: TileJSON of the world map, used where no downloaded region
 *   covers the map (map/Basemap).
 * - [search]: Photon endpoint, asked after the offline index (search/OnlineSearch).
 * - [routing]: Valhalla server, used where no downloaded region covers a route
 *   (routing/OnlineRouting).
 * - [updates]: update.json of this build's channel (update/Updates), only in a
 *   build that has the updater (BuildConfig.UPDATER: every release build). The
 *   official build always reads the official feed, whatever is saved
 *   ([OrbitSettings.effectiveUpdatesUrl]). Whether the daily check runs is the
 *   separate "Check for updates" setting; this says only whether a check may go
 *   online at all.
 *
 * A glyph server the user set ([userGlyphs]) is online as well, and closed by
 * Private mode the same way.
 */
data class OnlineAccess(val tiles: String?, val search: String?, val routing: String?, val updates: String? = null) {
    /** Nothing at all goes online. */
    val none: Boolean get() = tiles == null && search == null && routing == null && updates == null

    companion object {
        val NONE = OnlineAccess(null, null, null, null)

        /**
         * [updater]: this build has the in-app updater; [channel]: its build channel, blank for
         * the official build (tests pass both; the app uses BuildConfig).
         */
        fun of(s: OrbitSettings, updater: Boolean = BuildConfig.UPDATER, channel: String = BuildConfig.ORBIT_CHANNEL): OnlineAccess =
            if (s.privateMode) {
                NONE
            } else {
                val updates = if (updater) url(OrbitSettings.effectiveUpdatesUrl(s.updatesUrl, channel)) else null
                OnlineAccess(url(s.tilesUrl), url(s.searchUrl), url(s.valhallaUrl), updates)
            }

        /**
         * The glyph URL the map may use from the settings: the user's server, or "" (the bundled
         * glyphs, plus the online map's own server when that is allowed) in Private mode, where
         * nothing the user set goes online. The phone map and the car screen both style with it,
         * so turning Private mode on restyles them without the user's server.
         */
        fun userGlyphs(s: OrbitSettings): String = if (s.privateMode) "" else s.glyphsUrl

        private fun url(value: String): String? = value.trim().takeIf { it.isNotEmpty() }

        const val PROJECT_URL = "https://github.com/namanwtf/orbit"

        /**
         * The one User-Agent of every request Orbit makes (map, search, routing,
         * region list and downloads, timetables, map reports, update check): the
         * app and where its source is, as fair-use policies ask, and nothing else.
         * No version (the server cannot tell which build asks), no Android
         * version, phone model or processor, no account or install id. Put on
         * every request by [org.orbitmaps.app.map.NeutralUserAgentInterceptor]
         * ([org.orbitmaps.app.AppHttp], map/MapHttp).
         */
        const val NEUTRAL_USER_AGENT = "Orbit (+$PROJECT_URL)"
    }
}
