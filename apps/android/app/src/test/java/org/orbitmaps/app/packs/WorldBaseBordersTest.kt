package org.orbitmaps.app.packs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import kotlin.math.roundToLong

/** The bundled region borders: decoding and point-in-region lookups on a small fixture. */
class WorldBaseBordersTest {
    /** Encodes [lon, lat] points as world_base.py does (Google polyline, lat first). */
    private fun encode(points: List<Pair<Double, Double>>, precision: Int = 4): String {
        var factor = 1.0
        repeat(precision) { factor *= 10 }
        val sb = StringBuilder()
        var plat = 0L
        var plon = 0L
        for ((lon, lat) in points) {
            val ilat = (lat * factor).roundToLong()
            val ilon = (lon * factor).roundToLong()
            for (d in longArrayOf(ilat - plat, ilon - plon)) {
                var v = if (d < 0) (d shl 1).inv() else d shl 1
                while (v >= 0x20) {
                    sb.append(((0x20 or (v and 0x1F).toInt()) + 63).toChar())
                    v = v shr 5
                }
                sb.append((v + 63).toInt().toChar())
            }
            plat = ilat
            plon = ilon
        }
        return sb.toString()
    }

    private fun box(w: Double, s: Double, e: Double, n: Double) = encode(listOf(w to s, w to n, e to n, e to s, w to s))

    private fun region(id: String, bbox: String, rings: List<String>, extra: String = "") =
        """{"id":"$id","name":"${id.replaceFirstChar(Char::uppercase)}"$extra,"bbox":$bbox,"rings":[${rings.joinToString(",") { "\"$it\"" }}]}"""

    // India with a hole (an enclave that is another region), Delhi inside it,
    // the Netherlands, a Pacific region across the antimeridian, a box-only region.
    private val fixture = """{"v":1,"source":"natural-earth","precision":4,"tolerance":0.01,"future":[1],"regions":[""" +
        listOf(
            region("india", "[68.0,6.0,97.0,36.0]", listOf(box(68.0, 6.0, 97.0, 36.0), box(80.0, 20.0, 81.0, 21.0)),
                ""","country":"IN","level":0"""),
            region("delhi", "[76.8,28.4,77.35,28.9]", listOf(box(76.8, 28.4, 77.35, 28.9)),
                ""","country":"IN","parent":"india","path":["India"],"level":1"""),
            region("enclave", "[80.0,20.0,81.0,21.0]", listOf(box(80.0, 20.0, 81.0, 21.0)), ""","country":"BD""""),
            region("netherlands", "[3.3,50.7,7.2,53.6]", listOf(box(3.3, 50.7, 7.2, 53.6)),
                ""","country":"NL","continent":"europe""""),
            region("pacific", "[170.0,-20.0,190.0,-10.0]", listOf(box(170.0, -20.0, 190.0, -10.0))),
            region("china-guangdong", "[109.43,20.1,117.69,25.54]", listOf(box(109.43, 20.1, 117.69, 25.54)),
                ""","country":"CN","parent":"china","approx":true"""),
            """{"id":"broken","name":"No box","rings":["??"]}""",
        ).joinToString(",") + "]}"

    private val borders = WorldBorders.parse(fixture.reader())

    @Test
    fun `parses regions and skips broken ones`() {
        assertEquals("natural-earth", borders.source)
        assertEquals(listOf("india", "delhi", "enclave", "netherlands", "pacific", "china-guangdong"), borders.regions.map { it.id })
        val delhi = borders.region("delhi")!!
        assertEquals("IN", delhi.country)
        assertEquals("india", delhi.parent)
        assertEquals(listOf("India"), delhi.path)
        assertEquals(1, delhi.level)
        assertFalse(delhi.approx)
        assertArrayEquals(doubleArrayOf(76.8, 28.4, 77.35, 28.9), delhi.bbox, 1e-9)
        assertTrue(borders.region("china-guangdong")!!.approx)
        assertEquals("europe", borders.region("netherlands")!!.continent)
        assertNull(borders.region("broken"))
    }

    @Test
    fun `which region am I in`() {
        assertEquals(listOf("delhi", "india"), borders.at(LngLat(77.2, 28.6)).map { it.id })
        assertEquals("delhi", borders.regionAt(LngLat(77.2, 28.6))!!.id)
        assertEquals("netherlands", borders.regionAt(LngLat(4.9, 52.37))!!.id)
        // The hole in India is the enclave, not India.
        assertEquals(listOf("enclave"), borders.at(LngLat(80.5, 20.5)).map { it.id })
        assertNull(borders.regionAt(LngLat(0.0, 0.0)))
        assertEquals("china-guangdong", borders.regionAt(LngLat(114.06, 22.54))!!.id)
    }

    @Test
    fun `a point just off a simplified shore still finds its region`() {
        // ~1.4 km west of the Dutch outline: in the Netherlands (the outline is simplified).
        assertEquals("netherlands", borders.regionAt(LngLat(3.28, 52.0))!!.id)
        assertTrue(borders.at(LngLat(3.28, 52.0)).isEmpty())
        // ~27 km out at sea: in no region.
        assertNull(borders.regionAt(LngLat(2.9, 52.0)))
        assertEquals(27_400.0, borders.region("netherlands")!!.distanceM(LngLat(2.9, 52.0)), 500.0)
        assertEquals(0.0, borders.region("netherlands")!!.distanceM(LngLat(4.9, 52.37)), 0.0)
    }

    @Test
    fun `a region across the antimeridian`() {
        assertEquals("pacific", borders.regionAt(LngLat(178.0, -15.0))!!.id)
        assertEquals("pacific", borders.regionAt(LngLat(-175.0, -15.0))!!.id)
        assertNull(borders.regionAt(LngLat(-160.0, -15.0)))
    }

    @Test
    fun `the borders as the download helpers' region borders`() {
        val rb = WorldRegionBorders(borders)
        assertEquals(true, rb.contains("delhi", LngLat(77.2, 28.6)))
        // The hole in India's outline: not India.
        assertEquals(false, rb.contains("india", LngLat(80.5, 20.5)))
        assertEquals(true, rb.contains("pacific", LngLat(-175.0, -15.0)))
        // Known only by its box, or not at all: the box in packs.json decides.
        assertNull(rb.contains("china-guangdong", LngLat(114.06, 22.54)))
        assertNull(rb.contains("germany", LngLat(10.0, 51.0)))

        fun pack(id: String, bbox: List<Double>) = RegionPack(
            id = id, name = id, bbox = bbox, center = listOf((bbox[0] + bbox[2]) / 2, (bbox[1] + bbox[3]) / 2),
            version = "1", files = mapOf(PackKind.MAP to PackFile("$id.pmtiles", 1_000, "a".repeat(64))),
        )
        val locator = RegionLocator(listOf(pack("india", listOf(68.0, 6.0, 97.0, 36.0)), pack("enclave", listOf(80.0, 20.0, 81.0, 21.0))), rb)
        assertEquals(listOf("enclave"), locator.at(LngLat(80.5, 20.5)).map { it.id })
        assertEquals(listOf("india"), locator.at(LngLat(78.0, 20.5)).map { it.id })
    }

    @Test
    fun `box distance wraps at the antimeridian`() {
        val pacific = borders.region("pacific")!!
        // West of the antimeridian, inside the box that runs to 190 E.
        assertEquals(0.0, pacific.boxDistanceM(LngLat(-171.0, -15.0)), 0.0)
        // 2 degrees east of its edge (190 E = 170 W): about 215 km, not 338 degrees.
        assertEquals(2 * 111_320.0 * kotlin.math.cos(Math.toRadians(-15.0)), pacific.boxDistanceM(LngLat(-168.0, -15.0)), 1.0)
        // From the other side: 2 degrees west of 170 E.
        assertEquals(2 * 111_320.0 * kotlin.math.cos(Math.toRadians(-15.0)), pacific.boxDistanceM(LngLat(168.0, -15.0)), 1.0)
        // A box ending at 180 seen from just west of the antimeridian's far side.
        val json = """{"v":1,"source":"x","regions":[""" +
            region("chukotka", "[172.0,62.0,180.0,72.0]", listOf(box(172.0, 62.0, 180.0, 72.0))) + "]}"
        val east = WorldBorders.parse(json.reader()).region("chukotka")!!
        assertEquals(0.5 * 111_320.0 * kotlin.math.cos(Math.toRadians(65.0)), east.boxDistanceM(LngLat(-179.5, 65.0)), 1.0)
        // "Near you" finds a region just across the antimeridian (its box is the first filter).
        assertEquals(listOf("pacific"), borders.near(LngLat(-169.5, -15.0)).map { it.id })
    }

    @Test
    fun `a border near the point's antipode is far away`() {
        // A segment from -175.1 to -175.0 seen from 4.9 E straddles the antipode (-175.1).
        val json = """{"v":1,"source":"x","regions":[""" +
            region("aleutian", "[-175.2,51.9,-174.9,52.1]", listOf(encode(listOf(-175.12 to 52.03, -175.06 to 52.04, -175.0 to 51.95, -175.12 to 52.03)))) +
            "]}"
        val far = WorldBorders.parse(json.reader())
        assertTrue(far.near(LngLat(4.9, 52.37), radiusM = 150_000.0).isEmpty())
        assertTrue(far.region("aleutian")!!.distanceM(LngLat(4.9, 52.37)) > 5_000_000)
    }

    @Test
    fun `near you`() {
        // In Delhi: Delhi and India first, then nothing else within 150 km.
        assertEquals(listOf("delhi", "india"), borders.near(LngLat(77.2, 28.6)).map { it.id })
        // At sea off the Dutch coast: the Netherlands, about 30 km away.
        assertEquals(listOf("netherlands"), borders.near(LngLat(2.9, 52.0)).map { it.id })
        assertTrue(borders.near(LngLat(-40.0, 0.0)).isEmpty())
        assertEquals(1, borders.near(LngLat(77.2, 28.6), limit = 1).size)
    }

    @Test
    fun `decodes Google's reference polyline`() {
        val pts = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertArrayEquals(doubleArrayOf(-120.2, 38.5, -120.95, 40.7, -126.453, 43.252), pts, 1e-9)
    }

    @Test
    fun `round trip at precision 4`() {
        val pts = listOf(4.9147 to 52.3519, -122.4194 to 37.7749, 179.9999 to -85.0, 0.0 to 0.0)
        val back = Polyline.decode(encode(pts))
        assertArrayEquals(pts.flatMap { listOf(it.first, it.second) }.toDoubleArray(), back, 1e-9)
    }

    @Test
    fun `an unknown version is refused`() {
        try {
            WorldBorders.parse("""{"v":2,"regions":[]}""".reader())
            fail("expected an error")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("version"))
        }
    }
}
