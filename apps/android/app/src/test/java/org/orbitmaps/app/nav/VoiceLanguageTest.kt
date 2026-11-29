package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class VoiceLanguageTest {
    @Test
    fun englishInTheRegionalAccentThenUsEnglish() {
        assertEquals(listOf(Locale.forLanguageTag("en-CN"), Locale.US), VoiceLanguage.candidates("CN"))
        assertEquals(listOf(Locale.forLanguageTag("en-IN"), Locale.US), VoiceLanguage.candidates("in"))
        assertEquals(listOf(Locale.US), VoiceLanguage.candidates("US"))
        assertEquals(listOf(Locale.US), VoiceLanguage.candidates(""))
    }

    @Test
    fun theFirstVoiceTheEngineCanSpeakIsKept() {
        val tried = mutableListOf<Locale>()
        // -2: LANG_NOT_SUPPORTED, 0: LANG_AVAILABLE
        val chosen = VoiceLanguage.pick(VoiceLanguage.candidates("CN")) { tried += it; if (it == Locale.US) 0 else -2 }
        assertEquals(Locale.US, chosen)
        assertEquals(listOf(Locale.forLanguageTag("en-CN"), Locale.US), tried)
        assertEquals(Locale.forLanguageTag("en-GB"), VoiceLanguage.pick(VoiceLanguage.candidates("GB")) { 1 })
        assertNull(VoiceLanguage.pick(VoiceLanguage.candidates("GB")) { -1 })
    }

    @Test
    fun aSlowEngineNeverHoldsTheCallingThread() {
        val voice = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-test") }
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        var setOn: String? = null
        val t0 = System.nanoTime()
        // An engine that takes as long as it likes to load the voice.
        VoiceLanguage.choose("CN", voice) {
            setOn = Thread.currentThread().name
            release.await(5, TimeUnit.SECONDS)
            done.countDown()
            0
        }
        val returnedAfterMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue("choose waited $returnedAfterMs ms", returnedAfterMs < 500)
        release.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals("voice-test", setOn)
        assertNotEquals(Thread.currentThread().name, setOn)
        voice.shutdown()
    }
}
