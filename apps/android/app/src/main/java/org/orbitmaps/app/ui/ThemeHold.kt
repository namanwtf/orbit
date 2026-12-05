package org.orbitmaps.app.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.orbitmaps.app.map.MapTheme

/**
 * One day/night state for the whole screen. A new map style takes a moment
 * to load; switching the panels (and the status bar icons) at once would put
 * night panels over a day map that is still on screen. So while the new
 * style loads, the panels keep the old theme ([held]); once the new style
 * has loaded they switch with the map, or at the latest after
 * [ThemeSwitch.MAX_HOLD_MS]. Only the panels wait: the map is never covered.
 */
@Stable
class ThemeHold {
    /** The theme the panels keep while the map loads the new one; null when nothing is held. */
    var held: MapTheme? by mutableStateOf(null)
}

/** The rules of [ThemeHold]; pure, so they are unit-tested (ThemeSwitchTest). */
object ThemeSwitch {
    /**
     * The longest the old look is held when the new style is slow to load. Long enough for a slow
     * phone mid-drive, so the panels and the map do not show different themes; a fast phone
     * releases as soon as the style has loaded.
     */
    const val MAX_HOLD_MS = 4_000L

    /** The theme the panels and the system bars draw in. */
    fun ui(wanted: MapTheme, held: MapTheme?): MapTheme = held ?: wanted

    /** Whether the panels and the system bars are in the night look. */
    fun isNight(wanted: MapTheme, held: MapTheme?): Boolean = ui(wanted, held) == MapTheme.NIGHT

    /**
     * Whether a style change from [from] to [to] holds the panels' old theme:
     * only a real theme change over a loaded map that is on screen (not under
     * a full page such as Settings, which switches at once with nothing
     * behind it to mismatch).
     */
    fun holds(from: MapTheme?, to: MapTheme, mapReady: Boolean, mapOnScreen: Boolean): Boolean =
        from != null && from != to && mapReady && mapOnScreen

    /**
     * The theme the panels hold for a switch away from [from] while [current]
     * is already held: a second switch before the first has landed keeps the
     * look still on screen rather than jumping to the in-between theme.
     */
    fun heldFor(from: MapTheme, current: MapTheme?): MapTheme = current ?: from

    /**
     * The theme the map has loaded once a style request (map/MapController.setStyle) has returned:
     * the one a load [reported] during the request (MapLibre can load a style before setStyle
     * returns); else nothing yet when a new style [reloads]; else [shown], since a request that
     * keeps the style (a region or tiles change, same theme and glyphs) gets no load report.
     */
    fun loadedAfterRequest(shown: MapTheme?, reloads: Boolean, reported: MapTheme?): MapTheme? =
        reported ?: if (reloads) null else shown

    /** Whether the hold may end: the map has loaded the theme it was asked for, or the cap has passed. */
    fun releases(wanted: MapTheme?, loaded: MapTheme?, elapsedMs: Long, capMs: Long = MAX_HOLD_MS): Boolean =
        (wanted != null && loaded == wanted) || elapsedMs >= capMs

    /**
     * Waits until [states] (the wanted theme and the last loaded one) shows the
     * wanted style loaded, or [capMs] has passed, whichever comes first.
     * Returns true when the style loaded in time, false when the cap fired.
     */
    suspend fun awaitRelease(states: Flow<Pair<MapTheme?, MapTheme?>>, capMs: Long = MAX_HOLD_MS): Boolean =
        withTimeoutOrNull(capMs) { states.first { (wanted, loaded) -> releases(wanted, loaded, elapsedMs = 0, capMs = capMs) } } != null
}
