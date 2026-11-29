package org.orbitmaps.app.nav

import android.util.Log
import java.util.Locale
import java.util.concurrent.Executor

/**
 * The language of the spoken prompts. They are English for now
 * (guidance-core's or Valhalla's), spoken with an English voice in the
 * user's regional accent when the device has one ("en-IN", "en-GB"), else
 * US English.
 *
 * `TextToSpeech.setLanguage` is a blocking call into the speech engine's
 * process: it looks up and loads the voice, which takes seconds with some
 * engines (a first load, a voice the engine fetches, vendor engines on phones
 * without Google services). The engine reports itself ready on the main
 * thread, right after "Directions" starts it, so [choose] always hands the
 * calls to [executor] and returns at once.
 */
object VoiceLanguage {
    /** `TextToSpeech.LANG_MISSING_DATA` and `LANG_NOT_SUPPORTED`. */
    private val UNUSABLE = setOf(-1, -2)

    /** The voices to try, in order, for a device in [country] (ISO 3166-1, may be empty). */
    fun candidates(country: String): List<Locale> {
        val regional = country.trim().takeIf { it.length == 2 }?.let { Locale.forLanguageTag("en-${it.uppercase(Locale.ROOT)}") }
        return listOfNotNull(regional, Locale.US).distinct()
    }

    /**
     * Sets the first usable voice of [candidates] with [set] (TextToSpeech.setLanguage:
     * its result code), on [executor]. Returns at once.
     */
    fun choose(country: String, executor: Executor, set: (Locale) -> Int) {
        executor.execute {
            val t0 = System.nanoTime()
            val chosen = runCatching { pick(candidates(country), set) }.getOrNull()
            val ms = (System.nanoTime() - t0) / 1_000_000
            // How long the engine took: on a phone that froze, this says whether the voice was the cause.
            runCatching { Log.i(TAG, "voice ${chosen?.toLanguageTag() ?: "default"} set in $ms ms") }
        }
    }

    /** The first of [locales] that [set] accepts (blocking), or null when none is usable. */
    fun pick(locales: List<Locale>, set: (Locale) -> Int): Locale? = locales.firstOrNull { set(it) !in UNUSABLE }

    private const val TAG = "OrbitVoice"
}
