package org.orbitmaps.app.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import java.io.File

/** The boxes the map's names keep off while the drive camera follows, and the style that draws them. */
class LabelKeepOutTest {
    private val ring = 150.0

    @Test
    fun theRingBoxIsTheRingWithItsMarginFlatAndItsTiltedFootprintLeaningBack() {
        // Flat: the ring plus its margin each way (here a representative 150 dp ring → a 170 dp square).
        assertEquals(LabelKeepOut.Box(-85.0, -85.0, 170.0, 170.0), LabelKeepOut.ring(0.0, ring))
        // The drive's 45°: as wide, shorter (150 × (cos + 0.1 sin) = 117, + 20, to the next 10 dp).
        assertEquals(LabelKeepOut.Box(-85.0, -70.0, 170.0, 140.0), LabelKeepOut.ring(45.0, ring))
        // Leaning in for a turn (60°): shorter still.
        assertEquals(110.0, LabelKeepOut.ring(60.0, ring).h, 1e-9)
        // Never taller than flat, never under the margin, centred on the car.
        for (p in 0..90) {
            val b = LabelKeepOut.ring(p.toDouble(), ring)
            assertTrue(b.h in 2 * LabelKeepOut.MARGIN_DP..170.0)
            assertEquals(0.0, b.x + b.w / 2, 1e-9)
            assertEquals(0.0, b.y + b.h / 2, 1e-9)
        }
        // A slight tilt from the drive's pitch rewrites nothing (whole steps).
        assertEquals(LabelKeepOut.ring(45.0, ring), LabelKeepOut.ring(46.0, ring))
    }

    @Test
    fun theCarsTravelBetweenTwoFixesIsUpTheScreenHeadingUpAndForeshortenedByTheTilt() {
        // 120 km/h for the glide's 1.25 s at the follow camera's motorway zoom 15, Noida (28.57° N), tilted 45°.
        val t = LabelKeepOut.travel(33.3, 1.25, 80.0, 80.0, 45.0, 15.0, 28.57)
        val dpPerM = 512 * Math.pow(2.0, 15.0) / (40_075_016.686 * Math.cos(Math.toRadians(28.57)))
        assertEquals(0.0, t[0], 1e-9)
        assertEquals(-33.3 * 1.25 * dpPerM * Math.cos(Math.toRadians(45.0)), t[1], 1e-9)
        assertTrue(t[1] in -20.0..-10.0)
        // Behind (the camera still easing up to the fix): down the screen.
        assertTrue(LabelKeepOut.travel(33.3, -1.05, 80.0, 80.0, 45.0, 15.0, 28.57)[1] > 0)
        // North-up driving east: to the right, not foreshortened.
        val east = LabelKeepOut.travel(10.0, 1.0, 90.0, 0.0, 45.0, 16.0, 0.0)
        assertEquals(10.0 * 512 * Math.pow(2.0, 16.0) / 40_075_016.686, east[0], 1e-6)
        assertEquals(0.0, east[1], 1e-6)
        // Standing, or no time: no travel.
        assertEquals(listOf(0.0, 0.0), LabelKeepOut.travel(0.0, 1.25, 0.0, 0.0, 45.0, 15.0, 28.57).toList())
        assertEquals(listOf(0.0, 0.0), LabelKeepOut.travel(20.0, 0.0, 0.0, 0.0, 45.0, 15.0, 28.57).toList())
    }

    @Test
    fun theRingsBoxIsSweptAlongTheTravelInWholeStepsAndNoFurtherThanTheCap() {
        val r = LabelKeepOut.ring(45.0, ring)
        // 14 dp up the screen: 20 dp taller, upwards.
        assertEquals(LabelKeepOut.Box(-85.0, -90.0, 170.0, 160.0), LabelKeepOut.swept(r, 0.0, -14.0))
        // Down and left (behind, north-up): grows that way.
        assertEquals(LabelKeepOut.Box(-95.0, -70.0, 180.0, 170.0), LabelKeepOut.swept(r, -3.0, 21.0))
        // None: unchanged; a wild one: capped.
        assertEquals(r, LabelKeepOut.swept(r, 0.0, 0.0))
        assertEquals(r, LabelKeepOut.swept(r, Double.NaN, 0.0))
        assertEquals(r.h + LabelKeepOut.MAX_TRAVEL_DP, LabelKeepOut.swept(r, 0.0, -5000.0).h, 1e-9)
    }

    @Test
    fun aPanelGetsItsMarginRoundIt() {
        val m = LabelKeepOut.PANEL_MARGIN_DP
        assertEquals(LabelKeepOut.Box(100.0 - m, -300.0 - m, 48.0 + 2 * m, 200.0 + 2 * m), LabelKeepOut.panel(100.0, -300.0, 48.0, 200.0))
    }

    /** The tiles' boxes (dp, relative to the car) as [x, y, right, bottom]. */
    private fun covered(tiles: List<LabelKeepOut.Tile>): List<DoubleArray> = tiles.map { t ->
        val (wide, tall) = LabelKeepOut.IMAGES.single { LabelKeepOut.imageName(it.first, it.second) == t.image }
        val w = wide * LabelKeepOut.UNIT_DP * t.size
        val h = tall * LabelKeepOut.UNIT_DP * t.size
        doubleArrayOf(t.dx - w / 2, t.dy - h / 2, t.dx + w / 2, t.dy + h / 2)
    }

    @Test
    fun tilesCoverTheBoxExactlyWithFewSymbols() {
        val boxes = listOf(
            LabelKeepOut.Box(-85.0, -70.0, 170.0, 140.0), // the ring at 45°
            LabelKeepOut.Box(120.0, -400.0, 56.0, 290.0), // a column of buttons
            LabelKeepOut.Box(-190.0, 180.0, 380.0, 64.0), // the trip pill
            LabelKeepOut.Box(150.0, -500.0, 36.0, 700.0), // the trip rail: longer than 8 to 1
            LabelKeepOut.Box(-30.0, -30.0, 60.0, 60.0), // square
        )
        for (b in boxes) {
            val tiles = LabelKeepOut.tiles(b)
            val c = covered(tiles)
            // Every tile inside the box, and together reaching each of its edges.
            for (r in c) {
                assertTrue(r[0] >= b.x - 1e-6 && r[1] >= b.y - 1e-6 && r[2] <= b.right + 1e-6 && r[3] <= b.bottom + 1e-6)
            }
            assertEquals(b.x, c.minOf { it[0] }, 1e-6)
            assertEquals(b.y, c.minOf { it[1] }, 1e-6)
            assertEquals(b.right, c.maxOf { it[2] }, 1e-6)
            assertEquals(b.bottom, c.maxOf { it[3] }, 1e-6)
            // No gaps along the long side: each tile starts before the previous one ends.
            val wide = b.w >= b.h
            val spans = c.map { if (wide) it[0] to it[2] else it[1] to it[3] }.sortedBy { it.first }
            for (i in 1 until spans.size) assertTrue(spans[i].first <= spans[i - 1].second + 1e-6)
            // One image across the short side, two at most along the long one but past 8 to 1.
            assertTrue(tiles.size <= maxOf(2, Math.ceil(maxOf(b.w, b.h) / minOf(b.w, b.h) / 8).toInt()))
        }
        // The ring at 45° is two squares; the trip pill (about 6 to 1) two 4-to-1 tiles.
        assertEquals(listOf("orbit-keep-out-1x1", "orbit-keep-out-1x1"), LabelKeepOut.tiles(boxes[0]).map { it.image })
        assertEquals(listOf("orbit-keep-out-4x1", "orbit-keep-out-4x1"), LabelKeepOut.tiles(boxes[2]).map { it.image })
        assertEquals("orbit-keep-out-1x4", LabelKeepOut.tiles(boxes[1]).first().image)
        assertEquals(1, LabelKeepOut.tiles(boxes[4]).size)
        // Nothing for a box under 1 dp.
        assertTrue(LabelKeepOut.tiles(LabelKeepOut.Box(0.0, 0.0, 0.5, 40.0)).isEmpty())
    }

    @Test
    fun featuresSitOnTheCarWithTheirScreenOffsetInTheImagesUnits() {
        assertTrue(LabelKeepOut.features(null).isEmpty())
        val car = LngLat(77.3456789, 28.5678912)
        val box = LabelKeepOut.Box(-30.0, -100.0, 60.0, 60.0)
        val f = LabelKeepOut.features(LabelKeepOut.At(car, listOf(box)))
        assertEquals(1, f.size)
        // Each symbol says which box it covers: the car's ring is box 0.
        val two = LabelKeepOut.features(LabelKeepOut.At(car, listOf(box, LabelKeepOut.Box(0.0, 0.0, 300.0, 40.0))))
        assertEquals(listOf(0, 1, 1), two.map { JSONObject(it).getJSONObject("properties").getInt(LabelKeepOut.BOX_PROP) })
        val json = JSONObject(f.single())
        val coords = json.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(car.lon, coords.getDouble(0), 1e-6)
        assertEquals(car.lat, coords.getDouble(1), 1e-6)
        val props = json.getJSONObject("properties")
        assertEquals(LabelKeepOut.KIND, props.getString(OrbitStyle.PUCK_KIND))
        assertEquals("orbit-keep-out-1x1", props.getString(LabelKeepOut.IMAGE_PROP))
        val size = props.getDouble(LabelKeepOut.SIZE_PROP)
        assertEquals(60.0 / LabelKeepOut.UNIT_DP, size, 1e-3)
        // icon-offset times icon-size is the box centre's distance from the car, in dp.
        val o = props.getJSONArray(LabelKeepOut.OFFSET_PROP)
        assertEquals(0.0, o.getDouble(0) * size, 0.05)
        assertEquals(-70.0, o.getDouble(1) * size, 0.05)
        // Never a bearing: the arrow and car layers' filters leave it alone.
        assertFalse(props.has("bearing"))
    }

    private fun style(): JSONObject {
        val candidates = listOf(File("src/main/assets/styles/orbit-night.json"), File("app/src/main/assets/styles/orbit-night.json"))
        return JSONObject(OrbitStyle.build(JSONObject(candidates.first { it.isFile }.readText()), MapTheme.NIGHT, null, OrbitStyle.BUNDLED_GLYPHS))
    }

    @Test
    fun theKeepOutLayerIsPlacedBeforeEveryNameAndTakesPartInCollisions() {
        val layers = style().getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val ids = layers.map { it.getString("id") }
        val at = ids.indexOf(LabelKeepOut.LAYER)
        assertTrue(at >= 0)
        // MapLibre places symbols from the top layer down: above every symbol layer of the map style,
        // right under the puck's arrow and car (which stay the last layers: flat car then chase car).
        val symbols = layers.filter { it.optString("type") == "symbol" }.map { it.getString("id") }
        for (id in symbols) if (!id.startsWith("orbit-")) assertTrue(id, ids.indexOf(id) < at)
        assertEquals(
            listOf(LabelKeepOut.LAYER, OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER),
            ids.takeLast(4),
        )
        val keep = layers[at]
        assertEquals(OrbitStyle.PUCK, keep.getString("source"))
        assertEquals("""["==",["get","kind"],"keep-out"]""", keep.getJSONArray("filter").toString())
        val layout = keep.getJSONObject("layout")
        assertTrue(layout.getBoolean("icon-allow-overlap"))
        assertFalse(layout.getBoolean("icon-ignore-placement"))
        assertEquals(0, layout.getInt("icon-padding"))
        assertEquals("viewport", layout.getString("icon-rotation-alignment"))
        assertEquals("viewport", layout.getString("icon-pitch-alignment"))
        assertEquals("""["get","img"]""", layout.getJSONArray("icon-image").toString())
        assertEquals("""["get","s"]""", layout.getJSONArray("icon-size").toString())
        assertEquals("""["get","o"]""", layout.getJSONArray("icon-offset").toString())
        // Nothing to paint: transparent images, and no opacity of 0 (a layer that draws nothing is not placed).
        assertFalse(keep.optJSONObject("paint")?.has("icon-opacity") == true)
    }

    @Test
    fun theMapPuckIsAlwaysDrawnAndNamesKeepOffIt() {
        val layers = style().getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        for (id in listOf(OrbitStyle.PUCK, OrbitStyle.PUCK_CAR_LAYER, OrbitStyle.PUCK_CAR_CHASE_LAYER)) {
            val layout = layers.single { it.getString("id") == id }.getJSONObject("layout")
            assertTrue(id, layout.getBoolean("icon-allow-overlap"))
            assertFalse(id, layout.getBoolean("icon-ignore-placement"))
        }
        // The arrow/dot layer never draws a keep-out box as a dot.
        val arrow = layers.single { it.getString("id") == OrbitStyle.PUCK }.getJSONArray("filter").toString()
        assertTrue(arrow.contains(LabelKeepOut.KIND))
    }

    @Test
    fun everyImageATileNamesIsOneTheStyleIsGiven() {
        val names = LabelKeepOut.IMAGES.map { LabelKeepOut.imageName(it.first, it.second) }.toSet()
        assertEquals(LabelKeepOut.ASPECTS.size * 2 - 1, names.size)
        for (w in 1..60) for (h in 1..60) {
            for (t in LabelKeepOut.tiles(LabelKeepOut.Box(0.0, 0.0, w * 7.0, h * 7.0))) assertTrue(t.image, t.image in names)
        }
        // The feature collection the puck source gets parses, marker first.
        val marker = MapController.pointFeature(LngLat(4.9, 52.0), 10.0)
        val all = JSONObject(MapController.collection(listOf(marker) + LabelKeepOut.features(LabelKeepOut.At(LngLat(4.9, 52.0), listOf(LabelKeepOut.ring(45.0, ring))))))
        val features: JSONArray = all.getJSONArray("features")
        assertEquals(3, features.length())
        assertFalse(features.getJSONObject(0).getJSONObject("properties").has(OrbitStyle.PUCK_KIND))
    }
}
