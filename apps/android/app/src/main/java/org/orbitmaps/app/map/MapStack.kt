package org.orbitmaps.app.map

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind
import org.orbitmaps.app.packs.Supersession
import kotlin.math.max
import kotlin.math.min

/** A [west], [south], [east], [north] box in degrees (west <= east: a view across the antimeridian is widened to the whole world). */
data class Box(val west: Double, val south: Double, val east: Double, val north: Double) {
    val area: Double get() = max(0.0, east - west) * max(0.0, north - south)

    fun contains(p: LngLat): Boolean = p.lon >= west && p.lon <= east && p.lat >= south && p.lat <= north

    fun contains(b: Box): Boolean = b.west >= west && b.east <= east && b.south >= south && b.north <= north

    /** Shares more than an edge with [b]. */
    fun intersects(b: Box): Boolean = b.west < east && b.east > west && b.south < north && b.north > south

    fun intersection(b: Box): Box? {
        val w = max(west, b.west)
        val e = min(east, b.east)
        val s = max(south, b.south)
        val n = min(north, b.north)
        return if (w < e && s < n) Box(w, s, e, n) else null
    }

    companion object {
        val WORLD = Box(-180.0, -85.06, 180.0, 85.06)

        /** From a manifest's [west, south, east, north] list. */
        fun of(bbox: List<Double>): Box? = if (bbox.size == 4) Box(bbox[0], bbox[1], bbox[2], bbox[3]) else null

        /** A map view's bounds; across the antimeridian (or wider than the world) it is the world's width. */
        fun view(west: Double, south: Double, east: Double, north: Double): Box {
            val s = south.coerceIn(-90.0, 90.0)
            val n = north.coerceIn(-90.0, 90.0)
            if (west > east || east - west >= 360.0) return Box(-180.0, s, 180.0, n)
            return Box(west, s, east, n)
        }

        /**
         * True when [boxes] together cover all of [view] (a view on the
         * border of two adjacent downloaded states is covered by both).
         * Exact for rectangles: the view is cut along every box edge and
         * each cell is checked.
         */
        fun covers(boxes: List<Box>, view: Box): Boolean {
            if (view.area == 0.0) return boxes.any { it.contains(view) }
            val clipped = boxes.mapNotNull { it.intersection(view) }
            if (clipped.isEmpty()) return false
            if (clipped.any { it.contains(view) }) return true
            val xs = (clipped.flatMap { listOf(it.west, it.east) } + view.west + view.east).distinct().sorted()
            val ys = (clipped.flatMap { listOf(it.south, it.north) } + view.south + view.north).distinct().sorted()
            for (i in 0 until xs.size - 1) {
                for (j in 0 until ys.size - 1) {
                    val mid = LngLat((xs[i] + xs[i + 1]) / 2, (ys[j] + ys[j + 1]) / 2)
                    if (clipped.none { it.contains(mid) }) return false
                }
            }
            return true
        }
    }
}

/** A downloaded region's map file as a vector source: offline, read from the phone. */
data class RegionTiles(
    val id: String,
    val box: Box,
    /**
     * pmtiles://file://… of the map file. Its path is its own for each version of the file
     * ([org.orbitmaps.app.packs.PackStore.storedName]): MapLibre keeps a PMTiles archive's header and
     * directory per URL, so an update read through the old URL would draw nothing until a restart.
     */
    val url: String,
    /** Changes when the file is replaced (an update), not when the region is re-read. */
    val key: String,
    /**
     * The map has data everywhere in [box] (a region cut to its box, [org.orbitmaps.app.packs.RegionPack.fillsBox]);
     * false for a state or country extract, whose box also covers its neighbours.
     */
    val fillsBox: Boolean = false,
    /**
     * The pack's declared deck ramp-unit scale ("deck_ramp_units"), or null when it declares none (an
     * older pack): [DeckHeight.rampUnits] resolves it to the scale the deck layer and [DeckHeight.topM]
     * are drawn at, so this region's flyover ramps render at the right height.
     */
    val deckRampUnits: Int? = null,
) {
    companion object {
        /** The region's map, or null when its map file is not on the phone (a search-only region, a download in progress). */
        fun of(region: InstalledRegion): RegionTiles? {
            val file = region.file(PackKind.MAP) ?: return null
            val box = Box.of(region.pack.bbox) ?: return null
            return RegionTiles(
                region.pack.id, box, "pmtiles://file://${file.absolutePath}",
                "${file.absolutePath}|${file.lastModified()}", region.pack.fillsBox, region.pack.deckRampUnits,
            )
        }
    }
}

/**
 * Everything the map may draw from. The map stacks these per view
 * ([MapStacking]); none of it is fetched until a view needs it.
 */
data class MapInputs(
    /** Downloaded regions with a map file. */
    val regions: List<RegionTiles> = emptyList(),
    /** The region the GPS put the user in: preferred where regions overlap. */
    val active: String? = null,
    /** The online world map's TileJSON; null in Private mode (or with no tile server set). */
    val onlineTiles: String? = null,
    /**
     * The bundled low-zoom world base (maxzoom 7, overzoomed beyond), null
     * when the app has none: [org.orbitmaps.app.packs.WorldBase.mapUrl], read
     * once by the view model (`pmtiles://asset://world/world.pmtiles`).
     */
    val worldBaseUrl: String? = null,
) {
    /** Changes whenever what may be drawn changes. */
    val key: String
        get() = buildString {
            append("r=").append(regions.joinToString(",") { "${it.id}@${it.key}" })
            append("|a=").append(active.orEmpty())
            append("|o=").append(onlineTiles.orEmpty())
            append("|w=").append(worldBaseUrl.orEmpty())
        }

    companion object {
        val NONE = MapInputs()

        /**
         * The inputs for [regions]. An [active] region that another of
         * [regions] replaces (the old Netherlands once a province is on the
         * phone, packs/Supersession) gives way to one of its parts: where a
         * part holds the centre the part is drawn (the smallest region holding
         * it otherwise), and the old region still is wherever no part does.
         */
        fun of(regions: List<InstalledRegion>, active: InstalledRegion?, onlineTiles: String?, worldBaseUrl: String?): MapInputs {
            val tiles = regions.mapNotNull(RegionTiles::of)
            val withMap = tiles.map { it.id }.toSet()
            val preferred = active?.let { a ->
                regions.filter { it.pack.id in withMap && Supersession.replaces(it.pack, a.pack) }
                    .minByOrNull { Box.of(it.pack.bbox)?.area ?: Double.MAX_VALUE }?.pack?.id ?: a.pack.id
            }
            return MapInputs(tiles, preferred, onlineTiles?.takeIf { it.isNotBlank() }, worldBaseUrl?.takeIf { it.isNotBlank() })
        }
    }
}

/** One vector source of the map, with the layer set drawn from it. */
data class StackSource(
    val id: String,
    val kind: Kind,
    val url: String,
    val layers: LayerSet,
    val region: String? = null,
    /**
     * The region pack's declared deck ramp-unit scale, or null (a region that declares none, or a
     * non-region source). The primary source's value sets the drawn deck layer's divisor
     * ([DeckHeight.applyRampUnits]), so this view's flyover ramps render at the right height.
     */
    val deckRampUnits: Int? = null,
) {
    enum class Kind { WORLD, ONLINE, REGION }
}

/**
 * Which layers a source gets (OrbitStyle defines the ids of each set):
 *  - [FULL]: every layer of the style, bound to the one best source of the view;
 *  - [LIGHT]: fills, water, the road network and place names, for the other
 *    sources at the view's edges (the online map past a region's edge, a
 *    neighbouring downloaded region);
 *  - [UNDER]: land cover and water only, from the world base under
 *    everything else, so no part of the view is ever blank land;
 *  - [BASE]: [UNDER] plus place labels, from the world base under the online
 *    map, so a city whose online tiles are unreachable still shows its name
 *    rather than a blank map (the labels collide away where the online map
 *    labels the place too).
 */
enum class LayerSet { FULL, LIGHT, UNDER, BASE }

/**
 * The map's sources for one view, bottom to top: the world base, the online
 * map, then downloaded regions (each its own source), the [primary] one last.
 */
data class MapStack(val sources: List<StackSource>) {
    val primary: StackSource? get() = sources.firstOrNull { it.layers == LayerSet.FULL }

    /** Tiles of this view come from a server. */
    val online: Boolean get() = sources.any { it.kind == StackSource.Kind.ONLINE }

    companion object {
        val EMPTY = MapStack(emptyList())
    }
}

/**
 * Which sources the map draws for a view (pure, unit-tested). The rule is
 * "draw where data exists": the region data on the phone is preferred, the
 * online map fills in only what the regions do not cover, and the world base
 * sits under both.
 *
 * Privacy is exact:
 *  - with [MapInputs.onlineTiles] null (Private mode) the online source is
 *    never in the stack, at any zoom;
 *  - at zoom >= [LOCAL_MIN_ZOOM] with the whole view inside downloaded
 *    regions (one, or several together) it is not in the stack either, so
 *    MapLibre has no online source to ask for tiles.
 *
 * Bottom to top:
 *  1. the world base when there is one: [LayerSet.UNDER], [LayerSet.BASE]
 *     when the online map is the primary source (its place labels show
 *     through an unreachable online map), or [LayerSet.FULL] when nothing
 *     better covers the view (Private mode outside every region, or zoomed
 *     out in Private mode);
 *  2. the online map when allowed and the view is zoomed out or not fully
 *     inside regions: [LayerSet.FULL] when the centre is outside every
 *     region (or zoomed out), else [LayerSet.LIGHT] for the strip past the
 *     region's edge;
 *  3. the regions intersecting the view, each its own source. The primary
 *     region (holding the centre, [atCentre]; in Private mode with the
 *     centre outside every region, the one with most of the view) gets
 *     [LayerSet.FULL]; neighbours get [LayerSet.LIGHT]. Regions are left out
 *     where the online map is primary, which draws the same data everywhere.
 *
 * At most [MAX_EDGE_SOURCES] light sets (the online edge included, most of
 * the view first) are drawn besides the full one, which bounds the layer
 * count of the busiest view (four regions meeting) below that of two full
 * sets. Coverage counts every region in view, drawn or not.
 *
 * Before the map has a camera ([view] null) the active region is drawn, else
 * the online map, else the world base: no online request on a guess.
 */
object MapStacking {
    /** Below this zoom a single region is too small to be the whole map. */
    const val LOCAL_MIN_ZOOM = 5.0

    /** Sources drawn with [LayerSet.LIGHT] besides the primary one, the online edge included (bounds the layer count). */
    const val MAX_EDGE_SOURCES = 2

    const val WORLD_ID = "omt-world"
    const val ONLINE_ID = "omt-online"

    fun decide(view: Box?, center: LngLat?, zoom: Double?, inputs: MapInputs): MapStack {
        val online = inputs.onlineTiles
        val world = inputs.worldBaseUrl
        fun world(set: LayerSet) = world?.let { StackSource(WORLD_ID, StackSource.Kind.WORLD, it, set) }
        fun online(set: LayerSet) = online?.let { StackSource(ONLINE_ID, StackSource.Kind.ONLINE, it, set) }
        fun region(r: RegionTiles, set: LayerSet) = StackSource(regionSourceId(r), StackSource.Kind.REGION, r.url, set, r.id, r.deckRampUnits)

        if (view == null) {
            val active = inputs.regions.firstOrNull { it.id == inputs.active }
                ?: center?.let { c -> inputs.regions.filter { it.box.contains(c) }.minByOrNull { it.box.area } }
            return when {
                active != null -> MapStack(listOfNotNull(world(LayerSet.UNDER), region(active, LayerSet.FULL)))
                online != null -> MapStack(listOfNotNull(world(LayerSet.BASE), online(LayerSet.FULL)))
                else -> MapStack(listOfNotNull(world(LayerSet.FULL)))
            }
        }

        val c = center ?: LngLat((view.west + view.east) / 2, (view.south + view.north) / 2)
        val zoomedOut = zoom != null && zoom < LOCAL_MIN_ZOOM
        val inView = inputs.regions.filter { it.box.intersects(view) || it.box.contains(c) }
        val atCentre = atCentre(inView.filter { it.box.contains(c) }, inputs.active)

        if (online != null) {
            // Zoomed out, or the centre outside every region: the online map is the map, the world
            // base ([LayerSet.BASE]) its place labels under it so an unreachable online map still names places.
            if (zoomedOut || atCentre == null) return MapStack(listOfNotNull(world(LayerSet.BASE), online(LayerSet.FULL)))
            // Every region in view counts for coverage, also those past the drawing cap.
            val covered = Box.covers(inView.map { it.box }, view)
            // Not covered: the online edge takes one of the light sets (it draws the neighbours' data too).
            val edges = neighbours(inView, atCentre, view, if (covered) MAX_EDGE_SOURCES else MAX_EDGE_SOURCES - 1)
            return MapStack(
                listOfNotNull(world(LayerSet.UNDER), if (covered) null else online(LayerSet.LIGHT)) +
                    edges.reversed().map { region(it, LayerSet.LIGHT) } + region(atCentre, LayerSet.FULL),
            )
        }

        // Private mode (or no tile server): the phone's data only.
        if (inView.isEmpty()) return MapStack(listOfNotNull(world(LayerSet.FULL)))
        if (zoomedOut && world != null) {
            val shown = inView.sortedByDescending { overlap(it, view) }.take(MAX_EDGE_SOURCES)
            return MapStack(listOf(StackSource(WORLD_ID, StackSource.Kind.WORLD, world, LayerSet.FULL)) + shown.reversed().map { region(it, LayerSet.LIGHT) })
        }
        val primary = atCentre ?: inView.maxBy { overlap(it, view) }
        val edges = neighbours(inView, primary, view, MAX_EDGE_SOURCES)
        return MapStack(listOfNotNull(world(LayerSet.UNDER)) + edges.reversed().map { region(it, LayerSet.LIGHT) } + region(primary, LayerSet.FULL))
    }

    /**
     * The region drawn in full at the centre, of those whose box holds it ([holding]): a region whose
     * map fills its box ([RegionTiles.fillsBox]) first, then the [active] one, then the smallest box.
     *
     * A box holding the centre does not mean the map has data there. A state's extract is cut to the
     * state, not to its box: Haryana's box holds Noida and East Delhi, where its map has no roads,
     * buildings or names. Drawn in full there (as the active region, it came first), it draws nothing,
     * and Delhi NCR, which has the data, gets the edge layers only: roads and water, no buildings,
     * names, points of interest, rail lines or paths. A region cut to its box has data wherever its
     * box holds the centre, so it is never the wrong one to draw in full.
     */
    fun atCentre(holding: List<RegionTiles>, active: String?): RegionTiles? =
        holding.minWithOrNull(compareBy<RegionTiles>({ !it.fillsBox }, { it.id != active }, { it.box.area }))

    /** Source id of a region's map: a new file (an update) is a new source. */
    fun regionSourceId(r: RegionTiles): String = "omt-region-${r.id}-${Integer.toHexString(r.key.hashCode())}"

    /** Up to [max] other regions in view, most of the view first. */
    private fun neighbours(inView: List<RegionTiles>, primary: RegionTiles, view: Box, max: Int): List<RegionTiles> =
        inView.filter { it != primary && it.box.intersects(view) }.sortedByDescending { overlap(it, view) }.take(max)

    private fun overlap(r: RegionTiles, view: Box): Double = r.box.intersection(view)?.area ?: 0.0
}
