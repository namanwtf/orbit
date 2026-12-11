package org.orbitmaps.app.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Audio focus around one tone (nav/Chime): transient and ducking, asked just before the tone and
 * given back [RELEASE_MARGIN_MS] after it ends, so the music dips for the beep and nothing is held
 * between alerts. Asked and refused during a phone or VoIP call: no tone, as for speech
 * ([VoiceFocus.shouldSpeak]); refused otherwise: the tone plays anyway, mixed in.
 *
 * Pure apart from the four calls it is given, so the focus is unit-tested ([forAudio] wires them to Android).
 */
class ToneFocus(
    private val request: () -> Boolean,
    private val abandon: () -> Unit,
    private val audioMode: () -> Int,
    private val later: (delayMs: Long, run: () -> Unit) -> Unit,
) {
    /**
     * Play one tone [durationMs] long through [start] (true when it started), with focus around it.
     * Returns whether it played.
     */
    fun play(durationMs: Long, start: () -> Boolean): Boolean {
        val granted = request()
        if (!VoiceFocus.shouldSpeak(granted, audioMode())) {
            if (granted) abandon()
            return false
        }
        val started = start()
        if (granted) {
            if (started) later(durationMs + RELEASE_MARGIN_MS) { abandon() } else abandon()
        }
        return started
    }

    companion object {
        /** Focus is given back this long after the tone, so its tail is not cut by the music coming back up. */
        const val RELEASE_MARGIN_MS = 150L

        /** A tone of the drive: navigation guidance, a short sound rather than speech. */
        private val ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        }

        private val main by lazy { Handler(Looper.getMainLooper()) }

        /** One tone's focus on this phone: a fresh request per tone, so tones never share or keep one. */
        fun forAudio(context: Context): ToneFocus {
            val am = context.applicationContext.getSystemService(AudioManager::class.java)
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(ATTRIBUTES)
                .setOnAudioFocusChangeListener { }
                .build()
            return ToneFocus(
                request = { am != null && runCatching { am.requestAudioFocus(r) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED },
                abandon = { runCatching { am?.abandonAudioFocusRequest(r) } },
                audioMode = { am?.mode ?: AudioManager.MODE_NORMAL },
                later = { ms, run -> main.postDelayed({ run() }, ms) },
            )
        }
    }
}
