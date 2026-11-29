package org.orbitmaps.search

import java.io.File

object Fixtures {
    val fixture: SearchIndex by lazy {
        javaClass.getResourceAsStream("/fixture-index.json")!!.reader(Charsets.UTF_8).use { SearchIndex.read(it) }
    }

    private val repoRoot: File = File(System.getProperty("orbit.repoRoot") ?: "../..")

    /** Directory with real pack indexes (<region>.json), or null when none were built. */
    val dataDir: File? by lazy {
        val dir = System.getProperty("orbit.searchData")?.let(::File) ?: File(repoRoot, "infra/data/search")
        dir.takeIf { d -> d.isDirectory && regionFiles(d).isNotEmpty() }
    }

    fun regionFiles(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") && !f.name.endsWith("-features.json") }
            ?.sortedBy { it.name }.orEmpty()

    fun benchmarkFile(): File =
        File(System.getProperty("orbit.benchmark") ?: "benchmark/queries.json")

    class Case(val region: String, val query: String, val expect: List<String>, val near: LngLat?)

    @Suppress("UNCHECKED_CAST")
    fun benchmark(): List<Case> {
        val root = benchmarkFile().reader(Charsets.UTF_8).use { JsonReader(it).nextValue() } as Map<String, Any?>
        val regions = root["regions"] as Map<String, Map<String, Any?>>
        return (root["queries"] as List<Map<String, Any?>>).map { q ->
            val region = q["region"] as String
            val near = (q["near"] ?: regions[region]?.get("near")) as List<Double>?
            Case(region, q["q"] as String, q["expect"] as List<String>, near?.let { LngLat(it[0], it[1]) })
        }
    }

    /** A hit satisfies an expected name when its main or matched name is it, or starts with it. */
    fun satisfies(hit: SearchHit, expected: String): Boolean {
        val want = TextNormalizer.normalize(expected)
        return listOfNotNull(hit.name, hit.matchedName).any {
            val got = TextNormalizer.normalize(it)
            got == want || got.startsWith("$want ")
        }
    }
}
