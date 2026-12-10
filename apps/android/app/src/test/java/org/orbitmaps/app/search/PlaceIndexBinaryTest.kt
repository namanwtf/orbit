package org.orbitmaps.app.search

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.search.PackIndex
import org.orbitmaps.search.Transliterator
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.util.Random
import java.util.zip.GZIPOutputStream

/**
 * A pack's binary search index ("<region>-search-v2.bin", packages/search-core/FORMAT.md) is all a region needs
 * for place search: it answers exactly as its search file (hits, details, the density grid, category entries
 * and the locator) without the file. One that cannot be used is passed over for the search file while that is
 * still on the phone (an update not finished), and is otherwise reported, damaged or not readable by this app.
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

    private fun binaryOf(json: String, translit: Transliterator = Transliterator.default): ByteArray =
        ByteArrayOutputStream().also { PackIndex.write(StringReader(json), it, translit, sourceBytes = { json.toByteArray().size.toLong() }) }.toByteArray()

    /** A region folder with the binary index "test-search-v2.bin" alone, as a region downloaded by this app keeps it. */
    private fun binaryRegion(bin: ByteArray): File = File(tmp.newFolder(), "test" + PackIndex.SUFFIX).also { it.writeBytes(bin) }

    /** "test-search.json" (or its gzip copy), and the binary index next to it: a region in the middle of its update. */
    private fun bothFiles(json: String, gzip: Boolean = false, bin: ByteArray = binaryOf(json)): File {
        val binary = binaryRegion(bin)
        val file = File(binary.parentFile, if (gzip) "test-search.json.gz" else "test-search.json")
        if (gzip) GZIPOutputStream(file.outputStream()).use { it.write(json.toByteArray()) } else file.writeBytes(json.toByteArray())
        return binary
    }

    /** What [PlaceIndex.Unusable] was told. */
    private class Reports : PlaceIndex.Unusable {
        val damaged = ArrayList<Boolean>()
        override fun report(file: File, damaged: Boolean) {
            this.damaged += damaged
        }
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
    fun theBinaryIndexAloneAnswersAsTheFile() {
        for (seed in 1L..3L) {
            val json = pack(seed)
            val file = binaryRegion(binaryOf(json))
            assertEquals(listOf(file), file.parentFile.listFiles()!!.toList())
            assertSame(PlaceIndex.parse(json), PlaceIndex.read(file))
        }
    }

    @Test
    fun theSmallV3FileAnswersAsBefore() {
        val json = """{"v":3,"tags":{"amenity=restaurant":[1]},"loc":["Gurgaon 122001"],"items":[["Gurgaon","city",77.03,28.46,100],""" +
            """["Spice Garden","food",77.062,28.442,30,{"p":"+91 124 400 0000","l":0}],["H-34, Sector 29, Gurgaon","address",77.0601,28.4401,10]]}"""
        val bin = PlaceIndex.read(binaryRegion(binaryOf(json)))
        assertSame(PlaceIndex.parse(json), bin)
        assertEquals("+91 124 400 0000", bin.search("spice garden", gurgaon, 3).first().details?.phone)
    }

    @Test
    fun midUpdateTheBinaryIndexIsReadAndTheFileIsTheFallback() {
        val json = pack(7)
        for (gzip in listOf(false, true)) {
            val reports = Reports()
            assertSame(PlaceIndex.parse(json), PlaceIndex.read(bothFiles(json, gzip), reports))
            val good = binaryOf(json)
            for (bad in listOf(good.copyOf(good.size / 2), ByteArray(good.size), good.copyOf().also { it[8] = 9 })) {
                val idx = PlaceIndex.read(bothFiles(json, gzip, bad), reports)
                assertFalse(idx.binary)
                assertEquals(PlaceIndex.parse(json).search("gurgaon", gurgaon, 8), idx.search("gurgaon", gurgaon, 8))
            }
            // the file next to it covers for it: nothing to repair
            assertEquals(emptyList<Boolean>(), reports.damaged)
        }
    }

    @Test
    fun aDamagedBinaryIndexAloneIsReportedForItsUpdate() {
        val json = pack(6)
        val good = binaryOf(json)
        for (bad in listOf(good.copyOf(good.size / 2), ByteArray(good.size), good.copyOf().also { it[8] = 9 }, ByteArray(0))) {
            val reports = Reports()
            try {
                PlaceIndex.read(binaryRegion(bad), reports)
                fail("opened a damaged binary index")
            } catch (e: IOException) {
                // search has nothing to read in this region until the update is in
            }
            assertEquals(listOf(true), reports.damaged)
        }
    }

    @Test
    fun aBinaryIndexThisAppDoesNotReadIsReportedSo() {
        // Written with other word lists or tables than the app's: intact, but not one this app reads. The update
        // then brings the search file (packs/PackStore.searchIndexUnusable), not the same binary index again.
        val json = pack(10)
        val other = Transliterator.parse(listOf("cyrl\tletter\tа\ta"))
        val reports = Reports()
        try {
            PlaceIndex.read(binaryRegion(binaryOf(json, other)), reports)
            fail("opened a binary index of other word lists")
        } catch (e: IOException) {
        }
        assertEquals(listOf(false), reports.damaged)
    }

    @Test
    fun theFirstLayoutNextToTheFileIsNotRead() {
        // An install from 1.1.49 keeps "test-search.bin" (format version 1) next to its search file: the file is read.
        val json = pack(9)
        val dir = tmp.newFolder()
        val file = File(dir, "test-search.json").also { it.writeBytes(json.toByteArray()) }
        File(dir, "test-search.bin").writeBytes(binaryOf(json).also { it[8] = 1 })
        val idx = PlaceIndex.read(file)
        assertFalse(idx.binary)
        assertEquals(PlaceIndex.parse(json).search("gurgaon", gurgaon, 8), idx.search("gurgaon", gurgaon, 8))
    }

    @Test(timeout = 120_000)
    fun aBinaryIndexDamagedInsideNeverBreaksTheApp() {
        val json = pack(8)
        val good = binaryOf(json)
        val rnd = Random(1)
        var reported = 0
        repeat(20) {
            // The header still checks out; the data after it does not.
            val bad = good.copyOf().also { b -> repeat(200) { b[64 + rnd.nextInt(b.size - 64)] = rnd.nextInt(256).toByte() } }
            // with the search file next to it, every call answers
            val idx = PlaceIndex.read(bothFiles(json, bin = bad))
            for (q in queries) idx.search(q, gurgaon, 8)
            idx.density.around(gurgaon)
            idx.placesAround(gurgaon, 500.0, setOf("food"), 3)
            // alone, a call answers or throws, and the first failure is reported as damage, once
            val reports = Reports()
            val alone = try {
                PlaceIndex.read(binaryRegion(bad), reports)
            } catch (e: IOException) {
                null
            }
            if (alone != null) {
                for (q in queries) runCatching { alone.search(q, gurgaon, 8) }
                runCatching { alone.density.around(gurgaon) }
                runCatching { alone.placesAround(gurgaon, 500.0, setOf("food"), 3) }
            }
            assertTrue(reports.damaged.size <= 1)
            assertTrue(reports.damaged.all { it })
            reported += reports.damaged.size
        }
        assertTrue(reported > 0)
    }

    @Test
    fun theSearchFileNextToTheBinaryIndex() {
        val dir = tmp.newFolder()
        val bin = File(dir, "amsterdam" + PackIndex.SUFFIX)
        assertEquals("amsterdam-search-v2.bin", bin.name)
        assertNull(PlaceIndex.searchFileFor(bin))
        File(dir, "amsterdam-search.json").writeText("{}")
        assertEquals("amsterdam-search.json", PlaceIndex.searchFileFor(bin)?.name)
        File(dir, "amsterdam-search.json.gz").writeText("{}")
        assertEquals("amsterdam-search.json.gz", PlaceIndex.searchFileFor(bin)?.name)
        assertNull(PlaceIndex.searchFileFor(File(dir, "utrecht" + PackIndex.SUFFIX)))
        assertNull(PlaceIndex.searchFileFor(File(dir, "amsterdam-features.json")))
    }
}
