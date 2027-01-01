package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The neural voice model descriptor and its config (nav/NeuralVoiceModel): readiness, URLs, publish state. */
class NeuralVoiceModelTest {
    private val model = NeuralVoiceModel.EN_US

    @Test
    fun readyOnlyWhenEveryRequiredFileIsPresent() {
        val present = model.requiredFiles().toSet()
        // Every required file there: installed.
        assertTrue(model.isInstalled { it in present })
        // The weights missing: not installed.
        assertFalse(model.isInstalled { it in present && it != model.modelFile })
        // The token table missing: not installed.
        assertFalse(model.isInstalled { it in present && it != model.tokensFile })
        // Nothing there at all: not installed.
        assertFalse(model.isInstalled { false })
    }

    @Test
    fun requiredFilesAreTheWeightsAndTokens() {
        assertEquals(listOf(model.modelFile, model.tokensFile), model.requiredFiles())
    }

    @Test
    fun englishIsTheFirstLanguageAndIsMatchedByTag() {
        assertSame(NeuralVoiceModel.EN_US, NeuralVoiceModel.forLanguage("en-US"))
        assertSame(NeuralVoiceModel.EN_US, NeuralVoiceModel.forLanguage("en-GB"))
        assertSame(NeuralVoiceModel.EN_US, NeuralVoiceModel.forLanguage("en"))
        assertNull(NeuralVoiceModel.forLanguage("fr-FR"))
        assertSame(NeuralVoiceModel.EN_US, NeuralVoiceModel.byId("en-us-neural"))
        assertNull(NeuralVoiceModel.byId("nope"))
        assertTrue(NeuralVoiceModel.EN_US in NeuralVoiceModel.entries)
    }

    @Test
    fun archiveUrlJoinsBaseAndFileNameWithOneSlash() {
        assertEquals("https://h/x/en-us-neural.zip", NeuralVoiceConfig.archiveUrl(model, "https://h/x/"))
        assertEquals("https://h/x/en-us-neural.zip", NeuralVoiceConfig.archiveUrl(model, "https://h/x"))
    }

    @Test
    fun anUnpublishedModelHasNoChecksumSoItIsNotTrusted() {
        // Until the archive is published and its real SHA-256 filled in, the model is not publishable
        // and nav/NeuralVoiceStore refuses to install it.
        assertFalse(NeuralVoiceConfig.isPublished(model))
        val published = model.copy(archiveSha256 = "a".repeat(64))
        assertTrue(NeuralVoiceConfig.isPublished(published))
        // A malformed (wrong length) checksum is not accepted either.
        assertFalse(NeuralVoiceConfig.isPublished(model.copy(archiveSha256 = "abc")))
    }
}
