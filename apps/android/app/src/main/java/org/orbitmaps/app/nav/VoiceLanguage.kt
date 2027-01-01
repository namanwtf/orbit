package org.orbitmaps.app.nav

import android.util.Log
import java.util.Locale
import java.util.concurrent.Executor

/**
 * The voice the speech engine speaks the prompts with. The prompt text is the
 * app's language (guidance-core's phrasebook; see
 * `org.orbitmaps.guidance.phrasing.Phrasebooks`), so the voice is chosen to
 * match: the app language in the user's regional accent when the device has one
 * ("fr-FR", "en-IN", "en-GB", "hi-IN"), then the bare language, and finally US
 * English as a last resort so guidance is never silent when the chosen language
 * has no offline voice installed on the device.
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

    /**
     * The voices to try, in order, for English in [country] (ISO 3166-1, may be
     * empty): the regional English accent, then US English.
     */
    fun candidates(country: String): List<Locale> {
        val regional = country.trim().takeIf { it.length == 2 }?.let { Locale.forLanguageTag("en-${it.uppercase(Locale.ROOT)}") }
        return listOfNotNull(regional, Locale.US).distinct()
    }

    /**
     * The voices to try, in order, for [language] (a primary subtag like "fr",
     * "hi"; empty means English) in [country]: the language in that region, the
     * bare language, then US English so guidance is never silent. English keeps
     * the exact [candidates] order (no change for existing installs).
     */
    fun candidates(language: String, country: String): List<Locale> {
        val lang = language.trim().lowercase(Locale.ROOT).ifEmpty { "en" }
        if (lang == "en") return candidates(country)
        val cc = country.trim().takeIf { it.length == 2 }?.uppercase(Locale.ROOT)
        val regional = cc?.let { Locale.forLanguageTag("$lang-$it") }
        val bare = Locale.forLanguageTag(lang)
        return listOfNotNull(regional, bare, Locale.US).distinct()
    }

    /**
     * Sets the first usable voice of [candidates] with [set] (TextToSpeech.setLanguage:
     * its result code), on [executor]. Returns at once.
     */
    fun choose(country: String, executor: Executor, set: (Locale) -> Int) {
        chooseFrom(candidates(country), executor, set)
    }

    /**
     * Sets the first usable voice for [language] in [country] (the app language's
     * voice, falling back to English), on [executor]. Returns at once.
     */
    fun choose(language: String, country: String, executor: Executor, set: (Locale) -> Int) {
        chooseFrom(candidates(language, country), executor, set)
    }

    private fun chooseFrom(candidates: List<Locale>, executor: Executor, set: (Locale) -> Int) {
        executor.execute {
            val t0 = System.nanoTime()
            val chosen = runCatching { pick(candidates, set) }.getOrNull()
            val ms = (System.nanoTime() - t0) / 1_000_000
            // How long the engine took: on a phone that froze, this says whether the voice was the cause.
            runCatching { Log.i(TAG, "voice ${chosen?.toLanguageTag() ?: "default"} set in $ms ms") }
        }
    }

    /** The first of [locales] that [set] accepts (blocking), or null when none is usable. */
    fun pick(locales: List<Locale>, set: (Locale) -> Int): Locale? = locales.firstOrNull { set(it) !in UNUSABLE }

    private const val TAG = "OrbitVoice"
}
