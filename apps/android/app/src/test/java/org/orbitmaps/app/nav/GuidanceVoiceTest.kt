package org.orbitmaps.app.nav

import android.content.ContextWrapper
import android.media.AudioManager
import com.stadiamaps.ferrostar.core.NavigationState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.R
import org.orbitmaps.app.car.CarGuidanceMapper
import org.orbitmaps.app.drive.FreeDriveController
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.geo.haversine
import org.orbitmaps.app.guidance.RouteGuidance
import org.orbitmaps.app.lanes.LaneFixtures
import org.orbitmaps.app.service.NavigationService
import org.orbitmaps.guidance.UnitSystem
import org.orbitmaps.guidance.phrasing.ManeuverKind
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.RouteStep
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import java.time.Instant
import java.util.UUID
import org.orbitmaps.app.format.UnitSystem as AppUnits

/**
 * Turn prompts and the turn card on a real route: the online Valhalla answer Connaught Place →
 * Noida Sector 18 (src/test/resources/lanes/delhi-cp-noida18-online.json), with its voice
 * instructions. Step 1 drives up to Connaught Place's Inner Circle (exit 11), step 3 to Mandi
 * House (exit 3); each count is on the step that starts at the roundabout entry.
 */
class GuidanceVoiceTest {
    private val json = JSONObject(LaneFixtures.text("delhi-cp-noida18-online.json")).getJSONObject("route")

    /** Polyline with 6 decimals, the inverse of [LaneFixtures.decode]. */
    private fun encode(points: List<GeographicCoordinate>): String {
        val out = StringBuilder()
        var lat = 0L
        var lon = 0L
        for (p in points) {
            val la = Math.round(p.lat * 1e6)
            val lo = Math.round(p.lng * 1e6)
            for (d in listOf(la - lat, lo - lon)) {
                var v = if (d < 0) (d shl 1).inv() else d shl 1
                while (v >= 0x20) {
                    out.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
                    v = v shr 5
                }
                out.append((v + 63).toInt().toChar())
            }
            lat = la
            lon = lo
        }
        return out.toString()
    }

    /**
     * The web prototype kept the route's geometry but not each step's: each step gets its stretch
     * of the route line back, cut by the step lengths, so the route reads as the router sent it.
     */
    private fun withStepGeometry(route: JSONObject): JSONObject {
        val r = route.getJSONArray("routes").getJSONObject(0)
        val line = LaneFixtures.decode(r.getString("geometry"))
        val cum = DoubleArray(line.size)
        for (k in 1 until line.size) {
            cum[k] = cum[k - 1] + haversine(LngLat(line[k - 1].lng, line[k - 1].lat), LngLat(line[k].lng, line[k].lat))
        }
        val steps = r.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        val total = (0 until steps.length()).sumOf { steps.getJSONObject(it).getDouble("distance") }
        val scale = cum.last() / total
        var a = 0.0
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i)
            val b = a + s.getDouble("distance") * scale
            val from = cum.indexOfLast { it <= a + 1e-6 }.coerceAtLeast(0)
            val to = cum.indexOfFirst { it >= b - 1e-6 }.let { if (it < 0) line.size - 1 else it }.coerceAtLeast(from)
            val pts = line.subList(from, to + 1).let { if (it.size < 2) listOf(it.first(), it.first()) else it }
            s.put("geometry", encode(pts))
            a = b
        }
        return route
    }

    /** The fixture as Ferrostar sees it, voice instructions included (LaneFixtures leaves them out). */
    private val route: Route = run {
        val base = LaneFixtures.ferrostarRoute(withStepGeometry(JSONObject(json.toString())).toString())
        val steps = json.getJSONArray("routes").getJSONObject(0).getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        val withVoice = base.steps.mapIndexed { i, s ->
            val v = steps.getJSONObject(i).optJSONArray("voiceInstructions")
            val spoken = if (v == null) {
                emptyList()
            } else {
                (0 until v.length()).map { k ->
                    val o = v.getJSONObject(k)
                    SpokenInstruction(o.getString("announcement"), null, o.getDouble("distanceAlongGeometry"), UUID.randomUUID())
                }
            }
            s.copy(spokenInstructions = spoken)
        }
        base.copy(steps = withVoice)
    }
    private val steps: List<RouteStep> get() = route.steps
    private val info = RouteInfo(route, 0)

    private fun prompt(step: Int, text: String): SpokenInstruction = steps[step].spokenInstructions.single { it.text.startsWith(text) }

    private fun location(c: GeographicCoordinate) = UserLocation(c, 5.0, null, Instant.ofEpochMilli(1_000), null)

    /** Ferrostar's trip state on step [from], [toNext] metres before its maneuver. */
    private fun trip(from: Int, toNext: Double): TripState.Navigating {
        val at = steps[from].geometry.first()
        return TripState.Navigating(
            currentStepGeometryIndex = 0uL,
            userLocation = location(at),
            snappedUserLocation = location(at),
            remainingSteps = steps.drop(from),
            remainingWaypoints = emptyList(),
            progress = TripProgress(distanceToNextManeuver = toNext, distanceRemaining = 15_000.0, durationRemaining = 1_200.0, durationToNextManeuver = 30.0),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = steps[from].visualInstructions.firstOrNull(),
            spokenInstruction = null,
            annotationJson = null,
        )
    }

    // ---- Roundabout exits ---------------------------------------------------------

    @Test
    fun theExitCountIsOnTheStepAtTheRoundaboutEntry() {
        assertEquals("rotary", Maneuver.typeName(steps[3].visualInstructions[0].primaryContent.maneuverType))
        assertNull(steps[3].roundaboutExitNumber)
        assertEquals(3, Maneuver.roundaboutExit(steps[3].visualInstructions[0].primaryContent, steps[4]))
        assertEquals(11, Maneuver.roundaboutExit(steps[1].visualInstructions[0].primaryContent, steps[2]))
        // Not a roundabout ahead: no count, even where the next step carries one.
        assertNull(Maneuver.roundaboutExit(steps[2].visualInstructions[0].primaryContent, steps[3]))
        assertNull(Maneuver.roundaboutExit(steps[5].visualInstructions[0].primaryContent, steps[6]))
    }

    @Test
    fun theTurnCardSaysWhichExit() {
        val hud = HudState.from(trip(3, 400.0), info, null)
        assertEquals(3, hud.maneuver.exit)
        assertEquals("Take the 3rd exit", hud.verb)
        assertEquals("onto Sikandra Road", hud.target)
        // The "Then" pill: the Inner Circle 24 m after the first turn, its own exit.
        val start = HudState.from(trip(0, 16.0), info, null)
        assertEquals("rotary", start.then?.type)
        assertEquals(11, start.then?.exit)
        assertEquals("Take the 11th exit", start.then?.verb())
    }

    @Test
    fun theNotificationAndTheCarScreenSayWhichExit() {
        val m = NavigationServiceManager(ContextWrapper(null))
        try {
            m.onNavigationStateUpdated(NavigationState(trip(3, 400.0), emptyList(), false))
            val notice = NavigationServiceManager.guidance.value
            assertNotNull(notice)
            assertEquals(3, notice!!.maneuver.exit)
            assertEquals("Take the 3rd exit", notice.maneuver.verb())
            val car = CarGuidanceMapper.from(notice, Units(AppUnits.METRIC, "IN"), 0L, "Noida")
            assertEquals("Take the 3rd exit onto Sikandra Road", car.step.cue)
            assertEquals(3, car.step.kind.roundaboutExit)
        } finally {
            m.stopService()
        }
    }

    @Test
    fun theVoiceSaysWhichExit() {
        val g = RouteGuidance.build(route, UnitSystem.METRIC)
        assertEquals(3, g.step(3)!!.maneuver.roundaboutExit)
        assertEquals(11, g.step(1)!!.maneuver.roundaboutExit)
        val text = VoiceText(units = { UnitSystem.METRIC }).textFor(route, prompt(3, "In 500"))!!
        assertTrue(text, text.startsWith("In 500 metres"))
        assertTrue(text, "take the third exit" in text)
        assertTrue(text, "Sikandra Road" in text)
    }

    @Test
    fun aRoundaboutPromptDoesNotThenExitTheRoundabout() {
        // Step 4 is the 102 m inside Mandi House, typed "exit rotary": not a maneuver after the entry.
        assertEquals("exit rotary", Maneuver.bannerType(steps[4]))
        val v = VoiceText(units = { UnitSystem.METRIC })
        assertEquals(
            "In 500 metres, at the roundabout, take the third exit onto Sikandra Road",
            v.textFor(route, prompt(3, "In 500")),
        )
        assertEquals("At the roundabout, take the third exit onto Sikandra Road", v.textFor(route, prompt(3, "Enter Mandi House")))
        val g = RouteGuidance.build(route, UnitSystem.METRIC)
        assertNull(g.thenFor(3, steps[4].distance))
        // The turn card's "Then" pill neither.
        assertNull(HudState.from(trip(3, 400.0), info, null).then)
        // Other close maneuvers keep theirs.
        assertNotNull(g.thenFor(0, steps[1].distance))
        assertTrue(Maneuver.chainsThen("turn", "rotary"))
        assertFalse(Maneuver.chainsThen("rotary", "exit rotary"))
        assertFalse(Maneuver.chainsThen("roundabout", "exit roundabout"))
    }

    @Test
    fun ordinalsForTheCard() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "103rd"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 103).map(Maneuver::ordinal))
    }

    // ---- The last prompt before a maneuver --------------------------------------------

    @Test
    fun theLastPromptSaysWhatToDoNowWithNoDistance() {
        val v = VoiceText(units = { UnitSystem.METRIC })
        // Valhalla: "In 500 meters, Bear right." at 456 m, then "Bear right." at 109 m.
        val early = v.textFor(route, prompt(5, "In 500"))!!
        val last = v.textFor(route, prompt(5, "Bear right"))!!
        assertTrue(early, early.startsWith("In 450 metres, bear right"))
        assertFalse(last, last.startsWith("In "))
        assertTrue(last, last.startsWith("Bear right"))
        // The roundabout: at 139 m "At the roundabout, take the third exit", not "In 150 metres, …".
        val roundabout = v.textFor(route, prompt(3, "Enter Mandi House"))!!
        assertTrue(roundabout, roundabout.startsWith("At the roundabout, take the third exit"))
        // A long step's first prompt keeps its distance.
        val far = v.textFor(route, prompt(12, "In 700"))!!
        assertTrue(far, far.startsWith("In 700 metres"))
        val exit = v.textFor(route, prompt(12, "Take the AH1 exit"))!!
        assertFalse(exit, exit.startsWith("In "))
    }

    @Test
    fun aPromptAFewSecondsAwayDropsTheDistance() {
        val p = prompt(5, "In 500")
        assertFalse(VoiceText.atManeuver(steps[5], p, null))
        assertFalse(VoiceText.atManeuver(steps[5], p, 20.0)) // 23 s away
        assertTrue(VoiceText.atManeuver(steps[5], p, 70.0)) // 6.5 s away
        assertFalse(VoiceText.atManeuver(steps[5], p, 0.5)) // standing: no time rule
        assertTrue(VoiceText.atManeuver(steps[5], prompt(5, "Bear right"), null))
        val fast = VoiceText(units = { UnitSystem.METRIC }, speedMps = { 70.0 }).textFor(route, p)!!
        assertTrue(fast, fast.startsWith("Bear right"))
    }

    @Test
    fun aStepsOnlyPromptWithADistanceKeepsIt() {
        assertTrue(VoiceText.routerSaysDistance("In 1 kilometer, Take the exit on the right."))
        assertTrue(VoiceText.routerSaysDistance("In 1.5 kilometers, Enter the roundabout."))
        assertTrue(VoiceText.routerSaysDistance("Continue for 900 meters."))
        assertFalse(VoiceText.routerSaysDistance("Bear right."))
        assertFalse(VoiceText.routerSaysDistance("Enter Inner Circle and take the exit onto Radial Road 7."))
        // A step whose only prompt is the router's "Continue for 5 kilometers" keeps the distance.
        val lone = steps[12].copy(spokenInstructions = listOf(prompt(12, "Continue for")))
        assertFalse(VoiceText.atManeuver(lone, lone.spokenInstructions.single(), null))
    }

    // ---- Arrival prompts ------------------------------------------------------------

    @Test
    fun noThenAroundTheArrival() {
        val g = RouteGuidance.build(route, UnitSystem.METRIC)
        assertEquals(ManeuverKind.ARRIVE, g.step(21)!!.maneuver.kind)
        // "Turn right" 14 m before the destination: no "Then your destination is ahead".
        val turn = g.instruction(20, null, null, steps[21].distance)!!.spoken
        assertFalse(turn, "Then" in turn)
        assertTrue(turn, turn.startsWith("Turn right"))
        // At the destination: nothing after "You have arrived".
        val arrived = g.instruction(21, null, null, steps[22].distance)!!.spoken
        assertFalse(arrived, "Then" in arrived)
        assertTrue(arrived, arrived.startsWith("You have arrived"))
        // Close turns still get their "Then".
        assertNotNull(g.thenFor(19, steps[20].distance))
        val close = g.instruction(19, null, null, steps[20].distance)!!.spoken
        assertTrue(close, ". Then turn right" in close)
        // Through the voice too.
        val said = VoiceText(units = { UnitSystem.METRIC }).textFor(route, prompt(20, "Turn right"))!!
        assertFalse(said, "Then" in said)
    }

    @Test
    fun theRoutersOwnTextLosesItsArrivalThen() {
        assertEquals("Turn right.", VoiceText.tidyRouterText("Turn right. Then You will arrive at your destination."))
        assertEquals("Turn left. Then turn right.", VoiceText.tidyRouterText("Turn left. Then Turn right."))
        assertEquals("Drive southeast. Then turn left.", VoiceText.tidyRouterText("Drive southeast. Then Turn left."))
        assertEquals("You have arrived at your destination.", VoiceText.tidyRouterText("You have arrived at your destination."))
        assertEquals("In 500 meters, Bear right.", VoiceText.tidyRouterText("In 500 meters, Bear right."))
        // Without guidance-core's phrasing (a prompt not on the route): the router's text, tidied.
        val stray = SpokenInstruction("Turn right. Then You will arrive at your destination.", null, 14.0, UUID.randomUUID())
        assertEquals("Turn right.", VoiceText(units = { UnitSystem.METRIC }).textFor(null, stray))
    }

    // ---- Speaking over other audio ------------------------------------------------------

    @Test
    fun aTurnPromptGoesBeforeQueuedNotices() {
        val q = PromptQueue()
        val camera = q.add("Speed camera ahead, limit 60", turn = false)
        assertFalse(camera.flush)
        val stop = q.add("Next stop: fuel station", turn = false)
        assertFalse(stop.flush)
        val turn = q.add("Turn left", turn = true)
        assertTrue(turn.flush)
        assertEquals(listOf("Turn left", "Speed camera ahead, limit 60", "Next stop: fuel station"), turn.speak.map { it.text })
        assertEquals(turn.speak, q.pending())
        // The engine reports the cut-off ones as stopped: they are still to be said.
        assertFalse(q.finished(camera.speak.single().id))
        assertFalse(q.finished(stop.speak.single().id))
        assertEquals(3, q.pending().size)
        // Behind a turn prompt, everything queues in order.
        val next = q.add("Then keep right", turn = true)
        assertFalse(next.flush)
        val notice = q.add("Average speed check", turn = false)
        assertFalse(notice.flush)
        // Focus goes back once the last one is done.
        for (u in q.pending().dropLast(1)) assertFalse(q.finished(u.id))
        assertTrue(q.finished(q.pending().single().id))
        assertTrue(q.isEmpty)
    }

    @Test
    fun aTurnPromptAloneIsQueuedPlainly() {
        val q = PromptQueue()
        val turn = q.add("Turn left", turn = true)
        assertFalse(turn.flush)
        assertEquals(1, turn.speak.size)
        q.clear()
        assertTrue(q.isEmpty)
    }

    @Test
    fun nothingIsSaidIntoACallWhenFocusIsRefused() {
        assertTrue(VoiceFocus.shouldSpeak(granted = true, audioMode = AudioManager.MODE_IN_CALL))
        assertFalse(VoiceFocus.shouldSpeak(granted = false, audioMode = AudioManager.MODE_IN_CALL))
        assertFalse(VoiceFocus.shouldSpeak(granted = false, audioMode = AudioManager.MODE_IN_COMMUNICATION))
        assertTrue(VoiceFocus.shouldSpeak(granted = false, audioMode = AudioManager.MODE_NORMAL))
        assertTrue(VoiceFocus.shouldSpeak(granted = false, audioMode = AudioManager.MODE_RINGTONE))
    }

    // ---- GPS signal lost, location off ---------------------------------------------------

    @Test
    fun guidanceLosesTheSignalLikeFreeDrive() {
        assertEquals(FreeDriveController.GPS_LOST_MS, GpsSignal.lostAfterMs(1_000L))
        assertEquals(4_500L, GpsSignal.lostAfterMs(2_000L))
        assertEquals(GpsSignal.Line.NONE, GpsSignal.line(simulating = false, locationOff = false, lost = false, estimating = false))
        assertEquals(GpsSignal.Line.ESTIMATING, GpsSignal.line(simulating = false, locationOff = false, lost = true, estimating = true))
        // Dead reckoning gave up: nothing is estimated any more, the chip says so.
        assertEquals(GpsSignal.Line.LOST, GpsSignal.line(simulating = false, locationOff = false, lost = true, estimating = false))
        assertEquals(GpsSignal.Line.LOCATION_OFF, GpsSignal.line(simulating = false, locationOff = true, lost = true, estimating = true))
        assertEquals(GpsSignal.Line.NONE, GpsSignal.line(simulating = true, locationOff = true, lost = true, estimating = true))
        assertTrue(GpsSignal.speedLive(simulating = false, locationOff = false, lost = false))
        assertFalse(GpsSignal.speedLive(simulating = false, locationOff = false, lost = true))
        assertFalse(GpsSignal.speedLive(simulating = false, locationOff = true, lost = false))
        assertEquals("Location is off. Turn it on to keep guiding.", GpsSignal.LOCATION_OFF_TEXT)
    }

    @Test
    fun theCarIsGreyedWhileTheSignalIsLost() {
        val hud = HudState.from(trip(5, 400.0), info, null)
        assertFalse(PuckLook.of(hud).dimmed)
        assertTrue(PuckLook.of(hud, lost = true).dimmed)
        assertTrue(PuckLook.of(hud.copy(estimated = true)).dimmed)
    }

    // ---- Notification ---------------------------------------------------------------------

    @Test
    fun theNotificationActionNamesTheNextSoundMode() {
        assertEquals(R.string.voice_alerts_only, NavigationService.soundLabel(SoundMode.VOICE))
        assertEquals(R.string.voice_mute, NavigationService.soundLabel(SoundMode.ALERTS))
        assertEquals(R.string.voice_unmute, NavigationService.soundLabel(SoundMode.MUTE))
    }
}
