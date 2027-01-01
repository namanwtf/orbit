package org.orbitmaps.app.nav

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The rider's learned pace ([RiderSpeedProfile]) in one small slot in the app's private preferences.
 * Never synced, backed up or sent anywhere — it is built only from the GPS speeds navigation already
 * reads. The view model folds each fix in through [observe] and writes to disk sparingly, so learning
 * costs a little arithmetic per fix and an occasional write; the pure model does all the real work.
 */
class RiderProfileStore(
    private val prefs: SharedPreferences,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    private val state = MutableStateFlow(RiderSpeedProfile.parse(prefs.getString(KEY, null)))

    /** The learned pace the preview and a fresh trip read. */
    val profile: StateFlow<RiderSpeedProfile> = state.asStateFlow()

    /** The current learned pace. */
    val value: RiderSpeedProfile get() = state.value

    private var dirty = false
    private var lastSaveMs = 0L

    /**
     * Fold one navigation fix into the learned pace ([RiderSpeedProfile.observe]), keeping the live copy
     * current at once and writing to disk at most once every [SAVE_EVERY_MS]. A rejected sample (a
     * standstill, GPS noise, a teleport) changes nothing and triggers no write.
     */
    fun observe(mode: TravelMode, expectedKmh: Double, observedMps: Double, distanceM: Double, dtS: Double) {
        val next = state.value.observe(mode, expectedKmh, observedMps, distanceM, dtS)
        if (next == state.value) return
        state.value = next
        dirty = true
        val now = nowMs()
        if (now - lastSaveMs >= SAVE_EVERY_MS) persist(now)
    }

    /** Write the learned pace to disk now if it changed since the last write (called at the end of a trip). */
    fun flush() {
        if (dirty) persist(nowMs())
    }

    private fun persist(now: Long) {
        prefs.edit().putString(KEY, state.value.serialize()).apply()
        dirty = false
        lastSaveMs = now
    }

    private companion object {
        const val FILE = "orbit_rider_pace"
        const val KEY = "profile"

        /** Writes are spaced at least this far apart while driving; [flush] catches the last change at trip end. */
        const val SAVE_EVERY_MS = 30_000L
    }
}
