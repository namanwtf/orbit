package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.orbitmaps.app.packs.InstalledRegion
import org.orbitmaps.app.packs.PackKind

/** One region's terrain files, as sources of the map style (the PMTiles files on the phone). */
data class TerrainSource(val regionId: String, val demUrl: String, val contoursUrl: String, val key: String)

/**
 * What the style adds beyond the map tiles: the relief of the regions that have terrain installed
 * ([sources], shown while the user has Terrain on) and the unit of the heights on peaks and contour lines.
 * One value, compared by content, so MapController only reloads the style when it really changes.
 */
data class ReliefStyle(val sources: List<TerrainSource> = emptyList(), val feet: Boolean = false) {
    companion object {
        val NONE = ReliefStyle()

        /** Terrain of every [installed] region that has both its files, when [terrainOn]; [feet] for the heights. */
        fun of(installed: List<InstalledRegion>, terrainOn: Boolean, feet: Boolean): ReliefStyle {
            if (!terrainOn) return ReliefStyle(emptyList(), feet)
            val sources = installed.filter { it.complete }.mapNotNull { r ->
                val dem = r.file(PackKind.TERRAIN) ?: return@mapNotNull null
                val contours = r.file(PackKind.CONTOURS) ?: return@mapNotNull null
                TerrainSource(
                    r.pack.id,
                    "pmtiles://file://${dem.absolutePath}",
                    "pmtiles://file://${contours.absolutePath}",
                    "${dem.absolutePath}|${dem.lastModified()}|${contours.absolutePath}|${contours.lastModified()}",
                )
            }
            return ReliefStyle(sources, feet)
        }
    }
}

/**
 * Terrain on the map (pure, JVM-tested): per region with terrain installed, a hillshade from the
 * Terrarium elevation tiles ([PackKind.TERRAIN], a raster-dem source) under the roads and buildings, and
 * contour lines ([PackKind.CONTOURS]): thin lines every 20 m from zoom 13, index lines every 100 m from
 * zoom 11, and the height ("320 m" or "1,050 ft") along the index lines from zoom 12.5.
 *
 * Added to the composed style like the lane view ([LaneLayers.insert]), so an in-place source change
 * ([StylePlan]) sees them in both styles and leaves them alone; turning Terrain on or off, or a region's
 * terrain being installed, reloads the style (rare, user-initiated). The source-layer "contour" and its
 * "ele" attribute (metres) are what terrain.py writes.
 *
 * The peak labels of the exported style ([PEAK]) show metres; with [ReliefStyle.feet] their text is
 * switched to feet here, before the style loads.
 */
object Terrain {
    const val ATTRIBUTION = "Contains modified Copernicus DEM data"
    const val PEAK = "peak"
    const val CONTOUR_LAYER = "contour"

    private const val FEET_PER_METRE = 3.28084

    fun demSourceId(region: String) = "terrain-dem-$region"
    fun contourSourceId(region: String) = "terrain-contours-$region"
    fun hillshadeId(region: String) = "terrain-hillshade-$region"
    fun minorId(region: String) = "terrain-contour-$region"
    fun indexId(region: String) = "terrain-contour-index-$region"
    fun labelId(region: String) = "terrain-contour-label-$region"

    /** The layer ids the terrain of [region] adds. */
    fun layerIds(region: String) = listOf(hillshadeId(region), minorId(region), indexId(region), labelId(region))

    /** A height in metres as text: "320 m", or "1,050 ft" with [feet] (the "ele" attribute is metres). */
    fun heightText(metres: Double, feet: Boolean): String =
        if (feet) String.format(java.util.Locale.US, "%,d ft", Math.round(metres * FEET_PER_METRE)) else String.format(java.util.Locale.US, "%d m", Math.round(metres))

    /** The text-field expression that writes a contour's height, in metres or feet. */
    fun contourText(feet: Boolean): JSONArray = JSONArray(
        if (feet) """["concat",["to-string",["round",["*",["to-number",["get","ele"]],$FEET_PER_METRE]]]," ft"]"""
        else """["concat",["to-string",["round",["to-number",["get","ele"]]]]," m"]""",
    )

    /** The peak label: the name, with the height under it in feet (the exported style writes metres). */
    fun peakText(feet: Boolean): JSONArray {
        val height =
            if (feet) """["concat",["to-string",["round",["*",["to-number",["get","ele"]],$FEET_PER_METRE]]]," ft"]"""
            else """["concat",["to-string",["round",["to-number",["get","ele"]]]]," m"]"""
        return JSONArray("""["format",["coalesce",["get","name:en"],["get","name_en"],["get","name:latin"],["get","name"]],{},"\n",{},$height,{"font-scale":0.85}]""")
    }

    private val INDEX = """["==",["%",["to-number",["get","ele"]],100],0]"""

    private fun sources(region: TerrainSource): List<Pair<String, JSONObject>> = listOf(
        demSourceId(region.regionId) to JSONObject().put("type", "raster-dem").put("url", region.demUrl).put("encoding", "terrarium").put("tileSize", 256)
            .put("attribution", ATTRIBUTION),
        contourSourceId(region.regionId) to JSONObject().put("type", "vector").put("url", region.contoursUrl).put("attribution", ATTRIBUTION),
    )

    private fun hillshade(region: String, night: Boolean): JSONObject =
        JSONObject().put("id", hillshadeId(region)).put("type", "hillshade").put("source", demSourceId(region)).put("minzoom", 3)
            .put(
                "paint",
                JSONObject()
                    .put("hillshade-exaggeration", if (night) 0.45 else 0.35)
                    .put("hillshade-illumination-direction", 315)
                    .put("hillshade-shadow-color", if (night) "#05070b" else "#4a5568")
                    .put("hillshade-highlight-color", if (night) "#4b5568" else "#ffffff")
                    .put("hillshade-accent-color", if (night) "#0b0f17" else "#5b6577"),
            )

    private fun contourLines(region: String, night: Boolean): List<JSONObject> {
        val color = if (night) "#9aa6bb" else "#8a6f4d"
        val src = contourSourceId(region)
        fun line(id: String, filter: String, minzoom: Double, widths: String, opacity: Double) = JSONObject()
            .put("id", id).put("type", "line").put("source", src).put("source-layer", CONTOUR_LAYER).put("minzoom", minzoom)
            .put("filter", JSONArray(filter))
            .put("layout", JSONObject().put("line-join", "round").put("line-cap", "round"))
            .put("paint", JSONObject().put("line-color", color).put("line-opacity", opacity).put("line-width", JSONArray(widths)))
        return listOf(
            line(minorId(region), """["!",$INDEX]""", 13.0, """["interpolate",["linear"],["zoom"],13,0.35,16,0.8]""", if (night) 0.35 else 0.45),
            line(indexId(region), INDEX, 11.0, """["interpolate",["linear"],["zoom"],11,0.5,16,1.2]""", if (night) 0.55 else 0.65),
        )
    }

    private fun contourLabel(region: String, night: Boolean, feet: Boolean): JSONObject =
        JSONObject().put("id", labelId(region)).put("type", "symbol").put("source", contourSourceId(region)).put("source-layer", CONTOUR_LAYER)
            .put("minzoom", 12.5).put("filter", JSONArray(INDEX))
            .put(
                "layout",
                JSONObject()
                    .put("symbol-placement", "line").put("symbol-spacing", 380).put("text-field", contourText(feet))
                    .put("text-font", JSONArray("""["Noto Sans Regular"]""")).put("text-size", JSONArray("""["interpolate",["linear"],["zoom"],12.5,9,17,11]""")),
            )
            .put(
                "paint",
                JSONObject().put("text-color", if (night) "#b7c2d6" else "#6b5434").put("text-halo-color", if (night) "#10151f" else "#ffffff")
                    .put("text-halo-width", 1.2).put("text-opacity", 0.9),
            )

    /**
     * Add [relief] to [style] (the composed JSON, changed in place): the sources, the hillshade and the contour
     * lines just under the first road or building layer, the heights' labels under the road names; and the
     * peak labels' unit. A style without those anchor layers (no basemap) gets the terrain on top.
     */
    fun insert(style: JSONObject, theme: MapTheme, relief: ReliefStyle) {
        val night = theme == MapTheme.NIGHT
        val layers = style.optJSONArray("layers") ?: return
        val list = (0 until layers.length()).map { layers.getJSONObject(it) }.toMutableList()
        if (relief.feet) list.firstOrNull { it.optString("id") == PEAK }?.optJSONObject("layout")?.put("text-field", peakText(true))
        if (relief.sources.isNotEmpty()) {
            val out = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
            val under = ArrayList<JSONObject>()
            val labels = ArrayList<JSONObject>()
            for (r in relief.sources) {
                sources(r).forEach { (id, s) -> out.put(id, s) }
                under += hillshade(r.regionId, night)
                under += contourLines(r.regionId, night)
                labels += contourLabel(r.regionId, night, relief.feet)
            }
            fun indexOfAny(vararg ids: String) = ids.asSequence().map { id -> list.indexOfFirst { it.optString("id") == id } }.firstOrNull { it >= 0 } ?: -1
            val underAt = indexOfAny("building", "boundary-state", "tunnel-minor-case", "road-minor-case")
            if (underAt < 0) list.addAll(under) else list.addAll(underAt, under)
            val labelAt = indexOfAny(OrbitStyle.FIRST_LABEL_LAYER)
            if (labelAt < 0) list.addAll(labels) else list.addAll(labelAt, labels)
        }
        style.put("layers", JSONArray().apply { list.forEach { put(it) } })
    }
}
