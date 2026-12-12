package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How NavigationEngine wires Ferrostar, read from the source: its core and speech engine need the
 * phone (Ferrostar's native library, Android's TextToSpeech), so the parts that can be tested on
 * their own are (nav/RerouteGate, nav/VoiceBinding, nav/TripStopsProvider), and this checks the
 * engine uses them as intended.
 */
class NavigationEngineWiringTest {
    private val root: File = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }
    private val engine = File(root, "nav/NavigationEngine.kt").readText()

    /** The body of the function starting at [signature] (to its closing brace at the same indent). */
    private fun body(signature: String): String {
        val start = engine.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        val indent = engine.lastIndexOf('\n', start).let { start - it - 1 }
        val end = engine.indexOf("\n" + " ".repeat(indent) + "}", start)
        return engine.substring(start, end)
    }

    @Test
    fun everyTripStartsOnAFreshCore() {
        // A core starts its session from the last position it saw (never cleared): a trip after a
        // simulation would start from where the simulation got to, its first prompt one for there.
        val start = body("fun start(")
        val fresh = start.indexOf("val c = buildCore(")
        assertTrue("start() builds its own core", fresh >= 0)
        assertTrue(start.indexOf("core.value = c") > fresh)
        assertTrue(start.indexOf("c.startNavigation(") > fresh)
        // The previous trip's core stops following the GPS first, through its session's gate.
        assertTrue(start.indexOf("end(old)") in 0 until fresh)
        // A reroute the old core asked for is not applied to the new trip.
        assertTrue(engine.contains("if (owner !== core.value) return@ifOpen"))
    }

    @Test
    fun theSpeechEngineIsBoundAndFreedInOrderOnTheSpeechThread() {
        assertTrue(engine.contains("queue = voiceSetup,"))
        assertTrue(engine.contains("startEngine = { tts.start() },"))
        assertTrue(engine.contains("shutdownEngine = { tts.shutdown() },"))
        assertTrue(body("fun prepareVoice(").contains("binding.prepare()"))
        assertTrue(body("fun releaseVoice(").contains("binding.release("))
        // Only the app's own readiness: Ferrostar's flag stays true after the engine is freed.
        assertFalse(engine.contains("isInitializedSuccessfully"))
        assertTrue(engine.contains("engine = { tts.tts?.takeIf { binding.isReady } }"))
        // Ready once initialized (after the voice is chosen); turn prompts held until then.
        assertTrue(body("override fun onTtsInitialized(").contains("binding.onInitialized("))
        assertTrue(body("override fun onSpokenInstructionTrigger(").contains("binding.turnPrompt(text)"))
        assertTrue(body("override fun stopAndClearQueue(").contains("binding.dropHeld()"))
    }

    @Test
    fun theSoundModeDecidesWhatIsSaidAndWhenTheEngineIsBound() {
        // Turn prompts only in Voice; notices by their source (nav/SoundMode).
        val trigger = body("override fun onSpokenInstructionTrigger(")
        assertTrue(trigger.indexOf("if (!soundModeWanted.plays(SoundSource.TURN_PROMPT)) return") in 0 until trigger.indexOf("binding.turnPrompt(text)"))
        assertTrue(engine.contains("speakTurn = { text -> if (soundModeWanted.plays(SoundSource.TURN_PROMPT)) output.speak(text, turn = true) },"))
        val say = body("fun say(")
        assertTrue(say.contains("if (!soundModeWanted.plays(source)) return"))
        assertTrue(say.contains("binding.notice(text)"))
        assertTrue(say.contains("bindForNotice()"))
        assertTrue(body("fun tone(").contains("if (!soundModeWanted.plays(source)) return"))
        // Bound ahead only in Voice; a mode change binds or frees as nav/VoiceLifecycle says; an engine bound
        // for an alert is freed once idle.
        val prepare = body("fun prepareVoice(")
        assertTrue(prepare.indexOf("if (!VoiceLifecycle.bindAhead(soundModeWanted)) return") in 0 until prepare.indexOf("binding.prepare()"))
        assertTrue(engine.contains("when (VoiceLifecycle.onModeChange(from, value, routeActive = currentRoute.value != null, bound = binding.started))"))
        assertTrue(engine.contains("VoiceLifecycle.AfterAlert.FREE -> {"))
        assertTrue(body("private fun bindForNotice(").contains("main.postDelayed(alertLinger, VoiceLifecycle.ALERT_LINGER_MS)"))
        assertTrue(body("fun releaseVoice(").contains("stopAlertLinger()"))
        // No mute of Ferrostar's own is read any more: the mode is the one switch.
        assertFalse(engine.contains("tts.isMuted"))
    }

    @Test
    fun everySessionEndsThroughItsGateAfterTheFixInProgress() {
        // Ferrostar's stopNavigation destroys the session without waiting for a fix it is processing
        // (the crash "NavigationSession object has already been destroyed"): only ever called through
        // the core's gate (nav/SessionGate), which runs it after that fix without making the caller wait.
        assertEquals(1, Regex("""\.stopNavigation\(\)""").findAll(engine).count())
        val end = body("private fun end(")
        assertTrue(end.contains("c.gate.close { c.stopNavigation() }"))
        // What the end does to the shared notification service and voice is done at once, before the
        // session's own end, which may come a moment later (nav/SessionOutputs).
        assertTrue(end.indexOf("c.outputs.detach()") in 0 until end.indexOf("c.gate.close {"))
        assertTrue(end.indexOf("if (!c.gate.isOpen) return") in 0 until end.indexOf("c.outputs.detach()"))
        // A trip being ended counts as over for a settings change, which is applied then, not held for later.
        assertTrue(body("fun configure(").contains("running != null && running.gate.isOpen && running.state.value.tripState is"))
        // Each core follows the GPS through its own gate, with the app's step check inside it.
        val build = body("private fun buildCore(")
        assertTrue(build.contains("val fixes = GatedLocationProvider(provider, SessionGate()) { fix -> beforeFix(c, fix) }"))
        assertTrue(build.contains("locationProvider = fixes,"))
        assertFalse(engine.contains("locationProvider = provider,"))
        // Each core reaches the notification service and the voice through its own outputs.
        assertTrue(build.contains("val outputs = SessionOutputs(serviceManager, voice)"))
        assertTrue(build.contains("foregroundServiceManager = outputs,"))
        assertTrue(build.contains("c.spokenInstructionObserver = outputs.voice"))
        assertFalse(engine.contains("foregroundServiceManager = serviceManager"))
        assertFalse(engine.contains("spokenInstructionObserver = voice\n"))
        // A trip's end ends its session first; a new trip or leg ends the one it replaces before it changes
        // anything under it; so does the notification's End and a settings change after a trip completed.
        val stop = body("fun stop(")
        assertTrue(stop.indexOf("core.value?.let(::end)") in 0 until stop.indexOf("currentRoute.value = null"))
        val start = body("fun start(")
        assertTrue(start.indexOf("end(old)") in 0 until start.indexOf("provider.delegate ="))
        assertTrue(start.indexOf("end(old)") < start.indexOf("currentRoute.value = route"))
        assertTrue(body("fun requestStop(").contains("?.let(::end)"))
        assertTrue(body("fun configure(").contains("running?.takeIf { it.state.value.tripState !is TripState.Idle }?.let(::end)"))
        // Steps passed by the app and new routes go into the session only while it is open.
        assertEquals(2, Regex("""replaceRoute\(first""").findAll(engine).count())
        assertEquals(2, Regex("""gate\.ifOpen \{""").findAll(engine).count())
        assertFalse(File(root, "nav/NavigationServiceManager.kt").readText().contains("stop?.invoke()"))
    }

    @Test
    fun aFailedRerouteReachesTheTurnCard() {
        assertTrue(engine.contains("onReroute = { failure -> rerouteFailedFlow.value = failure != null }"))
        assertTrue(body("fun start(").contains("rerouteFailedFlow.value = false"))
        assertTrue(body("fun stop(").contains("rerouteFailedFlow.value = false"))
        val overlay = File(root, "ui/NavigationOverlay.kt").readText()
        assertTrue(overlay.contains("rerouteFailed = rerouting && rerouteFailed"))
    }
}
