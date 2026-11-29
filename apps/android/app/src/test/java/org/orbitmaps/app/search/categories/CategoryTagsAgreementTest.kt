package org.orbitmaps.app.search.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The search-index builder (infra/scripts/build_search_index.py) writes only
 * the OSM tags in its CATEGORY_TAGS to the index's `"tags"` section; the chips
 * read [SearchCategory.tags]. Both lists must be the same: a tag the builder
 * leaves out makes a chip miss places, a tag no chip reads makes every pack
 * bigger. infra/scripts/test_build_search_index.py checks the same from the
 * other side.
 */
class CategoryTagsAgreementTest {
    private val builder = File("../../../infra/scripts/build_search_index.py")

    private fun builderTags(): Set<String> {
        val src = builder.readText()
        val start = src.indexOf("CATEGORY_TAGS = (")
        assertTrue("CATEGORY_TAGS not found in $builder", start >= 0)
        val body = src.substring(start, src.indexOf(')', start))
        return Regex("\"([a-z_]+=[a-z_]+)\"").findAll(body).map { it.groupValues[1] }.toSet()
    }

    @Test
    fun builderWritesExactlyTheChipsTags() {
        assertTrue("run from apps/android/app: $builder", builder.isFile)
        val app = SearchCategory.entries.flatMap { it.tags }.toSet()
        assertEquals(app.sorted(), builderTags().sorted())
    }

    @Test
    fun everyTagIsKeyEqualsValue() {
        for (c in SearchCategory.entries) {
            assertTrue(c.label, c.tags.isNotEmpty())
            for (t in c.tags) assertTrue(t, Regex("[a-z_]+=[a-z_]+").matches(t))
        }
    }
}
