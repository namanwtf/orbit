package org.orbitmaps.app.car

import org.orbitmaps.app.R
import org.orbitmaps.app.nav.SoundMode

/** The car screen's voice button shows the sound mode with the same three speakers as the phone's. */
object CarSoundIcon {
    fun of(mode: SoundMode): Int = when (mode) {
        SoundMode.VOICE -> R.drawable.ic_car_voice_on
        SoundMode.ALERTS -> R.drawable.ic_car_voice_alerts
        SoundMode.MUTE -> R.drawable.ic_car_voice_off
    }
}
