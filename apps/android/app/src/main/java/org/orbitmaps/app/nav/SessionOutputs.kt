package org.orbitmaps.app.nav

import com.stadiamaps.ferrostar.core.NavigationState
import com.stadiamaps.ferrostar.core.SpokenInstructionObserver
import com.stadiamaps.ferrostar.core.service.ForegroundServiceManager
import uniffi.ferrostar.SpokenInstruction

/**
 * What one Ferrostar core's session reaches outside itself: the trip's notification service
 * ([service], shared by every core) and the voice ([speech], shared too), until the session ends.
 *
 * A session's end ([SessionGate.close]) may run a moment after the trip was ended, once the fix
 * being processed has finished, and by then a new trip's core may have started the service and
 * said its first turn. So the shared side of the end is done at once, on the caller's thread, in
 * Ferrostar's own order ([detach]: the service stopped, the voice's queue cleared), and from then
 * on nothing of this session reaches them: neither that fix's notification update or turn prompt
 * nor the late `stopNavigation`'s own stop of the service and of the voice.
 */
class SessionOutputs(
    private val service: ForegroundServiceManager,
    private val speech: SpokenInstructionObserver,
) : ForegroundServiceManager {
    @Volatile
    private var detached = false

    /** The voice for this session's core (`FerrostarCore.spokenInstructionObserver`). */
    val voice: SpokenInstructionObserver = object : SpokenInstructionObserver by speech {
        override fun onSpokenInstructionTrigger(spokenInstruction: SpokenInstruction) {
            if (!detached) speech.onSpokenInstructionTrigger(spokenInstruction)
        }

        override fun stopAndClearQueue() {
            if (!detached) speech.stopAndClearQueue()
        }
    }

    /**
     * The session is ending: what Ferrostar's `stopNavigation` does outside the session is done
     * now (the service stopped, then the voice's queue cleared), and nothing more of this session
     * reaches either.
     */
    fun detach() {
        detached = true
        service.stopService()
        speech.stopAndClearQueue()
    }

    override fun startService(stopNavigation: () -> Unit) {
        if (!detached) service.startService(stopNavigation)
    }

    override fun stopService() {
        if (!detached) service.stopService()
    }

    override fun onNavigationStateUpdated(state: NavigationState) {
        if (!detached) service.onNavigationStateUpdated(state)
    }
}
