package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns a [MapWorld] into the style (pure, JVM-tested by MapWorldPaintTest).
 *
 * [apply] works on the template, after the palette's recolour
 * ([MapLookPaint]) and before [OrbitStyle] instantiates it per source and adds
 * the runtime layers. It changes paint and layout of the template's own
 * layers (textures, road widths, caps and joins, dashes, labels, buildings,
 * the light) and inserts the world's extra layers ([EXTRA_PREFIX]) next to
 * the layer each copies its source layer, filter and zoom range from: glows
 * under each level's roads, centre lines over its motorways and main roads,
 * outlines just after the area they outline (or over the flat buildings).
 * An extra layer stays within the level of the layer it follows (ground
 * roads, bridges), so the route's level of that layer is still drawn over
 * it, and only the primary source draws it ([OrbitStyle.draws]).
 *
 * [overlay] works on the composed style. It adds the world's ground texture
 * ([GROUND], just above the background) and its see-through texture
 * ([OVERLAY], just under the route's tunnel level: over every source's land,
 * water and buildings, under every road, border, label and runtime overlay).
 * Both are fills of one polygon over the whole world ([WORLD_SOURCE], in the
 * style itself: nothing is fetched), not background patterns: a
 * background-pattern drew nothing in MapLibre on the test emulator, not even
 * the background colour under it. The background keeps its solid land
 * colour, so the ground is painted everywhere, past the tiles' edge too.
 */
object MapWorldPaint {
    /** Ids of the layers a world adds start with this. */
    const val EXTRA_PREFIX = "world-"

    /** The see-through texture layer ([MapWorld.overlay]). */
    const val OVERLAY = "world-overlay"

    /** The ground texture layer ([MapWorld.ground]). */
    const val GROUND = "world-ground"

    /** The source of [GROUND] and [OVERLAY]: one polygon over the whole world. */
    const val WORLD_SOURCE = "world-area"

    /** The whole world in Web Mercator, as GeoJSON. */
    val WORLD_AREA: String =
        """{"type":"Feature","properties":{},"geometry":{"type":"Polygon","coordinates":[[[-180,-85.06],[180,-85.06],[180,85.06],[-180,85.06],[-180,-85.06]]]}}"""

    private val LEVELS = listOf("road", "tunnel", "bridge")
    private val KINDS = listOf("minor", "major", "highway")

    /** Template layers whose names a world restyles ([MapWorld.Labels]). */
    val NAME_LABELS: Set<String> = setOf("place-major", "place-minor", "road-label", "road-label-major", "water-label", "waterway-label")

    /** Template boundary layers ([MapWorld.boundaryDash]). */
    val BOUNDARIES: Set<String> = setOf("boundary-state") + Borders.IDS

    fun isExtra(id: String): Boolean = id.startsWith(EXTRA_PREFIX) || id.substringAfterLast('/').startsWith(EXTRA_PREFIX)

    /** [style] (a template, already recoloured) changed in place for [look]'s world; returned for chaining. */
    fun apply(style: JSONObject, look: MapLook): JSONObject {
        val world = look.world ?: return style
        val layers = style.optJSONArray("layers") ?: return style
        val list = (0 until layers.length()).map { layers.getJSONObject(it) }.toMutableList()
        for (layer in list) edit(layer, world)
        insertExtras(list, world)
        style.put("layers", JSONArray().apply { list.forEach { put(it) } })
        world.light?.let { l ->
            style.put(
                "light",
                JSONObject().put("anchor", l.anchor).put("color", LookPalette.hex(l.colour)).put("intensity", l.intensity)
                    .put("position", JSONArray(l.position)),
            )
        }
        return style
    }

    /**
     * The composed [style] with [look]'s ground texture ([GROUND], just above
     * the background) and see-through texture ([OVERLAY], under the route's
     * tunnel level), and their source ([WORLD_SOURCE]).
     */
    fun overlay(style: JSONObject, look: MapLook): JSONObject {
        val w = look.world ?: return style
        if (w.ground == null && w.overlay == null) return style
        val layers = style.optJSONArray("layers") ?: return style
        val list = (0 until layers.length()).map { layers.getJSONObject(it) }.toMutableList()
        if (list.any { it.optString("id") == GROUND || it.optString("id") == OVERLAY }) return style
        val sources = style.optJSONObject("sources") ?: JSONObject().also { style.put("sources", it) }
        // maxzoom 4: one rectangle, over-zoomed exactly; few tiles to cut.
        sources.put(WORLD_SOURCE, JSONObject().put("type", "geojson").put("data", JSONObject(WORLD_AREA)).put("maxzoom", 4).put("tolerance", 0))
        fun fill(id: String, pattern: String, opacity: Double) = JSONObject().put("id", id).put("type", "fill").put("source", WORLD_SOURCE)
            .put("paint", JSONObject().put("fill-pattern", pattern).put("fill-opacity", opacity))
        w.overlay?.let { o -> list.add(overlayIndex(list.map { it.optString("id") }), fill(OVERLAY, o.pattern, o.opacity)) }
        w.ground?.let { g -> list.add(list.indexOfFirst { it.optString("id") == "background" } + 1, fill(GROUND, g, 1.0)) }
        style.put("layers", JSONArray().apply { list.forEach { put(it) } })
        return style
    }

    /** Where [OVERLAY] goes among [ids]: before the route's tunnel level, else before the first road or label. */
    fun overlayIndex(ids: List<String>): Int {
        val tunnel = ids.indexOf(OrbitStyle.ROUTE_TUNNEL_CASING)
        if (tunnel >= 0) return tunnel
        val road = ids.indexOfFirst { it.startsWith("road-") || it.startsWith("tunnel-") }
        if (road >= 0) return road
        return ids.indexOf(OrbitStyle.FIRST_LABEL_LAYER).let { if (it < 0) ids.size else it }
    }

    /** The road level and kind of template id [id] ("road-major-case" → road, major, casing), or null. */
    fun roadOf(id: String): Triple<String, String, Boolean>? {
        val parts = id.split('-')
        if (parts.size !in 2..3 || parts[0] !in LEVELS || parts[1] !in KINDS) return null
        if (parts.size == 3 && parts[2] != "case") return null
        return Triple(parts[0], parts[1], parts.size == 3)
    }

    private fun edit(layer: JSONObject, w: MapWorld) {
        val id = layer.optString("id")
        val paint = layer.optJSONObject("paint") ?: JSONObject().also { layer.put("paint", it) }
        fun layout() = layer.optJSONObject("layout") ?: JSONObject().also { layer.put("layout", it) }
        val type = layer.optString("type")

        w.fills.entries.firstOrNull { id in it.key.ids }?.let { (_, pattern) ->
            if (type == "fill") {
                paint.put("fill-pattern", pattern)
                paint.put("fill-opacity", 1)
            }
        }
        if (id == "landuse-residential" && w.landuseOpacity != null) paint.put("fill-opacity", w.landuseOpacity)

        roadOf(id)?.let { (level, kind, casing) ->
            val k = if (casing) w.roads.casingScale else w.roads.fillScale
            if (k != 1.0 && paint.has("line-width")) paint.put("line-width", scaled(paint.get("line-width"), k))
            w.roads.cap?.let { layout().put("line-cap", it) }
            w.roads.join?.let { layout().put("line-join", it) }
        }

        if (id == "road-major-case" || id == "bridge-major-case") w.edges?.let { e ->
            val classes = JSONArray().apply { e.classes.forEach { put(it) } }
            paint.put("line-color", JSONArray().put("match").put(JSONArray().put("get").put("class")).put(classes).put(LookPalette.hex(e.colour)).put(paint.opt("line-color")))
        }

        if (id in BOUNDARIES) w.boundaryDash?.let { paint.put("line-dasharray", JSONArray(it)) }

        if (id == Buildings.EXTRUDED) {
            val b = w.blocks
            if (b.flat) {
                paint.put("fill-extrusion-height", 0)
                paint.put("fill-extrusion-base", 0)
                paint.put("fill-extrusion-vertical-gradient", false)
                // Flat blocks are not raised, so drop the corner rounding: it would only pay its several-times
                // geometry-memory cost for no visible gain in the battery-saving/2D look.
                layout().remove("fill-extrusion-rounded-corner-distance")
            } else if (b.heightScale != 1.0) {
                for (p in listOf("fill-extrusion-height", "fill-extrusion-base")) if (paint.has(p)) paint.put(p, scaled(paint.get(p), b.heightScale))
            }
            if (b.byHeight.isNotEmpty()) paint.put("fill-extrusion-color", byHeight(b.byHeight))
            b.verticalGradient?.let { if (!b.flat) paint.put("fill-extrusion-vertical-gradient", it) }
        }

        if (type == "symbol" && id !in MapLookPaint.KEEP && paint.has("text-color")) {
            w.labels.haloWidth?.let { paint.put("text-halo-width", it) }
            w.labels.haloBlur?.let { paint.put("text-halo-blur", it) }
            if (id in NAME_LABELS) {
                val l = layout()
                if (w.labels.uppercase) l.put("text-transform", "uppercase")
                w.labels.spacing?.let { l.put("text-letter-spacing", it) }
                if (w.labels.bold) l.put("text-font", JSONArray(listOf(BOLD)))
            }
        }
    }

    /** The bundled bold face (assets/glyphs): every glyph server Orbit uses serves it too. */
    const val BOLD = "Noto Sans Bold"

    /** A colour by building height ([Buildings.HEIGHT]: low where unknown) stepped through [stops]. */
    fun byHeight(stops: List<Pair<Double, Int>>): JSONArray {
        val a = JSONArray().put("step").put(JSONArray(Buildings.HEIGHT)).put(LookPalette.hex(stops.first().second))
        for ((h, c) in stops.drop(1)) a.put(h).put(LookPalette.hex(c))
        return a
    }

    /**
     * [value] (a width, a height) times [k]: a number scaled; a zoom curve
     * with each of its outputs scaled (a zoom expression must stay the
     * outermost one); anything else wrapped in ["*", k, value].
     */
    fun scaled(value: Any?, k: Double): Any? = when (value) {
        is Number -> round(value.toDouble() * k)
        is JSONArray -> {
            val op = value.optString(0)
            val zoomCurve = (op == "interpolate" && isZoom(value.opt(2))) || (op == "step" && isZoom(value.opt(1)))
            if (zoomCurve) {
                val out = JSONArray(value.toString())
                // interpolate: outputs at 4, 6, 8…; step: the first output at 2, then 4, 6…
                val first = if (op == "interpolate") 4 else 2
                var i = first
                while (i < out.length()) {
                    out.put(i, scaled(out.opt(i), k))
                    i += 2
                }
                out
            } else {
                JSONArray().put("*").put(k).put(value)
            }
        }
        else -> value
    }

    /** Kerb stripes over a motorway's edge: dash and gap, in line widths. */
    val KERB_DASH = listOf(1.5, 1.5)

    /**
     * [value] (a width) never under [min]: a number raised; each output of a
     * zoom curve raised (a number) or wrapped in ["max", min, output]; anything
     * else wrapped in ["max", min, value]. [min] 0 leaves [value] as it is.
     */
    fun atLeast(value: Any?, min: Double): Any? {
        if (min <= 0.0) return value
        return when (value) {
            is Number -> maxOf(value.toDouble(), min)
            is JSONArray -> {
                val op = value.optString(0)
                val zoomCurve = (op == "interpolate" && isZoom(value.opt(2))) || (op == "step" && isZoom(value.opt(1)))
                if (zoomCurve) {
                    val out = JSONArray(value.toString())
                    var i = if (op == "interpolate") 4 else 2
                    while (i < out.length()) {
                        out.put(i, atLeast(out.opt(i), min))
                        i += 2
                    }
                    out
                } else {
                    JSONArray().put("max").put(min).put(value)
                }
            }
            else -> value
        }
    }

    private fun isZoom(v: Any?): Boolean = v is JSONArray && v.length() == 1 && v.optString(0) == "zoom"

    private fun round(v: Double): Double = Math.round(v * 1000.0) / 1000.0

    /** The world's extra layers, each inserted next to its template layer (skipped when that layer is missing). */
    private fun insertExtras(list: MutableList<JSONObject>, w: MapWorld) {
        fun find(id: String) = list.firstOrNull { it.optString("id") == id }
        fun index(id: String) = list.indexOfFirst { it.optString("id") == id }
        fun copyOf(fromId: String, newId: String, type: String): JSONObject? {
            val from = find(fromId) ?: return null
            if (from.optString("source").isEmpty()) return null
            val o = JSONObject().put("id", newId).put("type", type).put("source", from.getString("source"))
            from.optString("source-layer").takeIf { it.isNotEmpty() }?.let { o.put("source-layer", it) }
            from.optJSONArray("filter")?.let { o.put("filter", JSONArray(it.toString())) }
            if (from.has("minzoom")) o.put("minzoom", from.get("minzoom"))
            if (from.has("maxzoom")) o.put("maxzoom", from.get("maxzoom"))
            return o
        }
        fun fillWidth(fromId: String): Any? = find(fromId)?.optJSONObject("paint")?.opt("line-width")

        w.glow?.let { g ->
            for (level in listOf("road", "bridge")) {
                val at = index("$level-minor-case").takeIf { it >= 0 } ?: continue
                val glows = listOfNotNull(
                    glow(copyOf("$level-major", "${EXTRA_PREFIX}glow-$level-major", "line"), fillWidth("$level-major"), g.major, g),
                    glow(copyOf("$level-highway", "${EXTRA_PREFIX}glow-$level-highway", "line"), fillWidth("$level-highway"), g.highway, g),
                )
                list.addAll(at, glows)
            }
        }
        w.centre?.let { c ->
            for (level in listOf("road", "bridge")) for ((kind, colour) in listOf("major" to c.major, "highway" to c.highway)) {
                val fromId = "$level-$kind"
                val width = fillWidth(fromId) ?: continue
                val o = copyOf(fromId, "${EXTRA_PREFIX}centre-$level-$kind", "line") ?: continue
                o.put("minzoom", maxOf(o.optDouble("minzoom", 0.0), c.minZoom))
                o.put("layout", JSONObject().put("line-cap", "butt").put("line-join", "round"))
                o.put(
                    "paint",
                    JSONObject().put("line-color", LookPalette.hex(colour)).put("line-width", atLeast(scaled(width, c.scale), c.minWidth))
                        .put("line-dasharray", JSONArray(c.dash)),
                )
                list.add(index(fromId) + 1, o)
            }
        }
        w.kerb?.let { colour ->
            for (level in listOf("road", "bridge")) {
                val fromId = "$level-highway-case"
                val width = find(fromId)?.optJSONObject("paint")?.opt("line-width") ?: continue
                val o = copyOf(fromId, "${EXTRA_PREFIX}kerb-$level-highway", "line") ?: continue
                o.put("layout", JSONObject().put("line-cap", "butt").put("line-join", "round"))
                o.put("paint", JSONObject().put("line-color", LookPalette.hex(colour)).put("line-width", width).put("line-dasharray", JSONArray(KERB_DASH)))
                list.add(index(fromId) + 1, o)
            }
        }
        for (o in w.outlines) {
            val line = copyOf(o.of, "${EXTRA_PREFIX}outline-${o.of}", "line") ?: continue
            o.minZoom?.let { line.put("minzoom", maxOf(line.optDouble("minzoom", 0.0), it)) }
            line.put("layout", JSONObject().put("line-join", "round").put("line-cap", "round"))
            line.put(
                "paint",
                JSONObject().put("line-color", LookPalette.hex(o.colour))
                    .put("line-width", JSONArray("""["interpolate",["linear"],["zoom"],12,${round(o.width * 0.6)},16,${o.width},18,${round(o.width * 1.5)}]""")),
            )
            val after = if (o.overBlocks) index(Buildings.EXTRUDED).takeIf { it >= 0 } ?: index(o.of) else index(o.of)
            list.add(after + 1, line)
        }
    }

    private fun glow(o: JSONObject?, width: Any?, colour: Int, g: MapWorld.Glow): JSONObject? {
        if (o == null || width == null) return null
        o.put("layout", JSONObject().put("line-join", "round").put("line-cap", "round"))
        o.put(
            "paint",
            JSONObject().put("line-color", LookPalette.hex(colour)).put("line-width", scaled(width, g.scale))
                .put("line-blur", scaled(width, g.scale * 0.5)).put("line-opacity", g.opacity),
        )
        return o
    }
}
