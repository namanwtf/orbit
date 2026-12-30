package org.orbitmaps.app.packs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PackManifestTest {
    private val sha = "a".repeat(64)

    private fun manifest(v: Int = 2, name: String = "delhi-ncr.pmtiles", id: String = "delhi-ncr", country: String? = null) = """
        {"v":$v,"generated":"2026-11-28T00:00:00Z","regions":[{"id":"$id","name":"Delhi NCR",
         "bbox":[76.8,28.3,77.6,28.9],"center":[77.2,28.6],"version":"20261128",${country?.let { "\"country\":$it," } ?: ""}
         "files":{"map":{"name":"$name","bytes":28281483,"sha256":"$sha"},
                  "search":{"name":"delhi-ncr-search.json","bytes":1500100,"sha256":"$sha"},
                  "transit":{"name":"delhi-ncr-gtfs.zip","bytes":1,"sha256":"$sha"}}}]}
    """.trimIndent()

    @Test
    fun parsesTheSharedContract() {
        val m = PackManifest.parse(manifest())
        val r = m.regions.single()
        assertEquals("delhi-ncr", r.id)
        assertEquals(listOf(76.8, 28.3, 77.6, 28.9), r.bbox)
        assertEquals(28281483L + 1500100L, r.bytesFor(PackKind.DEFAULT))
        // Kinds from newer pack builders are ignored, not fatal.
        assertEquals(setOf(PackKind.MAP, PackKind.SEARCH), r.files.keys)
    }

    private fun withIndex(key: String = "search-index-v2", name: String = "delhi-ncr-search-v2.bin") = manifest().replace(
        "\"transit\":", "\"$key\":{\"name\":\"$name\",\"bytes\":2500000,\"sha256\":\"$sha\",\"gzip\":{\"name\":\"$name.gz\",\"bytes\":900000,\"sha256\":\"$sha\"}},\"transit\":",
    )

    @Test
    fun theBinarySearchIndexIsDownloadedInsteadOfTheSearchFile() {
        val r = PackManifest.parse(withIndex()).regions.single()
        assertEquals("delhi-ncr-search-v2.bin", r.files[PackKind.SEARCH_INDEX]?.name)
        assertTrue(PackKind.SEARCH_INDEX in PackKind.DEFAULT)
        // The search file stays listed (older apps read it) but is not fetched or counted next to the index.
        assertEquals(setOf(PackKind.MAP, PackKind.SEARCH, PackKind.SEARCH_INDEX), r.files.keys)
        assertEquals(setOf(PackKind.MAP, PackKind.SEARCH_INDEX), r.serving(setOf(PackKind.MAP, PackKind.SEARCH, PackKind.SEARCH_INDEX)))
        assertEquals(28281483L + 2500000L, r.bytesFor(PackKind.DEFAULT))
        assertEquals(28281483L + 900000L, r.downloadBytesFor(PackKind.DEFAULT))
        // Asked for on its own (an update of place search), the index stands for the search file.
        assertEquals(setOf(PackKind.SEARCH_INDEX), r.serving(setOf(PackKind.SEARCH, PackKind.SEARCH_INDEX)))
        // Kept as published, also when fetched through a gzip copy: the app opens it in place.
        assertEquals(PackStorage.PLAIN, CompactStorage.choose(PackKind.SEARCH_INDEX, r.files.getValue(PackKind.SEARCH_INDEX)))
        assertEquals(2500000L, CompactStorage.installedBytes(PackKind.SEARCH_INDEX, r.files.getValue(PackKind.SEARCH_INDEX)))
        assertEquals(r, RegionPack.fromJson(r.toJson()))
    }

    @Test
    fun aRegionWithoutTheIndexKeepsTheSearchFile() {
        val r = PackManifest.parse(manifest()).regions.single()
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, r.serving(PackKind.DEFAULT))
        assertEquals(28281483L + 1500100L, r.downloadBytesFor(PackKind.DEFAULT))
    }

    @Test
    fun theFirstLayoutOfTheIndexIsNotTaken() {
        // "search-index" is the first layout, published for 1.1.49; this app reads only search-index-v2.
        val r = PackManifest.parse(withIndex(key = "search-index", name = "delhi-ncr-search.bin")).regions.single()
        assertEquals(setOf(PackKind.MAP, PackKind.SEARCH), r.files.keys)
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, r.serving(PackKind.DEFAULT))
    }

    @Test
    fun anIndexThisAppCannotReadIsReplacedByTheSearchFile() {
        val r = PackManifest.parse(withIndex()).regions.single()
        // Marked unreadable (its sha): the search file is fetched instead, until a rebuilt index comes.
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH_INDEX, r.serving(PackKind.DEFAULT, unreadableIndex = sha))
        assertEquals(PackKind.DEFAULT - PackKind.SEARCH, r.serving(PackKind.DEFAULT, unreadableIndex = "c".repeat(64)))
    }

    @Test
    fun roundTripsThroughRegionJson() {
        val r = PackManifest.parse(manifest()).regions.single()
        assertEquals(r, RegionPack.fromJson(r.toJson()))
    }

    @Test
    fun readsTheOptionalCountry() {
        // Manifests from before the field still parse, with no country.
        assertNull(PackManifest.parse(manifest()).regions.single().country)
        val r = PackManifest.parse(manifest(country = "\"IN\"")).regions.single()
        assertEquals("IN", r.country)
        assertEquals(r, RegionPack.fromJson(r.toJson()))
        assertEquals("IN", r.toJson().getString("country"))
        assertFalse(PackManifest.parse(manifest()).regions.single().toJson().has("country"))
        // Normalised, and a malformed value is dropped instead of hiding the region.
        assertEquals("NL", PackManifest.parse(manifest(country = "\" nl \"")).regions.single().country)
        for (bad in listOf("\"\"", "\"IND\"", "\"N1\"", "null", "42", "{\"code\":\"IN\"}")) {
            assertNull(bad, PackManifest.parse(manifest(country = bad)).regions.single().country)
        }
        assertThrows(IllegalArgumentException::class.java) { r.copy(country = "in") }
    }

    private val gzSha = "b".repeat(64)

    private fun withCopy(copy: String) = manifest().replace(
        "\"search\":{\"name\":\"delhi-ncr-search.json\",\"bytes\":1500100,\"sha256\":\"$sha\"}",
        "\"search\":{\"name\":\"delhi-ncr-search.json\",\"bytes\":1500100,\"sha256\":\"$sha\",\"gzip\":$copy}",
    ).also { require(it != manifest()) }

    @Test
    fun readsGzipCopies() {
        // Manifests without copies: every file is downloaded as it is stored.
        val plain = PackManifest.parse(manifest()).regions.single()
        assertNull(plain.files.getValue(PackKind.SEARCH).gzip)
        assertEquals(plain.bytesFor(PackKind.DEFAULT), plain.downloadBytesFor(PackKind.DEFAULT))
        assertFalse(plain.toJson().getJSONObject("files").getJSONObject("search").has("gzip"))

        val r = PackManifest.parse(withCopy("{\"name\":\"delhi-ncr-search.json.gz\",\"bytes\":400000,\"sha256\":\"$gzSha\"}")).regions.single()
        val search = r.files.getValue(PackKind.SEARCH)
        // The file itself is still described uncompressed: that is what is stored and verified.
        assertEquals(1500100L, search.bytes)
        assertEquals(PackFile("delhi-ncr-search.json.gz", 400000, gzSha), search.gzip)
        assertEquals(400000L, search.downloadBytes)
        // On the phone the search index is kept as its copy.
        assertEquals(28281483L + 400000L, r.bytesFor(PackKind.DEFAULT))
        assertEquals(28281483L + 400000L, r.downloadBytesFor(PackKind.DEFAULT))
        assertEquals(r, RegionPack.fromJson(r.toJson()))

        // A broken copy entry is ignored, the plain file still downloads.
        for (bad in listOf(
            "{\"name\":\"../x.gz\",\"bytes\":1,\"sha256\":\"$gzSha\"}",
            "{\"name\":\"delhi-ncr-search.json.gz\",\"bytes\":0,\"sha256\":\"$gzSha\"}",
            "{\"name\":\"delhi-ncr-search.json.gz\",\"bytes\":1,\"sha256\":\"xyz\"}",
            "{\"name\":\"delhi-ncr-search.json\",\"bytes\":1,\"sha256\":\"$gzSha\"}",
            "{\"bytes\":1}",
            "\"delhi-ncr-search.json.gz\"",
        )) {
            val f = PackManifest.parse(withCopy(bad)).regions.single().files.getValue(PackKind.SEARCH)
            assertNull(bad, f.gzip)
            assertEquals(1500100L, f.downloadBytes)
        }
    }

    private val baseSha = "c".repeat(64)
    private val deltaSha = "d".repeat(64)

    private fun withDelta(delta: String) = manifest().replace(
        "\"map\":{\"name\":\"delhi-ncr.pmtiles\",\"bytes\":28281483,\"sha256\":\"$sha\"}",
        "\"map\":{\"name\":\"delhi-ncr.pmtiles\",\"bytes\":28281483,\"sha256\":\"$sha\",\"delta\":$delta}",
    ).also { require(it != manifest()) }

    @Test
    fun readsAndRoundTripsTheMapDelta() {
        // Manifests without a delta: the map carries none and nothing extra is written.
        val plain = PackManifest.parse(manifest()).regions.single()
        assertNull(plain.files.getValue(PackKind.MAP).delta)
        assertFalse(plain.toJson().getJSONObject("files").getJSONObject("map").has("delta"))

        val r = PackManifest.parse(
            withDelta("""{"name":"delhi-ncr.pmtiles.pmd","bytes":1080000,"sha256":"$deltaSha","base":"$baseSha"}"""),
        ).regions.single()
        val map = r.files.getValue(PackKind.MAP)
        // The map itself is still described in full (its own bytes/sha are what the rebuilt file must match).
        assertEquals(28281483L, map.bytes)
        assertEquals(PackDelta("delhi-ncr.pmtiles.pmd", 1080000, deltaSha, baseSha), map.delta)
        assertEquals(baseSha, map.delta!!.base)
        // Round-trips through region.json byte for byte.
        assertEquals(r, RegionPack.fromJson(r.toJson()))
        assertEquals(map.delta, PackFile.fromJson(map.toJson(), PackKind.MAP).delta)
        // Downloaded like any copy: from the manifest base + name, unless it carries its own absolute url.
        assertEquals("https://h/x/delhi-ncr.pmtiles.pmd", map.delta!!.downloadUrl("https://h/x/"))
        val withUrl = PackManifest.parse(
            withDelta("""{"name":"d.pmd","bytes":1,"sha256":"$deltaSha","base":"$baseSha","url":"https://cdn.example/d.pmd"}"""),
        ).regions.single().files.getValue(PackKind.MAP)
        assertEquals("https://cdn.example/d.pmd", withUrl.delta!!.downloadUrl("https://h/x/"))
    }

    @Test
    fun aMalformedMapDeltaIsIgnoredNotFatal() {
        // Every broken delta object is dropped; the map still downloads full (delta == null), never throws.
        for (bad in listOf(
            """{"name":"../evil.pmd","bytes":1,"sha256":"$deltaSha","base":"$baseSha"}""", // path traversal
            """{"name":"d.pmd","bytes":0,"sha256":"$deltaSha","base":"$baseSha"}""", // zero bytes
            """{"name":"d.pmd","bytes":1,"sha256":"nope","base":"$baseSha"}""", // bad sha
            """{"name":"d.pmd","bytes":1,"sha256":"$deltaSha","base":"short"}""", // bad base
            """{"name":"delhi-ncr.pmtiles","bytes":1,"sha256":"$deltaSha","base":"$baseSha"}""", // same name as the map
            """{"bytes":1,"sha256":"$deltaSha","base":"$baseSha"}""", // no name
            """{"name":"d.pmd","bytes":1,"sha256":"$deltaSha"}""", // no base
            "\"d.pmd\"", // not an object
        )) {
            val map = PackManifest.parse(withDelta(bad)).regions.single().files.getValue(PackKind.MAP)
            assertNull(bad, map.delta)
        }
    }

    @Test
    fun aDeltaIsReadOnlyOnTheMap() {
        // The same "delta" object on the search file is ignored entirely (gated like "xz").
        val onSearch = manifest().replace(
            "\"search\":{\"name\":\"delhi-ncr-search.json\",\"bytes\":1500100,\"sha256\":\"$sha\"}",
            "\"search\":{\"name\":\"delhi-ncr-search.json\",\"bytes\":1500100,\"sha256\":\"$sha\"," +
                "\"delta\":{\"name\":\"delhi-ncr-search.json.pmd\",\"bytes\":1,\"sha256\":\"$deltaSha\",\"base\":\"$baseSha\"}}",
        )
        assertNull(PackManifest.parse(onSearch).regions.single().files.getValue(PackKind.SEARCH).delta)
    }

    @Test
    fun boxContainsItsEdges() {
        val r = PackManifest.parse(manifest()).regions.single()
        assertTrue(r.contains(77.2, 28.6))
        assertTrue(r.contains(76.8, 28.9))
        assertFalse(r.contains(76.79, 28.6))
        assertFalse(r.contains(77.2, 28.91))
    }

    @Test
    fun rejectsOtherVersions() {
        assertThrows(IllegalArgumentException::class.java) { PackManifest.parse(manifest(v = 1)) }
    }

    @Test
    fun rejectsPathTraversalInFileNames() {
        val e = assertThrows(IllegalArgumentException::class.java) { PackManifest.parse(manifest(name = "../../evil.so")) }
        assertTrue(e.message!!.contains("Invalid pack file name"))
    }

    private val worldRegion = """
        {"v":2,"generated":"2026-12-01T00:00:00Z","regions":[{"id":"germany-bayern-oberbayern","name":"Oberbayern",
         "country":"DE","continent":"europe","parent":"germany-bayern","path":["Germany","Bayern"],
         "bbox":[10.7,47.3,13.1,49.1],"center":[11.9,48.2],"version":"20261201",
         "files":{"map":{"name":"germany-bayern-oberbayern.pmtiles","bytes":100,"sha256":"$sha",
                         "url":"https://github.com/o/r/releases/download/packs-europe-germany/germany-bayern-oberbayern.pmtiles"},
                  "routing":{"name":"germany-bayern-oberbayern-valhalla.tar","bytes":50,"sha256":"$sha",
                             "gzip":{"name":"germany-bayern-oberbayern-valhalla.tar.gz","bytes":20,"sha256":"$sha",
                                     "url":"https://github.com/o/r/releases/download/packs-europe-germany/germany-bayern-oberbayern-valhalla.tar.gz"}}}},
         {"id":"malaysia-singapore-brunei","name":"Malaysia, Singapore and Brunei","countries":["MY","sg","BN","nope"],
          "continent":"Asia!","bbox":[99.6,0.8,119.3,7.4],"center":[109.4,4.1],"version":"20261201",
          "files":{"map":{"name":"msb.pmtiles","bytes":100,"sha256":"$sha","url":"ftp://example.org/msb.pmtiles"}}}]}
    """.trimIndent()

    @Test
    fun readsWorldCatalogFieldsAndAbsoluteUrls() {
        val (bayern, msb) = PackManifest.parse(worldRegion).regions
        assertEquals("europe", bayern.continent)
        assertEquals("germany-bayern", bayern.parent)
        assertEquals(listOf("Germany", "Bayern"), bayern.path)
        val map = bayern.files.getValue(PackKind.MAP)
        assertEquals("https://github.com/o/r/releases/download/packs-europe-germany/germany-bayern-oberbayern.pmtiles", map.url)
        // "url" wins over the manifest's base; the stored name stays the file name.
        assertEquals(map.url, map.downloadUrl("https://example.org/packs/"))
        val routing = bayern.files.getValue(PackKind.ROUTING)
        assertNull(routing.url)
        assertEquals("https://example.org/packs/germany-bayern-oberbayern-valhalla.tar", routing.downloadUrl("https://example.org/packs"))
        assertTrue(routing.gzip!!.downloadUrl("https://example.org/packs/").startsWith("https://github.com/"))
        // Malformed optional fields are dropped, never fatal: a continent that is not a slug, codes that are not codes,
        // a URL with another scheme (the file then comes from the manifest's base).
        assertNull(msb.continent)
        assertNull(msb.country)
        assertEquals(listOf("MY", "SG", "BN"), msb.countries)
        val msbMap = msb.files.getValue(PackKind.MAP)
        assertNull(msbMap.url)
        assertEquals("http://10.0.2.2:8000/packs/msb.pmtiles", msbMap.downloadUrl("http://10.0.2.2:8000/packs/"))
        // Kept through region.json.
        val back = RegionPack.fromJson(bayern.toJson())
        assertEquals(bayern, back)
        assertEquals(msb, RegionPack.fromJson(msb.toJson()))
    }

    @Test
    fun oldManifestsHaveNoneOfTheNewFields() {
        val r = PackManifest.parse(manifest(country = "\"IN\"")).regions.single()
        assertNull(r.continent)
        assertNull(r.parent)
        assertTrue(r.path.isEmpty() && r.countries.isEmpty())
        assertTrue(r.files.values.all { it.url == null })
        assertEquals("https://h/x/delhi-ncr.pmtiles", r.files.getValue(PackKind.MAP).downloadUrl("https://h/x/"))
        // Nothing new is written for them either.
        val json = r.toJson().toString()
        listOf("continent", "parent", "path", "countries", "url").forEach { assertFalse(it, json.contains("\"$it\"")) }
    }

    @Test
    fun onlyAbsoluteHttpUrlsAreAccepted() {
        assertEquals("https://a.b/c/d.pmtiles", PackFile.parseUrl(" https://a.b/c/d.pmtiles "))
        assertEquals("HTTP://a.b:8000/d", PackFile.parseUrl("HTTP://a.b:8000/d"))
        listOf("", "d.pmtiles", "/packs/d.pmtiles", "file:///sdcard/x", "javascript:alert(1)", "https://", "https://a b/c", 5)
            .forEach { assertNull(it.toString(), PackFile.parseUrl(it)) }
        assertThrows(IllegalArgumentException::class.java) { PackFile("a.pmtiles", 1, sha, url = "file:///etc/passwd") }
    }

    /** The shape packs_manifest.py merge --catalog writes: the old region keeps its files and lists its parts. */
    private val split = """
        {"v":2,"generated":"2026-11-29T00:00:00Z","regions":[
         {"id":"netherlands","name":"Netherlands","country":"NL","continent":"europe",
          "bbox":[3.3,50.7,7.3,53.6],"center":[5.3,52.15],"version":"20261127",
          "superseded_by":["netherlands-drenthe","netherlands-utrecht"],
          "files":{"map":{"name":"netherlands.pmtiles","bytes":5,"sha256":"$sha"}}},
         {"id":"netherlands-utrecht","name":"Utrecht","country":"NL","continent":"europe",
          "parent":"netherlands","path":["Netherlands"],
          "bbox":[4.79,51.85,5.63,52.31],"center":[5.21,52.08],"version":"20261129",
          "files":{"map":{"name":"netherlands-utrecht.pmtiles","bytes":3,"sha256":"$sha"}}},
         {"id":"netherlands-drenthe","name":"Drenthe","country":"NL","continent":"europe",
          "parent":"netherlands","path":["Netherlands"],
          "bbox":[6.11,52.61,7.1,53.21],"center":[6.6,52.91],"version":"20261129",
          "files":{"map":{"name":"netherlands-drenthe.pmtiles","bytes":3,"sha256":"$sha"}}}]}
    """.trimIndent()

    @Test
    fun readsSupersededBy() {
        val regions = PackManifest.parse(split).regions.associateBy { it.id }
        val old = regions.getValue("netherlands")
        assertEquals(listOf("netherlands-drenthe", "netherlands-utrecht"), old.supersededBy)
        assertTrue(old.superseded)
        // Its files stay: an installed copy keeps working.
        assertEquals("netherlands.pmtiles", old.files.getValue(PackKind.MAP).name)
        val part = regions.getValue("netherlands-utrecht")
        assertFalse(part.superseded)
        assertEquals("netherlands", part.parent)
        // Kept through region.json, and not written for a normal region.
        assertEquals(old, RegionPack.fromJson(old.toJson()))
        assertFalse(part.toJson().toString().contains("superseded_by"))
    }

    @Test
    fun aMissingOrMalformedSupersededByIsANormalRegion() {
        // Absent: manifests written before the field.
        val plain = PackManifest.parse(manifest()).regions.single()
        assertTrue(plain.supersededBy.isEmpty())
        assertFalse(plain.superseded)
        // Not a list, an empty list, or only odd values: ignored, never an error.
        fun with(value: String) = PackManifest.parse(manifest().replace("\"version\":\"20261128\",", "\"version\":\"20261128\",\"superseded_by\":$value,")).regions.single()
        listOf("\"netherlands-utrecht\"", "[]", "{}", "5", "null", "[\"\", \"../x\", 3, \"delhi-ncr\"]").forEach { v ->
            assertFalse(v, with(v).superseded)
        }
        // Valid ids are kept once each; the region itself and junk are dropped.
        assertEquals(listOf("delhi-new-delhi", "delhi-noida"), with("[\"delhi-new-delhi\", \"delhi-new-delhi\", \"delhi-ncr\", \"Bad Id\", \"delhi-noida\"]").supersededBy)
    }

    @Test
    fun readsTheOptionalBuildTime() {
        fun with(value: String) = PackManifest.parse(manifest().replace("\"version\":\"20261128\",", "\"version\":\"20261128\",\"built_at\":$value,")).regions.single()
        // Absent (manifests from before the field): no build date, and none written back.
        val plain = PackManifest.parse(manifest()).regions.single()
        assertNull(plain.builtAt)
        assertNull(plain.builtDate)
        assertFalse(plain.toJson().has("built_at"))
        val r = with("\"2026-12-06T09:14:00Z\"")
        assertEquals("2026-12-06T09:14:00Z", r.builtAt)
        assertEquals("6 Dec 2026", r.builtDate)
        assertEquals(r, RegionPack.fromJson(r.toJson()))
        assertEquals("6 Dec 2026", with("\"2026-12-06\"").builtDate)
        // Malformed: ignored, never an error.
        listOf("\"\"", "\"yesterday\"", "\"2026-13-06T00:00:00Z\"", "\"20261206\"", "5", "null", "{}").forEach { v ->
            assertNull(v, with(v).builtAt)
        }
    }

    @Test
    fun readsHowTheRegionWasCutAndKeepsItInstalled() {
        fun with(source: String) = PackManifest.parse(manifest().replace("\"version\":\"20261128\",", "\"version\":\"20261128\",\"source\":$source,")).regions.single()
        // Delhi NCR as packs.json lists it: cut to its box, so its map has data everywhere in it.
        val ncr = with("""{"provider":"openstreetmap.fr","urls":["https://example.org/delhi.osm.pbf"],"clip":"bbox","fallback":false}""")
        assertEquals("bbox", ncr.clip)
        assertTrue(ncr.fillsBox)
        // Kept in region.json (the clip only), and read back the same.
        assertEquals("""{"clip":"bbox"}""", ncr.toJson().getJSONObject("source").toString())
        assertEquals(ncr, RegionPack.fromJson(ncr.toJson()))
        // A state extract (Haryana: its box also holds Noida, where it has no data) does not fill its box.
        val state = PackManifest.parse(
            manifest(id = "india-northern-zone-haryana").replace("\"version\":\"20261128\",", "\"version\":\"20261128\",\"continent\":\"asia\",\"parent\":\"india-northern-zone\",\"source\":{\"clip\":\"none\"},"),
        ).regions.single()
        assertEquals("none", state.clip)
        assertFalse(state.fillsBox)
        assertFalse(with("""{"clip":"polygon"}""").fillsBox)
        // No clip (older manifests and installs): a region outside the world catalogue is a box cut, a catalogue one is not.
        val plain = PackManifest.parse(manifest()).regions.single()
        assertNull(plain.clip)
        assertFalse(plain.toJson().has("source"))
        assertTrue(plain.fillsBox)
        assertFalse(plain.copy(continent = "asia").fillsBox)
        assertFalse(plain.copy(parent = "india-northern-zone").fillsBox)
        // Malformed: ignored, never an error.
        listOf("\"bbox\"", "{}", "{\"clip\":5}", "{\"clip\":\"Not A Slug\"}", "null").forEach { v -> assertNull(v, with(v).clip) }
    }

    @Test
    fun rejectsOddRegionIds() {
        assertThrows(IllegalArgumentException::class.java) { PackManifest.parse(manifest(id = "../x")) }
    }
}
