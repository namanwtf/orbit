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

/** The cleared drive screen: one speed pill, one note above it, the trip bar's buttons. */
class DriveScreenTest {
    private val metric = Units(UnitSystem.METRIC)
    private val zone = SpeedZone("z1", start = 5_000.0, end = 8_000.0, limit = SpeedLimit(80, "km/h"), name = "")

    // ---- Speed pill: the red disc ---------------------------------------------------------

    @Test
    fun theDiscTurnsRedOverAPostedLimitOnly() {
        assertTrue(SpeedPill.redFill(SpeedAlerts(over = true, overPosted = true), live = true))
        // Over an estimated limit: no red (the amber screen edge says it), as before.
        assertFalse(SpeedPill.redFill(SpeedAlerts(over = true, overEstimated = true), live = true))
        assertFalse(SpeedPill.redFill(SpeedAlerts(over = true), live = true))
        assertFalse(SpeedPill.redFill(SpeedAlerts.NONE, live = true))
    }

    @Test
    fun insideAnAverageSpeedZoneTheDiscIsRedWhenOverTheZoneLimit() {
        val shown = ZoneTracker.Shown(zone, averageKmh = 90.0, leftM = 1_200.0, over = true)
        assertTrue(SpeedPill.redFill(SpeedAlerts(over = true, zone = shown), live = true))
        assertFalse(SpeedPill.redFill(SpeedAlerts(over = false, zone = shown), live = true))
    }

    @Test
    fun withoutALiveFixTheDiscIsNeverRed() {
        assertFalse(SpeedPill.redFill(SpeedAlerts(over = true, overPosted = true), live = false))
        assertEquals("Speed not available, GPS signal lost", SpeedPill.speedSpoken(null, "km/h", over = false))
    }

    @Test
    fun theDiscSaysTheSpeedAndWhetherItIsOver() {
        assertEquals("Speed 43 km/h, over the limit", SpeedPill.speedSpoken(43, "km/h", over = true))
        assertEquals("Speed 28 mph", SpeedPill.speedSpoken(28, "mph", over = false))
    }

    // ---- Speed pill: the small text -------------------------------------------------------

    @Test
    fun theNextLimitChangeShowsAsSmallText() {
        val s = SpeedPill.secondary(null, Callout(Callout.Kind.LIMIT, SpeedLimit(50, "km/h"), 500.0), metric)!!
        assertEquals("50 in", s.top)
        assertEquals("500 m", s.bottom)
        assertEquals("Ahead: speed limit 50 km/h in 500 m", s.spoken)
        assertFalse(s.over)
    }

    @Test
    fun aCameraCalloutIsANoteNotSmallText() {
        assertNull(SpeedPill.secondary(null, Callout(Callout.Kind.CAMERA, SpeedLimit(50, "km/h"), 1_200.0), metric))
        assertNull(SpeedPill.secondary(null, null, metric))
        // A limit change without a limit has nothing to say.
        assertNull(SpeedPill.secondary(null, Callout(Callout.Kind.LIMIT, null, 400.0), metric))
    }

    @Test
    fun insideAZoneTheAverageTakesThePlaceOfTheLimitChange() {
        val shown = ZoneTracker.Shown(zone, averageKmh = 26.0, leftM = 1_200.0, over = false)
        val s = SpeedPill.secondary(shown, Callout(Callout.Kind.LIMIT, SpeedLimit(50, "km/h"), 500.0), metric)!!
        assertEquals("avg 26", s.top)
        assertEquals("1.2 km left", s.bottom)
        assertEquals("Average speed check: average 26 km/h, 1.2 km left", s.spoken)
        assertFalse(s.over)
        val over = SpeedPill.secondary(shown.copy(averageKmh = 95.0, over = true), null, metric)!!
        assertTrue(over.over)
        assertEquals("Average speed check: average 95 km/h, over the limit, 1.2 km left", over.spoken)
        // Too early for an average: a dash.
        assertEquals("avg –", SpeedPill.secondary(shown.copy(averageKmh = null), null, metric)!!.top)
    }

    // ---- The note above the pill ----------------------------------------------------------

    @Test
    fun theNearestNoteWins() {
        val camera = DriveNotes.camera(CameraAlert(300.0, 50, speeding = false, pulse = true, limit = SpeedLimit(50, "km/h")), metric)
        val rail = DriveNotes.rail(150.0, metric)
        val bumps = DriveNotes.breaker(SpeedBreakerWatch.Sign(600.0, several = true), metric)
        assertEquals(rail, DriveNotes.pick(camera, rail, bumps, null))
        assertEquals(camera, DriveNotes.pick(camera, null, bumps, null))
        assertEquals(bumps, DriveNotes.pick(null, null, bumps, null))
        assertNull(DriveNotes.pick(null, null, null, null))
    }

    @Test
    fun equallyNearNotesPutTheCameraFirst() {
        val camera = DriveNotes.camera(CameraAlert(200.0, null, speeding = false, pulse = true), metric)
        val rail = DriveNotes.rail(200.0, metric)
        val zoneNote = DriveNotes.zoneStart(zone, 4_800.0, metric)
        assertEquals(camera, DriveNotes.pick(rail, zoneNote, camera))
        assertEquals(zoneNote, DriveNotes.pick(rail, zoneNote))
    }

    @Test
    fun noteWords() {
        assertEquals("Speed camera in 300 m · 50 km/h", DriveNotes.camera(CameraAlert(300.0, 50, speeding = true, pulse = true, limit = SpeedLimit(50, "km/h")), metric).text)
        assertTrue(DriveNotes.camera(CameraAlert(300.0, 50, speeding = true, pulse = true), metric).speeding)
        assertEquals("Speed camera in 1.2 km · 80 km/h", DriveNotes.farCamera(Callout(Callout.Kind.CAMERA, SpeedLimit(80, "km/h"), 1_200.0), metric)!!.text)
        assertNull(DriveNotes.farCamera(Callout(Callout.Kind.LIMIT, SpeedLimit(80, "km/h"), 1_200.0), metric))
        assertEquals("Railway crossing in 350 m", DriveNotes.rail(350.0, metric).text)
        assertEquals("Speed breakers ahead", DriveNotes.breaker(SpeedBreakerWatch.Sign(30.0, several = true), metric).text)
        assertEquals("Average speed check in 600 m · 80 km/h", DriveNotes.zoneStart(zone, 4_400.0, metric).text)
    }

    @Test
    fun anAverageSpeedCheckIsNotedOnlyOnTheApproach() {
        val zones = listOf(zone, zone.copy(id = "z2", start = 9_000.0, end = 12_000.0))
        assertNull("too far", DriveNotes.nextZoneStart(zones, 3_000.0))
        assertEquals(zone, DriveNotes.nextZoneStart(zones, 4_500.0))
        // Inside the first zone the pill shows the average; the next start is noted once near.
        assertNull(DriveNotes.nextZoneStart(zones, 6_000.0))
        assertEquals("z2", DriveNotes.nextZoneStart(zones, 8_500.0)?.id)
        assertNull(DriveNotes.nextZoneStart(emptyList(), 0.0))
    }

    // ---- Map buttons ----------------------------------------------------------------------

    @Test
    fun followingHeadingUpKeepsSearchAndTheCompassAsBefore() {
        // Before the calmer redesign: overview, compass, search and sound while following; nothing is hidden.
        assertEquals(DriveButtons.Shown(locate = false, compass = true, search = true), DriveButtons.of(following = true, overview = false, northUp = false))
    }

    @Test
    fun panningAddsRecenterBesideSearchAndTheCompass() {
        assertEquals(DriveButtons.Shown(locate = true, compass = true, search = true), DriveButtons.of(following = false, overview = false, northUp = false))
    }

    @Test
    fun aNorthUpFollowKeepsTheCompassToGoBackToHeadingUp() {
        val s = DriveButtons.of(following = true, overview = false, northUp = true)
        assertTrue(s.compass)
        assertFalse(s.locate)
        assertEquals("Follow your heading", DriveButtons.compassLabel(following = true, northUp = true))
        assertEquals("Reset map to north", DriveButtons.compassLabel(following = true, northUp = false))
        assertEquals("Reset map to north", DriveButtons.compassLabel(following = false, northUp = true))
    }

    @Test
    fun theOverviewOffersSearchAlongTheRoute() {
        assertEquals(DriveButtons.Shown(locate = false, compass = false, search = true), DriveButtons.of(following = false, overview = true, northUp = false))
        assertEquals(DriveButtons.Shown(locate = false, compass = false, search = true), DriveButtons.of(following = true, overview = true, northUp = false))
    }

    @Test
    fun emergencyIsOnTheDriveScreenInEveryCameraState() {
        for (following in listOf(true, false)) for (overview in listOf(true, false)) for (northUp in listOf(true, false)) {
            assertTrue("following $following, overview $overview, north-up $northUp", DriveButtons.of(following, overview, northUp).emergency)
        }
    }

    @Test
    fun aCompassTapOnAPannedDriveHoldsNorthUpForTheReCenter() {
        val a = CompassReset.onTap(currentBearingDeg = 120.0, courseDeg = 90.0, following = false, northUpMode = false, driving = true)
        assertTrue(a.northUpMode)
        assertEquals(0.0, a.easeToBearingDeg!!, 1e-9)
        // Browsing (no drive): it only points the map north, as before.
        assertFalse(CompassReset.onTap(120.0, 90.0, following = false, northUpMode = false).northUpMode)
    }

    // ---- Layout without the rail ----------------------------------------------------------

    @Test
    fun withoutTheRailTheButtonsSitAtTheEdgeAndTheSpeedPillFits() {
        val layout = HudLayout(1f, rail = false)
        // The speed pill (72 dp across, about 173 dp tall) with a note under it (about 40 dp); two or five buttons.
        for ((w, h) in listOf(360f to 568f, 393f to 803f, 411f to 843f, 568f to 360f, 803f to 393f)) for (buttonsH in listOf(106f, 280f)) {
            val cornerW = layout.cornerMaxWidth(w, h, 48f).coerceAtMost(300f)
            val f = layout.frame(w, h, 132f, 64f, 72f, 173f, 48f, buttonsH, notes = listOf(cornerW to 40f))
            assertNull(f.rail)
            val corner = f.speed
            assertNotNull("speed pill on ${w}x$h", corner)
            if (!f.landscape) assertTrue("the notes may be at least 240 dp wide on ${w}x$h", cornerW >= 240f)
            f.buttons?.let { assertEquals("buttons at the edge on ${w}x$h", w - layout.margin, it.right, 0.01f) }
            val slots = f.slots
            for (s in slots) assertTrue("$s off a ${w}x$h screen", s.inside(w, h))
            for (i in slots.indices) for (j in i + 1 until slots.size) assertFalse("${slots[i]} overlaps ${slots[j]} on ${w}x$h", slots[i].overlaps(slots[j]))
        }
    }
}
