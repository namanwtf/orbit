package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.inBbox
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind

/** Where the map's vector tiles ("omt" source) come from. */
sealed interface Basemap {
    /** A style reload is needed when this changes. */
    val key: String

    /** Tiles are fetched from a server. */
    val online: Boolean get() = this is Online

    /** The downloaded region's PMTiles file: offline, no network. */
    data class Local(val region: InstalledRegion) : Basemap {
        override val key: String
            get() = region.file(PackKind.MAP)?.let { "local|${it.absolutePath}|${it.lastModified()}" } ?: "local|${region.pack.id}"
    }

    /** The online world map (a TileJSON in the OpenMapTiles schema, OpenFreeMap by default). */
    data class Online(val tileJsonUrl: String) : Basemap {
        override val key: String get() = "online|$tileJsonUrl"
    }

    /** No tiles at all: Private mode and nothing downloaded (a plain background). */
    data object None : Basemap {
        override val key: String get() = "none"
    }
}

/**
 * Which basemap the camera gets (pure, unit-tested):
 *
 *  1. inside a downloaded region (its box holds the map centre): that
 *     region's PMTiles, offline. The active region first (the one the GPS
 *     put the user in), else the smallest region holding the centre. Zoomed
 *     out past [LOCAL_MIN_ZOOM] (a continent in view) the world map takes
 *     over when online tiles are allowed, since one region would show as an
 *     island in an empty sea;
 *  2. else the online world map, when allowed ([onlineTiles] non-null:
 *     not in Private mode and a tile URL is set);
 *  3. else today's offline behaviour: the active region, or nothing.
 *
 * Before the map reports a camera ([center] null) the active region is
 * shown, else the world map.
 */
object BasemapChoice {
    /** Below this zoom a single region is too small to be the whole map. */
    const val LOCAL_MIN_ZOOM = 5.0

    fun choose(
        center: LngLat?,
        zoom: Double?,
        regions: List<InstalledRegion>,
        active: InstalledRegion?,
        onlineTiles: String?,
    ): Basemap {
        val withMap = regions.filter { it.file(PackKind.MAP) != null }
        val activeMap = active?.takeIf { it.file(PackKind.MAP) != null }
        if (center == null) return activeMap?.let { Basemap.Local(it) } ?: onlineTiles?.let { Basemap.Online(it) } ?: Basemap.None
        val zoomedOut = onlineTiles != null && zoom != null && zoom < LOCAL_MIN_ZOOM
        if (!zoomedOut) {
            val covering = activeMap?.takeIf { inBbox(it.pack.bbox, center) }
                ?: withMap.filter { inBbox(it.pack.bbox, center) }.minByOrNull { area(it.pack.bbox) }
            if (covering != null) return Basemap.Local(covering)
        }
        if (onlineTiles != null) return Basemap.Online(onlineTiles)
        return activeMap?.let { Basemap.Local(it) } ?: withMap.firstOrNull()?.let { Basemap.Local(it) } ?: Basemap.None
    }

    private fun area(b: List<Double>) = (b[2] - b[0]) * (b[3] - b[1])
}
