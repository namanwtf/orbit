package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeckHeightTest {
    private fun asset(name: String): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/$name"), File("app/src/main/assets/styles/$name"))
        return JSONObject(candidates.first { it.isFile }.readText())
    }

    private fun paint(style: JSONObject, id: String): JSONObject {
        val layers = style.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (l.getString("id") == id) return l.getJSONObject("paint")
        }
        error("no layer $id")
    }

    /** Both as JSON, so the comparison does not depend on spacing. */
    private fun same(expected: String, actual: Any) = assertEquals(JSONArray(expected).toString(), actual.toString())

    @Test
    fun theDeckLayersUseTheseVeryExpressions() {
        for (theme in MapTheme.entries) {
            val style = asset("orbit-${theme.id}.json")
            val deck = paint(style, Buildings.DECK)
            val top = DeckHeight.topExpression()
            same(DeckHeight.byZoom(top), deck.get("fill-extrusion-height"))
            same(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M), deck.get("fill-extrusion-base"))
            // The pillars reach the decks' underside.
            same(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M), paint(style, Buildings.PILLAR).get("fill-extrusion-height"))
        }
    }

    @Test
    fun deckLayersScaleToThePacksRampUnits() {
        // A pack's ramps are drawn at its own scale: an older pack (twentieths, V4_RAMP_UNITS) and a
        // pack authored at the hundredths scale each produce the matching deck and pillar expressions,
        // so the GPU divisor can never disagree with the Kotlin topM the ribbon and car use. Patching
        // at the authored scale (RAMP_UNITS) leaves the exported style unchanged.
        for (theme in MapTheme.entries) {
            for (scale in listOf(DeckHeight.V4_RAMP_UNITS, DeckHeight.RAMP_UNITS)) {
                val style = asset("orbit-${theme.id}.json")
                DeckHeight.applyRampUnits(style, scale)
                val top = DeckHeight.topExpression(scale)
                same(DeckHeight.byZoom(top), paint(style, Buildings.DECK).get("fill-extrusion-height"))
                same(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M), paint(style, Buildings.DECK).get("fill-extrusion-base"))
                same(DeckHeight.byZoom(top, DeckHeight.THICKNESS_M), paint(style, Buildings.PILLAR).get("fill-extrusion-height"))
            }
        }
    }

    @Test
    fun rampUnitsFallsBackToV4WhenAbsent() {
        // A pack that declares no scale is an older one on the twentieths scale; a declared scale is used as is.
        assertEquals(20, DeckHeight.V4_RAMP_UNITS)
        assertEquals(DeckHeight.V4_RAMP_UNITS, DeckHeight.rampUnits(null))
        assertEquals(100, DeckHeight.rampUnits(100))
        assertEquals(20, DeckHeight.rampUnits(20))
        // A nonsense declared value never divides by zero.
        assertEquals(1, DeckHeight.rampUnits(0))
    }

    @Test
    fun topsScaleWithThePacksRampUnits() {
        // The same deck piece reads the same true height whether the pack is on the twentieths or the
        // hundredths scale, as long as the ramp share is read at the pack's own scale.
        // Full height (ramp == scale): the scale cancels.
        assertEquals(16.0, DeckHeight.topM("trunk", 2, ramp = 20, scale = 20), 1e-9)
        assertEquals(16.0, DeckHeight.topM("trunk", 2, ramp = 100, scale = 100), 1e-9)
        // Half height on each scale.
        assertEquals(8.0, DeckHeight.topM("trunk", 2, ramp = 10, scale = 20), 1e-9)
        assertEquals(8.0, DeckHeight.topM("trunk", 2, ramp = 50, scale = 100), 1e-9)
        // The twentieths scale: a one-unit ramp step is a twentieth of the full height.
        assertEquals(11.0 / 20, DeckHeight.topM("motorway", 1, ramp = 1, scale = 20), 1e-9)
    }

    @Test
    fun theRibbonUsesTheDecksStops() {
        // Same zoom stops as the deck, each the deck's top at that zoom plus the ribbon's own lift.
        val h = JSONArray(RouteRibbon.heightExpression())
        val deck = JSONArray(DeckHeight.byZoom("""["get","t"]"""))
        assertEquals(deck.length(), h.length())
        for (i in 3 until h.length() step 2) assertEquals(deck.get(i).toString(), h.get(i).toString())
        same("""["interpolate",["linear"],["zoom"],14,0.6,15,["+",["*",1.2,["get","h"]],0.6],17,["+",["get","h"],0.6]]""", h)
        same("""["interpolate",["linear"],["zoom"],14,0.15,15,["+",["*",1.2,["get","h"]],0.15],17,["+",["get","h"],0.15]]""", RouteRibbon.baseExpression())
    }

    @Test
    fun topsByClassLevelAndRamp() {
        // An elevated road (motorway, trunk, primary): about three storeys; lesser roads a little lower.
        assertEquals(11.0, DeckHeight.topM("trunk", 1), 1e-9)
        assertEquals(11.0, DeckHeight.topM("primary", 1), 1e-9)
        assertEquals(8.5, DeckHeight.topM("secondary", 1), 1e-9)
        assertEquals(8.5, DeckHeight.topM(null, 1), 1e-9)
        // Each level above the first one is 5 m higher: Barapullah (trunk, level 2) stands 16 m.
        assertEquals(16.0, DeckHeight.topM("trunk", 2), 1e-9)
        assertEquals(11.0, DeckHeight.topM("trunk", 0), 1e-9)
        // A ramp's share in hundredths of the full height (finely stepped, so no coarse staircase).
        assertEquals(11.0 * 5 / DeckHeight.RAMP_UNITS, DeckHeight.topM("motorway", 1, 5), 1e-9)
        assertEquals(11.0 / DeckHeight.RAMP_UNITS, DeckHeight.topM("motorway", 1, 1), 1e-9)
    }

    @Test
    fun scaleByZoom() {
        assertEquals(0.0, DeckHeight.scale(13.0), 1e-9)
        assertEquals(0.0, DeckHeight.scale(14.0), 1e-9)
        assertEquals(0.6, DeckHeight.scale(14.5), 1e-9)
        assertEquals(1.2, DeckHeight.scale(15.0), 1e-9)
        assertEquals(1.1, DeckHeight.scale(16.0), 1e-9)
        assertEquals(1.0, DeckHeight.scale(17.0), 1e-9)
        assertEquals(1.0, DeckHeight.scale(19.0), 1e-9)
        assertEquals(0.6, DeckHeight.ribbonTopAt(9.0, 14.0), 1e-9)
        assertEquals(9.0 * 1.1 + 0.6, DeckHeight.ribbonTopAt(9.0, 16.0), 1e-9)
        assertEquals(0.0, DeckHeight.ribbonTopAt(0.0, 16.0), 1e-9)
    }

    @Test
    fun liftOnScreen() {
        // Flat camera: no lift. Straight down a vertical: none either way at pitch 0.
        assertEquals(0.0, DeckHeight.liftPx(10.0, 16.0, 0.0, 28.6, 2.75), 1e-9)
        assertEquals(0.0, DeckHeight.liftPx(0.0, 16.0, 55.0, 28.6, 2.75), 1e-9)
        // 1 m at zoom 16 over Delhi: 512 × 2^16 / (40075016.686 × cos 28.6°) dp, × 2.75 px/dp, × sin 55°.
        val dpPerM = 512.0 * Math.pow(2.0, 16.0) / (40075016.686 * Math.cos(Math.toRadians(28.6)))
        assertEquals(dpPerM * 2.75 * Math.sin(Math.toRadians(55.0)), DeckHeight.liftPx(1.0, 16.0, 55.0, 28.6, 2.75), 1e-9)
        // Twice the zoom level, twice the lift; twice as high, twice the lift.
        val a = DeckHeight.liftPx(5.0, 16.0, 50.0, 52.37, 3.0)
        assertEquals(2 * a, DeckHeight.liftPx(5.0, 17.0, 50.0, 52.37, 3.0), 1e-9)
        assertEquals(2 * a, DeckHeight.liftPx(10.0, 16.0, 50.0, 52.37, 3.0), 1e-9)
        // Barapullah at the drive's zoom and tilt: some 30 px or more on a phone, worth lifting the car by.
        val car = DeckHeight.carLiftPx(DeckHeight.topM("trunk", 2), 16.4, 55.0, 28.58, 2.75)
        assertTrue("$car", car in 30.0..120.0)
    }

    @Test
    fun numbersAsTheExportWritesThem() {
        assertEquals("9", DeckHeight.num(9.0))
        assertEquals("2.5", DeckHeight.num(2.5))
        assertEquals("0", DeckHeight.num(0.0))
    }
}
