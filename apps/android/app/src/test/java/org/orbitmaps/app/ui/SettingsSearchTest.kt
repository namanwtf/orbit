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
}
