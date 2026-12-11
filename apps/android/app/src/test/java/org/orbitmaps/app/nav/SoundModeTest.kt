package org.orbitmaps.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Voice, Alerts only and Mute (nav/SoundMode): what each lets be heard, the button's cycle and the stored mode. */
class SoundModeTest {
    private val root: File = listOf(File("src/main/java/org/orbitmaps/app"), File("app/src/main/java/org/orbitmaps/app")).first { it.isDirectory }

    @Test
    fun turnByTurnIsGuidanceAndTheSafetyWarningsAreAlerts() {
        val guidance = listOf(
            SoundSource.TURN_PROMPT, SoundSource.REROUTE, SoundSource.DESTINATION_CHANGED, SoundSource.STOP_REACHED, SoundSource.STOP_CHANGED,
            SoundSource.LEG_FAILED, SoundSource.ARRIVAL, SoundSource.ARRIVAL_CHIME, SoundSource.SERVICE_REMINDER,
            SoundSource.BREAK_REMINDER,
        )
        val alerts = listOf(SoundSource.SPEED_CAMERA, SoundSource.OVER_LIMIT_TONE, SoundSource.AVERAGE_SPEED_ZONE, SoundSource.RAIL_CROSSING, SoundSource.SPEED_BREAKER, SoundSource.LOCATION_OFF)
        assertEquals(SoundSource.entries.toSet(), (guidance + alerts).toSet())
        for (s in guidance) assertEquals(s.name, SoundKind.GUIDANCE, s.kind)
        for (s in alerts) assertEquals(s.name, SoundKind.ALERT, s.kind)
    }

    @Test
    fun voiceSaysEverythingAlertsOnlyTheAlertsMuteNothing() {
        for (s in SoundSource.entries) {
            assertTrue(s.name, SoundMode.VOICE.plays(s))
            assertEquals(s.name, s.kind == SoundKind.ALERT, SoundMode.ALERTS.plays(s))
            assertFalse(s.name, SoundMode.MUTE.plays(s))
        }
        // The owner's complaint: muted, the camera warning and the speeding tone went too. Alerts only keeps them, without turns.
        assertTrue(SoundMode.ALERTS.plays(SoundSource.SPEED_CAMERA))
        assertTrue(SoundMode.ALERTS.plays(SoundSource.OVER_LIMIT_TONE))
        assertFalse(SoundMode.ALERTS.plays(SoundSource.TURN_PROMPT))
    }

    @Test
    fun theTableInTheCodeNamesEverySource() {
        val doc = File(root, "nav/SoundMode.kt").readText()
        for (s in SoundSource.entries) {
            val row = doc.lines().firstOrNull { it.trimStart().startsWith("* | [${s.name}]") }
            assertTrue("${s.name} has a row in the table", row != null)
            assertTrue("${s.name}'s row says ${s.kind}", row!!.contains(if (s.kind == SoundKind.ALERT) "| alert " else "| guidance "))
        }
    }

    @Test
    fun everySpokenNoticeNamesItsSource() {
        // Nothing reaches the speaker without being classified: every call names a SoundSource.
        val calls = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            Regex("""engine\.(say|tone)\(""").findAll(f.readText()).map { m -> f.name to f.readText().substring(m.range.first).lineSequence().take(2).joinToString(" ") }
        }.toList()
        assertTrue(calls.size >= 15)
        for ((file, call) in calls) assertTrue("$file: $call", call.contains("SoundSource."))
    }

    @Test
    fun theButtonCyclesVoiceAlertsOnlyMute() {
        assertEquals(SoundMode.ALERTS, SoundMode.VOICE.next)
        assertEquals(SoundMode.MUTE, SoundMode.ALERTS.next)
        assertEquals(SoundMode.VOICE, SoundMode.MUTE.next)
        for (m in SoundMode.entries) assertEquals(m, m.next.next.next)
        // Each change is said on screen, differently.
        assertEquals(3, SoundMode.entries.map { it.changedText }.toSet().size)
    }

    @Test
    fun onlyVoiceKeepsTheSpeechEngineForTheTrip() {
        assertTrue(SoundMode.VOICE.holdsVoice)
        assertFalse(SoundMode.ALERTS.holdsVoice)
        assertFalse(SoundMode.MUTE.holdsVoice)
    }

    @Test
    fun theOldVoiceSwitchBecomesAMode() {
        // Never stored: Voice, as before.
        assertEquals(SoundMode.VOICE, SoundMode.read(stored = null, legacyVoice = null))
        // "Voice guidance" off (the old mute) becomes Mute; on stays Voice.
        assertEquals(SoundMode.MUTE, SoundMode.read(stored = null, legacyVoice = false))
        assertEquals(SoundMode.VOICE, SoundMode.read(stored = null, legacyVoice = true))
        // A stored mode wins, and every mode reads back as itself.
        for (m in SoundMode.entries) {
            assertEquals(m, SoundMode.read(m.name, legacyVoice = null))
            assertEquals(m, SoundMode.read(m.name, legacyVoice = false))
        }
        // A name this build does not know: the old rule.
        assertEquals(SoundMode.MUTE, SoundMode.read("LOUDER", legacyVoice = false))
        assertEquals(SoundMode.VOICE, SoundMode.read("LOUDER", legacyVoice = null))
    }
}
