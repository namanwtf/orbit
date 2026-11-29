package org.orbitmaps.search

import java.util.Locale
import kotlin.test.Test

/**
 * Developer probe: prints the results for ad-hoc queries against the real
 * pack indexes (or the fixture). Does nothing unless queries are given:
 *
 *   ./gradlew test --tests '*QueryProbe*' -Porbit.query="dam sq|rijksmusem" -Porbit.near=4.8952,52.3702
 */
class QueryProbeTest {
    @Test
    fun probe() {
        val queries = System.getProperty("orbit.query")?.split('|')?.filter { it.isNotBlank() } ?: return
        val near = System.getProperty("orbit.near")?.split(',')?.map { it.trim().toDouble() }?.let { LngLat(it[0], it[1]) }
        val b = SearchIndex.Builder()
        val dir = Fixtures.dataDir
        if (dir != null) Fixtures.regionFiles(dir).forEach { b.addJson(it.reader(Charsets.UTF_8)) }
        else b.addJson(javaClass.getResourceAsStream("/fixture-index.json")!!.reader(Charsets.UTF_8))
        val index = b.build()
        for (q in queries) {
            println("[probe] \"$q\"")
            for (h in index.search(q, near, 8)) {
                println(
                    String.format(
                        Locale.ROOT, "    %7.1f  %-40s %-9s %s%s",
                        h.score, h.name, h.kind,
                        if (h.distanceM.isNaN()) "" else String.format(Locale.ROOT, "%.1f km", h.distanceM / 1000),
                        h.matchedName?.let { "  (matched: $it)" } ?: "",
                    ),
                )
            }
        }
    }
}
