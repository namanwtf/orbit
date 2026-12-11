package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.car.CarSoundIcon
import org.orbitmaps.app.nav.SoundMode

/** The speaker button on the phone and the car: one look per mode, and TalkBack says the mode and what a tap does. */
class SoundModeUiTest {
    @Test
    fun eachModeHasItsOwnIcon() {
        assertEquals(Glyph.VOLUME, SoundModeUi.glyph(SoundMode.VOICE))
        assertEquals(Glyph.VOLUME_ALERTS, SoundModeUi.glyph(SoundMode.ALERTS))
        assertEquals(Glyph.MUTED, SoundModeUi.glyph(SoundMode.MUTE))
        assertEquals(3, SoundMode.entries.map { CarSoundIcon.of(it) }.toSet().size)
    }

    @Test
    fun talkBackSaysTheModeAndTheNextOne() {
        assertEquals("Sound: voice. Switch to alerts only", SoundModeUi.description(SoundMode.VOICE))
        assertEquals("Sound: alerts only. Mute", SoundModeUi.description(SoundMode.ALERTS))
        assertEquals("Sound: muted. Turn voice on", SoundModeUi.description(SoundMode.MUTE))
        assertEquals(3, SoundMode.entries.map { SoundModeUi.description(it) }.toSet().size)
        for (m in SoundMode.entries) assertTrue(SoundModeUi.description(m).startsWith("Sound: "))
    }
}
