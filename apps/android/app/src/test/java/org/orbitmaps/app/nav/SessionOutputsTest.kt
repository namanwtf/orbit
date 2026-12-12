package org.orbitmaps.app.nav

import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.SpokenInstructionObserver
import com.stadiamaps.ferrostar.core.service.ForegroundServiceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import uniffi.ferrostar.SpokenInstruction
import java.util.UUID

/**
 * A session's end can come a moment after the trip ended (nav/SessionGate runs it after the fix in
 * progress): what it does to the notification service and the voice, which the next trip's core
 * shares, is done when the trip ends, and nothing of the old session reaches them afterwards.
 */
class SessionOutputsTest {
    private val events = mutableListOf<String>()

    private val service = object : ForegroundServiceManager {
        override fun startService(stopNavigation: () -> Unit) {
            events += "service start"
        }

        override fun stopService() {
            events += "service stop"
        }

        override fun onNavigationStateUpdated(state: NavigationState) {
            events += "notice"
        }
    }

    private val speech = object : SpokenInstructionObserver {
        private val muted = MutableStateFlow(false)
        override val muteState: StateFlow<Boolean> = muted

        override fun onSpokenInstructionTrigger(spokenInstruction: SpokenInstruction) {
            events += "say ${spokenInstruction.text}"
        }

        override fun stopAndClearQueue() {
            events += "voice clear"
        }

        override fun setMuted(isMuted: Boolean) {
            muted.value = isMuted
        }
    }

    private fun turn(text: String) = SpokenInstruction(text, null, 100.0, UUID.randomUUID())

    @Test
    fun aLiveSessionReachesTheServiceAndTheVoice() {
        val outputs = SessionOutputs(service, speech)
        outputs.startService {}
        outputs.onNavigationStateUpdated(NavigationState())
        outputs.voice.onSpokenInstructionTrigger(turn("Turn left"))
        outputs.voice.stopAndClearQueue()
        outputs.stopService()
        assertEquals(listOf("service start", "notice", "say Turn left", "voice clear", "service stop"), events)
    }

    @Test
    fun anEndedSessionStopsTheServiceAndClearsTheVoiceAtOnceThenReachesNeither() {
        val old = SessionOutputs(service, speech)
        old.startService {}
        events.clear()

        old.detach()
        // Ferrostar's own order in stopNavigation: the service, then the voice.
        assertEquals(listOf("service stop", "voice clear"), events)
        events.clear()

        // The next trip starts on a new core and says its first turn.
        val next = SessionOutputs(service, speech)
        next.startService {}
        next.voice.onSpokenInstructionTrigger(turn("Head north"))
        // Then the old session's fix in progress finishes, and its late stopNavigation runs.
        old.onNavigationStateUpdated(NavigationState())
        old.voice.onSpokenInstructionTrigger(turn("Turn left"))
        old.stopService()
        old.voice.stopAndClearQueue()
        old.startService {}
        assertEquals(listOf("service start", "say Head north"), events)
    }

    @Test
    fun theMuteSwitchIsTheSharedVoicesOwn() {
        val outputs = SessionOutputs(service, speech)
        outputs.voice.setMuted(true)
        assertEquals(true, speech.muteState.value)
        assertEquals(true, outputs.voice.isMuted)
    }
}
