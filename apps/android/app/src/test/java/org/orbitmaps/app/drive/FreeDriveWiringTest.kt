package org.orbitmaps.app.drive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * How free drive is started, read from the sources: its spoken camera warnings follow the
 * "Voice guidance" setting, and "Drive" without location asks for location (not only for
 * notifications, then "Allow location to drive.").
 */
class FreeDriveWiringTest {
    private fun source(path: String): String =
        listOf(File("src/main/java/org/orbitmaps/app/$path"), File("app/src/main/java/org/orbitmaps/app/$path")).first { it.isFile }.readText()

    /** The body of the function starting at [signature] (to its closing brace at the same indent). */
    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature)
        assertTrue("$signature not found", start >= 0)
        val indent = text.lastIndexOf('\n', start).let { start - it - 1 }
        val end = text.indexOf("\n" + " ".repeat(indent) + "}", start)
        return text.substring(start, end)
    }

    @Test
    fun theVoiceOfAFreeDriveFollowsTheSetting() {
        // Before: the speech engine kept the mute of the last trip, so with Voice guidance off in
        // Settings a free drive still said "Speed camera ahead" (and a muted last trip silenced it).
        // Now there is one sound mode, kept in the settings, that every drive uses: the engine starts
        // with the stored one and stores each change, so a free drive sets none of its own.
        val start = body(source("AppViewModel.kt"), "fun startFreeDrive(")
        assertFalse(start.contains("soundMode"))
        assertTrue(start.contains("freeDrive.start()"))
        val app = source("OrbitApp.kt")
        assertTrue(app.contains("engine.soundMode = settings.value.sound"))
        assertTrue(app.contains("engine.onSoundModeChange = { mode -> settings.update { it.copy(sound = mode) } }"))
        assertTrue(app.contains("settings.settings.map { it.sound }.distinctUntilChanged().collect { engine.soundMode = it }"))
    }

    @Test
    fun driveWithoutLocationAsksForLocationFirst() {
        val activity = source("MainActivity.kt")
        val start = body(activity, "private fun startFreeDrive(")
        val ask = start.indexOf("askLocation(byUser = true)")
        assertTrue(ask > 0)
        assertTrue("location before the notification question", ask < start.indexOf("POST_NOTIFICATIONS"))
        // Allowed: the drive starts; refused: the view model says why (the decision: location/LocationAsk).
        assertTrue(activity.contains("LocationAsk.Then.START_FREE_DRIVE -> startFreeDrive()"))
        assertTrue(activity.contains("LocationAsk.Then.FREE_DRIVE_REFUSED -> vm.startFreeDrive()"))
        assertTrue(start.contains("locationAsk = locationAsk.copy(freeDriveAfter = true)"))
    }

    @Test
    fun theWelcomePageShowsTheAppsMessages() {
        // "Allow location" when Android no longer asks, or "Download" offline, answer with a message that was
        // drawn under the welcome page, so the tap seemed to do nothing.
        val onboarding = body(source("ui/Onboarding.kt"), "fun OnboardingScreen(")
        assertTrue(onboarding.contains("vm.message.collectAsStateWithLifecycle()"))
        assertTrue(onboarding.contains("AlertChip("))
    }

    @Test
    fun aSecondLocationQuestionJoinsTheOneShowing() {
        // A cold start from the Drive shortcut asked twice: Android cancelled the second question with an empty
        // answer, read as a refusal, so the drive never started after Allow.
        val activity = source("MainActivity.kt")
        val ask = body(activity, "private fun askLocation(")
        assertTrue(ask.contains("locationAsk.ask(byUser)"))
        assertTrue(ask.contains("if (show) locationPermission.launch("))
        // What waits on the answer survives a recreation.
        assertTrue(activity.contains("outState.putString(STATE_LOCATION_ASK, locationAsk.encode())"))
        assertTrue(activity.contains("LocationAsk.decode(savedInstanceState.getString(STATE_LOCATION_ASK))"))
    }
}
