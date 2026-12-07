package org.orbitmaps.app.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LinkQueryTest {
    @Test
    fun aQueryFromALinkStaysMarkedUntilAnotherQuery() {
        val q = LinkQuery()
        assertFalse(q.fromLink("Vondelpark"))
        q.opened("Joe's place")
        assertTrue(q.fromLink("Joe's place"))
        // Asked again (a region finished reading): still from the link.
        assertTrue(q.fromLink("Joe's place"))
        // The user edits it: a typed query from now on, even if typed back.
        assertFalse(q.fromLink("Joe's plac"))
        assertFalse(q.fromLink("Joe's place"))
        q.opened("Lunch")
        assertFalse(q.fromLink(""))
        assertFalse(q.fromLink("Lunch"))
    }

    /** The view model's search offers online search for a link query instead of sending it. */
    @Test
    fun theSearchWiringNeverSendsALinkQueryUnasked() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val vm = File(root, "org/orbitmaps/app/AppViewModel.kt").readText()
        val setQuery = vm.substringAfter("fun setQuery(q: String) {").substringBefore("\n    }\n")
        assertTrue(setQuery.contains("val fromLink = linkQuery.fromLink(q)"))
        assertTrue(setQuery.contains("if (fromLink || OnlineSearchPolicy.onTapOnly("))
        val offerAt = setQuery.indexOf("if (fromLink || OnlineSearchPolicy.onTapOnly(")
        assertTrue(offerAt in 0 until setQuery.indexOf("fetchOnline("))
        val linkSearch = vm.substringAfter("is LinkTarget.Search -> {\n                target.near")
        assertTrue(linkSearch.indexOf("linkQuery.opened(target.query)") in 0 until linkSearch.indexOf("search = ::setQuery"))
    }
}
