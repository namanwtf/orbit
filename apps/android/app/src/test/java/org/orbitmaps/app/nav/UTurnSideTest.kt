package org.orbitmaps.app.nav

import androidx.car.app.navigation.model.Maneuver as Car
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.car.CarManeuvers
import org.orbitmaps.app.geo.LngLat
import org.orbitmaps.app.ui.ManeuverGlyph
import org.orbitmaps.app.ui.NotificationTile
import kotlin.math.PI
import kotlin.math.cos

class UTurnSideTest {
    // A spot in Noida; x east and y north in metres.
    private val lat0 = 28.55
    private val lon0 = 77.40
    private fun p(x: Double, y: Double) = LngLat(lon0 + x / (111_320.0 * cos(lat0 * PI / 180)), lat0 + y / 111_320.0)
    private fun line(vararg xy: Pair<Double, Double>) = xy.map { p(it.first, it.second) }

    @Test
    fun aUTurnAtAMedianGapReadsItsSide() {
        // North 100 m, across the median 8 m to the west, back south: a left U-turn.
        val before = line(0.0 to -100.0, 0.0 to 0.0)
        assertEquals(true, UTurnSide.toLeft(before, line(0.0 to 0.0, -8.0 to 0.0, -8.0 to -100.0)))
        // The same to the east: a right U-turn.
        assertEquals(false, UTurnSide.toLeft(before, line(0.0 to 0.0, 8.0 to 0.0, 8.0 to -100.0)))
    }

    @Test
    fun aTurningLoopToTheLeftIsALeftUTurnWhateverTheDrivingSide() {
        // Up a slip road to the north-west, round a tight apex and back down to the south: the shape of
        // the owner's drive on the Noida-Greater Noida Expressway, where the arrow showed a right U-turn.
        val before = line(110.0 to -190.0, 60.0 to -100.0, 20.0 to -30.0, 0.0 to 0.0)
        val after = line(0.0 to 0.0, -4.0 to -6.0, 4.0 to -40.0, 30.0 to -200.0)
        assertEquals(true, UTurnSide.toLeft(before, after))
    }

    @Test
    fun aRightHandLoopIsARightUTurn() {
        val before = line(-110.0 to -190.0, -60.0 to -100.0, -20.0 to -30.0, 0.0 to 0.0)
        val after = line(0.0 to 0.0, 4.0 to -6.0, -4.0 to -40.0, -30.0 to -200.0)
        assertEquals(false, UTurnSide.toLeft(before, after))
    }

    @Test
    fun aSingleSharpReversalFallsBackToWhereTheReturnLegLies() {
        // One vertex of almost 180°: the bend alone could be read either way; the return leg is west.
        val before = line(0.0 to -100.0, 0.0 to 0.0)
        assertEquals(true, UTurnSide.toLeft(before, line(0.0 to 0.0, -5.0 to -100.0)))
        assertEquals(false, UTurnSide.toLeft(before, line(0.0 to 0.0, 5.0 to -100.0)))
    }

    @Test
    fun aLineThatDoublesBackOnItselfOrIsTooShortSaysNothing() {
        val before = line(0.0 to -100.0, 0.0 to 0.0)
        assertNull(UTurnSide.toLeft(before, line(0.0 to 0.0, 0.0 to -100.0)))
        assertNull(UTurnSide.toLeft(line(0.0 to 0.0), line(0.0 to 0.0, -8.0 to 0.0)))
        assertNull(UTurnSide.toLeft(before, emptyList()))
        assertNull(UTurnSide.of(null, null))
    }

    @Test
    fun withoutTheRoutesSideTheArrowStillTurnsTowardsTheCentreOfTheRoad() {
        assertTrue(Maneuver("turn", "uturn", leftHandTraffic = false).uturnToLeft)
        assertFalse(Maneuver("turn", "uturn", leftHandTraffic = true).uturnToLeft)
        assertTrue(Maneuver("turn", "uturn", leftHandTraffic = true, uturnLeft = true).uturnToLeft)
        assertFalse(Maneuver("turn", "uturn", leftHandTraffic = false, uturnLeft = false).uturnToLeft)
    }

    @Test
    fun theTurnCardNotificationAndCarScreenDrawTheRoutesSide() {
        val leftInIndia = Maneuver("turn", "uturn", leftHandTraffic = true, uturnLeft = true)
        // The glyph is the left U-turn of right-hand traffic, not the default right one.
        assertEquals(ManeuverGlyph.parts(Maneuver("turn", "uturn", false)), ManeuverGlyph.parts(leftInIndia))
        assertNotEquals(ManeuverGlyph.parts(Maneuver("turn", "uturn", true)), ManeuverGlyph.parts(leftInIndia))
        // The notification's cached tile is not shared with the right U-turn.
        assertNotEquals(
            NotificationTile.key(Maneuver("turn", "uturn", true), 144),
            NotificationTile.key(leftInIndia, 144),
        )
        assertEquals(Car.TYPE_U_TURN_LEFT, CarManeuvers.kind(leftInIndia).type)
        assertEquals(Car.TYPE_U_TURN_RIGHT, CarManeuvers.kind(Maneuver("turn", "uturn", false, uturnLeft = false)).type)
        assertEquals(Car.TYPE_ON_RAMP_U_TURN_LEFT, CarManeuvers.kind(Maneuver("on ramp", "uturn", true, uturnLeft = true)).type)
    }
}
