package org.orbitmaps.search

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Checks the output of infra/scripts/build_search_index.py on
 * src/test/resources/sample.geojsonseq (Gradle's `sampleIndex` task writes it
 * when python3 is available; skipped otherwise): the v3 format stays
 * readable by v1 clients, and the variants it writes search as one place.
 */
class BuilderOutputTest {
    private val file = System.getProperty("orbit.builderOutput")?.let(::File)?.takeIf { it.isFile }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun formatIsBackwardCompatible() {
        val f = file ?: return println("[builder-output] no builder output — skipped (needs python3)")
        val root = f.reader(Charsets.UTF_8).use { JsonReader(it).nextValue() } as Map<String, Any?>
        assertEquals(3.0, root["v"])
        assertEquals("sample", root["region"])
        val items = root["items"] as List<List<Any?>>
        assertTrue(items.isNotEmpty())
        for (row in items) {
            // apps/web reads [name, kind, lon, lat, rank] and ignores the rest:
            // [.., latin?, details?] where latin is a string and details an object
            assertTrue(row.size in 5..7, "row $row")
            assertTrue(row[0] is String && row[1] is String && row[2] is Double && row[3] is Double && row[4] is Double, "row $row")
            if (row.size == 7) assertTrue(row[5] is String && row[6] is Map<*, *>, "row $row")
            if (row.size == 6) assertTrue(row[5] is String || row[5] is Map<*, *>, "row $row")
            if (row.size >= 6 && row[5] is String) {
                val name = row[0] as String
                assertTrue(Transliterator.default.handles(name), "Latin form only for non-Latin names: $row")
                // the Python and Kotlin transliterators agree
                val kotlin = Transliterator.default.transliterate(name).split(' ').filter { it.isNotEmpty() }
                    .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                assertEquals(kotlin, row[5], "Latin form of $name")
            }
        }
        val ranks = items.map { (it[4] as Double) }
        assertEquals(ranks.sortedDescending(), ranks, "items sorted by rank")
        val names = items.map { it[0] as String }
        assertTrue("Gate" !in names, "unclassified features are dropped")
        assertTrue(names.none { it.length > 80 })
        assertEquals(listOf("Nai Dilli"), items.filter { it[0] == "नई दिल्ली" }.map { it[5] })
        assertEquals(listOf("Kofeynya"), items.filter { it[0] == "Кофейня" }.map { it[5] })
        // a place's main name comes before its variants (same kind and coordinates)
        val firstByPlace = LinkedHashMap<String, String>()
        for (row in items) firstByPlace.putIfAbsent("${row[1]}|${row[2]}|${row[3]}", row[0] as String)
        assertEquals("Dam Square", firstByPlace.entries.first { it.value.startsWith("Dam") }.value)
        assertTrue("Gurugram" in firstByPlace.values && "Gurgaon" !in firstByPlace.values)
    }

    @Test
    fun variantsSearchAsOnePlace() {
        val f = file ?: return
        val idx = f.reader(Charsets.UTF_8).use { SearchIndex.read(it) }
        fun first(q: String) = idx.search(q, null, 3).firstOrNull()
        assertEquals("Gurugram", first("gurgaon")?.name)
        assertEquals("Gurgaon", first("gurgaon")?.matchedName)
        assertEquals("New Delhi", first("dilli")?.name)
        assertEquals("New Delhi", first("नई दिल्ली")?.name)
        assertEquals("Connaught Place", first("rajiv chowk")?.name)
        assertEquals("Jomo Kenyatta International Airport", first("jkia")?.name)
        assertEquals("Jomo Kenyatta International Airport", first("nairobi airport")?.name)
        assertEquals("Red Square", first("krasnaya ploshchad")?.name)
        assertEquals("Acropolis of Athens", first("akropoli")?.name)
        assertEquals("Tokyo Station", first("東京")?.name)
        assertEquals("Кофейня", first("kofeynya")?.name)
        val dam = first("dam")
        assertEquals("Dam Square", dam?.name)
        assertNull(dam?.matchedName, "the main name matched too")
        assertEquals(1, idx.search("prinsengracht", null, 5).count { it.name == "Prinsengracht" }, "road pieces collapse")
    }
}
