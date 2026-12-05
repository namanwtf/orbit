package org.orbitmaps.app.ui.theme

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.orbitmaps.app.map.MapTheme

/**
 * HUD tokens, matching apps/web/src/styles.css (night and day), including
 * the frosted-glass set (--glass, --glass-strong, --glass-edge, --glass-hi).
 *
 * Contrast (WCAG 2.2 AA, checked by OrbitContrastTest against the worst map
 * colour behind each frosted surface): [text] and [muted] are for text, the
 * `*Ink` colours for coloured text and small icons on panels, and the
 * `*Fill` colours for surfaces that carry white text or icons. The plain
 * [accent], [danger], [good] and [warning] stay for lines, rings, the route
 * and other large marks. The day [muted] and [turn] are a step darker than
 * the web tokens so they pass on the frosted day panels.
 */
@Immutable
data class OrbitColors(
    val night: Boolean,
    /** Opaque-ish surface for full pages and lists (Settings, Offline regions). */
    val panel: Color,
    val panelSolid: Color,
    val text: Color,
    val muted: Color,
    val line: Color,
    /** Frosted fill over a blurred map backdrop. */
    val glass: Color,
    /** Frosted fill when there is no blurred backdrop (in-drive HUD, API < 31): more opaque, still lets the map show through. */
    val glassSolid: Color,
    /** 1 dp rim of frosted surfaces. */
    val glassEdge: Color,
    /** Inner top highlight line of frosted surfaces. */
    val glassHighlight: Color,
    /** Inset surfaces on glass (unselected route cards, chips). */
    val inset: Color,
    /** Turn card: translucent green over the map. */
    val turn: Color,
    val accent: Color = Color(0xFF3B82F6),
    val accentDeep: Color = Color(0xFF2563EB),
    val turnText: Color = Color.White,
    val danger: Color = Color(0xFFEF4444),
    val warning: Color = Color(0xFFF59E0B),
    val good: Color = Color(0xFF22C55E),
    /** Accent as text or a small icon on panels, chips and tinted accent backgrounds. */
    val accentInk: Color = accent,
    val dangerInk: Color = danger,
    val goodInk: Color = good,
    val warningInk: Color = warning,
    /** Fill under white text or icons: primary buttons, the selected mode, strong tags. */
    val accentFill: Color = Color(0xFF2563EB),
    /** Lower end of the primary button gradient. */
    val accentFillDeep: Color = Color(0xFF1D4ED8),
    /** Fill under white text or icons: End, over the limit, speeding toward a camera. */
    val dangerFill: Color = Color(0xFFDC2626),
    /** Fill under white icons: the arrival check. */
    val goodFill: Color = Color(0xFF15803D),
    /**
     * The destination's colour on the map while navigating: the pin and the
     * thin straight line to it. Kept apart from the route blue and the
     * speeding red so the line never reads as the route or a warning.
     */
    val destination: Color = Color(0xFFFB7185),

    /**
     * A recorded or imported track's line on the map (map/TrackLine): a calm
     * violet, kept clear of the route blue, the destination rose and the
     * speeding red so a shown track never reads as the route or a warning.
     */
    val track: Color = Color(0xFFA78BFA),
)

val NightColors = OrbitColors(
    night = true,
    panel = Color(0xF0111827),
    panelSolid = Color(0xFF111827),
    text = Color(0xFFE5EDFF),
    muted = Color(0xFF94A3B8),
    line = Color(0x29949FB8),
    glass = Color(0x8C101624),
    glassSolid = Color(0xD90F1522),
    glassEdge = Color(0x1FFFFFFF),
    glassHighlight = Color(0x14FFFFFF),
    inset = Color(0x12FFFFFF),
    turn = Color(0xE6166B3A),
    accentInk = Color(0xFF60A5FA),
    dangerInk = Color(0xFFF87171),
)

val DayColors = OrbitColors(
    night = false,
    panel = Color(0xF0FFFFFF),
    panelSolid = Color(0xFFFFFFFF),
    text = Color(0xFF0F172A),
    muted = Color(0xFF4B5869),
    line = Color(0x1F0F172A),
    glass = Color(0xA6FFFFFF),
    glassSolid = Color(0xE6FFFFFF),
    glassEdge = Color(0x1A0F172A),
    glassHighlight = Color(0xE6FFFFFF),
    inset = Color(0x0D0F172A),
    turn = Color(0xEB166534),
    accentInk = Color(0xFF1E40AF),
    dangerInk = Color(0xFFB91C1C),
    goodInk = Color(0xFF15803D),
    warningInk = Color(0xFF92400E),
    destination = Color(0xFFE11D48),
    track = Color(0xFF7C3AED),
)

/**
 * Battery saver: no blur and (nearly) opaque surfaces, like the web app's
 * `.app.saver` rules.
 */
fun OrbitColors.saver(): OrbitColors = copy(
    glass = panelSolid.copy(alpha = 0.97f),
    glassSolid = panelSolid.copy(alpha = 0.97f),
    turn = turn.copy(alpha = 1f),
)

/**
 * Whether frosted surfaces may blur the map behind them. RenderEffect blur
 * exists from Android 12 (API 31); below that, and in battery saver, surfaces
 * use the translucent fill only.
 */
@Immutable
data class FrostConfig(val blur: Boolean, val saver: Boolean) {
    companion object {
        fun of(saver: Boolean) = FrostConfig(blur = !saver && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S, saver = saver)
    }
}

/**
 * The Material colour scheme from the Orbit tokens. Every surface role is
 * the solid panel (so a Material search bar, chip, menu or dialog is never
 * the baseline grey), with [OrbitColors.text] on it and [OrbitColors.muted]
 * for the secondary texts and icons; the primary is the accent ink, which
 * keeps text contrast on the panel. Checked by ThemeSchemeContrastTest.
 */
fun orbitColorScheme(c: OrbitColors): ColorScheme {
    val surface = c.panelSolid
    val onPrimary = if (c.night) c.panelSolid else Color.White
    return if (c.night) {
        darkColorScheme(
            primary = c.accentInk, onPrimary = onPrimary,
            background = surface, onBackground = c.text,
            surface = surface, onSurface = c.text,
            surfaceVariant = surface, onSurfaceVariant = c.muted,
            surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
            surfaceContainerHigh = surface, surfaceContainerHighest = surface,
            surfaceBright = surface, surfaceDim = surface,
            outline = c.muted,
        )
    } else {
        lightColorScheme(
            primary = c.accentInk, onPrimary = onPrimary,
            background = surface, onBackground = c.text,
            surface = surface, onSurface = c.text,
            surfaceVariant = surface, onSurfaceVariant = c.muted,
            surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
            surfaceContainerHigh = surface, surfaceContainerHighest = surface,
            surfaceBright = surface, surfaceDim = surface,
            outline = c.muted,
        )
    }
}

val LocalOrbitColors = staticCompositionLocalOf { NightColors }
val LocalFrost = staticCompositionLocalOf { FrostConfig(blur = false, saver = false) }

@Composable
fun OrbitTheme(theme: MapTheme, saver: Boolean = false, content: @Composable () -> Unit) {
    val base = if (theme == MapTheme.NIGHT) NightColors else DayColors
    val c = if (saver) base.saver() else base
    val scheme = orbitColorScheme(c)
    val reduceMotion = rememberReduceMotion()
    CompositionLocalProvider(LocalOrbitColors provides c, LocalFrost provides FrostConfig.of(saver), LocalReduceMotion provides reduceMotion) {
        // Expressive springs for the browse surfaces (ui/theme/OrbitSprings); the drive HUD keeps its own short tweens.
        MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
    }
}
