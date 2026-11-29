package org.orbitmaps.app.search.categories

import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.cumulative
import org.orbitmaps.app.search.PlaceIndex
import java.util.Random

/**
 * Category search over ~100k entries (a big city's search index plus its road
 * features) on the JVM: each query well under 50 ms, so on a phone it stays
 * within a frame or two and the list appears as the chip is tapped.
 */
class CategoryBenchmarkTest {
    private val rnd = Random(42)
    private val centre = LngLat(77.2, 28.6)

    /** A synthetic pack index: 100k entries over a 60 × 60 km region, a tenth of them tagged. */
    private fun index(withTags: Boolean = true): PlaceIndex {
        val kinds = listOf("road", "shop", "food", "amenity", "office", "fuel", "hospital")
        val tags = listOf("amenity=fuel", "amenity=cafe", "amenity=restaurant", "amenity=toilets", "amenity=atm", "shop=supermarket", "amenity=pharmacy", "amenity=hospital", "healthcare=pharmacy", "atm=yes")
        val byTag = HashMap<String, MutableList<Int>>()
        val items = StringBuilder(8_000_000)
        for (i in 0 until N) {
            if (i > 0) items.append(',')
            val lon = centre.lon - 0.3 + rnd.nextDouble() * 0.6
            val lat = centre.lat - 0.27 + rnd.nextDouble() * 0.54
            items.append("[\"Place $i\",\"").append(kinds[i % kinds.size]).append("\",")
                .append("%.5f".format(java.util.Locale.ROOT, lon)).append(',').append("%.5f".format(java.util.Locale.ROOT, lat)).append(",30]")
            if (i % 10 == 0) byTag.getOrPut(tags[(i / 10) % tags.size]) { ArrayList() }.add(i)
        }
        val sb = StringBuilder(items.length + 1_000_000)
        sb.append("{\"v\":2,")
        // tags before the items, as infra/scripts/build_search_index.py writes them
        if (withTags) {
            sb.append("\"tags\":{")
            sb.append(byTag.entries.joinToString(",") { (t, ids) -> "\"$t\":[${ids.joinToString(",")}]" })
            sb.append("},")
        }
        sb.append("\"items\":[").append(items).append("]}")
        return PlaceIndex.parse(sb.toString())
    }

    @Test
    fun anOlderPackKeepsFewCandidates() {
        // Without "tags" only the kinds an older pack answers (food, hospital) are kept: 2 of 7 kinds here.
        val c = index(withTags = false).categories
        println("[category-bench] ${N} entries without tags -> ${c.size} candidates")
        assertTrue(!c.tagged)
        assertTrue("${c.size} candidates", c.size <= N * 2 / 7 + 1)
        val tagged = index().categories
        println("[category-bench] ${N} entries with tags -> ${tagged.size} candidates")
        assertTrue("${tagged.size} candidates", tagged.size <= N / 10 + 1)
    }

    private fun features(n: Int): List<RoadFeature> = List(n) {
        val kind = listOf("parking", "charging", "fuel", "camera")[it % 4]
        RoadFeature(kind, LngLat(centre.lon - 0.3 + rnd.nextDouble() * 0.6, centre.lat - 0.27 + rnd.nextDouble() * 0.54), "", "")
    }

    private inline fun bestMs(runs: Int, block: () -> Unit): Double {
        var best = Double.MAX_VALUE
        repeat(runs) {
            val t0 = System.nanoTime()
            block()
            best = minOf(best, (System.nanoTime() - t0) / 1e6)
        }
        return best
    }

    @Test
    fun queriesOver100kEntriesTakeUnder50ms() {
        val idx = index()
        val feats = features(20_000)
        val t0 = System.nanoTime()
        val places = CategoryPlaces.build(idx.categories, feats)
        val buildMs = (System.nanoTime() - t0) / 1e6
        println("[category-bench] ${idx.size} index entries + ${feats.size} features -> ${places.size} category places, built in ${"%.1f".format(buildMs)} ms")

        // A 40 km drive across the region, a vertex every ~20 m (2000 points).
        val line = (0..2_000).map { i ->
            val t = i / 2_000.0
            LngLat(centre.lon - 0.2 + 0.4 * t, centre.lat - 0.1 + 0.2 * t + 0.01 * kotlin.math.sin(t * 40))
        }
        val cum = cumulative(line)

        for (cat in SearchCategory.entries) {
            var nearby = 0
            var along = 0
            val nearMs = bestMs(5) { nearby = places.nearest(cat, centre).size }
            val alongMs = bestMs(5) { along = places.alongRoute(cat, line, cum, travelled = 2_000.0).size }
            println("[category-bench] ${cat.label}: ${places.count(cat)} places, nearest ${"%.2f".format(nearMs)} ms ($nearby), along route ${"%.2f".format(alongMs)} ms ($along)")
            assertTrue("${cat.label} nearest took $nearMs ms", nearMs < 50)
            assertTrue("${cat.label} along route took $alongMs ms", alongMs < 50)
        }
        // the categories with data found something
        assertTrue(places.nearest(SearchCategory.FUEL, centre).size == CategorySearch.NEARBY_LIMIT)
        assertTrue(places.alongRoute(SearchCategory.PARKING, line, cum, 0.0).isNotEmpty())
    }

    private companion object {
        const val N = 100_000
    }
}
