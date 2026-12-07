package org.orbitmaps.app.car

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import org.orbitmaps.app.nav.TravelMode

/**
 * The trip the car started, as far as the rest of the app needs to know. A trip started from the
 * phone's own screen is the phone view model's to end (arrival, the confirmation, parking); one started
 * from the car has no view model behind it, so the car ends it at arrival.
 */
object CarTrips {
    @Volatile
    var owned = false
        private set

    @Volatile
    private var mode: TravelMode = TravelMode.DEFAULT

    fun begin(mode: TravelMode) {
        this.mode = mode
        owned = true
    }

    fun end() {
        owned = false
    }

    /**
     * The car's trip has arrived: [remainingM] metres left (Ferrostar's) is within the mode's arrival radius
     * and no turn is left among [remainingSteps] (nav/Arrival).
     */
    fun arrived(remainingM: Double, remainingSteps: List<uniffi.ferrostar.RouteStep> = emptyList()): Boolean =
        owned && org.orbitmaps.app.nav.Arrival.arrived(mode, remainingM, remainingSteps)

    /**
     * Whether the phone's view model may shut the engine down when it is cleared: not while the car is
     * guiding a trip it started (the phone screen can be closed with the car still driving).
     */
    fun keepsEngine(): Boolean = owned

    /** A free drive the car started (its notification and GPS are the car's to end). */
    @Volatile
    var freeDriveOwned = false
        private set

    fun beginFreeDrive() {
        freeDriveOwned = true
    }

    /** The car's free drive ended, or the phone took free drive over (it ends it then). */
    fun endFreeDrive() {
        freeDriveOwned = false
    }

    /** What the car leaves running that must end when it disconnects. */
    data class Leftovers(val trip: Boolean, val freeDrive: Boolean)

    /**
     * The car disconnected (its session was destroyed): the trip and the free drive it started have
     * nothing left to end them (no phone screen behind them, and the car's arrival check is gone), so
     * they end now instead of keeping GPS and the foreground service running. A trip started on the
     * phone is the phone's and goes on.
     */
    fun onDisconnect(): Leftovers = Leftovers(trip = owned, freeDrive = freeDriveOwned)
}

/**
 * Audio focus for the spoken prompts while a car is connected. The prompts use the same text-to-speech as
 * the phone; with a car on the phone they are spoken as navigation guidance (the car's guidance channel)
 * and ask for a short transient focus that lets the music duck, then give it back. Phone-only trips are
 * untouched: nothing here runs unless [connected] is set by the car session.
 */
object CarAudio {
    @Volatile
    var connected = false

    val attributes: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var request: AudioFocusRequest? = null
    private val release = Runnable { abandon() }
    private var context: Context? = null

    /** How long to hold focus for a prompt of [text]: a pause to start, then roughly the time to say it. */
    fun holdMs(text: String): Long = (HOLD_BASE_MS + text.length * HOLD_PER_CHAR_MS).coerceAtMost(HOLD_MAX_MS)

    /** A prompt is about to be spoken: take focus (ducking music) and give it back when it has been said. */
    fun onSpeak(app: Context, text: String) {
        if (!connected) return
        context = app.applicationContext
        main.post {
            val am = context?.getSystemService(AudioManager::class.java) ?: return@post
            if (request == null) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener { }
                    .build()
                if (am.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request = r
            }
            main.removeCallbacks(release)
            main.postDelayed(release, holdMs(text))
        }
    }

    private fun abandon() {
        val r = request ?: return
        request = null
        context?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(r)
    }

    private const val HOLD_BASE_MS = 1_500L
    private const val HOLD_PER_CHAR_MS = 75L
    private const val HOLD_MAX_MS = 15_000L
}
