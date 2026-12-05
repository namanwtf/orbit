package org.orbitmaps.app.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The Material colour scheme built from the Orbit tokens (orbitColorScheme):
 * every surface / on-surface pair meets WCAG AA, 4.5:1 for text and 3:1 for
 * icons, in night and day and in battery saver, and the night scheme really
 * is dark (and the day one light).
 */
class ThemeSchemeContrastTest {
    private fun failures(name: String, c: OrbitColors): List<String> {
        val s = orbitColorScheme(c)
        val text = listOf(
            "onSurface on surface" to (s.onSurface to s.surface),
            "onBackground on background" to (s.onBackground to s.background),
            "onSurfaceVariant on surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
            "onSurface on surfaceContainer" to (s.onSurface to s.surfaceContainer),
            "onSurface on surfaceContainerHigh" to (s.onSurface to s.surfaceContainerHigh),
            "onSurface on surfaceContainerHighest" to (s.onSurface to s.surfaceContainerHighest),
            "onSurfaceVariant on surfaceContainerHighest" to (s.onSurfaceVariant to s.surfaceContainerHighest),
            "primary on surface" to (s.primary to s.surface),
            "onPrimary on primary" to (s.onPrimary to s.primary),
        )
        val icons = listOf(
            "outline on surface" to (s.outline to s.surface),
            "onSurfaceVariant icon on surfaceContainer" to (s.onSurfaceVariant to s.surfaceContainer),
        )
        val out = ArrayList<String>()
        for ((what, pair) in text) {
            val r = Contrast.of(pair.first, pair.second)
            if (r < Contrast.TEXT) out += String.format(Locale.ROOT, "%s: %s %.2f < %.1f", name, what, r, Contrast.TEXT)
        }
        for ((what, pair) in icons) {
            val r = Contrast.of(pair.first, pair.second)
            if (r < Contrast.GRAPHIC) out += String.format(Locale.ROOT, "%s: %s %.2f < %.1f", name, what, r, Contrast.GRAPHIC)
        }
        return out
    }

    @Test
    fun surfaceAndOnSurfacePairsMeetWcagAa() {
        val all = failures("night", NightColors) + failures("day", DayColors) +
            failures("night saver", NightColors.saver()) + failures("day saver", DayColors.saver())
        assertEquals(all.joinToString("\n"), 0, all.size)
    }

    @Test
    fun nightSurfacesAreDarkAndDaySurfacesLight() {
        val night = orbitColorScheme(NightColors)
        val day = orbitColorScheme(DayColors)
        for (surface in listOf(night.surface, night.surfaceContainer, night.surfaceContainerHighest, night.surfaceVariant)) {
            assertTrue("night surface $surface is dark", Contrast.luminance(surface) < 0.05)
        }
        for (surface in listOf(day.surface, day.surfaceContainer, day.surfaceContainerHighest, day.surfaceVariant)) {
            assertTrue("day surface $surface is light", Contrast.luminance(surface) > 0.8)
        }
        assertTrue(Contrast.luminance(night.onSurface) > 0.7)
        assertTrue(Contrast.luminance(day.onSurface) < 0.05)
        assertTrue(Contrast.ratio(night.onSurface, Color.Black) > 10)
    }
}
