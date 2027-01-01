package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.VoiceEngineChoice.Fallback

/**
 * The engine-selection and fallback decision (nav/VoiceEngineChoice): the neural voice speaks only
 * when the user asked for it, its model is ready, and it has not failed; otherwise the platform
 * voice does, so a missing model or a failed load is never silence.
 */
class VoiceEngineChoiceTest {
    @Test
    fun neuralSpeaksOnlyWhenPreferredReadyAndNotFailed() {
        assertEquals(
            VoiceEngineKind.NEURAL,
            VoiceEngineChoice.active(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = false),
        )
        assertTrue(VoiceEngineChoice.usesNeural(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = false))
    }

    @Test
    fun anyOtherStateFallsBackToThePlatformVoice() {
        // Model not downloaded yet.
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineChoice.active(VoiceEngineKind.NEURAL, modelReady = false, neuralFailed = false))
        // Model present but the engine failed to start.
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineChoice.active(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = true))
        // The user prefers the device voice: neural is never asked for, whatever its state.
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineChoice.active(VoiceEngineKind.PLATFORM, modelReady = true, neuralFailed = false))
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineChoice.active(VoiceEngineKind.PLATFORM, modelReady = false, neuralFailed = true))
        for (ready in listOf(true, false)) {
            for (failed in listOf(true, false)) {
                assertFalse(VoiceEngineChoice.usesNeural(VoiceEngineKind.PLATFORM, ready, failed))
            }
        }
    }

    @Test
    fun fallbackReasonNamesWhyThePlatformVoiceIsUsed() {
        assertEquals(Fallback.NONE, VoiceEngineChoice.fallback(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = false))
        assertEquals(Fallback.NOT_PREFERRED, VoiceEngineChoice.fallback(VoiceEngineKind.PLATFORM, modelReady = true, neuralFailed = false))
        assertEquals(Fallback.MODEL_MISSING, VoiceEngineChoice.fallback(VoiceEngineKind.NEURAL, modelReady = false, neuralFailed = false))
        assertEquals(Fallback.INIT_FAILED, VoiceEngineChoice.fallback(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = true))
        // Not-preferred wins over a missing model: the user simply did not ask for neural.
        assertEquals(Fallback.NOT_PREFERRED, VoiceEngineChoice.fallback(VoiceEngineKind.PLATFORM, modelReady = false, neuralFailed = true))
    }

    @Test
    fun theNeuralEngineIsLoadedOnlyWhenItWouldBeUsed() {
        assertTrue(VoiceEngineChoice.shouldInitNeural(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = false))
        // No point loading a heavy model that would never speak.
        assertFalse(VoiceEngineChoice.shouldInitNeural(VoiceEngineKind.PLATFORM, modelReady = true, neuralFailed = false))
        assertFalse(VoiceEngineChoice.shouldInitNeural(VoiceEngineKind.NEURAL, modelReady = false, neuralFailed = false))
        assertFalse(VoiceEngineChoice.shouldInitNeural(VoiceEngineKind.NEURAL, modelReady = true, neuralFailed = true))
    }

    @Test
    fun theModelIsFetchedOnlyWhenNeuralIsPreferredAndItIsMissing() {
        assertTrue(VoiceEngineChoice.shouldFetchModel(VoiceEngineKind.NEURAL, modelInstalled = false))
        assertFalse(VoiceEngineChoice.shouldFetchModel(VoiceEngineKind.NEURAL, modelInstalled = true))
        assertFalse(VoiceEngineChoice.shouldFetchModel(VoiceEngineKind.PLATFORM, modelInstalled = false))
    }

    @Test
    fun theDefaultAndFallbackIsTheDeviceVoice() {
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineKind.DEFAULT)
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineKind.read(null))
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineKind.read("something-unknown"))
        assertEquals(VoiceEngineKind.PLATFORM, VoiceEngineKind.read("platform"))
        assertEquals(VoiceEngineKind.NEURAL, VoiceEngineKind.read("neural"))
        // Round-trips through the stored id.
        for (k in VoiceEngineKind.entries) assertEquals(k, VoiceEngineKind.read(k.id))
    }

    @Test
    fun theDownloadGateKeepsTheRadioFreeWhileDriving() {
        assertTrue(NeuralVoiceDownloadGate.mayDownloadNow(navigating = false, userInitiated = true))
        assertFalse(NeuralVoiceDownloadGate.mayDownloadNow(navigating = true, userInitiated = true))
        // Only ever an action the user started.
        assertFalse(NeuralVoiceDownloadGate.mayDownloadNow(navigating = false, userInitiated = false))
        assertNull(NeuralVoiceDownloadGate.blockedReason(navigating = false, userInitiated = true))
        assertTrue(NeuralVoiceDownloadGate.blockedReason(navigating = true, userInitiated = true)!!.isNotBlank())
        assertTrue(NeuralVoiceDownloadGate.blockedReason(navigating = false, userInitiated = false)!!.isNotBlank())
    }
}
