package org.orbitmaps.app.e2e

import android.graphics.RectF
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.light.Position
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.projectOnLine
import org.orbitmaps.app.map.Buildings
import org.orbitmaps.app.map.OrbitStyle
import org.orbitmaps.app.map.RouteExtras
import org.orbitmaps.app.map.RouteRibbon

/**
 * The map side of the 3D scenario (ScenarioE2ETest.map3dDecksAndCity): where it looks and
 * drives in the Amsterdam test region, what the map draws of the decks and the ribbon now,
 * and the paint the 3D layers and the tunnel route had before this change, set back on the
 * live map for the "before" pictures ([oldPaint]). A style load (the theme switch) puts this
 * build's paint back.
 */
object Decks3d {
    /** The tilted city: the Dam and the canal houses around it. */
    val CITY = LngLat(4.8936, 52.3727)
    const val CITY_ZOOM = 16.6
    const val CITY_BEARING = 30.0

    /** Piet Heinkade's bridge east of Centraal (primary, about 285 m over the water), seen from the south. */
    val DECK = LngLat(4.9106, 52.37695)
    const val DECK_ZOOM = 17.0
    const val DECK_BEARING = 350.0

    /**
     * The flyover drive: from De Ruijterkade east, first at ground under Piet Heinkade's bridge
     * (round the roundabout below it), then up onto the bridge and over it; the destination far
     * enough on that no arrival card covers the map on the deck.
     */
    val FLYOVER_FROM = LngLat(4.9070, 52.37772)
    const val FLYOVER_LINK = "geo:52.3745,4.9360?q=52.3745,4.9360(Oostelijke Handelskade)"
    const val FLYOVER_NAME = "Oostelijke Handelskade"

    /** Where that route passes at ground under the bridge it rides later (from OpenStreetMap and the deck pipeline). */
    val UNDER_STREET = LngLat(4.90995, 52.37759)

    /** The underpass drive: north through the IJ-tunnel, which passes under Piet Heinkade's bridge. */
    val UNDER_FROM = LngLat(4.90955, 52.37055)
    const val UNDER_LINK = "geo:52.3895,4.9195?q=52.3895,4.9195(Johan van Hasseltweg)"
    const val UNDER_NAME = "Johan van Hasseltweg"

    /** Where the IJ-tunnel passes under the bridge's full-height deck. */
    val UNDER_TUNNEL = LngLat(4.91169, 52.37747)

    /** The car is held this far before a deck it passes under, so the deck is ahead in the picture. */
    const val BEFORE_DECK_M = 45.0

    /** Speed of the fed fixes (m/s). */
    const val DRIVE_MPS = 12.0

    /** A bridge run of the route this long or longer is the flyover to stop on. */
    const val MIN_BRIDGE_M = 100.0

    /**
     * Metres along [line] ([cum]) nearest [p] among the first [before] metres (a route that later
     * rides the bridge it first passes under is over the same spot twice), and how far [p] is from it.
     */
    fun along(line: List<LngLat>, cum: DoubleArray, p: LngLat, before: Double = Double.POSITIVE_INFINITY): Pair<Double, Double> {
        val n = cum.indexOfFirst { it > before }.let { if (it < 0) line.size else maxOf(2, it + 1) }
        return projectOnLine(line.subList(0, n), cum.copyOf(n), p).let { (off, at) -> at to off }
    }

    /** The style's layers made from [template] (a source's instance carries a prefix). */
    private fun layers(map: MapLibreMap, template: String): List<Layer> =
        map.style?.layers?.filter { it.id.substringAfterLast('/') == template }.orEmpty()

    /** Features of [template]'s shown layers drawn on screen now. */
    fun rendered(map: MapLibreMap, width: Int, height: Int, template: String): Int {
        val ids = layers(map, template).filter { it.visibility.value != Property.NONE }.map { it.id }.toTypedArray()
        if (ids.isEmpty()) return 0
        return map.queryRenderedFeatures(RectF(0f, 0f, width.toFloat(), height.toFloat()), *ids).size
    }

    /** The route's tunnel line has no dashes (it was a hatch of dashes that read as a zebra crossing). */
    fun tunnelContinuous(map: MapLibreMap): Boolean? {
        val l = layers(map, OrbitStyle.ROUTE_TUNNEL).filterIsInstance<LineLayer>()
        if (l.isEmpty()) return null
        return l.all { it.lineDasharray.value == null && it.lineDasharray.expression == null }
    }

    // The paint before this change (the exported styles and the route layers as they were).
    private const val OLD_HEIGHT_M = """["*",5.5,["coalesce",["get","level"],1],["/",["coalesce",["get","ramp"],10],10]]"""
    private const val OLD_DECK_HEIGHT = """["interpolate",["linear"],["zoom"],15,0,16,$OLD_HEIGHT_M]"""
    private const val OLD_DECK_BASE = """["interpolate",["linear"],["zoom"],15,0,16,["max",0,["-",$OLD_HEIGHT_M,1.5]]]"""
    private const val OLD_BUILDING_HEIGHT =
        """["interpolate",["linear"],["zoom"],15,0,16,["case",["==",["get","render_height"],5],10,["coalesce",["get","render_height"],10]]]"""

    private fun oldDeckColour(night: Boolean): String =
        if (night) """["match",["get","class"],["motorway","trunk"],"#4b5d86","#3e4b66"]""" else """["match",["get","class"],["motorway","trunk"],"#e6b558","#ead693"]"""

    private fun json(e: String): Expression = Expression.Converter.convert(e)

    /**
     * The 3D layers and the tunnel route painted as before this change, on the map as it is:
     * buildings 10 m where the tiles give no height, one flat colour, 0.9 opaque; decks 5.5 m per
     * level in the bridge casing's colour, 1.5 m thick, rising from zoom 15 to 16; no pillars,
     * deck shadow or ribbon (and the flat bridge route at full strength); the tunnel route dashed;
     * the old light. Returns the layers changed.
     */
    fun oldPaint(map: MapLibreMap, night: Boolean): Int {
        val style = map.style ?: return 0
        var n = 0
        for (l in layers(map, Buildings.EXTRUDED).filterIsInstance<FillExtrusionLayer>()) {
            l.setProperties(
                PropertyFactory.fillExtrusionColor(if (night) "#1b2333" else "#eef0f3"),
                PropertyFactory.fillExtrusionHeight(json(OLD_BUILDING_HEIGHT)),
                PropertyFactory.fillExtrusionOpacity(0.9f),
            )
            n++
        }
        for (l in layers(map, Buildings.DECK).filterIsInstance<FillExtrusionLayer>()) {
            l.setProperties(
                PropertyFactory.fillExtrusionColor(json(oldDeckColour(night))),
                PropertyFactory.fillExtrusionHeight(json(OLD_DECK_HEIGHT)),
                PropertyFactory.fillExtrusionBase(json(OLD_DECK_BASE)),
                PropertyFactory.fillExtrusionOpacity(1f),
            )
            l.minZoom = 15f
            n++
        }
        for (id in listOf(Buildings.DECK_SHADOW, Buildings.PILLAR, RouteRibbon.LAYER)) {
            for (l in layers(map, id)) {
                l.setProperties(PropertyFactory.visibility(Property.NONE))
                n++
            }
        }
        for ((id, base, icon) in RouteRibbon.dimmed(night)) {
            for (l in layers(map, id)) {
                when {
                    icon && l is SymbolLayer -> l.setProperties(PropertyFactory.iconOpacity(base.toFloat()))
                    l is LineLayer -> l.setProperties(PropertyFactory.lineOpacity(base.toFloat()))
                }
                n++
            }
        }
        val dash = PropertyFactory.lineDasharray(arrayOf(1.6f, 1.1f))
        for ((id, opacity) in listOf(OrbitStyle.ROUTE_TUNNEL to if (night) 0.85f else 0.9f, RouteExtras.TRAVELLED_TUNNEL to 0.85f, RouteExtras.SPEED_BAND_TUNNEL to 0.85f)) {
            for (l in layers(map, id).filterIsInstance<LineLayer>()) {
                l.setProperties(dash, PropertyFactory.lineOpacity(opacity))
                n++
            }
        }
        style.light?.let {
            it.intensity = if (night) 0.3f else 0.15f
            it.position = Position(1.15f, 210f, 30f)
        }
        map.triggerRepaint()
        return n
    }
}
