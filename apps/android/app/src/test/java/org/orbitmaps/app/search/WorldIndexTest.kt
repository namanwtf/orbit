package org.orbitmaps.app.search

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.packs.MemoryFiles
import org.orbitmaps.app.packs.WorldBase
import org.orbitmaps.app.packs.worldManifest
import java.util.concurrent.atomic.AtomicInteger

/** The bundled world index on a fixture in world_base.py's format. */
class WorldIndexTest {
    // [name, kind, lon, lat, rank, latin|null, detail, cc]: a place's other names follow it.
    private val json = """{"v":2,"region":"world","attribution":"Natural Earth","items":[
        ["India","country",79.358105,22.686852,110,null,"","IN"],
        ["Republic of India","country",79.358105,22.686852,110,null,"","IN"],
        ["भारत","country",79.358105,22.686852,110,"India","","IN"],
        ["Netherlands","country",5.6,52.2,108,null,"","NL"],
        ["Nederland","country",5.6,52.2,108,null,"","NL"],
        ["Mumbai","city",72.855043,19.018936,105,null,"Maharashtra, India","IN"],
        ["Bombay","city",72.855043,19.018936,105,null,"Maharashtra, India","IN"],
        ["Delhi","city",77.228058,28.671939,103,null,"India","IN"],
        ["Shenzhen","city",114.120177,22.554316,101,null,"Guangdong, China","CN"],
        ["深圳","city",114.120177,22.554316,101,"Shenzhen","Guangdong, China","CN"],
        ["Amsterdam","city",4.914694,52.351915,100,null,"Noord-Holland, Netherlands","NL"],
        ["Bavaria","region",11.3966,49.0056,94,null,"Germany","DE"],
        ["Bayern","region",11.3966,49.0056,94,null,"Germany","DE"],
        ["Delhi","region",77.0856,28.69,94,null,"India","IN"],
        ["Gurugram","city",77.019991,28.450006,92,null,"Haryana, India","IN"],
        ["Gurgaon","city",77.019991,28.450006,92,null,"Haryana, India","IN"],
        ["Zandvoort","city",4.53,52.37,84,null,"Noord-Holland, Netherlands","NL"],
        ["short"],
        "not an item"
    ],"future":{"x":1}}"""

    private val index = WorldIndex.parse(json)

    @Test
    fun `places and their other names`() {
        assertEquals(17, index.size)
        assertEquals(10, index.places)
    }

    @Test
    fun `a city by its old name`() {
        val hit = index.search("Gurgaon", near = null).first()
        assertEquals("Gurugram", hit.name)
        assertEquals("Gurgaon", hit.matchedName)
        assertEquals("city", hit.kind)
        assertEquals("Haryana, India", hit.detail)
        assertEquals("IN", index.country(hit))
        assertEquals(false, hit.online)
    }

    @Test
    fun `local script, typos and other languages`() {
        assertEquals("Shenzhen", index.search("深圳", near = null).first().name)
        assertEquals("Shenzhen", index.search("Shenzen", near = null).first().name)
        assertEquals("Amsterdam", index.search("amsterdm", near = null).first().name)
        assertEquals("Bavaria", index.search("Bayern", near = null).first().name)
        assertEquals("Mumbai", index.search("Bombay", near = null).first().name)
        val india = index.search("भारत", near = null).first()
        assertEquals("India", india.name)
        assertEquals("country", india.kind)
        assertNull(india.detail)
    }

    @Test
    fun `nearby place of the same name first`() {
        // "Delhi" is a city and a region; both are found.
        val hits = index.search("Delhi", near = LngLat(77.2, 28.6))
        assertEquals(setOf("city", "region"), hits.filter { it.name == "Delhi" }.map { it.kind }.toSet())
        assertTrue(index.search("d", near = null).isEmpty())
    }

    @Test
    fun `world hits come after local ones, only where no region covers them`() {
        val local = listOf(
            PlaceHit("Amsterdam Centraal", "station", 4.900, 52.378, 85, 1200.0),
            PlaceHit("Amsterdam", "city", 4.8936, 52.3728, 100, 800.0),
        )
        val world = index.search("Amsterdam", near = LngLat(4.9, 52.37)) + index.search("Delhi", near = null)
        // The Amsterdam region pack covers Amsterdam: no world duplicate; Delhi is not covered.
        val covered = { p: LngLat -> p.lon in 4.7..5.1 && p.lat in 52.27..52.46 }
        val merged = WorldSearch.merge(local, world, covered)
        assertEquals(local, merged.take(2))
        assertEquals(listOf("Delhi", "Delhi"), merged.drop(2).map { it.name })

        // Not covered, but a local hit of the same name is nearby: the same place.
        val merged2 = WorldSearch.merge(local, world, covered = { false })
        assertEquals(0, merged2.drop(2).count { it.name == "Amsterdam" })

        // No local index at all (nothing downloaded, Private mode): world hits alone.
        val alone = WorldSearch.merge(emptyList(), index.search("Shenzhen", near = null), covered = { false })
        assertEquals("Shenzhen", alone.first().name)
        assertEquals("Guangdong, China", alone.first().detail)
        assertEquals(2, WorldSearch.merge(emptyList(), world, { false }, maxWorld = 2).size)
    }

    @Test
    fun `a country or state is kept when its centre lies in a downloaded region`() {
        // A Dutch province pack whose box holds the Netherlands' centre point (5.6, 52.2) and Amsterdam.
        val covered = { p: LngLat -> p.lon in 4.4..6.0 && p.lat in 52.0..52.6 }
        val world = index.search("Netherlands", near = null) + index.search("Amsterdam", near = null)
        val merged = WorldSearch.merge(emptyList(), world, covered)
        assertEquals(listOf("Netherlands"), merged.map { it.name })
        assertEquals("country", merged.single().kind)
        // A state likewise: Bavaria's centre in a Bavarian city pack's box stays listed.
        val bavaria = WorldSearch.merge(emptyList(), index.search("Bayern", near = null), covered = { true })
        assertEquals(listOf("region"), bavaria.map { it.kind })
        // Towns and cities inside a downloaded region are its index's to answer.
        assertTrue(WorldSearch.merge(emptyList(), index.search("Zandvoort", near = null), covered = { true }).isEmpty())
        assertEquals(setOf("city", "town"), WorldSearch.COVERED_KINDS)
    }

    @Test
    fun `kind labels`() {
        assertEquals("Country", WorldIndex.KIND_LABEL["country"])
        assertEquals("Region", WorldIndex.KIND_LABEL["region"])
        assertEquals("City", WorldIndex.KIND_LABEL["city"])
        // The result list reads PlaceIndex's labels: world kinds are there too.
        for ((kind, label) in WorldIndex.KIND_LABEL) assertEquals(label, PlaceIndex.KIND_LABEL[kind])
    }

    @Test
    fun `the bundled index is read once`() = runBlocking {
        val loads = AtomicInteger()
        val search = WorldSearch({ loads.incrementAndGet(); WorldIndex.parse(json) })
        val results = (1..5).map { async { search.search("Amsterdam", near = null) } }.awaitAll()
        assertTrue(results.all { it.first().name == "Amsterdam" })
        assertEquals(1, loads.get())
    }

    @Test
    fun `no bundled index, no world hits`() = runBlocking {
        val search = WorldSearch(MemoryFiles(emptyMap()), WorldBase.NONE)
        assertNull(search.index())
        assertTrue(search.search("Amsterdam", near = null).isEmpty())
    }

    @Test
    fun `loads from the bundled files`() = runBlocking {
        val bytes = json.toByteArray()
        val files = MemoryFiles(
            mapOf(
                "world/world-base.json" to worldManifest("1", mapOf("world-search.json" to ("search" to bytes))).toByteArray(),
                "world/world-search.json" to bytes,
            ),
        )
        val world = WorldBase.detect(files)
        val hits = WorldSearch(files, world).search("Bayern", near = null)
        assertEquals("Bavaria", hits.first().name)
        assertEquals("region", hits.first().kind)
    }
}
