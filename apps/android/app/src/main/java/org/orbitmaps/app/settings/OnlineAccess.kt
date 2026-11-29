package org.orbitmaps.app.settings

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
 */
data class OnlineAccess(val tiles: String?, val search: String?, val routing: String?) {
    /** Nothing at all goes online. */
    val none: Boolean get() = tiles == null && search == null && routing == null

    companion object {
        val NONE = OnlineAccess(null, null, null)

        fun of(s: OrbitSettings): OnlineAccess =
            if (s.privateMode) NONE else OnlineAccess(url(s.tilesUrl), url(s.searchUrl), url(s.valhallaUrl))

        private fun url(value: String): String? = value.trim().takeIf { it.isNotEmpty() }

        /**
         * The User-Agent of Orbit's own requests to online services (search,
         * routing): the app and where its source is, as fair-use policies ask.
         * Nothing personal: no device, account or install id.
         */
        fun userAgent(version: String): String = "Orbit/$version (+$PROJECT_URL)"

        const val PROJECT_URL = "https://github.com/namanwtf/orbit"
    }
}
