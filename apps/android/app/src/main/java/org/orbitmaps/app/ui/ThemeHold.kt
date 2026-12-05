package org.orbitmaps.app.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.orbitmaps.app.map.MapTheme

/**
 * An atomic day/night switch. A new map style takes a moment to load and
 * draw; switching the panels at once would put night glass over a day map
 * (or over nothing). So while the new style loads, the screen keeps a still
 * of the old map and the panels keep the old theme ([held]); once the new
 * map has drawn, both change in the same frame and the still fades out.
 */
@Stable
class ThemeHold {
    /** The theme the panels keep while the map loads the new one; null when nothing is held. */
    var held: MapTheme? by mutableStateOf(null)
}

/** The rules of [ThemeHold]; pure, so they are unit-tested (ThemeSwitchTest). */
object ThemeSwitch {
    /** The longest the old look is held when the new map is slow to draw (online tiles on a slow network). */
    const val MAX_HOLD_MS = 1_500L

    /** How long the map still may take to be read back before the switch goes ahead without one. */
    const val STILL_MS = 250L

    /** The theme the panels draw in. */
    fun ui(wanted: MapTheme, held: MapTheme?): MapTheme = held ?: wanted

    /**
     * Whether a style change from [from] to [to] is held behind a still of the
     * map: only a real theme change over a drawn map that is on screen (not
     * under a full page such as Settings, where nothing would flash).
     */
    fun holds(from: MapTheme?, to: MapTheme, mapReady: Boolean, mapOnScreen: Boolean): Boolean =
        from != null && from != to && mapReady && mapOnScreen
}
