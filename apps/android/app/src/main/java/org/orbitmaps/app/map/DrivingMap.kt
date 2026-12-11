package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LayoutPropertyValue
import org.maplibre.android.style.layers.PaintPropertyValue
import java.util.Locale

/**
 * The driving version of a map style: while a trip is on, the map steps
 * back so the route and the car stand out. Fewer labels (water names and
 * peaks go; road names, road numbers, city and town names and the driving
 * places stay; house numbers only from zoom [HOUSENUMBER_MIN_ZOOM]), quieter
 * roads (each road colour keeps [ROAD_CHROMA] of its colourfulness at the same
 * lightness: grey roads, each class still as light or dark as before),
 * softer 3D buildings ([BUILDING_OPACITY]) and fainter district and village
 * names ([PLACE_OPACITY]). The minor points of interest are hidden by the
 * navigation map mode as before ([NavigationPois]).
 *
 * The changes are read off the composed style ([of]: every source's copy of
 * a layer, every built-in style and world, since they all recolour the same
 * template layers), so the browse value of each is known and comes back
 * exactly when the trip ends. Switching is a handful of paint and layout
 * changes at the start and the end of a trip (MapController, with the
 * navigation map mode), never per frame and never a style reload; the route
 * preview and the browse map draw the style as it is.
 */
class DrivingMap private constructor(val changes: List<Change>) {
    enum class Kind { PAINT, LAYOUT, MIN_ZOOM }

    /**
     * One property of one layer: its value on the browse map and while driving (style JSON values).
     * [browseSet]: the style names the browse value (else it is MapLibre's default for the property).
     */
    data class Change(val layer: String, val kind: Kind, val name: String, val browse: Any, val driving: Any, val browseSet: Boolean = true)

    val layerIds: Set<String> get() = changes.mapTo(LinkedHashSet()) { it.layer }

    /** The value of [change] while [driving] or not. */
    fun value(change: Change, driving: Boolean): Any = if (driving) change.driving else change.browse

    /** Writes the [driving] (or browse) values into a style JSON's layers (pure; the tests read the result). */
    fun applyTo(style: JSONObject, driving: Boolean) {
        val layers = style.optJSONArray("layers") ?: return
        val byId = (0 until layers.length()).mapNotNull { layers.optJSONObject(it) }.associateBy { it.optString("id") }
        for (c in changes) {
            val layer = byId[c.layer] ?: continue
            val v = value(c, driving)
            val key = when (c.kind) {
                Kind.MIN_ZOOM -> null
                Kind.PAINT -> "paint"
                Kind.LAYOUT -> "layout"
            }
            val target = if (key == null) layer else layer.optJSONObject(key) ?: JSONObject().also { layer.put(key, it) }
            if (driving || c.browseSet) target.put(c.name, v) else target.remove(c.name)
            if (key != null && target.length() == 0) layer.remove(key)
        }
    }

    /** Brings the loaded [style] to the [driving] (or browse) values; a value already there is left alone. Main thread. */
    fun show(style: Style, driving: Boolean) {
        for (c in changes) {
            val layer = style.getLayer(c.layer) ?: continue
            val v = value(c, driving)
            when (c.kind) {
                Kind.MIN_ZOOM -> {
                    val z = (v as Number).toFloat()
                    if (layer.minZoom != z) layer.minZoom = z
                }
                Kind.LAYOUT -> if (layer.visibility.value != v) layer.setProperties(LayoutPropertyValue(c.name, v))
                Kind.PAINT -> runtime(c.name, v)?.let { layer.setProperties(PaintPropertyValue(c.name, it)) }
            }
        }
        MapTrace.record("driving-map") { "${if (driving) "driving" else "browse"}: ${changes.size} changes" }
    }

    private fun runtime(name: String, v: Any): Any? = when (val lv = LayerValues.of(name, v)) {
        is LayerValue.Expr -> Expression.Converter.convert(lv.json)
        is LayerValue.Text -> lv.value
        is LayerValue.Num -> lv.value
        is LayerValue.Flag -> lv.value
        is LayerValue.Nums -> lv.values.toTypedArray()
        is LayerValue.Texts -> lv.values.toTypedArray()
        null -> null
    }

    companion object {
        /** A road colour keeps this much of its colourfulness while driving. */
        const val ROAD_CHROMA = 0.3

        /** The 3D (and flat) buildings' opacity is multiplied by this while driving. */
        const val BUILDING_OPACITY = 0.55

        /** District and village names' opacity is multiplied by this while driving. */
        const val PLACE_OPACITY = 0.6

        /** House numbers start at this zoom while driving (the browse map's is lower). */
        const val HOUSENUMBER_MIN_ZOOM = 18.0

        /** Label layers hidden while driving: water names and mountain peaks say nothing about the road. */
        val HIDDEN: Set<String> = setOf("water-label", "waterway-label", "peak")

        /** District, suburb and village names: fainter, not gone (a village name on a country road helps). */
        const val PLACE_MINOR = "place-minor"
        const val HOUSENUMBER = "housenumber"

        private const val NONE = "none"
        private const val VISIBLE = "visible"

        val EMPTY = DrivingMap(emptyList())

        /** A template layer id: the style's own, or the part after "<source>/" of an edge source's copy. */
        fun templateId(id: String): String = id.substringAfterLast('/')

        /** Is template layer [id] (a line layer) a road, path, rail, or a world's line drawn on a road? */
        fun isRoadLine(id: String): Boolean =
            id.startsWith("road-") || (id.startsWith("bridge-") && id != "bridge-shadow") || id.startsWith("tunnel-") ||
                id == "path" || id == "rail" ||
                id.startsWith("${MapWorldPaint.EXTRA_PREFIX}glow-") || id.startsWith("${MapWorldPaint.EXTRA_PREFIX}centre-") ||
                id.startsWith("${MapWorldPaint.EXTRA_PREFIX}kerb-")

        /** The driving changes of a composed (or exported) [style], read before anything is changed. */
        fun of(style: JSONObject): DrivingMap {
            val layers = style.optJSONArray("layers") ?: return EMPTY
            val out = ArrayList<Change>()
            for (i in 0 until layers.length()) {
                val layer = layers.optJSONObject(i) ?: continue
                val id = layer.optString("id")
                val t = templateId(id)
                val type = layer.optString("type")
                val paint = layer.optJSONObject("paint")
                fun opacity(name: String, factor: Double) {
                    val set = paint?.opt(name)
                    val browse = set ?: 1.0
                    val driving = scaled(browse, factor) ?: return
                    out += Change(id, Kind.PAINT, name, browse, driving, browseSet = set != null)
                }
                when {
                    type == "line" && isRoadLine(t) -> {
                        val browse = paint?.opt("line-color") ?: continue
                        val driving = quietColours(browse)
                        if (StylePlan.canonical(driving) != StylePlan.canonical(browse)) out += Change(id, Kind.PAINT, "line-color", browse, driving)
                    }
                    type == "fill-extrusion" && t == Buildings.EXTRUDED -> opacity("fill-extrusion-opacity", BUILDING_OPACITY)
                    type == "fill" && t == Buildings.FLAT -> opacity("fill-opacity", BUILDING_OPACITY)
                    type == "symbol" && t == PLACE_MINOR -> opacity("text-opacity", PLACE_OPACITY)
                    type == "symbol" && t in HIDDEN -> {
                        val set = layer.optJSONObject("layout")?.optString("visibility")?.takeIf { it.isNotEmpty() }
                        out += Change(id, Kind.LAYOUT, "visibility", if (set == NONE) NONE else VISIBLE, NONE, browseSet = set != null)
                    }
                    type == "symbol" && t == HOUSENUMBER -> {
                        val set = layer.opt("minzoom") as? Number
                        val browse = set?.toDouble() ?: 0.0
                        if (browse < HOUSENUMBER_MIN_ZOOM) out += Change(id, Kind.MIN_ZOOM, "minzoom", set ?: 0.0, HOUSENUMBER_MIN_ZOOM, browseSet = set != null)
                    }
                }
            }
            return if (out.isEmpty()) EMPTY else DrivingMap(out)
        }

        /** [rgb] (0xRRGGBB) with [ROAD_CHROMA] of its colourfulness (CIE L*a*b*), at the same lightness; a grey stays. */
        fun quiet(rgb: Int): Int {
            val r = rgb shr 16 and 0xFF
            val g = rgb shr 8 and 0xFF
            val b = rgb and 0xFF
            if (r == g && g == b) return rgb and 0xFFFFFF
            val lab = RouteInk.lab(rgb)
            return fromLab(lab[0], lab[1] * ROAD_CHROMA, lab[2] * ROAD_CHROMA)
        }

        /** sRGB (0xRRGGBB, clipped) of a CIE L*a*b* colour (D65): the inverse of [RouteInk.lab]. */
        fun fromLab(l: Double, a: Double, b: Double): Int {
            val fy = (l + 16) / 116
            val fx = fy + a / 500
            val fz = fy - b / 200
            fun inv(t: Double) = (t * t * t).let { if (it > 0.008856) it else (t - 16.0 / 116) / 7.787 }
            val x = 0.95047 * inv(fx)
            val y = inv(fy)
            val z = 1.08883 * inv(fz)
            fun gamma(v: Double): Int {
                val c = if (v <= 0.0031308) 12.92 * v else 1.055 * Math.pow(v, 1 / 2.4) - 0.055
                return Math.round(c * 255).toInt().coerceIn(0, 255)
            }
            val rr = gamma(3.2406 * x - 1.5372 * y - 0.4986 * z)
            val gg = gamma(-0.9689 * x + 1.8758 * y + 0.0415 * z)
            val bb = gamma(0.0557 * x - 0.2040 * y + 1.0570 * z)
            return (rr shl 16) or (gg shl 8) or bb
        }

        private val HEX = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})")

        /** Every "#rgb"/"#rrggbb" colour in a style value (a colour or an expression) made [quiet]; other values unchanged. */
        fun quietColours(value: Any): Any = when (value) {
            is String -> if (HEX.matches(value)) hex(quiet(parse(value))) else value
            is JSONArray -> JSONArray().also { a -> for (i in 0 until value.length()) a.put(quietColours(value.get(i))) }
            is JSONObject -> JSONObject(value.toString())
            else -> value
        }

        private fun parse(hex: String): Int {
            val h = hex.removePrefix("#")
            val full = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h
            return full.toInt(16)
        }

        private fun hex(rgb: Int) = String.format(Locale.ROOT, "#%06x", rgb and 0xFFFFFF)

        /**
         * An opacity value times [factor]: a number, or a zoom curve (interpolate or step on
         * ["zoom"]) with number outputs; null for anything else (left as it is).
         */
        fun scaled(value: Any, factor: Double): Any? {
            fun round(v: Double) = Math.round(v * 1000.0) / 1000.0
            if (value is Number) return round(value.toDouble() * factor)
            if (value !is JSONArray || value.length() < 3) return null
            val op = value.optString(0)
            val outputs: IntProgression = when {
                op == "interpolate" && isZoom(value.opt(2)) -> 4 until value.length() step 2
                op == "step" && isZoom(value.opt(1)) -> 2 until value.length() step 2
                else -> return null
            }
            val copy = JSONArray(value.toString())
            for (i in outputs) {
                val v = copy.opt(i) as? Number ?: return null
                copy.put(i, round(v.toDouble() * factor))
            }
            return copy
        }

        private fun isZoom(v: Any?): Boolean = v is JSONArray && v.length() == 1 && v.optString(0) == "zoom"
    }
}
