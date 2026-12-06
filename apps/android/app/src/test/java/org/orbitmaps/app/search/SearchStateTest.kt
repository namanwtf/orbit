package org.orbitmaps.app.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.OnlineSearchState
import org.orbitmaps.app.ui.noMatchesShown
import java.io.File

/**
 * What the search list says while typing: never "No matches offline" before the phone has
 * answered (the first search in a big region waits for its place index), and a place picked
 * from the list is not covered again by online hits that arrive late.
 */
class SearchStateTest {
    private val root: File = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }

    private fun source(path: String) = File(root, path).readText()

    /** The body of the function starting at [signature] (to its closing brace at the same indent). */
    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        val indent = text.lastIndexOf('\n', start).let { start - it - 1 }
        val end = text.indexOf("\n" + " ".repeat(indent) + "}", start)
        return text.substring(start, end)
    }

    @Test
    fun noMatchesWaitsUntilThePhoneHasAnswered() {
        // Typing "Vondelpark" while Amsterdam's index is still being read: nothing yet, not "No matches".
        assertFalse(noMatchesShown("Vondelpark", searching = true, hasRegion = true, onlineState = OnlineSearchState.OFF))
        // Answered with nothing: now it says so.
        assertTrue(noMatchesShown("Vondelpak", searching = false, hasRegion = true, onlineState = OnlineSearchState.OFF))
        assertTrue(noMatchesShown("Vondelpak", searching = false, hasRegion = true, onlineState = OnlineSearchState.OFFERED))
        // Unchanged otherwise: one letter, or no region and nothing online.
        assertFalse(noMatchesShown("V", searching = false, hasRegion = true, onlineState = OnlineSearchState.OFF))
        assertFalse(noMatchesShown("Vondelpak", searching = false, hasRegion = false, onlineState = OnlineSearchState.OFF))
        assertTrue(noMatchesShown("Vondelpak", searching = false, hasRegion = false, onlineState = OnlineSearchState.FAILED))
    }

    @Test
    fun theSearchingFlagFollowsEveryAnswerOfTheQuery() {
        val vm = source("AppViewModel.kt")
        val setQuery = body(vm, "fun setQuery(")
        // Raised before the search starts, and every way the phone answers clears it.
        assertTrue(setQuery.contains("_searching.value = true"))
        assertFalse("results published without clearing the flag", setQuery.contains("_results.value ="))
        assertTrue(body(vm, "private fun showOffline(").contains("_searching.value = false"))
        // A query from a link waits for the indexes: it is "searching" meanwhile, not "No matches".
        val link = body(vm, "private fun showLink(")
        assertTrue(link.indexOf("_searching.value = true") > link.indexOf("_query.value = target.query"))
        assertTrue(body(source("ui/MainScreen.kt"), "private fun ColumnScope.SearchExtras(").contains("noMatchesShown(query, searching, hasRegion, onlineState)"))
    }

    @Test
    fun pickingAPlaceStopsTheSearchStillRunning() {
        val vm = source("AppViewModel.kt")
        val clear = body(vm, "private fun clearSearch(")
        assertTrue(clear.contains("searchJob?.cancel()"))
        assertTrue(clear.contains("_onlineSearch.value = OnlineSearchState.OFF"))
        // A search result, a map tap or a link opens a card; Directions picks a destination; a stop is picked.
        for (f in listOf("fun showPlace(", "fun choose(", "private fun takeStopPick(")) {
            val b = body(vm, f)
            assertTrue(f, b.contains("clearSearch()"))
            assertFalse(f, b.contains("_results.value = emptyList()"))
        }
    }
}
