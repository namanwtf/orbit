package org.orbitmaps.app.nav

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Plays the neural voice's prompts as navigation guidance, the same contract as nav/VoiceOutput for
 * the platform voice: every run of prompts asks for transient, ducking audio focus and gives it back
 * when the last one is done, and ordering is nav/PromptQueue's (a turn prompt jumps ahead of queued
 * notices).
 *
 * The neural engine synthesises and plays on its own [player] thread (blocking), so the speech thread
 * (nav/SpeechQueue) that calls [speak] is never held up — a later turn prompt can still flush what is
 * playing. [stop] cuts playback off at once (nav/NeuralSpeechEngine.stop).
 *
 * Focus handling mirrors nav/VoiceOutput exactly; actual audio output needs a device to verify.
 */
class NeuralVoiceOutput(context: Context, private val engine: () -> NeuralSpeechEngine?) {
    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)
    private val queue = PromptQueue()
    private val player: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "nav/NeuralVoice") }
    private var focus: AudioFocusRequest? = null

    /** Bumped on every flush; a playback task whose generation is stale drops itself. */
    @Volatile
    private var generation = 0L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val giveUp = Runnable {
        queue.clear()
        abandonFocus()
    }

    /** Nothing handed to the engine is still being said. */
    val idle: Boolean get() = queue.isEmpty

    /** Say [text]; [turn] for a turn prompt (it flushes and goes before queued notices). */
    fun speak(text: String, turn: Boolean) {
        val eng = engine() ?: return
        val granted = requestFocus()
        if (!VoiceFocus.shouldSpeak(granted, audio?.mode ?: AudioManager.MODE_NORMAL)) {
            if (queue.isEmpty) abandonFocus()
            return
        }
        main.removeCallbacks(giveUp)
        main.postDelayed(giveUp, VoiceOutput.GIVE_UP_MS)
        val plan = queue.add(text, turn)
        if (plan.flush) {
            generation++
            eng.stop()
        }
        val gen = generation
        for (u in plan.speak) {
            player.execute {
                if (gen != generation) {
                    finished(u.id)
                    return@execute
                }
                runCatching { eng.speak(u.text) }
                finished(u.id)
            }
        }
    }

    /** Stop speaking, forget what was queued and give focus back. */
    fun stop() {
        generation++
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
            .setAudioAttributes(VoiceOutput.ATTRIBUTES)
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
}

/**
 * The neural voice engine's lifecycle and the routing decision around it (nav/VoiceEngineChoice).
 * Owned by nav/NavigationEngine, which routes every prompt through [active]: the neural voice speaks
 * only when the user prefers it, its model is loaded, and it has not failed — otherwise the platform
 * voice does, with nothing lost.
 *
 * [prepare], [shutdown], [speak] and [stop] run on the one speech thread (nav/SpeechQueue), in order;
 * [failed] is sticky for the session so a broken model is not reloaded on every trip.
 */
class NeuralVoice(
    context: Context,
    private val store: NeuralVoiceStore,
    private val model: NeuralVoiceModel,
    private val preference: () -> VoiceEngineKind,
) {
    private var engine: NeuralSpeechEngine? = null
    private val output = NeuralVoiceOutput(context.applicationContext) { engine }

    /** The engine failed to load this session: stop trying until the next app start (keeps fallback quiet). */
    @Volatile
    var failed = false
        private set

    /** Nothing is being said through the neural voice now. */
    val idle: Boolean get() = output.idle

    /** The neural voice is the one that should speak now. */
    fun active(): Boolean =
        preference() == VoiceEngineKind.NEURAL && engine?.ready == true && !failed

    /** Load the neural engine when it is preferred and its model is installed; a failure sticks. Speech thread. */
    fun prepare() {
        if (engine?.ready == true) return
        if (!VoiceEngineChoice.shouldInitNeural(preference(), modelReady = store.isInstalled(model), neuralFailed = failed)) return
        val e = NeuralSpeechEngine(model, store.modelDir(model))
        if (e.init()) engine = e else failed = true
    }

    /** Say a turn prompt through the neural voice. Speech thread. */
    fun speakTurn(text: String) = output.speak(text, turn = true)

    /** Say a notice through the neural voice. Speech thread. */
    fun speakNotice(text: String) = output.speak(text, turn = false)

    /** Stop what the neural voice is saying and drop its queue. */
    fun stop() = output.stop()

    /** Stop and free the neural engine. Speech thread. */
    fun shutdown() {
        output.stop()
        engine?.release()
        engine = null
    }
}
