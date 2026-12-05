package org.orbitmaps.app.car

import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver as Car
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.orbitmaps.app.nav.Lane
import org.orbitmaps.app.nav.Maneuver

class CarManeuversTest {
    private fun type(t: String, mod: String? = null, lht: Boolean = false, exit: Int? = null) =
        CarManeuvers.kind(Maneuver(t, mod, lht, exit)).type

    @Test
    fun turnsFollowTheModifier() {
        assertEquals(Car.TYPE_TURN_NORMAL_LEFT, type("turn", "left"))
        assertEquals(Car.TYPE_TURN_NORMAL_RIGHT, type("turn", "right"))
        assertEquals(Car.TYPE_TURN_SLIGHT_LEFT, type("turn", "slight left"))
        assertEquals(Car.TYPE_TURN_SLIGHT_RIGHT, type("turn", "slight right"))
        assertEquals(Car.TYPE_TURN_SHARP_LEFT, type("turn", "sharp left"))
        assertEquals(Car.TYPE_TURN_SHARP_RIGHT, type("turn", "sharp right"))
        assertEquals(Car.TYPE_STRAIGHT, type("turn", "straight"))
        assertEquals(Car.TYPE_STRAIGHT, type("continue"))
        assertEquals(Car.TYPE_NAME_CHANGE, type("new name"))
        // "At the end of the road, turn left" is a left turn.
        assertEquals(Car.TYPE_TURN_NORMAL_LEFT, type("end of road", "left"))
        assertEquals(Car.TYPE_TURN_NORMAL_RIGHT, type("continue", "right"))
    }

    @Test
    fun uTurnSideFollowsDrivingSide() {
        assertEquals(Car.TYPE_U_TURN_LEFT, type("turn", "uturn", lht = false))
        assertEquals(Car.TYPE_U_TURN_RIGHT, type("turn", "uturn", lht = true))
    }

    @Test
    fun arriveAndDepart() {
        assertEquals(Car.TYPE_DESTINATION, type("arrive"))
        assertEquals(Car.TYPE_DESTINATION_LEFT, type("arrive", "left"))
        assertEquals(Car.TYPE_DESTINATION_RIGHT, type("arrive", "right"))
        assertEquals(Car.TYPE_DEPART, type("depart"))
    }

    @Test
    fun roundaboutDirectionFollowsDrivingSideAndCarriesTheExit() {
        val rht = CarManeuvers.kind(Maneuver("roundabout", null, false, 3))
        assertEquals(Car.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW, rht.type)
        assertEquals(3, rht.roundaboutExit)
        val lht = CarManeuvers.kind(Maneuver("rotary", null, true, 2))
        assertEquals(Car.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW, lht.type)
        assertEquals(2, lht.roundaboutExit)
        // Without an exit number the plain "enter" type is used: the exit-number types need one.
        val unknown = CarManeuvers.kind(Maneuver("roundabout"))
        assertEquals(Car.TYPE_ROUNDABOUT_ENTER_CCW, unknown.type)
        assertNull(unknown.roundaboutExit)
        assertEquals(Car.TYPE_ROUNDABOUT_ENTER_CW, CarManeuvers.kind(Maneuver("roundabout", null, true)).type)
        // An exit of 0 or less is not a real exit number.
        assertNull(CarManeuvers.kind(Maneuver("roundabout", null, false, 0)).roundaboutExit)
        assertEquals(Car.TYPE_ROUNDABOUT_EXIT_CCW, type("exit roundabout"))
        assertEquals(Car.TYPE_ROUNDABOUT_EXIT_CW, type("exit rotary", lht = true))
    }

    @Test
    fun rampsForksAndMerges() {
        assertEquals(Car.TYPE_OFF_RAMP_NORMAL_RIGHT, type("off ramp", "right"))
        assertEquals(Car.TYPE_OFF_RAMP_SLIGHT_LEFT, type("off ramp", "slight left"))
        assertEquals(Car.TYPE_OFF_RAMP_NORMAL_LEFT, type("off ramp", "left"))
        assertEquals(Car.TYPE_STRAIGHT, type("off ramp"))
        assertEquals(Car.TYPE_ON_RAMP_NORMAL_RIGHT, type("on ramp", "right"))
        assertEquals(Car.TYPE_ON_RAMP_SLIGHT_LEFT, type("on ramp", "slight left"))
        assertEquals(Car.TYPE_ON_RAMP_SHARP_RIGHT, type("on ramp", "sharp right"))
        assertEquals(Car.TYPE_FORK_LEFT, type("fork", "slight left"))
        assertEquals(Car.TYPE_FORK_RIGHT, type("fork", "right"))
        assertEquals(Car.TYPE_STRAIGHT, type("fork"))
        assertEquals(Car.TYPE_MERGE_LEFT, type("merge", "slight left"))
        assertEquals(Car.TYPE_MERGE_RIGHT, type("merge", "right"))
        assertEquals(Car.TYPE_MERGE_SIDE_UNSPECIFIED, type("merge"))
    }

    @Test
    fun everyManeuverOrbitCanShowMapsToAKnownType() {
        val types = listOf("turn", "new name", "depart", "arrive", "merge", "on ramp", "off ramp", "fork", "end of road", "continue", "roundabout", "rotary", "roundabout turn", "notification", "exit roundabout", "exit rotary")
        val mods = listOf(null, "uturn", "sharp right", "right", "slight right", "straight", "slight left", "left", "sharp left")
        for (t in types) for (m in mods) for (lht in listOf(false, true)) {
            val k = CarManeuvers.kind(Maneuver(t, m, lht, exit = 2))
            assertTrue("$t/$m", k.type in 1..50 && k.type != Car.TYPE_UNKNOWN)
            // The exit number goes only with the types that take one.
            if (k.roundaboutExit != null) {
                assertTrue(k.type == Car.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW || k.type == Car.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW)
            }
        }
    }

    @Test
    fun laneShapes() {
        assertEquals(LaneDirection.SHAPE_STRAIGHT, CarManeuvers.laneShape("straight", false))
        assertEquals(LaneDirection.SHAPE_STRAIGHT, CarManeuvers.laneShape("through", false))
        assertEquals(LaneDirection.SHAPE_NORMAL_LEFT, CarManeuvers.laneShape("left", false))
        assertEquals(LaneDirection.SHAPE_SLIGHT_RIGHT, CarManeuvers.laneShape("slight right", false))
        assertEquals(LaneDirection.SHAPE_SLIGHT_LEFT, CarManeuvers.laneShape("merge_to_left", false))
        assertEquals(LaneDirection.SHAPE_SHARP_RIGHT, CarManeuvers.laneShape("sharp right", false))
        assertEquals(LaneDirection.SHAPE_U_TURN_LEFT, CarManeuvers.laneShape("uturn", false))
        assertEquals(LaneDirection.SHAPE_U_TURN_RIGHT, CarManeuvers.laneShape("uturn", true))
        assertEquals(LaneDirection.SHAPE_UNKNOWN, CarManeuvers.laneShape("none", false))
    }

    @Test
    fun laneMarkingsAreRecommendedOnlyForTheRouteDirection() {
        val lane = Lane(listOf("left", "straight"), valid = true, validIndication = "straight")
        val shapes = CarManeuvers.laneShapes(lane, false)
        assertEquals(listOf(LaneDirection.SHAPE_NORMAL_LEFT, LaneDirection.SHAPE_STRAIGHT), shapes.map { it.shape })
        assertEquals(listOf(false, true), shapes.map { it.recommended })
        // A lane the route cannot use is never recommended.
        assertFalse(CarManeuvers.laneShapes(Lane(listOf("right"), valid = false, validIndication = null), false).single().recommended)
        // No marking and a marking the host has no shape for are a straight arrow, not "unknown".
        assertEquals(LaneDirection.SHAPE_STRAIGHT, CarManeuvers.laneShapes(Lane(emptyList(), false, null), false).single().shape)
        assertEquals(LaneDirection.SHAPE_STRAIGHT, CarManeuvers.laneShapes(Lane(listOf("none"), true, "none"), false).single().shape)
    }
}
