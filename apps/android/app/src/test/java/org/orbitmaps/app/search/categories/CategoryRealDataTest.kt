package org.orbitmaps.app.search.categories

import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.RoadFeatures
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.search.PlaceIndex
import java.io.File

/**
 * Category search on a real region's indexes, when given (skipped otherwise):
 *
 *     ORBIT_SEARCH_INDEX=infra/data/search/amsterdam.json \
 *     ORBIT_FEATURES_INDEX=infra/data/search/amsterdam-features.json \
 *     ORBIT_SEARCH_NEAR=4.8952,52.3702 ./gradlew testDebugUnitTest --tests '*CategoryRealDataTest*'
 *
 * Prints what each chip finds and how long it takes; works with packs built
 * before the "tags" section (only Fuel, EV charging, Parking, Food and
 * Hospital are answered then).
 */
class CategoryRealDataTest {
    @Test
    fun chipsOnARealRegion() {
        val search = System.getenv("ORBIT_SEARCH_INDEX")?.let(::File)
        assumeTrue("ORBIT_SEARCH_INDEX not set", search != null && search.isFile)
        val idx = PlaceIndex.read(search!!)
        val feats = System.getenv("ORBIT_FEATURES_INDEX")?.let(::File)?.takeIf { it.isFile }?.let { RoadFeatures.parse(it.readText()) } ?: RoadFeatures.EMPTY
        val near = System.getenv("ORBIT_SEARCH_NEAR")?.split(',')?.map { it.trim().toDouble() }?.let { LngLat(it[0], it[1]) }
            ?: LngLat(idx.categories.lons.average(), idx.categories.lats.average())
        val t0 = System.nanoTime()
        val places = CategoryPlaces.build(idx.categories, feats.all)
        println("[category-real] ${search.name}: ${idx.size} entries, tags=${idx.categories.tagged}, ${places.size} category places (built in ${(System.nanoTime() - t0) / 1_000_000} ms)")
        for (cat in SearchCategory.entries) {
            if (!places.available(cat)) {
                println("[category-real]   ${cat.label}: not in this pack")
                continue
            }
            val t = System.nanoTime()
            val hits = places.nearest(cat, near, 3)
            val ms = (System.nanoTime() - t) / 1e6
            println("[category-real]   ${cat.label}: ${places.count(cat)} places, nearest ${"%.2f".format(ms)} ms: " +
                hits.joinToString { "${it.place.name} (${it.distanceM.toInt()} m ${Compass.point(it.bearingDeg)})" })
            assertTrue(ms < 50)
        }
    }
}
