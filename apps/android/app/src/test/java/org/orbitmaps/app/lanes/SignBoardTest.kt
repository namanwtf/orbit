package org.orbitmaps.app.lanes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.guidance.signs.GuideSignStyle

/** Signboard text and colours per country, and what the map's glyphs can draw. */
class SignBoardTest {
    private fun text(destinations: String, exit: String?, country: String, fast: Boolean = true, online: Boolean = false) =
        SignBoard.text(SignPost.parse(destinations, exit)!!, country, fast, online)

    @Test
    fun chinaExpresswayGreenWithChineseNames() {
        val t = text("G4, G1508: 深圳, 广州", null, "CN")!!
        assertEquals(listOf("G4  G1508", "深圳", "广州"), t.lines)
        assertEquals(GuideSignStyle.GREEN, t.style)
        assertEquals(0xFFFFFFFFL, t.style.text)
        // Chinese ideographs draw offline: MapLibre rasterizes them with the phone's font.
        assertTrue(GlyphSupport.drawable("深圳 广州", online = false))
        // China's ordinary roads: blue.
        assertEquals(GuideSignStyle.BLUE, text("深南大道", null, "CN", fast = false)!!.style)
    }

    @Test
    fun usGreenWithExitNumber() {
        val t = text("I 95 North: Boston, Providence", "12B", "US")!!
        assertEquals(listOf("Exit 12B", "I 95 North", "Boston", "Providence"), t.lines)
        assertEquals(GuideSignStyle.GREEN, t.style)
    }

    @Test
    fun netherlandsAndGermanyBlueMotorwaysGermanYellowElsewhere() {
        assertEquals(GuideSignStyle.BLUE, text("A10: Amersfoort, Utrecht", "14", "NL")!!.style)
        assertEquals(GuideSignStyle.BLUE, text("A9: Köln, Düsseldorf", "21", "DE")!!.style)
        val b = text("B9: Bonn", null, "DE", fast = false)!!
        assertEquals(GuideSignStyle.YELLOW, b.style)
        assertEquals(0xFF111111L, b.style.text) // black on yellow
        // At most three places, as on the real panels.
        assertEquals(listOf("A4", "Schiphol", "Haarlem", "Rotterdam"), text("A4: Schiphol, Haarlem, Rotterdam, Den Haag", null, "NL")!!.lines)
    }

    @Test
    fun indiaGreenAndScriptsWithoutBundledGlyphsLeftOut() {
        // Offline, Devanagari cannot be drawn (not bundled, not a local ideograph): the place is left out
        // and the turn card (the phone's own fonts) still shows it.
        val offline = text("NH44: नोएडा, Noida", null, "IN")!!
        assertEquals(listOf("NH44", "Noida"), offline.lines)
        assertEquals(GuideSignStyle.GREEN, offline.style)
        // With the online glyph server in the view, everything is drawn.
        assertEquals(listOf("NH44", "नोएडा", "Noida"), text("NH44: नोएडा, Noida", null, "IN", online = true)!!.lines)
        // Nothing drawable left: no sign at all.
        assertNull(SignBoard.text(SignPost(null, emptyList(), listOf("नोएडा")), "IN", fast = true, onlineGlyphs = false))
    }

    @Test
    fun japanGreenExpresswaysKanaNeedTheGlyphServer() {
        val t = text("E1: 東京, 名古屋", null, "JP")!!
        assertEquals(listOf("E1", "東京", "名古屋"), t.lines)
        assertEquals(GuideSignStyle.GREEN, t.style)
        assertEquals(GuideSignStyle.BLUE, text("東京", null, "JP", fast = false)!!.style)
        // Kana are not drawn by MapLibre's local rasterizer (only CJK ideographs and Hangul).
        assertFalse(GlyphSupport.drawable("さいたま", online = false))
        assertEquals(listOf("E17", "前橋"), text("E17: さいたま, 前橋", null, "JP")!!.lines)
    }

    @Test
    fun unknownCountriesGetTheNeutralSign() {
        assertEquals(GuideSignStyle.NEUTRAL, text("Nairobi", "3", "KE")!!.style)
        assertEquals(GuideSignStyle.NEUTRAL, text("Nairobi", "3", "KE")!!.style)
        assertTrue(GlyphSupport.drawable("Düsseldorf – Köln", online = false)) // Latin-1, Latin Extended, punctuation
        assertTrue(GlyphSupport.drawable("Москва", online = false)) // Cyrillic is bundled
        assertTrue(GlyphSupport.drawable("서울", online = false)) // Hangul syllables are drawn locally
    }
}
