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

    @Test
    fun firstStartCardPicksTheMostUrgentCard() {
        fun mode(downloading: Boolean = false, failed: Boolean = false, notFinished: Boolean = false, welcomeDone: Boolean = true) =
            FirstStartMode.of(downloading, failed, notFinished, welcomeDone)
        assertEquals(FirstStartMode.WELCOME, mode(welcomeDone = false))
        assertEquals(FirstStartMode.START, mode())
        assertEquals(FirstStartMode.NOT_FINISHED, mode(notFinished = true, welcomeDone = false))
        assertEquals(FirstStartMode.FAILED, mode(failed = true, notFinished = true))
        // A running download wins over an older failure: its progress is what matters now.
        assertEquals(FirstStartMode.DOWNLOADING, mode(downloading = true, failed = true, notFinished = true, welcomeDone = false))
    }

    @Test
    fun theStartCardTracksWhetherTheMapIsActuallyDrawing() {
        fun mode(downloading: Boolean = false, failed: Boolean = false, welcomeDone: Boolean = true, worldMap: Boolean = true) =
            FirstStartMode.of(downloading, failed, notFinished = false, welcomeDone = welcomeDone, worldMap = worldMap)
        // worldMap is the real render state (online tiles actually on screen): no nudge over a drawn map.
        assertEquals(FirstStartMode.NONE, mode())
        // The welcome (with the Private mode switch) and download states still show.
        assertEquals(FirstStartMode.WELCOME, mode(welcomeDone = false))
        assertEquals(FirstStartMode.DOWNLOADING, mode(downloading = true))
        assertEquals(FirstStartMode.FAILED, mode(failed = true))
        // Online map not drawing (Private mode, or configured but unreachable so tiles never render):
        // the "Download a region to start" nudge shows, not merely when online is unconfigured.
        assertEquals(FirstStartMode.START, mode(worldMap = false))
    }
}
