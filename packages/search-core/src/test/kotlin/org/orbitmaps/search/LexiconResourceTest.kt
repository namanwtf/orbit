package org.orbitmaps.search

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The word lists load wherever the classes end up: the Android release build moves and renames
 * them (R8), so the resources are looked up by absolute path, never relative to a class.
 */
class LexiconResourceTest {
    @Test
    fun theLexiconIsFoundFromAClassInAnotherPackage() {
        assertTrue(Lexicon.RESOURCE.startsWith("/"), "absolute path")
        // A class outside org.orbitmaps.search, as a shrunk Lexicon is: the lookup still finds the file.
        assertNotNull(Unit::class.java.getResourceAsStream(Lexicon.RESOURCE)).close()
        assertNotNull(Unit::class.java.getResourceAsStream("/org/orbitmaps/search/translit.tsv")).close()
    }

    @Test
    fun aliasesAndCategoriesAreLoaded() {
        assertTrue(Lexicon.ALIASES.containsKey("cp"), "cp stands for connaught place")
        assertTrue(Lexicon.CATEGORIES.any { c -> c.words?.contains("wework") == true }, "the coworking category")
    }
}
