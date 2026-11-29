package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.orbitmaps.app.Screen

class FirstRunTest {
    @Test
    fun exactlyOneScreenHostsTheDownloadPrompt() {
        // The main screen shows it on the map (Retry on the first-start card) and over Settings;
        // Offline regions shows its own, so the dialog never appears twice.
        assertEquals(
            mapOf(Screen.MAP to true, Screen.PACKS to false, Screen.SETTINGS to true),
            Screen.entries.associateWith { mainHostsDownloadPrompt(it) },
        )
    }
}
