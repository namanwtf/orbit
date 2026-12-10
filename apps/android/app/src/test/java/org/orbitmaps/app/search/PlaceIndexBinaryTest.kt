package org.orbitmaps.app.search

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.search.PackIndex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.Random
import java.util.zip.GZIPOutputStream

/**
 * A pack's binary search index ("<region>-search.bin", packages/search-core/FORMAT.md) answers exactly as
 * its search file: hits, details, the density grid, category entries and the locator; one that does not
 * belong to the file next to it, or cannot be read, is passed over for the file.
 */
class PlaceIndexBinaryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val gurgaon = LngLat(77.06, 28.44)

    /** A v3 file with what a real one holds: tags, localities, details, addresses with and without them, scripts. */
    private fun pack(seed: Long, rows: Int = 1500): String {
        val rnd = Random(seed)
        val words = listOf(
            "Sector", "Market", "Gurgaon", "Huda", "City", "Centre", "Galleria", "Cyber", "Hub", "DLF", "Phase",
            "Saket", "Café", "Straße", "Ambience", "Mall", "Metro", "Station", "Spice", "Garden", "Hospital", "Max",
            "Fortis", "Old", "Delhi", "Road", "Marg", "Chowk", "Bazaar", "Sadar", "Krishna", "Mandir", "Masjid",
        )
        val scripts = listOf("गुड़गांव" to "Gurgaon", "साकेत" to "Saket", "बाज़ार" to "Bazaar", "मंदिर" to "Mandir")
        val kinds = listOf("city", "area", "metro", "station", "food", "amenity", "shop", "hospital", "worship", "road", "address", "address")
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val items = (0 until rows).map { i ->
            val kind = kinds[rnd.nextInt(kinds.size)]
            val lon = 77.0 + rnd.nextInt(20000) / 100000.0
            val lat = 28.4 + rnd.nextInt(20000) / 100000.0
            val rank = rnd.nextInt(100)
            val parts = mutableListOf<String>()
            var latin: String? = null
            val name = if (kind == "address") {
                "H-${rnd.nextInt(400)}, Sector ${rnd.nextInt(60)}, Gurgaon"
            } else if (rnd.nextInt(8) == 0) {
                val (script, l) = scripts[rnd.nextInt(scripts.size)]
                latin = l
                script + " " + words[rnd.nextInt(words.size)]
            } else {
                (1..1 + rnd.nextInt(3)).joinToString(" ") { words[rnd.nextInt(words.size)] }
            }
            parts += q(name); parts += q(kind); parts += "$lon"; parts += "$lat"; parts += "$rank"
            if (latin != null) parts += q(latin)
            if (rnd.nextInt(3) == 0) {
                val d = mutableListOf<String>()
                if (rnd.nextBoolean()) d += "\"p\":\"+91 124 ${1000 + rnd.nextInt(9000)}\""
                if (rnd.nextBoolean()) d += "\"h\":\"Mo-Su 10:00-22:00\""
                if (rnd.nextInt(3) == 0) d += "\"c\":\"north_indian;chinese\""
                if (rnd.nextInt(3) == 0) d += "\"l\":${rnd.nextInt(2)}"
                if (rnd.nextInt(4) == 0) d += "\"a\":\"Shop ${rnd.nextInt(50)}, Sector ${rnd.nextInt(60)}\""
                parts += "{" + d.joinToString(",") + "}"
            }
            // The same place twice now and then: the details of the last that has any are kept.
            "[" + parts.joinToString(",") + "]" + if (i % 97 == 0) ",[" + parts.take(5).joinToString(",") + ",{\"p\":\"+91 0\"}]" else ""
        }
        val tagged = (0 until rows step 7).joinToString(",")
        val fuel = (3 until rows step 31).joinToString(",")
        return """{"v":3,"region":"test","tags":{"amenity=restaurant":[$tagged],"amenity=fuel":[$fuel],"shop=bakery":[5,9]},""" +
            """"loc":["Gurgaon 122001","Sector 29, Gurgaon"],"items":[""" + items.joinToString(",") + "]}"
    }

    private fun binaryOf(json: String, sourceBytes: Long = json.toByteArray().size.toLong()): ByteArray =
        ByteArrayOutputStream().also { PackIndex.write(StringReader(json), it, sourceBytes = { sourceBytes }) }.toByteArray()

    /** "test-search.json" (or its gzip copy) and "test-search.bin" in a folder, as a region keeps them. */
    private fun region(json: String, gzip: Boolean = false, bin: ByteArray? = binaryOf(json)): File {
        val dir = tmp.newFolder()
        val file = File(dir, if (gzip) "test-search.json.gz" else "test-search.json")
        if (gzip) GZIPOutputStream(file.outputStream()).use { it.write(json.toByteArray()) } else file.writeBytes(json.toByteArray())
        if (bin != null) File(dir, "test" + PackIndex.SUFFIX).writeBytes(bin)
        return file
    }

    private val queries = listOf(
        "sector 29", "sectr 29", "gurgaon", "gurgoan", "gudgaon", "गुड़गांव", "saket", "साकेत", "cafe", "strasse", "str",
        "spice garden", "spice gardn", "h-34 sector 29", "34 sector 29 gurgaon", "max hosp", "metro station", "huda city centre",
        "dlf ph", "old delhi rd", "sadar bazar", "mandir", "krishna", "ambience mall", "cyber hub", "ma", "zz", "phase 3",
    )

    private fun assertSame(json: PlaceIndex, bin: PlaceIndex) {
        assertTrue(bin.binary)
        assertFalse(json.binary)
        assertEquals(json.size, bin.size)
        assertEquals(json.places, bin.places)
        assertEquals(json.hasAddresses, bin.hasAddresses)
        assertEquals(json.carriesDetails, bin.carriesDetails)
        for (q in queries) for (near in listOf(gurgaon, null)) {
            assertEquals(q, json.search(q, near, 10), bin.search(q, near, 10))
        }
        val rnd = Random(3)
        repeat(200) {
            val p = LngLat(77.0 + rnd.nextDouble() * 0.2, 28.4 + rnd.nextDouble() * 0.2)
            assertEquals(json.density.around(p), bin.density.around(p))
            assertEquals(json.placesAround(p, 800.0, setOf("food", "metro", "amenity"), 6), bin.placesAround(p, 800.0, setOf("food", "metro", "amenity"), 6))
        }
        assertEquals(json.density.cells, bin.density.cells)
        val a = json.categories
        val b = bin.categories
        assertArrayEquals(a.names, b.names)
        assertArrayEquals(a.kinds, b.kinds)
        assertArrayEquals(a.lons, b.lons, 0.0)
        assertArrayEquals(a.lats, b.lats, 0.0)
        assertArrayEquals(a.masks, b.masks)
        assertArrayEquals(a.extras, b.extras)
        assertEquals(a.tagged, b.tagged)
        assertEquals(a.listed, b.listed)
        assertEquals(a.answers, b.answers)
        for (i in a.names.indices) {
            assertEquals(json.detailsOf(a.names[i], a.kinds[i], a.lons[i], a.lats[i]), bin.detailsOf(a.names[i], a.kinds[i], a.lons[i], a.lats[i]))
            assertEquals(json.placeAt(a.names[i], a.kinds[i], a.lons[i], a.lats[i]), bin.placeAt(a.names[i], a.kinds[i], a.lons[i], a.lats[i]))
        }
    }

    @Test
    fun theBinaryIndexAnswersAsTheFile() {
        for (seed in 1L..3L) {
            val json = pack(seed)
            val bin = PlaceIndex.read(region(json))
            assertSame(PlaceIndex.parse(json), bin)
        }
    }

    @Test
    fun aGzipCopyOfTheFileStillFindsItsBinaryIndex() {
        val json = pack(7)
        assertSame(PlaceIndex.parse(json), PlaceIndex.read(region(json, gzip = true)))
    }

    @Test
    fun theSmallV3FileAnswersAsBefore() {
        val json = """{"v":3,"tags":{"amenity=restaurant":[1]},"loc":["Gurgaon 122001"],"items":[["Gurgaon","city",77.03,28.46,100],""" +
            """["Spice Garden","food",77.062,28.442,30,{"p":"+91 124 400 0000","l":0}],["H-34, Sector 29, Gurgaon","address",77.0601,28.4401,10]]}"""
        val bin = PlaceIndex.read(region(json))
        assertSame(PlaceIndex.parse(json), bin)
        assertEquals("+91 124 400 0000", bin.search("spice garden", gurgaon, 3).first().details?.phone)
    }

    @Test
    fun aBinaryIndexOfAnotherFileIsPassedOver() {
        val json = pack(4)
        // Written from a file of another size: a pack that updated its search file but not (yet) the binary one.
        val idx = PlaceIndex.read(region(json, bin = binaryOf(pack(5))))
        assertFalse(idx.binary)
        assertEquals(PlaceIndex.parse(json).search("sector 29", gurgaon, 8), idx.search("sector 29", gurgaon, 8))
    }

    @Test
    fun anUnreadableBinaryIndexIsPassedOver() {
        val json = pack(6)
        val good = binaryOf(json)
        for (bad in listOf(good.copyOf(good.size / 2), ByteArray(good.size), good.copyOf().also { it[8] = 9 })) {
            val idx = PlaceIndex.read(region(json, bin = bad))
            assertFalse(idx.binary)
            assertEquals(PlaceIndex.parse(json).search("gurgaon", gurgaon, 8), idx.search("gurgaon", gurgaon, 8))
        }
    }

    @Test(timeout = 120_000)
    fun aBinaryIndexDamagedInsideNeverBreaksSearch() {
        val json = pack(8)
        val good = binaryOf(json)
        val rnd = Random(1)
        repeat(20) {
            // The header still checks out; the data after it does not.
            val bad = good.copyOf().also { b -> repeat(200) { b[64 + rnd.nextInt(b.size - 64)] = rnd.nextInt(256).toByte() } }
            val idx = PlaceIndex.read(region(json, bin = bad))
            for (q in queries) idx.search(q, gurgaon, 8)
            idx.density.around(gurgaon)
            idx.placesAround(gurgaon, 500.0, setOf("food"), 3)
        }
    }

    @Test
    fun withoutABinaryIndexTheFileIsRead() {
        val json = pack(9)
        val file = region(json, bin = null)
        assertNull(PlaceIndex.binaryFor(file))
        assertFalse(PlaceIndex.read(file).binary)
    }

    @Test
    fun theBinaryIndexIsTheRegionsOwn() {
        val dir = tmp.newFolder()
        File(dir, "amsterdam" + PackIndex.SUFFIX).writeBytes(byteArrayOf(1))
        assertEquals("amsterdam-search.bin", PlaceIndex.binaryFor(File(dir, "amsterdam-search.json"))?.name)
        assertEquals("amsterdam-search.bin", PlaceIndex.binaryFor(File(dir, "amsterdam-search.json.gz"))?.name)
        assertNull(PlaceIndex.binaryFor(File(dir, "amsterdam-features.json")))
        assertNull(PlaceIndex.binaryFor(File(dir, "utrecht-search.json")))
        assertNotNull(File(dir, "amsterdam" + PackIndex.SUFFIX))
    }
}
