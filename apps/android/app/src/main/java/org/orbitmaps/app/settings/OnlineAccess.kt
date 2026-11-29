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
 * - [updates]: update.json of the test channel (update/Updates), only in a build
 *   that has the updater (BuildConfig.UPDATER: test channel builds). Whether the
 *   daily check runs is the separate "Check for updates" setting; this says only
 *   whether a check may go online at all.
 */
data class OnlineAccess(val tiles: String?, val search: String?, val routing: String?, val updates: String? = null) {
    /** Nothing at all goes online. */
    val none: Boolean get() = tiles == null && search == null && routing == null && updates == null

    companion object {
        val NONE = OnlineAccess(null, null, null, null)

        /** [updater]: this build has the in-app updater (tests pass it; the app uses BuildConfig). */
        fun of(s: OrbitSettings, updater: Boolean = BuildConfig.UPDATER): OnlineAccess =
            if (s.privateMode) {
                NONE
            } else {
                OnlineAccess(url(s.tilesUrl), url(s.searchUrl), url(s.valhallaUrl), if (updater) url(s.updatesUrl) else null)
            }

        private fun url(value: String): String? = value.trim().takeIf { it.isNotEmpty() }

        /**
         * The User-Agent of Orbit's own requests to online services (search,
         * routing): the app and where its source is, as fair-use policies ask.
         * Nothing personal: no device, account or install id.
         */
        fun userAgent(version: String): String = "Orbit/$version (+$PROJECT_URL)"

        const val PROJECT_URL = "https://github.com/namanwtf/orbit"

        /**
         * The same User-Agent without the version, for the update check and its
         * download: the installed version stays on the phone (the comparison is
         * made there), so the server cannot tell which build asks.
         */
        const val NEUTRAL_USER_AGENT = "Orbit (+$PROJECT_URL)"
    }
}
