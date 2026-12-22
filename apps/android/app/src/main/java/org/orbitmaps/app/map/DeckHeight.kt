package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * How high a flyover deck stands, in one place for the app: the exported
 * style's deck, pillar and ground-shadow layers (apps/web/src/map/style.ts,
 * DECK_TOP and deckByZoom) and, mirrored here, the route's ribbon on a deck
 * ([RouteRibbon]) and the follow car lifted onto it (MapController's follow
 * moves). DeckHeightTest reads the exported styles and checks that the
 * expressions built here are the very ones the deck layer uses, so the
 * route and the car can never drift off the deck's top.
 *
 * A deck's top is [TOP_HIGH_M] for a motorway, trunk or primary road
 * ([HIGH_CLASSES]: an elevated road, about three storeys), [TOP_LOW_M] for
 * the other classes, [M_PER_LEVEL] more for each OSM level above the first,
 * times the ramp share near a landing (twentieths). By zoom ([ZOOM_SCALE]) it is
 * flat at 14, a touch taller at 15 and its true height from 17: at the
 * highway follow zoom a true 11 m is only a few pixels.
 *
 * Pure Kotlin, unit-tested.
 */
object DeckHeight {
    const val TOP_HIGH_M = 11.0
    const val TOP_LOW_M = 8.5
    val HIGH_CLASSES: List<String> = listOf("motorway", "trunk", "primary")
    const val M_PER_LEVEL = 5.0
    const val THICKNESS_M = 2.5

    /**
     * A ramp's `ramp` tile attribute is the share of the full height in these units: the pack's
     * deck ramp-unit scale. A fine unit makes the short ramp pieces climb by small amounts so the
     * incline reads as a smooth slope, not a coarse staircase.
     *
     * [RAMP_UNITS] (hundredths) is the scale packs are authored at now: the pack builder
     * (infra/scripts/flyover_decks.py RAMP_UNITS) and the exported style
     * (apps/web/src/map/style.ts DECK_RAMP_UNITS) both use it, and a pack built now declares it
     * (packs.json "deck_ramp_units"). Packs published before the hundredths scale were on the
     * twentieths scale ([V4_RAMP_UNITS]) and declare nothing; the app must read a pack's declared
     * scale and fall back to [V4_RAMP_UNITS] when it is absent, so every currently-published pack
     * renders at the right height. [rampUnits] resolves the two; the drawn deck layer's divisor
     * ([applyRampUnits]) and the Kotlin [topM] are both taken from the loaded pack's scale, so they
     * can never disagree.
     */
    const val RAMP_UNITS = 100

    /**
     * The deck ramp-unit scale of a pack that declares none: the twentieths scale every pack
     * published before the hundredths scale uses. The default is a pack-correctness requirement, not
     * a style default: a pack without a declared scale ("deck_ramp_units") must be read at this scale.
     */
    const val V4_RAMP_UNITS = 20

    /** A loaded pack's deck ramp-unit scale: its [declared] value, else [V4_RAMP_UNITS] (an older pack). */
    fun rampUnits(declared: Int?): Int = (declared ?: V4_RAMP_UNITS).coerceAtLeast(1)

    /** The decks' height factor by zoom: (zoom, factor), linear between, held past the ends. */
    val ZOOM_SCALE: List<Pair<Double, Double>> = listOf(14.0 to 0.0, 15.0 to 1.2, 17.0 to 1.0)

    /** The lowest zoom a deck (and the route's ribbon) is drawn at. */
    val MIN_ZOOM: Double get() = ZOOM_SCALE.first().first

    /** The ribbon's underside and top above the deck's top, in metres: on the deck, never inside it. */
    const val RIBBON_BASE_M = 0.15
    const val RIBBON_TOP_M = 0.6

    /**
     * A deck's top in metres at true scale: its [roadClass] (OpenMapTiles' class), OSM [level] (1 and
     * up) and the ramp share [ramp] of the full height near a landing, measured in [scale] units (the
     * loaded pack's ramp-unit scale, [rampUnits]). [ramp] is the deck piece's `ramp` tile attribute,
     * or [scale] for a full-height piece (no attribute). [scale] must be the same scale the drawn deck
     * layer divides by ([applyRampUnits]), so the ribbon and the follow car sit on the deck's top.
     */
    fun topM(roadClass: String?, level: Int, ramp: Int = RAMP_UNITS, scale: Int = RAMP_UNITS): Double {
        val base = if (roadClass in HIGH_CLASSES) TOP_HIGH_M else TOP_LOW_M
        val s = scale.coerceAtLeast(1)
        return (base + M_PER_LEVEL * (level.coerceAtLeast(1) - 1)) * ramp.coerceIn(0, s) / s.toDouble()
    }

    /** The decks' height factor at [zoom] ([ZOOM_SCALE]). */
    fun scale(zoom: Double): Double {
        val s = ZOOM_SCALE
        if (zoom <= s.first().first) return s.first().second
        for (i in 1 until s.size) {
            val (z0, k0) = s[i - 1]
            val (z1, k1) = s[i]
            if (zoom <= z1) return k0 + (k1 - k0) * (zoom - z0) / (z1 - z0)
        }
        return s.last().second
    }

    /** Height above the ground (metres, as drawn at [zoom]) of the ribbon's top on a deck whose top is [topM] at true scale. */
    fun ribbonTopAt(topM: Double, zoom: Double): Double = if (topM <= 0) 0.0 else scale(zoom) * topM + RIBBON_TOP_M

    /**
     * How far up the screen (px) a point [metres] above the ground is drawn, from its own ground
     * point at the centre of the view: the camera at [zoom] and [pitchDeg] over latitude [latDeg],
     * [density] px per dp (MapLibre's world is 512 dp a tile at zoom 0). A vertical [metres] is
     * foreshortened by the tilt: sin(pitch) of its length in the ground's scale there.
     */
    fun liftPx(metres: Double, zoom: Double, pitchDeg: Double, latDeg: Double, density: Double): Double {
        if (metres <= 0 || pitchDeg <= 0) return 0.0
        val dpPerM = 512.0 * Math.pow(2.0, zoom) / (EARTH_CIRCUMFERENCE_M * cos(latDeg * PI / 180))
        return metres * dpPerM * density * sin(pitchDeg.coerceAtMost(85.0) * PI / 180)
    }

    /** The follow car's lift (px) on a deck whose top is [topM] at true scale ([liftPx] of [ribbonTopAt]). */
    fun carLiftPx(topM: Double, zoom: Double, pitchDeg: Double, latDeg: Double, density: Double): Double =
        liftPx(ribbonTopAt(topM, zoom), zoom, pitchDeg, latDeg, density)

    private const val EARTH_CIRCUMFERENCE_M = 40075016.686

    // ---- The style's expressions, as the exported style has them ----------------------------

    /** A number as the style export writes it (whole numbers without a decimal point). */
    internal fun num(d: Double): String = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    /**
     * The style's DECK_TOP: a deck's top in metres at true scale from its tile properties, dividing the
     * `ramp` share by [scale] (the loaded pack's ramp-unit scale, [rampUnits]). The exported style is
     * authored at [RAMP_UNITS]; [applyRampUnits] re-writes the deck layer to the loaded pack's scale.
     */
    fun topExpression(scale: Int = RAMP_UNITS): String {
        val s = scale.coerceAtLeast(1)
        val classes = HIGH_CLASSES.joinToString(",") { "\"$it\"" }
        return """["*",["+",["match",["get","class"],[$classes],${num(TOP_HIGH_M)},${num(TOP_LOW_M)}],""" +
            """["*",${num(M_PER_LEVEL)},["-",["coalesce",["get","level"],1],1]]],["/",["coalesce",["get","ramp"],$s],$s]]"""
    }

    // ---- The drawn deck layers at a pack's scale --------------------------------------------

    /** The deck layer's `fill-extrusion-height` at ramp-unit [scale]: the deck's top by zoom. */
    fun deckHeightExpression(scale: Int): String = byZoom(topExpression(scale))

    /** The deck layer's `fill-extrusion-base` at ramp-unit [scale]: the deck's top, a slab's thickness lower. */
    fun deckBaseExpression(scale: Int): String = byZoom(topExpression(scale), THICKNESS_M)

    /** The pillar layer's `fill-extrusion-height` at ramp-unit [scale]: up to the deck's underside (its base). */
    fun pillarHeightExpression(scale: Int): String = byZoom(topExpression(scale), THICKNESS_M)

    /**
     * Re-write the exported style's raised-deck layers ([Buildings.DECK], [Buildings.PILLAR]) to divide
     * the `ramp` share by [scale] (the loaded pack's ramp-unit scale, [rampUnits]) instead of the scale
     * the style was exported at, so a pack on any scale renders its ramps at the right height and the
     * GPU divisor matches the Kotlin [topM] the ribbon and the follow car use. Done once per composed
     * style, never per frame. A style without the layers (an older export) is left as it is. Pillars
     * carry no `ramp` attribute (they stand only under full-height deck, where `coalesce` makes the
     * scale cancel), so this does not change where a pillar reaches, only which scale it reads at.
     */
    fun applyRampUnits(style: JSONObject, scale: Int) {
        val layers = style.optJSONArray("layers") ?: return
        val height = JSONArray(deckHeightExpression(scale))
        val base = JSONArray(deckBaseExpression(scale))
        val pillarHeight = JSONArray(pillarHeightExpression(scale))
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            val paint = layer.optJSONObject("paint") ?: continue
            when (layer.optString("id")) {
                Buildings.DECK -> {
                    paint.put("fill-extrusion-height", JSONArray(height.toString()))
                    paint.put("fill-extrusion-base", JSONArray(base.toString()))
                }
                Buildings.PILLAR -> paint.put("fill-extrusion-height", JSONArray(pillarHeight.toString()))
            }
        }
    }

    /** The style's deckByZoom([metres], [less]): [ZOOM_SCALE]'s factor times [metres] (an expression), minus [less], never below 0. */
    fun byZoom(metres: String, less: Double = 0.0): String {
        val stops = ZOOM_SCALE.joinToString(",") { (z, k) ->
            val stop = when {
                k == 0.0 -> "0"
                else -> {
                    val scaled = if (k == 1.0) metres else """["*",${num(k)},$metres]"""
                    if (less > 0) """["max",0,["-",$scaled,${num(less)}]]""" else scaled
                }
            }
            "${num(z)},$stop"
        }
        return """["interpolate",["linear"],["zoom"],$stops]"""
    }

    /** The ribbon's height by zoom: [ZOOM_SCALE]'s factor times [metres] (an expression) plus [plus] metres. */
    fun ribbonByZoom(metres: String, plus: Double): String {
        val stops = ZOOM_SCALE.joinToString(",") { (z, k) ->
            val stop = when (k) {
                0.0 -> num(plus)
                1.0 -> """["+",$metres,${num(plus)}]"""
                else -> """["+",["*",${num(k)},$metres],${num(plus)}]"""
            }
            "${num(z)},$stop"
        }
        return """["interpolate",["linear"],["zoom"],$stops]"""
    }
}
