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
        assertEquals(28281483L + 1500100L, r.bytesFor(PackKind.DEFAULT))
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

    @Test
    fun rejectsOddRegionIds() {
        assertThrows(IllegalArgumentException::class.java) { PackManifest.parse(manifest(id = "../x")) }
    }
}
