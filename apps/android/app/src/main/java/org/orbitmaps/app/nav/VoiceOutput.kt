package org.orbitmaps.app.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/**
 * What the speech engine has been handed and has not finished yet, in order: turn prompts and
 * notices (speed cameras, stops, average-speed checks, reminders, free drive). Pure, so the
 * ordering and how long audio focus is held are unit-tested.
 *
 * A turn prompt never waits behind notices: when only notices are queued, it goes first (the
 * engine's queue is flushed) and the notices it cut off are said again after it. Behind another
 * turn prompt it queues, as before.
 */
class PromptQueue {
    data class Utterance(val id: String, val text: String, val turn: Boolean)

    /** What to hand the speech engine: [flush] what it holds first, then [speak] these in order. */
    data class Plan(val flush: Boolean, val speak: List<Utterance>)

    private val pending = ArrayList<Utterance>()
    private var seq = 0L

    @get:Synchronized
    val isEmpty: Boolean get() = pending.isEmpty()

    /** For tests: the utterances not finished yet, in the order they will be heard. */
    @Synchronized
    fun pending(): List<Utterance> = pending.toList()

    @Synchronized
    fun add(text: String, turn: Boolean): Plan {
        val u = Utterance(nextId(), text, turn)
        if (turn && pending.isNotEmpty() && pending.none { it.turn }) {
            // Fresh ids: the engine reports the cut-off ones as stopped, which must not count as said.
            val again = pending.map { it.copy(id = nextId()) }
            pending.clear()
            pending += u
            pending += again
            return Plan(flush = true, speak = listOf(u) + again)
        }
        pending += u
        return Plan(flush = false, speak = listOf(u))
    }

    /** [id] was said, failed or was stopped. True when nothing is left to say (focus can go back). */
    @Synchronized
    fun finished(id: String): Boolean {
        pending.removeAll { it.id == id }
        return pending.isEmpty()
    }

    @Synchronized
    fun clear() {
        pending.clear()
    }

    private fun nextId(): String = "orbit-voice-${++seq}"
}

/** Whether to speak once audio focus has been asked for. */
object VoiceFocus {
    /**
     * Focus granted: speak (the music ducks). Refused: during a phone or VoIP call stay quiet (a
     * prompt spoken into a call helps nobody); otherwise speak anyway, mixed with what plays, as
     * a missed turn prompt is worse.
     */
    fun shouldSpeak(granted: Boolean, audioMode: Int): Boolean = granted || !inCall(audioMode)

    fun inCall(audioMode: Int): Boolean = audioMode == AudioManager.MODE_IN_CALL ||
        audioMode == AudioManager.MODE_IN_COMMUNICATION ||
        audioMode == AudioManager.MODE_CALL_SCREENING ||
        audioMode == AudioManager.MODE_CALL_REDIRECT ||
        audioMode == AudioManager.MODE_COMMUNICATION_REDIRECT
}

/**
 * Speaks every prompt of a trip or free drive (turn prompts and one-off notices alike) as
 * navigation guidance: the speech engine's output is tagged navigation guidance / speech, and
 * each run of prompts asks for transient focus that lets other audio duck
 * ([AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK]), given back when the last prompt is
 * done, fails or is stopped. Ordering is [PromptQueue]'s.
 *
 * [speak] and [stop] run on the speech thread (nav/SpeechQueue); [listener] is the engine's
 * utterance listener and is called on the engine's own thread.
 */
class VoiceOutput(context: Context, private val engine: () -> TextToSpeech?) {
    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)
    private val queue = PromptQueue()
    private var focus: AudioFocusRequest? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val giveUp = Runnable {
        queue.clear()
        abandonFocus()
    }

    val listener: UtteranceProgressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {}

        override fun onDone(utteranceId: String?) = finished(utteranceId)

        @Deprecated("Platform callback")
        override fun onError(utteranceId: String?) = finished(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
    }

    /** Nothing handed to the engine is still being said. */
    val idle: Boolean get() = queue.isEmpty

    /** Say [text]; [turn] for a turn prompt (it goes before queued notices). */
    fun speak(text: String, turn: Boolean) {
        val tts = engine() ?: return
        val granted = requestFocus()
        if (!VoiceFocus.shouldSpeak(granted, audio?.mode ?: AudioManager.MODE_NORMAL)) {
            if (queue.isEmpty) abandonFocus()
            return
        }
        tts.setAudioAttributes(ATTRIBUTES)
        // Should the engine never report back (its process died), the music does not stay ducked.
        main.removeCallbacks(giveUp)
        main.postDelayed(giveUp, GIVE_UP_MS)
        val plan = queue.add(text, turn)
        plan.speak.forEachIndexed { k, u ->
            val mode = if (k == 0 && plan.flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (tts.speak(u.text, mode, null, u.id) != TextToSpeech.SUCCESS) finished(u.id)
        }
    }

    /** Stop speaking, forget what was queued and give focus back. */
    fun stop() {
        queue.clear()
        engine()?.stop()
        abandonFocus()
    }

    private fun finished(id: String?) {
        if (id != null && queue.finished(id)) abandonFocus()
    }

    @Synchronized
    private fun requestFocus(): Boolean {
        if (focus != null) return true
        val am = audio ?: return false
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(ATTRIBUTES)
            .setOnAudioFocusChangeListener { }
            .build()
        val granted = runCatching { am.requestAudioFocus(r) }.getOrNull() == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) focus = r
        return granted
    }

    @Synchronized
    private fun abandonFocus() {
        val r = focus ?: return
        focus = null
        runCatching { audio?.abandonAudioFocusRequest(r) }
    }

    companion object {
        /** Focus is given back this long after the last prompt was handed over, whatever the engine reports. */
        const val GIVE_UP_MS = 30_000L

        /** Navigation guidance, spoken: the car's guidance channel, ducking rather than pausing music. */
        val ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        }
    }
}
