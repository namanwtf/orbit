package org.orbitmaps.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.features.SpeedZone
import org.orbitmaps.app.features.ZoneTracker
import org.orbitmaps.app.format.UnitSystem
import org.orbitmaps.app.format.Units
import org.orbitmaps.app.nav.Callout
import org.orbitmaps.app.nav.SpeedAlerts
import org.orbitmaps.app.nav.SpeedBreakerWatch
import org.orbitmaps.app.nav.SpeedLimit

/** Everything the drive screen showed before the calmer redesign is still there, restyled. */
class DriveKeepEverythingTest {
    private val metric = Units(UnitSystem.METRIC)
    private val imperial = Units(UnitSystem.IMPERIAL)
    private val zone = SpeedZone("z1", start = 5_000.0, end = 8_000.0, limit = SpeedLimit(80, "km/h"), name = "")
    private val inZone = ZoneTracker.Shown(zone, averageKmh = 70.0, leftM = 1_200.0, over = false)
    private val change = Callout(Callout.Kind.LIMIT, SpeedLimit(50, "km/h"), 500.0)

    // ---- The red side glow: same trigger as before, navigation and free drive ------------------

    @Test
    fun theRedGlowShowsExactlyWhileOverAPostedLimitAndSweeps() {
        val posted = SpeedAlerts(over = true, overPosted = true)
        assertEquals(DriveGlow.Shown(estimated = false, animate = true), DriveGlow.of(posted, batterySaver = false, reduceMotion = false))
        // Battery saver or "Remove animations": a steady red edge, still shown.
        assertEquals(DriveGlow.Shown(estimated = false, animate = false), DriveGlow.of(posted, batterySaver = true, reduceMotion = false))
        assertEquals(DriveGlow.Shown(estimated = false, animate = false), DriveGlow.of(posted, batterySaver = false, reduceMotion = true))
    }

    @Test
    fun clearlyOverAnEstimatedLimitTheSofterAmberGlow() {
        assertEquals(DriveGlow.Shown(estimated = true, animate = true), DriveGlow.of(SpeedAlerts(over = true, overEstimated = true), false, false))
    }

    @Test
    fun noGlowWhenNotOverOrOverWithinTheEstimateMargin() {
        assertNull(DriveGlow.of(SpeedAlerts.NONE, false, false))
        // A lost signal clears `over`: no glow of either kind.
        assertNull(DriveGlow.of(SpeedAlerts(over = false, overPosted = true), false, false))
        // Over an estimate but not by the extra margin: no glow (the amber needs overEstimated).
        assertNull(DriveGlow.of(SpeedAlerts(over = true), false, false))
    }

    @Test
    fun insideAZoneTheGlowStillFollowsThePostedLimitNotTheZoneAverage() {
        // The zone's own cue is the red disc; the edge glow is the posted-limit warning, as before.
        assertNull(DriveGlow.of(SpeedAlerts(over = true, zone = inZone.copy(over = true)), false, false))
        assertNotNull(DriveGlow.of(SpeedAlerts(over = true, overPosted = true, zone = inZone), false, false))
    }

    // ---- The over-limit rows ----------------------------------------------------------------

    @Test
    fun overThePostedLimitTheAverageAndDistanceLeftRowsShow() {
        val r = SpeedPill.overRows(over = true, zone = null, drivenM = 9_000.0, tripTimeS = 600.0, remainingM = 8_400.0, units = metric)!!
        assertEquals("54 km/h", r.average.value)
        assertEquals("Avg speed", r.average.label)
        assertEquals("Average speed 54 km/h", r.average.spoken)
        assertEquals("8.4 km", r.remaining.value)
        assertEquals("Remaining", r.remaining.label)
        assertTrue(r.remaining.spoken.startsWith("Distance remaining "))
    }

    @Test
    fun theRowsShowOnlyWhenOverAndOutsideAZone() {
        assertNull(SpeedPill.overRows(over = false, zone = null, drivenM = 9_000.0, tripTimeS = 600.0, remainingM = 1_000.0, units = metric))
        assertNull(SpeedPill.overRows(over = true, zone = inZone, drivenM = 9_000.0, tripTimeS = 600.0, remainingM = 1_000.0, units = metric))
    }

    @Test
    fun withoutARouteOrAnAverageYetTheRowsShowADash() {
        // Free drive has no route: the distance left reads a dash, as the old circle's row did.
        val r = SpeedPill.overRows(over = true, zone = null, drivenM = 10.0, tripTimeS = 2.0, remainingM = null, units = metric)!!
        assertEquals("—", r.average.value)
        assertEquals("Average speed not available yet", r.average.spoken)
        assertEquals("—", r.remaining.value)
        assertEquals("Distance remaining not available", r.remaining.spoken)
    }

    @Test
    fun theDistanceLeftIsTheRouteLessWhatIsDriven() {
        assertEquals(400.0, SpeedCluster.remainingM(1_000.0, 600.0)!!, 1e-9)
        assertEquals(0.0, SpeedCluster.remainingM(1_000.0, 1_200.0)!!, 1e-9)
        assertNull(SpeedCluster.remainingM(null, 10.0))
        assertNull(SpeedCluster.remainingM(Double.NaN, 10.0))
    }

    // ---- The trip's average speed in the speed pill's small text ------------------------------------

    @Test
    fun withNothingPendingThePillShowsTheTripAverage() {
        val s = SpeedPill.secondary(null, null, metric, averageMps = 15.0)!!
        assertEquals("avg 54", s.top)
        assertEquals("this trip", s.bottom)
        assertEquals("Average speed 54 km/h", s.spoken)
        assertEquals("avg 34", SpeedPill.secondary(null, null, imperial, averageMps = 15.0)!!.top)
    }

    @Test
    fun aLimitChangeOrAZoneTakesThePlaceOfTheTripAverage() {
        assertEquals("50 in", SpeedPill.secondary(null, change, metric, averageMps = 15.0)!!.top)
        assertEquals("avg 70", SpeedPill.secondary(inZone, change, metric, averageMps = 15.0)!!.top)
    }

    @Test
    fun overTheLimitTheRowsCarryTheAverageNotTheSmallText() {
        assertNull(SpeedPill.secondary(null, null, metric, averageMps = 15.0, over = true))
        assertNull(SpeedPill.secondary(null, null, metric, averageMps = null))
    }

    @Test
    fun theTripAverageNeedsAFewSecondsOfDriving() {
        assertNull(SpeedCluster.averageMps(50.0, 4.0))
        assertEquals(10.0, SpeedCluster.averageMps(100.0, 10.0)!!, 1e-9)
        assertNull(SpeedCluster.averageMps(0.0, 100.0))
        assertEquals("—", SpeedCluster.averageText(0.0, 100.0, metric))
        assertEquals("36", SpeedCluster.averageText(100.0, 10.0, metric))
    }

    // ---- The speed arc round the disc (the old speed ring's arc) ------------------------------------

    @Test
    fun theArcFillsWithSpeedUpToTheLimit() {
        assertEquals(0.5f, SpeedPill.arc(25, SpeedLimit(50, "km/h"), metric), 1e-6f)
        assertEquals(1f, SpeedPill.arc(70, SpeedLimit(50, "km/h"), metric), 1e-6f)
        // No limit: against the open-road cap (130 km/h, 80 mph), as before.
        assertEquals(65f / 130f, SpeedPill.arc(65, null, metric), 1e-6f)
        assertEquals(0.5f, SpeedPill.arc(40, null, imperial), 1e-6f)
        // No live fix: an empty arc.
        assertEquals(0f, SpeedPill.arc(null, SpeedLimit(50, "km/h"), metric), 0f)
    }

    // ---- The callout and the notes -----------------------------------------------------------

    @Test
    fun everyNoteAheadShowsNearestFirstNotJustOne() {
        val near = DriveNotes.camera(CameraAlert(300.0, 50, speeding = false, pulse = true), metric)
        val far = DriveNotes.farCamera(Callout(Callout.Kind.CAMERA, SpeedLimit(80, "km/h"), 1_200.0), metric)
        val rail = DriveNotes.rail(150.0, metric)
        val bumps = DriveNotes.breaker(SpeedBreakerWatch.Sign(600.0, several = true), metric)
        assertEquals(listOf(rail, near, bumps, far), DriveNotes.ordered(near, far, rail, bumps, null))
        assertEquals(emptyList<DriveNotes.Note>(), DriveNotes.ordered(null, null))
    }

    @Test
    fun aLimitChangeInsideAZoneIsANoteSoItIsNotLost() {
        val n = DriveNotes.limitChange(change, inZone = true, units = metric)!!
        assertEquals(DriveNotes.Kind.LIMIT, n.kind)
        assertEquals("Limit 50 km/h in 500 m", n.text)
        // TalkBack reads it as the old callout pill did (not "Speed limit …", which is the sign's own words).
        assertEquals("Ahead: speed limit 50 km/h in 500 m", n.spoken)
        // Outside a zone the speed pill's small text shows it; a camera callout is a camera note.
        assertNull(DriveNotes.limitChange(change, inZone = false, units = metric))
        assertNull(DriveNotes.limitChange(Callout(Callout.Kind.CAMERA, null, 900.0), inZone = true, units = metric))
        assertNull(DriveNotes.limitChange(null, inZone = true, units = metric))
    }

    @Test
    fun theNotesThatDoNotFitWaitTheFurthestFirstAndNeverThePill() {
        // Under the pill, nearest first; beside it once the room under it runs out (no room beside here).
        fun shown(room: Float) = SpeedCorner.place(0f, 0f, 72f, 72f, List(3) { 200f to 36f }, room, 210f, emptyList(), 8f, 6f)
        assertEquals(3, shown(300f).notes.size)
        assertEquals(2, shown(160f).notes.size)
        val tight = shown(100f)
        assertEquals(0, tight.notes.size)
        assertEquals("the pill stays, whole", 1f, tight.scale, 0f)
    }

    // ---- The current road ----------------------------------------------------------------------

    @Test
    fun theRoadNameHidesWhenBlankAsTheOldPillDid() {
        assertEquals("Damrak", RoadName.shown("  Damrak "))
        assertNull(RoadName.shown(""))
        assertNull(RoadName.shown("   "))
        assertNull(RoadName.shown(null))
        assertEquals("Current road: Damrak", RoadName.spoken("Damrak"))
    }

    // ---- The compass ring and the progress strip, quieter -------------------------------------------

    @Test
    fun theCompassRingIsQuieterThanTextAndHugsTheCar() {
        // Tightened to hug the car (the sprite is at most 64 dp) instead of sweeping out past it,
        // yet still larger than the car so it reads as a ring around it, not a disc on it.
        assertEquals(116, COMPASS_RING_DP)
        assertTrue("the ring hugs the car", COMPASS_RING_DP < 150)
        assertTrue("the ring is still bigger than the car sprite", COMPASS_RING_DP > org.orbitmaps.app.nav.CarScale.MAX_DP)
        assertTrue(CompassRingStyle.RING_STROKE_DP <= 1.5f)
        assertTrue(CompassRingStyle.RING_ALPHA < 0.35f)
        assertTrue(CompassRingStyle.SIDE_ARC_STROKE_DP < 2.5f)
    }

    @Test
    fun northIsRedAndTheSpeedRimIsAsThickAsTheOldRing() {
        // The owner preferred the old look: a red N on the compass ring and a 5 dp speed arc (drawn green).
        assertEquals(0xFFEF4444.toInt(), CompassRingStyle.NORTH_RED)
        assertEquals(5f, SpeedPill.ARC_STROKE_DP, 0f)
    }

    @Test
    fun theProgressStripKeepsItsSlotAndASlimmerTrack() {
        assertEquals(HudLayout(1f).railWidth, ProgressRailStyle.WIDTH_DP, 0f)
        assertTrue(ProgressRailStyle.TRACK_DP < ProgressRailStyle.WIDTH_DP / 2)
        assertTrue(ProgressRailStyle.RUN_ALPHA in 0.6f..0.95f)
    }

    @Test
    fun withTheRailBackTheButtonsSitBesideItAndTheSpeedCornerFits() {
        val layout = HudLayout(1f)
        // Four buttons while following (overview, search, compass, sound), five once panned (re-center).
        for ((w, h) in listOf(360f to 640f, 393f to 803f, 411f to 843f, 803f to 393f)) for (buttonsH in listOf(222f, 280f)) {
            val cornerW = layout.cornerMaxWidth(w, h, 48f).coerceAtMost(260f)
            // The speed pill with the over-limit rows (about 265 dp), and a note under it.
            val f = layout.frame(w, h, 132f, 110f, 76f, 265f, 48f, buttonsH, notes = listOf(cornerW to 40f))
            val rail = f.rail
            assertNotNull("rail on ${w}x$h", rail)
            val buttons = f.buttons
            assertNotNull("buttons on ${w}x$h", buttons)
            assertEquals("buttons beside the rail on ${w}x$h", rail!!.x - layout.gap, buttons!!.right, 0.01f)
            assertNotNull("speed pill on ${w}x$h", f.speed)
            assertEquals("top-left on ${w}x$h", if (f.landscape) f.free.x else layout.margin, f.speed!!.x, 0.01f)
            if (!f.landscape) assertTrue("the notes may be at least 240 dp wide on ${w}x$h", cornerW >= 240f)
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h", slots[i].overlaps(slots[j]))
        }
    }
}
