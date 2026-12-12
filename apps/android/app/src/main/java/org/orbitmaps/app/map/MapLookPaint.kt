package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject

/**
 * The recolour pass of a [MapLook]: paints the base map's layers of an
 * exported style template (assets/styles) from the look's [LookPalette].
 * Pure (JVM-tested by MapLookPaintTest).
 *
 * Layers are matched by their template id, in groups by what they draw: land
 * and land use, water, buildings, the road network by kind (minor, major,
 * highway; their tunnels and bridges alike) and class, rail and paths,
 * boundaries (state lines; every border view's country lines, [Borders]),
 * and the labels. A colour property is only replaced where the
 * layer already has it, so the pass never adds paint a layer type does not
 * take. Anything not listed keeps its colours: every runtime overlay (route,
 * alternates, track, lanes, terrain, pins, traffic signals, the puck), which
 * OrbitStyle and MapController add after this pass with the base theme's
 * accent and safety colours, and the road shields ([KEEP]).
 */
object MapLookPaint {
    /**
     * Template layers that keep the base theme's colours: a shield's number is
     * drawn on the badge of the base theme's sprite, so its text colour belongs
     * to that badge, not to the look.
     */
    val KEEP: Set<String> = setOf("road-shield")

    /** The road layers' kinds by id suffix, for every level (road-, tunnel-, bridge-). */
    private val ROAD_LEVELS = listOf("road-", "tunnel-", "bridge-")

    /** [style] (a template: its layers are the tile layers) recoloured in place for [look]; returned for chaining. */
    fun apply(style: JSONObject, look: MapLook): JSONObject {
        if (look.ownColours) return style
        val layers = style.optJSONArray("layers") ?: return style
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            val paint = layer.optJSONObject("paint") ?: continue
            val colours = colours(layer.optString("id"), look.palette) ?: continue
            for ((property, value) in colours) if (paint.has(property)) paint.put(property, value)
        }
        return style
    }

    /**
     * The colours template layer [id] takes from [p], by paint property (a
     * colour or a by-class expression); null for a layer the pass leaves alone.
     */
    fun colours(id: String, p: LookPalette): Map<String, Any>? {
        if (id in KEEP) return null
        when (id) {
            "background" -> return mapOf("background-color" to hex(p.land))
            "landuse-residential", "landuse-institutional" -> return fill(p.landuse)
            "landuse-cemetery", "park", "landcover-grass" -> return fill(p.park)
            "landcover-wood" -> return fill(p.wood)
            "landcover-sand" -> return fill(p.sand)
            "water" -> return fill(p.water)
            "waterway" -> return line(p.waterLine)
            "building" -> return mapOf("fill-color" to hex(p.building), "fill-outline-color" to hex(p.buildingOutline))
            // By height, as in the base themes: low blocks a shade into the ground, tall ones lighter.
            "building-3d" -> return mapOf("fill-extrusion-color" to byHeight(p))
            // Raised flyover decks in the casing of the road they carry, lifted off it (LookPalette.deckHighway),
            // so their sides stand out from the ground and the bridges' own lines; their pillars and shadow.
            "flyover-deck" -> return mapOf("fill-extrusion-color" to byClass(listOf("motorway", "trunk"), p.deckHighway, p.deckMajor))
            "flyover-pillar" -> return mapOf("fill-extrusion-color" to hex(p.deckPillar))
            "flyover-deck-shadow" -> return fill(p.deckShadow)
            "boundary-state" -> return line(p.boundary)
            Borders.COUNTRY, Borders.INDIA, Borders.LOCAL, Borders.LOCAL_DISPUTED -> return line(p.country)
            "path" -> return line(p.path)
            "rail" -> return line(p.rail)
            "bridge-shadow" -> return line(p.shadow)
            "road-label", "peak", "housenumber", "place-minor" -> return text(hex(p.label), p)
            "road-label-major" -> return text(byClass(listOf("motorway", "trunk", "primary"), p.labelStrong, p.label), p)
            "place-major" -> return text(hex(p.labelStrong), p)
            "waterway-label", "water-label" -> return text(hex(p.waterLabel), p)
        }
        if (id.startsWith("poi-")) return text(hex(p.poi), p)
        val level = ROAD_LEVELS.firstOrNull { id.startsWith(it) } ?: return null
        return when (id.removePrefix(level)) {
            "minor" -> line(byClass(listOf("service", "track"), p.service, p.minor))
            "major" -> line(byClass(listOf("primary"), p.primary, p.secondary))
            "highway" -> line(byClass(listOf("motorway"), p.motorway, p.trunk))
            "minor-case" -> line(p.casing)
            "major-case" -> line(p.casingMajor)
            "highway-case" -> line(p.casingHighway)
            else -> null
        }
    }

    private fun hex(rgb: Int) = LookPalette.hex(rgb)

    /** The 3D buildings' colour by height ([Buildings.HEIGHT]), with the base themes' stops (4, 15, 40 m). */
    fun byHeight(p: LookPalette): JSONArray = JSONArray(
        """["interpolate",["linear"],${Buildings.HEIGHT},${Buildings.DEFAULT_HEIGHT_M},"${hex(p.building3dLow)}",15,"${hex(p.building3d)}",40,"${hex(p.building3dTall)}"]""",
    )

    private fun fill(rgb: Int): Map<String, Any> = mapOf("fill-color" to hex(rgb))

    private fun line(rgb: Int): Map<String, Any> = mapOf("line-color" to hex(rgb))

    private fun line(value: Any): Map<String, Any> = mapOf("line-color" to value)

    private fun text(colour: Any, p: LookPalette): Map<String, Any> = mapOf("text-color" to colour, "text-halo-color" to hex(p.halo))

    /** [these] road classes in [match], the rest in [other] (one colour when both are the same). */
    private fun byClass(these: List<String>, match: Int, other: Int): Any =
        if (match == other) {
            hex(match)
        } else {
            JSONArray().put("match").put(JSONArray().put("get").put("class")).put(JSONArray(these)).put(hex(match)).put(hex(other))
        }
}
