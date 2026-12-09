package org.orbitmaps.app.map

/**
 * What a world ([MapWorlds]) changes besides the colours of its [MapLook]'s
 * palette: textures, line shapes, extra lines, labels, 3D buildings and the
 * light. A world is a feel, not a tint: [MapWorldPaint] turns this description
 * into the style, and the gallery's preview (ui/WorldPreview) draws its little
 * street block from the same description and the same [patterns].
 *
 * Every extra layer comes from the primary source with the same source layer
 * and filter as the template layer it follows, and sits under the route's
 * level of that layer; every runtime overlay keeps the base theme's colours.
 */
data class MapWorld(
    /** The procedural images the world draws with (map: style images, preview: brushes). */
    val patterns: List<PatternSpec> = emptyList(),
    /**
     * The ground's texture, one of [patterns]: a fill over the whole world
     * ([MapWorldPaint.GROUND]) just above the background, which keeps its
     * solid land colour, so the ground is painted past the tiles' edge too.
     */
    val ground: String? = null,
    /** Area fills drawn with a pattern instead of a colour. */
    val fills: Map<Area, String> = emptyMap(),
    /** Residential areas drawn this see-through (the ground's texture shows), or as the template. */
    val landuseOpacity: Double? = null,
    /** A see-through texture over land and water, under every road and the route. */
    val overlay: Overlay? = null,
    val roads: RoadLines = RoadLines(),
    /** A soft glow under the motorways and main roads. */
    val glow: Glow? = null,
    /** Dashed centre lines on the motorways and main roads. */
    val centre: CentreLines? = null,
    /** Kerb stripes: dashes of this colour over the motorways' edges (the palette's casingHighway shows between them). */
    val kerb: Int? = null,
    /** Painted edges: the main roads of some classes edged in their own colour instead of the palette's casingMajor. */
    val edges: Edges? = null,
    /** Dark lines round areas, water and buildings. */
    val outlines: List<Outline> = emptyList(),
    /** Dash of every boundary line (in line widths), or the template's. */
    val boundaryDash: List<Double>? = null,
    val blocks: Blocks = Blocks(),
    /** The light on 3D buildings, or the template's. */
    val light: Light? = null,
    val labels: Labels = Labels(),
) {
    /** The ids of the images of [patterns]. */
    val patternIds: List<String> get() = patterns.map { it.id }

    /** Areas a world can texture, by the template layers that draw them. */
    enum class Area(val ids: List<String>) {
        GRASS(listOf("park", "landcover-grass", "landuse-cemetery")),
        WOOD(listOf("landcover-wood")),
        WATER(listOf("water")),
        SAND(listOf("landcover-sand")),
    }

    /** A see-through texture ([pattern] at [opacity]) over the whole world, at [MapWorldPaint.OVERLAY]'s place in the stack. */
    data class Overlay(val pattern: String, val opacity: Double = 1.0)

    /**
     * The road lines: [fillScale] and [casingScale] widen or narrow the
     * template's fills and edges; [cap] and [join] are MapLibre's line-cap
     * and line-join (null: the template's).
     */
    data class RoadLines(val fillScale: Double = 1.0, val casingScale: Double = 1.0, val cap: String? = null, val join: String? = null)

    /** A blurred line [scale] times the road's width under it, in each road's colour at [opacity]. */
    data class Glow(val highway: Int, val major: Int, val scale: Double, val opacity: Double)

    /**
     * A dashed line down each road, [scale] of its width but never thinner
     * than [minWidth] px (so it still shows on the thin roads of a city
     * overview), [dash] in line widths, from zoom [minZoom].
     */
    data class CentreLines(
        val highway: Int,
        val major: Int,
        val scale: Double = 0.12,
        val dash: List<Double> = listOf(5.0, 4.0),
        val minZoom: Double = 13.0,
        val minWidth: Double = 0.0,
    )

    /**
     * The edges (casings) of the main roads whose OpenMapTiles class is one
     * of [classes] ("primary", "secondary", "tertiary") in [colour], on the
     * ground and on bridges; the other main roads keep the palette's
     * casingMajor. Solid lines, so they show wherever the map is drawn.
     */
    data class Edges(val classes: List<String>, val colour: Int)

    /**
     * A line round the areas of template layer [of], in [colour], [width] px
     * at zoom 16. Over the 3D buildings when [overBlocks] (a world whose
     * buildings are flat), else just after [of]. From zoom [minZoom] when
     * set: round a narrow canal, an outline on a city overview would make it
     * look like a road.
     */
    data class Outline(val of: String, val colour: Int, val width: Double, val overBlocks: Boolean = false, val minZoom: Double? = null)

    /**
     * The 3D buildings: [flat] lays them on the ground (a flat world: no 3D),
     * [heightScale] squashes them, [byHeight] colours them by height
     * (render_height in metres → colour, stepwise), [verticalGradient] is
     * MapLibre's shading of the walls (null: the template's).
     */
    data class Blocks(
        val flat: Boolean = false,
        val heightScale: Double = 1.0,
        val byHeight: List<Pair<Double, Int>> = emptyList(),
        val verticalGradient: Boolean? = null,
    )

    /** MapLibre's light: [position] is radial, azimuth and polar angle (degrees); a polar angle near 90 is a low sun. */
    data class Light(val colour: Int, val intensity: Double, val position: List<Double>, val anchor: String = "map")

    /**
     * Place, road and water names: [uppercase], [spacing] (ems) and [bold]
     * (Noto Sans Bold, bundled) for the names; [haloWidth] and [haloBlur] for
     * every label's halo (null: the template's). Every font is one Orbit
     * bundles, so labels in any script render as before.
     */
    data class Labels(
        val uppercase: Boolean = false,
        val spacing: Double? = null,
        val bold: Boolean = false,
        val haloWidth: Double? = null,
        val haloBlur: Double? = null,
    )
}
