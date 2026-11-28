package org.orbitmaps.app.search

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.geo.LngLat

/**
 * Checks the app's parsers against real indexes from a local data stack
 * (infra/docker-compose.yml). Skipped unless ORBIT_DATA_URL is set, e.g.
 *
 *     ORBIT_DATA_URL=http://localhost:8080 ./gradlew testDebugUnitTest
 */
class LocalDataTest {
    private val base = System.getenv("ORBIT_DATA_URL")?.trimEnd('/')
    private val http = OkHttpClient()

    private fun get(path: String): String? = http.newCall(Request.Builder().url("$base/$path").build()).execute().use { res ->
        if (res.isSuccessful) res.body.string() else null
    }

    private fun check(region: String, near: LngLat, query: String) {
        val search = get("search/$region.json")
        assumeTrue("no search index for $region", search != null)
        val index = PlaceIndex.parse(search!!)
        assertTrue(index.size > 1000)
        val t0 = System.nanoTime()
        val hits = index.search(query, near)
        val ms = (System.nanoTime() - t0) / 1e6
        println("$region: ${index.size} places; \"$query\" → ${hits.take(3).map { it.name }} in ${"%.1f".format(ms)} ms")
        assertTrue(hits.isNotEmpty())
        println("$region: ${index.density.cells} density cells, ${index.density.around(near)} places around the centre (urban: ${index.density.isUrban(near)})")
        get("search/$region-features.json")?.let { f ->
            val features = RoadFeatures.parse(f)
            println("$region: ${features.all.size} road features, ${features.all.count { it.kind == "camera" }} cameras")
        }
    }

    /** Full pack install from a local pack server (ORBIT_PACKS_URL, the packs-latest layout). */
    @Test
    fun installsARealPack() = kotlinx.coroutines.runBlocking {
        val packsUrl = System.getenv("ORBIT_PACKS_URL")
        assumeTrue("ORBIT_PACKS_URL not set", packsUrl != null)
        val root = java.nio.file.Files.createTempDirectory("orbit-packs").toFile()
        try {
            val store = org.orbitmaps.app.packs.PackStore(root, http)
            val manifest = store.fetchManifest(packsUrl!!)
            val region = manifest.regions.first()
            val t0 = System.nanoTime()
            val installed = store.install(packsUrl, region, org.orbitmaps.app.packs.PackKind.DEFAULT)
            val map = installed.file(org.orbitmaps.app.packs.PackKind.MAP)!!
            val magic = map.inputStream().use { String(it.readNBytes(7)) }
            println("${region.id}: ${installed.bytesOnDisk()} B installed and verified in ${(System.nanoTime() - t0) / 1_000_000} ms; map header $magic")
            assertTrue(magic == "PMTiles")
            assertTrue(PlaceIndex.parse(installed.file(org.orbitmaps.app.packs.PackKind.SEARCH)!!.readText()).size > 0)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun amsterdamAndDelhi() {
        assumeTrue("ORBIT_DATA_URL not set", base != null)
        check("amsterdam", LngLat(4.8936, 52.3731), "centraal")
        check("delhi-ncr", LngLat(77.2167, 28.6315), "connaught")
    }
}
