package org.orbitmaps.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val voice = listOf("Voice guidance", "spoken", "directions", "audio", "sound")

    @Test
    fun blankQueryMatchesEverything() {
        assertTrue(SettingsSearch.matches("", voice))
        assertTrue(SettingsSearch.matches("   ", voice))
    }

    @Test
    fun matchIsCaseInsensitiveAndOnSubstrings() {
        assertTrue(SettingsSearch.matches("VOICE", voice))
        assertTrue(SettingsSearch.matches("gui", voice))
        assertTrue(SettingsSearch.matches("sound", voice))
    }

    @Test
    fun captionKeywordsAreSearchable() {
        // "spoken" is only in the caption keywords, not the label.
        assertTrue(SettingsSearch.matches("spoken", voice))
    }

    @Test
    fun everyTokenMustMatch() {
        assertTrue(SettingsSearch.matches("voice sound", voice))
        assertFalse(SettingsSearch.matches("voice tiles", voice))
    }

    @Test
    fun extraWhitespaceBetweenTokensIsIgnored() {
        assertTrue(SettingsSearch.matches("  voice   sound  ", voice))
    }

    @Test
    fun noMatchReturnsFalse() {
        assertFalse(SettingsSearch.matches("battery", voice))
    }

    // The server controls moved into the Advanced group but keep their search terms,
    // so a search still reaches them wherever they now live.
    private val routingServer = listOf("Online routing server", "valhalla", "server", "routing", "route")
    private val packServer = listOf("Pack server", "region", "packs", "download", "offline", "maps", "source")
    private val glyphs = listOf("Label glyphs", "fonts", "scripts", "glyphs", "advanced", "text")

    @Test
    fun advancedServerTermsStillMatch() {
        assertTrue(SettingsSearch.matches("valhalla", routingServer))
        assertTrue(SettingsSearch.matches("pack server", packServer))
        assertTrue(SettingsSearch.matches("glyphs", glyphs))
    }

    @Test
    fun searchingCurrencyFindsTheVehicleRow() {
        // The terms of the "Vehicle and trips" row, read from the screen's source.
        val src = listOf(java.io.File("src/main/java/org/orbitmaps/app/ui/SettingsScreen.kt"), java.io.File("app/src/main/java/org/orbitmaps/app/ui/SettingsScreen.kt"))
            .first { it.isFile }.readText()
        val line = src.lines().first { it.contains("SettingsEntry(listOf(\"Vehicle\"") }
        val terms = Regex("\"([^\"]*)\"").findAll(line.substringBefore("))")).map { it.groupValues[1] }.toList()
        assertTrue(SettingsSearch.matches("currency", terms))
        assertTrue(SettingsSearch.matches("currency symbol", terms))
    }
}
