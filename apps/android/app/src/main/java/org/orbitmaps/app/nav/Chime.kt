package org.orbitmaps.app.nav

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/**
 * One short tone when the speed warning comes on: Android's ToneGenerator on
 * the media stream the voice guidance speaks on (no sound file, no extra
 * dependency). The generator exists only for the tone itself and is released
 * right after, and the music ducks only while it plays (nav/ToneFocus). The
 * caller checks the sound mode first ([SoundSource.OVER_LIMIT_TONE] is an
 * alert: heard in Alerts only too, not when muted).
 */
object Chime {
    private const val TONE_MS = 160
    private const val VOLUME = 80

    /** The arrival acknowledgement: a softer, pleasant double note, quieter than the warning beep. */
    private const val ARRIVE_MS = 440
    private const val ARRIVE_VOLUME = 70
    private val main = Handler(Looper.getMainLooper())

    fun play(context: Context) {
        tone(context, ToneGenerator.TONE_PROP_BEEP, VOLUME, TONE_MS)
    }

    /**
     * One soft two-note acknowledgement when the trip completes: the media
     * stream the voice speaks on, so it follows the system volume, and only
     * when guidance is heard (the caller checks [SoundSource.ARRIVAL_CHIME]).
     * A gentler, rounder tone than the speed-warning beep — an "arrived" cue,
     * not an alarm. The generator lives only for the tone and is released
     * right after; it plays once.
     */
    fun arrive(context: Context) {
        tone(context, ToneGenerator.TONE_PROP_ACK, ARRIVE_VOLUME, ARRIVE_MS)
    }

    private fun tone(context: Context, type: Int, volume: Int, ms: Int) {
        ToneFocus.forAudio(context).play(ms.toLong()) {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, volume) }.getOrNull() ?: return@play false
            if (!runCatching { tone.startTone(type, ms) }.getOrDefault(false)) {
                tone.release()
                return@play false
            }
            main.postDelayed({ runCatching { tone.release() } }, ms + 200L)
            true
        }
    }
}
