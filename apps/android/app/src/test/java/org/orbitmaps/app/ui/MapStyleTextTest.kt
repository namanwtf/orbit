package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.map.MapLooks

/** The words around the map style picker: the Theme row's note and the gallery's footnote. */
class MapStyleTextTest {
    @Test
    fun themeRowSaysWhenAFixedStyleDecides() {
        assertNull(mapStyleThemeHint(MapLooks.AUTO_ID))
        assertNull(mapStyleThemeHint("no-such-look"))
        assertEquals("Map style Ink keeps the map dark.", mapStyleThemeHint(MapLooks.INK.id))
        assertEquals("Map style Paper keeps the map light.", mapStyleThemeHint(MapLooks.PAPER.id))
        // Every hint fits the short line under a setting.
        for (look in MapLooks.ALL) mapStyleThemeHint(look.id)?.let { assertTrue(it, it.length <= 60) }
    }

    @Test
    fun footnoteExplainsFixedStylesAndTheCarScreen() {
        assertTrue(MAP_STYLE_FOOTNOTE.contains("also while navigating"))
        assertTrue(MAP_STYLE_FOOTNOTE.contains("car screen"))
        assertTrue(MAP_STYLE_FOOTNOTE.contains("nothing is downloaded"))
    }
}
