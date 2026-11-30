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

    /** The arrival acknowledgement: a softer, pleasant double note, quieter than the warning beep. */
    private const val ARRIVE_MS = 440
    private const val ARRIVE_VOLUME = 70
    private val main = Handler(Looper.getMainLooper())

    fun play() {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME) }.getOrNull() ?: return
        if (!runCatching { tone.startTone(ToneGenerator.TONE_PROP_BEEP, TONE_MS) }.getOrDefault(false)) {
            tone.release()
            return
        }
        main.postDelayed({ runCatching { tone.release() } }, TONE_MS + 200L)
    }

    /**
     * One soft two-note acknowledgement when the trip completes: the media
     * stream the voice speaks on, so it follows the system volume, and nothing
     * when the voice is muted (the caller checks). A gentler, rounder tone than
     * the speed-warning beep — an "arrived" cue, not an alarm. The generator
     * lives only for the tone and is released right after; it plays once.
     */
    fun arrive() {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, ARRIVE_VOLUME) }.getOrNull() ?: return
        if (!runCatching { tone.startTone(ToneGenerator.TONE_PROP_ACK, ARRIVE_MS) }.getOrDefault(false)) {
            tone.release()
            return
        }
        main.postDelayed({ runCatching { tone.release() } }, ARRIVE_MS + 200L)
    }
}
