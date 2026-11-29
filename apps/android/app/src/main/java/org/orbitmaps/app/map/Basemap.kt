package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/**
 * What the map draws from ([inputs]: every downloaded region, the online
 * map when allowed, the world base) and, for the credit line under the
 * panels, what the view mostly shows (the subtype).
 *
 * The map itself does not reload when the subtype changes: MapController
 * stacks [inputs] per view ([MapStacking], with the map's real bounds) and
 * adds or removes sources in place. The subtype comes from the same rule on
 * the view the camera centre and zoom imply ([BasemapChoice]).
 */
sealed interface Basemap {
    val inputs: MapInputs

    /** Changes whenever the map has something new to draw from (a region installed, Private mode) or the credit changes. */
    val key: String

    /** Tiles on screen may come from a server (the "Online map" mark, OpenFreeMap's credit). */
    val online: Boolean get() = this is Online

    /** Mostly a downloaded region's PMTiles file: offline, no network. */
    data class Local(val region: InstalledRegion, override val inputs: MapInputs = MapInputs.NONE) : Basemap {
        override val key: String get() = "local|${region.pack.id}#${inputs.key}"
    }

    /** The online world map (a TileJSON in the OpenMapTiles schema, OpenFreeMap by default) is on screen. */
    data class Online(val tileJsonUrl: String, override val inputs: MapInputs = MapInputs.NONE) : Basemap {
        override val key: String get() = "online|$tileJsonUrl#${inputs.key}"
    }

    /** Only the bundled world base: Private mode outside every downloaded region. */
    data class World(val url: String, override val inputs: MapInputs = MapInputs.NONE) : Basemap {
        override val key: String get() = "world|$url#${inputs.key}"
    }

    /** No tiles at all: Private mode, nothing downloaded and no world base (a plain background). */
    data class None(override val inputs: MapInputs = MapInputs.NONE) : Basemap {
        override val key: String get() = "none#${inputs.key}"
    }
}

/**
 * The view model's [Basemap] (pure, unit-tested): the inputs, and the stack
 * [MapStacking] gives for the view around [center] at [zoom], summarised.
 * The view model only knows the camera centre and zoom, so the view is
 * estimated generously ([APPROX_HALF_WIDTH_DP] x [APPROX_HALF_HEIGHT_DP]
 * around the centre, more than a phone shows flat): near a region's edge
 * the credit says "Online map" a little early rather than late.
 */
object BasemapChoice {
    /** Below this zoom a single region is too small to be the whole map. */
    const val LOCAL_MIN_ZOOM = MapStacking.LOCAL_MIN_ZOOM

    const val APPROX_HALF_WIDTH_DP = 320.0
    const val APPROX_HALF_HEIGHT_DP = 640.0

    fun choose(
        center: LngLat?,
        zoom: Double?,
        regions: List<InstalledRegion>,
        active: InstalledRegion?,
        onlineTiles: String?,
        worldBaseUrl: String? = null,
    ): Basemap {
        val inputs = MapInputs.of(regions, active, onlineTiles, worldBaseUrl)
        val view = if (center != null && zoom != null) approximateView(center, zoom) else null
        val stack = MapStacking.decide(view, center, zoom, inputs)
        val primary = stack.primary
        return when {
            stack.online -> Basemap.Online(inputs.onlineTiles!!, inputs)
            primary?.kind == StackSource.Kind.REGION -> regions.first { it.pack.id == primary.region }.let { Basemap.Local(it, inputs) }
            primary?.kind == StackSource.Kind.WORLD -> Basemap.World(primary.url, inputs)
            else -> Basemap.None(inputs)
        }
    }

    /** The box a north-up, flat view of a phone-sized map around [center] at [zoom] covers, generously. */
    fun approximateView(center: LngLat, zoom: Double): Box {
        // MapLibre: the world is 512 dp wide at zoom 0.
        val degPerDp = 360.0 / (512.0 * 2.0.pow(zoom))
        val dLon = APPROX_HALF_WIDTH_DP * degPerDp
        val dLat = APPROX_HALF_HEIGHT_DP * degPerDp * cos(center.lat.coerceIn(-85.0, 85.0) * PI / 180)
        return Box.view(center.lon - dLon, center.lat - dLat, center.lon + dLon, center.lat + dLat)
    }
}
