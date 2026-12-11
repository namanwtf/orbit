package org.orbitmaps.app.ui

import org.orbitmaps.app.nav.SoundMode

/** The drive screen's speaker button for each sound mode: its glyph and what TalkBack says it is and does. */
object SoundModeUi {
    fun glyph(mode: SoundMode): Glyph = when (mode) {
        SoundMode.VOICE -> Glyph.VOLUME
        SoundMode.ALERTS -> Glyph.VOLUME_ALERTS
        SoundMode.MUTE -> Glyph.MUTED
    }

    /** The state, then what a tap does (the next mode of the cycle). */
    fun description(mode: SoundMode): String = when (mode) {
        SoundMode.VOICE -> "Sound: voice. Switch to alerts only"
        SoundMode.ALERTS -> "Sound: alerts only. Mute"
        SoundMode.MUTE -> "Sound: muted. Turn voice on"
    }
}
