package org.orbitmaps.app.packs

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The manifest's "xz" copies: which files take them, what they count for, and how region.json keeps them. */
class PackXzCopyTest {
    private fun sha(c: Char) = c.toString().repeat(64)

    private fun file(name: String, bytes: Int, s: Char, gzip: Int? = null, xz: Int? = null) = JSONObject()
        .put("name", name).put("bytes", bytes).put("sha256", sha(s))
        .also { o -> if (gzip != null) o.put("gzip", JSONObject().put("name", "$name.gz").put("bytes", gzip).put("sha256", sha('e'))) }
        .also { o ->
            if (xz != null) {
                o.put("xz", JSONObject().put("name", "$name.xz").put("bytes", xz).put("sha256", sha('f'))
                    .put("url", "https://github.com/o/r/releases/download/packs-latest/$name-ffffffffffff.xz"))
            }
        }

    private fun region(files: JSONObject) = RegionPack.fromJson(
        JSONObject().put("id", "amsterdam").put("name", "Amsterdam").put("version", "20261211")
            .put("bbox", org.json.JSONArray(listOf(4.7, 52.27, 5.1, 52.46))).put("center", org.json.JSONArray(listOf(4.9, 52.365)))
            .put("files", files),
    )

    @Test
    fun theBinaryIndexTakesItsXzCopy() {
        val r = region(
            JSONObject()
                .put("map", file("amsterdam.pmtiles", 18_000_000, 'a'))
                .put("search", file("amsterdam-search.json", 56_000_000, 'b', gzip = 7_100_000))
                .put("features", file("amsterdam-features.json", 950_000, 'c', gzip = 212_000))
                .put("routing", file("amsterdam-valhalla.tar", 45_000_000, 'd', gzip = 15_400_000))
                .put("search-index-v2", file("amsterdam-search-v2.bin", 19_700_000, '9', gzip = 10_400_000, xz = 8_500_000)),
        )
        val index = r.files.getValue(PackKind.SEARCH_INDEX)
        assertEquals("amsterdam-search-v2.bin.xz", index.xz!!.name)
        assertEquals(8_500_000L, index.xz!!.bytes)
        assertEquals("https://github.com/o/r/releases/download/packs-latest/amsterdam-search-v2.bin-ffffffffffff.xz", index.xz!!.url)
        // Preferred over the gzip copy, which stays listed for the fallback.
        assertEquals(8_500_000L, index.downloadBytes)
        assertEquals(10_400_000L, index.gzip!!.bytes)
        // The download size counts it; what the phone keeps does not change (the plain index).
        assertEquals(18_000_000L + 212_000 + 15_400_000 + 8_500_000, r.downloadBytesFor(PackKind.DEFAULT))
        assertEquals(19_700_000L, CompactStorage.installedBytes(PackKind.SEARCH_INDEX, index))
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.SEARCH_INDEX, index))
        assertEquals(8_500_000L, CompactStorage.transientCopyBytes(PackKind.SEARCH_INDEX, index))
    }

    @Test
    fun filesKeptCompressedTakeTheirXzCopyAndKeepTheirForm() {
        // Routing tiles and road features (as published since 2026-12; the sizes are Amsterdam's): the xz copy is
        // the download, the stored form and its size stay what the gzip copy gives.
        val r = region(
            JSONObject()
                .put("map", file("amsterdam.pmtiles", 18_000_000, 'a', xz = 17_900_000))
                .put("search", file("amsterdam-search.json", 56_000_000, 'b', gzip = 7_100_000, xz = 5_000_000))
                .put("features", file("amsterdam-features.json", 955_770, 'c', gzip = 211_998, xz = 161_736))
                .put("routing", file("amsterdam-valhalla.tar", 45_260_800, 'd', gzip = 15_359_341, xz = 10_414_088)),
        )
        val expected = mapOf(
            PackKind.SEARCH to (5_000_000L to PackStorage.GZIP),
            PackKind.FEATURES to (161_736L to PackStorage.GZIP),
            PackKind.ROUTING to (10_414_088L to PackStorage.TILES),
            PackKind.MAP to (17_900_000L to PackStorage.PLAIN),
        )
        for ((kind, e) in expected) {
            val f = r.files.getValue(kind)
            assertEquals(kind.key, e.first, f.xz!!.bytes)
            assertEquals(kind.key, e.first, f.downloadBytes)
            assertEquals(kind.key, e.second, CompactStorage.choose(kind, f))
            // The xz copy is held while its file inflates (into the gzip file, the tile folder or the plain file).
            assertEquals(kind.key, e.first, CompactStorage.transientCopyBytes(kind, f))
            // What the phone keeps does not depend on the copy.
            assertEquals(kind.key, CompactStorage.installedBytes(kind, f.copy(xz = null)), CompactStorage.installedBytes(kind, f))
        }
        assertEquals(211_998L, CompactStorage.installedBytes(PackKind.FEATURES, r.files.getValue(PackKind.FEATURES)))
        // Without the xz copy: the gzip copy that is itself kept is not held twice; the routing copy is held while its tiles split out.
        assertEquals(0L, CompactStorage.transientCopyBytes(PackKind.SEARCH, r.files.getValue(PackKind.SEARCH).copy(xz = null)))
        assertEquals(15_359_341L, CompactStorage.transientCopyBytes(PackKind.ROUTING, r.files.getValue(PackKind.ROUTING).copy(xz = null)))
    }

    @Test
    fun aMalformedXzCopyIsIgnored() {
        val o = file("amsterdam-search-v2.bin", 1000, '9', gzip = 500)
        for (bad in listOf(
            JSONObject().put("name", "amsterdam-search-v2.bin.xz").put("bytes", 0).put("sha256", sha('f')),
            JSONObject().put("name", "amsterdam-search-v2.bin.xz").put("bytes", 10).put("sha256", "nope"),
            JSONObject().put("name", "../evil.xz").put("bytes", 10).put("sha256", sha('f')),
            JSONObject().put("name", "amsterdam-search-v2.bin").put("bytes", 10).put("sha256", sha('f')),
            JSONObject().put("bytes", 10).put("sha256", sha('f')),
        )) {
            val f = PackFile.fromJson(JSONObject(o.toString()).put("xz", bad), PackKind.SEARCH_INDEX)
            assertNull(bad.toString(), f.xz)
            assertEquals(500L, f.downloadBytes)
        }
        // A non-object is ignored as well, and a file read without its kind takes no xz copy.
        assertNull(PackFile.fromJson(JSONObject(o.toString()).put("xz", "amsterdam-search-v2.bin.xz"), PackKind.SEARCH_INDEX).xz)
        assertNull(PackFile.fromJson(file("amsterdam-search-v2.bin", 1000, '9', xz = 400)).xz)
    }

    @Test
    fun regionJsonKeepsTheCopy() {
        val f = PackFile.fromJson(file("amsterdam-search-v2.bin", 1000, '9', gzip = 500, xz = 400), PackKind.SEARCH_INDEX)
        val back = PackFile.fromJson(JSONObject(f.toJson().toString()), PackKind.SEARCH_INDEX)
        assertEquals(f, back)
        assertEquals(400L, back.downloadBytes)
        // Without an xz copy nothing changes: the gzip copy, else the file.
        val plain = PackFile.fromJson(file("amsterdam-search-v2.bin", 1000, '9', gzip = 500), PackKind.SEARCH_INDEX)
        assertFalse(plain.toJson().has("xz"))
        assertEquals(500L, plain.downloadBytes)
        assertEquals(1000L, PackFile("a.bin", 1000, sha('9')).downloadBytes)
    }

    @Test
    fun theStorageCheckHoldsTheLargestXzCopyOnce() {
        // Copies of routing and features as well: the routing tiles' xz copy is the largest held.
        val withXz = region(
            JSONObject()
                .put("map", file("amsterdam.pmtiles", 18_000_000, 'a'))
                .put("features", file("amsterdam-features.json", 955_770, 'c', gzip = 211_998, xz = 161_736))
                .put("routing", file("amsterdam-valhalla.tar", 45_260_800, 'd', gzip = 15_359_341, xz = 10_414_088))
                .put("search-index-v2", file("amsterdam-search-v2.bin", 19_700_000, '9', gzip = 10_400_000, xz = 8_500_000)),
        )
        val x = StorageCheck.need(withXz, PackKind.DEFAULT, null)
        assertEquals(18_000_000L + 161_736 + 10_414_088 + 8_500_000, x.downloadBytes)
        assertEquals(x.installedBytes + 10_414_088, x.peakBytes)
    }

    @Test
    fun theStorageCheckHoldsTheLargestCopyOnce() {
        val r = region(
            JSONObject()
                .put("map", file("amsterdam.pmtiles", 18_000_000, 'a'))
                .put("search", file("amsterdam-search.json", 56_000_000, 'b', gzip = 7_100_000))
                .put("features", file("amsterdam-features.json", 950_000, 'c', gzip = 212_000))
                .put("routing", file("amsterdam-valhalla.tar", 45_000_000, 'd', gzip = 15_400_000))
                .put("search-index-v2", file("amsterdam-search-v2.bin", 19_700_000, '9', gzip = 10_400_000, xz = 8_500_000)),
        )
        val n = StorageCheck.need(r, setOf(PackKind.SEARCH_INDEX), null)
        assertEquals(8_500_000L, n.downloadBytes)
        assertEquals(19_700_000L + 8_500_000, n.peakBytes)
        // With routing too, its gzip copy is the largest held.
        val all = StorageCheck.need(r, PackKind.DEFAULT, null)
        assertEquals(all.installedBytes + 15_400_000, all.peakBytes)
    }
}
