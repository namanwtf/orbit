package org.orbitmaps.app.nav

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The offline neural voice: sherpa-onnx synthesises each prompt to PCM samples on device, played
 * through an [AudioTrack] on the navigation-guidance audio channel (so other audio ducks exactly as
 * it does for the platform voice). No network, no weights in the app — it reads the model files that
 * nav/NeuralVoiceStore downloaded.
 *
 * Every call here is made on the one speech thread (nav/SpeechQueue); synthesis blocks while it runs,
 * so ordering is inherent and the caller (nav/NeuralVoiceOutput) only has to hold audio focus. All
 * native work is wrapped so that a failure to load the model or synthesise falls back to the platform
 * voice instead of crashing (nav/VoiceEngineChoice): [init] returns false and the engine stays off.
 *
 * The native graph, the chosen model/tokens/data paths and actual audio output need a real device to
 * verify; the fallback and the engine selection around it are unit-tested without the model.
 */
class NeuralSpeechEngine(
    private val model: NeuralVoiceModel,
    private val modelDir: File,
    /** Navigation-guidance attributes: ducks music rather than pausing it, same channel as the platform voice. */
    private val attributes: AudioAttributes = VoiceOutput.ATTRIBUTES,
) {
    private var tts: OfflineTts? = null
    private var track: AudioTrack? = null
    private var sampleRate = 0

    /** Set while a prompt is being played, so [stop] knows to cut it off. */
    private val playing = AtomicBoolean(false)

    /** The engine is loaded and ready to speak. */
    val ready: Boolean get() = tts != null

    /**
     * Load the model. Returns true when the engine is ready, false on any failure (the caller then
     * keeps using the platform voice). Safe to call again after a failure.
     */
    fun init(): Boolean {
        if (tts != null) return true
        return try {
            val modelPath = File(modelDir, model.modelFile).absolutePath
            val tokensPath = File(modelDir, model.tokensFile).absolutePath
            val dataPath = model.dataDir?.let { File(modelDir, it).absolutePath }.orEmpty()
            val vits = OfflineTtsVitsModelConfig(
                model = modelPath,
                lexicon = "",
                tokens = tokensPath,
                dataDir = dataPath,
            )
            val modelConfig = OfflineTtsModelConfig(vits = vits, numThreads = 1, debug = false, provider = "cpu")
            val config = OfflineTtsConfig(model = modelConfig)
            val engine = OfflineTts(assetManager = null, config = config)
            sampleRate = engine.sampleRate()
            tts = engine
            Log.i(TAG, "neural voice ${model.id} loaded, ${sampleRate} Hz")
            true
        } catch (e: Throwable) {
            // UnsatisfiedLinkError (no native lib), IO, or a model that will not load: fall back.
            runCatching { Log.w(TAG, "neural voice ${model.id} failed to load: ${e.message}") }
            releaseQuietly()
            false
        }
    }

    /**
     * Synthesise [text] and play it, blocking until it has been played or [stop] cut it off. Returns
     * true when it played to the end, false when it was stopped or failed (the caller frees focus
     * either way). Never throws: a synthesis failure returns false so the next prompt still plays.
     */
    fun speak(text: String): Boolean {
        val engine = tts ?: return false
        if (text.isBlank()) return true
        return try {
            playing.set(true)
            val audio: GeneratedAudio = engine.generate(text = text, sid = 0, speed = 1.0f)
            val samples = audio.samples
            if (samples.isEmpty()) return true
            play(samples)
        } catch (e: Throwable) {
            runCatching { Log.w(TAG, "neural synth failed: ${e.message}") }
            false
        } finally {
            playing.set(false)
        }
    }

    /** Stop any prompt being played now (AudioTrack is paused and flushed; [speak] returns false). */
    fun stop() {
        playing.set(false)
        runCatching {
            track?.let {
                it.pause()
                it.flush()
            }
        }
    }

    /** Free the engine and the audio track. After this [ready] is false and [init] can load it again. */
    fun release() {
        stop()
        releaseQuietly()
    }

    /** Writes [samples] to the audio track, blocking; returns false when [stop] cut it off mid-way. */
    private fun play(samples: FloatArray): Boolean {
        val out = ensureTrack() ?: return false
        out.play()
        var offset = 0
        while (offset < samples.size) {
            if (!playing.get()) return false
            val written = out.write(samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING)
            if (written <= 0) return false
            offset += written
        }
        // Let the buffered tail finish, then stop cleanly.
        if (!playing.get()) return false
        runCatching { out.stop() }
        return true
    }

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        val rate = sampleRate.takeIf { it > 0 } ?: return null
        return try {
            val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val bufferSize = if (minBuffer > 0) minBuffer * 2 else rate * 2
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .also { track = it }
        } catch (e: Throwable) {
            runCatching { Log.w(TAG, "audio track failed: ${e.message}") }
            null
        }
    }

    private fun releaseQuietly() {
        runCatching { track?.release() }
        track = null
        runCatching { tts?.release() }
        tts = null
    }

    private companion object {
        const val TAG = "OrbitVoice"
    }
}
