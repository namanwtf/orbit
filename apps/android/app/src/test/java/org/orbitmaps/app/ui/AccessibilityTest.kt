package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.ui.HudAnnouncer.Step
import org.orbitmaps.app.ui.theme.ReduceMotion

class HudAnnouncerTest {
    /** A drive toward a left turn 400 m ahead, one fix per ~15 m, then the next step. */
    private fun approach(verb: String, target: String, atM: Double, fromM: Int) =
        (fromM downTo 0 step 15).map { d -> Step(verb, target, atM, "$d m") }

    @Test
    fun announcesEachManeuverOnceNotTheCountdown() {
        val a = HudAnnouncer()
        val first = approach("Turn left", "Main Street", 2_000.0, 400)
        val texts = first.map { a.update(it, reroutingNow = false, cameraDistance = null) }
        assertEquals(1, a.count)
        assertEquals("Turn left, Main Street, in 400 m", texts.first())
        // Every later fix leaves the live text as it was: no new announcement.
        assertEquals(1, texts.toSet().size)

        val second = approach("Turn right", "", 1_200.0, 800)
        second.forEach { a.update(it, false, null) }
        assertEquals(2, a.count)
        assertEquals("Turn right, in 800 m", a.text)
    }

    @Test
    fun theSameVerbAndRoadAtAnotherJunctionIsANewStep() {
        val a = HudAnnouncer()
        a.update(Step("Turn left", "", 3_000.0, "300 m"), false, null)
        // Small jitter of the maneuver point between fixes is the same step.
        a.update(Step("Turn left", "", 3_000.0 + HudAnnouncer.SAME_STEP_M / 2, "280 m"), false, null)
        assertEquals(1, a.count)
        a.update(Step("Turn left", "", 2_500.0, "500 m"), false, null)
        assertEquals(2, a.count)
    }

    @Test
    fun rerouteIsSaidOnceAndTheNewRouteAfterIt() {
        val a = HudAnnouncer()
        a.update(Step("Turn left", "A", 2_000.0, "200 m"), false, null)
        repeat(5) { a.update(Step("Turn left", "A", 2_000.0, "190 m"), reroutingNow = true, cameraDistance = null) }
        assertEquals(2, a.count)
        assertEquals("Rerouting", a.text)
        a.update(Step("Make a U-turn", "", 2_400.0, "50 m"), false, null)
        assertEquals(3, a.count)
        assertEquals("Make a U-turn, in 50 m", a.text)
    }

    @Test
    fun cameraIsSaidWhenItComesIntoRangeOnly() {
        val a = HudAnnouncer()
        val s = Step("Continue", "A1", 9_000.0, "5 km")
        a.update(s, false, null)
        a.update(s, false, "400 m")
        a.update(s, false, "350 m")
        a.update(s, false, "300 m")
        assertEquals(2, a.count)
        assertEquals("Speed camera ahead, in 400 m", a.text)
        // Passed: the next camera is announced again.
        a.update(s, false, null)
        a.update(s, false, "450 m")
        assertEquals(3, a.count)
    }

    @Test
    fun aManeuverAndACameraInTheSameFixMakeOneAnnouncement() {
        val a = HudAnnouncer()
        a.update(Step("Keep right", "A10", 5_000.0, "1 km"), false, "500 m")
        assertEquals(1, a.count)
        assertEquals("Keep right, A10, in 1 km. Speed camera ahead, in 500 m", a.text)
    }

    @Test
    fun withVoiceGuidanceOnlyTheRerouteIsAnnounced() {
        val a = HudAnnouncer()
        a.update(Step("Turn left", "A", 2_000.0, "300 m"), false, null, voiceSpeaks = true)
        a.update(Step("Turn left", "A", 2_000.0, "250 m"), false, "400 m", voiceSpeaks = true)
        assertEquals(0, a.count)
        a.update(Step("Turn left", "A", 2_000.0, "200 m"), true, "350 m", voiceSpeaks = true)
        assertEquals(1, a.count)
        assertEquals("Rerouting", a.text)
        // Muting mid-step announces the next step, not the one the voice already said.
        a.update(Step("Turn left", "A", 2_000.0, "150 m"), false, "300 m", voiceSpeaks = false)
        assertEquals(1, a.count)
        a.update(Step("Turn right", "B", 1_000.0, "1 km"), false, null, voiceSpeaks = false)
        assertEquals(2, a.count)
    }

    @Test
    fun inAlertsOnlyTheStepsAreAnnouncedButNotTheCameraTheVoiceSays() {
        val a = HudAnnouncer()
        a.update(Step("Turn left", "A", 2_000.0, "300 m"), false, "400 m", voiceSpeaks = false, voiceSaysCameras = true)
        assertEquals(1, a.count)
        assertEquals("Turn left, A, in 300 m", a.text)
        // Muted: the voice says no camera either, so the live region does.
        val m = HudAnnouncer()
        m.update(Step("Turn left", "A", 2_000.0, "300 m"), false, "400 m", voiceSpeaks = false, voiceSaysCameras = false)
        assertEquals("Turn left, A, in 300 m. Speed camera ahead, in 400 m", m.text)
    }

    @Test
    fun nothingIsSaidBeforeTheFirstStep() {
        val a = HudAnnouncer()
        assertNull(a.update(null, false, null))
        assertEquals(0, a.count)
    }

    @Test
    fun eachWalkNoteIsSaidOnceAsItsDistanceCountsDown() {
        val a = HudAnnouncer()
        val step = Step("Turn left", "Canal Path", 2_000.0, "300 m")
        a.update(step, false, null, note = HudAnnouncer.Note("steps@1200", "Steps in 80 m"))
        assertEquals(1, a.count)
        assertEquals("Turn left, Canal Path, in 300 m. Steps in 80 m", a.text)
        // The same steps, closer: not again; nor after the note blinks off and back.
        a.update(step, false, null, note = HudAnnouncer.Note("steps@1200", "Steps in 40 m"))
        a.update(step, false, null, note = null)
        a.update(step, false, null, note = HudAnnouncer.Note("steps@1200", "Steps ahead"))
        assertEquals(1, a.count)
        // The next thing on the walk is new.
        a.update(step, false, null, note = HudAnnouncer.Note("footbridge@1500", "Footbridge in 90 m"))
        assertEquals(2, a.count)
        assertEquals("Footbridge in 90 m", a.text)
    }

    @Test
    fun walkNotesAreSaidWithVoiceGuidanceOnBecauseTheVoiceDoesNotSayThem() {
        val a = HudAnnouncer()
        a.update(Step("Turn left", "A", 2_000.0, "300 m"), false, null, voiceSpeaks = true, note = HudAnnouncer.Note("underpass@900", "Underpass in 60 m"))
        assertEquals(1, a.count)
        assertEquals("Underpass in 60 m", a.text)
    }
}

class FontScaleCapTest {
    @Test
    fun smallScalesAreLeftAlone() {
        // 34 sp at scale 1.3 on a 2.75 density phone: 34 * 1.3 * 2.75 px, under the 1.5 cap.
        val scaled = 34f * 1.3f * 2.75f
        assertEquals(scaled, FontScaleCap.cappedPx(34f, scaled, 2.75f, FontScaleCap.HUD_NUMBERS), 1e-3f)
    }

    @Test
    fun twoHundredPercentStopsAtTheCap() {
        val px = FontScaleCap.cappedPx(34f, 34f * 2f * 3f, 3f, FontScaleCap.HUD_NUMBERS)
        assertEquals(34f * 1.5f * 3f, px, 1e-3f)
        // Never below the size at scale 1.
        assertTrue(px >= 34f * 3f)
    }

    @Test
    fun signsGrowAtMostThirtyPercent() {
        assertEquals(1f, FontScaleCap.signScale(0.85f), 0f)
        assertEquals(1.15f, FontScaleCap.signScale(1.15f), 0f)
        assertEquals(FontScaleCap.SIGNS, FontScaleCap.signScale(2f), 0f)
    }
}

class ReduceMotionTest {
    @Test
    fun removeAnimationsIsEitherScaleAtZero() {
        assertTrue(ReduceMotion.fromScales(0f, 0f))
        assertTrue(ReduceMotion.fromScales(0f, 1f))
        assertTrue(ReduceMotion.fromScales(1f, 0f))
        assertTrue(!ReduceMotion.fromScales(1f, 1f))
        assertTrue(!ReduceMotion.fromScales(0.5f, 1.5f))
    }

    @Test
    fun cameraMovesBecomeInstant() {
        assertEquals(900, ReduceMotion.cameraMs(900, reduced = false))
        // MapLibre refuses 0 for an animated move: one millisecond is one frame.
        assertEquals(1, ReduceMotion.cameraMs(900, reduced = true))
        assertEquals(700, ReduceMotion.fitMs(700, reduced = false))
        assertEquals(0, ReduceMotion.fitMs(700, reduced = true))
        assertEquals(0, ReduceMotion.tweenMs(220, reduced = true))
    }
}

class TripPillTextTest {
    @Test
    fun saysDistanceTimeAndArrival() {
        assertEquals("12 km and 15 min to go, arriving at 14:32", TripPillText.spoken("12 km", "15 min", "14:32", simulated = false))
        assertEquals("800 m and 2 min to go, arriving at 9:05 PM, simulated", TripPillText.spoken("800 m", "2 min", "9:05 PM", simulated = true))
    }
}
