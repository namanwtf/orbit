package org.orbitmaps.app.nav

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * One short tone when the speed warning comes on: Android's ToneGenerator on
 * the media stream the voice guidance speaks on (no sound file, no extra
 * dependency). The generator exists only for the tone itself and is released
 * right after; the caller leaves it out when the voice is muted.
 */
object Chime {
    private const val TONE_MS = 160
    private const val VOLUME = 80
    private val main = Handler(Looper.getMainLooper())

    fun play() {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME) }.getOrNull() ?: return
        if (!runCatching { tone.startTone(ToneGenerator.TONE_PROP_BEEP, TONE_MS) }.getOrDefault(false)) {
            tone.release()
            return
        }
        main.postDelayed({ runCatching { tone.release() } }, TONE_MS + 200L)
    }
}
