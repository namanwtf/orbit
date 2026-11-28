package org.orbitmaps.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import org.orbitmaps.app.map.MapTheme

/** HUD tokens, matching apps/web/src/styles.css (night and day). */
@Immutable
data class OrbitColors(
    val night: Boolean,
    val panel: Color,
    val panelSolid: Color,
    val text: Color,
    val muted: Color,
    val line: Color,
    val accent: Color = Color(0xFF3B82F6),
    val turn: Color = Color(0xFF15803D),
    val turnText: Color = Color.White,
    val danger: Color = Color(0xFFEF4444),
    val warning: Color = Color(0xFFF59E0B),
)

val NightColors = OrbitColors(
    night = true,
    panel = Color(0xF0111827),
    panelSolid = Color(0xFF111827),
    text = Color(0xFFE5EDFF),
    muted = Color(0xFF94A3B8),
    line = Color(0x29949FB8),
)

val DayColors = OrbitColors(
    night = false,
    panel = Color(0xF0FFFFFF),
    panelSolid = Color(0xFFFFFFFF),
    text = Color(0xFF0F172A),
    muted = Color(0xFF64748B),
    line = Color(0x1F0F172A),
)

val LocalOrbitColors = staticCompositionLocalOf { NightColors }

@Composable
fun OrbitTheme(theme: MapTheme, content: @Composable () -> Unit) {
    val c = if (theme == MapTheme.NIGHT) NightColors else DayColors
    val scheme = if (c.night) {
        darkColorScheme(primary = c.accent, background = c.panelSolid, surface = c.panelSolid, onSurface = c.text, onBackground = c.text)
    } else {
        lightColorScheme(primary = c.accent, background = c.panelSolid, surface = c.panelSolid, onSurface = c.text, onBackground = c.text)
    }
    CompositionLocalProvider(LocalOrbitColors provides c) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
