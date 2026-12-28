package org.orbitmaps.app.settings

import org.orbitmaps.app.BuildConfig
import org.orbitmaps.app.privacy.OnlinePolicy
import org.orbitmaps.app.privacy.OnlineService
import org.orbitmaps.app.privacy.OnlineSwitches

/**
 * Which online services the app may use, and where to: the settings turned
 * into server addresses through the one rule of privacy/OnlinePolicy. Every
 * online feature asks here, so Private mode is a single switch that closes
 * all of them; a blank server address closes just that one.
 *
 * - [tiles]: TileJSON of the world map, used where no downloaded region
 *   covers the map (map/Basemap); only with "Online map outside downloaded
 *   regions" on (there is no tap for the map).
 * - [search]: Photon endpoint, asked after the offline index when "Search
 *   online" is tapped (search/OnlineSearch); [searchAsYouType] also as the
 *   user types, outside the downloaded regions.
 * - [routing]: Valhalla server, asked when "Get this route online" is tapped
 *   (routing/OnlineRouting); [autoRouting] also by itself when no offline route
 *   is possible.
 * - [updates]: update.json of this build's channel (update/Updates), only in a
 *   build that has the updater (BuildConfig.UPDATER: every release build), for
 *   Check now; [autoUpdates] also the daily check. The official build always
 *   reads the official feed, whatever is saved ([OrbitSettings.effectiveUpdatesUrl]).
 *
 * A glyph server the user set ([userGlyphs]) is part of the online map, and
 * closed the same way.
 */
data class OnlineAccess(
    val tiles: String?,
    val search: String?,
    val routing: String?,
    val updates: String? = null,
    /** Live transit times server (MOTIS/Transitous), usable only on an explicit tap; null in Private mode or when unset. */
    val transitLive: String? = null,
    val searchAsYouType: Boolean = false,
    val autoRouting: Boolean = false,
    val autoUpdates: Boolean = false,
) {
    /** Nothing at all goes online. */
    val none: Boolean get() = tiles == null && search == null && routing == null && updates == null

    companion object {
        val NONE = OnlineAccess(null, null, null, null)

        /**
         * [updater]: this build has the in-app updater; [channel]: its build channel, blank for
         * the official build (tests pass both; the app uses BuildConfig).
         */
        fun of(s: OrbitSettings, updater: Boolean = BuildConfig.UPDATER, channel: String = BuildConfig.ORBIT_CHANNEL): OnlineAccess {
            val sw = OnlineSwitches.of(s)
            fun allows(service: OnlineService, tapped: Boolean) = OnlinePolicy.allows(service, sw, userTapped = tapped)
            if (OnlineService.entries.none { allows(it, tapped = true) }) return NONE
            val updates = if (updater && allows(OnlineService.UPDATE_CHECK, tapped = true)) url(OrbitSettings.effectiveUpdatesUrl(s.updatesUrl, channel)) else null
            val search = if (allows(OnlineService.SEARCH, tapped = true)) url(s.searchUrl) else null
            val routing = if (allows(OnlineService.ROUTING, tapped = true)) url(s.valhallaUrl) else null
            return OnlineAccess(
                tiles = if (allows(OnlineService.MAP_TILES, tapped = false)) url(s.tilesUrl) else null,
                search = search,
                routing = routing,
                updates = updates,
                transitLive = if (allows(OnlineService.TIMETABLES_LIVE, tapped = true)) url(s.transitUrl) else null,
                searchAsYouType = search != null && allows(OnlineService.SEARCH, tapped = false),
                autoRouting = routing != null && allows(OnlineService.ROUTING, tapped = false),
                autoUpdates = updates != null && allows(OnlineService.UPDATE_CHECK, tapped = false),
            )
        }

        /**
         * The glyph URL the map may use from the settings: the user's server while the online map
         * may be used (it is part of it), else "" (the bundled glyphs): nothing the user set goes
         * online in Private mode or with "Online map outside downloaded regions" off. The phone
         * map and the car screen both style with it, so either switch restyles them.
         */
        fun userGlyphs(s: OrbitSettings): String =
            if (OnlinePolicy.allows(OnlineService.MAP_TILES, OnlineSwitches.of(s))) s.glyphsUrl else ""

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
