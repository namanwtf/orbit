package org.orbitmaps.app.car

import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.map.Basemap
import org.orbitmaps.app.settings.OnlineAccess
import org.orbitmaps.app.settings.OrbitSettings
import org.orbitmaps.app.settings.ThemeMode
import org.orbitmaps.app.theme.ThemeClock
import org.orbitmaps.app.theme.ThemeResolver
import org.orbitmaps.app.ui.Onboarding

/**
 * The car map's style decisions (pure): which online tiles it may use, dark
 * or light, what in the settings makes it choose again, and when it next
 * looks at the sun. [CarEnv] restyles while the car screen is in front.
 */
object CarStyleRules {
    /**
     * What in the app's settings and first-run state goes into the car map's
     * style: the car restyles at once when it changes (Private mode, the
     * online map's address, the first-run screen closed, theme, glyph URL,
     * active region), and not for anything else. The glyph URL is the one the
     * map may use ([OnlineAccess.userGlyphs]: none in Private mode).
     */
    data class Inputs(val tiles: String?, val theme: ThemeMode, val glyphsUrl: String, val activeRegion: String?)

    fun inputs(s: OrbitSettings, onboardingSeen: Boolean): Inputs = Inputs(tiles(s, onboardingSeen), s.theme, OnlineAccess.userGlyphs(s), s.activeRegion)

    /**
     * Online tiles the car map may use: as on the phone, none in Private mode
     * and none until the first-run screen was finished or skipped
     * ([Onboarding.mapTiles]).
     */
    fun tiles(s: OrbitSettings, onboardingSeen: Boolean): String? = Onboarding.mapTiles(OnlineAccess.of(s).tiles, onboardingSeen)

    /**
     * Dark or light on the car screen: the phone's choice ([ThemeResolver]),
     * except that on the car screen the car's night mode always wins so the
     * display doesn't glare (a forced Day is dark while the car says night).
     * A forced Night stays dark.
     */
    fun isDark(mode: ThemeMode, carDark: Boolean, nowMs: Long, position: LngLat?): Boolean =
        carDark || ThemeResolver.isDark(mode, carDark, nowMs, position)

    /**
     * How long until the style is chosen again on its own: with Auto, just
     * after the next sunrise or sunset at [position] (within the phone's
     * theme clock bounds, [ThemeClock.sleepMs]); otherwise [FALLBACK_MS], which
     * only picks up regions downloaded meanwhile. Settings and the car's
     * day/night restyle at once in any case.
     */
    fun nextRestyleMs(mode: ThemeMode, nowMs: Long, position: LngLat?): Long =
        if (mode == ThemeMode.AUTO) ThemeClock.sleepMs(nowMs, position) else FALLBACK_MS

    const val FALLBACK_MS = 15 * 60 * 1000L

    /**
     * The [loaded] style without its online map when that map may not be
     * used now ([allowedTiles]: Private mode was turned on, the first-run
     * screen is open, or the address changed while the car screen was in the
     * background); null when nothing has to change. Synchronous, so it is set
     * before the map starts again. The map draws from the basemap's inputs
     * only; the subtype ([Basemap.None]) is for the phone's credit line.
     */
    fun withoutStaleOnline(loaded: CarStyle?, allowedTiles: String?): CarStyle? {
        val online = loaded?.basemap?.inputs?.onlineTiles ?: return null
        if (online == allowedTiles) return null
        return loaded.copy(basemap = Basemap.None(loaded.basemap.inputs.copy(onlineTiles = null)))
    }
}
